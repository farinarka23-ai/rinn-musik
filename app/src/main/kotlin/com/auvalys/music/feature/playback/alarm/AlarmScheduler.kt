package com.auvalys.music.feature.playback.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.util.Log
import java.time.ZoneId
import java.time.ZonedDateTime

/** Puts the alarms into Android's alarm manager: exact when allowed, otherwise inexact but allowed while idle. */
internal object AlarmScheduler {
    private const val TAG = "AuvalysAlarm"
    const val ACTION_FIRE = "com.auvalys.music.action.MUSIC_ALARM"
    const val EXTRA_ID = "alarm_id"

    /** Next time [alarm] rings strictly after [now], or null when it is off or has no playlist. */
    fun nextTrigger(alarm: MusicAlarm, now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault())): ZonedDateTime? {
        if (!alarm.enabled || alarm.playlistId == null) return null
        var day = now.toLocalDate()
        repeat(8) {
            val at = day.atTime(alarm.hour, alarm.minute).atZone(now.zone)
            if (at.isAfter(now) && alarm.allows(day.dayOfWeek.value)) return at
            day = day.plusDays(1)
        }
        return null
    }

    fun canExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        val am = context.getSystemService(AlarmManager::class.java) ?: return false
        return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
    }

    fun ignoresBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return true
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(true)
    }

    /** Reschedules every alarm from the stored list (boot, time change, update, app start). Call off the main thread. */
    fun scheduleAll(context: Context) {
        try {
            AlarmStore.load(context).forEach { schedule(context, it) }
        } catch (e: Exception) {
            Log.w(TAG, "rescheduling failed", e)
        }
    }

    /**
     * Plans [alarm]'s next ring after [after]. Right after a ring the caller passes a time a minute ahead, so an alarm
     * that fired a few seconds early is not planned for the same minute again.
     */
    fun schedule(context: Context, alarm: MusicAlarm, after: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault())) {
        try {
            val am = context.getSystemService(AlarmManager::class.java) ?: return
            val operation = fireIntent(context, alarm.id)
            am.cancel(operation)
            val at = nextTrigger(alarm, after) ?: return
            val millis = at.toInstant().toEpochMilli()
            if (canExact(context)) {
                val show = showIntent(context)
                if (show != null) {
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(millis, show), operation)
                } else {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, operation)
                }
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, operation)
            }
        } catch (e: Exception) {
            // a refused exact alarm (permission revoked meanwhile) falls back to an inexact one
            Log.w(TAG, "exact scheduling failed, trying inexact", e)
            runCatching {
                val am = context.getSystemService(AlarmManager::class.java) ?: return
                val at = nextTrigger(alarm, after) ?: return
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), fireIntent(context, alarm.id))
            }
        }
    }

    fun cancel(context: Context, id: String) {
        runCatching { context.getSystemService(AlarmManager::class.java)?.cancel(fireIntent(context, id)) }
    }

    private fun fireIntent(context: Context, id: String): PendingIntent {
        val intent =
            Intent(context, AlarmReceiver::class.java)
                .setAction(ACTION_FIRE)
                // the data makes each alarm's intent distinct, so cancelling one never cancels another
                .setData(android.net.Uri.parse("auvalys-alarm://$id"))
                .putExtra(EXTRA_ID, id)
        return PendingIntent.getBroadcast(context, id.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** Opens the app when the user taps the system's "next alarm" entry. */
    private fun showIntent(context: Context): PendingIntent? {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(context, 7001, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
