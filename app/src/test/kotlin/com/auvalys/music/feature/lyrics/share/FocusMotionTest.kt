package com.auvalys.music.feature.lyrics.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The "Fokus" look: where the view sits, the glide, how lit and blurred lines are, the word fill, the frame layout. */
class FocusMotionTest {
    private fun word(cs: Int, ce: Int, s: Long, e: Long) = VideoWord(cs, ce, s, e)

    // "hello world" sung 1000-1500 and 1600-2400; "next one" 3000-3400 and 3500-4000 (clip time)
    private val wordLines =
        listOf(
            VideoLine("hello world", 1_000, 2_400, listOf(word(0, 5, 1_000, 1_500), word(6, 11, 1_600, 2_400))),
            VideoLine("next one", 3_000, 4_000, listOf(word(0, 4, 3_000, 3_400), word(5, 8, 3_500, 4_000))),
        )

    // line-timed: each line ends where the next starts
    private val lineLines = listOf(VideoLine("a", 1_000, 4_000), VideoLine("b", 4_000, 7_000), VideoLine("c", 7_000, 9_000))

    @Test
    fun wordTimedLinesMoveOnWhenTheirLastWordEnds() {
        val steps = FocusMotion.steps(wordLines)
        assertEquals(2, steps.size)
        assertEquals(2_400f, steps[1].timeMs, 0f)
        // before the first line starts the view waits on it, and stays there until it ends
        assertEquals(0, FocusMotion.anchorAt(steps, -500f))
        assertEquals(0, FocusMotion.anchorAt(steps, 2_399f))
        // between the lines it waits on the next one
        assertEquals(1, FocusMotion.anchorAt(steps, 2_400f))
        assertEquals(1, FocusMotion.anchorAt(steps, 9_999f))
    }

    @Test
    fun lineTimedLinesMoveOn250MsEarly() {
        val steps = FocusMotion.steps(lineLines)
        assertEquals(listOf(3_750f, 6_750f), steps.drop(1).map { it.timeMs })
        assertEquals(0, FocusMotion.anchorAt(steps, 3_749f))
        assertEquals(1, FocusMotion.anchorAt(steps, 3_750f))
        assertEquals(2, FocusMotion.anchorAt(steps, 8_000f))
    }

    @Test
    fun plainLinesNeverMove() {
        val steps = FocusMotion.steps(listOf(VideoLine("a"), VideoLine("b")))
        assertEquals(1, steps.size)
        assertEquals(0, FocusMotion.anchorAt(steps, 5_000f))
    }

    @Test
    fun theEasedAnchorChangesSmoothlyOverTheDepthTime() {
        val steps = FocusMotion.steps(lineLines)
        assertEquals(0f, FocusMotion.easedAnchor(steps, 3_749f), 0.0001f)
        val mid = FocusMotion.easedAnchor(steps, 3_750f + FocusMotion.DEPTH_MS / 2)
        assertEquals(0.5f, mid, 0.01f)
        assertEquals(1f, FocusMotion.easedAnchor(steps, 3_750f + FocusMotion.DEPTH_MS), 0.0001f)
        var last = -1f
        var t = 3_600f
        while (t < 7_500f) {
            val a = FocusMotion.easedAnchor(steps, t)
            assertTrue(a >= last - 1e-5f)
            last = a
            t += 10f
        }
        assertEquals(2f, last, 0.0001f)
    }

