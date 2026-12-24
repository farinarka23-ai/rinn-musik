package com.auvalys.music.feature.you

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The pure streak flame: its noise, its tiers, the frames it builds and the lights, sparks and palettes round them. */
class FlameModelTest {
    private val all: List<Pair<FlameForm, Boolean>> = FlameForms.TIERS.map { it to true } + (FlameForms.UNLIT to false)

    /** The boxes the flame is shown in (px = dp here): the old profile, the banner, the tile, the stats card, the profile hero, the share picture. */
    private val boxes = listOf(24f to 28f, 52f to 60f, 104f to 118f, 112f to 128f, 120f to 120f, 420f to 520f)

    @Test
    fun oneFormPerStreakLevel() {
        assertEquals(Flames.DAYS.size, FlameForms.TIERS.size)
        assertEquals(Flames.NAMES.size, FlameForms.TIERS.size)
    }

    @Test
    fun noiseIsDeterministic() {
        for (k in 0 until 200) {
            val x = k * 0.137f
            assertEquals(FlameNoise.grad(x, 50, 7), FlameNoise.grad(x, 50, 7), 0f)
            assertEquals(FlameNoise.fbm(k / 200f, 1.3f, 11), FlameNoise.fbm(k / 200f, 1.3f, 11), 0f)
        }
        assertEquals(FlameNoise.hash(5, 3), FlameNoise.hash(5, 3), 0f)
        assertNotEquals(FlameNoise.fbm(0.4f, 1.3f, 11), FlameNoise.fbm(0.4f, 1.3f, 12))
    }

    @Test
    fun noiseStaysInRange() {
        for (k in 0 until 20_000) {
            val p = k / 20_000f
            val h = FlameNoise.hash(k, k % 97)
            assertTrue("hash $h", h >= -1f && h <= 1f)
            val g = FlameNoise.grad(p * 300f, 300, k % 13)
            assertTrue("grad $g", g >= -1f && g <= 1f)
            val f = FlameNoise.fbm(p, 2.1f, k % 17)
            assertTrue("fbm $f", f >= -1f && f <= 1f && !f.isNaN())
        }
    }

    @Test
    fun noiseLoopsWithoutAJump() {
        for (seed in 0 until 20) {
            val end = FlameNoise.fbm(0.99999f, 1.9f, seed)
            val start = FlameNoise.fbm(0f, 1.9f, seed)
            assertEquals("seed $seed", start, end, 0.01f)
        }
    }

    // ---- the outline -------------------------------------------------------------------------------------------------

    @Test
    fun tonguesStandInsideTheBodyRightToLeftWithNotchesBetween() {
        for ((form, _) in all) {
            val n = form.tipCount
            val tips = form.tips
            val notches = form.notches
            // the main tip is the tallest and stands 1 high
            assertEquals(1f, tips[form.main * 3 + 1], 0f)
            for (i in 0 until n) {
                val x = tips[i * 3]
                val y = tips[i * 3 + 1]
                assertTrue("tip x $x of ${form.seed}", abs(x) <= form.halfWidth * 0.95f)
                assertTrue("tip y $y of ${form.seed}", y in 0.3f..1f)
                assertTrue("lean ${tips[i * 3 + 2]}", abs(tips[i * 3 + 2]) <= 0.6f)
                if (i > 0) assertTrue("tips of ${form.seed} go right to left", x < tips[(i - 1) * 3])
            }
            for (j in 0 until n - 1) {
                val nx = notches[j * 2]
                val ny = notches[j * 2 + 1]
                // a notch lies between its two tips, below the lower of them
                assertTrue("notch x of ${form.seed}", nx < tips[j * 3] && nx > tips[(j + 1) * 3])
                assertTrue("notch y of ${form.seed}", ny < min(tips[j * 3 + 1], tips[(j + 1) * 3 + 1]))
            }
            // a body with a round bottom: the widest point is low
            assertTrue(form.widest in 0.2f..0.4f && form.halfWidth in 0.3f..0.45f)
        }
    }

