package com.auvalys.music.feature.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

/** The math of "Atur foto" (DENGAR-BERSAMA-2.md 3.1): limits, clamps, zooming around a point and the crop square. */
class AvatarCropBoxTest {
    // a 4:3 photo and a phone screenshot after AvatarCrop.workSize, and two small pictures
    private val land = AvatarCropBox(1365, 1024, 1000f)
    private val port = AvatarCropBox(1024, 2276, 990f)
    private val small = AvatarCropBox(300, 200, 1000f)
    private val tiny = AvatarCropBox(100, 80, 1000f)

    /** A one-finger drag by ([dx], [dy]) in [steps] moves. */
    private fun AvatarCropBox.drag(f: CropFrame, dx: Float, dy: Float, steps: Int = 10): CropFrame {
        var g = f
        repeat(steps) { g = gesture(g, 1f, dx / steps, dy / steps, 500f, 500f) }
        return g
    }

    /** The picture point under the screen point ([sx], [sy]). */
    private fun under(f: CropFrame, sx: Float, sy: Float) = Pair((sx - f.x) / f.scale, (sy - f.y) / f.scale)

    @Test
    fun limits() {
        assertEquals("the short side fills the circle", 1000f / 1024, land.minScale, 1e-6f)
        assertEquals("about 4x", 4 * land.minScale, land.maxScale, 1e-5f)
        assertEquals(990f / 1024, port.minScale, 1e-6f)
        assertEquals(4 * port.minScale, port.maxScale, 1e-5f)
        // a small picture: never fewer than 128 px across the circle
        assertEquals(5f, small.minScale, 1e-6f)
        assertEquals(1000f / 128, small.maxScale, 1e-5f)
        assertEquals(128, small.crop(small.settle(CropFrame(100f, -40000f, -40000f))).side)
        // a tiny one cannot be zoomed at all
        assertEquals(tiny.minScale, tiny.maxScale, 0f)
        assertEquals(tiny.minScale, tiny.doubleTap(tiny.initial(), 500f, 500f).scale, 0f)
    }

    @Test
    fun startsCentredAtTheSmallestScale() {
        for (box in listOf(land, port, small, tiny)) {
            val f = box.initial()
            assertTrue("${box.width} x ${box.height}", box.covers(f))
            assertEquals(box.minScale, f.scale, 0f)
            val c = box.crop(f)
            val (left, top, side) = AvatarCrop.square(box.width, box.height)
            assertEquals(side, c.side)
            assertTrue("${box.width} x ${box.height}: $c", abs(c.left - left) <= 1 && abs(c.top - top) <= 1)
            assertEquals("already at rest", f, box.settle(f))
        }
        // landscape: room to move sideways only; portrait: up and down only
        assertTrue(land.initial().x < 0f && land.initial().y == 0f)
        assertTrue(port.initial().x == 0f && port.initial().y < 0f)
    }

    @Test
    fun aDragPastTheEdgeIsResistedAndSettlesBack() {
        val f0 = land.initial()
        val right = land.drag(f0, 500f, 0f)
        assertTrue("follows the finger, with resistance past the edge", right.x > 0f && right.x < f0.x + 500f)
        assertFalse(land.covers(right))
        val rested = land.settle(right)
        assertTrue(land.covers(rested))
        assertEquals("the left edge on the circle", 0f, rested.x, 1e-4f)
        assertEquals(0, land.crop(rested).left)
        val left = land.settle(land.drag(f0, -3000f, 0f))
        assertEquals("the right edge on the circle", 1000f - 1365 * land.minScale, left.x, 1e-3f)
        assertEquals(1365 - 1024, land.crop(left).left)
        // no room up or down at the smallest scale
        val down = land.drag(f0, 0f, 300f)
        assertTrue(down.y > 0f && down.y < 300f)
        assertEquals(0f, land.settle(down).y, 0f)
        // a portrait picture moves up and down
        val top = port.settle(port.drag(port.initial(), 120f, 4000f))
        assertTrue(port.covers(top))
        assertEquals(0f, top.x, 0f)
        assertEquals(0, port.crop(top).top)
        val bottom = port.settle(port.drag(port.initial(), 0f, -4000f))
        assertEquals(2276 - 1024, port.crop(bottom).top)
        // inside the limits a drag follows the finger exactly
        val inside = port.drag(port.initial(), 0f, -100f)
        assertEquals(port.initial().y - 100f, inside.y, 1e-3f)
        assertEquals(inside, port.settle(inside))
    }

    @Test
    fun aPinchZoomsAroundTheFingers() {
        val f0 = land.initial()
        val before = under(f0, 300f, 400f)
        val f1 = land.gesture(f0, 2f, 0f, 0f, 300f, 400f)
        assertEquals(2 * land.minScale, f1.scale, 1e-5f)
        val after = under(f1, 300f, 400f)
        assertEquals(before.first, after.first, 1e-3f)
        assertEquals(before.second, after.second, 1e-3f)
        assertTrue(land.covers(f1))
        assertEquals("in the limits: nothing to settle", f1, land.settle(f1, 300f, 400f))
        // the fingers move while they pinch: the point first under them follows them
        val f2 = port.gesture(port.initial(), 1.5f, 40f, -60f, 540f, 340f)
        val was = under(port.initial(), 500f, 400f)
        val now = under(f2, 540f, 340f)
        assertEquals(was.first, now.first, 1e-3f)
        assertEquals(was.second, now.second, 1e-3f)
    }