    @Test
    fun theGlideIsCriticallyDampedAndDependsOnTheTimeOnly() {
        val steps = FocusMotion.steps(lineLines)
        val target = { i: Int -> i * 300f }
        assertEquals(0f, FocusMotion.glide(steps, target, 3_750f), 0.001f)
        // about half way after 0.19 s, nearly there after 0.75 s, never past the target
        assertEquals(150f, FocusMotion.glide(steps, target, 3_750f + 186f), 8f)
        assertTrue(FocusMotion.glide(steps, target, 3_750f + 750f) > 297f)
        var t = 3_750f
        var last = 0f
        while (t < 6_700f) {
            val y = FocusMotion.glide(steps, target, t)
            assertTrue(y >= last - 1e-3f && y <= 300.001f)
            last = y
            t += 5f
        }
        // two changes add up to the second target
        assertEquals(600f, FocusMotion.glide(steps, target, 9_000f), 0.5f)
        // the same time gives the same place (a seek in the preview, a frame of the export)
        assertEquals(FocusMotion.glide(steps, target, 6_900f), FocusMotion.glide(steps, target, 6_900f), 0f)
    }

    @Test
    fun rowsBelowTheAnchorStartLater() {
        assertEquals(0f, FocusMotion.waveDelayMs(-100f, 80f), 0f)
        assertEquals(0f, FocusMotion.waveDelayMs(0f, 80f), 0f)
        assertEquals(20f, FocusMotion.waveDelayMs(80f * FocusMotion.WAVE_ROWS, 80f), 0.01f)
        assertEquals(FocusMotion.WAVE_MAX_MS, FocusMotion.waveDelayMs(100_000f, 80f), 0f)
    }

    @Test
    fun aLineLightsUpWhenSungAndDimsAfterIt() {
        assertEquals(0f, FocusMotion.lit(1_000, 2_400, 900f), 0f)
        assertEquals(0.5f, FocusMotion.lit(1_000, 2_400, 1_000f + FocusMotion.LIT_IN_MS / 2), 0.01f)
        assertEquals(1f, FocusMotion.lit(1_000, 2_400, 2_000f), 0f)
        assertEquals(1f, FocusMotion.lit(1_000, 2_400, 2_400f), 0f)
        assertEquals(0f, FocusMotion.lit(1_000, 2_400, 2_400f + FocusMotion.LIT_OUT_MS), 0f)
        // plain lines are never lit
        assertEquals(0f, FocusMotion.lit(-1, -1, 5_000f), 0f)
    }

    @Test
    fun depthFollowsTheAppsCurve() {
        assertEquals(0.47f, FocusMotion.alphaFor(0f), 0.0001f)
        assertEquals(0.47f, FocusMotion.alphaFor(1f), 0.0001f)
        assertEquals(0.38f, FocusMotion.alphaFor(2f), 0.0001f)
        assertEquals(0.29f, FocusMotion.alphaFor(3f), 0.0001f)
        assertEquals(0.18f, FocusMotion.alphaFor(6f), 0.0001f)
        assertEquals(0f, FocusMotion.blurFor(0f), 0f)
        assertEquals(1.5f, FocusMotion.blurFor(1.5f), 0f)
        assertEquals(3f, FocusMotion.blurFor(7f), 0f)
        assertEquals(0.94f, FocusMotion.scaleFor(0f), 0.0001f)
        assertEquals(1f, FocusMotion.scaleFor(1f), 0.0001f)
        // a sung line: the sung part full, the unsung part at 40 %; a line not sung is one ink
        assertEquals(1f to FocusMotion.UNSUNG, FocusMotion.inks(0.47f, 1f, swept = true))
        assertEquals(0.47f to 0.47f, FocusMotion.inks(0.47f, 0f, swept = true))
        assertEquals(1f to 1f, FocusMotion.inks(0.47f, 1f, swept = false))
    }

