package com.auvalys.music.feature.library

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.runtime.snapshotFlow
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import com.auvalys.music.R
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.playback.toMediaItem
import com.auvalys.engine.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Short messages. (A shared pop-up component can replace this in one place.) */
object Msg {
    private val main = Handler(Looper.getMainLooper())

    fun show(context: Context, text: String, long: Boolean = false) {
        val app = context.applicationContext
        main.post { Toast.makeText(app, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show() }
    }

    fun show(context: Context, res: Int, vararg args: Any, long: Boolean = false) = show(context, context.getString(res, *args), long)
}

/**
 * Queue actions from lists and menus. They wait up to 8 s for the player instead of being dropped, and say so when
 * the player never came.
 */
object PlayerOps {
    suspend fun controller(player: PlayerConnection): MediaController? =
        player.controller ?: withTimeoutOrNull(8_000) { snapshotFlow { player.controller }.filterNotNull().first() }

    /** Plays [tracks] from [start] (in order), or shuffled from a random song. [title] names the queue. */
    fun play(context: Context, scope: CoroutineScope, player: PlayerConnection, tracks: List<Track>, start: Int = 0, shuffle: Boolean = false, title: String? = null) {
        if (tracks.isEmpty()) return
        scope.launch {
            val c = controller(player) ?: return@launch failed(context)
            c.shuffleModeEnabled = shuffle
            val first = if (shuffle) tracks.indices.random() else start.coerceIn(0, tracks.lastIndex)
            c.setMediaItems(tracks.map { it.toMediaItem() }, first, 0L)
            if (title != null) runCatching { c.playlistMetadata = MediaMetadata.Builder().setTitle(title).build() }
            c.prepare()
            c.play()
        }
    }

    /** Plays the tapped song of a list, or pauses / resumes it when it is already the current song. */
    fun playOrToggle(context: Context, scope: CoroutineScope, player: PlayerConnection, tracks: List<Track>, index: Int, title: String? = null) {
        val t = tracks.getOrNull(index) ?: return
        if (player.current?.mediaId == t.videoId) {
            player.toggle()
            return
        }
        play(context, scope, player, tracks, index, false, title)
    }

    fun playNext(context: Context, scope: CoroutineScope, player: PlayerConnection, tracks: List<Track>) {
        if (tracks.isEmpty()) return
        scope.launch {
            val c = controller(player) ?: return@launch failed(context)
            if (c.mediaItemCount == 0) {
                c.setMediaItems(tracks.map { it.toMediaItem() })
                c.prepare()
                c.play()
            } else {
                c.addMediaItems(c.currentMediaItemIndex + 1, tracks.map { it.toMediaItem() })
            }
            Msg.show(context, if (tracks.size == 1) context.getString(R.string.library_msg_play_next) else context.getString(R.string.library_msg_play_next_n, tracks.size))
        }
    }

    fun addToQueue(context: Context, scope: CoroutineScope, player: PlayerConnection, tracks: List<Track>) {
        if (tracks.isEmpty()) return
        scope.launch {
            val c = controller(player) ?: return@launch failed(context)
            if (c.mediaItemCount == 0) {
                c.setMediaItems(tracks.map { it.toMediaItem() })
                c.prepare()
                c.play()
            } else {
                c.addMediaItems(tracks.map { it.toMediaItem() })
            }
            Msg.show(context, if (tracks.size == 1) context.getString(R.string.library_msg_queued) else context.getString(R.string.library_msg_queued_n, tracks.size))
        }
    }

    /** Is the current song one of [ids]? */
    fun playingFrom(player: PlayerConnection, ids: Collection<String>): Boolean {
        val id = player.current?.mediaId ?: return false
        return id in ids
    }

    private fun failed(context: Context) = Msg.show(context, R.string.library_msg_player_not_ready)
}
