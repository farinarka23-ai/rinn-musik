package com.auvalys.music.feature.you

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.playback.MoodBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** The figures of a recap with the songs they name (the busiest day's song). */
internal class RecapExtra(val facts: RecapFacts, val daySong: SongEntity?) {
    companion object {
        val EMPTY = RecapExtra(RecapFacts.EMPTY, null)
    }
}

/**
 * Reading a recap's own figures (FEATURES 11.6, b56) and saying them: the plays of the period straight from the play
 * table (no new table, no schema change), the moods the app measured (files/song_mood.tsv, see MoodBook), and the
 * texts and labels the page, the story and the picture show.
 */
internal object RecapData {
    /** The figures of [period] (on the IO dispatcher); empty on any error. */
    suspend fun load(graph: AppGraph, context: Context, period: RecapPeriod, ranked: Rankings?): RecapExtra =
        withContext(Dispatchers.IO) {
            runCatching {
                val plays = ArrayList<RecapPlay>()
                graph.db.openHelper.readableDatabase.query(
                    "SELECT songId, startedAt, playedMs FROM play_event WHERE startedAt >= ? AND startedAt < ?",
                    arrayOf<Any?>(period.from, period.to),
                ).use { c -> while (c.moveToNext()) plays += RecapPlay(c.getString(0), c.getLong(1), c.getLong(2)) }
                val moods = moods(context)
                val facts = RecapFigures.compute(plays, period.kind, period.year, period.from, period.to, System.currentTimeMillis(), Days.zone()) { id -> moods[id] ?: MoodBook.measuredEnergy(id) }
                val daySong = facts.daySongId?.let { id -> ranked?.songs?.firstOrNull { it.song.id == id }?.song ?: graph.db.ytYou().song(id) }
                RecapExtra(facts, daySong)
            }.getOrDefault(RecapExtra.EMPTY)
        }

    /** The stored moods (song id to energy 0..1), read from MoodBook's file so they count before playback starts. */
    private fun moods(context: Context): Map<String, Float> {
        val f = File(context.filesDir, "song_mood.tsv")
        if (!f.exists()) return emptyMap()
        val out = HashMap<String, Float>()
        f.forEachLine { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@forEachLine
            val v = line.substring(tab + 1).substringBefore('\t').toIntOrNull() ?: return@forEachLine
            out[line.substring(0, tab)] = v.coerceIn(0, 1000) / 1000f
        }
        return out
    }

    private fun locale(context: Context): Locale = context.resources.configuration.locales[0] ?: Locale.getDefault()

    private fun pattern(context: Context, id: Int): DateTimeFormatter = DateTimeFormatter.ofPattern(context.getString(id), locale(context))

    private fun dateOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(Days.zone()).toLocalDate()

    /** A top song's plays are said from this many on (b57, owner: a small count is not a highlight). */
    const val PLAYS_WORTH_SAYING = 5

    /** One row of the "when" table: its plain [label] ("Okt", "Okt 2025", "2025"), its listening and whether it is the busiest. */
    class Row(val label: String, val ms: Long, val peak: Boolean)

    /**
     * The rows of the "when" table (b57: plain labels instead of the month initials under bars): the months (or years)
     * from the first one with listening to the last one that has begun, the latest 12 at most; empty for a period cut
     * into days (the busiest day has its own page) or with fewer than two busy slices.
     */
    fun rows(context: Context, f: RecapFacts): List<Row> {
        if (!f.hasBars || f.kind == BarKind.DAY) return emptyList()
        val loc = locale(context)
        val first = f.bars.indexOfFirst { it > 0 }
        val last = (f.upcoming - 1).coerceAtMost(f.bars.lastIndex)
        if (first < 0 || last < first) return emptyList()
        val from = maxOf(first, last - 11)
        val years = (from..last).map { dateOf(f.starts[it]).year }.toSet()
        return (from..last).map { i ->
            val d = dateOf(f.starts[i])
            val label =
                when (f.kind) {
                    BarKind.MONTH -> {
                        val m = d.month.getDisplayName(TextStyle.SHORT, loc).replaceFirstChar { it.titlecase(loc) }.removeSuffix(".")
                        if (years.size > 1) "$m ${d.year}" else m
                    }
                    else -> d.year.toString()
                }
            Row(label, f.bars[i], i == f.peakBar)
        }
    }

    /** One more fact for the picture and the hero card: the busiest month (or day, year), else the favourite hour. */
    fun note(context: Context, f: RecapFacts): String {
        val peak = peakLine(context, f)
        if (peak.isNotEmpty()) return peak
        return if (f.peakHour >= 0 && f.days > 0) context.getString(R.string.recap_most_at, hour(context, f.peakHour)) else ""
    }

    /** Share (0..100) of each part of the day (morning, midday, afternoon, evening) in the listening; all 0 without plays. */
    fun parts(f: RecapFacts): IntArray {
        val sums = LongArray(4)
        for (h in 0 until 24) sums[RecapFacts.partOf(h)] += f.hours.getOrElse(h) { 0L }
        return RecapFigures.percents(sums)
    }

    /** The busiest bar's name: "Oktober", "23 November" or "2025" (empty without one). */
    fun peakName(context: Context, f: RecapFacts): String {
        val i = f.peakBar
        if (i < 0) return ""
        val d = dateOf(f.starts[i])
        return when (f.kind) {
            BarKind.MONTH -> d.month.getDisplayName(TextStyle.FULL, locale(context)).replaceFirstChar { it.titlecase(locale(context)) } + if (f.starts.size > 12) " ${d.year}" else ""
            BarKind.DAY -> keepDate(pattern(context, R.string.recap_pattern_date).format(d))
            BarKind.YEAR -> d.year.toString()
        }
    }

    /** "Paling ramai di bulan Oktober" (empty when fewer than two bars have listening). */
    fun peakLine(context: Context, f: RecapFacts): String {
        if (!f.hasBars) return ""
        val name = peakName(context, f)
        return context.getString(
            when (f.kind) {
                BarKind.MONTH -> R.string.recap_peak_month
                BarKind.DAY -> R.string.recap_peak_day
                BarKind.YEAR -> R.string.recap_peak_year
            },
            name,
        )
    }

    /** The story's kicker over the busiest bar. */
    fun busiestKicker(f: RecapFacts): Int =
        when (f.kind) {
            BarKind.MONTH -> R.string.recap_busiest_month
            BarKind.DAY -> R.string.recap_busiest_day
            BarKind.YEAR -> R.string.recap_busiest_year
        }

    /** "Sabtu, 14 November". */
    fun longDay(context: Context, epochDay: Long): String =
        keepDate(pattern(context, R.string.recap_pattern_long_day).format(LocalDate.ofEpochDay(epochDay)).replaceFirstChar { it.titlecase(locale(context)) })

    /**
     * A date whose day number stays on one line with its month ("Jumat, 27 November" breaks after the comma, never between
     * 27 and November; "Friday, November 27" too): the space after a number, and the space before a number that does not
     * follow a comma, become no-break spaces.
     */
    fun keepDate(text: String): String = text.replace(Regex("(?<=\\d) |(?<!,) (?=\\d)"), "\u00A0")

    /** "21.00" / "9 PM". */
    fun hour(context: Context, hour: Int): String = pattern(context, R.string.recap_pattern_hour).format(LocalTime.of(hour.coerceIn(0, 23), 0))

    /** "Pagi", "Siang", "Sore" or "Malam". */
    fun partName(context: Context, part: Int): String =
        context.getString(
            when (part) {
                0 -> R.string.recap_part_0
                1 -> R.string.recap_part_1
                2 -> R.string.recap_part_2
                else -> R.string.recap_part_3
            },
        )

    /** "Tenang", "Santai" or "Bersemangat". */
    fun moodName(context: Context, band: Int): String =
        context.getString(
            when (band) {
                0 -> R.string.recap_mood_0
                1 -> R.string.recap_mood_1
                else -> R.string.recap_mood_2
            },
        )

    /** "2.140 menit" for [ms] of listening. */
    fun minutes(context: Context, ms: Long): String = context.getString(R.string.recap_minutes_count, NumberFormat.getIntegerInstance().format(ms / 60_000))
}
