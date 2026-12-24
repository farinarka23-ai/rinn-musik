package com.auvalys.music.feature.lyrics

import android.content.Context
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.PlayerPlugin
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The playback service's player, seen from inside the app process (no extra connection to the service). Used by the
 * lock-screen lyrics and the Dynamic Island, which must work while no screen of the app is open. Call it on the main
 * thread only, like the player itself.
 */
object PlayerHub {
    @Volatile var player: Player? = null
        private set

    private val watchers = CopyOnWriteArrayList<(Player?) -> Unit>()

    /** [block] is called now and whenever the player is created or released. */
    fun watch(block: (Player?) -> Unit): () -> Unit {
        watchers += block
        block(player)
        return { watchers -= block }
    }

    internal val plugin =
        object : PlayerPlugin {
            override fun onPlayerCreated(context: Context, graph: AppGraph, player: ExoPlayer) {
                this@PlayerHub.player = player
                for (w in watchers) runCatching { w(player) }
            }

            override fun onPlayerReleased() {
                player = null
                for (w in watchers) runCatching { w(null) }
            }
        }
}
