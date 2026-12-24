package com.auvalys.music.feature.poster.export

import com.auvalys.music.feature.poster.PosterShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The size classes, bitrates and frame rates of a moving poster's MP4, and which video frame each moment shows. */
class VideoQualityTest {
    @Test
    fun sizesKeepTheShapeInEachClass() {
        assertEquals(1080 to 1920, VideoQuality.size(PosterShape.R9x16, 1080))
        assertEquals(720 to 1280, VideoQuality.size(PosterShape.R9x16, 720))
        assertEquals(1440 to 2560, VideoQuality.size(PosterShape.R9x16, 1440))
        assertEquals(1920 to 1080, VideoQuality.size(PosterShape.R16x9, 1080))
        assertEquals(1080 to 1350, VideoQuality.size(PosterShape.R4x5, 1080))
        assertEquals(720 to 720, VideoQuality.size(PosterShape.R1x1, 720))
        // the owner's 4:3 poster
        assertEquals(1440 to 1080, VideoQuality.size(PosterShape.R4x3, 1080))
        assertEquals(960 to 720, VideoQuality.size(PosterShape.R4x3, 720))
        assertEquals(1920 to 1440, VideoQuality.size(PosterShape.R4x3, 1440))
        for (shape in PosterShape.entries) for (h in VideoQuality.HEIGHTS) {
            val (w, hh) = VideoQuality.size(shape, h)
            assertTrue(w % 2 == 0 && hh % 2 == 0)
            assertEquals(shape.aspect, w / hh.toFloat(), 0.01f)
            assertTrue(kotlin.math.abs(minOf(w, hh) - h) <= 2)
        }
    }

    @Test
    fun theBitrateFollowsThePixelsAndTheFrameRate() {
        // 0.2 bits a pixel at 30 fps
        assertEquals(12_441_600, VideoQuality.bitrate(1080, 1920, 30))
        assertEquals(5_529_600, VideoQuality.bitrate(720, 1280, 30))
        // the owner's 4:3 poster at 1080: 9.3 Mbit/s instead of the old 3
        assertEquals(9_331_200, VideoQuality.bitrate(1440, 1080, 30))
        // 60 fps costs about 1.6 times, 24 fps a little less than 30
        val r60 = VideoQuality.bitrate(1080, 1920, 60) / 12_441_600.0
        val r24 = VideoQuality.bitrate(1080, 1920, 24) / 12_441_600.0
        assertEquals(1.62, r60, 0.01)
        assertEquals(0.855, r24, 0.01)
        // never above what a phone encoder takes
        assertTrue(VideoQuality.bitrate(1440, 2560, 60) <= 60_000_000)
    }

    @Test
    fun theChoiceFallsBackToWhatIsOffered() {
        val all = listOf(720, 1080, 1440)
        // never chosen: the performance mode's
        assertEquals(1080, VideoQuality.height(0, 1080, all))
        assertEquals(720, VideoQuality.height(0, 720, all))
        assertEquals(1440, VideoQuality.height(1440, 720, all))
        // 2K not made by this encoder: the largest below it
        assertEquals(1080, VideoQuality.height(1440, 720, listOf(720, 1080)))
        assertEquals(720, VideoQuality.height(1080, 1080, listOf(720)))
        assertEquals(60, VideoQuality.fps(60, listOf(24, 30, 60)))
        assertEquals(30, VideoQuality.fps(60, listOf(24, 30)))
        assertEquals(24, VideoQuality.fps(30, listOf(24)))
    }

    @Test
    fun theGrainChangesTwelveToFifteenTimesASecond() {
        assertEquals(12, VideoQuality.grainRate(24))
        assertEquals(15, VideoQuality.grainRate(30))
        assertEquals(15, VideoQuality.grainRate(60))
    }

    @Test
    fun eachMomentShowsTheVideoFrameThatStartedByThen() {
        // a 30 fps video (frames every 33 333 µs) in a 60 fps export: each frame twice, never the next one early
        val video30 = (0 until 30).map { it * 1_000_000L / 30 }
        fun shown(tUs: Long, fps: Int, frames: List<Long>) = frames.last { it <= VideoFrames.pick(tUs, fps) }
        val at60 = (0 until 8).map { i -> video30.indexOf(shown(i * 1_000_000L / 60, 60, video30)) }
        assertEquals(listOf(0, 0, 1, 1, 2, 2, 3, 3), at60)
        // the same video at 30 fps: every frame once
        assertEquals((0 until 8).toList(), (0 until 8).map { i -> video30.indexOf(shown(i * 1_000_000L / 30, 30, video30)) })
        // a 24 fps export keeps the frames nearest to its moments (a frame may start up to half a video frame later)
        val kept24 = listOf(0L, 33_333L, 66_666L, 133_333L, 166_666L)
        val at24 = (0 until 5).map { i -> kept24.indexOf(shown(i * 1_000_000L / 24, 24, kept24)) }
        assertEquals(listOf(0, 1, 2, 3, 4), at24)
    }

    @Test
    fun fewVideoFramesWaitInMemory() {
        // small frames: twice the drawing threads and 4
        assertEquals(10, VideoFrames.capacity(3, 1024, 576))
        // a big frame: about 96 MB, never fewer than the threads and 4
        assertEquals(7, VideoFrames.capacity(3, 2160, 3840))
        assertEquals(6, VideoFrames.capacity(1, 1080, 1920))
    }

    @Test
    fun aFasterVideoKeepsAboutOneFramePerExportFrame() {
        fun kept(videoFps: Int, fps: Int): Int {
            var last = Long.MIN_VALUE
            var n = 0
            for (i in 0 until videoFps) {
                val t = i * 1_000_000L / videoFps
                if (VideoFrames.keep(last, t, fps)) {
                    last = t
                    n++
                }
            }
            return n
        }
        // a second of video
        assertEquals(30, kept(60, 30))
        assertEquals(30, kept(30, 30))
        assertEquals(30, kept(30, 60))
        assertEquals(30, kept(30, 24))
        assertEquals(60, kept(60, 60))
        assertEquals(30, kept(120, 24))
    }
}