    @Test
    fun tiersGrowMoreTonguesAndMoreSparks() {
        val lit = FlameForms.TIERS.drop(1)
        // more embers and more wisps as the streak grows (the gas flame is calmer than the fire before it)
        for (i in 1 until lit.size) {
            if (i == 5) continue // Api Biru
            assertTrue("embers of tier ${i + 1}", lit[i].embers >= lit[i - 1].embers)
            assertTrue("wisps of tier ${i + 1}", lit[i].wisps >= lit[i - 1].wisps)
            assertTrue("light of tier ${i + 1}", lit[i].glow >= lit[i - 1].glow - 0.1f)
        }
        // the first lit tier is calm, the last one has the most sparks
        assertTrue(lit.first().embers in 3..5)
        assertEquals(FlameRig.MAX_EMBERS, lit.last().embers)
        assertEquals(FlameRig.MAX_WISPS, lit.last().wisps)
        assertTrue(lit.last().embers in 10..16)
        // tongues: the campfire tiers grow from 1 to 5, the top tier has the most
        assertEquals(1, FlameForms.TIERS[1].tipCount)
        assertTrue(FlameForms.TIERS[2].tipCount < FlameForms.TIERS[3].tipCount)
        assertTrue(FlameForms.TIERS[3].tipCount < FlameForms.TIERS[4].tipCount)
        assertTrue(FlameForms.TIERS[4].tipCount < FlameForms.TIERS[5].tipCount)
        assertTrue(FlameForms.TIERS[9].tipCount >= FlameForms.TIERS[5].tipCount)
        // every lit tier has the layers of the brief: a dark rim, the body, a bright layer and (all but the first two) a core
        for (i in 1 until FlameForms.TIERS.size) assertTrue(FlameForms.TIERS[i].layers.size >= 3)
        for (i in 3 until FlameForms.TIERS.size) assertEquals(4, FlameForms.TIERS[i].layers.size)
        // an unlit flame is quiet: no light, no sparks, only a glint
        assertEquals(0f, FlameForms.UNLIT.glow, 0f)
        assertEquals(0, FlameForms.UNLIT.embers)
        assertEquals(0, FlameForms.UNLIT.wisps)
        assertTrue(FlameForms.UNLIT.glint != 0)
    }

    // ---- colour -----------------------------------------------------------------------------------------------------

    private fun hue(argb: Int): Float {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val d = mx - mn
        if (d < 1e-4f) return 0f
        val h =
            when (mx) {
                r -> ((g - b) / d) % 6f
                g -> (b - r) / d + 2f
                else -> (r - g) / d + 4f
            }
        return (h * 60f + 360f) % 360f
    }

    private fun hueGap(a: Float, b: Float): Float {
        val d = abs(a - b) % 360f
        return min(d, 360f - d)
    }

    @Test
    fun everyTierHasAColourOfItsOwn() {
        // the lit tiers' light (the colour you see around the flame) must tell the tiers apart in the gallery: Percikan
        // yellow, Menyala orange, Membara red-orange, Berkobar red, Inferno pink, Api Biru blue, Plasma violet with a cyan
        // light, Legenda gold, Abadi violet-pink spectrum. No two neighbours share a colour.
        val tiers = FlameForms.TIERS
        val outer = (1 until tiers.size).map { hue(tiers[it].layers[0].top) }
        // the red end of the scale is crowded, so the rule is about the outline colour of tiers that are next to each other
        for (i in 1 until tiers.size - 1) {
            val a = tiers[i]
            val b = tiers[i + 1]
            val different = hueGap(hue(a.layers[0].top), hue(b.layers[0].top)) >= 8f || hueGap(hue(a.layers[1].top), hue(b.layers[1].top)) >= 12f ||
                hueGap(hue(a.glowOuter), hue(b.glowOuter)) >= 12f
            assertTrue("tiers $i and ${i + 1} look alike", different)
        }
        // the progression the owner loved: orange -> red -> hot pink; then blue, violet, gold; then the spectrum
        assertTrue("Percikan yellow-orange", hue(tiers[1].glowOuter) in 30f..45f)
        assertTrue("Menyala orange", hue(tiers[2].glowOuter) in 10f..25f)
        assertTrue("Berkobar red", hue(tiers[4].layers[0].top).let { it < 12f || it > 350f })
        assertTrue("Inferno hot pink", hue(tiers[5].layers[1].color) in 320f..350f)
        assertTrue("Api Biru blue", hue(tiers[6].layers[0].top) in 205f..235f)
        assertTrue("Plasma violet", hue(tiers[7].layers[0].top) in 250f..275f)
        assertTrue("Plasma's light is cyan", hue(tiers[7].glowInner) in 175f..195f)
        assertTrue("Legenda gold", hue(tiers[8].layers[0].top) in 38f..50f)
        // the three blue-ish top tiers differ clearly in their light
        assertTrue(hueGap(hue(tiers[6].glowOuter), hue(tiers[7].glowOuter)) >= 20f)
        assertTrue(hueGap(hue(tiers[7].glowOuter), hue(tiers[8].glowOuter)) >= 60f)
        assertTrue(outer.size == 9)
    }

