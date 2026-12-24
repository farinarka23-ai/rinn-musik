package com.auvalys.music.feature.account.auvalys

import com.auvalys.engine.lyrics.SourceNames
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.LyricsEntity
import com.auvalys.music.core.db.LyricsPickEntity
import com.auvalys.music.core.db.PinEntity
import com.auvalys.music.core.db.PlayEventEntity
import com.auvalys.music.core.db.PlayRemovalEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistSongEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.feature.backup.MigrateRules
import com.auvalys.music.feature.backup.MigrateStep
import com.auvalys.music.feature.backup.MigrateTarget
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeToSequence
import kotlinx.serialization.json.longOrNull
import java.io.InputStream

/**
 * Where a restore writes: the app's database ([RoomCloudTarget]), plain maps in the tests. The "Pindahkan dari
 * Auralys" target ([MigrateTarget]: songs, playlists, plays, lyrics, aliases ... with its insert-if-missing rules) plus
 * what only an Auvalys backup has. Never a schema change, never a delete.
 */
internal interface CloudTarget : MigrateTarget {
    /** Stored plays of a song that start in [from, to). */
    suspend fun countPlays(songId: String, from: Long, to: Long): Int

    suspend fun insertRemovals(rows: List<PlayRemovalEntity>)

    suspend fun picks(songIds: List<String>): List<LyricsPickEntity>

    suspend fun insertPicks(rows: List<LyricsPickEntity>)

    suspend fun pinIds(): Set<String>

    suspend fun insertPins(rows: List<PinEntity>)

    /** Writes the backup's settings (`[{"k","t","v"}]`, secrets refused again); returns how many were written. */
    suspend fun applySettings(prefsArray: String): Int

    /** Adds the backup's equalizer presets and profiles; with [curve] also its curve and switch. */
    suspend fun mergeEqualizer(eqJson: String, curve: Boolean)

    suspend fun streakRecoveries(): Set<String>

    suspend fun saveStreakRecoveries(recoveries: Set<String>)

    /** Local epoch day up to which the user cleared the listening history (-1 = never). */
    suspend fun clearedUpToDay(): Long
}

/** What a restore added (never what was already there). */
internal data class CloudRestoreResult(
    val playlists: Int = 0,
    val liked: Int = 0,
    val library: Int = 0,
    val plays: Int = 0,
    val albums: Int = 0,
    val artists: Int = 0,
    val podcasts: Int = 0,
    val lyrics: Int = 0,
    val settings: Int = 0,
    val songsAdded: Int = 0,
) {
    val nothingNew: Boolean get() = playlists + liked + library + plays + albums + artists + podcasts + lyrics + settings == 0
}

/** The clock and ids of a restore (fixed in the tests). */
internal class CloudRestoreEnv(
    val now: Long,
    /** Local epoch day of a time (play removals and "Clear listen history" are kept per day). */
    val dayOf: (Long) -> Long,
    val newPlaylistId: () -> String,
    val untitled: String,
)

/** A backup that cannot be read: not this format, a newer format, or cut off. */
internal class CloudBrokenException(val newer: Boolean = false) : Exception(if (newer) "newer backup format" else "broken backup")

/** Pure rules of the account restore (tested). Merging follows "Pindahkan dari Auralys" (FEATURES 30.7). */
internal object CloudRules {
    /** The phone counts as (nearly) empty: a restore is offered and its settings are applied without asking. */
    fun nearlyEmpty(c: LocalCounts): Boolean = c.liked <= 5 && c.library <= 10 && c.ownPlaylists <= 1 && c.plays <= 50

    /** Names for a restored playlist whose name the user already gave other songs: "Santai", "Santai (2)", ... */
    fun candidateNames(name: String): Sequence<String> = sequenceOf(name) + (2..999).asSequence().map { "$name ($it)" }

    private fun cleanId(id: String?): String? = id?.takeIf { it.isNotBlank() && it.length <= 200 && it.none { c -> c.isISOControl() } }

    fun song(o: JsonObject): SongEntity? {
        val id = cleanId(o.s("id")) ?: return null
        return SongEntity(
            id = id,
            title = o.s("t").orEmpty().take(1000),
            artistNames = o.s("an").orEmpty().take(1000),
            artistIds = o.s("ai").orEmpty().take(1000),
            albumId = cleanId(o.s("al")),
            albumTitle = o.s("alt")?.take(1000),
            durationSec = o.n("d")?.takeIf { it in 1L..86_400L }?.toInt(),
            thumbnailUrl = CloudFormat.web(o.s("th")),
            explicit = o.b("x"),
            isVideo = o.b("v"),
            likedAt = o.n("lk")?.takeIf { it > 0 },
            addedAt = o.n("ad")?.takeIf { it > 0 },
            blocked = o.b("b"),
            uploaded = o.b("u"),
            episode = o.b("e"),
        )
    }

