package com.auvalys.music.ui.player

import com.auvalys.music.ui.theme.GlassRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * A finger on the mini player: only a touch that is about to move the sheet may drop the lens of the bars (4.12.1).
 * The owner's recording of 30 Nov 2026 showed both capsules going flat for 1.7 s after every tap on play or pause.
 */
class SheetTouchTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var sheet: PlayerSheetState

    @Before
    fun setUp() {
        GlassRuntime.transitioning = false
        sheet = PlayerSheetState(scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
        GlassRuntime.transitioning = false
    }

    /** True when the lens was dropped at any moment during the next [ms] milliseconds. */
    private fun everDropped(ms: Long): Boolean {
        val end = System.nanoTime() + ms * 1_000_000L
        while (System.nanoTime() < end) {
            if (GlassRuntime.transitioning) return true
            Thread.sleep(2)
        }
        return GlassRuntime.transitioning
    }

    private fun waitUntil(ms: Long, test: () -> Boolean): Boolean {
        val end = System.nanoTime() + ms * 1_000_000L
        while (System.nanoTime() < end) {
            if (test()) return true
            Thread.sleep(5)
        }
        return test()
    }

    @Test
    fun aTouchOnAButtonBelongsToTheButton() {
        assertFalse("the play button took the finger-down", SheetTouch.belongsToCapsule(downConsumed = true))
        assertTrue("nothing took it: the capsule's own surface", SheetTouch.belongsToCapsule(downConsumed = false))
    }

    @Test
    fun aSwipeGivesTheLensBackButADragKeepsTheSheet() {
        assertTrue("horizontal swipe (axis 1)", SheetTouch.givesBackPrepare(prepared = true, axis = 1))
        assertTrue("no gesture (ended or cancelled)", SheetTouch.givesBackPrepare(prepared = true, axis = 0))
        assertFalse("vertical drag (axis 2) moves the sheet", SheetTouch.givesBackPrepare(prepared = true, axis = 2))
        assertFalse("nothing was prepared (a button's touch)", SheetTouch.givesBackPrepare(prepared = false, axis = 1))
    }

    @Test
    fun theArmDelayIsShorterThanAnyFallback() {
        assertTrue(SheetTouch.LENS_ARM_MS in 20L..120L)
        assertTrue(SheetTouch.LENS_ARM_MS < SheetTouch.PREPARE_MS)
    }

    @Test
    fun aSwipeThatCancelsRightAwayNeverDropsTheLens() {
        sheet.prepare()
        sheet.cancelPrepare()
        assertFalse("the lens must stay on for a swipe", everDropped(SheetTouch.LENS_ARM_MS + 250))
        assertFalse(sheet.prepared)
    }

    @Test
    fun aFingerThatRestsDropsTheLensAndACancelBringsItBack() {
        sheet.prepare()
        assertTrue(sheet.prepared)
        assertTrue("dropped once the finger rested", waitUntil(SheetTouch.LENS_ARM_MS + 500) { GlassRuntime.transitioning })
        sheet.cancelPrepare()
        assertTrue("back 200 ms after the cancel", waitUntil(SheetTouch.SETTLE_MS + 500) { !GlassRuntime.transitioning })
        assertFalse(sheet.prepared)
    }

    @Test
    fun aTouchThatOpensNothingIsGivenBackByItself() {
        sheet.prepare()
        assertTrue(waitUntil(SheetTouch.LENS_ARM_MS + 500) { GlassRuntime.transitioning })
        assertTrue("released after the fallback", waitUntil(SheetTouch.PREPARE_MS + SheetTouch.SETTLE_MS + 1_000) { !GlassRuntime.transitioning && !sheet.prepared })
    }

    @Test
    fun aDragDropsTheLensAtOnce() {
        sheet.dragBy(40f)
        assertTrue("the sheet moves: the lens is down in the same call", GlassRuntime.transitioning)
        assertEquals(true, GlassRuntime.transitioning)
    }
}
