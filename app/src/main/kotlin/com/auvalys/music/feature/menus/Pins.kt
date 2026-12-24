package com.auvalys.music.feature.menus

import android.content.Context
import android.content.Intent
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.PinEntity
import kotlinx.coroutines.flow.Flow

/** Speed-dial pins (Home reads the `speed_dial_pin` table). */
object Pins {
    const val SONG = "song"
    const val ALBUM = "album"
    const val ARTIST = "artist"
    const val PLAYLIST = "playlist"
    const val LOCAL_PLAYLIST = "local_playlist"

    fun id(type: String, targetId: String) = "$type:$targetId"

    fun observe(graph: AppGraph, type: String, targetId: String): Flow<Boolean> = graph.db.pins().isPinned(id(type, targetId))

    suspend fun set(graph: AppGraph, pin: PinEntity, pinned: Boolean) {
        val dao = graph.db.pins()
        if (pinned) dao.upsert(pin.copy(createdAt = System.currentTimeMillis())) else dao.delete(pin.id)
        if (pin.type == LOCAL_PLAYLIST) graph.db.playlists().setPinned(pin.targetId, pinned)
    }

    fun pin(type: String, targetId: String, title: String, subtitle: String?, thumbnailUrl: String?, explicit: Boolean = false) =
        PinEntity(id = id(type, targetId), type = type, targetId = targetId, title = title, subtitle = subtitle, thumbnailUrl = thumbnailUrl, explicit = explicit)
}

/** Plain-text music.youtube.com links, shared through the system share sheet. */
object ShareLinks {
    fun song(videoId: String) = "https://music.youtube.com/watch?v=$videoId"

    fun playlist(playlistId: String) = "https://music.youtube.com/playlist?list=$playlistId"

    fun artist(channelId: String) = "https://music.youtube.com/channel/$channelId"

    fun send(context: Context, text: String, subject: String? = null) {
        val send =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                if (subject != null) putExtra(Intent.EXTRA_SUBJECT, subject)
            }
        runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