    @Test
    fun pinchingPastTheLimitsSpringsBack() {
        // smaller than the circle: resisted, then back to the smallest scale
        val out = land.gesture(land.initial(), 0.5f, 0f, 0f, 500f, 500f)
        assertTrue("resisted: ${out.scale}", out.scale < land.minScale && out.scale > 0.5f * land.minScale)
        assertFalse(land.covers(out))
        val back = land.settle(out, 500f, 500f)
        assertEquals(land.minScale, back.scale, 1e-6f)
        assertTrue(land.covers(back))
        // larger than the largest: resisted, then back to it around the fingers
        var f = land.initial()
        repeat(3) { f = land.gesture(f, 2f, 0f, 0f, 700f, 200f) }
        assertTrue("resisted: ${f.scale}", f.scale > land.maxScale && f.scale < 2 * land.maxScale)
        val rest = land.settle(f, 700f, 200f)
        assertEquals(land.maxScale, rest.scale, 1e-5f)
        assertTrue(land.covers(rest))
        assertEquals("1024 / 4", 256, land.crop(rest).side)
        // a pinch far past the limits still has hard bounds
        var wild = port.initial()
        repeat(40) { wild = port.gesture(wild, 3f, 0f, 0f, 0f, 0f) }
        assertTrue(wild.scale <= port.maxScale * 1.6f + 1e-4f)
        repeat(80) { wild = port.gesture(wild, 0.2f, 0f, 0f, 0f, 0f) }
        assertTrue(wild.scale >= port.minScale * 0.6f - 1e-4f)
        assertTrue(port.covers(port.settle(wild)))
    }

    @Test
    fun aDoubleTapGoesToTwiceAndBack() {
        val f0 = land.initial()
        val before = under(f0, 250f, 500f)
        val zoomed = land.doubleTap(f0, 250f, 500f)
        assertEquals(2 * land.minScale, zoomed.scale, 1e-5f)
        val after = under(zoomed, 250f, 500f)
        assertEquals("zoomed at the tap", before.first, after.first, 1e-3f)
        assertEquals(before.second, after.second, 1e-3f)
        assertTrue(land.covers(zoomed))
        val back = land.doubleTap(zoomed, 250f, 500f)
        assertEquals(land.minScale, back.scale, 1e-6f)
        assertTrue(land.covers(back))
        // a tap near a corner: zoomed there, still covering
        val corner = port.doubleTap(port.initial(), -300f, 1200f)
        assertTrue(port.covers(corner))
        // the small picture reaches only its largest scale
        assertEquals(small.maxScale, small.doubleTap(small.initial(), 500f, 500f).scale, 1e-5f)
    }

    @Test
    fun theCircleBecomesASquareOfThePicture() {
        val s = 2 * land.minScale
        assertEquals(CropSquare(256, 154, 512), land.crop(CropFrame(s, -500f, -300f)))
        // a frame off the picture is still cut inside it
        assertEquals(CropSquare(0, 0, 1024), land.crop(CropFrame(land.minScale, 50f, -900f)))
        val c = port.crop(CropFrame(port.maxScale, -3000f, -6000f))
        assertTrue(c.left >= 0 && c.top >= 0 && c.left + c.side <= port.width && c.top + c.side <= port.height)
        assertEquals(256, c.side)
    }

    @Test
    fun softMoves() {
        assertEquals("inside: in full", -40f, AvatarCropBox.soft(-50f, 10f, -100f, 0f), 1e-6f)
        assertEquals("from inside to past the edge", 2f, AvatarCropBox.soft(-5f, 10f, -100f, 0f), 1e-6f)
        assertEquals("past the edge", 24f, AvatarCropBox.soft(20f, 10f, -100f, 0f), 1e-6f)
        assertEquals("back towards the range: in full", 10f, AvatarCropBox.soft(20f, -10f, -100f, 0f), 1e-6f)
        assertEquals(-104f, AvatarCropBox.soft(-100f, -10f, -100f, 0f), 1e-6f)
        assertEquals(7f, AvatarCropBox.soft(7f, 0f, -100f, 0f), 0f)
    }

    @Test
    fun framesBetweenTwoRestingFramesCoverToo() {
        val a = land.initial()
        val b = land.doubleTap(a, 900f, 50f)
        val c = land.settle(land.drag(b, -2000f, -2000f))
        for ((x, y) in listOf(a to b, b to c, a to c)) {
            for (t in listOf(0f, 0.1f, 0.25f, 0.5f, 0.75f, 0.9f, 1f)) assertTrue("$t", land.covers(AvatarCropBox.lerp(x, y, t)))
        }
    }

    @Test
    fun anyGestureSettlesToACoveredCircle() {
        val rnd = Random(7)
        for (box in listOf(land, port, small, tiny, AvatarCropBox(4000, 1000, 720f), AvatarCropBox(1024, 1024, 1080f))) {
            var f = box.initial()
            repeat(600) { i ->
                f = box.gesture(f, 0.7f + rnd.nextFloat() * 0.7f, rnd.nextFloat() * 300f - 150f, rnd.nextFloat() * 300f - 150f, rnd.nextFloat() * 1400f - 200f, rnd.nextFloat() * 1400f - 200f)
                assertTrue(f.scale.isFinite() && f.x.isFinite() && f.y.isFinite())
                if (i % 7 == 0) {
                    f = box.settle(f, rnd.nextFloat() * 1000f, rnd.nextFloat() * 1000f)
                    assertTrue("${box.width} x ${box.height} step $i: $f", box.covers(f))
                    val c = box.crop(f)
                    val short = minOf(box.width, box.height)
                    assertTrue("$c", c.left >= 0 && c.top >= 0 && c.left + c.side <= box.width && c.top + c.side <= box.height)
                    assertTrue("$c", c.side <= short && c.side >= minOf(128, short) - 1)
                }
                if (i % 11 == 0) {
                    f = box.doubleTap(f, rnd.nextFloat() * 1000f, rnd.nextFloat() * 1000f)
                    assertTrue(box.covers(f))
                }
            }
        }
    }
}
