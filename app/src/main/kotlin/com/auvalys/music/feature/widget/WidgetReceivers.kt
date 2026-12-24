package com.auvalys.music.feature.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.auvalys.music.core.feature.Account
import com.auvalys.music.graph
import com.auvalys.music.playback.PlaybackService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The five widget entries share one behaviour; the classes only differ in their size info (res/xml/widget_info_*). */
open class PlayerWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetUpdater.requestIds(context, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle?) {
        WidgetUpdater.requestIds(context, intArrayOf(appWidgetId))
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        WidgetSettingsStore.delete(context, appWidgetIds)
    }

    override fun onEnabled(context: Context) {
        WidgetUpdater.requestFull(context, refreshStreak = true)
    }
}

class Widget4x2Provider : PlayerWidgetProvider()

class Widget2x2Provider : PlayerWidgetProvider()

class Widget4x1Provider : PlayerWidgetProvider()

class Widget2x4Provider : PlayerWidgetProvider()

class Widget1x1Provider : PlayerWidgetProvider()

/** Redraws the widgets after a phone restart or an app update (never left on the launcher's grey tile). */
class WidgetBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_LOCKED_BOOT_COMPLETED ->
                runCatching { WidgetUpdater.requestFull(context, refreshStreak = true) }
        }
    }
}

/**
 * The widget buttons. While the playback service runs, the live player is used directly; otherwise a media controller
 * connects to the service. If the system refuses to start it, the tap does nothing (FEATURES.md 24.3 and 35).
 */
class WidgetControlReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val app = context.applicationContext
        if (action == ACTION_LIKE) {
            toggleLike(app)
            return
        }
        val live = WidgetHub.player
        if (live != null) {
            runCatching { perform(live, action) }.onFailure { Log.w("AuvalysWidget", "control failed", it) }
            return
        }
        val pending = goAsync()
        val main = Handler(Looper.getMainLooper())
        var finished = false
        fun finish() {
            if (!finished) {
                finished = true
                runCatching { pending.finish() }
            }
        }
        try {
            val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
            main.postDelayed({
                if (!future.isDone) future.cancel(true)
                finish()
            }, 8_000L)
            future.addListener(
                {
                    try {
                        val controller = future.get()
                        runCatching { perform(controller, action) }
                        // keep the connection a moment so the command reaches the service, then let go
                        main.postDelayed({ runCatching { controller.release() } }, 3_000L)
                    } catch (t: Throwable) {
                        Log.w("AuvalysWidget", "player not reachable", t)
                    } finally {
                        finish()
                    }
                },
                ContextCompat.getMainExecutor(app),
            )
        } catch (t: Throwable) {
            Log.w("AuvalysWidget", "player not reachable", t)
            finish()
        }
    }

    private fun perform(p: Player, action: String) {
        when (action) {
            ACTION_PLAY_PAUSE ->
                if (p.isPlaying) {
                    p.pause()
                } else {
                    if (p.playbackState == Player.STATE_IDLE && p.mediaItemCount > 0) p.prepare()
                    p.play()
                }
            ACTION_NEXT -> p.seekToNext()
            ACTION_PREVIOUS -> p.seekToPrevious()
        }
    }

    private fun toggleLike(context: Context) {
        val now = WidgetHub.now ?: return
        val liked = !now.liked
        WidgetHub.setLikedLocally(now.id, liked)
        WidgetUpdater.requestFull(context)
        val graph = context.graph
        graph.scope.launch(Dispatchers.IO) {
            runCatching {
                graph.db.songs().setLiked(now.id, if (liked) System.currentTimeMillis() else null)
                if (!now.id.startsWith("local:")) Account.active?.setLiked(now.id, liked)
            }.onFailure { Log.w("AuvalysWidget", "like failed", it) }
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "com.auvalys.music.widget.PLAY_PAUSE"
        const val ACTION_NEXT = "com.auvalys.music.widget.NEXT"
        const val ACTION_PREVIOUS = "com.auvalys.music.widget.PREVIOUS"
        const val ACTION_LIKE = "com.auvalys.music.widget.LIKE"

        fun pending(context: Context, action: String): PendingIntent {
            val code =
                when (action) {
                    ACTION_PLAY_PAUSE -> 7101
                    ACTION_NEXT -> 7102
                    ACTION_PREVIOUS -> 7103
                    else -> 7104
                }
            val intent = Intent(context, WidgetControlReceiver::class.java).setAction(action)
            return PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }
}
