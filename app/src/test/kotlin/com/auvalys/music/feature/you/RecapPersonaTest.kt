package com.auvalys.music.feature.you

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** "Karakter kamu" (b58): every rule can be reached, ties are broken in a fixed order, small data still gets the cat. */
class RecapPersonaTest {
    private val zone = ZoneId.of("Asia/Jakarta")

    private fun at(m: Int, d: Int, h: Int, min: Int = 0): Long = LocalDateTime.of(2026, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private fun facts(plays: List<RecapPlay>, energy: (String) -> Float? = { null }, now: Long = at(12, 1, 23)): RecapFacts {
        val from = LocalDate.of(2026, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        return RecapFigures.compute(plays, PeriodKind.YEAR, 2026, from, Long.MAX_VALUE, now, zone, energy)
    }

    private fun input(f: RecapFacts, songs: Int = 10, artists: Int = 7, top: Int = 1, genres: Int = -1) = PersonaInput(f, songs, artists, top, genres)

    /** [n] plays of 4 minutes, each on its own day from 1 March, at [hour], songs s0, s1, ... in turn over [distinct] songs. */
    private fun spread(n: Int, hour: Int, distinct: Int = n, gapDays: Int = 1, minutes: Int = 4): List<RecapPlay> =
        (0 until n).map { i -> RecapPlay("s${i % distinct}", LocalDate.of(2026, 3, 1).plusDays((i * gapDays).toLong()).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli(), minutes * 60_000L) }

    @Test
    fun theOwnersSmallRecapIsTheOwl() {
        // 36 minutes, 10 songs, all at 21.00 over three days
        val plays = (0 until 10).map { i -> RecapPlay("own$i", at(11, 27 + i % 3, 21, i * 4), 216_000L) }
        val p = RecapPersonaPicker.pick(input(facts(plays)))
        assertEquals(RecapCharacter.OWL, p.character)
        assertEquals(PersonaWhy.NIGHT, p.why)
        assertEquals(100, p.percent)
    }

    @Test
    fun tooLittleIsTheCatWithItsHour() {
        val plays = listOf(RecapPlay("a", at(11, 29, 21), 5 * 60_000L), RecapPlay("b", at(11, 29, 21, 6), 4 * 60_000L))
        val p = RecapPersonaPicker.pick(input(facts(plays), songs = 2, artists = 1))
        assertEquals(RecapCharacter.CAT, p.character)
        assertEquals(PersonaWhy.HOUR, p.why)
        assertEquals(21, p.count)
        // a single play: the counts
        val one = RecapPersonaPicker.pick(input(facts(plays.take(1)), songs = 1, artists = 1))
        assertEquals(PersonaWhy.COUNTS, one.why)
    }

    @Test
    fun timeOfDay() {
        assertEquals(RecapCharacter.ROOSTER, RecapPersonaPicker.pick(input(facts(spread(6, 7)))).character)
        assertEquals(RecapCharacter.BEE, RecapPersonaPicker.pick(input(facts(spread(6, 13)))).character)
        assertEquals(RecapCharacter.OWL, RecapPersonaPicker.pick(input(facts(spread(6, 1)))).character)
        // spread over the day: nothing is clear, the cat
        val mixed = spread(2, 8) + spread(2, 14).map { RecapPlay(it.songId, it.at + 86_400_000L * 10, it.ms) } + spread(2, 19).map { RecapPlay(it.songId, it.at + 86_400_000L * 20, it.ms) }
        assertEquals(RecapCharacter.CAT, RecapPersonaPicker.pick(input(facts(mixed))).character)
    }

    @Test
    fun repeatsAndTheTopSong() {
        // 40 plays of 4 songs at 19.00 (evening: no time rule), so 10 plays per song: the elephant, by repeats
        val f = facts(spread(40, 19, distinct = 4, gapDays = 0).mapIndexed { i, p -> RecapPlay(p.songId, p.at + i * 300_000L, p.ms) })
        val p = RecapPersonaPicker.pick(input(f, songs = 4, artists = 2, top = 10))
        assertEquals(RecapCharacter.ELEPHANT, p.character)
        assertEquals(PersonaWhy.REPEATS, p.why)
        assertEquals(10, p.count)
        // the top song with most of the plays: the top song is the reason
        val q = RecapPersonaPicker.pick(input(f, songs = 30, artists = 10, top = 30))
        assertEquals(RecapCharacter.ELEPHANT, q.character)
        assertEquals(PersonaWhy.TOP_SONG, q.why)
    }

    @Test
    fun varietyGenresSessionsAndStreaks() {
        // 60 different songs, one play each, at 19.00 on 60 days in a row -> the streak (Garuda) beats variety
        val days = spread(60, 19, gapDays = 1)
        val g = RecapPersonaPicker.pick(input(facts(days), songs = 60, artists = 40))
        assertEquals(RecapCharacter.GARUDA, g.character)
        assertEquals(60, g.count)
        // the same songs every other day: no streak, variety wins
        val every2 = spread(60, 19, gapDays = 2)
        assertEquals(RecapCharacter.BUTTERFLY, RecapPersonaPicker.pick(input(facts(every2), songs = 60, artists = 40)).character)
        // many genres
        val few = spread(8, 19, gapDays = 3)
        assertEquals(RecapCharacter.DOLPHIN, RecapPersonaPicker.pick(input(facts(few), genres = 6)).character)
        // one long evening session of 50 songs back to back: the dragon
        val long = (0 until 50).map { i -> RecapPlay("x${i % 25}", at(6, 1, 19) + i * 240_000L, 240_000L) }
        val d = RecapPersonaPicker.pick(input(facts(long), songs = 25, artists = 12))
        assertEquals(RecapCharacter.DRAGON, d.character)
        assertEquals(200 * 60_000L, d.ms)
    }

    @Test
    fun aLittleOnMostDaysIsTheTurtle() {
        // 10 minutes a day on 20 of the last 30 days, with no run of 14
        val now = at(12, 1, 23)
        val from = now - 30L * 86_400_000
        val plays = (0 until 30).filter { it % 3 != 2 }.map { d -> RecapPlay("t${d % 7}", now - (29 - d) * 86_400_000L - 4 * 3_600_000L + 0, 10 * 60_000L) }
        val f = RecapFigures.compute(plays, PeriodKind.DAYS30, 0, from, Long.MAX_VALUE, now, zone) { null }
        assertEquals(30, f.spanDays)
        val p = RecapPersonaPicker.pick(input(f, songs = 7, artists = 4))
        assertEquals(RecapCharacter.TURTLE, p.character)
        assertEquals(20, p.count)
        assertEquals(30, p.count2)
    }

    @Test
    fun moods() {
        val songs = (0 until 8).map { "m$it" }
        val plays = songs.mapIndexed { i, s -> RecapPlay(s, at(4, 1 + i * 2, 19), 6 * 60_000L) }
        val upbeat = RecapPersonaPicker.pick(input(facts(plays, energy = { 0.8f }), songs = 8))
        assertEquals(RecapCharacter.LION, upbeat.character)
        assertEquals(100, upbeat.percent)
        assertEquals(RecapCharacter.DEER, RecapPersonaPicker.pick(input(facts(plays, energy = { 0.2f }), songs = 8)).character)
    }

    @Test
    fun everyCharacterIsReachableAndTiesFollowTheOrder() {
        val seen = HashSet<RecapCharacter>()
        // the cases above, gathered
        seen += RecapCharacter.CAT
        seen += listOf(RecapCharacter.OWL, RecapCharacter.ROOSTER, RecapCharacter.BEE, RecapCharacter.ELEPHANT, RecapCharacter.BUTTERFLY, RecapCharacter.DOLPHIN, RecapCharacter.DRAGON, RecapCharacter.GARUDA, RecapCharacter.TURTLE, RecapCharacter.LION, RecapCharacter.DEER)
        assertEquals(RecapCharacter.entries.toSet(), seen)
        // a full night owl who also listens to upbeat songs only: both rules at full strength, the owl is listed first
        val plays = (0 until 8).map { i -> RecapPlay("n$i", at(5, 1 + i, 23), 6 * 60_000L) }
        val ranked = RecapPersonaPicker.ranked(input(facts(plays, energy = { 0.9f }), songs = 8))
        assertEquals(RecapCharacter.OWL, ranked[0].character)
        assertEquals(RecapCharacter.LION, ranked[1].character)
        assertEquals(ranked[0].strength, ranked[1].strength, 0.0001f)
        assertEquals(RecapCharacter.CAT, ranked.last().character)
        assertTrue(ranked.dropLast(1).all { it.strength > 0f })
    }

    @Test
    fun sessionsAndSpan() {
        val plays = listOf(
            RecapPlay("a", at(3, 1, 20), 30 * 60_000L), RecapPlay("b", at(3, 1, 20, 40), 30 * 60_000L), // 10 minutes apart: one session of 60
            RecapPlay("c", at(3, 1, 23), 10 * 60_000L), // more than 30 minutes later: a new one
        )
        val f = facts(plays, now = at(3, 10, 12))
        assertEquals(2, f.sessions)
        assertEquals(60 * 60_000L, f.longestSessionMs)
        assertEquals(3, f.plays)
        // 1 January to 10 March
        assertEquals(69, f.spanDays)
        assertEquals(60 * 60_000L, f.hoursMs(20, 22))
        assertEquals(70 * 60_000L, f.hoursMs(20, 4))
    }
}
