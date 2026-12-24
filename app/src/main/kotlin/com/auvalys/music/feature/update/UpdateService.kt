package com.auvalys.music.feature.update

import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.auvalys.music.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the app alive with a progress notification while an update downloads and its file is checked, and stops by itself
 * when the updater leaves those steps (UPDATE-CRASH.md 2.2). The download itself runs in [UpdateController]; if Android
 * refuses the service (a start from the background) the download goes on while the process lives.
 */
class UpdateService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private var foreground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        UpdateNotifications.ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == UpdateNotifications.ACTION_CANCEL) {
            // the "Batal" button of the notification (a plain start, no foreground promise to keep)
            UpdateController.cancel(this)
            if (!foreground) {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        val state = UpdateController.state.value
        if (!foreground) {
            // a service started with startForegroundService must go foreground, even when it is about to stop again
            foreground =
                try {
                    ServiceCompat.startForeground(
                        this,
                        UpdateNotifications.ID_PROGRESS,
                        build(state),
                        if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
                    )
                    true
                } catch (e: Exception) {
                    Log.i(TAG, "update notification could not go foreground: ${e.javaClass.simpleName}")
                    false
                }
            if (!foreground) {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (!working(state)) {
            finish()
            return START_NOT_STICKY
        }
        if (watcher == null) {
            watcher =
                scope.launch {
                    UpdateController.state.collect { s ->
                        if (working(s)) {
                            runCatching { NotificationManagerCompat.from(this@UpdateService).notify(UpdateNotifications.ID_PROGRESS, build(s)) }
                        } else {
                            finish()
                        }
                    }
                }
        }
        return START_NOT_STICKY
    }

    /** Android 15+: a data-sync service may run 6 h a day; stop cleanly when the system says so. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        finish()
    }

    private fun finish() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        foreground = false
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun working(s: UpdateState): Boolean = s is UpdateState.Downloading || (s is UpdateState.Working && !s.installing)

    private fun build(s: UpdateState): android.app.Notification {
        val cancel =
            PendingIntent.getService(
                this,
                0,
                Intent(this, UpdateService::class.java).setAction(UpdateNotifications.ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        return when (s) {
            is UpdateState.Downloading -> UpdateNotifications.progress(this, getString(R.string.update_downloading), s.done, s.total, cancel)
            else -> UpdateNotifications.progress(this, getString(R.string.update_preparing), 0L, 0L, cancel)
        }
    }

    private companion object {
        const val TAG = "AuvalysUpdate"
    }
}
