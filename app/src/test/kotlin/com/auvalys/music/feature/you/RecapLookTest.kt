package com.auvalys.music.feature.you

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The recap's colours (b57 on the beta 56 design): readable for every cover colour (WCAG contrast), never purple,
 * violet, lilac or magenta, black and white covers get graphite, purple covers a neighbour family.
 */
class RecapLookTest {
    private val c = RecapColors

    private fun check(tone: RecapTone, what: String) {
        for (f in tone.fields) {
            assertTrue("$what ink ${c.contrast(tone.ink, f)}", c.contrast(tone.ink, f) >= RecapColors.INK_MIN)
            assertTrue("$what soft ${c.contrast(tone.soft, f)}", c.contrast(tone.soft, f) >= RecapColors.SOFT_MIN)
            // the accent is small text on every field (kickers, ranks)
            assertTrue("$what accent ${c.contrast(tone.accent, f)}", c.contrast(tone.accent, f) >= RecapColors.SOFT_MIN)
        }
        assertTrue(c.contrast(tone.ink, c.mix(tone.glow, tone.bottom, 0.55f)) >= RecapColors.INK_MIN)
        assertTrue("$what on accent ${c.contrast(tone.onAccent, tone.accent)}", c.contrast(tone.onAccent, tone.accent) >= RecapColors.INK_MIN)
        // soft ink is really softer; the empty tile stays visible but quiet
        assertTrue("$what soft differs", c.contrast(tone.soft, tone.ink) > 1.25)
        assertTrue("$what tile ${c.contrast(tone.tile, tone.top)}", c.contrast(tone.tile, tone.top) in 1.04..2.6)
        for (v in tone.all) assertEquals(0xFF, v ushr 24)
    }

    /** True for a colour a person would call purple, violet, lilac or magenta (hue 255 to 335 with visible chroma). */
    private fun purple(argb: Int): Boolean {
        val (h, s, l) = c.toHsl(argb)
        val chroma = (1f - kotlin.math.abs(2f * l - 1f)) * s
        return h in 255f..335f && chroma > 0.06f
    }

    private fun looks(): List<Pair<String, RecapLook>> =
        buildList {
            add("none" to c.of(null))
            for (h in 0 until 360 step 10) {
                for (s in floatArrayOf(0.12f, 0.3f, 0.55f, 0.8f, 1f)) {
                    for (l in floatArrayOf(0.08f, 0.25f, 0.45f, 0.6f, 0.8f, 0.93f)) add("h$h s$s l$l" to c.of(c.hsl(h.toFloat(), s, l)))
                }
            }
        }

    @Test
    fun everyCoverColourIsReadable() {
        for ((what, look) in looks()) {
            check(look.deep, "$what deep")
            check(look.bright, "$what bright")
            check(look.deep2, "$what deep2")
            check(look.bright2, "$what bright2")
            assertTrue(look.deep.dark && look.deep2.dark && !look.bright.dark && !look.bright2.dark)
        }
    }

    @Test
    fun noPurpleAnywhereForAnyCover() {
        for ((what, look) in looks()) {
            for (tone in listOf(look.deep, look.bright, look.deep2, look.bright2)) {
                for (v in tone.all) assertTrue("$what %08X".format(v), !purple(v))
            }
        }
    }

    @Test
    fun blackAndWhiteCoversGetGraphite() {
        // a grey sea photo: every pixel grey
        val bw = IntArray(64 * 64) { i -> val g = (i % 64) * 4; (0xFF shl 24) or (g shl 16) or (g shl 8) or g }
        assertEquals(RecapFamily.GRAPHITE, c.read(bw).family)
        // a faint colour cast is still black and white
        val cast = IntArray(64 * 64) { i -> val g = 40 + (i % 64) * 3; (0xFF shl 24) or ((g + 12).coerceAtMost(255) shl 16) or (g shl 8) or (g - 6).coerceAtLeast(0) }
        assertEquals(RecapFamily.GRAPHITE, c.read(cast).family)
        // a black and white photo with a small red sticker (3 % of the picture)
        val speck = bw.copyOf().also { for (i in 0 until it.size * 3 / 100) it[i] = 0xFFD02020.toInt() }
        assertEquals(RecapFamily.GRAPHITE, c.read(speck).family)
        // no cover, a grey seed
        assertEquals(RecapFamily.GRAPHITE, c.read(null).family)
        assertEquals(RecapFamily.GRAPHITE, c.of(null).family)
        assertEquals(RecapFamily.GRAPHITE, c.of(0xFF808080.toInt()).family)
        assertSame(RecapFamily.GRAPHITE, RecapColors.Default.family)
        // graphite is a deep ink-blue, not a dead black, with a warm accent
        val g = c.Default.deep
        val (h, s, l) = c.toHsl(g.top)
        assertTrue("graphite hue $h", h in 200f..230f && s > 0.05f && l > 0.12f)
        val ah = c.toHsl(g.accent)[0]
        assertTrue("warm accent $ah", ah in 20f..45f)
    }

