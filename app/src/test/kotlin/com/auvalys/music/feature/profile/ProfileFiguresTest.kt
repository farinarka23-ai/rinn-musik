package com.auvalys.music.feature.profile

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** How the figures of a public profile read (FEATURES 41.9); which figures show is tested in ProfileSummaryTest. */
class ProfileFiguresTest {
    @Test
    fun numbersAreGroupedTheWayTheLanguageWritesThem() {
        assertEquals("12.345", ProfileFigures.number(12_345, Locale.forLanguageTag("id")))
        assertEquals("12,345", ProfileFigures.number(12_345, Locale.ENGLISH))
        assertEquals("1.234.567", ProfileFigures.number(1_234_567, Locale.forLanguageTag("id-ID")))
        assertEquals("999", ProfileFigures.number(999, Locale.forLanguageTag("id")))
        assertEquals("0", ProfileFigures.number(0, Locale.ENGLISH))
    }

    @Test
    fun pluralCountsStayInsideAnInt() {
        assertEquals(42, ProfileFigures.quantity(42))
        assertEquals(Int.MAX_VALUE, ProfileFigures.quantity(Long.MAX_VALUE))
        assertEquals(0, ProfileFigures.quantity(-5))
    }
}
