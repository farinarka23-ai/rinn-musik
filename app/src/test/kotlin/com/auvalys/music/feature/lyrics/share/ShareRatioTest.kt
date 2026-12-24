package com.auvalys.music.feature.lyrics.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The share ratios: export, preview and video sizes, and the preview fitting any screen without being cut. */
class ShareRatioTest {
    @Test
    fun pictureSizesKeepTheirRatioAndOldSizes() {
        assertEquals(2160 to 2160, ShareRatio.SQUARE.pictureSize())
        assertEquals(2160 to 2700, ShareRatio.PORTRAIT.pictureSize())
        assertEquals(1620 to 2880, ShareRatio.STORY.pictureSize())
        assertEquals(2880 to 1620, ShareRatio.WIDE.pictureSize())
        assertEquals(720 to 720, ShareRatio.SQUARE.previewSize())
        assertEquals(720 to 900, ShareRatio.PORTRAIT.previewSize())
        assertEquals(540 to 960, ShareRatio.STORY.previewSize())
        assertEquals(960 to 540, ShareRatio.WIDE.previewSize())
    }

    @Test
    fun videoSizesHaveAShortSideOf1080Or720AndEvenNumbers() {
        assertEquals(1080 to 1080, ShareRatio.SQUARE.videoSize(false))
        assertEquals(1080 to 1350, ShareRatio.PORTRAIT.videoSize(false))
        assertEquals(1080 to 1920, ShareRatio.STORY.videoSize(false))
        assertEquals(1920 to 1080, ShareRatio.WIDE.videoSize(false))
        assertEquals(720 to 720, ShareRatio.SQUARE.videoSize(true))
        assertEquals(720 to 900, ShareRatio.PORTRAIT.videoSize(true))
        assertEquals(720 to 1280, ShareRatio.STORY.videoSize(true))
        assertEquals(1280 to 720, ShareRatio.WIDE.videoSize(true))
        for (r in ShareRatio.entries) {
            for (weak in listOf(false, true)) {
                val (w, h) = r.videoSize(weak)
                assertEquals(0, w % 2)
                assertEquals(0, h % 2)
                assertTrue(maxOf(w, h) <= if (weak) 1280 else 1920)
                assertEquals(r.aspect, w.toFloat() / h, 0.01f)
            }
        }
        // the old 9:16 sizes stay what the performance mode chose before
        assertEquals(VideoRenderer.sizeFor(false), VideoRenderer.sizeFor(false, ShareRatio.STORY))
        assertEquals(VideoRenderer.sizeFor(true), VideoRenderer.sizeFor(true, ShareRatio.STORY))
    }

    @Test
    fun theSquarePreviewNeverGetsWiderThanItsBoxOnANarrowTallScreen() {
        // the owner's phone: the room above the choices is taller than it is wide (the old preview overflowed sideways)
        val (w, h) = ShareFit.fit(328f, 380f, 1f)
        assertEquals(328f, w, 0.01f)
        assertEquals(328f, h, 0.01f)
        for (r in ShareRatio.entries) {
            for ((bw, bh) in listOf(328f to 380f, 328f to 200f, 400f to 700f, 700f to 300f, 360f to 360f)) {
                val (fw, fh) = ShareFit.fit(bw, bh, r.aspect)
                assertTrue("$r in $bw x $bh: $fw", fw <= bw + 0.01f)
                assertTrue("$r in $bw x $bh: $fh", fh <= bh + 0.01f)
                assertEquals(r.aspect, fw / fh, 0.01f)
                // it touches the box on one side (as large as it can be)
                assertTrue(kotlin.math.abs(fw - bw) < 0.01f || kotlin.math.abs(fh - bh) < 0.01f)
            }
        }
        assertEquals(0f to 0f, ShareFit.fit(0f, 100f, 1f))
    }

    @Test
    fun oneUnitIsTheShortSideOver1080() {
        assertEquals(1f, ShareFit.unit(1080, 1920), 0.0001f)
        assertEquals(1f, ShareFit.unit(1920, 1080), 0.0001f)
        assertEquals(2f, ShareFit.unit(2160, 2700), 0.0001f)
        assertEquals(720f / 1080f, ShareFit.unit(720, 720), 0.0001f)
    }

    @Test
    fun theCardStartsLargerOnTallerShapes() {
        assertEquals(118f, ShareCardRenderer.startSize(1080, 1080), 0f)
        assertEquals(124f, ShareCardRenderer.startSize(1080, 1350), 0f)
        assertEquals(132f, ShareCardRenderer.startSize(1080, 1920), 0f)
        assertEquals(118f, ShareCardRenderer.startSize(1920, 1080), 0f)
    }

    @Test
    fun thePlayerCardFitsEveryRatio() {
        // the card is designed for 9:16 and must keep its own size there
        assertTrue(1920f - 120f >= VideoRenderer.cardUnits(true))
        for (r in ShareRatio.entries) {
            val (w, h) = r.videoSize(false)
            val u = ShareFit.unit(w, h)
            val k = minOf(1f, (h / u - 120f) / VideoRenderer.cardUnits(true), (w / u - 200f) / 865f)
            assertTrue("$r", VideoRenderer.cardUnits(true) * k <= h / u - 119f)
            assertTrue("$r", 865f * k <= w / u - 199f)
            assertTrue("$r: $k", k > 0.4f)
        }
    }
}
