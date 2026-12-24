package com.auvalys.music.feature.you

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** One stored play, as the recap's figures read it. */
internal class RecapPlay(val songId: String, val at: Long, val ms: Long)

/** How the bars of "your mark" cut the period: one bar per month, per day or per year. */
internal enum class BarKind { MONTH, DAY, YEAR }

/** Which kind of period a recap covers (the bars follow it). */
internal enum class PeriodKind { YEAR, DAYS30, ALL }

/**
 * The figures of a recap that only the plays themselves tell (FEATURES 11.6, b56): when in the period the listening
 * happened ([bars], one per month, day or year), at which hour of the day, on how many days and in the longest run of
 * days, the busiest day and the song played most often on it, the first song of the period, and the share of calm,
 * easy and upbeat songs among the songs whose mood the app measured while they played (MoodBook).
 */
internal class RecapFacts(
    val kind: BarKind,
    /** Listening (ms) per bar, oldest first. */
    val bars: LongArray,
    /** Local start of each bar's slice (UTC ms). */
    val starts: LongArray,
    /** Bars from this index on have not begun yet (the rest of a year in progress); bars.size when all have. */
    val upcoming: Int,
    /** The bar with the most listening, -1 without plays. */
    val peakBar: Int,
    /** Listening (ms) per hour of the day (0..23, local time, by the play's start). */
    val hours: LongArray,
    val peakHour: Int,
    /** Days with at least one play. */
    val days: Int,
    /** The longest run of days in a row with a play, inside the period. */
    val longestStreak: Int,
    /** The local epoch day with the most listening (-1 without plays) and that listening. */
    val busiestDay: Long,
    val busiestDayMs: Long,
    /** The song played most often on [busiestDay] and how often. */
    val daySongId: String?,
    val daySongPlays: Int,
    /** The period's first play. */
    val firstSongId: String?,
    val firstAt: Long,
    /** Listening (ms) in calm, easy and upbeat songs among the measured ones; null when too little was measured. */
    val moods: LongArray?,
    /** Share of the listening whose song has a measured mood (0..1). */
    val measuredShare: Float,
    /** Stored plays in the period (b58, for "Karakter kamu"). */
    val plays: Int = 0,
    /** The longest session (plays less than [RecapFigures.SESSION_GAP_MS] apart), as listening time (b58). */
    val longestSessionMs: Long = 0L,
    /** Sessions in the period (b58). */
    val sessions: Int = 0,
    /** Days the period has run so far: from its start (all time: the first play) to today, at least 1 (b58). */
    val spanDays: Int = 0,
) {
    val hasBars: Boolean get() = bars.count { it > 0 } >= 2

    /** The busiest part of the day: 0 morning (4-10), 1 midday (10-15), 2 afternoon (15-18), 3 evening/night (18-4). */
    val dayPart: Int get() = partOf(peakHour)

    /** The mood band with the most listening (0 calm, 1 easy, 2 upbeat), -1 without moods. */
    val mood: Int get() = moods?.let { m -> m.indices.maxByOrNull { m[it] } } ?: -1

    /** Share (0..100, rounded) of band [i] in the measured listening; the three always add up to 100. */
    fun moodPercent(i: Int): Int {
        val m = moods ?: return 0
        return RecapFigures.percents(m)[i]
    }

    /** Listening (ms) from hour [from] up to (not including) hour [until], wrapping past midnight (b58). */
    fun hoursMs(from: Int, until: Int): Long {
        var sum = 0L
        var h = ((from % 24) + 24) % 24
        val end = ((until % 24) + 24) % 24
        do {
            sum += hours.getOrElse(h) { 0L }
            h = (h + 1) % 24
        } while (h != end)
        return sum
    }

    /** All listening (ms) of the hours of the day. */
    val totalMs: Long get() = hours.sum()

    companion object {
        val EMPTY = RecapFacts(BarKind.MONTH, LongArray(0), LongArray(0), 0, -1, LongArray(24), -1, 0, 0, -1, 0, null, 0, null, 0, null, 0f)

        fun partOf(hour: Int): Int =
            when (hour) {
                in 4..9 -> 0
                in 10..14 -> 1
                in 15..17 -> 2
                else -> 3
            }
    }
}

