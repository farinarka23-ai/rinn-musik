package com.auvalys.music.feature.poster.export

import com.auvalys.music.feature.poster.PosterSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lengths, the video part, the song part, the sounds offered and the read size of a moving poster's video. */
class PosterClipTest {
    @Test
    fun lengthsFollowTheVideo() {
        assertEquals(listOf(8, 10, 12, 15), PosterClip.lengths(null))
        assertEquals(listOf(8, 10, 12, 15), PosterClip.lengths(60_000))
        assertEquals(listOf(8, 10), PosterClip.lengths(11_500))
        // shorter than the shortest length: the video's own length
        assertEquals(listOf(5), PosterClip.lengths(5_900))
        assertEquals(emptyList<Int>(), PosterClip.lengths(1_500))
        assertEquals(10, PosterClip.length(15, 11_500))
        assertEquals(12, PosterClip.length(12, null))
        assertEquals(5, PosterClip.length(10, 5_900))
    }

    @Test
    fun theVideoPartStaysInsideTheVideo() {
        assertEquals(0L, PosterClip.videoStart(-300, 10_000, 30_000))
        assertEquals(20_000L, PosterClip.videoStart(25_000, 10_000, 30_000))
        assertEquals(0L, PosterClip.videoStart(4_000, 10_000, 8_000))
        // a new part starts a little in, so the end can cross-fade into the frames before it
        assertEquals(PosterClip.LOOP_FADE_MS, PosterClip.defaultVideoStart(10_000, 30_000))
        assertEquals(0L, PosterClip.defaultVideoStart(10_000, 10_200))
        assertEquals(400L, PosterClip.loopFadeMs(5_000))
        assertEquals(150L, PosterClip.loopFadeMs(150))
        assertEquals(0L, PosterClip.loopFadeMs(0))
    }

    @Test
    fun theSongPartIsChosenPlayingOrThirtyPercentIn() {
        val song = 200_000L
        assertEquals(42_000L, PosterClip.songStart(42_000, 90_000, 10_000, song))
        assertEquals(90_000L, PosterClip.songStart(-1, 90_000, 10_000, song))
        assertEquals(60_000L, PosterClip.songStart(-1, -1, 10_000, song))
        // near the end the part moves back so the whole length fits
        assertEquals(190_000L, PosterClip.songStart(-1, 198_000, 10_000, song))
        // unknown length: 30 s in
        assertEquals(30_000L, PosterClip.songStart(-1, -1, 10_000, 0))
    }

    @Test
    fun theVideoSoundIsOfferedOnlyWithAVideoThatHasSound() {
        assertEquals(listOf(PosterSound.SONG, PosterSound.NONE), PosterClip.sounds(false, false))
        assertEquals(listOf(PosterSound.SONG, PosterSound.NONE), PosterClip.sounds(true, false))
        assertEquals(listOf(PosterSound.SONG, PosterSound.VIDEO, PosterSound.NONE), PosterClip.sounds(true, true))
        assertEquals(PosterSound.SONG, PosterClip.sound(PosterSound.VIDEO, true, false))
        assertEquals(PosterSound.NONE, PosterClip.sound(PosterSound.NONE, false, false))
    }

    @Test
    fun framesAreReadAtTheSizeShown() {
        // a 1080x1920 video shown at 720x1280: read at 720x1280
        assertEquals(720 to 1280, PosterClip.captureSize(1080, 1920, 720f, 1280f, 1920))
        // zoomed in twice: more pixels, never more than the video
        assertEquals(1080 to 1920, PosterClip.captureSize(1080, 1920, 1440f, 2560f, 3000))
        // a 4K video: capped on the long side
        val (w, h) = PosterClip.captureSize(2160, 3840, 2160f, 3840f, 1920)
        assertEquals(1920, maxOf(w, h))
    }

    @Test
    fun theLoopsEndFadesIntoTheFramesBeforeThePart() {
        // nothing before the last 0.4 s
        assertEquals(null, PosterClip.loopFade(9_599f, 10_000, 400, 12))
        val a = PosterClip.loopFade(9_700f, 10_000, 400, 12)!!
        val b = PosterClip.loopFade(9_900f, 10_000, 400, 12)!!
        val c = PosterClip.loopFade(9_999f, 10_000, 400, 12)!!
        // the lead-in shows more and more and ends almost alone, on its last frame
        assertTrue(a.alpha < b.alpha && b.alpha < c.alpha)
        assertTrue(c.alpha > 0.99f)
        assertEquals(3, a.index)
        assertEquals(9, b.index)
        assertEquals(11, c.index)
        // a short lead-in never reads past its frames
        assertEquals(4, PosterClip.loopFade(9_999f, 10_000, 150, 5)!!.index)
    }
}