    @Test
    fun theIridescentTierTurnsThroughSeveralPalettes() {
        val abadi = FlameForms.TIERS[9]
        assertEquals(7, abadi.tints.size)
        // the palettes are far apart in hue (so the turn is visible) and never equal
        for (i in abadi.tints.indices) {
            for (j in i + 1 until abadi.tints.size) {
                assertTrue("palettes $i and $j", hueGap(hue(abadi.tints[i].glowOuter), hue(abadi.tints[j].glowOuter)) >= 15f || hueGap(hue(abadi.tints[i].top[1]), hue(abadi.tints[j].top[1])) >= 30f)
            }
        }
        // every other tier has just its own palette
        for (i in 0 until 9) assertEquals(1, FlameForms.TIERS[i].tints.size)
    }

    /** The weight each palette has in the frame at [phase]. */
    private fun weights(rig: FlameRig, phase: Float, k: Int): FloatArray {
        val f = rig.build(phase, 104f, 118f, events = false)
        val w = FloatArray(k)
        w[f.tintA] += 1f - f.tintMix
        w[f.tintB] += f.tintMix
        assertTrue(f.tintMix in 0f..1f)
        return w
    }

    @Test
    fun theIridescentPalettesLoopWithoutAJump() {
        val abadi = FlameForms.TIERS[9]
        val rig = FlameRig(abadi, true)
        val k = abadi.tints.size
        // the end of the loop meets its start
        val start = weights(rig, 0f, k)
        val end = weights(rig, 0.999999f, k)
        for (t in 0 until k) assertEquals("palette $t at the loop seam", start[t], end[t], 0.01f)
        // and no step between two close moments changes a palette's weight by much
        var prev = start
        var maxStep = 0f
        var seen = 0
        val used = BooleanArray(k)
        for (i in 1..12_000) {
            val w = weights(rig, i / 12_000f, k)
            for (t in 0 until k) {
                maxStep = max(maxStep, abs(w[t] - prev[t]))
                if (w[t] > 0.99f) used[t] = true
            }
            prev = w
        }
        for (t in 0 until k) if (used[t]) seen++
        assertTrue("step $maxStep", maxStep < 0.02f)
        assertEquals("every palette is shown fully at some moment", k, seen)
    }

    // ---- frames -----------------------------------------------------------------------------------------------------

    @Test
    fun framesAreFiniteAndStayInsideTheirBox() {
        for ((form, lit) in all) {
            val rig = FlameRig(form, lit)
            for ((w, h) in boxes) {
                for (k in 0 until 600) {
                    val f = rig.build(k / 600f, w, h, events = true)
                    assertTrue(f.count in 1..FlameRig.MAX_SHAPES)
                    for (s in 0 until f.count) {
                        assertTrue(f.segs[s] in 2..FlameRig.MAX_SEGS)
                        assertTrue(f.layerOf[s] in form.layers.indices && f.alphaOf[s] in 0f..1f)
                        val p = f.points[s]
                        for (i in 0 until 2 + f.segs[s] * 6) {
                            val v = p[i]
                            assertFalse("NaN in ${form.seed}", v.isNaN() || v.isInfinite())
                            // control points may reach a little past the drawn edge; the box keeps a margin
                            if (i % 2 == 0) assertTrue("x $v of $w", v > -0.15f * w && v < 1.15f * w)
                            else assertTrue("y $v of $h", v > -0.10f * h && v < 1.0f * h)
                        }
                    }
                    assertTrue(f.emberCount in 0..form.embers)
                    for (e in 0 until f.emberCount) {
                        assertTrue("ember ${f.emberX[e]},${f.emberY[e]} in $w x $h", f.emberX[e] in 0f..w && f.emberY[e] in 0f..h)
                        assertTrue(f.emberAlpha[e] in 0f..1f && f.emberR[e] > 0f && f.emberGlow[e] in 0f..1f)
                    }
                    assertTrue(f.wispCount in 0..form.wisps)
                    for (e in 0 until f.wispCount) {
                        // a wisp's bottom is in the box and so is its top (up to its turn)
                        assertTrue("wisp ${f.wispX[e]},${f.wispY[e]} in $w x $h", f.wispX[e] in 0f..w && f.wispY[e] in 0f..h)
                        assertTrue("wisp top", f.wispY[e] - f.wispH[e] * 0.9f >= -0.5f)
                        assertTrue(f.wispAlpha[e] in 0f..1f && f.wispH[e] > 0f && abs(f.wispRot[e]) < 1.2f)
                    }
                    assertTrue(f.glowAlpha in 0f..1f && f.glowScale in 0.96f..1.06f)
                    assertTrue(f.bloomAlpha in 0f..1f && f.bloomScale in 0.85f..1.2f && f.coreAlpha in 0f..1f && f.coreScale in 0.8f..1.3f)
                    assertTrue(f.rayAlpha in 0f..1f && abs(f.rayRot) < 0.5f)
                }
            }
        }
    }

