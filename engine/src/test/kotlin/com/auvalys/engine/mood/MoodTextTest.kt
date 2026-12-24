package com.auvalys.engine.mood

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MoodTextTest {
    @Test
    fun partyVersions() {
        assertEquals(0.82f, MoodText.guess("DJ Kau Bilang Cinta Jedag Jedug Full Bass"))
        assertEquals(0.82f, MoodText.guess("Penjaga Hati (DJ Remix)"))
        assertEquals(0.82f, MoodText.guess("FUNKOT - Lagu Lama"))
        assertEquals(0.82f, MoodText.guess("Turn Down for What", "DJ Snake"))
        assertEquals(0.82f, MoodText.guess("Sad Song (Nightcore)"))
    }

    @Test
    fun livelyVersions() {
        assertEquals(0.7f, MoodText.guess("Lathi (Remix)"))
        assertEquals(0.7f, MoodText.guess("Komang - Sped Up"))
        assertEquals(0.7f, MoodText.guess("Kartonyono Medot Janji (Versi Koplo)"))
    }

    @Test
    fun calmVersions() {
        assertEquals(0.1f, MoodText.guess("Penjaga Hati (Slowed + Reverb)"))
        assertEquals(0.1f, MoodText.guess("DJ Komang Slowed Reverb"))
        assertEquals(0.1f, MoodText.guess("lo-fi beats to study"))
        assertEquals(0.2f, MoodText.guess("Hati-Hati di Jalan (Acoustic Version)"))
        assertEquals(0.2f, MoodText.guess("Sial - Versi Akustik"))
        assertEquals(0.2f, MoodText.guess("Someone You Loved (Piano Version)"))
    }

    @Test
    fun plainTitlesSayNothing() {
        assertNull(MoodText.guess("Penjaga Hati", "Nadhif Basalamah"))
        assertNull(MoodText.guess("Can't Sleep Love", "Pentatonix"))
        assertNull(MoodText.guess("Djarum"))
        assertNull(MoodText.guess("Piano Man", "Billy Joel"))
        assertNull(MoodText.guess(""))
        assertNull(MoodText.guess(null))
    }
}
