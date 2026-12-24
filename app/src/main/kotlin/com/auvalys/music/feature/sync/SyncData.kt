package com.auvalys.music.feature.sync

import android.util.Log
import androidx.room.withTransaction
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.PlayEventEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistSongEntity
import com.auvalys.music.core.db.SearchQueryEntity
import com.auvalys.music.core.db.SongEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

internal const val TAG = "AuvalysSync"

private fun isPhoneFile(id: String) = id.startsWith("local:")

/** YouTube's own liked list and lists the app maintains by itself are not "the user's own playlists". */
private fun isOwnPlaylist(p: PlaylistEntity): Boolean {
    if (!p.editable) return false
    val remote = p.remoteId?.removePrefix("VL")
    if (p.id == "LM" || p.id == "VLLM" || remote == "LM") return false
    return !(p.id.startsWith("auto:") || p.id.startsWith("stats:"))
}

/** Reads what the phone sends to the PC. */
internal class PhoneDataReader(private val graph: AppGraph) {
    suspend fun read(): SyncSnapshot =
        withContext(Dispatchers.IO) {
            val dao = graph.db.sync()
            val songs =
                dao.referencedSongs().map { s ->
                    SyncSong(
                        id = s.id,
                        title = s.title,
                        artists = s.artistNames,
                        artistId = s.artistIds.split(',').map { it.trim() }.firstOrNull { it.isNotEmpty() }?.takeIf { it.startsWith("UC") },
                        album = s.albumTitle,
                        albumId = s.albumId,
                        durationSec = s.durationSec,
                        thumbnail = s.thumbnailUrl,
                    )
                }
            val liked = dao.likedSongs().mapNotNull { s -> s.likedAt?.let { SyncLike(s.id, it) } }
            val allPlaylists = dao.playlists()
            val playlists =
                allPlaylists.filter(::isOwnPlaylist).map { p ->
                    SyncPlaylist(
                        syncId = p.id,
                        name = p.title,
                        createdAt = p.createdAt.takeIf { it > 0 },
                        songIds = dao.entries(p.id).map { it.songId }.filterNot(::isPhoneFile),
                        browseId = p.remoteId?.takeIf { it.isNotBlank() }?.let { if (it.startsWith("VL")) it else "VL$it" },
                    )
                }
            val saved = ArrayList<SyncSaved>()
            dao.savedAlbums().forEach { a ->
                saved += SyncSaved("album", a.id, a.title, a.artistNames.takeIf { it.isNotBlank() }, a.thumbnailUrl, a.playlistId, a.year)
            }
            // YouTube channels only ("UC..."); phone-file artists and other kinds of ids stay on the phone
            dao.followedArtists().filter { it.id.startsWith("UC") }.forEach { a ->
                saved += SyncSaved("artist", a.id, a.name, null, a.thumbnailUrl, null, null)
            }
            allPlaylists.filter { !it.editable && !it.remoteId.isNullOrBlank() }.forEach { p ->
                val id = p.remoteId!!.removePrefix("VL")
                saved += SyncSaved("playlist", id, p.title, p.author, p.thumbnailUrl, "VL$id", null)
            }
            val plays = dao.plays().map { SyncPlay(it.songId, it.startedAt, it.playedMs) }
            val searches = dao.recentSearches(100).map { it.query }
            val aliases = runCatching { SyncHooks.aliases?.load() }.getOrNull().orEmpty()
            SyncSnapshot(songs, liked, playlists, saved, plays, searches, aliases).also {
                Log.i(TAG, "phone data: ${it.songs.size} songs, ${it.liked.size} liked, ${it.playlists.size} playlists, ${it.saved.size} saved, ${it.plays.size} plays, ${it.searches.size} searches")
            }
        }
}

/**
 * Which local playlist each PC playlist (by the PC's sync id) was merged into. A small private JSON file; a damaged file
 * counts as empty (name matching then finds the copies again).
 */
internal class PlaylistMapping(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): MutableMap<String, String> =
        runCatching {
            if (!file.exists()) return@runCatching HashMap()
            val root = json.parseToJsonElement(file.readText()) as? JsonObject ?: return@runCatching HashMap()
            val map = HashMap<String, String>()
            for ((k, v) in root) (v as? JsonPrimitive)?.contentOrNullSafe()?.let { map[k] = it }
            map
        }.getOrElse { HashMap() }

    fun save(map: Map<String, String>) {
        runCatching {
            file.parentFile?.mkdirs()
            val text = buildJsonObject { for ((k, v) in map) put(k, v) }.toString()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.outputStream().use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }.onFailure { Log.w(TAG, "mapping not saved: ${it.javaClass.simpleName}") }
    }

    companion object {
        fun of(graph: AppGraph) = PlaylistMapping(File(File(graph.app.filesDir, "sync"), "playlist-map.json"))
    }
}

