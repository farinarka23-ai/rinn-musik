package com.auvalys.music.ui.player.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The queue sheet's colours keep text readable (WCAG AA, 4.5:1) for the ink and the secondary ink on every surface the
 * sheet can get: the tinted sheet with any tint, the frosted cover under its veil (any cover, with the local swings of a
 * blurred picture), the light from the top, and the playing row's plate on either.
 */
class QueueLookTest {
    private class Theme(val name: String, val dark: Boolean, val sheet: Int, val ink: Int, val muted: Int)

    // the neutral tokens (FEATURES 25.3): sheet = surface-1; ink and secondary ink stay neutral in every colour mode
    private val themes =
        listOf(
            Theme("light", false, 0xFFFFFFFF.toInt(), 0xFF0E1116.toInt(), 0xFF4A5160.toInt()),
            Theme("dark", true, 0xFF15171C.toInt(), 0xFFF2F4F7.toInt(), 0xFFB4BAC6.toInt()),
            Theme("pure black", true, 0xFF0B0C0F.toInt(), 0xFFF2F4F7.toInt(), 0xFFB4BAC6.toInt()),
        )

    /** Any tint at all: every hue, grey to fully saturated, black to white (the sheet normalises its lightness). */
    private val tints: List<Int> =
        buildList {
            for (h in 0 until 360 step 30) for (s in listOf(0f, 0.5f, 1f)) for (l in listOf(0.1f, 0.35f, 0.55f, 0.75f, 0.95f)) add(QueueLook.fromHsl(h.toFloat(), s, l))
            add(0xFF000000.toInt())
            add(0xFFFFFFFF.toInt())
        }

    /**
     * The accent of a colour scheme (the playing row's plate): light schemes use a tone of about 40, dark ones about 80
     * (relative luminance about 0.11 / 0.57); a band around each, every hue and saturation, plus the ink of Netral.
     */
    private fun plates(t: Theme): List<Int> {
        val targets = if (t.dark) listOf(0.45, 0.57, 0.68) else listOf(0.06, 0.11, 0.20)
        return buildList {
            for (h in 0 until 360 step 30) for (s in listOf(0.3f, 0.7f, 1f)) for (y in targets) add(toLuminance(h.toFloat(), s, y))
            add(t.ink)
        }
    }

    private fun toLuminance(h: Float, s: Float, target: Double): Int {
        var lo = 0f
        var hi = 1f
        repeat(30) {
            val m = (lo + hi) / 2f
            if (QueueLook.luminance(QueueLook.fromHsl(h, s, m)) < target) lo = m else hi = m
        }
        return QueueLook.fromHsl(h, s, (lo + hi) / 2f)
    }

    private fun assertReadable(theme: Theme, bg: Int, what: String) {
        val ink = QueueLook.contrast(theme.ink, bg)
        val muted = QueueLook.contrast(theme.muted, bg)
        assertTrue("${theme.name} $what: ink contrast ${"%.2f".format(ink)} >= 4.5 on #${Integer.toHexString(bg)}", ink >= 4.5)
        assertTrue("${theme.name} $what: secondary contrast ${"%.2f".format(muted)} >= 4.5 on #${Integer.toHexString(bg)}", muted >= 4.5)
    }

