package com.auvalys.music.feature.backup

import com.auvalys.engine.lyrics.SourceNames
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.LyricsEntity
import com.auvalys.music.core.db.PlayEventEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistSongEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.RecognitionEntity
import com.auvalys.music.core.db.SearchQueryEntity
import com.auvalys.music.core.db.SongEntity
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Where the moved data goes: Auvalys's Room database in the app ([RoomMigrateTarget]), a plain in-memory copy in the
 * tests. Only reads, inserts and merges over existing tables; never a schema change, never a delete.
 */
internal interface MigrateTarget {
    /** Runs [block] as one database transaction: it is written completely or not at all. */
    suspend fun <T> transaction(block: suspend () -> T): T

    suspend fun songs(ids: List<String>): List<SongEntity>

    suspend fun upsertSongs(songs: List<SongEntity>)

    /** Inserts the songs that are not stored yet; stored ones are left alone. */
    suspend fun insertSongsIfAbsent(songs: List<SongEntity>)

    /** The phone songs Auvalys found on this phone ("local:" ids). */
    suspend fun phoneSongs(): List<SongEntity>

    suspend fun artists(ids: List<String>): List<ArtistEntity>

    suspend fun upsertArtists(artists: List<ArtistEntity>)

    suspend fun insertArtistsIfAbsent(artists: List<ArtistEntity>)

    suspend fun albums(ids: List<String>): List<AlbumEntity>

    suspend fun upsertAlbums(albums: List<AlbumEntity>)

    suspend fun podcasts(ids: List<String>): List<PodcastEntity>

    suspend fun upsertPodcasts(podcasts: List<PodcastEntity>)

    suspend fun playlists(): List<PlaylistEntity>

    suspend fun playlistSongIds(playlistId: String): List<String>

    suspend fun insertPlaylist(playlist: PlaylistEntity, entries: List<PlaylistSongEntity>)

    /** The stored plays that start at one of [startTimes] ("songId@startedAt" keys). */
    suspend fun playKeys(startTimes: List<Long>): Set<String>

    /** Plays the user removed from history ("songId@day" keys). */
    suspend fun removedPlays(songIds: List<String>): Set<String>

    suspend fun insertPlays(plays: List<PlayEventEntity>)

    /** Adds [count] plays of [ms] in total to the song's play count and total play time. */
    suspend fun addPlays(songId: String, count: Int, ms: Long, lastAt: Long)

    suspend fun lyrics(songIds: List<String>): List<LyricsEntity>

    suspend fun upsertLyrics(lyrics: List<LyricsEntity>)

    suspend fun searchQueries(): List<String>

    suspend fun oldestSearch(): Long?

    /** Returns how many were new. */
    suspend fun insertSearches(searches: List<SearchQueryEntity>): Int

    /** "recognizedAt|folded title" keys of the stored recognition history. */
    suspend fun recognitionKeys(): Set<String>

    suspend fun insertRecognitions(rows: List<RecognitionEntity>)

    /** Download states of these songs (QUEUED, RUNNING, DONE, FAILED); songs without a download are missing. */
    suspend fun downloadStates(songIds: List<String>): Map<String, String>

    /** Null when the app keeps no aliases. */
    suspend fun aliases(): Map<String, String>?

    suspend fun saveAliases(aliases: Map<String, String>)
}

/** The parts of the work, for the progress line. */
internal enum class MigrateStep { PREPARING, SONGS, PLAYLISTS, SAVED, HISTORY, LYRICS, SEARCHES, RECOGNIZED }

/** What a run added (never what was already there). [redownload] = songs the old app had downloaded. */
internal data class MigrateResult(
    val playlists: Int = 0,
    val liked: Int = 0,
    val library: Int = 0,
    val plays: Int = 0,
    val albums: Int = 0,
    val artists: Int = 0,
    val podcasts: Int = 0,
    val lyrics: Int = 0,
    val searches: Int = 0,
    val recognized: Int = 0,
    val songsAdded: Int = 0,
    val aliases: Int = 0,
    val redownload: List<SongEntity> = emptyList(),
) {
    /** Nothing new for the user to see. */
    val nothingNew: Boolean get() = playlists + liked + library + plays + albums + artists + podcasts + lyrics + searches + recognized == 0
}