/** Merges the PC's snapshot into the phone: additive and idempotent, nothing is ever deleted. */
internal class SyncMerger(private val graph: AppGraph) {
    suspend fun merge(pc: SyncSnapshot): MergeSummary =
        withContext(Dispatchers.IO) {
            val mappingStore = PlaylistMapping.of(graph)
            val mapping = mappingStore.load()
            val defaultName = graph.app.getString(R.string.sync_default_playlist)
            val summary = graph.db.withTransaction { mergeAll(pc, mapping, defaultName) }
            // the mapping and the aliases live outside the database: written only after the merge committed
            mappingStore.save(mapping)
            mergeAliases(pc.aliases)
            Log.i(TAG, "merged: $summary")
            summary
        }

    private suspend fun mergeAll(pc: SyncSnapshot, mapping: MutableMap<String, String>, defaultName: String): MergeSummary {
        val dao = graph.db.sync()
        val now = System.currentTimeMillis()
        var missing = 0

        // songs: new ones are stored but stay out of the library unless they are liked below
        val known = HashSet(dao.songIds())
        val newSongs =
            pc.songs
                .filter { it.id.isNotBlank() && !isPhoneFile(it.id) && it.title.isNotBlank() && it.id !in known }
                .distinctBy { it.id }
                .map { s ->
                    SongEntity(
                        id = s.id,
                        title = s.title,
                        artistNames = s.artists,
                        artistIds = s.artistId.orEmpty(),
                        albumId = s.albumId,
                        albumTitle = s.album,
                        durationSec = s.durationSec?.takeIf { it > 0 },
                        thumbnailUrl = s.thumbnail,
                    )
                }
        var songsAdded = 0
        newSongs.chunked(500).forEach { chunk -> songsAdded += dao.insertSongs(chunk).count { it != -1L } }
        known += newSongs.map { it.id }

        // likes: union, the earlier time wins when both sides liked a song
        val likedAt = HashMap<String, Long>().apply { dao.likedTimes().forEach { put(it.id, it.likedAt) } }
        var likedAdded = 0
        for (like in pc.liked.distinctBy { it.songId }) {
            if (isPhoneFile(like.songId)) continue
            if (like.songId !in known) {
                missing++
                continue
            }
            val time = like.likedAt.takeIf { it > 0 } ?: now
            val mine = likedAt[like.songId]
            if (mine == null) {
                dao.like(like.songId, time)
                likedAt[like.songId] = time
                likedAdded++
            } else if (time < mine) {
                dao.setLikedAt(like.songId, time)
                likedAt[like.songId] = time
            }
        }

        // playlists: by browse id, then the remembered sync-id mapping, then (first contact) the same name
        val locals = dao.playlists().toMutableList()
        val mappedLocal = mapping.values.toMutableSet()
        var created = 0
        var extended = 0
        var entriesAdded = 0
        for (p in pc.playlists) {
            val songIds =
                p.songIds.filterNot(::isPhoneFile).filter { id ->
                    (id in known).also { if (!it) missing++ }
                }.distinct()
            val browse = p.browseId?.removePrefix("VL")?.takeIf { it.isNotBlank() }
            var target: PlaylistEntity? =
                browse?.let { b -> locals.firstOrNull { it.remoteId?.removePrefix("VL") == b || it.id.removePrefix("VL") == b } }
            if (target == null && p.syncId.isNotBlank()) {
                target = mapping[p.syncId]?.let { id -> locals.firstOrNull { it.id == id } }
            }
            val firstContact = p.syncId.isBlank() || p.syncId !in mapping
            if (target == null && firstContact && p.name.isNotBlank()) {
                val name = p.name.trim()
                target = locals.firstOrNull { it.editable && it.id !in mappedLocal && it.title.trim().equals(name, ignoreCase = true) }
            }
            val matched = target
            if (matched != null) {
                if (matched.editable && songIds.isNotEmpty()) {
                    val present = dao.playlistSongIds(matched.id).toHashSet()
                    val add = songIds.filter { it !in present }
                    if (add.isNotEmpty()) {
                        val start = (dao.maxPosition(matched.id) ?: -1) + 1
                        dao.insertEntries(add.mapIndexed { i, id -> PlaylistSongEntity(matched.id, start + i, id, addedAt = now) })
                        dao.touchPlaylist(matched.id, now)
                        extended++
                        entriesAdded += add.size
                    }
                }
            } else {
                val entity =
                    PlaylistEntity(
                        id = "local:" + UUID.randomUUID(),
                        title = p.name.trim().ifBlank { defaultName },
                        createdAt = p.createdAt ?: now,
                        updatedAt = now,
                    )
                dao.insertPlaylist(entity)
                if (songIds.isNotEmpty()) dao.insertEntries(songIds.mapIndexed { i, id -> PlaylistSongEntity(entity.id, i, id, addedAt = now) })
                locals += entity
                created++
                target = entity
            }
            if (p.syncId.isNotBlank()) {
                mapping[p.syncId] = target.id
                mappedLocal += target.id
            }
        }

        // saved albums, artists and online playlists: bookmarked when not already
        var savedAdded = 0
        var savedSkipped = 0
        for (item in pc.saved) {
            when (item.kind) {
                "album" -> {
                    val existing = dao.album(item.id)
                    when {
                        existing == null && item.title.isNullOrBlank() -> savedSkipped++
                        existing == null -> {
                            dao.insertAlbum(
                                AlbumEntity(
                                    id = item.id,
                                    title = item.title.orEmpty(),
                                    artistNames = item.subtitle.orEmpty(),
                                    year = item.year,
                                    thumbnailUrl = item.thumbnail,
                                    playlistId = item.extraId,
                                    savedAt = now,
                                    updatedAt = now,
                                ),
                            )
                            savedAdded++
                        }
                        existing.savedAt == null -> {
                            dao.saveAlbum(item.id, now)
                            savedAdded++
                        }
                    }
                }
                "artist", "channel" -> {
                    val existing = dao.artist(item.id)
                    when {
                        existing == null && item.title.isNullOrBlank() -> savedSkipped++
                        existing == null -> {
                            dao.insertArtist(ArtistEntity(id = item.id, name = item.title.orEmpty(), thumbnailUrl = item.thumbnail, followedAt = now, updatedAt = now))
                            savedAdded++
                        }
                        existing.followedAt == null -> {
                            dao.followArtist(item.id, now)
                            savedAdded++
                        }
                    }
                }
                "playlist" -> {
                    val id = (item.extraId ?: item.id).removePrefix("VL").trim()
                    when {
                        id.isEmpty() || id == "LM" -> savedSkipped++
                        locals.any { it.id.removePrefix("VL") == id || it.remoteId?.removePrefix("VL") == id } -> {}
                        item.title.isNullOrBlank() -> savedSkipped++
                        else -> {
                            val entity =
                                PlaylistEntity(
                                    id = id,
                                    title = item.title.orEmpty(),
                                    author = item.subtitle,
                                    thumbnailUrl = item.thumbnail,
                                    remoteId = id,
                                    editable = false,
                                    createdAt = now,
                                    updatedAt = now,
                                )
                            dao.insertPlaylist(entity)
                            locals += entity
                            savedAdded++
                        }
                    }
                }
                else -> savedSkipped++
            }
        }

        // plays: added when that (song, exact time) is new; the song's totals grow with it
        val playKeys = HashSet<String>().apply { dao.playKeys().forEach { add(it.songId + "@" + it.startedAt) } }
        var eventsAdded = 0
        for (play in pc.plays) {
            if (isPhoneFile(play.songId)) continue
            if (play.songId !in known) {
                missing++
                continue
            }
            if (!playKeys.add(play.songId + "@" + play.time)) continue
            dao.insertPlay(PlayEventEntity(songId = play.songId, startedAt = play.time, playedMs = play.ms))
            dao.addPlay(play.songId, play.ms, play.time)
            eventsAdded++
        }

        // searches: missing ones go after the phone's own, in the PC's order
        val mineSearches = dao.searchQueries().mapTo(HashSet()) { it.trim().lowercase() }
        val base = dao.oldestSearch() ?: now
        var searchesAdded = 0
        pc.searches
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.length <= 500 }
            .distinctBy { it.lowercase() }
            .filter { it.lowercase() !in mineSearches }
            .forEachIndexed { i, q ->
                if (dao.insertSearch(SearchQueryEntity(q, base - 1 - i)) != -1L) searchesAdded++
            }

        return MergeSummary(
            songsAdded = songsAdded,
            likedAdded = likedAdded,
            playlistsCreated = created,
            playlistsExtended = extended,
            playlistSongsAdded = entriesAdded,
            savedAdded = savedAdded,
            savedSkipped = savedSkipped,
            eventsAdded = eventsAdded,
            searchesAdded = searchesAdded,
            missingInfo = missing,
        )
    }

    /** The phone's own aliases win; the PC's fill in what the phone does not have. */
    private suspend fun mergeAliases(fromPc: Map<String, String>) {
        val store = SyncHooks.aliases ?: return
        if (fromPc.isEmpty()) return
        runCatching {
            val mine = store.load()
            val merged = LinkedHashMap(fromPc).apply { putAll(mine) }
            if (merged != mine) store.save(merged)
        }.onFailure { Log.w(TAG, "aliases not merged: ${it.javaClass.simpleName}") }
    }
}
