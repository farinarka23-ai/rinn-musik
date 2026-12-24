package com.auvalys.music.feature.profile

import com.auvalys.music.feature.profile.ProfileSummary.Empty
import com.auvalys.music.feature.profile.ProfileSummary.Figure
import com.auvalys.music.feature.profile.ProfileSummary.Streak
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

/** What the stats part of a public profile shows (FEATURES 41.9, round b56): never a big 0. */
class ProfileSummaryTest {
    private val song = ProfileSong(id = "abcdefghijk", title = "Lagu")
    private val artist = ProfileArtist(name = "Artis")

    @Test
    fun statsThatAreNotSharedSayOnlyThat() {
        val p = ProfileSummary.plan(null)
        assertEquals(Empty.HIDDEN, p.empty)
        assertEquals(Streak.NONE, p.streak)
        assertTrue(p.figures.isEmpty())
        assertFalse(p.card)
        assertFalse(p.songs)
        assertFalse(p.artists)
    }

    @Test
    fun aNewListenerGetsOneCalmLineAndNoZeros() {
        val p = ProfileSummary.plan(ProfileStatsData())
        assertEquals(Empty.NOTHING_YET, p.empty)
        assertEquals(Streak.NONE, p.streak)
        assertTrue(p.figures.isEmpty())
        assertFalse(p.card)
    }

    @Test
    fun aRichProfileShowsEverythingInOrder() {
        val s = ProfileStatsData(streak = 12, best = 30, minutesWeek = 380, minutesMonth = 1_240, minutesTotal = 5_320, plays = 812, topSongs = listOf(song), topArtists = listOf(artist))
        val p = ProfileSummary.plan(s)
        assertEquals(Empty.NONE, p.empty)
        assertEquals(Streak.LIT, p.streak)
        assertEquals(listOf(Figure.MONTH, Figure.TOTAL, Figure.PLAYS), p.figures)
        assertTrue(p.card)
        assertTrue(p.songs)
        assertTrue(p.artists)
        assertEquals(1_240L, ProfileSummary.value(s, Figure.MONTH))
        assertEquals(5_320L, ProfileSummary.value(s, Figure.TOTAL))
        assertEquals(812L, ProfileSummary.value(s, Figure.PLAYS))
    }

    @Test
    fun aStreakThatWentOutShowsTheLongestInsteadOfAZero() {
        val p = ProfileSummary.plan(ProfileStatsData(streak = 0, best = 21, minutesMonth = 95, minutesTotal = 95, plays = 40))
        assertEquals(Streak.OUT, p.streak)
        assertEquals(Empty.NONE, p.empty)
    }

    @Test
    fun noStreakEverMeansNoStreakPartButTheRestStays() {
        val p = ProfileSummary.plan(ProfileStatsData(minutesMonth = 30, minutesTotal = 30, plays = 9))
        assertEquals(Streak.NONE, p.streak)
        assertEquals(listOf(Figure.MONTH, Figure.PLAYS), p.figures)
        assertTrue(p.card)
    }

    @Test
    fun allTimeShowsOnlyWhenItAddsToTheThirtyDays() {
        // every minute was in the last 30 days: "Semua waktu" would repeat it
        assertEquals(listOf(Figure.MONTH), ProfileSummary.plan(ProfileStatsData(minutesMonth = 50, minutesTotal = 50)).figures)
        // a quiet month after an active past: the 30 days are left out, all time stays
        assertEquals(listOf(Figure.TOTAL, Figure.PLAYS), ProfileSummary.plan(ProfileStatsData(minutesMonth = 0, minutesTotal = 900, plays = 300)).figures)
    }

    @Test
    fun zeroFiguresAreLeftOutOneByOne() {
        assertTrue(ProfileSummary.plan(ProfileStatsData(streak = 3, best = 3)).figures.isEmpty())
        assertEquals(listOf(Figure.PLAYS), ProfileSummary.plan(ProfileStatsData(plays = 1)).figures)
    }

    @Test
    fun songsOrArtistsAloneAreEnoughNotToBeEmpty() {
        val songs = ProfileSummary.plan(ProfileStatsData(topSongs = listOf(song)))
        assertEquals(Empty.NONE, songs.empty)
        assertFalse(songs.card)
        assertTrue(songs.songs)
        val artists = ProfileSummary.plan(ProfileStatsData(topArtists = listOf(artist)))
        assertEquals(Empty.NONE, artists.empty)
        assertTrue(artists.artists)
    }

    @Test
    fun theJoinedLineNamesTheMonthInThePhonesLanguage() {
        val at = LocalDate.of(2026, 12, 14).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals("December 2026", ProfileSummary.monthYear(at, ZoneOffset.UTC, Locale.ENGLISH))
        assertEquals("Desember 2026", ProfileSummary.monthYear(at, ZoneOffset.UTC, Locale.forLanguageTag("id")))
        // the phone's own zone decides the day: the first hour of a month in Jakarta is still the last month in UTC
        val jakarta = ZoneId.of("Asia/Jakarta")
        val first = LocalDate.of(2026, 3, 1).atStartOfDay(jakarta).toInstant().toEpochMilli()
        assertEquals("March 2026", ProfileSummary.monthYear(first, jakarta, Locale.ENGLISH))
        assertEquals("February 2026", ProfileSummary.monthYear(first, ZoneOffset.UTC, Locale.ENGLISH))
    }
}
