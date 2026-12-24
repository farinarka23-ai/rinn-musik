package com.auvalys.music.feature.poster.cutout

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.abs

/**
 * The steady matte of a video cut-out: every frame comes out once and in order, a run that lost the person vanishes,
 * a part the network is unsure about stays out over a still picture, a part it keeps seeing comes in, movement is
 * followed at once, the still's cut-out is where it starts; and the pixel helpers.
 */
class MatteTimelineTest {
    private val size = 16

    private fun flat(v: Int) = ByteArray(size) { v.toByte() }

    private fun u(b: Byte) = b.toInt() and 0xFF

    /** The value after the edge curve. */
    private fun edgeOf(v: Int): Int {
        val o = ByteArray(1)
        MatteOps.edge(byteArrayOf(v.toByte()), o)
        return u(o[0])
    }

    /**
     * Runs a timeline over frames 0..[last]: [picture] gives each frame's brightness (null = no pictures), [net] the
     * network's value at the frames it ran on (every second one, like the cut-out). Returns every frame's value.
     */
    private fun run(last: Int, prior: Int? = null, picture: ((Int) -> Int)? = { 60 }, net: (Int) -> Int): List<Int> {
        val out = ArrayList<Int>()
        val seen = ArrayList<Int>()
        val tl = MatteTimeline(4, 4, prior?.let { flat(it) }) { i, m ->
            seen += i
            // a flat matte stays flat
            assertTrue(m.all { it == m[0] })
            out += u(m[0])
        }
        for (f in 0..last) {
            picture?.let { tl.frame(f, flat(it(f))) }
            if (f % 2 == 0) tl.add(f, flat(net(f)))
        }
        tl.finish(last)
        assertEquals((0..last).toList(), seen)
        return out
    }

    @Test
    fun everyFrameComesOutOnceInOrder() {
        run(9) { 0 }
        run(40, picture = null) { 255 }
        run(0) { 255 }
        // the last network run before the end holds to the end
        run(13) { if (it < 6) 0 else 255 }
        // frames before the first run take it
        val out = ArrayList<Int>()
        val tl = MatteTimeline(4, 4) { i, m -> out += i }
        tl.add(3, flat(255))
        tl.add(5, flat(255))
        tl.finish(8)
        assertEquals((0..8).toList(), out)
    }

    @Test
    fun aRunThatLostThePersonVanishes() {
        // the network loses the person in one run only (and the picture moves all the time)
        val out = run(30, picture = { it * 7 % 256 }) { if (it == 12) 0 else 255 }
        assertEquals(List(31) { 255 }, out)
    }

    @Test
    fun anUnsurePartStaysOutOverAStillPicture() {
        // half the runs say person, half do not, in runs of one to three: over a still picture nothing comes and goes
        val pattern = listOf(0, 255, 255, 0, 0, 255, 0, 255, 255, 255, 0, 0)
        val out = run(120) { pattern[(it / 2) % pattern.size] }
        assertEquals(List(121) { 0 }, out)
        // the same over a still person (the still's cut-out): it stays person while at least half the runs agree
        val kept = run(120, prior = 255) { if ((it / 2) % 4 == 3) 0 else 255 }
        assertEquals(List(121) { 255 }, kept)
    }

    @Test
    fun aPartTheNetworkKeepsSeeingComesInAndGoesOut() {
        // over a still picture the network sees a part from frame 40 to 100: it fades in after a few runs, steadily, and out
        val out = run(160) { if (it in 40..100) 255 else 0 }
        assertEquals(0, out[30])
        assertEquals(255, out[90])
        assertEquals(0, out[150])
        // in and out, no jumping back and forth
        val up = out.subList(30, 90)
        for (i in 1 until up.size) assertTrue("must rise steadily: $up", up[i] >= up[i - 1])
        val down = out.subList(90, 150)
        for (i in 1 until down.size) assertTrue("must fall steadily: $down", down[i] <= down[i - 1])
    }

    @Test
    fun movementIsFollowedAtOnce() {
        // a person steps in at frame 20 (the picture changes there) and leaves at frame 50
        val out = run(70, picture = { if (it in 20 until 50) 200 else 50 }) { if (it in 20 until 50) 255 else 0 }
        assertEquals(0, out[19])
        assertEquals(255, out[20])
        assertEquals(255, out[48])
        assertTrue(out[49] > 200)
        assertEquals(0, out[50])
    }

