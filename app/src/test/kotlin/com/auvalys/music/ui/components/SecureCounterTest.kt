package com.auvalys.music.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The window stays secure while any secure screen is on show (security audit SEC-15). */
class SecureCounterTest {
    @Test
    fun theFlagIsSetByTheFirstScreenAndClearedByTheLast() {
        val c = SecureCounter()
        assertTrue("first screen sets it", c.enter())
        assertTrue("last screen clears it", c.leave())
    }

    @Test
    fun overlappingScreensKeepTheFlagUntilTheLastOneGoes() {
        val c = SecureCounter()
        assertTrue(c.enter())
        assertFalse("the second one does not set it again", c.enter())
        assertFalse("the first one leaving does not clear it", c.leave())
        assertTrue("the last one leaving clears it", c.leave())
        // and it can start again
        assertTrue(c.enter())
        assertTrue(c.leave())
    }

    @Test
    fun aLeaveWithoutAnEnterNeverGoesBelowZero() {
        val c = SecureCounter()
        assertTrue(c.leave())
        assertTrue(c.enter())
        assertFalse(c.enter())
        assertFalse(c.leave())
        assertTrue(c.leave())
    }
}