/** The clock and ids of a run (fixed in the tests). */
internal class MigrateEnv(
    val now: Long,
    /** Local epoch day of a time (play removals are kept per day). */
    val dayOf: (Long) -> Long,
    val newPlaylistId: () -> String,
    /** The name of a moved list that had none. */
    val untitled: String,
)

/**
 * Moves the chosen [groups] from an old Auralys database into Auvalys (FEATURES 30.7). Work is written in batches of
 * at most 500 rows, each batch one transaction: if the run stops, what was written stays valid and a new run of the same
 * backup completes the rest without doubling anything (playlists by name and songs, plays by song and start time,
 * everything else by id).
 */
internal class AuralysMigrator(
    private val reader: AuralysReader,
    private val target: MigrateTarget,
    private val groups: Set<MigrateGroup>,
    private val aliases: Map<String, String>,
    private val env: MigrateEnv,
    private val onProgress: (MigrateStep, Float) -> Unit = { _, _ -> },
    /** A group was moved completely (remembered per backup). */
    private val onGroupDone: (MigrateGroup) -> Unit = {},
) {
    private val now = env.now

    /** Old phone-song id -> the Auvalys phone song it was matched to. */
    private val phoneMatch = HashMap<String, String>()

    /** Old ids of phone songs. */
    private val phoneIds = HashSet<String>()

    /** Old YouTube song ids now stored in Auvalys. */
    private val stored = HashSet<String>()

    /** Lyrics timing and romanization of songs where they are not the default. */
    private val lyricPrefs = HashMap<String, Pair<Int, Boolean>>()

    private val redownload = ArrayList<SongEntity>()

    private var total = 1L
    private var done = 0L
    private var step = MigrateStep.PREPARING

    private var playlists = 0
    private var liked = 0
    private var library = 0
    private var plays = 0
    private var albums = 0
    private var artistsSaved = 0
    private var podcasts = 0
    private var lyrics = 0
    private var searches = 0
    private var recognized = 0
    private var songsAdded = 0
    private var aliasesAdded = 0

    suspend fun run(): MigrateResult {
        onProgress(MigrateStep.PREPARING, 0f)
        val artists = reader.artists()
        val lists = if (MigrateGroup.PLAYLISTS in groups) reader.playlists().filter(MigrateRules::movable) else emptyList()
        val localSongs = reader.playlistSongIds(lists.filter { it.remoteId == null }.map { it.id })
        val inUse = HashSet(reader.playlistSongIds(lists.filter { it.remoteId != null }.map { it.id }))
        val events = if (MigrateGroup.HISTORY in groups) reader.eventInfo() else EventInfo.NONE
        if (events.count > 0) inUse += reader.eventSongIds()
        val sizes = reader.sizes()
        total =
            sizes.songs + (if (lists.isNotEmpty()) sizes.entries else 0) + events.count +
                (if (MigrateGroup.LYRICS in groups) sizes.lyrics else 0) + 1

        moveSongs(artists, localSongs, inUse)
        if (MigrateGroup.LIKED in groups) onGroupDone(MigrateGroup.LIKED)
        if (MigrateGroup.LIBRARY in groups) onGroupDone(MigrateGroup.LIBRARY)
        if (MigrateGroup.PLAYLISTS in groups) {
            movePlaylists(lists)
            onGroupDone(MigrateGroup.PLAYLISTS)
        }
        if (MigrateGroup.SAVED in groups) {
            moveSaved(artists)
            onGroupDone(MigrateGroup.SAVED)
        }
        if (MigrateGroup.HISTORY in groups) {
            moveHistory(events)
            onGroupDone(MigrateGroup.HISTORY)
        }
        if (MigrateGroup.LYRICS in groups) {
            moveLyrics()
            onGroupDone(MigrateGroup.LYRICS)
        }
        if (MigrateGroup.SEARCHES in groups) {
            moveSearches()
            onGroupDone(MigrateGroup.SEARCHES)
        }
        if (MigrateGroup.RECOGNIZED in groups) {
            moveRecognitions()
            onGroupDone(MigrateGroup.RECOGNIZED)
        }
        mergeAliases()

        // songs Auvalys already has downloaded or queued need nothing
        val states = HashMap<String, String>()
        for (part in redownload.map { it.id }.chunked(PAGE)) states += target.downloadStates(part)
        val again = redownload.filter { states[it.id] !in setOf("QUEUED", "RUNNING", "DONE") }.distinctBy { it.id }
        onProgress(step, 1f)
        return MigrateResult(
            playlists = playlists,
            liked = liked,
            library = library,
            plays = plays,
            albums = albums,
            artists = artistsSaved,
            podcasts = podcasts,
            lyrics = lyrics,
            searches = searches,
            recognized = recognized,
            songsAdded = songsAdded,
            aliases = aliasesAdded,
            redownload = again,
        )
    }

    // ---- songs: likes, library, and every song another group needs

    private suspend fun moveSongs(artists: Map<String, OldArtist>, localSongs: Set<String>, inUse: Set<String>) {
        step = MigrateStep.SONGS
        var phoneIndex: Map<String, List<SongEntity>>? = null
        for (page in reader.songPages()) {
            currentCoroutineContext().ensureActive()
            val todo = ArrayList<Pair<OldSong, MigrateRules.SongPlan>>()
            val downloaded = ArrayList<OldSong>()
            for (old in page) {
                if (old.lyricsOffsetMs != 0 || !old.romanize) lyricPrefs[old.id] = old.lyricsOffsetMs to old.romanize
                if (old.phone) phoneIds += old.id else if (old.downloaded) downloaded += old
                val plan = MigrateRules.planSong(old, groups, MigrateGroup.PLAYLISTS in groups && old.id in localSongs, old.id in inUse, now)
                if (plan.needed) todo += old to plan
            }
            val songArtists = reader.songArtists((todo.filter { !it.first.phone }.map { it.first.id } + downloaded.map { it.id }).distinct())
            for (d in downloaded) redownload += MigrateRules.newSong(d, songArtists[d.id].orEmpty(), artists, null, null)
            if (todo.any { it.first.phone } && phoneIndex == null) phoneIndex = target.phoneSongs().groupBy { MigrateRules.fold(it.title) }
            for ((old, _) in todo) {
                if (old.phone) phoneIndex?.let { idx -> MigrateRules.matchPhoneSong(old, idx)?.let { phoneMatch[old.id] = it } }
            }
            if (todo.isNotEmpty()) {
                target.transaction {
                    val ids = todo.mapNotNull { (old, _) -> if (old.phone) phoneMatch[old.id] else old.id }.distinct()
                    val mine = HashMap<String, SongEntity>()
                    for (part in ids.chunked(PAGE)) target.songs(part).associateByTo(mine) { it.id }
                    val write = LinkedHashMap<String, SongEntity>()
                    val artistRows = LinkedHashMap<String, ArtistEntity>()
                    for ((old, plan) in todo) {
                        val libraryOnly = plan.like == null && MigrateGroup.LIBRARY in groups && old.inLibraryAt != null
                        if (old.phone) {
                            val id = phoneMatch[old.id] ?: continue
                            val m = write[id] ?: mine[id] ?: continue
                            val merged = MigrateRules.mergePhoneSong(m, plan.like, plan.library)
                            countChange(m, merged, plan, libraryOnly)
                            if (merged != m) write[id] = merged
                            continue
                        }
                        val fresh = MigrateRules.newSong(old, songArtists[old.id].orEmpty(), artists, plan.like, plan.library)
                        val m = mine[old.id]
                        if (m == null) {
                            write[old.id] = fresh
                            songsAdded++
                            if (plan.like != null) liked++ else if (libraryOnly) library++
                            for (aid in songArtists[old.id].orEmpty()) artists[aid]?.takeIf { !it.phone && it.name.isNotBlank() }?.let { artistRows[aid] = MigrateRules.artistRow(it) }
                        } else {
                            val merged = MigrateRules.mergeSong(m, fresh, plan.like, plan.library)
                            countChange(m, merged, plan, libraryOnly)
                            if (merged != m) write[old.id] = merged
                        }
                        stored += old.id
                    }
                    if (write.isNotEmpty()) target.upsertSongs(write.values.toList())
                    if (artistRows.isNotEmpty()) target.insertArtistsIfAbsent(artistRows.values.toList())
                }
            }
            advance(page.size.toLong())
        }
    }

    private fun countChange(before: SongEntity, after: SongEntity, plan: MigrateRules.SongPlan, libraryOnly: Boolean) {
        if (plan.like != null && before.likedAt == null && after.likedAt != null) {
            liked++
        } else if (libraryOnly && before.addedAt == null && after.addedAt != null && after.likedAt == null) {
            library++
        }
    }

    /** The Auvalys id of an old song, when it is stored now. */
    private fun resolve(oldId: String): String? = phoneMatch[oldId] ?: oldId.takeIf { it in stored }

    // ---- playlists

    private suspend fun movePlaylists(lists: List<OldPlaylist>) {
        step = MigrateStep.PLAYLISTS
        val mine = target.playlists()
        val byTitle = HashMap<String, MutableList<String>>()
        val taken = HashSet<String>()
        for (p in mine) {
            if (!p.id.startsWith("auto:") && !p.id.startsWith("stats:")) byTitle.getOrPut(MigrateRules.titleKey(p.title)) { ArrayList() } += p.id
            taken += p.id.removePrefix("VL")
            p.remoteId?.let { taken += it.removePrefix("VL") }
        }
        val songsOf = HashMap<String, List<String>>()
        for (p in lists) {
            currentCoroutineContext().ensureActive()
            val raw = reader.playlistEntries(p.id)
            val entries = raw.mapNotNull { e -> resolve(e.songId)?.let { it to e.setVideoId } }
            val remote = p.remoteId
            if (remote != null) {
                // a YouTube list: saved the way Auvalys saves one (its YouTube id, with the songs the backup has)
                if (remote !in taken) {
                    val created = p.savedAt ?: p.createdAt ?: now
                    val entity =
                        PlaylistEntity(
                            id = remote,
                            title = p.name.ifBlank { env.untitled },
                            thumbnailUrl = MigrateRules.webUrl(p.thumbnailUrl),
                            remoteId = remote,
                            editable = p.editable,
                            createdAt = created,
                            updatedAt = p.updatedAt ?: created,
                            remoteSongCount = p.remoteSongCount,
                        )
                    target.transaction { target.insertPlaylist(entity, entries.mapIndexed { i, (s, set) -> PlaylistSongEntity(remote, i, s, set, created) }) }
                    taken += remote
                    playlists++
                }
            } else {
                val name = p.name.ifBlank { env.untitled }
                val ids = entries.map { it.first }
                val lookup = HashMap<String, List<List<String>>>()
                for (candidate in MigrateRules.candidateNames(name)) {
                    val found = byTitle[MigrateRules.titleKey(candidate)].orEmpty()
                    lookup[candidate] = found.map { id -> songsOf[id] ?: target.playlistSongIds(id).also { songsOf[id] = it } }
                    if (found.isEmpty()) break
                }
                when (val choice = MigrateRules.chooseName(name, ids) { lookup[it].orEmpty() }) {
                    MigrateRules.NameChoice.Same -> {}
                    is MigrateRules.NameChoice.New -> {
                        val id = env.newPlaylistId()
                        val created = p.createdAt ?: now
                        val entity =
                            PlaylistEntity(
                                id = id,
                                title = choice.name,
                                thumbnailUrl = MigrateRules.webUrl(p.thumbnailUrl),
                                editable = true,
                                createdAt = created,
                                updatedAt = p.updatedAt ?: created,
                                importedFrom = IMPORTED_FROM,
                            )
                        target.transaction { target.insertPlaylist(entity, ids.mapIndexed { i, s -> PlaylistSongEntity(id, i, s, null, created) }) }
                        byTitle.getOrPut(MigrateRules.titleKey(choice.name)) { ArrayList() } += id
                        songsOf[id] = ids
                        playlists++
                    }
                }
            }
            advance(raw.size.toLong())
        }
    }

    // ---- saved albums, artists and podcasts

    private suspend fun moveSaved(artists: Map<String, OldArtist>) {
        step = MigrateStep.SAVED
        onProgress(step, fraction())
        for (part in artists.values.filter { it.savedAt != null && !it.phone && it.name.isNotBlank() }.chunked(PAGE)) {
            currentCoroutineContext().ensureActive()
            target.transaction {
                val mine = target.artists(part.map { it.id }).associateBy { it.id }
                val write = ArrayList<ArtistEntity>()
                for (a in part) {
                    val m = mine[a.id]
                    val merged = MigrateRules.mergeArtist(m, a)
                    if (m?.followedAt == null) artistsSaved++
                    if (merged != m) write += merged
                }
                if (write.isNotEmpty()) target.upsertArtists(write)
            }
        }
        val saved = reader.savedAlbums().filter { !it.phone && it.title.isNotBlank() && it.savedAt != null }
        val albumArtists = reader.albumArtists(saved.map { it.id })
        for (part in saved.chunked(PAGE)) {
            currentCoroutineContext().ensureActive()
            target.transaction {
                val mine = target.albums(part.map { it.id }).associateBy { it.id }
                val write = ArrayList<AlbumEntity>()
                for (a in part) {
                    val m = mine[a.id]
                    val merged = MigrateRules.mergeAlbum(m, a, albumArtists[a.id].orEmpty(), artists)
                    if (m?.savedAt == null) albums++
                    if (merged != m) write += merged
                }
                if (write.isNotEmpty()) target.upsertAlbums(write)
            }
        }
        val shows = reader.savedPodcasts().filter(MigrateRules::movablePodcast)
        for (part in shows.chunked(PAGE)) {
            target.transaction {
                val mine = target.podcasts(part.map { it.id }).associateBy { it.id }
                val write = ArrayList<PodcastEntity>()
                for (p in part) {
                    val m = mine[p.id]
                    val merged = MigrateRules.mergePodcast(m, p)
                    if (m?.savedAt == null) podcasts++
                    if (merged != m) write += merged
                }
                if (write.isNotEmpty()) target.upsertPodcasts(write)
            }
        }
    }

    // ---- history

    private suspend fun moveHistory(info: EventInfo) {
        step = MigrateStep.HISTORY
        val seconds = info.seconds
        for (page in reader.eventPages()) {
            currentCoroutineContext().ensureActive()
            val fromPage =
                page.mapNotNull { e ->
                    val id = resolve(e.songId) ?: return@mapNotNull null
                    val (at, ms) = MigrateRules.play(e, seconds, now) ?: return@mapNotNull null
                    PlayEventEntity(songId = id, startedAt = at, playedMs = ms)
                }.distinctBy { it.songId + "@" + it.startedAt }
            if (fromPage.isNotEmpty()) {
                target.transaction {
                    val known = target.playKeys(fromPage.map { it.startedAt }.distinct())
                    val removed = target.removedPlays(fromPage.map { it.songId }.distinct())
                    val fresh = fromPage.filter { p -> p.songId + "@" + p.startedAt !in known && p.songId + "@" + env.dayOf(p.startedAt) !in removed }
                    if (fresh.isNotEmpty()) {
                        target.insertPlays(fresh)
                        // the song's totals grow with its plays, as when Auvalys stores a play itself
                        for ((id, list) in fresh.groupBy { it.songId }) target.addPlays(id, list.size, list.sumOf { it.playedMs }, list.maxOf { it.startedAt })
                        plays += fresh.size
                    }
                }
            }
            advance(page.size.toLong())
        }
    }

    // ---- lyrics

    private suspend fun moveLyrics() {
        step = MigrateStep.LYRICS
        for (page in reader.lyricsPages()) {
            currentCoroutineContext().ensureActive()
            // phone songs only through their match; YouTube songs by id (stored now or played later)
            val rows = page.mapNotNull { l -> (phoneMatch[l.songId] ?: l.songId.takeIf { it !in phoneIds })?.let { it to l } }.distinctBy { it.first }
            if (rows.isNotEmpty()) {
                target.transaction {
                    val mine = target.lyrics(rows.map { it.first }).associateBy { it.songId }
                    val write =
                        rows.mapNotNull { (id, l) ->
                            val m = mine[id]
                            // lyrics the user has are never replaced; an empty "not found" mark may be
                            if (m != null && m.source != SourceNames.NOT_FOUND) return@mapNotNull null
                            val prefs = lyricPrefs[l.songId]
                            MigrateRules.lyricsEntity(id, l, prefs?.first ?: 0, prefs?.second ?: true, now)
                        }
                    if (write.isNotEmpty()) target.upsertLyrics(write)
                    lyrics += write.size
                }
            }
            advance(page.size.toLong())
        }
    }

    // ---- searches, recognition, aliases

    private suspend fun moveSearches() {
        step = MigrateStep.SEARCHES
        onProgress(step, fraction())
        val old = reader.searches()
        if (old.isEmpty()) return
        target.transaction {
            val mine = target.searchQueries().mapTo(HashSet()) { it.trim().lowercase() }
            val base = target.oldestSearch() ?: now
            // missing ones go after the user's own, in the old order (newest first)
            val fresh = old.map { it.trim() }.filter { it.isNotEmpty() && it.length <= 500 }.distinctBy { it.lowercase() }.filter { it.lowercase() !in mine }
            searches += target.insertSearches(fresh.mapIndexed { i, q -> SearchQueryEntity(q, base - 1 - i) })
        }
    }

    private suspend fun moveRecognitions() {
        step = MigrateStep.RECOGNIZED
        onProgress(step, fraction())
        val old = reader.recognitions()
        if (old.isEmpty()) return
        target.transaction {
            val keys = HashSet(target.recognitionKeys())
            val fresh = old.mapNotNull(MigrateRules::recognition).filter { keys.add(MigrateRules.recognitionKey(it.recognizedAt, it.title)) }
            for (part in fresh.chunked(PAGE)) target.insertRecognitions(part)
            recognized += fresh.size
        }
    }

    /** Auvalys's own aliases win; the old ones fill in the rest. */
    private suspend fun mergeAliases() {
        if (aliases.isEmpty()) return
        val mine = target.aliases() ?: return
        val merged = LinkedHashMap(aliases).apply { putAll(mine) }
        if (merged != mine) {
            target.saveAliases(merged)
            aliasesAdded = merged.size - mine.size
        }
    }

    private fun advance(n: Long) {
        done += n
        onProgress(step, fraction())
    }

    private fun fraction(): Float = (done.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)

    companion object {
        private const val PAGE = 500

        /** [PlaylistEntity.importedFrom] of the lists made here. */
        const val IMPORTED_FROM = "auralys"
    }
}
