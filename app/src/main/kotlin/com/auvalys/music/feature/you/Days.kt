package com.auvalys.music.feature.you

import android.content.Context
import com.auvalys.music.R
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone

/**
 * Local wall-clock days as "epoch days" (days since 1 Jan 1970 in the phone's time zone). Plays are stored in UTC ms;
 * every day-based feature (history groups, streak, periods) goes through here.
 */
internal object Days {
    const val DAY_MS = 86_400_000L

    fun zone(): ZoneId = ZoneId.systemDefault()

    /** The time zone offset in ms at [at] (the database groups plays by this offset). */
    fun offset(at: Long = System.currentTimeMillis()): Long = TimeZone.getDefault().getOffset(at).toLong()

    fun dayOf(ms: Long, offset: Long = offset(ms)): Long = Math.floorDiv(ms + offset, DAY_MS)

    fun today(): Long = dayOf(System.currentTimeMillis())

    /** UTC ms of the start of local [day]. */
    fun startOf(day: Long): Long = LocalDate.ofEpochDay(day).atStartOfDay(zone()).toInstant().toEpochMilli()

    fun startOf(date: LocalDate): Long = date.atStartOfDay(zone()).toInstant().toEpochMilli()

    fun dateOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone()).toLocalDate()

    /** Monday of the week [date] is in. */
    fun mondayOf(date: LocalDate): LocalDate = date.with(DayOfWeek.MONDAY)

    fun now(): ZonedDateTime = ZonedDateTime.now(zone())

    /** "1 j 23 mnt", "23 mnt" or "45 dtk". */
    fun listenText(context: Context, ms: Long): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        return when {
            h > 0 -> context.getString(R.string.you_time_h_m, h.toInt(), m.toInt())
            m > 0 -> context.getString(R.string.you_time_m, m.toInt())
            else -> context.getString(R.string.you_time_s, totalSec.toInt())
        }
    }

    /** hh:mm:ss of a listening time (time transfer). */
    fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "%02d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
    }
}
