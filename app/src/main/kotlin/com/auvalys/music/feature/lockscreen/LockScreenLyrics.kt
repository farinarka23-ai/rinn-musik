package com.auvalys.music.feature.lockscreen

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import com.auvalys.music.feature.lyrics.LyricsPrefs
import com.auvalys.music.graph
import com.auvalys.music.feature.lyrics.PlayerHub
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * Lyrics on the lock screen (17): while the setting is on, the page is started when the screen turns OFF (so the
 * system lock screen never flashes first) if something plays; it closes on unlock, when the screen comes on without
 * a lock, at the next screen-off when nothing plays, or when the queue empties.
 */
object LockScreenLyrics {
    private var receiver: BroadcastReceiver? = null
    private var page: WeakReference<LockScreenActivity>? = null

    internal fun attach(activity: LockScreenActivity?) {
        page = activity?.let { WeakReference(it) }
    }

    fun start(context: Context) {
        val app = context.applicationContext
        app.graph.scope.launch {
            app.graph.prefs.flow(LyricsPrefs.LockScreen).collectLatest { on ->
                ContextCompat.getMainExecutor(app).execute { if (on) register(app) else unregister(app) }
            }
        }
    }

    /** Re-reads the setting at once (after the switch was flipped). */
    fun refresh(context: Context) {
        val app = context.applicationContext
        app.graph.scope.launch {
            val on = app.graph.prefs.now(LyricsPrefs.LockScreen)
            ContextCompat.getMainExecutor(app).execute { if (on) register(app) else unregister(app) }
        }
    }

    private fun register(app: Context) {
        if (receiver != null) return
        val r =
            object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    try {
                        when (intent.action) {
                            Intent.ACTION_SCREEN_OFF -> onScreenOff(app)
                            Intent.ACTION_USER_PRESENT -> close()
                            Intent.ACTION_SCREEN_ON -> {
                                val km = app.getSystemService(KeyguardManager::class.java)
                                if (km != null && !km.isKeyguardLocked) close()
                            }
                        }
                    } catch (e: RuntimeException) {
                        Log.w("AuvalysLock", "lock screen event failed", e)
                    }
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
        try {
            ContextCompat.registerReceiver(app, r, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiver = r
        } catch (e: RuntimeException) {
            Log.w("AuvalysLock", "receiver failed", e)
        }
    }

    private fun unregister(app: Context) {
        val r = receiver ?: return
        receiver = null
        runCatching { app.unregisterReceiver(r) }
        close()
    }

    private fun shouldShow(app: Context): Boolean {
        val p = PlayerHub.player ?: return false
        if (!p.playWhenReady || p.currentMediaItem == null) return false
        if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED) return false
        val audio = app.getSystemService(AudioManager::class.java)
        val mode = audio?.mode ?: AudioManager.MODE_NORMAL
        if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_RINGTONE) return false
        return OverlayPermission.granted(app)
    }

    private fun onScreenOff(app: Context) {
        if (!shouldShow(app)) {
            close()
            return
        }
        if (page?.get()?.isFinishing == false) return
        val intent =
            Intent(app, LockScreenActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
            )
        try {
            app.startActivity(intent)
        } catch (e: RuntimeException) {
            Log.w("AuvalysLock", "could not start the lock-screen page", e)
        }
    }

    fun close() {
        page?.get()?.let { if (!it.isFinishing) it.finish() }
        page = null
    }

    /** True on Android 8.1+ where the activity attribute works; older phones get window flags. */
    internal val modernFlags: Boolean get() = Build.VERSION.SDK_INT >= 27
}