    @Test
    fun theStillsCutOutIsWhereItStarts() {
        // the network is unsure (60 % person) over a still picture: the still's cut-out decides
        val unsure: (Int) -> Int = { if ((it / 2) % 5 < 3) 255 else 0 }
        assertEquals(List(41) { 255 }, run(40, prior = 255, net = unsure))
        assertEquals(List(41) { 0 }, run(40, prior = 0, net = unsure))
        // but a still's cut-out the network never agrees with goes at once
        val gone = run(40, prior = 255) { 0 }
        assertTrue(gone.all { it == 0 })
    }

    @Test
    fun theEdgeCurveKeepsSolidAndEmpty() {
        assertEquals(0, edgeOf(0))
        assertEquals(255, edgeOf(255))
        // the faint outer rim goes, the rim is pulled in a little
        assertEquals(0, edgeOf(30))
        assertTrue(edgeOf(128) < 128)
        var last = 0
        for (v in 0..255) {
            val e = edgeOf(v)
            assertTrue(e >= last)
            last = e
        }
    }

    @Test
    fun theRimIsPulledInByOnePixel() {
        // a 6 x 3 matte, person on the right half
        val w = 6
        val src = ByteArray(18) { i -> if (i % w >= 3) 255.toByte() else 0 }
        val out = ByteArray(18)
        MatteOps.erode(src, w, 3, out)
        for (y in 0 until 3) assertEquals(listOf(0, 0, 0, 0, 255, 255), (0 until w).map { u(out[y * w + it]) })
    }

    @Test
    fun theNetworkMatteFollowsThePhotoRule() {
        val m = floatArrayOf(0f, 0.05f, 0.08f, 0.52f, 0.96f, 0.97f, 1f)
        val out = ByteArray(m.size)
        val covered = MatteOps.fromNetwork(m, out)
        assertEquals(listOf(0, 0, 0, 128, 255, 255, 255), out.map { u(it) })
        assertEquals(4, covered)
    }

    @Test
    fun lerpLumaAndMoved() {
        val out = ByteArray(3)
        MatteOps.lerp(byteArrayOf(0, 100, 255.toByte()), byteArrayOf(255.toByte(), 100, 0), 0.5f, out)
        assertTrue(abs(u(out[0]) - 128) <= 1 && u(out[1]) == 100 && abs(u(out[2]) - 127) <= 1)
        MatteOps.lerp(byteArrayOf(0, 100, 255.toByte()), byteArrayOf(255.toByte(), 7, 0), 1f, out)
        assertEquals(listOf(255, 7, 0), out.map { u(it) })
        val luma = ByteArray(3)
        MatteOps.luma(intArrayOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFF00FF00.toInt()), luma)
        assertEquals(255, u(luma[0]))
        assertEquals(0, u(luma[1]))
        assertTrue(abs(u(luma[2]) - 150) <= 1)
        // a 4 x 2 picture: the left block changed a lot, the right one a little
        val before = ByteArray(8) { 100 }
        val after = ByteArray(8) { i -> if (i % 4 < 2) 200.toByte() else 110 }
        assertEquals(4, MatteOps.moved(before, after, 4, 2))
        // one changed pixel in a block is texture, not movement
        val one = before.copyOf().also { it[0] = 180.toByte() }
        assertEquals(0, MatteOps.moved(before, one, 4, 2))
    }

    @Test
    fun theShadowBlurSpreadsAndKeepsFlatAreas() {
        val w = 20
        val h = 10
        val src = ByteArray(w * h)
        // a solid block on the left half
        for (y in 0 until h) for (x in 0 until w / 2) src[y * w + x] = 255.toByte()
        val out = ByteArray(w * h)
        MatteOps.blur(src, w, h, 3f, out, IntArray(w * h), IntArray(w * h))
        val row = (0 until w).map { u(out[5 * w + it]) }
        assertEquals(255, row[0])
        assertEquals(0, row[w - 1])
        assertTrue("the edge gets soft: $row", row[w / 2 - 1] in 100..230 && row[w / 2] in 25..155)
        for (x in 1 until w) assertTrue(row[x] <= row[x - 1])
        assertEquals(0, MatteOps.boxRadius(0.2f))
        assertEquals(3, MatteOps.boxRadius(3.5f))
    }

    @Test
    fun aMattePacksSmallAndComesBack() {
        val m = ByteArray(256 * 448) { i -> if ((i % 256) in 80..170) 255.toByte() else 0 }
        val packed = MatteOps.pack(m, Deflater(Deflater.BEST_SPEED), ByteArrayOutputStream())
        assertTrue("packed ${packed.size} bytes", packed.size < m.size / 20)
        val back = ByteArray(m.size)
        assertTrue(MatteOps.unpack(packed, packed.size, Inflater(), back))
        assertArrayEquals(m, back)
        // the wrong size is noticed
        assertTrue(!MatteOps.unpack(packed, packed.size, Inflater(), ByteArray(m.size + 10)))
    }
}
