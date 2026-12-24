package com.auvalys.music.feature.playback.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.util.Log
import android.widget.Toast
import com.auvalys.music.R
import com.auvalys.music.graph
import com.auvalys.music.playback.PlaybackService
import kotlinx.coroutines.runBlocking

private const val TAG = "AuvalysAlarm"

/** Runs [work] on a background thread while the broadcast is kept alive; never throws. */
private fun BroadcastReceiver.async(work: () -> Unit) {
    val pending = goAsync()
    Thread {
        try {
            work()
        } catch (e: Throwable) {
            Log.w(TAG, "alarm work failed", e)
        } finally {
            runCatching { pending.finish() }
        }
    }.start()
}

/** A music alarm rang: reschedule it for its next day, then start the playlist. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AlarmScheduler.ACTION_FIRE) return
        val id = intent.getStringExtra(AlarmScheduler.EXTRA_ID) ?: return
        val app = context.applicationContext
        async {
            val alarm = AlarmStore.get(app, id) ?: return@async
            // the next ring is planned first, so a failure below never stops tomorrow's alarm
            AlarmScheduler.schedule(app, alarm, java.time.ZonedDateTime.now().plusSeconds(61))
            if (!alarm.enabled) return@async
            val playlistId = alarm.playlistId ?: return@async
            val unlocked = runCatching { app.getSystemService(UserManager::class.java)?.isUserUnlocked ?: true }.getOrDefault(true)
            if (unlocked && !playlistPlayable(app, playlistId)) {
                // the playlist is empty or gone: switch this alarm off and say so
                AlarmStore.setEnabled(app, id, false)
                AlarmScheduler.cancel(app, id)
                Handler(Looper.getMainLooper()).post {
                    runCatching { Toast.makeText(app, app.getString(R.string.playback_alarm_switched_off, alarm.timeText), Toast.LENGTH_LONG).show() }
                }
                return@async
            }
            PlaybackService.startAlarm(app, playlistId, alarm.random, alarm.id)
        }
    }

    private fun playlistPlayable(context: Context, playlistId: String): Boolean =
        try {
            runBlocking {
                val dao = context.graph.db.playlists()
                dao.get(playlistId) != null && dao.entries(playlistId).isNotEmpty()
            }
        } catch (e: Exception) {
            // when the database cannot be read, let the player try rather than silently dropping the alarm
            Log.w(TAG, "could not check the alarm's playlist", e)
            true
        }
}

/** The broadcasts that make [AlarmBootReceiver] plan every alarm again (security audit SEC-10: nothing else does). */
object AlarmBootActions {
    private val ACTIONS =
        setOf(
            "android.intent.action.BOOT_COMPLETED",
            "android.intent.action.LOCKED_BOOT_COMPLETED",
            "android.intent.action.TIME_SET",
            "android.intent.action.TIMEZONE_CHANGED",
            "android.intent.action.MY_PACKAGE_REPLACED",
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )

    fun accepts(action: String?): Boolean = action != null && action in ACTIONS
}

/** Boot (also before unlock), clock or time zone change, app update, exact-alarm permission change: plan all alarms again. */
class AlarmBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // not exported any more, and the action is checked as well: only these system broadcasts plan the alarms again
        if (!AlarmBootActions.accepts(intent.action)) return
        val app = context.applicationContext
        async { AlarmScheduler.scheduleAll(app) }
    }
}
