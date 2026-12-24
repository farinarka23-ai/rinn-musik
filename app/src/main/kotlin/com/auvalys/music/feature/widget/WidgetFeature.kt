package com.auvalys.music.feature.widget

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.exoplayer.ExoPlayer
import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.PlayerPlugin

/** Home-screen widgets (FEATURES.md section 24). */
object WidgetFeature : Feature {
    override val id = "widget"

    override fun onAppStart(context: Context, graph: AppGraph) {
        // redraw about 4 s after the app starts (a new install, an update or a process restart)
        val app = context.applicationContext
        Handler(Looper.getMainLooper()).postDelayed({ runCatching { WidgetUpdater.requestFull(app, refreshStreak = true) } }, 4_000L)
    }

    override fun playerPlugin(): PlayerPlugin =
        object : PlayerPlugin {
            override fun onPlayerCreated(context: Context, graph: AppGraph, player: ExoPlayer) {
                runCatching { WidgetHub.attach(context, player) }
            }

            override fun onPlayerReleased() {
                runCatching { WidgetHub.detach() }
            }
        }
}
