package com.auvalys.music.ui.player.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The queue sheet's motion: relaxed opening, firmer closing, release rules, the rubber band and the rows' entrance. */
class QueueMotionTest {
    private val travel = 2000f
    private val fling = 1400f
    private val rubber = 55f

    @Test
    fun openingGlidesInAboutHalfASecondWithoutAVisibleBounce() {
        // within 0.2 % (4 px of a 2000 px sheet): settled to the eye
        val (t, over) = QueueMotion.settle(QueueMotion.OPEN_DAMPING, QueueMotion.OPEN_STIFFNESS, tolerance = 0.002f)
        assertTrue("opening settles (0.2 %) in 0.42-0.6 s, was $t", t in 0.42f..0.60f)
        // 0.25 % of a 2000 px sheet = 5 px: not visible as a bounce
        assertTrue("opening overshoot under 0.25 %, was $over", over < 0.0025f)
    }

    @Test
    fun closingIsFirmerThanOpeningAndNeverOvershoots() {
        val (close, over) = QueueMotion.settle(QueueMotion.CLOSE_DAMPING, QueueMotion.CLOSE_STIFFNESS)
        val (open, _) = QueueMotion.settle(QueueMotion.OPEN_DAMPING, QueueMotion.OPEN_STIFFNESS)
        assertTrue("closing settles in 0.28-0.38 s, was $close", close in 0.28f..0.38f)
        assertTrue("closing is quicker than opening ($close vs $open)", close < open)
        assertTrue("closing has no overshoot, was $over", over < 0.0001f)
    }

    @Test
    fun aFlingIsCarriedIntoTheCloseAndEndsSooner() {
        val (still, _) = QueueMotion.settle(QueueMotion.CLOSE_DAMPING, QueueMotion.CLOSE_STIFFNESS)
        // a fling of 1.5 sheet heights per second (as the close spring sees it: towards its target)
        val (flung, _) = QueueMotion.settle(QueueMotion.CLOSE_DAMPING, QueueMotion.CLOSE_STIFFNESS, velocity = 1.5f)
        assertTrue("a fling ends sooner ($flung vs $still)", flung < still)
    }

    @Test
    fun theSettleAfterADragIsBetweenOpenAndClose() {
        val (settle, over) = QueueMotion.settle(QueueMotion.SETTLE_DAMPING, QueueMotion.SETTLE_STIFFNESS)
        val (open, _) = QueueMotion.settle(QueueMotion.OPEN_DAMPING, QueueMotion.OPEN_STIFFNESS)
        assertTrue("settle ($settle) is quicker than a fresh opening ($open)", settle < open)
        assertTrue("settle has no visible bounce, was $over", over < 0.0025f)
    }

    @Test
    fun releaseFollowsAFlingElseTheSheetsPlace() {
        assertEquals("a fling up opens", 1f, QueueMotion.releaseTarget(0.2f, fling, fling), 0f)
        assertEquals("a fling down closes even almost open", 0f, QueueMotion.releaseTarget(0.95f, -fling, fling), 0f)
        assertEquals("slow, pulled down a little: back open", 1f, QueueMotion.releaseTarget(0.7f, -300f, fling), 0f)
        assertEquals("slow, pulled down past 40 %: closes", 0f, QueueMotion.releaseTarget(0.55f, 300f, fling), 0f)
        assertEquals("exactly at the line stays open", 1f, QueueMotion.releaseTarget(QueueMotion.CLOSE_BELOW, 0f, fling), 0f)
    }

    @Test
    fun theFingersSpeedIsCarriedInSheetHeightsAndLimited() {
        assertEquals("1000 px/s on a 2000 px sheet", 0.5f, QueueMotion.carriedVelocity(1000f, travel), 1e-6f)
        assertEquals("limited up", QueueMotion.MAX_VELOCITY, QueueMotion.carriedVelocity(1e6f, travel), 0f)
        assertEquals("limited down", -QueueMotion.MAX_VELOCITY, QueueMotion.carriedVelocity(-1e6f, travel), 0f)
    }

