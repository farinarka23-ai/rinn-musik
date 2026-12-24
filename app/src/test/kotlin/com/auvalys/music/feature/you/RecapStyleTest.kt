package com.auvalys.music.feature.you

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Recap v6 colours and emblems (b58). */
class RecapStyleTest {
    @Test
    fun everyBrightHasReadableText() {
        for (family in RecapFamily.entries) {
            val p = RecapPalette.of(family)
            assertEquals(3, p.brights.size)
            for (b in p.brights) {
                val c = RecapColors.contrast(p.on(b), b)
                assertTrue("$family ${Integer.toHexString(b)}: $c", c >= 4.5)
            }
            assertTrue(RecapColors.contrast(p.white, p.black) >= 7.0)
            // the character's disc on the black page
            assertTrue("$family character ${Integer.toHexString(p.bright(2))}", RecapColors.contrast(p.bright(2), p.black) >= 4.5)
            // the accent for figures reads on every field it is asked for
            for (field in p.brights.toList() + p.white + p.black) assertTrue("$family accent on ${Integer.toHexString(field)}", RecapColors.contrast(p.accentOn(field), field) >= 3.0)
        }
    }

    @Test
    fun noPurpleNoBrownNoCreamNoStreamingGreen() {
        for (family in RecapFamily.entries) {
            val p = RecapPalette.of(family)
            for (b in p.brights + p.white + p.black) {
                val (h, s, l) = RecapColors.toHsl(b).let { Triple(it[0], it[1], it[2]) }
                val purple = s > 0.2f && h in 262f..330f
                // the streaming-app green (about hue 140, very saturated, middle light)
                val green = s > 0.6f && h in 120f..150f && l in 0.35f..0.6f
                // orange to brown (terracotta, clay, rust) at any lightness
                val brown = s > 0.2f && h in 10f..40f && l < 0.75f
                // cream, beige, sand: light, warm and slightly tinted
                val cream = l > 0.8f && s in 0.05f..0.9f && h in 25f..60f && b != p.white
                assertTrue("$family ${Integer.toHexString(b)}", !purple && !green && !brown && !cream)
            }
        }
    }

    @Test
    fun everyPageHasAFieldAndAdjacentPagesDiffer() {
        val p = RecapPalette.Default
        val all = RecapPageKind.entries
        for (i in 0 until all.size - 1) assertTrue("${all[i]} and ${all[i + 1]}", fieldOf(p, all[i]) != fieldOf(p, all[i + 1]))
    }

    @Test
    fun everyCharacterHasArtThatStaysInItsBox() {
        for (c in RecapCharacter.entries) {
            val layers = RecapEmblem.layers(c)
            assertTrue("$c has art", layers.isNotEmpty())
            assertTrue("$c is a mark", layers.any { it.role == RecapEmblem.Role.INK && it.width == 0f })
            for (l in layers) {
                val nums = Regex("-?\\d+(\\.\\d+)?").findAll(l.d).map { it.value.toFloat() }.toList()
                assertTrue("$c: ${l.d}", nums.all { it in -1f..121f })
                assertTrue(l.d.startsWith("M"))
                // v3: one colour per mark, details cut out; no second colour
                assertTrue("$c uses only the mark and the cut", l.role != RecapEmblem.Role.ACCENT)
            }
        }
        assertEquals(12, RecapCharacter.entries.size)
    }

    @Test
    fun theFigureOfAWhyLine() {
        assertEquals("72%" to "waktu dengar kamu antara jam 21.00 dan 04.00", splitFigure("72% waktu dengar kamu antara jam 21.00 dan 04.00"))
        assertEquals("23" to "hari berturut-turut", splitFigure("23 hari berturut-turut"))
        assertNull(splitFigure("Paling sering jam 21.00"))
        assertNull(splitFigure("About You diputar 48 kali"))
        assertNull(splitFigure(""))
    }
}