    /** An existing song with what the backup adds: the user's own fields stay; marks are kept when either side has them. */
    fun mergeSong(mine: SongEntity, fresh: SongEntity): SongEntity =
        MigrateRules.mergeSong(mine, fresh, fresh.likedAt, fresh.addedAt).copy(
            blocked = mine.blocked || fresh.blocked,
            uploaded = mine.uploaded || fresh.uploaded,
            episode = mine.episode || fresh.episode,
        )

    fun mergePhoneSong(mine: SongEntity, fresh: SongEntity): SongEntity =
        MigrateRules.mergePhoneSong(mine, fresh.likedAt, fresh.addedAt).copy(blocked = mine.blocked || fresh.blocked)

    fun artist(o: JsonObject): ArtistEntity? {
        val id = cleanId(o.s("id")) ?: return null
        val name = o.s("n")?.takeIf { it.isNotBlank() } ?: return null
        return ArtistEntity(id = id, name = name.take(500), thumbnailUrl = CloudFormat.web(o.s("th")), isChannel = o.b("ch"), followedAt = o.n("f")?.takeIf { it > 0 }, podcastChannel = o.b("pc"))
    }

    fun mergeArtist(mine: ArtistEntity?, a: ArtistEntity): ArtistEntity =
        mine?.copy(
            name = mine.name.ifBlank { a.name },
            thumbnailUrl = mine.thumbnailUrl ?: a.thumbnailUrl,
            followedAt = mine.followedAt ?: a.followedAt,
            podcastChannel = mine.podcastChannel || a.podcastChannel,
        ) ?: a

    fun album(o: JsonObject): AlbumEntity? {
        val id = cleanId(o.s("id")) ?: return null
        val title = o.s("t")?.takeIf { it.isNotBlank() } ?: return null
        return AlbumEntity(
            id = id,
            title = title.take(1000),
            artistNames = o.s("an").orEmpty().take(1000),
            artistIds = o.s("ai").orEmpty().take(1000),
            year = o.n("y")?.takeIf { it in 1L..3000L }?.toInt(),
            thumbnailUrl = CloudFormat.web(o.s("th")),
            playlistId = cleanId(o.s("pl")),
            songCount = o.n("sc")?.takeIf { it in 0L..100_000L }?.toInt(),
            savedAt = o.n("s")?.takeIf { it > 0 },
            uploaded = o.b("up"),
        )
    }

    fun mergeAlbum(mine: AlbumEntity?, a: AlbumEntity): AlbumEntity {
        if (mine == null) return a
        val namesEmpty = mine.artistNames.isBlank()
        return mine.copy(
            title = mine.title.ifBlank { a.title },
            artistNames = if (namesEmpty) a.artistNames else mine.artistNames,
            artistIds = if (mine.artistIds.isEmpty() && (namesEmpty || mine.artistNames == a.artistNames)) a.artistIds else mine.artistIds,
            year = mine.year ?: a.year,
            thumbnailUrl = mine.thumbnailUrl ?: a.thumbnailUrl,
            playlistId = mine.playlistId ?: a.playlistId,
            songCount = mine.songCount ?: a.songCount,
            savedAt = mine.savedAt ?: a.savedAt,
        )
    }

    fun podcast(o: JsonObject): PodcastEntity? {
        val id = cleanId(o.s("id")) ?: return null
        val title = o.s("t")?.takeIf { it.isNotBlank() } ?: return null
        return PodcastEntity(
            id = id,
            title = title.take(1000),
            author = o.s("au")?.take(500),
            thumbnailUrl = CloudFormat.web(o.s("th")),
            channelId = cleanId(o.s("ch")),
            savedAt = o.n("s")?.takeIf { it > 0 },
            episodeCount = o.n("ec")?.takeIf { it in 0L..1_000_000L }?.toInt(),
        )
    }

