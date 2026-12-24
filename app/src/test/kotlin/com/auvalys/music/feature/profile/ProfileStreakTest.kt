package com.auvalys.music.feature.profile

import com.auvalys.music.feature.profile.ProfileStreak.Status
import com.auvalys.music.feature.you.FlameForms
import com.auvalys.music.feature.you.Flames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The decisions of the streak row of a public profile: level, progress, the longest streak, the small flame's colour (FEATURES 41.9). */
class ProfileStreakTest {
    @Test
    fun noStreakIsTheCalmUnlitFlameWithoutALevel() {
        val h = ProfileStreak.hero(0, 0)
        assertFalse(h.lit)
        assertEquals(0, h.level)
        assertNull(h.next)
        assertEquals(0f, h.progress, 0f)
        assertEquals(0, h.daysToNext)
        assertEquals(0, h.best)
        assertEquals(Status.NO_STREAK, h.status)
    }

    @Test
    fun noStreakWithARecordShowsOnlyTheRecordLine() {
        val h = ProfileStreak.hero(0, 12)
        assertFalse(h.lit)
        assertEquals(12, h.best)
        assertEquals(Status.NONE, h.status)
    }

    @Test
    fun aNegativeStreakCountsAsNone() {
        val h = ProfileStreak.hero(-3, 0)
        assertFalse(h.lit)
        assertEquals(0, h.streak)
        assertEquals(Status.NO_STREAK, h.status)
    }

    @Test
    fun oneDayIsTheFirstLevelAndTwoDaysFromTheNext() {
        val h = ProfileStreak.hero(1, 1)
        assertTrue(h.lit)
        assertEquals(1, h.level)
        assertEquals(2, h.next)
        assertEquals(2, h.daysToNext)
        assertEquals(0f, h.progress, 0f)
        assertEquals(Status.TO_NEXT, h.status)
    }

    @Test
    fun theLevelMatchesTheFlameLevelsAtEveryBoundary() {
        for (i in 1 until Flames.DAYS.size) {
            val first = ProfileStreak.hero(Flames.DAYS[i], Flames.DAYS[i])
            assertEquals("first day of level $i", i, first.level)
            val day = Flames.DAYS[i] - 1
            if (day > 0) assertEquals("day before level $i", Flames.levelOf(day), ProfileStreak.hero(day, day).level)
        }
    }

    @Test
    fun progressRunsFromTheLevelsFirstDayToTheNextLevel() {
        // Menyala starts at 3 days, Membara at 7
        assertEquals(0f, ProfileStreak.hero(3, 3).progress, 0.0001f)
        assertEquals(0.25f, ProfileStreak.hero(4, 4).progress, 0.0001f)
        assertEquals(0.75f, ProfileStreak.hero(6, 6).progress, 0.0001f)
        assertEquals(1, ProfileStreak.hero(6, 6).daysToNext)
        // the day the next level begins, the new level starts again from 0
        val h = ProfileStreak.hero(7, 7)
        assertEquals(3, h.level)
        assertEquals(0f, h.progress, 0.0001f)
        assertEquals(7, h.daysToNext)
    }

    @Test
    fun progressStaysInsideZeroAndOneAndTheDaysLeftNeverGoNegative() {
        for (d in 0..1100) {
            val h = ProfileStreak.hero(d, d)
            assertTrue("progress at $d", h.progress in 0f..1f)
            assertTrue("days to next at $d", h.daysToNext >= 0)
            val n = h.next
            if (n != null) assertEquals("next level at $d", d + h.daysToNext, Flames.DAYS[n])
        }
    }

    @Test
    fun theTopLevelHasNoNextOne() {
        val top = Flames.DAYS.size - 1
        val h = ProfileStreak.hero(Flames.DAYS[top], Flames.DAYS[top])
        assertEquals(top, h.level)
        assertNull(h.next)
        assertEquals(1f, h.progress, 0f)
        assertEquals(0, h.daysToNext)
        assertEquals(Status.TOP, h.status)
        // and beyond it
        val far = ProfileStreak.hero(4321, 4321)
        assertEquals(top, far.level)
        assertEquals(Status.TOP, far.status)
    }

    @Test
    fun theLongestStreakShowsOnlyWhenLongerThanTheCurrentOne() {
        assertEquals(30, ProfileStreak.hero(12, 30).best)
        assertEquals(0, ProfileStreak.hero(12, 12).best)
        assertEquals(0, ProfileStreak.hero(12, 5).best)
        // also at the top level
        val h = ProfileStreak.hero(1000, 1500)
        assertEquals(1500, h.best)
        assertEquals(Status.TOP, h.status)
    }