    @Test
    fun theSheetFollowsTheFingerAndResistsPastTheTop() {
        assertEquals("1:1 inside", 0.6f, QueueMotion.dragged(0.5f, 200f, travel, rubber), 1e-5f)
        assertEquals("never below closed", 0f, QueueMotion.dragged(0.1f, -1000f, travel, rubber), 0f)
        // a long pull past the top: resisted, never further than the rubber band
        var p = 1f
        repeat(200) { p = QueueMotion.dragged(p, 20f, travel, rubber) }
        val max = 1f + rubber / travel
        assertTrue("stays within the rubber band ($p <= $max)", p <= max + 1e-6f)
        val first = QueueMotion.dragged(1f, 20f, travel, rubber) - 1f
        assertTrue("past the top a 20 px step moves less than 20 px (${first * travel})", first * travel < 20f)
        // crossing the top: the part inside is 1:1, the rest is resisted
        val crossed = QueueMotion.dragged(0.99f, 40f, travel, rubber)
        assertTrue("crossing the top goes past 1 but less than 1:1 ($crossed)", crossed > 1f && crossed < 0.99f + 40f / travel)
        // pulling back down from the band is not resisted
        assertEquals("down from the band 1:1", 1f + 10f / travel - 30f / travel, QueueMotion.dragged(1f + 10f / travel, -30f, travel, rubber), 1e-5f)
    }

    @Test
    fun thePlayerBehindFollowsTheSheet() {
        assertEquals(0f, QueueMotion.depth(-0.2f), 0f)
        assertEquals(1f, QueueMotion.depth(1.02f), 0f)
        assertEquals("dim at open, light", QueueMotion.DIM_LIGHT, QueueMotion.dim(1f, dark = false), 0f)
        assertEquals("dim at open, dark", QueueMotion.DIM_DARK, QueueMotion.dim(1f, dark = true), 0f)
        assertEquals("no dim when closed", 0f, QueueMotion.dim(0f, dark = true), 0f)
        assertEquals("closed = one sheet height down", travel, QueueMotion.sheetOffset(0f, travel), 0f)
        assertEquals("open = in place", 0f, QueueMotion.sheetOffset(1f, travel), 0f)
        assertTrue("pulled up = above its place", QueueMotion.sheetOffset(1.01f, travel) < 0f)
    }

    @Test
    fun rowsComeInOneAfterTheOther() {
        val d = QueueMotion.ENTRANCE_DELAY_MS
        val s = QueueMotion.ENTRANCE_STAGGER_MS
        assertEquals("nothing before the delay", 0f, QueueMotion.entrance(0, d), 0f)
        assertEquals("the second row waits one step", 0f, QueueMotion.entrance(1, d + s), 0f)
        assertTrue("the first row is on its way when the second starts", QueueMotion.entrance(0, d + s) > 0f)
        for (rank in 0 until 12) {
            assertEquals("rank $rank is in at the end", 1f, QueueMotion.entrance(rank, QueueMotion.ENTRANCE_DONE_MS), 1e-6f)
            var last = -1f
            var t = 0f
            while (t <= QueueMotion.ENTRANCE_DONE_MS) {
                val e = QueueMotion.entrance(rank, t)
                assertTrue("rank $rank never goes back ($e < $last at $t)", e >= last)
                last = e
                t += 5f
            }
        }
        assertEquals("rows past the eighth come with the eighth", QueueMotion.entrance(7, 300f), QueueMotion.entrance(20, 300f), 0f)
        assertEquals("rows above the first on screen do not wait", QueueMotion.entrance(0, 200f), QueueMotion.entrance(-3, 200f), 0f)
        assertTrue("the whole entrance takes about half a second", QueueMotion.ENTRANCE_DONE_MS in 450f..560f)
    }
}