    @Test
    fun nothingIsNaNOverAFullLoopInAnyFrameField() {
        for ((form, lit) in all) {
            val rig = FlameRig(form, lit)
            for (k in 0 until 3_000) {
                val f = rig.build(k / 3_000f, 104f, 118f, events = true)
                val fields = floatArrayOf(f.glowAlpha, f.glowScale, f.bloomAlpha, f.bloomScale, f.coreAlpha, f.coreScale, f.rayAlpha, f.rayRot, f.tintMix)
                for (v in fields) assertFalse("NaN field in ${form.seed}", v.isNaN() || v.isInfinite())
                for (e in 0 until f.emberCount) assertFalse(f.emberX[e].isNaN() || f.emberY[e].isNaN() || f.emberR[e].isNaN() || f.emberAlpha[e].isNaN())
                for (e in 0 until f.wispCount) assertFalse(f.wispX[e].isNaN() || f.wispY[e].isNaN() || f.wispH[e].isNaN() || f.wispRot[e].isNaN())
            }
        }
    }

    @Test
    fun stillFramesKeepTheirSparksButNotTheBrokenPiece() {
        for ((form, lit) in all) {
            val rig = FlameRig(form, lit)
            var sparks = 0
            for (k in 0 until 2_000) {
                // events off: only the layers
                val plain = rig.build(k / 2_000f, 104f, 118f, events = false)
                assertEquals(form.layers.size, plain.count)
                assertEquals(0, plain.emberCount)
                assertEquals(0, plain.wispCount)
                // a still picture keeps the sparks and wisps but never a piece breaking off
                val still = rig.build(k / 2_000f, 104f, 118f, events = true, still = true)
                assertEquals(form.layers.size, still.count)
                sparks += still.emberCount + still.wispCount
            }
            if (lit && form.embers > 0) assertTrue("still sparks of ${form.seed}", sparks > 0) else assertEquals(0, sparks)
        }
    }

    @Test
    fun litTiersSometimesBreakAndAlwaysHaveSomeSparks() {
        for (form in FlameForms.TIERS.filter { it.breaks > 0f && it.embers > 0 }) {
            val rig = FlameRig(form, true)
            var pieces = 0
            var embers = 0
            var wisps = 0
            var minEmbers = Int.MAX_VALUE
            for (k in 0 until 6_000) {
                val f = rig.build(k / 6_000f, 104f, 118f, events = true)
                if (f.count > form.layers.size) pieces++
                embers += f.emberCount
                wisps += f.wispCount
                minEmbers = min(minEmbers, f.emberCount)
            }
            assertTrue("pieces of ${form.seed}", pieces > 0)
            assertTrue("embers of ${form.seed}", embers > 0)
            if (form.wisps > 0) assertTrue("wisps of ${form.seed}", wisps > 0)
            // a break now and then, never most of the time; on average fewer embers than the tier allows, never none for long
            assertTrue(pieces < 6_000 / 4 && embers < 6_000 * form.embers)
            // always some sparks alive (the "quiet" feeling): at least half the allowed number on average for the big tiers
            if (form.embers >= 8) assertTrue("mean embers of ${form.seed}: ${embers / 6_000f}", embers / 6_000f >= form.embers * 0.45f)
        }
        val unlit = FlameRig(FlameForms.UNLIT, false)
        for (k in 0 until 2_000) {
            val f = unlit.build(k / 2_000f, 104f, 118f, events = true)
            assertEquals(FlameForms.UNLIT.layers.size, f.count)
            assertEquals(0, f.emberCount + f.wispCount)
        }
    }