    @Test
    fun theHelpersFollowTheirFormulas() {
        assertEquals("black on white", 21.0, QueueLook.contrast(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.01)
        assertEquals("same colour", 1.0, QueueLook.contrast(0xFF777777.toInt(), 0xFF777777.toInt()), 1e-9)
        assertEquals("mix halfway", 0xFF808080.toInt(), QueueLook.mix(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0.5f))
        val red = QueueLook.hsl(0xFFFF0000.toInt())
        assertEquals("red hue", 0f, red.first, 0.01f)
        assertEquals("red saturation", 1f, red.second, 0.01f)
        assertEquals("red lightness", 0.5f, red.third, 0.01f)
        assertEquals("round trip", 0xFF3366CC.toInt(), QueueLook.hsl(0xFF3366CC.toInt()).let { (h, s, l) -> QueueLook.fromHsl(h, s, l) })
        assertEquals("no tint = the plain sheet", 0xFF15171C.toInt(), QueueLook.solid(0xFF15171C.toInt(), null, dark = true, strong = true))
    }

    @Test
    fun theTintKeepsItsHueAndTakesTheSheetsLightness() {
        val red = 0xFFE53935.toInt()
        val light = QueueLook.hsl(QueueLook.toned(red, dark = false))
        val dark = QueueLook.hsl(QueueLook.toned(red, dark = true))
        assertEquals("light: same hue", QueueLook.hsl(red).first, light.first, 2f)
        assertEquals("light: a pastel", 0.90f, light.third, 0.01f)
        assertEquals("dark: same hue", QueueLook.hsl(red).first, dark.first, 2f)
        assertEquals("dark: a deep shade", 0.15f, dark.third, 0.01f)
        assertTrue("a colour setting tints more than Netral", QueueLook.tintMix(false, strong = true) > QueueLook.tintMix(false, strong = false))
        // the sheet really changes colour with the song (not only a few levels)
        val sheet = 0xFFFFFFFF.toInt()
        val tinted = QueueLook.solid(sheet, 0xFF1E88E5.toInt(), dark = false, strong = true)
        assertTrue("a blue song gives a blue-ish sheet", (tinted and 0xFF) - ((tinted shr 16) and 0xFF) >= 12)
    }

    @Test
    fun theTintedSheetStaysReadableWithAnyTint() {
        for (t in themes) {
            val plates = plates(t)
            for (tint in tints) for (strong in listOf(true, false)) {
                val surface = QueueLook.solid(t.sheet, tint, t.dark, strong)
                assertReadable(t, surface, "sheet")
                for (plate in plates) assertReadable(t, QueueLook.mix(surface, plate, QueueLook.currentAlpha(t.dark)), "playing row")
            }
        }
    }

    @Test
    fun theFrostedCoverStaysReadableForEveryCover() {
        for (t in themes) {
            val plates = plates(t).filterIndexed { i, _ -> i % 3 == 0 } + t.ink
            for (tint in tints.filterIndexed { i, _ -> i % 2 == 0 }) {
                val veilColour = QueueLook.solid(t.sheet, tint, t.dark, strong = true)
                var lum = 0f
                while (lum <= 1.0001f) {
                    val veil = QueueLook.veilAlpha(lum, t.dark)
                    // a blurred cover still swings around its average (a cover half black, half white)
                    var dx = -0.45f
                    while (dx <= 0.4501f) {
                        val local = QueueLook.grey((lum + dx).coerceIn(0f, 1f))
                        val frosted = QueueLook.mix(local, veilColour, veil)
                        assertReadable(t, frosted, "frost lum $lum local ${lum + dx}")
                        // the soft light from the top, under the header
                        assertReadable(t, QueueLook.mix(frosted, 0xFFFFFFFF.toInt(), if (t.dark) 0.06f else 0.30f), "frost under the top light")
                        for (plate in plates) assertReadable(t, QueueLook.mix(frosted, plate, QueueLook.currentAlpha(t.dark)), "frost + playing row")
                        dx += 0.05f
                    }
                    lum += 0.05f
                }
            }
        }
    }

    @Test
    fun theVeilIsStrongerTheFurtherTheCoverIsFromTheSheet() {
        assertTrue("light: a dark cover gets more veil", QueueLook.veilAlpha(0f, dark = false) > QueueLook.veilAlpha(1f, dark = false))
        assertTrue("dark: a bright cover gets more veil", QueueLook.veilAlpha(1f, dark = true) > QueueLook.veilAlpha(0f, dark = true))
        for (l in listOf(-1f, 0f, 0.5f, 1f, 2f)) {
            for (dark in listOf(true, false)) {
                val a = QueueLook.veilAlpha(l, dark)
                assertTrue("veil within 0.8..0.98 ($a)", a in 0.8f..0.98f)
            }
        }
    }

    @Test
    fun aGreyCoverGivesAGreySheet() {
        val toned = QueueLook.hsl(QueueLook.toned(0xFF808080.toInt(), dark = false))
        assertTrue("no colour invented (${toned.second})", abs(toned.second) < 0.01f)
    }
}
