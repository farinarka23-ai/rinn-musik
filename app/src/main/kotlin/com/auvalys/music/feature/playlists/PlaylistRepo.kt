package com.auvalys.music.feature.playlists

import android.util.Log
import androidx.room.withTransaction
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistSongEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.Account
import com.auvalys.music.feature.library.AddPosition
import com.auvalys.music.feature.library.LibraryAccounts
import com.auvalys.music.feature.library.LibraryPrefs
import com.auvalys.music.feature.library.chunked
import com.auvalys.music.feature.library.isLocal
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Every change to the user's playlists. The local database is always changed first; for playlists linked to YouTube
 * ([PlaylistEntity.remoteId]) the same change is then sent to the account in the background. Phone songs are never
 * sent to YouTube.
 */
object PlaylistRepo {
    private const val TAG = "AuvalysPlaylists"

    /**
     * Linked playlists being changed right now (id -> until when, ms). The account sync should not rewrite a list
     * while it is in here.
     */
    val editingUntil = ConcurrentHashMap<String, Long>()

    fun isBeingEdited(playlistId: String): Boolean = (editingUntil[playlistId] ?: 0L) > System.currentTimeMillis()

    private fun markEditing(id: String) {
        editingUntil[id] = System.currentTimeMillis() + 3_000
    }

    fun newLocalId(): String = "local:" + UUID.randomUUID().toString()

    class Created(val id: String, val syncFailed: Boolean)

    /**
     * Creates an editable playlist. With [sync] it is first made on YouTube and linked; when that fails it is made
     * locally only ([Created.syncFailed]).
     */
    suspend fun create(
        graph: AppGraph,
        name: String,
        sync: Boolean = false,
        songs: List<SongEntity> = emptyList(),
        importedFrom: String? = null,
        thumbnailUrl: String? = null,
    ): Created {
        val now = System.currentTimeMillis()
        var remoteId: String? = null
        var failed = false
        if (sync) {
            val account = Account.active
            remoteId =
                try {
                    account?.createPlaylist(name.trim(), null, "", songs.filter { !it.isLocal }.map { it.id })
                } catch (e: Exception) {
                    Log.w(TAG, "creating playlist on YouTube failed", e)
                    null
                }
            failed = remoteId == null
        }
        val id = newLocalId()
        val playlist =
            PlaylistEntity(
                id = id,
                title = name.trim(),
                thumbnailUrl = thumbnailUrl,
                remoteId = remoteId,
                editable = true,
                createdAt = now,
                updatedAt = now,
                importedFrom = importedFrom,
            )
        val dao = graph.db.playlists()
        graph.db.withTransaction {
            dao.upsert(playlist)
            if (songs.isNotEmpty()) {
                dao.insertEntries(songs.mapIndexed { i, s -> PlaylistSongEntity(id, i, s.id, null, now) })
                markInLibrary(graph, songs.map { it.id }, now)
            }
        }
        if (remoteId != null && songs.any { !it.isLocal }) readBackEntryIds(graph, id, remoteId)
        return Created(id, failed)
    }

    suspend fun rename(graph: AppGraph, playlistId: String, name: String) {
        val dao = graph.db.playlists()
        val p = dao.get(playlistId) ?: return
        dao.rename(playlistId, name.trim(), System.currentTimeMillis())
        val remote = p.remoteId ?: return
        if (!p.editable) return
        background(graph) { Account.active?.renamePlaylist(remote, name.trim(), null) }
    }

    /**
     * Deletes a playlist here and, when it is linked, on YouTube: the user's own lists are deleted there, saved lists
     * of other people are only removed from the library.
     */
    suspend fun delete(graph: AppGraph, playlistId: String) {
        val dao = graph.db.playlists()
        val p = dao.get(playlistId) ?: return
        graph.db.withTransaction {
            dao.clearEntries(playlistId)
            dao.delete(playlistId)
            graph.db.pins().delete("local_playlist:$playlistId")
            p.remoteId?.let { graph.db.pins().delete("playlist:$it") }
        }
        customCoverFile(p.thumbnailUrl)?.delete()
        val remote = p.remoteId ?: return
        background(graph) {
            val account = Account.active ?: return@background
            if (p.editable) account.deletePlaylist(remote) else account.setSaved(remote, false)
        }
    }