    @Test
    fun emberCyclesAreWholeNumbersPerLoopSoTheLoopMeetsItsStart() {
        // every ember and wisp frame at the end of the loop equals the one at its start
        for (form in FlameForms.TIERS.filter { it.embers > 0 }) {
            val rig = FlameRig(form, true)
            val a = rig.build(0f, 104f, 118f)
            val ax = a.emberX.copyOf()
            val ac = a.emberCount
            val awc = a.wispCount
            val b = rig.build(0.99999f, 104f, 118f)
            assertEquals(ac, b.emberCount)
            assertEquals(awc, b.wispCount)
            for (e in 0 until ac) assertEquals(ax[e], b.emberX[e], 0.6f)
        }
    }

    // ---- fill and light ---------------------------------------------------------------------------------------------

    @Test
    fun theFlameFillsItsBox() {
        for (form in FlameForms.TIERS.drop(1)) {
            val rig = FlameRig(form, true)
            for ((w, h) in boxes) {
                val l = rig.layout(w, h, FlameRig.glowFor(h))
                // the nominal height of the main tongue (and with it the flame) against the box
                val fill = l.fh / h
                assertTrue("fill $fill of ${form.seed} in $w x $h", fill >= 0.80f && fill <= 0.92f)
                // and the width (bounded by what the box holds)
                val width = 2f * form.halfWidth * (1f + abs(form.asym)) * l.fh / w
                assertTrue("width $width of ${form.seed} in $w x $h", width >= 0.55f && width <= 0.95f)
                assertEquals(w / 2f, l.cx, 0.01f)
                assertTrue(l.base < h && l.base > 0.9f * h)
            }
        }
        // the day-0 step of the ladder is lower on purpose
        assertTrue(FlameForms.TIERS[0].size < 0.9f)
    }

    @Test
    fun theBuiltFlameReallyReachesAboutNinetyPercentOfTheBox() {
        for (form in FlameForms.TIERS.drop(1)) {
            val rig = FlameRig(form, true)
            var top = Float.MAX_VALUE
            var sum = 0f
            for (k in 0 until 1_000) {
                val f = rig.build(k / 1_000f, 104f, 118f, events = false)
                var t = Float.MAX_VALUE
                val p = f.points[0]
                // the outline's tallest point (its tips are the end points of its segments)
                for (i in 0 until f.segs[0]) t = min(t, p[2 + i * 6 + 5])
                top = min(top, t)
                sum += 118f - t
            }
            val meanFill = sum / 1_000f / 118f
            assertTrue("mean fill $meanFill of ${form.seed}", meanFill >= 0.78f && meanFill <= 0.93f)
            // the tip never goes above the box (with a pixel of room)
            assertTrue("top $top of ${form.seed}", top >= 0f)
        }
    }

    @Test
    fun theLightFadesOutInsideItsBoxAndFillsIt() {
        val sizes = listOf(Triple(24f, 28f, 28f), Triple(52f, 60f, 60f), Triple(104f, 118f, 118f), Triple(112f, 128f, 128f), Triple(120f, 120f, 120f), Triple(420f, 520f, 520f))
        for (form in FlameForms.TIERS) {
            val rig = FlameRig(form, true)
            for ((w, h, dp) in sizes) {
                for (onLight in listOf(false, true)) {
                    val l = rig.layout(w, h, FlameRig.glowFor(dp), onLight)
                    assertTrue("light of ${form.seed}", l.glowRx > 0f && l.glowRy > 0f)
                    // with room for its breathing (up to 6 % larger)
                    val rx = l.glowRx * 1.06f
                    val ry = l.glowRy * 1.06f
                    assertTrue("light x in $w", l.glowX - rx >= -0.01f * w && l.glowX + rx <= 1.01f * w)
                    assertTrue("light y in $h", l.glowY - ry >= -0.01f * h && l.glowY + ry <= 1.01f * h)
                    // it reaches (nearly) to the edges of the box instead of ending in a circle round the flame
                    assertTrue("light reaches the sides", l.glowRx >= 0.9f * (w / 2f))
                    assertTrue("light reaches the top and bottom", l.glowRy >= 0.8f * min(l.glowY, h - l.glowY))
                    assertTrue("pool in $h", l.poolY + l.poolRy <= h + 0.5f && l.poolX - l.poolRx >= 0f && l.poolX + l.poolRx <= w)
                    assertTrue("bloom in the box", l.bloomX - l.bloomRx >= 0f && l.bloomX + l.bloomRx <= w && l.bloomY - l.bloomRy >= 0f && l.bloomY + l.bloomRy <= h)
                    for (t in 0 until l.tints) {
                        assertEquals(0, l.glowColors[t].last() ushr 24)
                        assertEquals(0, l.poolColors[t].last() ushr 24)
                        assertEquals(0, l.bloomColors[t].last() ushr 24)
                        assertEquals(0, l.coreColors[t].last() ushr 24)
                        // strongest near the flame, never brighter further out
                        for (i in 1 until l.glowColors[t].size) assertTrue((l.glowColors[t][i] ushr 24) <= (l.glowColors[t][i - 1] ushr 24))
                    }
                    assertEquals(l.glowStops.size, l.glowColors[0].size)
                    assertEquals(l.bloomStops.size, l.bloomColors[0].size)
                    assertEquals(l.coreStops.size, l.coreColors[0].size)
                    for (li in form.layers.indices) assertTrue(l.layerTopY[li] < l.layerBaseY[li])
                }
            }
        }
    }

