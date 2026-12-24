package com.auvalys.music.feature.downloads

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.auvalys.music.MainActivity
import com.auvalys.music.R
import com.auvalys.music.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps the app alive with a notification while songs download. Stops by itself when the queue is empty. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private var foreground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DownloadEngine.serviceRunning = true
        createChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL_ALL) DownloadEngine.cancelAll(this, graph)
        if (!foreground) {
            foreground =
                try {
                    ServiceCompat.startForeground(
                        this,
                        NOTIFICATION_ID,
                        build(DownloadEngine.status.value),
                        if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
                    )
                    true
                } catch (e: Exception) {
                    // refused (background start or time limit): downloads go on while the app lives
                    Log.i(TAG, "download notification could not go foreground", e)
                    false
                }
            if (!foreground) {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (watcher == null) {
            watcher =
                scope.launch {
                    // give the queue a moment to fill before deciding there is nothing to do
                    delay(1_500)
                    while (true) {
                        val s = DownloadEngine.status.value
                        if (!s.busy) {
                            finish()
                            return@launch
                        }
                        notify(build(s))
                        delay(1_000)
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
        DownloadEngine.serviceRunning = false
        scope.cancel()
        super.onDestroy()
    }

    private fun notify(n: android.app.Notification) {
        runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, n) }
    }

    private fun build(s: DownloadEngine.Status): android.app.Notification {
        val total = s.active.size + s.queued
        val title =
            if (total <= 1 && s.active.size == 1) {
                s.active[0].title
            } else {
                resources.getQuantityString(R.plurals.downloads_notification_n_songs, total.coerceAtLeast(1), total.coerceAtLeast(1))
            }
        val bytes = s.active.sumOf { it.bytes }
        val all = s.active.sumOf { it.total }
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val cancel =
            PendingIntent.getService(
                this,
                1,
                Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL_ALL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(getString(R.string.downloads_notification_text))
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(open)
            .setProgress(100, if (all > 0) ((bytes * 100) / all).toInt() else 0, all <= 0)
            .addAction(0, getString(R.string.downloads_cancel), cancel)
            .build()
    }

    companion object {
        private const val TAG = "AuvalysDownloads"
        private const val CHANNEL = "auvalys_downloads"
        private const val NOTIFICATION_ID = 4107
        const val ACTION_CANCEL_ALL = "com.auvalys.music.downloads.CANCEL_ALL"

        fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL) != null) return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.downloads_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
            )
        }
    }
}