    /** Which of [songIds] are already in the playlist (checked 500 ids at a time). */
    suspend fun duplicates(graph: AppGraph, playlistId: String, songIds: List<String>): Set<String> =
        chunked(songIds.distinct()) { graph.db.playlists().presentIn(playlistId, it) }.toSet()

    /**
     * Adds songs at the beginning or the end (setting). Returns how many were added. The songs must be stored
     * already. For linked lists every YouTube song is added there too, one by one, at least 0.5 s apart.
     */
    suspend fun addSongs(graph: AppGraph, playlistId: String, songs: List<SongEntity>, skipDuplicates: Boolean): Int {
        val dao = graph.db.playlists()
        val p = dao.get(playlistId) ?: return 0
        var toAdd = songs
        if (skipDuplicates) {
            val dup = duplicates(graph, playlistId, songs.map { it.id })
            toAdd = songs.filter { it.id !in dup }.distinctBy { it.id }
        }
        if (toAdd.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val atStart = graph.prefs.now(LibraryPrefs.AddAt) == AddPosition.BEGINNING
        graph.db.withTransaction {
            val old = dao.entries(playlistId)
            val fresh = toAdd.map { PlaylistSongEntity(playlistId, 0, it.id, null, now) }
            val all = if (atStart) fresh + old else old + fresh
            dao.clearEntries(playlistId)
            dao.insertEntries(all.mapIndexed { i, e -> e.copy(position = i) })
            dao.touch(playlistId, now)
            markInLibrary(graph, toAdd.map { it.id }, now)
        }
        val remote = p.remoteId
        val pushed = toAdd.filter { !it.isLocal }.map { it.id }
        if (remote != null && p.editable && pushed.isNotEmpty()) {
            markEditing(playlistId)
            background(graph) {
                val account = Account.active ?: return@background
                for ((i, id) in pushed.withIndex()) {
                    if (i > 0) delay(500)
                    markEditing(playlistId)
                    runCatching { account.addToPlaylist(remote, listOf(id)) }.onFailure { Log.w(TAG, "adding $id on YouTube failed", it) }
                }
                readBackEntryIds(graph, playlistId, remote)
            }
        }
        return toAdd.size
    }

    /** Removes the entries at [positions] (also on YouTube for linked lists) and closes the gaps. */
    suspend fun removeEntries(graph: AppGraph, playlistId: String, positions: Collection<Int>) {
        if (positions.isEmpty()) return
        val dao = graph.db.playlists()
        val p = dao.get(playlistId) ?: return
        val gone = HashSet(positions)
        lateinit var removed: List<PlaylistSongEntity>
        graph.db.withTransaction {
            val old = dao.entries(playlistId)
            removed = old.filter { it.position in gone }
            dao.clearEntries(playlistId)
            dao.insertEntries(old.filter { it.position !in gone }.mapIndexed { i, e -> e.copy(position = i) })
            dao.touch(playlistId, System.currentTimeMillis())
        }
        val remote = p.remoteId ?: return
        if (!p.editable) return
        val remoteEntries = removed.filter { !it.songId.startsWith("local:") }
        if (remoteEntries.isEmpty()) return
        markEditing(playlistId)
        background(graph) {
            val account = Account.active ?: return@background
            for (e in remoteEntries) {
                markEditing(playlistId)
                val setVideoId = e.setVideoId ?: findEntryId(remote, e.songId)
                if (setVideoId == null) {
                    Log.w(TAG, "entry of ${e.songId} not found on YouTube; not removed there")
                    continue
                }
                runCatching { account.removeFromPlaylist(remote, listOf(setVideoId to e.songId)) }
                    .onFailure { Log.w(TAG, "removing ${e.songId} on YouTube failed", it) }
            }
        }
    }

    /** Moves the entry at position [from] to position [to] (custom order) and mirrors it on YouTube. */
    suspend fun move(graph: AppGraph, playlistId: String, from: Int, to: Int) {
        if (from == to) return
        val dao = graph.db.playlists()
        val p = dao.get(playlistId) ?: return
        var moved: PlaylistSongEntity? = null
        var before: PlaylistSongEntity? = null
        graph.db.withTransaction {
            val list = dao.entries(playlistId).toMutableList()
            if (from !in list.indices || to !in list.indices) return@withTransaction
            val m = list.removeAt(from)
            list.add(to, m)
            moved = m
            before = list.getOrNull(to + 1)
            dao.clearEntries(playlistId)
            dao.insertEntries(list.mapIndexed { i, e -> e.copy(position = i) })
            dao.touch(playlistId, System.currentTimeMillis())
        }
        val m = moved ?: return
        val remote = p.remoteId ?: return
        if (!p.editable || m.songId.startsWith("local:")) return
        val setVideoId = m.setVideoId ?: return
        val beforeId = before?.setVideoId
        markEditing(playlistId)
        background(graph) { Account.active?.movePlaylistEntry(remote, setVideoId, beforeId) }
    }

    /** Positions without gaps (run when a playlist opens). */
    suspend fun renumber(graph: AppGraph, playlistId: String) {
        val dao = graph.db.playlists()
        graph.db.withTransaction {
            val list = dao.entries(playlistId)
            if (list.withIndex().all { (i, e) -> e.position == i }) return@withTransaction
            dao.clearEntries(playlistId)
            dao.insertEntries(list.mapIndexed { i, e -> e.copy(position = i) })
        }
    }

    /** Learns YouTube's entry ids of a linked list when the order matches without doubt. */
    private suspend fun readBackEntryIds(graph: AppGraph, playlistId: String, remoteId: String) {
        val extras = LibraryAccounts.active ?: return
        runCatching {
            delay(800)
            val remote = extras.playlistEntries(remoteId)
            val dao = graph.db.playlists()
            graph.db.withTransaction {
                val local = dao.entries(playlistId)
                // every video once on both sides: match by video id
                val remoteByVideo = remote.groupBy { it.first }
                for (e in local) {
                    if (e.setVideoId != null) continue
                    val hits = remoteByVideo[e.songId] ?: continue
                    val sameLocal = local.count { it.songId == e.songId }
                    if (hits.size == 1 && sameLocal == 1) dao.setEntryId(playlistId, e.position, hits[0].second)
                }
            }
        }.onFailure { Log.w(TAG, "reading entry ids of $remoteId failed", it) }
    }

    /** Looks for an entry id on YouTube: up to 3 reads, 2 s apart, taking the last occurrence. */
    private suspend fun findEntryId(remoteId: String, videoId: String): String? {
        val extras = LibraryAccounts.active ?: return null
        repeat(3) { attempt ->
            if (attempt > 0) delay(2_000)
            val hit = runCatching { extras.playlistEntries(remoteId) }.getOrNull()?.lastOrNull { it.first == videoId }
            if (hit != null) return hit.second
        }
        return null
    }

    private suspend fun markInLibrary(graph: AppGraph, ids: List<String>, at: Long) {
        for (part in ids.distinct().chunked(500)) graph.db.songs().addToLibraryMany(part, at)
    }

    private fun background(graph: AppGraph, block: suspend () -> Unit) {
        graph.scope.launch {
            runCatching { block() }.onFailure { Log.w(TAG, "YouTube playlist change failed", it) }
        }
    }

    /** The file of a custom cover ("file://..." thumbnails are custom covers in app storage). */
    fun customCoverFile(thumbnailUrl: String?): File? {
        if (thumbnailUrl == null || !thumbnailUrl.startsWith("file://")) return null
        return File(thumbnailUrl.removePrefix("file://"))
    }
}
