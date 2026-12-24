package com.auvalys.music.ui.screens.common

import androidx.room.withTransaction
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.AlbumSongEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.db.SongRemoteEntity
import com.auvalys.engine.model.AlbumPage
import com.auvalys.engine.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Writes what YouTube answered into the database without losing the user's own data (likes, library, play time,
 * subscriptions). Every function runs on the IO dispatcher and never throws.
 */
object YtStore {
    /** Stores or refreshes songs; returns the stored rows in the same order. Phone songs are left alone. */
    suspend fun saveTracks(graph: AppGraph, tracks: List<Track>): List<SongEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val db = graph.db
                db.withTransaction {
                    val out = ArrayList<SongEntity>(tracks.size)
                    for (t in tracks) {
                        if (isPhoneSong(t.videoId)) continue
                        val old = db.songs().get(t.videoId)
                        val row = t.toSongEntity(old)
                        if (row != old) db.songs().upsert(row)
                        out += row
                        saveRemote(graph, t)
                        for (a in t.artists) {
                            val id = a.id ?: continue
                            if (id.startsWith("UC") || id.startsWith("FEmusic_library_privately_owned_artist")) {
                                db.ytPages().insertArtistIfAbsent(ArtistEntity(id = id, name = a.name))
                            }
                        }
                    }
                    out
                }
            }.onFailure { android.util.Log.w("Auvalys", "storing songs failed", it) }.getOrDefault(emptyList())
        }

    /** Keeps library tokens, upload ids and the episode mark of a song. */
    private suspend fun saveRemote(graph: AppGraph, t: Track) {
        if (t.libraryAddToken == null && t.libraryRemoveToken == null && t.uploadEntityId == null && !t.isEpisode) return
        val dao = graph.db.ytPages()
        val old = dao.remote(t.videoId) ?: SongRemoteEntity(songId = t.videoId)
        val fresh =
            old.copy(
                libraryAddToken = t.libraryAddToken ?: old.libraryAddToken,
                libraryRemoveToken = t.libraryRemoveToken ?: old.libraryRemoveToken,
                uploadEntityId = t.uploadEntityId ?: old.uploadEntityId,
                episode = old.episode || t.isEpisode,
            )
        if (fresh != old) dao.upsertRemote(fresh)
    }

    /**
     * Stores an album page: the album row (kept out of the library unless it already is) and its tracks in order.
     * [saved] true/false changes the library state; null keeps it.
     */
    suspend fun saveAlbum(graph: AppGraph, page: AlbumPage, saved: Boolean? = null) {
        withContext(Dispatchers.IO) {
            runCatching {
                val db = graph.db
                saveTracks(graph, page.tracks)
                db.withTransaction {
                    val old = db.ytPages().album(page.album.browseId)
                    var row = page.album.toAlbumEntity(old).copy(
                        playlistId = page.playlistId ?: old?.playlistId,
                        songCount = page.tracks.size.takeIf { it > 0 } ?: old?.songCount,
                        updatedAt = System.currentTimeMillis(),
                    )
                    if (saved != null) row = row.copy(savedAt = if (saved) (old?.savedAt ?: System.currentTimeMillis()) else null)
                    db.albums().upsert(row)
                    if (page.tracks.isNotEmpty()) {
                        db.ytPages().clearAlbumSongs(page.album.browseId)
                        db.ytPages().insertAlbumSongs(page.tracks.mapIndexed { i, t -> AlbumSongEntity(page.album.browseId, i, t.videoId) })
                    }
                }
            }.onFailure { android.util.Log.w("Auvalys", "storing album failed", it) }
        }
    }
}
