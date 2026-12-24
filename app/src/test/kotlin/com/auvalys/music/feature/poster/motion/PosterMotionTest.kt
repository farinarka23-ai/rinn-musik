package com.auvalys.music.feature.poster.motion

import com.auvalys.music.feature.poster.CardState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The floating motion: frame 0 is the still, the loop is seamless, the movements stay small, every card gets a sweep. */
class PosterMotionTest {
    private val cards =
        listOf(
            CardState(275f, 540f, 0.86f, -5f, 26f),
            CardState(810f, 455f, 0.86f, 5f, -26f),
            CardState(250f, 1350f, 0.86f, 4f, 28f),
        )

    private fun motion(sec: Int) = PosterMotion(sec * 1000L, cards, 1080, 1920)

    private fun assertSame(a: MotionPose, b: MotionPose, tol: Float) {
        a.cards.zip(b.cards).forEach { (x, y) ->
            assertEquals(x.x, y.x, tol)
            assertEquals(x.y, y.y, tol)
            assertEquals(x.turn, y.turn, tol)
            assertEquals(x.tiltSide, y.tiltSide, tol)
            assertEquals(x.tiltForward, y.tiltForward, tol)
            assertEquals(x.lift, y.lift, tol / 100f)
        }
        assertEquals(a.bgZoom, b.bgZoom, tol / 100f)
        assertEquals(a.bgDx, b.bgDx, tol)
        assertEquals(a.bgDy, b.bgDy, tol)
        assertEquals(a.frontDx, b.frontDx, tol)
        assertEquals(a.frontDy, b.frontDy, tol)
    }

    @Test
    fun theFirstFrameIsTheStillPoster() {
        for (sec in listOf(8, 10, 12, 15)) {
            val p = motion(sec).pose(0.0)
            assertSame(p, MotionPose.rest(cards), 1e-3f)
            p.sweeps.forEach { assertEquals(-1f, it, 0f) }
        }
    }

    @Test
    fun theLastFrameFlowsIntoTheFirst() {
        for (sec in listOf(8, 10, 12, 15)) {
            val m = motion(sec)
            val len = sec * 1000.0
            // one loop later everything is where it started
            assertSame(m.pose(len), m.pose(0.0), 1e-2f)
            assertSame(m.pose(len + 333.0), m.pose(333.0), 1e-2f)
            // the last frame (30 fps) is one small step away from the first
            val last = m.pose(len - 1000.0 / 30)
            val first = m.pose(0.0)
            last.cards.zip(first.cards).forEach { (a, b) ->
                assertTrue("y step ${abs(a.y - b.y)}", abs(a.y - b.y) < 2f)
                assertTrue(abs(a.tiltSide - b.tiltSide) < 1f)
            }
            assertTrue(abs(last.bgDx - first.bgDx) < 1f)
        }
    }

    @Test
    fun theMovementsStayGentle() {
        val m = motion(10)
        var t = 0.0
        while (t < 10_000.0) {
            val p = m.pose(t)
            p.cards.zip(cards).forEach { (now, rest) ->
                assertTrue(abs(now.y - rest.y) <= 13.01f)
                assertTrue(abs(now.x - rest.x) <= 5.01f)
                assertTrue(abs(now.tiltSide - rest.tiltSide) <= 5.51f)
                assertTrue(abs(now.tiltForward - rest.tiltForward) <= 4.01f)
                assertTrue(abs(now.turn - rest.turn) <= 1.41f)
            }
            assertTrue(p.bgZoom in 1f..1.0281f)
            // the pan never shows the edge of the zoomed background
            assertTrue(abs(p.bgDx) <= (p.bgZoom - 1f) * 1080 / 2f + 1e-3f)
            assertTrue(abs(p.bgDy) <= (p.bgZoom - 1f) * 1920 / 2f + 1e-3f)
            t += 37.0
        }
    }

    @Test
    fun cardsMoveEachInTheirOwnWay() {
        val p = motion(10).pose(2_500.0)
        val dys = p.cards.zip(cards).map { (a, b) -> a.y - b.y }
        assertEquals(dys.size, dys.distinct().size)
    }

    @Test
    fun everyCardGetsALightSweepEachLoop() {
        for (sec in listOf(8, 10, 12, 15)) {
            val m = motion(sec)
            val seen = BooleanArray(cards.size)
            var t = 0.0
            while (t < sec * 1000.0) {
                m.pose(t).sweeps.forEachIndexed { i, s -> if (s in 0f..1f) seen[i] = true }
                t += 20.0
            }
            assertTrue(seen.all { it })
        }
    }

    @Test
    fun twinklesStartStillAndLoop() {
        val start = PosterMotion.twinkle(0f, 7, 1f)
        assertEquals(1f, start.alpha, 1e-4f)
        assertEquals(1f, start.scale, 1e-4f)
        assertEquals(0f, start.turn, 1e-3f)
        val a = PosterMotion.twinkle(0.3f, 7, 1f)
        val b = PosterMotion.twinkle(1.3f, 7, 1f)
        assertEquals(a.alpha, b.alpha, 1e-3f)
        assertEquals(a.scale, b.scale, 1e-3f)
        assertTrue(a.alpha in 0.55f..1f)
        assertEquals(Twinkle.STILL, PosterMotion.twinkle(0.4f, 7, 0f))
    }

    @Test
    fun noMotionIsTheStill() {
        assertSame(motion(10).pose(4_321.0, amount = 0f), MotionPose.rest(cards), 1e-4f)
    }

    @Test
    fun aStillBackgroundStaysInPlaceWhileTheCardsMove() {
        val still = PosterMotion(10_000L, cards, 1080, 1920, background = false)
        val moving = motion(10)
        var cardsMoved = 0f
        var frontMoved = 0f
        for (i in 0..300) {
            val t = i * 1000.0 / 30
            val p = still.pose(t)
            // no zoom and no pan: the photo, the video and the cut-out person stay exactly where they are
            assertEquals(1f, p.bgZoom, 0f)
            assertEquals(0f, p.bgDx, 0f)
            assertEquals(0f, p.bgDy, 0f)
            // the cards float exactly as with a moving background
            val q = moving.pose(t)
            p.cards.zip(q.cards).forEach { (a, b) -> assertEquals(b.y, a.y, 1e-4f) }
            cardsMoved = maxOf(cardsMoved, abs(p.cards[0].y - cards[0].y))
            // stickers and texts keep only their own small sway (no depth shift against a still background)
            assertTrue(abs(p.frontDx) <= 3.01f && abs(p.frontDy) <= 2.51f)
            frontMoved = maxOf(frontMoved, abs(p.frontDx))
        }
        assertTrue(cardsMoved > 5f)
        assertTrue(frontMoved > 1f)
        // the stills are the same
        assertSame(still.pose(0.0), MotionPose.rest(cards), 1e-3f)
        assertTrue(PosterMotion.backgroundMoves(com.auvalys.music.feature.poster.PosterDoc(), hasPhoto = true))
        val off = com.auvalys.music.feature.poster.PosterDoc().let { it.copy(photo = it.photo.copy(moves = false)) }
        assertTrue(!PosterMotion.backgroundMoves(off, hasPhoto = true))
        // the studio backdrop (no photo or video) always breathes
        assertTrue(PosterMotion.backgroundMoves(off, hasPhoto = false))
    }
}
