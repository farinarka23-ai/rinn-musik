package com.auvalys.music.feature.update

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.auvalys.music.MainActivity
import com.auvalys.music.R
import java.util.Locale

/** The notifications of the updater, all in the channel "Pembaruan" (low importance, no sound). */
object UpdateNotifications {
    const val CHANNEL = "auvalys_updates"

    /** "Pembaruan tersedia" (background check). */
    const val ID_AVAILABLE = 4210

    /** The download and install progress (the foreground service's notification). */
    const val ID_PROGRESS = 4211

    /** "Ketuk untuk memasang": the system's confirm screen could not be opened over another app. */
    const val ID_CONFIRM = 4212

    /** "Auvalys sudah diperbarui". */
    const val ID_UPDATED = 4213

    /** Action of the intent a notification sends to the main screen: show the update alert. */
    const val ACTION_SHOW = "com.auvalys.music.action.UPDATE"

    /** Action of the "Batal" button of the progress notification. */
    const val ACTION_CANCEL = "com.auvalys.music.action.UPDATE_CANCEL"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.update_channel), NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                setSound(null, null)
            },
        )
    }

    /** True when the app may post notifications (the permission on Android 13+, and the user's own switch). */
    fun allowed(context: Context): Boolean = runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(false)

    private fun openApp(context: Context, request: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            request,
            Intent(context, MainActivity::class.java).setAction(ACTION_SHOW).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun base(context: Context): NotificationCompat.Builder {
        ensureChannel(context)
        return NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification).setSilent(true)
    }

    @SuppressLint("MissingPermission")
    private fun post(context: Context, id: Int, n: Notification) {
        if (!allowed(context)) return
        runCatching { NotificationManagerCompat.from(context).notify(id, n) }
    }

    fun cancel(context: Context, id: Int) {
        runCatching { NotificationManagerCompat.from(context).cancel(id) }
    }

    /** "Pembaruan tersedia": tapping it opens the app on the update alert. */
    fun available(context: Context, manifest: UpdateManifest) {
        val n =
            base(context)
                .setContentTitle(context.getString(R.string.update_title))
                .setContentText(context.getString(R.string.update_notify_text, manifest.name))
                .setContentIntent(openApp(context, 1))
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .build()
        post(context, ID_AVAILABLE, n)
    }

    /** The progress of the download ([done] of [total] bytes) or, with [total] 0, a step without a length. */
    fun progress(context: Context, title: String, done: Long, total: Long, cancel: PendingIntent?): Notification {
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        val b =
            base(context)
                .setContentTitle(title)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setContentIntent(openApp(context, 2))
        if (total > 0) {
            b.setContentText(context.getString(R.string.update_progress, UpdateRules.megabytes(done, locale), UpdateRules.megabytes(total, locale)))
            b.setProgress(100, UpdateRules.percent(done, total), false)
        } else {
            b.setProgress(0, 0, true)
        }
        if (cancel != null) b.addAction(0, context.getString(R.string.look_cancel), cancel)
        return b.build()
    }

    /** "Pembaruan siap": the install screen is waiting; tapping opens the app, which then shows it. */
    fun confirm(context: Context) {
        val n =
            base(context)
                .setContentTitle(context.getString(R.string.update_ready))
                .setContentText(context.getString(R.string.update_ready_text))
                .setContentIntent(openApp(context, 3))
                .setAutoCancel(true)
                .build()
        post(context, ID_CONFIRM, n)
    }

    /** "Auvalys sudah diperbarui", posted by the new version after an update this app started. */
    fun updated(context: Context, versionName: String) {
        val n =
            base(context)
                .setContentTitle(context.getString(R.string.update_done))
                .setContentText(context.getString(R.string.update_installed, versionName))
                .setContentIntent(
                    PendingIntent.getActivity(context, 4, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
                )
                .setAutoCancel(true)
                .build()
        post(context, ID_UPDATED, n)
    }
}
