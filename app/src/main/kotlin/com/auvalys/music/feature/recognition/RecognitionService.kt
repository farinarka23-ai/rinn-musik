package com.auvalys.music.feature.recognition

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.auvalys.music.R
import com.auvalys.music.core.db.RecognitionEntity
import com.auvalys.music.graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.time.Duration

/**
 * Background recognition started from the Quick Settings tile: a microphone foreground service that listens, shows its
 * progress in a notification and ends with a result notification ("listen on Auvalys") that stays until dismissed.
 */
class RecognitionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            job?.cancel()
            finish(null)
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_NOT_STICKY
        ensureChannel(this)
        val started =
            runCatching {
                ServiceCompat.startForeground(
                    this,
                    PROGRESS_ID,
                    progress(getString(R.string.recognition_notif_listening)),
                    if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
                )
            }.isSuccess
        if (!started) {
            // Android refused the microphone service (background start or missing permission): say so and stop
            post(result(getString(R.string.recognition_notif_failed), null, null, null))
            stopSelf()
            return START_NOT_STICKY
        }
        job =
            scope.launch {
                val done =
                    try {
                        val row =
                            withTimeout(MAX_MS) {
                                Recognizer.listenAndIdentify(
                                    this@RecognitionService,
                                    graph,
                                    onProcessing = { update(progress(getString(R.string.recognition_notif_identifying))) },
                                )
                            }
                        if (row == null) {
                            result(getString(R.string.recognition_notif_no_match), getString(R.string.recognition_no_match_hint), null, null)
                        } else {
                            result(row.title, row.artist, cover(row), row)
                        }
                    } catch (e: TimeoutCancellationException) {
                        result(getString(R.string.recognition_notif_failed), null, null, null)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: RecognitionFailed) {
                        val reason =
                            when (e.failure) {
                                RecognitionFailure.PERMISSION -> R.string.recognition_error_permission
                                RecognitionFailure.MICROPHONE -> R.string.recognition_error_microphone
                                RecognitionFailure.NETWORK -> R.string.recognition_error_network
                                RecognitionFailure.BUSY -> R.string.recognition_error_busy
                                RecognitionFailure.UNAVAILABLE -> R.string.recognition_error_unavailable
                                RecognitionFailure.OTHER -> null
                            }
                        result(getString(R.string.recognition_notif_failed), reason?.let { getString(it) }, null, null)
                    } catch (e: Exception) {
                        result(getString(R.string.recognition_notif_failed), null, null, null)
                    }
                finish(done)
            }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+ limit for some service types; never reached in 12 s, but stop cleanly if it is
        job?.cancel()
        finish(null)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun finish(done: Notification?) {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        done?.let(::post)
        stopSelf()
    }

    private fun update(n: Notification) {
        runCatching { NotificationManagerCompat.from(this).notify(PROGRESS_ID, n) }
    }

    private fun post(n: Notification) {
        try {
            NotificationManagerCompat.from(this).notify(RESULT_ID, n)
        } catch (_: SecurityException) {
            // notifications not allowed: nothing to show
        }
    }

    private fun progress(text: String): Notification {
        val cancel =
            PendingIntent.getService(
                this,
                1,
                Intent(this, RecognitionService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.recognition_ic_mic)
            .setContentTitle(getString(R.string.recognition_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(0, 0, true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.recognition_cancel), cancel)
            .build()
    }

    private fun result(title: String, text: String?, cover: Bitmap?, row: RecognitionEntity?): Notification {
        // the result travels as the history row id, so it opens correctly even after the app process was gone
        val open =
            PendingIntent.getActivity(
                this,
                (row?.id ?: 0L).toInt(),
                RecognitionActivity.intent(this, resultId = row?.id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.recognition_ic_mic)
            .setContentTitle(title)
            .setContentText(text)
            .setLargeIcon(cover)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .apply { if (row != null) addAction(0, getString(R.string.recognition_notif_listen), open) }
            .build()
    }

    /** The cover as a 200 px picture, if it arrives within 1.5 s. */
    private suspend fun cover(row: RecognitionEntity): Bitmap? {
        val url = row.artworkUrl ?: row.artworkLargeUrl ?: return null
        return withTimeoutOrNull(1_500) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val client = graph.http.newBuilder().callTimeout(Duration.ofMillis(1_500)).build()
                    val bytes = client.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body?.bytes() else null } ?: return@runCatching null
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / (sample * 2) >= COVER_PX && bounds.outHeight / (sample * 2) >= COVER_PX) sample *= 2
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@runCatching null
                    if (bmp.width > COVER_PX * 1.5) Bitmap.createScaledBitmap(bmp, COVER_PX, bmp.height * COVER_PX / bmp.width, true) else bmp
                }.getOrNull()
            }
        }
    }

    companion object {
        const val CHANNEL_ID = "recognition"
        private const val PROGRESS_ID = 7101
        private const val RESULT_ID = 7102
        private const val ACTION_CANCEL = "com.auvalys.music.recognition.CANCEL"
        private const val COVER_PX = 200
        /** Recording (12 s) plus a lookup with its retries never takes this long; a hard stop for the microphone service. */
        private const val MAX_MS = 120_000L

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.recognition_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                },
            )
        }
    }
}
