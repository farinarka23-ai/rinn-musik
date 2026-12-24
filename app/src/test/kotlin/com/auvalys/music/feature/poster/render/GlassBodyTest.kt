package com.auvalys.music.feature.poster.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The liquid glass maths: the rim's distance and normal, the lens bend and the text veil. */
class GlassBodyTest {
    private val n = FloatArray(2)

    @Test
    fun distanceAndNormalInsideARoundedCard() {
        // middle of the left edge, 10 units in
        assertEquals(10f, GlassBody.inside(10f, 330f, 440f, 660f, 48f, n), 1e-3f)
        assertEquals(-1f, n[0], 1e-4f)
        assertEquals(0f, n[1], 1e-4f)
        // bottom edge
        assertEquals(20f, GlassBody.inside(220f, 640f, 440f, 660f, 48f, n), 1e-3f)
        assertEquals(1f, n[1], 1e-4f)
        // in the top-right corner the normal points out diagonally
        val d = GlassBody.inside(440f - 20f, 20f, 440f, 660f, 48f, n)
        assertTrue(d > 0f && d < 20f)
        assertTrue(n[0] > 0.5f && n[1] < -0.5f)
        // outside the rounded corner
        assertTrue(GlassBody.inside(1f, 1f, 440f, 660f, 48f, n) < 0f)
    }

    @Test
    fun theLensBendsMostAtTheEdge() {
        assertEquals(1f, GlassBody.bendAt(0f, 50f), 1e-6f)
        assertEquals(0f, GlassBody.bendAt(50f, 50f), 1e-6f)
        assertEquals(0f, GlassBody.bendAt(120f, 50f), 1e-6f)
        assertTrue(GlassBody.bendAt(10f, 50f) > GlassBody.bendAt(30f, 50f))
    }

    @Test
    fun theVeilKeepsWhiteTextReadable() {
        // over a dark background only the chosen darkness
        val dark = GlassBody.veil(0.85f, 0.2f)
        assertEquals(0.02f + 0.45f * 0.85f * 0.85f * 0.85f, dark, 1e-4f)
        // over a bright one darker, so the glass under the text ends up dark enough
        val bright = GlassBody.veil(0.85f, 0.9f)
        assertTrue(bright > dark)
        assertTrue(0.9f * (1f - bright) <= 0.43f)
        // clear glass stays clear over dark things
        assertTrue(GlassBody.veil(0.35f, 0.2f) < 0.05f)
        assertTrue(GlassBody.veil(1f, 1f) <= 0.8f)
    }
}