    @Test
    fun theFillRunsWordByWordAndCreepsAcrossTheSpace() {
        val words = wordLines[0].words
        // 10 px per character, no wrap; the total is the text plus the soft edge
        val total = 11 * 10f + 20f
        val startOf = { k: Int -> words[k].charStart * 10f }
        val endOf = { k: Int -> words[k].charEnd * 10f }
        assertEquals(0f, FocusMotion.along(words, 900f, total, startOf, endOf), 0f)
        assertEquals(0f, FocusMotion.along(words, 1_000f, total, startOf, endOf), 0f)
        // half of the first word
        assertEquals(25f, FocusMotion.along(words, 1_250f, total, startOf, endOf), 0.01f)
        // in the space between the words the edge creeps from the end of "hello" to the start of "world"
        assertEquals(55f, FocusMotion.along(words, 1_550f, total, startOf, endOf), 0.01f)
        // the last word ends at the very end (the last letter fully lit)
        assertEquals(total, FocusMotion.along(words, 2_400f, total, startOf, endOf), 0f)
        assertEquals(60f + (total - 60f) / 2f, FocusMotion.along(words, 2_000f, total, startOf, endOf), 0.01f)
        var last = -1f
        var t = 900f
        while (t <= 2_500f) {
            val a = FocusMotion.along(words, t, total, startOf, endOf)
            assertTrue(a >= last)
            last = a
            t += 7f
        }
    }

    @Test
    fun thePicturesFillSliderMapsToTheLinesTime() {
        val words = wordLines[0].words
        assertEquals(1_000f, FocusMotion.timeAtFraction(words, 0f), 0f)
        assertEquals(2_400f, FocusMotion.timeAtFraction(words, 1f), 0f)
        assertEquals(1_700f, FocusMotion.timeAtFraction(words, 0.5f), 0f)
        assertEquals(2_400f, FocusMotion.timeAtFraction(words, 3f), 0f)
    }

    @Test
    fun everyRatioGetsATidyFocusFrame() {
        for (r in ShareRatio.entries) {
            for (glass in listOf(true, false)) {
                for (size in listOf(r.previewSize(), r.pictureSize(), r.videoSize(true))) {
                    val (w, h) = size
                    val g = FocusGeometry.of(w, h, glass)
                    val frame = Box(0f, 0f, w.toFloat(), h.toFloat())
                    val tag = "$r $size glass=$glass"
                    assertTrue(tag, g.area.inside(frame))
                    assertTrue(tag, g.cover.inside(frame))
                    g.panel?.let { p ->
                        assertTrue(tag, p.inside(frame))
                        assertTrue(tag, g.area.inside(p))
                        assertTrue(tag, g.cover.inside(p))
                    }
                    assertFalse(tag, g.area.overlaps(g.cover))
                    val mark = Box(g.markLeft, g.markTop, g.markLeft + g.markSize, g.markTop + g.markSize)
                    assertFalse(tag, g.area.overlaps(mark))
                    assertTrue(tag, mark.inside(frame))
                    assertTrue(tag, g.titleBase > g.cover.top && g.artistBase > g.titleBase && g.artistBase < g.markTop)
                    // the lyrics get a good part of the frame
                    assertTrue(tag, g.area.height >= h * 0.5f)
                    assertTrue(tag, g.area.width >= w * 0.5f)
                    assertEquals(tag, r == ShareRatio.WIDE, g.landscape)
                }
            }
        }
        assertEquals(96f, FocusGeometry.of(1080, 1920, true).textUnits, 0f)
        assertEquals(88f, FocusGeometry.of(1080, 1350, true).textUnits, 0f)
        assertEquals(80f, FocusGeometry.of(1080, 1080, true).textUnits, 0f)
    }

    @Test
    fun theMaskBlurSpreadsAndKeepsTheInk() {
        val w = 21
        val h = 21
        val px = IntArray(w * h)
        px[10 * w + 10] = 255 * 9
        val tmp = IntArray(w * h)
        val before = px.sum()
        repeat(3) {
            MaskBlur.rows(px, tmp, w, h, 1)
            MaskBlur.columns(tmp, px, w, h, 1)
        }
        // spread over a 7 x 7 square, about the same amount of ink, the middle the most
        assertTrue(px[10 * w + 10] > 0 && px[10 * w + 10] < 255 * 9)
        assertTrue(px[10 * w + 13] > 0)
        assertEquals(0, px[10 * w + 14])
        assertTrue(px[10 * w + 10] >= px[10 * w + 11])
        assertEquals(before.toFloat(), px.sum().toFloat(), before * 0.06f)
    }
}
