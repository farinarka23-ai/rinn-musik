package com.auvalys.music.feature.account

import android.net.Uri
import android.provider.OpenableColumns
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.ArtistExtraEntity
import com.auvalys.music.core.db.PlaylistRemoteEntity
import com.auvalys.music.core.feature.AccountBridge
import com.auvalys.music.core.feature.SyncList
import com.auvalys.music.ui.screens.common.isPhoneSong
import com.auvalys.music.ui.screens.common.problemText
import com.auvalys.engine.model.PlaylistEdit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Mirrors the user's edits to the YouTube Music account (12.3 "Push"). Every call is quiet: signed out or failing,
 * it only logs. Phone songs are never sent.
 */
internal class YouTubeAccountBridge(private val graph: AppGraph) : AccountBridge, com.auvalys.music.feature.library.LibraryAccount {
    private val yt get() = graph.youtube
    private val dao get() = graph.db.ytAccount()

    /** The last like state sent per song, so the same like is not sent twice. */
    private val sentLikes = ConcurrentHashMap<String, Boolean>()

    override val signedIn: Boolean get() = yt.signedIn

    override val autoSync: Boolean get() = signedIn && graph.prefs.now(AccountPrefs.AutoSync)

    private suspend fun <T> quiet(what: String, default: T, block: suspend () -> T): T {
        if (!signedIn) return default
        return withContext(Dispatchers.IO) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w(TAG, "push $what failed", e)
                default
            }
        }
    }

    override suspend fun setLiked(videoId: String, liked: Boolean) {
        if (isPhoneSong(videoId) || sentLikes[videoId] == liked) return
        quiet("like", Unit) {
            retried { yt.rate(videoId, liked) }
            sentLikes[videoId] = liked
        }
    }

    override suspend fun setSaved(browseIdOrPlaylistId: String, saved: Boolean): Unit =
        quiet("save", Unit) {
            val id = browseIdOrPlaylistId
            val playlistId =
                when {
                    id.startsWith("MPREb_") -> dao.album(id)?.playlistId ?: yt.album(id).playlistId
                    else -> id
                } ?: return@quiet
            retried { yt.ratePlaylist(playlistId, saved) }
        }

    /** The channel to subscribe to for an artist id (stored, else read from its page and remembered). */
    private suspend fun channelOf(id: String): String {
        dao.artistExtra(id)?.channelId?.let { return it }
        if (!id.startsWith("UC")) return id
        val channel = runCatching { yt.artist(id).channelId }.getOrNull() ?: return id
        val extra = dao.artistExtra(id) ?: ArtistExtraEntity(id)
        dao.upsertArtistExtra(extra.copy(channelId = channel))
        return channel
    }

    override suspend fun setSubscribed(channelId: String, subscribed: Boolean): Unit =
        quiet("subscribe", Unit) {
            if (channelId.startsWith("local:")) return@quiet
            val channel = channelOf(channelId)
            retried { yt.subscribe(listOf(channel), subscribed) }
            Unit
        }

    override suspend fun createPlaylist(title: String, description: String?, privacy: String, videoIds: List<String>): String? =
        quiet("create playlist", null) { yt.createPlaylist(title, description, privacy, videoIds.filterNot(::isPhoneSong)) }

    override suspend fun renamePlaylist(playlistId: String, title: String, description: String?): Unit =
        quiet("rename playlist", Unit) {
            yt.editPlaylist(playlistId, listOfNotNull(PlaylistEdit.Rename(title), description?.let { PlaylistEdit.Describe(it) }))
            Unit
        }

    override suspend fun deletePlaylist(playlistId: String): Unit = quiet("delete playlist", Unit) { yt.deletePlaylist(playlistId); Unit }

    /** Marks the local copies of a YouTube list as being edited for 3 s (their sync waits). */
    private suspend fun editing(playlistId: String) {
        val until = System.currentTimeMillis() + 3_000
        for (row in dao.playlistsByRemote(playlistId)) {
            val r = dao.playlistRemote(row.id) ?: PlaylistRemoteEntity(row.id)
            dao.upsertPlaylistRemote(r.copy(editingUntil = until))
        }
    }

    override suspend fun addToPlaylist(playlistId: String, videoIds: List<String>): Unit =
        quiet("add to playlist", Unit) {
            val ids = videoIds.filterNot(::isPhoneSong)
            if (ids.isEmpty()) return@quiet
            editing(playlistId)
            for ((i, v) in ids.withIndex()) {
                if (i > 0) delay(500)
                retried { yt.editPlaylist(playlistId, listOf(PlaylistEdit.Add(v))) }
            }
            // read the list back to learn the new entry ids, only where they are unambiguous
            val remote = readWholePlaylist(graph, playlistId)
            val counts = remote.tracks.groupingBy { it.videoId }.eachCount()
            val entryOf = remote.tracks.filter { counts[it.videoId] == 1 && it.setVideoId != null }.associate { it.videoId to it.setVideoId!! }
            for (row in dao.playlistsByRemote(playlistId)) {
                for (e in graph.db.playlists().entries(row.id)) {
                    if (e.setVideoId == null) entryOf[e.songId]?.let { dao.setEntryId(row.id, e.position, it) }
                }
            }
        }

    override suspend fun removeFromPlaylist(playlistId: String, entries: List<Pair<String, String>>): Unit =
        quiet("remove from playlist", Unit) {
            editing(playlistId)
            for ((setVideoId, videoId) in entries) {
                if (isPhoneSong(videoId)) continue
                var entry = setVideoId.takeIf { it.isNotEmpty() }
                if (entry == null) {
                    // no stored entry id: read the list up to 3 times, 2 s apart, and take the last occurrence
                    for (attempt in 0 until 3) {
                        if (attempt > 0) delay(2_000)
                        entry = readWholePlaylist(graph, playlistId).tracks.lastOrNull { it.videoId == videoId }?.setVideoId
                        if (entry != null) break
                    }
                }
                val id = entry ?: continue
                retried { yt.editPlaylist(playlistId, listOf(PlaylistEdit.Remove(videoId, id))) }
            }
        }

    override suspend fun movePlaylistEntry(playlistId: String, setVideoId: String, beforeSetVideoId: String?): Unit =
        quiet("move in playlist", Unit) {
            editing(playlistId)
            yt.editPlaylist(playlistId, listOf(PlaylistEdit.Move(setVideoId, beforeSetVideoId)))
            Unit
        }

    override suspend fun setInLibrary(videoId: String, inLibrary: Boolean): Unit =
        quiet("library", Unit) {
            if (isPhoneSong(videoId)) return@quiet
            val r = dao.remote(videoId)
            val token = (if (inLibrary) r?.libraryAddToken else r?.libraryRemoveToken)
            if (token != null) {
                retried { yt.feedback(listOf(token)) }
            } else if (inLibrary) {
                // without a library token, a like also puts the song in the account's library
                setLiked(videoId, true)
            }
        }

    override suspend fun setEpisodeSaved(videoId: String, saved: Boolean): Unit =
        quiet("episode for later", Unit) {
            val r = dao.remote(videoId)
            retried { yt.setEpisodeSaved(videoId, saved, r?.laterSetVideoId) }
            Unit
        }

    override suspend fun setPodcastSaved(podcastId: String, saved: Boolean): Unit =
        quiet("podcast", Unit) {
            retried { yt.ratePlaylist(podcastId, saved) }
            // saving a show also subscribes its channel (10.8); removing it does not unsubscribe
            if (saved) dao.podcast(SyncWork.podcastIdOf(podcastId))?.channelId?.let { runCatching { yt.subscribe(listOf(it), true) } }
        }

    override suspend fun removeFromHistory(token: String): Boolean = quiet("history removal", false) { yt.feedback(listOf(token)) }

    override suspend fun deleteUpload(videoId: String) {
        quiet("delete upload", Unit) {
            val r = dao.remote(videoId) ?: return@quiet
            val entity = r.uploadEntityId ?: return@quiet
            yt.deleteUpload(entity)
            dao.upsertRemote(r.copy(uploadEntityId = null, uploadedAt = null))
            dao.unmarkUploaded()
        }
    }

    // ---- LibraryAccount (the library's extra account abilities) ------------------------------------------------

    override suspend fun syncList(kind: String, force: Boolean) {
        when {
            kind == "all" -> if (force) AccountSync.full(graph, force = true) else AccountSync.maybeAutoSync(graph)
            kind.startsWith("playlist:") -> {
                val remote = kind.removePrefix("playlist:")
                for (row in withContext(Dispatchers.IO) { runCatching { dao.playlistsByRemote(remote) }.getOrDefault(emptyList()) }) {
                    AccountSync.playlist(graph, row.id)
                }
            }
            else -> LIST_KINDS[kind]?.let { AccountSync.list(graph, it, force) }
        }
    }

    override suspend fun playlistEntries(playlistId: String): List<Pair<String, String>> =
        quiet("playlist entries", emptyList()) {
            readWholePlaylist(graph, playlistId).tracks.mapNotNull { t -> t.setVideoId?.let { t.videoId to it } }
        }

    override suspend fun upload(fileName: String, sizeBytes: Long, open: () -> InputStream, onProgress: (Float) -> Unit) {
        if (!signedIn) throw IllegalStateException("not signed in")
        val ok = withContext(Dispatchers.IO) { yt.upload(fileName, sizeBytes, open, onProgress) }
        if (!ok) throw java.io.IOException("upload refused")
        graph.scope.launch {
            delay(4_000)
            AccountSync.list(graph, SyncList.UPLOADED_SONGS, force = true)
        }
    }

    /** Custom playlist covers need YouTube's image upload, which the engine does not offer yet: kept local. */
    override suspend fun setPlaylistCover(playlistId: String, jpeg: ByteArray) {
        android.util.Log.i(TAG, "custom playlist covers stay local (not sent to YouTube)")
    }

    override suspend fun removePlaylistCover(playlistId: String) {}

    override suspend fun setEpisodeForLater(videoId: String, saved: Boolean) = setEpisodeSaved(videoId, saved)

    override suspend fun uploadSong(uri: Uri, onProgress: (Float) -> Unit): String? {
        val app = graph.app
        if (!signedIn) return app.getString(R.string.account_upload_signed_out)
        return withContext(Dispatchers.IO) {
            try {
                var name = "song"
                var size = -1L
                app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        name = c.getString(0) ?: name
                        size = if (c.isNull(1)) -1L else c.getLong(1)
                    }
                }
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext !in UPLOAD_TYPES) return@withContext app.getString(R.string.account_upload_bad_type)
                if (size <= 0 || size >= MAX_UPLOAD) return@withContext app.getString(R.string.account_upload_too_big)
                val ok = yt.upload(name, size, { app.contentResolver.openInputStream(uri) ?: error("cannot open") }, onProgress)
                if (!ok) return@withContext app.getString(R.string.account_upload_failed)
                graph.scope.launch {
                    delay(4_000)
                    AccountSync.list(graph, SyncList.UPLOADED_SONGS, force = true)
                }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w(TAG, "upload failed", e)
                app.getString(R.string.account_upload_failed) + " (" + app.problemText(e) + ")"
            }
        }
    }

    override suspend fun syncList(list: SyncList, force: Boolean) = AccountSync.list(graph, list, force)

    override suspend fun syncPlaylist(localPlaylistId: String) = AccountSync.playlist(graph, localPlaylistId)

    override suspend fun syncAll(force: Boolean) {
        if (force) AccountSync.full(graph, force = true) else AccountSync.maybeAutoSync(graph)
    }

    companion object {
        private val UPLOAD_TYPES = setOf("mp3", "m4a", "wma", "flac", "ogg")
        private const val MAX_UPLOAD = 314_572_800L

        private val LIST_KINDS =
            mapOf(
                "liked" to SyncList.LIKED_SONGS, "library" to SyncList.LIBRARY_SONGS, "uploads" to SyncList.UPLOADED_SONGS,
                "albums" to SyncList.SAVED_ALBUMS, "uploaded_albums" to SyncList.UPLOADED_ALBUMS, "artists" to SyncList.ARTISTS,
                "playlists" to SyncList.PLAYLISTS, "podcasts" to SyncList.PODCASTS, "later" to SyncList.EPISODES_FOR_LATER,
            )
    }
}
