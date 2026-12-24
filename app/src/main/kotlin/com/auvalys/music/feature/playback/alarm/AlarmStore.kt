package com.auvalys.music.feature.playback.alarm

import android.content.Context
import android.util.Log
import com.auvalys.music.playback.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * One music alarm. [days] holds ISO day numbers (1 = Monday ... 7 = Sunday); empty = every day.
 * [playlistTitle] is the name when it was chosen, shown if the playlist can no longer be read.
 */
@Serializable
data class MusicAlarm(
    val id: String = UUID.randomUUID().toString(),
    val hour: Int = 7,
    val minute: Int = 0,
    val enabled: Boolean = true,
    val playlistId: String? = null,
    val playlistTitle: String? = null,
    val random: Boolean = false,
    val days: Set<Int> = emptySet(),
) {
    val minutesOfDay: Int get() = hour * 60 + minute

    val timeText: String get() = formatTime(hour, minute)

    fun allows(isoDay: Int): Boolean = days.isEmpty() || isoDay in days
}

@Serializable
internal data class AlarmFile(val version: Int = 1, val alarms: List<MusicAlarm> = emptyList())

internal fun formatTime(hour: Int, minute: Int): String = String.format(Locale.ROOT, "%02d:%02d", hour, minute)

/**
 * The alarms, kept in device-protected storage (`alarms/alarms.json`) so they can be rescheduled and fired before the
 * phone is unlocked for the first time after a reboot. Small file, written atomically.
 */
internal object AlarmStore {
    private const val TAG = "AuvalysAlarm"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val state = MutableStateFlow<List<MusicAlarm>>(emptyList())
    @Volatile private var loaded = false

    val alarms: StateFlow<List<MusicAlarm>> = state.asStateFlow()

    private fun file(context: Context): File {
        val dp = context.applicationContext.createDeviceProtectedStorageContext()
        return File(dp.filesDir, "alarms/alarms.json")
    }

    /** Reads the file once per process; later calls return the in-memory list. Call off the main thread. */
    @Synchronized
    fun load(context: Context): List<MusicAlarm> {
        if (loaded) return state.value
        val f = file(context)
        val list =
            try {
                AtomicFiles.sweep(f.parentFile ?: f)
                AtomicFiles.read(f)?.let { json.decodeFromString(AlarmFile.serializer(), it).alarms } ?: emptyList()
            } catch (e: Exception) {
                // a broken file drops only itself
                Log.w(TAG, "alarm file unreadable, starting empty", e)
                emptyList()
            }
        state.value = list
        loaded = true
        return list
    }

    fun get(context: Context, id: String): MusicAlarm? = load(context).firstOrNull { it.id == id }

    /** Changes the list and writes it. Call off the main thread. */
    @Synchronized
    fun update(context: Context, change: (List<MusicAlarm>) -> List<MusicAlarm>): List<MusicAlarm> {
        val next = change(load(context))
        state.value = next
        try {
            AtomicFiles.write(file(context), json.encodeToString(AlarmFile.serializer(), AlarmFile(alarms = next)))
        } catch (e: Exception) {
            Log.w(TAG, "could not save alarms", e)
        }
        return next
    }

    fun upsert(context: Context, alarm: MusicAlarm): List<MusicAlarm> =
        update(context) { list -> if (list.any { it.id == alarm.id }) list.map { if (it.id == alarm.id) alarm else it } else list + alarm }

    fun remove(context: Context, id: String): List<MusicAlarm> = update(context) { list -> list.filter { it.id != id } }

    fun setEnabled(context: Context, id: String, enabled: Boolean): List<MusicAlarm> =
        update(context) { list -> list.map { if (it.id == id) it.copy(enabled = enabled) else it } }
}