/** The maths of [RecapFacts] (pure, unit-tested in RecapFactsTest). */
internal object RecapFigures {
    /** Songs with energy under this are calm (ballads measure 0.04 to 0.47, ordinary songs about 0.4). */
    const val CALM_MAX = 0.38f

    /** Songs with energy from this on are upbeat (upbeat pop 0.61 to 0.70, DJ edits 0.66 to 0.87). */
    const val UPBEAT_MIN = 0.58f

    /** Moods are shown only when at least this share of the listening was measured, over at least [MOOD_SONGS] songs. */
    const val MOOD_SHARE = 0.3f
    const val MOOD_SONGS = 5

    /** Plays less than this apart (from the end of one to the start of the next) belong to one session (b58). */
    const val SESSION_GAP_MS = 30L * 60_000L

    /** At most this many day bars (an all-time recap of a short history). */
    private const val MAX_DAY_BARS = 31

    /** At most this many month bars before an all-time recap counts years. */
    private const val MAX_MONTH_BARS = 24

    /**
     * The figures of [plays] in the period [from, to) of [kind] ([year] for a calendar year), at [now] in [zone];
     * [energy] gives a song's measured energy (0..1) or null.
     */
    fun compute(plays: List<RecapPlay>, kind: PeriodKind, year: Int, from: Long, to: Long, now: Long, zone: ZoneId, energy: (String) -> Float?): RecapFacts {
        val inside = plays.filter { it.at >= from && it.at < to && it.ms > 0 }
        if (inside.isEmpty()) return RecapFacts.EMPTY
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val first = inside.minByOrNull { it.at }!!
        val firstDate = Instant.ofEpochMilli(first.at).atZone(zone).toLocalDate()

        // the slices of the bars
        val barKind: BarKind
        val startDates: List<LocalDate>
        when (kind) {
            PeriodKind.YEAR -> {
                barKind = BarKind.MONTH
                startDates = (1..12).map { LocalDate.of(year, it, 1) }
            }
            PeriodKind.DAYS30 -> {
                barKind = BarKind.DAY
                startDates = (29 downTo 0).map { today.minusDays(it.toLong()) }
            }
            PeriodKind.ALL -> {
                val months = ChronoUnit.MONTHS.between(firstDate.withDayOfMonth(1), today.withDayOfMonth(1)).toInt() + 1
                when {
                    months <= 1 -> {
                        barKind = BarKind.DAY
                        val n = (ChronoUnit.DAYS.between(firstDate, today).toInt() + 1).coerceIn(1, MAX_DAY_BARS)
                        startDates = (n - 1 downTo 0).map { today.minusDays(it.toLong()) }
                    }
                    months <= MAX_MONTH_BARS -> {
                        barKind = BarKind.MONTH
                        startDates = (0 until months).map { firstDate.withDayOfMonth(1).plusMonths(it.toLong()) }
                    }
                    else -> {
                        barKind = BarKind.YEAR
                        startDates = (firstDate.year..today.year).map { LocalDate.of(it, 1, 1) }
                    }
                }
            }
        }
        val starts = LongArray(startDates.size) { startDates[it].atStartOfDay(zone).toInstant().toEpochMilli() }
        val bars = LongArray(starts.size)
        val hours = LongArray(24)
        val dayMs = HashMap<Long, Long>()
        val daySongs = HashMap<Long, HashMap<String, Int>>()
        val moods = LongArray(3)
        var measured = 0L
        val measuredSongs = HashSet<String>()
        var total = 0L
        for (p in inside) {
            val local = Instant.ofEpochMilli(p.at).atZone(zone)
            total += p.ms
            bars[barIndex(starts, p.at)] += p.ms
            hours[local.hour] += p.ms
            val day = local.toLocalDate().toEpochDay()
            dayMs[day] = (dayMs[day] ?: 0L) + p.ms
            val songs = daySongs.getOrPut(day) { HashMap() }
            songs[p.songId] = (songs[p.songId] ?: 0) + 1
            val e = energy(p.songId)
            if (e != null) {
                moods[band(e)] += p.ms
                measured += p.ms
                measuredSongs += p.songId
            }
        }
        val upcoming = starts.indexOfFirst { it > now }.let { if (it < 0) starts.size else it }
        val peakBar = bars.indices.maxByOrNull { bars[it] } ?: -1
        val peakHour = hours.indices.maxByOrNull { hours[it] } ?: -1
        val busiest = dayMs.entries.maxWithOrNull(compareBy<Map.Entry<Long, Long>> { it.value }.thenBy { -it.key })
        val daySong = busiest?.let { b -> daySongs[b.key]?.entries?.maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { it.key }) }
        val share = if (total > 0) measured.toFloat() / total else 0f
        val showMoods = share >= MOOD_SHARE && measuredSongs.size >= MOOD_SONGS
        // sessions (b58): plays sorted by start; a gap of more than SESSION_GAP_MS after the previous play's end starts a new one
        var sessions = 0
        var longest = 0L
        var run = 0L
        var lastEnd = Long.MIN_VALUE
        for (p in inside.sortedBy { it.at }) {
            if (lastEnd == Long.MIN_VALUE || p.at - lastEnd > SESSION_GAP_MS) {
                sessions++
                run = 0L
            }
            run += p.ms
            if (run > longest) longest = run
            lastEnd = maxOf(lastEnd, p.at + p.ms)
        }
        val startDay = (if (kind == PeriodKind.ALL) firstDate else Instant.ofEpochMilli(maxOf(from, 0L)).atZone(zone).toLocalDate()).let { if (kind == PeriodKind.DAYS30) today.minusDays(29) else it }
        val endDay = if (to == Long.MAX_VALUE || to > now) today else Instant.ofEpochMilli(to - 1).atZone(zone).toLocalDate()
        val span = (ChronoUnit.DAYS.between(startDay, endDay).toInt() + 1).coerceAtLeast(1)
        return RecapFacts(
            kind = barKind,
            bars = bars,
            starts = starts,
            upcoming = upcoming,
            peakBar = if (bars.isEmpty() || bars[peakBar] <= 0L) -1 else peakBar,
            hours = hours,
            peakHour = peakHour,
            days = dayMs.size,
            longestStreak = longestRun(dayMs.keys),
            busiestDay = busiest?.key ?: -1,
            busiestDayMs = busiest?.value ?: 0L,
            daySongId = daySong?.key,
            daySongPlays = daySong?.value ?: 0,
            firstSongId = first.songId,
            firstAt = first.at,
            moods = if (showMoods) moods else null,
            measuredShare = share,
            plays = inside.size,
            longestSessionMs = longest,
            sessions = sessions,
            spanDays = span,
        )
    }

    /** The bar whose slice holds [at] (before the first slice = the first bar). */
    fun barIndex(starts: LongArray, at: Long): Int {
        var i = starts.size - 1
        while (i > 0 && at < starts[i]) i--
        return i.coerceAtLeast(0)
    }

    /** The mood band of an energy: 0 calm, 1 easy, 2 upbeat. */
    fun band(energy: Float): Int =
        when {
            energy < CALM_MAX -> 0
            energy < UPBEAT_MIN -> 1
            else -> 2
        }

    /** The longest run of consecutive days in [days] (epoch days). */
    fun longestRun(days: Collection<Long>): Int {
        if (days.isEmpty()) return 0
        val sorted = days.toSortedSet()
        var best = 1
        var run = 1
        var last = Long.MIN_VALUE
        for (d in sorted) {
            run = if (last != Long.MIN_VALUE && d == last + 1) run + 1 else 1
            if (run > best) best = run
            last = d
        }
        return best
    }

    /** Whole percents of [parts] that add up to exactly 100 (largest remainders); all 0 when the parts are 0. */
    fun percents(parts: LongArray): IntArray {
        val sum = parts.sum()
        if (sum <= 0L) return IntArray(parts.size)
        val exact = parts.map { it * 100.0 / sum }
        val out = IntArray(parts.size) { exact[it].toInt() }
        var left = 100 - out.sum()
        val order = parts.indices.sortedByDescending { exact[it] - out[it] }
        for (i in order) {
            if (left <= 0) break
            out[i]++
            left--
        }
        return out
    }
}