    private fun luminance(argb: Int): Float = 0.2126f * ((argb shr 16) and 0xFF) + 0.7152f * ((argb shr 8) and 0xFF) + 0.0722f * (argb and 0xFF)

    @Test
    fun theLightIsDeeperOnALightSurface() {
        for (form in FlameForms.TIERS.drop(1)) {
            val rig = FlameRig(form, true)
            val dark = rig.layout(104f, 118f, 1f, false)
            val light = rig.layout(104f, 118f, 1f, true)
            for (t in 0 until dark.tints) {
                // the far edge of the halo is a deeper colour on a light surface, and still clearly visible there
                assertTrue("halo edge of ${form.seed}", luminance(light.glowColors[t][4]) < luminance(dark.glowColors[t][4]))
                assertTrue("halo visible on light", (light.glowColors[t][4] ushr 24) >= 0x30)
                // the white-hot core is softer so it does not read as a hole on white
                if (form.heart != 0) assertTrue("heart of ${form.seed}", luminance(light.heart[t]) < luminance(dark.heart[t]) || dark.heart[t] and 0xFFFFFF != 0xFFFFFF)
            }
        }
    }

    @Test
    fun theTopTierHasRaysAndARingAndNoOtherTierDoes() {
        for ((i, form) in FlameForms.TIERS.withIndex()) {
            val l = FlameRig(form, true).layout(104f, 118f, 1f)
            if (i == 8) {
                assertEquals(12, l.rayCount)
                assertEquals(l.rayCount * 6, l.rays.size)
                assertTrue(l.rayR1 > l.rayR0 && l.ringR > 0f && l.ringR <= min(l.glowRx, l.glowRy) + 0.01f)
                for (k in l.rays.indices step 2) {
                    // every corner is inside the box
                    assertTrue(l.rayX + l.rays[k] in 0f..104f && l.rayY + l.rays[k + 1] in 0f..118f)
                }
            } else {
                assertEquals(0, l.rayCount)
            }
        }
    }

    @Test
    fun unlitFlamesGiveNoLightButAGlintAndTinyFlamesLess() {
        val unlit = FlameRig(FlameForms.UNLIT, false)
        val l = unlit.layout(104f, 118f)
        assertEquals(0f, l.glowRx, 0f)
        assertEquals(0f, l.bloomRx, 0f)
        assertEquals(0f, l.coreRx, 0f)
        assertTrue(l.glintR > 0f && l.glintX in 0f..104f && l.glintY in 0f..118f)
        val f = unlit.build(0.3f, 104f, 118f)
        assertEquals(0f, f.glowAlpha, 0f)
        assertEquals(0f, f.bloomAlpha, 0f)
        assertTrue(FlameRig.glowFor(28f) < FlameRig.glowFor(60f) && FlameRig.glowFor(60f) < FlameRig.glowFor(118f))
        // a tiny flame gets a fainter light than a card
        val tiny = FlameRig(FlameForms.TIERS[5], true).layout(24f, 28f, FlameRig.glowFor(28f))
        val card = FlameRig(FlameForms.TIERS[5], true).layout(24f, 28f, FlameRig.glowFor(118f))
        assertTrue((tiny.glowColors[0][1] ushr 24) < (card.glowColors[0][1] ushr 24))
        // a lit lit flame has no glint
        assertEquals(0f, FlameRig(FlameForms.TIERS[3], true).layout(104f, 118f).glintR, 0f)
    }