    @Test
    fun sameInputGivesAnEqualHero() {
        assertEquals(ProfileStreak.hero(9, 20), ProfileStreak.hero(9, 20))
        assertEquals(ProfileStreak.hero(9, 20).hashCode(), ProfileStreak.hero(9, 20).hashCode())
        assertFalse(ProfileStreak.hero(9, 20) == ProfileStreak.hero(9, 21))
    }

    @Test
    fun contrastIsTheWcagRatio() {
        assertEquals(21.0, ProfileStreak.contrast(BLACK, WHITE), 0.01)
        assertEquals(1.0, ProfileStreak.contrast(WHITE, WHITE), 0.0001)
        assertEquals(ProfileStreak.contrast(BLACK, WHITE), ProfileStreak.contrast(WHITE, BLACK), 0.0001)
    }

    @Test
    fun anInkThatAlreadyReadsStaysAsItIs() {
        val deep = 0xFF7A2EE6.toInt()
        assertEquals(deep, ProfileStreak.readableInk(deep, WHITE, dark = false))
        val light = 0xFFFFD27A.toInt()
        assertEquals(light, ProfileStreak.readableInk(light, DARK_GROUP, dark = true))
    }

    @Test
    fun theSmallFlameStandsOutFromTheCardInLightAndDark() {
        val groups = listOf(false to LIGHT_GROUP, true to DARK_GROUP)
        for ((dark, group) in groups) {
            // every level's own colour as the flames draw it
            for (accent in FlameForms.TIERS.map { it.accent }) {
                val ink = ProfileStreak.flameInk(accent, group, dark)
                val ratio = ProfileStreak.contrast(ink, group)
                assertTrue("accent ${accent.toUInt().toString(16)} dark=$dark: $ratio", ratio >= ProfileStreak.ICON_RATIO)
            }
        }
    }

    @Test
    fun aFlameThatAlreadyStandsOutKeepsItsLevelColour() {
        // Membara's orange on the dark card, Plasma's violet on the light card
        assertEquals(0xFFF6782A.toInt(), ProfileStreak.flameInk(0xFFF6782A.toInt(), DARK_GROUP, dark = true))
        assertEquals(0xFF7A4DF0.toInt(), ProfileStreak.flameInk(0xFF7A4DF0.toInt(), LIGHT_GROUP, dark = false))
    }

    @Test
    fun aWeakInkIsPulledTowardBlackOnLightAndWhiteOnDark() {
        val orange = 0xFFFFA63E.toInt()
        val onLight = ProfileStreak.readableInk(orange, LIGHT_GROUP, dark = false)
        assertTrue(ProfileStreak.contrast(onLight, LIGHT_GROUP) >= 4.5)
        // darker than the accent: closer to black
        assertTrue(ProfileStreak.contrast(onLight, BLACK) < ProfileStreak.contrast(orange, BLACK))
        val blue = 0xFF3C8BF0.toInt()
        val onDark = ProfileStreak.readableInk(blue, DARK_GROUP, dark = true)
        assertTrue(ProfileStreak.contrast(onDark, DARK_GROUP) >= 4.5)
        // lighter than the accent: closer to white
        assertTrue(ProfileStreak.contrast(onDark, WHITE) < ProfileStreak.contrast(blue, WHITE))
    }

    @Test
    fun anImpossibleRatioEndsAtThePole() {
        assertEquals(BLACK, ProfileStreak.readableInk(0xFF808080.toInt(), WHITE, dark = false, minRatio = 25.0))
        assertEquals(WHITE, ProfileStreak.readableInk(0xFF808080.toInt(), BLACK, dark = true, minRatio = 25.0))
    }

    @Test
    fun blendingKeepsTheEndsAndIsOpaque() {
        val a = 0xFF102030.toInt()
        val b = 0xFFF0E0D0.toInt()
        assertEquals(a, ProfileStreak.blend(a, b, 0f))
        assertEquals(b, ProfileStreak.blend(a, b, 1f))
        assertEquals(0xFF, (ProfileStreak.blend(0x00102030, b, 0.5f) ushr 24) and 0xFF)
    }

    private companion object {
        val BLACK = 0xFF000000.toInt()
        val WHITE = 0xFFFFFFFF.toInt()

        /** `sheetGroup` of the light and the dark palette. */
        val LIGHT_GROUP = 0xFFF6F6F7.toInt()
        val DARK_GROUP = 0xFF313337.toInt()
    }
}