    fun mergePodcast(mine: PodcastEntity?, p: PodcastEntity): PodcastEntity =
        mine?.copy(
            title = mine.title.ifBlank { p.title },
            author = mine.author ?: p.author,
            thumbnailUrl = mine.thumbnailUrl ?: p.thumbnailUrl,
            channelId = mine.channelId ?: p.channelId,
            savedAt = mine.savedAt ?: p.savedAt,
            episodeCount = mine.episodeCount ?: p.episodeCount,
        ) ?: p

    /**
     * The start times of [count] condensed plays of a song in [month]: spread over the days of that month the backup
     * had plays on ([days], UTC epoch days; the 1st when none), from 12:00 UTC on. Always the same for the same song
     * and month, so a second restore finds them again.
     */
    fun condensedTimes(songId: String, month: Int, count: Int, days: List<Long>): LongArray {
        val list = days.ifEmpty { listOf(CloudTime.day(CloudTime.monthStart(month))) }
        val h = songId.hashCode() and 0x7fffffff
        val out = LongArray(count.coerceAtLeast(0))
        for (j in out.indices) {
            val d = list[(j + h) % list.size]
            val slot = j / list.size
            out[j] = d * CloudTime.DAY_MS + 12 * 3_600_000L + (slot * 61_000L) % (11 * 3_600_000L) + (h % 50) * 1000L
        }
        return out
    }
}

/** How full this phone is (the restore offer and whether settings are applied without asking). */
data class LocalCounts(val liked: Int, val library: Int, val ownPlaylists: Int, val plays: Int)

// ---- record fields

internal fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.n(k: String): Long? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

internal fun JsonObject.b(k: String): Boolean = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true

internal fun JsonObject.longs(k: String): LongArray? {
    val a = this[k] as? JsonArray ?: return null
    return LongArray(a.size) { (a[it] as? JsonPrimitive)?.longOrNull ?: 0L }
}

/** Reads a backup's records one by one from its (gunzipped) JSON. */
internal object CloudReader {
    private val json = Json { ignoreUnknownKeys = true }

    @OptIn(ExperimentalSerializationApi::class)
    fun records(input: InputStream): Sequence<JsonObject> =
        json.decodeToSequence(input, JsonElement.serializer(), DecodeSequenceMode.ARRAY_WRAPPED).map { it as? JsonObject ?: throw CloudBrokenException() }

    /** The head of a backup, or null when it is not one. */
    fun head(input: InputStream): CloudHead? = runCatching { CloudHead.of(records(input).firstOrNull()) }.getOrNull()
}

/**
 * Merges an account backup into the app (AKUN-AUVALYS.md section 3, "Restore"): nothing the user has is replaced or
 * deleted, only missing rows added and empty fields filled, with the rules of "Pindahkan dari Auralys" (FEATURES 30.7).
 * Rows are written in batches of at most 500, each one transaction; a restore that stops keeps what it wrote, and the
 * same backup restored again adds nothing (songs and playlists by id, plays by song and start time, condensed plays by
 * song and month). Settings are written only with [applySettings].
 */
