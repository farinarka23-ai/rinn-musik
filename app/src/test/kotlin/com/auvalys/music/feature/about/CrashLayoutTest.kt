package com.auvalys.music.feature.about

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one layout rule of the crash screen: when the two buttons stand side by side instead of stacked. */
class CrashLayoutTest {
    @Test
    fun `a phone held upright stacks the buttons`() {
        assertFalse(CrashLayout.buttonsSideBySide(360, 640))
        assertFalse(CrashLayout.buttonsSideBySide(411, 891))
    }

    @Test
    fun `a phone held sideways puts the buttons side by side`() {
        assertTrue(CrashLayout.buttonsSideBySide(800, 360))
        assertTrue(CrashLayout.buttonsSideBySide(891, 411))
    }

    @Test
    fun `tablets keep the buttons stacked in both directions`() {
        assertFalse(CrashLayout.buttonsSideBySide(800, 1280))
        assertFalse(CrashLayout.buttonsSideBySide(1280, 800))
    }

    @Test
    fun `the limits are 480 dp wide and 520 dp high`() {
        assertTrue(CrashLayout.buttonsSideBySide(480, 519))
        assertFalse(CrashLayout.buttonsSideBySide(479, 400))
        assertFalse(CrashLayout.buttonsSideBySide(480, 520))
    }

    @Test
    fun `a narrow window never splits the bar even when it is short`() {
        // split-screen on a phone: 360 dp wide would give each button about 140 dp, too little for "Bagikan laporan"
        assertFalse(CrashLayout.buttonsSideBySide(360, 300))
    }
}
