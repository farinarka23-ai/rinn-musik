package com.auvalys.music.feature.poster.cutout

import com.auvalys.music.feature.poster.export.PosterClip
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which frames a video cut-out covers, how the loop's end finds its lead-in frames, and when a finished cut-out no
 * longer fits the poster (it is then never shown).
 */
class VideoCutPlanTest {
    @Test
    fun theFramesCoverThePartAndTheLeadIn() {
        val p = VideoCutPlan(startMs = 5_000, lengthMs = 10_000, fadeMs = PosterClip.loopFadeMs(5_000))
        assertEquals(12, p.leadInFrames)
        assertEquals(300, p.mainFrames)
        assertEquals(312, p.totalFrames)
        // a part at the very start has no lead-in
        assertEquals(0, VideoCutPlan(0, 8_000, PosterClip.loopFadeMs(0)).leadInFrames)
        // a part 150 ms in has a short one
        assertEquals(5, VideoCutPlan(150, 8_000, PosterClip.loopFadeMs(150)).leadInFrames)
    }

    @Test
    fun leadInTimesComeJustBeforeThePart() {
        val p = VideoCutPlan(5_000, 10_000, 400)
        assertEquals(-400_000L, p.leadInTimeUs(0))
        assertEquals(-33_333L, p.leadInTimeUs(366_667))
        assertEquals(-400_000L, p.leadInFrameUs(0))
        assertNear(-400_000L + 11 * 33_333L, p.leadInFrameUs(11), 5)
        // the last frame the loop's end blends in is the one just before the part's first frame
        val fade = PosterClip.loopFade(9_999f, 10_000, 400, p.leadInFrames)!!
        assertEquals(11, fade.index)
        assertTrue(p.leadInFrameUs(fade.index) in -40_000L..0L)
    }

    private fun assertNear(expected: Long, actual: Long, tol: Long) = assertTrue("$actual vs $expected", kotlin.math.abs(expected - actual) <= tol)

    private val meta = VideoCutMeta(uri = "content://v/1", startMs = 4_000, lengthMs = 10_000, fadeMs = 400, frames = 312, maskW = 256, maskH = 448, previewW = 406, previewH = 720, videoW = 1080, videoH = 1920)

    @Test
    fun aCutOutFitsOnlyItsOwnPart() {
        assertTrue(meta.covers("content://v/1", 4_000, 10_000))
        // a shorter loop from the same start is inside what was worked out
        assertTrue(meta.covers("content://v/1", 4_000, 8_000))
        // a longer loop, another start or another video need a new cut-out
        assertFalse(meta.covers("content://v/1", 4_000, 12_000))
        assertFalse(meta.covers("content://v/1", 4_100, 8_000))
        assertFalse(meta.covers("content://v/2", 4_000, 10_000))
        // a description from another format version is not trusted
        assertFalse(meta.copy(version = VideoCutMeta.VERSION + 1).covers("content://v/1", 4_000, 10_000))
        assertFalse(meta.copy(frames = 0).covers("content://v/1", 4_000, 10_000))
    }

    @Test
    fun theDescriptionSurvivesTheDisk() {
        val json = Json { ignoreUnknownKeys = true }
        val back = json.decodeFromString(VideoCutMeta.serializer(), json.encodeToString(VideoCutMeta.serializer(), meta))
        assertEquals(meta, back)
    }

    @Test
    fun sizes() {
        // a portrait 1080p video: preview frames 720 long, the network 256 short (multiples of 32)
        assertEquals(406 to 720, VideoCutPlan.previewSize(1080, 1920, 720))
        assertEquals(256 to 448, VideoCutPlan.netSize(406, 720, 256))
        assertEquals(448 to 256, VideoCutPlan.netSize(720, 406, 256))
        // never larger than the video
        assertEquals(320 to 240, VideoCutPlan.previewSize(320, 240, 720))
        assertEquals(224 to 384, VideoCutPlan.netSize(304, 540, 224))
    }

    @Test
    fun noCrossFadeBeforeTheEnd() {
        assertNull(PosterClip.loopFade(9_500f, 10_000, 400, 12))
        assertNull(PosterClip.loopFade(9_900f, 10_000, 0, 12))
        assertNull(PosterClip.loopFade(9_900f, 10_000, 400, 0))
    }
}