internal class CloudRestorer(
    private val target: CloudTarget,
    private val env: CloudRestoreEnv,
    private val applySettings: Boolean,
    private val onProgress: (MigrateStep, Float) -> Unit = { _, _ -> },
) {
    private val idOf = ArrayList<String?>()
    private var total = 1L
    private var done = 0L
    private var step = MigrateStep.PREPARING
    private var cleared: Long? = null
    private var sawEnd = false

    private var playlists = 0
    private var liked = 0
    private var library = 0
    private var plays = 0
    private var albums = 0
    private var artists = 0
    private var podcasts = 0
    private var lyrics = 0
    private var settings = 0
    private var songsAdded = 0

    private val songBatch = ArrayList<Pair<Int, SongEntity>>()
    private val playBatch = ArrayList<PlayEventEntity>()
    private val lyricBatch = ArrayList<JsonObject>()
    private val pickBatch = ArrayList<LyricsPickEntity>()
    private val artistBatch = ArrayList<ArtistEntity>()
    private val albumBatch = ArrayList<AlbumEntity>()
    private val podcastBatch = ArrayList<PodcastEntity>()
    private val pinBatch = ArrayList<PinEntity>()

    /** Condensed plays (song number, month, count, played ms), merged once the days of the old months are known. */
    private val old = ArrayList<LongArray>()
    private var oldDays: List<Long> = emptyList()

    private var phoneIndex: Map<String, List<SongEntity>>? = null
    private var myPlaylists: MyPlaylists? = null

    suspend fun run(records: Sequence<JsonObject>): CloudRestoreResult {
        onProgress(MigrateStep.PREPARING, 0f)
        var first = true
        for (o in records) {
            currentCoroutineContext().ensureActive()
            if (first) {
                first = false
                val head = CloudHead.of(o) ?: throw CloudBrokenException()
                if (head.version > CloudFormat.VERSION) throw CloudBrokenException(newer = true)
                total = (head.counts.songs + head.counts.plays + head.counts.playlists + head.counts.lyrics + 10).toLong()
                continue
            }
            val kind = o.s("k") ?: continue
            // every later record may point at a song: the songs read so far are written first. The other batches
            // fill up across records (plays of many songs go in one transaction) and are written at the end.
            if (kind != CloudFormat.SONG) flushSongs()
            handle(kind, o)
        }
        if (first) throw CloudBrokenException()
        flushAll()
        mergeOld()
        if (!sawEnd) throw CloudBrokenException()
        onProgress(step, 1f)
        return CloudRestoreResult(playlists, liked, library, plays, albums, artists, podcasts, lyrics, settings, songsAdded)
    }

    private suspend fun handle(kind: String, o: JsonObject) {
        when (kind) {
            CloudFormat.SETTINGS -> if (applySettings) (o["prefs"] as? JsonArray)?.let { applyPrefs(it) }
            CloudFormat.ALIASES -> mergeAliases(o)
            CloudFormat.EQ -> (o["data"] as? JsonObject)?.let { target.mergeEqualizer(it.toString(), applySettings) }
            CloudFormat.STREAK -> mergeStreak(o)
            CloudFormat.ARTIST -> CloudRules.artist(o)?.let { artistBatch += it; if (artistBatch.size >= PAGE) flushSaved() }
            CloudFormat.ALBUM -> CloudRules.album(o)?.let { albumBatch += it; if (albumBatch.size >= PAGE) flushSaved() }
            CloudFormat.PODCAST -> CloudRules.podcast(o)?.let { podcastBatch += it; if (podcastBatch.size >= PAGE) flushSaved() }
            CloudFormat.SONG -> {
                step = MigrateStep.SONGS
                val i = (o.n("i") ?: idOf.size.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                // numbers come in order; a number already used is a broken record, a gap leaves empty places
                if (i < idOf.size || i > idOf.size + MAX_GAP) return
                while (idOf.size < i) idOf += null
                idOf += null
                CloudRules.song(o)?.let { songBatch += i to it }
                if (songBatch.size >= PAGE) flushSongs()
            }
            CloudFormat.PLAYLIST -> restorePlaylist(o)
            CloudFormat.PLAYS -> addPlays(o)
            CloudFormat.OLD -> {
                val i = o.n("s") ?: return
                val m = o.longs("m") ?: return
                var j = 0
                while (j + 2 < m.size) {
                    old += longArrayOf(i, m[j], m[j + 1], m[j + 2])
                    j += 3
                }
            }
            CloudFormat.DAYS -> {
                val d = o.longs("d") ?: return
                var acc = 0L
                oldDays = d.mapIndexed { i, v -> (if (i == 0) v else acc + v).also { acc = it } }
            }
            CloudFormat.REMOVED -> addRemovals(o)
            CloudFormat.LYRICS -> {
                step = MigrateStep.LYRICS
                lyricBatch += o
                if (lyricBatch.size >= PAGE) flushLyrics()
            }
            CloudFormat.PICK -> {
                val id = song(o.n("s")) ?: return
                val src = o.s("src")?.takeIf { it.isNotBlank() && it.length <= 64 } ?: return
                pickBatch += LyricsPickEntity(id, src, o.n("at") ?: env.now)
                if (pickBatch.size >= PAGE) flushPicks()
            }
            CloudFormat.PIN -> pin(o)?.let { pinBatch += it }
            CloudFormat.END -> sawEnd = true
            else -> {} // a kind of a later format: skipped
        }
    }

    private fun song(i: Long?): String? = i?.toInt()?.let { idOf.getOrNull(it) }

    /** The backup's settings, again without secrets, this phone's own state and the keys merged on their own. */
    private suspend fun applyPrefs(list: JsonArray) {
        val kept =
            list.filter { e ->
                val k = (e as? JsonObject)?.s("k")
                k != null && CloudFormat.userSetting(k) && k !in CloudFormat.OWN_KEYS
            }
        if (kept.isNotEmpty()) settings += target.applySettings(JsonArray(kept).toString())
    }

    private suspend fun flushAll() {
        flushSongs()
        flushSaved()
        flushPlays()
        flushLyrics()
        flushPicks()
        flushPins()
    }

    // ---- songs

    private suspend fun flushSongs() {
        if (songBatch.isEmpty()) return
        val batch = ArrayList(songBatch)
        songBatch.clear()
        if (batch.any { it.second.id.startsWith(PHONE) } && phoneIndex == null) phoneIndex = target.phoneSongs().groupBy { MigrateRules.fold(it.title) }
        target.transaction {
            val ids = batch.map { it.second.id }.distinct()
            val mine = HashMap<String, SongEntity>()
            for (part in ids.chunked(PAGE)) target.songs(part).associateByTo(mine) { it.id }
            val write = LinkedHashMap<String, SongEntity>()
            for ((i, s) in batch) {
                if (s.id.startsWith(PHONE)) {
                    // a phone file: the same file on this phone (same id and title), else one with that title and length
                    val same = mine[s.id]?.takeIf { MigrateRules.fold(it.title) == MigrateRules.fold(s.title) }?.id
                    val id = same ?: phoneIndex?.let { MigrateRules.matchPhoneSong(s.title, s.durationSec, it) } ?: continue
                    val m = write[id] ?: mine[id] ?: target.songs(listOf(id)).firstOrNull() ?: continue
                    val merged = CloudRules.mergePhoneSong(m, s)
                    count(m, merged)
                    if (merged != m) write[id] = merged
                    idOf[i] = id
                    continue
                }
                val m = write[s.id] ?: mine[s.id]
                if (m == null) {
                    write[s.id] = s
                    songsAdded++
                    if (s.likedAt != null) liked++ else if (s.addedAt != null) library++
                } else {
                    val merged = CloudRules.mergeSong(m, s)
                    count(m, merged)
                    if (merged != m) write[s.id] = merged
                }
                idOf[i] = s.id
            }
            if (write.isNotEmpty()) target.upsertSongs(write.values.toList())
        }
        advance(batch.size.toLong())
    }

    private fun count(before: SongEntity, after: SongEntity) {
        if (before.likedAt == null && after.likedAt != null) liked++ else if (before.addedAt == null && after.addedAt != null && after.likedAt == null) library++
    }

    // ---- saved artists, albums, podcasts

    private suspend fun flushSaved() {
        if (artistBatch.isNotEmpty()) {
            val part = ArrayList(artistBatch)
            artistBatch.clear()
            target.transaction {
                val mine = target.artists(part.map { it.id }).associateBy { it.id }
                val write = ArrayList<ArtistEntity>()
                for (a in part) {
                    val m = mine[a.id]
                    val merged = CloudRules.mergeArtist(m, a)
                    if (m?.followedAt == null && merged.followedAt != null) artists++
                    if (merged != m) write += merged
                }
                if (write.isNotEmpty()) target.upsertArtists(write)
            }
        }
        if (albumBatch.isNotEmpty()) {
            val part = ArrayList(albumBatch)
            albumBatch.clear()
            target.transaction {
                val mine = target.albums(part.map { it.id }).associateBy { it.id }
                val write = ArrayList<AlbumEntity>()
                for (a in part) {
                    val m = mine[a.id]
                    val merged = CloudRules.mergeAlbum(m, a)
                    if (m?.savedAt == null && merged.savedAt != null) albums++
                    if (merged != m) write += merged
                }
                if (write.isNotEmpty()) target.upsertAlbums(write)
            }
        }
        if (podcastBatch.isNotEmpty()) {
            val part = ArrayList(podcastBatch)
            podcastBatch.clear()
            target.transaction {
                val mine = target.podcasts(part.map { it.id }).associateBy { it.id }
                val write = ArrayList<PodcastEntity>()
                for (p in part) {
                    val m = mine[p.id]
                    val merged = CloudRules.mergePodcast(m, p)
                    if (m?.savedAt == null && merged.savedAt != null) podcasts++
                    if (merged != m) write += merged
                }
                if (write.isNotEmpty()) target.upsertPodcasts(write)
            }
        }
    }

    // ---- playlists

    private class MyPlaylists(val ids: HashSet<String>, val byTitle: HashMap<String, MutableList<String>>, val songsOf: HashMap<String, List<String>>)

    private suspend fun playlistsHere(): MyPlaylists {
        myPlaylists?.let { return it }
        val ids = HashSet<String>()
        val byTitle = HashMap<String, MutableList<String>>()
        for (p in target.playlists()) {
            ids += p.id
            ids += p.id.removePrefix("VL")
            p.remoteId?.let { ids += it; ids += it.removePrefix("VL") }
            if (!CloudFormat.generatedPlaylist(p.id)) byTitle.getOrPut(MigrateRules.titleKey(p.title)) { ArrayList() } += p.id
        }
        return MyPlaylists(ids, byTitle, HashMap()).also { myPlaylists = it }
    }

    private suspend fun restorePlaylist(o: JsonObject) {
        step = MigrateStep.PLAYLISTS
        val id = o.s("id")?.takeIf { it.isNotBlank() && it.length <= 200 && !CloudFormat.generatedPlaylist(it) } ?: return
        val here = playlistsHere()
        val refs = o.longs("s") ?: LongArray(0)
        val songIds = refs.toList().mapNotNull { song(it) }
        val remote = o.s("r")?.takeIf { it.isNotBlank() }
        val created = o.n("c")?.takeIf { it > 0 } ?: env.now
        val updated = o.n("up")?.takeIf { it > 0 } ?: created
        val title = o.s("t")?.takeIf { it.isNotBlank() }?.take(500) ?: env.untitled
        advance(1)
        if (remote != null) {
            // a YouTube list: saved the way Auvalys saves one, unless the app already has it
            if (id in here.ids || remote in here.ids || remote.removePrefix("VL") in here.ids) return
            val entity =
                PlaylistEntity(
                    id = id,
                    title = title,
                    author = o.s("au")?.take(500),
                    thumbnailUrl = CloudFormat.web(o.s("th")),
                    remoteId = remote,
                    editable = o["ed"]?.let { (it as? JsonPrimitive)?.booleanOrNull } ?: false,
                    pinned = o.b("pn"),
                    createdAt = created,
                    updatedAt = updated,
                    importedFrom = o.s("im")?.take(40),
                    remoteSongCount = o.n("rc")?.takeIf { it in 0L..1_000_000L }?.toInt(),
                )
            target.transaction { target.insertPlaylist(entity, songIds.mapIndexed { i, s -> PlaylistSongEntity(id, i, s, null, created) }) }
            here.ids += id
            here.ids += remote
            playlists++
            return
        }
        // the user's own list: by its id first (a second restore finds it), then by name and songs
        if (id in here.ids) return
        val lookup = HashMap<String, List<List<String>>>()
        for (candidate in CloudRules.candidateNames(title)) {
            val found = here.byTitle[MigrateRules.titleKey(candidate)].orEmpty()
            lookup[candidate] = found.map { pid -> here.songsOf[pid] ?: target.playlistSongIds(pid).also { here.songsOf[pid] = it } }
            if (found.isEmpty()) break
        }
        when (val choice = MigrateRules.chooseName(title, songIds, CloudRules.candidateNames(title)) { lookup[it].orEmpty() }) {
            MigrateRules.NameChoice.Same -> {}
            is MigrateRules.NameChoice.New -> {
                val newId = if (id.startsWith(PHONE)) id else env.newPlaylistId()
                val entity =
                    PlaylistEntity(
                        id = newId,
                        title = choice.name,
                        author = o.s("au")?.take(500),
                        thumbnailUrl = CloudFormat.web(o.s("th")),
                        editable = true,
                        pinned = o.b("pn"),
                        createdAt = created,
                        updatedAt = updated,
                        importedFrom = o.s("im")?.take(40),
                    )
                target.transaction { target.insertPlaylist(entity, songIds.mapIndexed { i, s -> PlaylistSongEntity(newId, i, s, null, created) }) }
                here.ids += newId
                here.ids += id
                here.byTitle.getOrPut(MigrateRules.titleKey(choice.name)) { ArrayList() } += newId
                here.songsOf[newId] = songIds
                playlists++
            }
        }
    }

    // ---- history

    private suspend fun clearedDay(): Long = cleared ?: target.clearedUpToDay().also { cleared = it }

    private suspend fun addPlays(o: JsonObject) {
        step = MigrateStep.HISTORY
        val i = o.n("s") ?: return
        val p = o.longs("p") ?: return
        val id = song(i)
        var at = 0L
        var j = 0
        while (j + 1 < p.size) {
            at = if (j == 0) p[0] else at + p[j]
            val ms = p[j + 1]
            j += 2
            if (id != null) playBatch += PlayEventEntity(songId = id, startedAt = at, playedMs = ms.coerceIn(0L, MAX_PLAY_MS))
        }
        if (id == null) advance((p.size / 2).toLong())
        if (playBatch.size >= PAGE) flushPlays()
    }

    private suspend fun flushPlays() {
        if (playBatch.isEmpty()) return
        val batch = ArrayList(playBatch)
        playBatch.clear()
        insertPlays(batch)
        advance(batch.size.toLong())
    }

    /** Inserts the plays that are not stored yet; returns how many were. */
    private suspend fun insertPlays(list: List<PlayEventEntity>): Int {
        val cut = clearedDay()
        val wanted = list.filter { it.startedAt > 0 && it.startedAt <= env.now + CloudTime.DAY_MS && env.dayOf(it.startedAt) > cut }.distinctBy { it.songId + "@" + it.startedAt }
        if (wanted.isEmpty()) return 0
        return target.transaction {
            val known = target.playKeys(wanted.map { it.startedAt }.distinct())
            val removed = target.removedPlays(wanted.map { it.songId }.distinct())
            val fresh = wanted.filter { p -> p.songId + "@" + p.startedAt !in known && p.songId + "@" + env.dayOf(p.startedAt) !in removed }
            if (fresh.isNotEmpty()) {
                target.insertPlays(fresh)
                // the song's totals grow with its plays, as when Auvalys stores a play itself
                for ((id, l) in fresh.groupBy { it.songId }) target.addPlays(id, l.size, l.sumOf { it.playedMs }, l.maxOf { it.startedAt })
                plays += fresh.size
            }
            fresh.size
        }
    }

    /**
     * Condensed plays: per song and month only as many as are missing there, at the same made-up times every time
     * ([CloudRules.condensedTimes]), so a phone that still has the real plays gets nothing doubled.
     */
    private suspend fun mergeOld() {
        if (old.isEmpty()) return
        step = MigrateStep.HISTORY
        val byMonth = oldDays.groupBy { CloudTime.monthOfDay(it) }
        for (part in old.chunked(100)) {
            currentCoroutineContext().ensureActive()
            for (e in part) {
                val id = song(e[0]) ?: continue
                val month = e[1].toInt()
                val count = e[2].toInt().coerceIn(0, 100_000)
                val ms = e[3].coerceAtLeast(0L)
                if (count == 0) continue
                val from = CloudTime.monthStart(month)
                val to = CloudTime.monthStart(month + 1)
                val need = count - target.countPlays(id, from, to)
                if (need > 0) {
                    val times = CloudRules.condensedTimes(id, month, count, byMonth[month].orEmpty())
                    val each = ms / count
                    val known = target.playKeys(times.distinct())
                    val add = times.distinct().filter { "$id@$it" !in known }.take(need).map { PlayEventEntity(songId = id, startedAt = it, playedMs = each) }
                    for (chunk in add.chunked(PAGE)) insertPlays(chunk)
                }
                advance(count.toLong())
            }
        }
        old.clear()
    }

    private suspend fun addRemovals(o: JsonObject) {
        val r = o.longs("r") ?: return
        val rows = ArrayList<PlayRemovalEntity>()
        var j = 0
        while (j + 2 < r.size) {
            val id = song(r[j])
            if (id != null) rows += PlayRemovalEntity(songId = id, day = r[j + 1], at = r[j + 2])
            j += 3
        }
        if (rows.isEmpty()) return
        target.transaction {
            val have = target.removedPlays(rows.map { it.songId }.distinct())
            val fresh = rows.filter { it.songId + "@" + it.day !in have }.distinctBy { it.songId + "@" + it.day }
            if (fresh.isNotEmpty()) target.insertRemovals(fresh)
        }
    }

    // ---- lyrics, picks, pins

    private suspend fun flushLyrics() {
        if (lyricBatch.isEmpty()) return
        val batch = ArrayList(lyricBatch)
        lyricBatch.clear()
        val rows = batch.mapNotNull { o -> song(o.n("s"))?.let { it to o } }.distinctBy { it.first }
        if (rows.isNotEmpty()) {
            target.transaction {
                val mine = target.lyrics(rows.map { it.first }).associateBy { it.songId }
                val write = ArrayList<LyricsEntity>()
                for ((id, o) in rows) {
                    val offset = (o.n("o") ?: 0L).coerceIn(-MigrateRules.MAX_OFFSET_MS.toLong(), MigrateRules.MAX_OFFSET_MS.toLong()).toInt()
                    val romanize = !o.b("nr")
                    val m = mine[id]
                    val synced = o.s("sy")?.takeIf { it.isNotBlank() }
                    val plain = o.s("pl")?.takeIf { it.isNotBlank() }
                    if (o.b("pin") && (synced != null || plain != null)) {
                        // hand-made lyrics come back unless the song has lyrics now
                        if (m == null || m.source == SourceNames.NOT_FOUND) {
                            val source = o.s("src")?.takeIf { it.isNotBlank() && it != SourceNames.NOT_FOUND } ?: SourceNames.MANUAL
                            write += LyricsEntity(songId = id, source = source, synced = synced, plain = if (synced != null) null else plain, offsetMs = if (m != null && m.offsetMs != 0) m.offsetMs else offset, pinned = true, fetchedAt = env.now, romanize = (m?.romanize ?: true) && romanize)
                        }
                        continue
                    }
                    if (m == null) {
                        // no lyrics here yet: a "not found" row carries the timing and the switch until lyrics are found
                        write += LyricsEntity(songId = id, source = SourceNames.NOT_FOUND, offsetMs = offset, fetchedAt = 0L, romanize = romanize)
                    } else {
                        val next = m.copy(offsetMs = if (m.offsetMs == 0) offset else m.offsetMs, romanize = m.romanize && romanize)
                        if (next != m) write += next
                    }
                }
                if (write.isNotEmpty()) target.upsertLyrics(write)
                lyrics += write.size
            }
        }
        advance(batch.size.toLong())
    }

    private suspend fun flushPicks() {
        if (pickBatch.isEmpty()) return
        val batch = pickBatch.distinctBy { it.songId }
        pickBatch.clear()
        target.transaction {
            val have = target.picks(batch.map { it.songId }).mapTo(HashSet()) { it.songId }
            val fresh = batch.filter { it.songId !in have }
            if (fresh.isNotEmpty()) target.insertPicks(fresh)
        }
    }

    private fun pin(o: JsonObject): PinEntity? {
        val id = o.s("id")?.takeIf { it.isNotBlank() && it.length <= 300 } ?: return null
        val type = o.s("ty")?.takeIf { it in PIN_TYPES } ?: return null
        val targetId = o.s("tg")?.takeIf { it.isNotBlank() && it.length <= 200 } ?: return null
        return PinEntity(id, type, targetId, o.s("t").orEmpty().take(500), o.s("st")?.take(500), CloudFormat.web(o.s("th")), o.b("x"), o.n("c") ?: 0L)
    }

    private suspend fun flushPins() {
        if (pinBatch.isEmpty()) return
        val batch = pinBatch.distinctBy { it.id }
        pinBatch.clear()
        val have = target.pinIds()
        val fresh = batch.filter { it.id !in have }
        if (fresh.isNotEmpty()) target.transaction { target.insertPins(fresh) }
    }

    // ---- data kept in the settings store

    /** The user's own aliases win; the backup's fill in the rest. */
    private suspend fun mergeAliases(o: JsonObject) {
        val m = o["m"] as? JsonObject ?: return
        val theirs = LinkedHashMap<String, String>()
        for ((k, v) in m) (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { if (k.isNotBlank() && it.isNotBlank()) theirs[k] = it }
        if (theirs.isEmpty()) return
        val mine = target.aliases() ?: return
        val merged = LinkedHashMap(theirs).apply { putAll(mine) }
        if (merged != mine) target.saveAliases(merged)
    }

    private suspend fun mergeStreak(o: JsonObject) {
        val r = (o["r"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf { s -> s.length <= 40 } } ?: return
        if (r.isEmpty()) return
        val mine = target.streakRecoveries()
        val merged = mine + r
        if (merged != mine) target.saveStreakRecoveries(merged)
    }

    private fun advance(n: Long) {
        done += n
        onProgress(step, (done.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 0.99f))
    }

    companion object {
        private const val PAGE = 500
        private const val PHONE = "local:"
        private const val MAX_PLAY_MS = 6L * 60 * 60 * 1000
        private const val MAX_GAP = 1000
        private val PIN_TYPES = setOf("song", "album", "artist", "playlist", "local_playlist")
    }
}
