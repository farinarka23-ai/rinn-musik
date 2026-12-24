package com.auvalys.music.feature.you

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** The recap's own figures (b56): bars per month / day / year, hours, runs of days, the busiest day, moods. */
class RecapFactsTest {
    private val zone = ZoneId.of("Asia/Jakarta")

    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0): Long = LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private fun play(id: String, ms: Long, minutes: Int = 4) = RecapPlay(id, ms, minutes * 60_000L)

    private fun year(plays: List<RecapPlay>, now: Long = at(2026, 12, 1), energy: (String) -> Float? = { null }): RecapFacts {
        val from = LocalDate.of(2026, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        return RecapFigures.compute(plays, PeriodKind.YEAR, 2026, from, Long.MAX_VALUE, now, zone, energy)
    }

    @Test
    fun nothingPlayedIsEmpty() {
        val f = year(emptyList())
        assertEquals(0, f.bars.size)
        assertEquals(-1, f.peakBar)
        assertEquals(-1, f.mood)
        assertTrue(!f.hasBars)
    }

    @Test
    fun aYearHasTwelveMonthsAndTheRestIsStillToCome() {
        val plays = listOf(play("a", at(2026, 1, 5)), play("a", at(2026, 1, 6)), play("b", at(2026, 3, 2), 10), play("c", at(2026, 4, 30, 23, 30)))
        val f = year(plays, now = at(2026, 5, 10))
        assertEquals(BarKind.MONTH, f.kind)
        assertEquals(12, f.bars.size)
        assertEquals(8 * 60_000L, f.bars[0])
        assertEquals(10 * 60_000L, f.bars[2])
        // 23:30 on 30 April (local time) is April, whatever UTC says
        assertEquals(4 * 60_000L, f.bars[3])
        assertEquals(2, f.peakBar)
        // June to December have not begun on 10 May
        assertEquals(5, f.upcoming)
        assertTrue(f.hasBars)
    }

    @Test
    fun thirtyDaysAreThirtyBarsEndingToday() {
        val now = at(2026, 12, 1, 20)
        val from = now - 30L * 86_400_000
        val plays = listOf(play("a", at(2026, 12, 1, 8)), play("a", at(2026, 11, 2, 9)), play("b", at(2026, 11, 1, 21)))
        val f = RecapFigures.compute(plays, PeriodKind.DAYS30, 0, from, Long.MAX_VALUE, now, zone) { null }
        assertEquals(BarKind.DAY, f.kind)
        assertEquals(30, f.bars.size)
        assertEquals(4 * 60_000L, f.bars[29])
        // 1 November (before the first bar's day) counts in the first bar with 2 November
        assertEquals(8 * 60_000L, f.bars[0])
        assertEquals(30, f.upcoming)
    }

    @Test
    fun allTimeCountsDaysMonthsOrYearsByTheLengthOfTheHistory() {
        val now = at(2026, 12, 1)
        val short = RecapFigures.compute(listOf(play("a", at(2026, 11, 20)), play("a", at(2026, 11, 25))), PeriodKind.ALL, 0, 0L, Long.MAX_VALUE, at(2026, 11, 28), zone) { null }
        assertEquals(BarKind.DAY, short.kind)
        assertEquals(9, short.bars.size)
        val months = RecapFigures.compute(listOf(play("a", at(2026, 2, 3)), play("a", at(2026, 11, 25))), PeriodKind.ALL, 0, 0L, Long.MAX_VALUE, now, zone) { null }
        assertEquals(BarKind.MONTH, months.kind)
        assertEquals(11, months.bars.size)
        val years = RecapFigures.compute(listOf(play("a", at(2022, 6, 3)), play("a", at(2026, 11, 25))), PeriodKind.ALL, 0, 0L, Long.MAX_VALUE, now, zone) { null }
        assertEquals(BarKind.YEAR, years.kind)
        assertEquals(5, years.bars.size)
        assertEquals(0L, years.bars[2])
    }

    @Test
    fun hoursDaysAndRuns() {
        val plays = listOf(
            play("a", at(2026, 3, 1, 21)), play("a", at(2026, 3, 2, 21, 30)), play("b", at(2026, 3, 3, 22)),
            play("b", at(2026, 3, 10, 7)), play("c", at(2026, 3, 11, 21, 10)),
        )
        val f = year(plays)
        assertEquals(21, f.peakHour)
        assertEquals(3, f.dayPart)
        assertEquals(5, f.days)
        assertEquals(3, f.longestStreak)
        assertEquals("a", f.firstSongId)
        assertEquals(at(2026, 3, 1, 21), f.firstAt)
    }

    @Test
    fun theBusiestDayAndItsSong() {
        val day = at(2026, 6, 14, 9)
        val plays = listOf(
            play("x", day), play("x", day + 600_000), play("x", day + 1_200_000), play("y", day + 1_800_000, 20),
            play("y", at(2026, 6, 20), 30),
        )
        val f = year(plays)
        assertEquals(LocalDate.of(2026, 6, 14).toEpochDay(), f.busiestDay)
        assertEquals(32 * 60_000L, f.busiestDayMs)
        assertEquals("x", f.daySongId)
        assertEquals(3, f.daySongPlays)
    }

    @Test
    fun moodsNeedEnoughMeasuredListening() {
        val songs = listOf("a", "b", "c", "d", "e", "f")
        val energy = mapOf("a" to 0.1f, "b" to 0.2f, "c" to 0.3f, "d" to 0.5f, "e" to 0.7f, "f" to 0.9f)
        val plays = songs.mapIndexed { i, s -> play(s, at(2026, 2, 1 + i), if (s < "d") 10 else 5) }
        val f = year(plays) { energy[it] }
        assertArrayEquals(longArrayOf(30 * 60_000L, 5 * 60_000L, 10 * 60_000L), f.moods)
        assertEquals(0, f.mood)
        assertEquals(67, f.moodPercent(0))
        assertEquals(100, (0..2).sumOf { f.moodPercent(it) })
        // too few measured songs: no mood
        assertNull(year(plays.take(4)) { energy[it] }.moods)
        // too little of the listening measured: no mood
        val mostlyUnknown = plays + (1..20).map { play("z$it", at(2026, 3, it), 30) }
        assertNull(year(mostlyUnknown) { energy[it] }.moods)
    }

    @Test
    fun bandsAndPercents() {
        assertEquals(0, RecapFigures.band(0.2f))
        assertEquals(1, RecapFigures.band(0.45f))
        assertEquals(2, RecapFigures.band(0.66f))
        assertArrayEquals(intArrayOf(34, 33, 33), RecapFigures.percents(longArrayOf(1, 1, 1)))
        assertArrayEquals(intArrayOf(0, 0, 0), RecapFigures.percents(longArrayOf(0, 0, 0)))
        assertEquals(1, RecapFigures.longestRun(listOf(5L)))
        assertEquals(4, RecapFigures.longestRun(listOf(1L, 2L, 3L, 4L, 9L, 10L)))
        assertEquals(0, RecapFigures.longestRun(emptyList()))
    }
}