    @Test
    fun purpleCoversGetANeighbourNeverPurple() {
        for (h in 255..335 step 5) {
            for (l in floatArrayOf(0.25f, 0.45f, 0.65f)) {
                val f = c.of(c.hsl(h.toFloat(), 0.6f, l)).family
                assertTrue("hue $h l $l -> $f", f == RecapFamily.NAVY || f == RecapFamily.OXBLOOD)
            }
        }
        assertEquals(RecapFamily.NAVY, c.of(0xFF5B2A86.toInt()).family)
        assertEquals(RecapFamily.NAVY, c.of(0xFF3B2A6B.toInt()).family)
        assertEquals(RecapFamily.OXBLOOD, c.of(0xFFD6336C.toInt()).family)
        assertEquals(RecapFamily.OXBLOOD, c.of(0xFFB0309A.toInt()).family)
    }

    @Test
    fun hueFamiliesAndTheirWindows() {
        assertEquals(RecapFamily.OXBLOOD, c.of(0xFFC0392B.toInt()).family)
        assertEquals(RecapFamily.AMBER, c.of(0xFFE07A2F.toInt()).family)
        assertEquals(RecapFamily.AMBER, c.of(0xFFE8C547.toInt()).family)
        assertEquals(RecapFamily.AMBER, c.of(0xFF8B5A2B.toInt()).family)
        assertEquals(RecapFamily.FOREST, c.of(0xFF2E7D5B.toInt()).family)
        assertEquals(RecapFamily.PETROL, c.of(0xFF1F8A8A.toInt()).family)
        assertEquals(RecapFamily.NAVY, c.of(0xFF1E3A6B.toInt()).family)
        // the family with the most colour wins: a blue cover with an orange sun
        val px = IntArray(100) { if (it < 70) 0xFF1E4E8C.toInt() else 0xFFF2A03D.toInt() }
        assertEquals(RecapFamily.NAVY, c.read(px).family)
        // the deep field keeps the family's window (OXBLOOD wraps past 360)
        fun dist(a: Float, b: Float): Float {
            val d = kotlin.math.abs(((a - b) % 360f + 360f) % 360f)
            return minOf(d, 360f - d)
        }
        for (h in 0 until 360 step 15) {
            val look = c.of(c.hsl(h.toFloat(), 0.7f, 0.5f))
            val f = look.family
            val top = c.toHsl(look.deep.top)[0]
            val inside = f.clamp(top)
            assertTrue("hue $h -> $f top $top", dist(top, inside) < 4f)
        }
        // a cover's own hue is kept inside its window
        assertEquals(215f, RecapFamily.NAVY.clamp(215f), 0.01f)
        assertEquals(220f, RecapFamily.NAVY.clamp(275f), 0.01f)
        assertEquals(346f, RecapFamily.OXBLOOD.clamp(310f), 0.01f)
        assertEquals(5f, RecapFamily.OXBLOOD.clamp(5f), 0.01f)
    }

    @Test
    fun pagesTakeTurns() {
        val look = c.of(c.hsl(30f, 0.7f, 0.6f))
        assertSame(look.deep, look.lead)
        assertSame(look.deep, look.page(0))
        assertSame(look.bright, look.page(1))
        assertSame(look.deep2, look.page(2))
        assertSame(look.bright2, look.page(3))
        assertSame(look.deep, look.page(4))
    }

    @Test
    fun colourMaths() {
        assertEquals(21.0, c.contrast(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.01)
        assertEquals(1.0, c.contrast(0xFF336699.toInt(), 0xFF336699.toInt()), 1e-9)
        for (argb in intArrayOf(0xFFE07A2F.toInt(), 0xFF1E3A6B.toInt(), 0xFF2E7D5B.toInt(), 0xFFFFFFFF.toInt())) {
            val (h, s, l) = c.toHsl(argb)
            val back = c.hsl(h, s, l)
            for (shift in intArrayOf(0, 8, 16)) assertTrue(kotlin.math.abs(((argb shr shift) and 0xFF) - ((back shr shift) and 0xFF)) <= 1)
        }
        assertEquals(0xFF808080.toInt(), c.mix(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0.5f))
        assertEquals(0x80123456.toInt(), c.alpha(0xFF123456.toInt(), 0.5f))
    }
}