    @Test
    fun theLightFlickersIrregularly() {
        for (form in FlameForms.TIERS.drop(1)) {
            val rig = FlameRig(form, true)
            var lo = 1f
            var hi = 0f
            var jumps = 0
            var prevSign = 0
            var prev = rig.build(0f, 104f, 118f).glowAlpha
            for (k in 1..6_000) {
                val g = rig.build(k / 6_000f, 104f, 118f).glowAlpha
                lo = min(lo, g)
                hi = max(hi, g)
                val sign = if (g > prev) 1 else if (g < prev) -1 else 0
                if (sign != 0 && prevSign != 0 && sign != prevSign) jumps++
                if (sign != 0) prevSign = sign
                prev = g
            }
            // a real swing, not a faint wobble
            assertTrue("light range ${lo}..$hi of ${form.seed}", hi - lo >= 0.14f && lo >= 0.5f)
            // and many turning points (a sine at 1 Hz would have 120 per loop): it flickers
            assertTrue("turns $jumps", jumps >= 60)
        }
    }

    @Test
    fun sameMomentSameFrameAndOneReusedBuffer() {
        val rig = FlameRig(FlameForms.TIERS[5], true)
        val a = rig.build(0.42f, 104f, 118f).points[0].copyOf()
        val first = rig.frame
        rig.build(0.77f, 104f, 118f)
        val b = rig.build(0.42f, 104f, 118f)
        assertSame(first, b)
        assertTrue(a.contentEquals(b.points[0]))
    }

    @Test
    fun theFlameMoves() {
        val rig = FlameRig(FlameForms.TIERS[3], true)
        val a = rig.build(0.10f, 104f, 118f, events = false).points[0].copyOf()
        val b = rig.build(0.12f, 104f, 118f, events = false).points[0]
        assertFalse(a.contentEquals(b))
    }

    @Test
    fun theTonguesReallyMoveByAFewPercentOfTheBox() {
        // the quiet feeling came from a sway of a pixel or two: the tips must travel clearly over a few seconds
        for (form in FlameForms.TIERS.drop(1)) {
            val rig = FlameRig(form, true)
            var minX = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (k in 0 until 1_200) {
                val f = rig.build(k / 1_200f * 0.2f, 104f, 118f, events = false)
                val p = f.points[0]
                // the main tip is the end point of the segment into it; find the highest end point
                var best = 0
                for (i in 0 until f.segs[0]) if (p[2 + i * 6 + 5] < p[2 + best * 6 + 5]) best = i
                minX = min(minX, p[2 + best * 6 + 4])
                maxX = max(maxX, p[2 + best * 6 + 4])
                minY = min(minY, p[2 + best * 6 + 5])
                maxY = max(maxY, p[2 + best * 6 + 5])
            }
            assertTrue("main tip x travel ${maxX - minX} of ${form.seed}", maxX - minX >= 0.05f * 104f)
            assertTrue("main tip y travel ${maxY - minY} of ${form.seed}", maxY - minY >= 0.02f * 118f)
        }
    }

    @Test
    fun aFrameHasNoMoreDrawCallsThanTheBudget() {
        // the plan of one frame, counted from the same data the renderers read: halo (x palettes in play), pool, bloom, rays
        // and ring, layers (x palettes), the rim, the piece, wisps, the core, embers and the bigger embers' glow
        var worst = 0
        for (form in FlameForms.TIERS.drop(1)) {
            val rig = FlameRig(form, true)
            val l = rig.layout(104f, 118f)
            for (k in 0 until 6_000) {
                val f = rig.build(k / 6_000f, 104f, 118f)
                val pal = if (f.tintMix > 0f) 2 else 1
                var calls = pal + 2 // halo (x palettes), pool, bloom
                if (l.rayCount > 0) calls += pal * 2
                calls += f.count * pal
                if (l.rimWidth > 0f) calls += 1
                calls += f.wispCount
                calls += 1 // core
                calls += f.emberCount
                for (e in 0 until f.emberCount) if (f.emberGlow[e] > 0f) calls++
                worst = max(worst, calls)
            }
        }
        assertTrue("worst frame: $worst calls", worst <= 40)
    }
}
