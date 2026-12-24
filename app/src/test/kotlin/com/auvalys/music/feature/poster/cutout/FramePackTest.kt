package com.auvalys.music.feature.poster.cutout

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** The frame file of a video cut-out: entries come back as written, by number and by nearest time; a torn file is refused. */
class FramePackTest {
    private fun temp(): File = Files.createTempFile("pack", ".bin").toFile().also { it.deleteOnExit() }

    @Test
    fun entriesComeBackAsWritten() {
        val f = temp()
        // the lead-in has negative times, the part runs from 0
        val times = longArrayOf(-400_000, -366_667, -33_333, 0, 33_333, 66_667, 100_000)
        FramePack.Writer(f).use { w -> times.forEachIndexed { i, t -> w.append(t, ByteArray(10 + i * 7) { (it * 3 + i).toByte() }) } }
        FramePack.Reader(f).use { r ->
            assertEquals(times.size, r.count)
            assertArrayEquals(times, r.times)
            for (i in times.indices) assertArrayEquals(ByteArray(10 + i * 7) { (it * 3 + i).toByte() }, r.read(i))
            // a buffer larger than the entry
            val big = ByteArray(200)
            assertEquals(10 + 2 * 7, r.read(2, big))
        }
    }

    @Test
    fun theNearestFrameIsFoundByTime() {
        val times = longArrayOf(-400_000, -366_667, 0, 33_333, 66_667)
        assertEquals(0, FramePack.nearest(times, -1_000_000))
        assertEquals(1, FramePack.nearest(times, -300_000))
        assertEquals(2, FramePack.nearest(times, 0))
        assertEquals(2, FramePack.nearest(times, 16_000))
        assertEquals(3, FramePack.nearest(times, 17_000))
        // a tie takes the earlier frame
        assertEquals(3, FramePack.nearest(times, 50_000))
        assertEquals(4, FramePack.nearest(times, 9_000_000))
        assertEquals(-1, FramePack.nearest(LongArray(0), 5))
        assertEquals(0, FramePack.nearest(longArrayOf(7), -5))
    }

    @Test
    fun anUnfinishedFileIsRefused() {
        val f = temp()
        val w = FramePack.Writer(f)
        w.append(0, ByteArray(100))
        w.append(33_333, ByteArray(100))
        w.abandon()
        try {
            FramePack.Reader(f).close()
            fail("a pack without its index must not open")
        } catch (e: IOException) {
            assertTrue(true)
        }
    }

    @Test
    fun timesMayNotGoBackwards() {
        val f = temp()
        FramePack.Writer(f).use { w ->
            w.append(10, ByteArray(1))
            try {
                w.append(5, ByteArray(1))
                fail("times went backwards")
            } catch (e: IllegalArgumentException) {
                assertTrue(true)
            }
        }
    }

    @Test
    fun anEmptyPackOpens() {
        val f = temp()
        FramePack.Writer(f).close()
        FramePack.Reader(f).use { r -> assertEquals(0, r.count) }
    }
}
