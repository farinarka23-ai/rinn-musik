package com.auvalys.music.ui.screens.home

import com.auvalys.music.AppGraph
import com.auvalys.music.feature.menus.Pins
import com.auvalys.music.ui.screens.common.bestUrl
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Pins of Home's speed dial ("Your go-tos", 3.3), kept in the library's `speed_dial_pin` table ([Pins]); item menus
 * pin through [Pins] directly. [localPlaylistId] marks a pinned local playlist.
 */
object SpeedDial {
    fun typeOf(item: MusicItem, localPlaylistId: String? = null): Pair<String, String> =
        when {
            localPlaylistId != null -> Pins.LOCAL_PLAYLIST to localPlaylistId
            item is Track -> Pins.SONG to item.videoId
            item is Album -> Pins.ALBUM to item.browseId
            item is Artist -> Pins.ARTIST to item.browseId
            item is Playlist -> Pins.PLAYLIST to item.playlistId
            else -> Pins.SONG to item.title
        }

    fun keyOf(item: MusicItem, localPlaylistId: String? = null): String = typeOf(item, localPlaylistId).let { (t, id) -> Pins.id(t, id) }

    fun isPinned(graph: AppGraph, item: MusicItem, localPlaylistId: String? = null): Flow<Boolean> =
        typeOf(item, localPlaylistId).let { (t, id) -> Pins.observe(graph, t, id) }

    suspend fun setPinned(graph: AppGraph, item: MusicItem, pinned: Boolean, localPlaylistId: String? = null) =
        withContext(Dispatchers.IO) {
            val (type, id) = typeOf(item, localPlaylistId)
            val subtitle = (item as? Track)?.artistNames ?: (item as? Album)?.artists?.joinToString(", ") { it.name } ?: (item as? Playlist)?.author?.name
            runCatching { Pins.set(graph, Pins.pin(type, id, item.title, subtitle, item.thumbnails.bestUrl(), (item as? Track)?.explicit == true), pinned) }
        }

    /** Pins when not pinned, else unpins; returns the new state. */
    suspend fun toggle(graph: AppGraph, item: MusicItem, localPlaylistId: String? = null): Boolean {
        val now = runCatching { isPinned(graph, item, localPlaylistId).first() }.getOrDefault(false)
        setPinned(graph, item, !now, localPlaylistId)
        return !now
    }
}
