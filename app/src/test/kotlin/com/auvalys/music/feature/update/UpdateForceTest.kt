package com.auvalys.music.feature.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A forced update lasts 30 days and ends after two failed attempts (security audit SEC-09). */
class UpdateForceTest {
    private val day = 24L * 3_600_000L
    private val now = 1_800_000_000_000L

    private fun manifest(code: Long = 549, min: Long = 549) = UpdateManifest(code, "5.0.0-beta.$code", 60_000_000L, "a".repeat(64), "", min, now, "https://srv.auvalys.id/v1/update/apk/com.auvalys.music.preview/$code")

    @Test
    fun theWindowIsThirtyDaysFromTheFirstTimeItWasSeen() {
        assertEquals(30 * day, UpdateRules.FORCE_WINDOW_MS)
        assertTrue("never recorded yet = seen now", UpdateRules.forcedWindowOpen(0L, now))
        assertTrue("seen just now", UpdateRules.forcedWindowOpen(now, now))
        assertTrue("29 days", UpdateRules.forcedWindowOpen(now - 29 * day, now))
        assertTrue("one millisecond before the end", UpdateRules.forcedWindowOpen(now - 30 * day + 1, now))
        assertFalse("30 days", UpdateRules.forcedWindowOpen(now - 30 * day, now))
        assertFalse("a year", UpdateRules.forcedWindowOpen(now - 365 * day, now))
    }

    @Test
    fun aClockThatWentBackNeverLocksTheApp() {
        assertFalse("seen in the future", UpdateRules.forcedWindowOpen(now + day, now))
    }

    @Test
    fun theAlertIsForcedOnlyInsideTheWindowAndBeforeTwoFailures() {
        val m = manifest(code = 549, min = 549)
        assertTrue("fresh", UpdateRules.forcedNow(m, 548, now, now, 0))
        assertTrue("one failed attempt", UpdateRules.forcedNow(m, 548, now - 5 * day, now, 1))
        assertFalse("two failed attempts", UpdateRules.forcedNow(m, 548, now - 5 * day, now, 2))
        assertFalse("window over", UpdateRules.forcedNow(m, 548, now - 31 * day, now, 0))
        assertFalse("both", UpdateRules.forcedNow(m, 548, now - 31 * day, now, 5))
    }

    @Test
    fun anUpdateThatIsNotForcedByTheManifestStaysOptional() {
        assertFalse("min 0", UpdateRules.forcedNow(manifest(min = 0), 548, now, now, 0))
        assertFalse("installed is min", UpdateRules.forcedNow(manifest(code = 549, min = 548), 548, now, now, 0))
        assertFalse("nothing newer", UpdateRules.forcedNow(manifest(code = 548, min = 600), 548, now, now, 0))
    }

    @Test
    fun theFailureCountOnlyTakesAForcedAlertDown() {
        assertTrue(UpdateRules.stillForced(true, 0))
        assertTrue(UpdateRules.stillForced(true, 1))
        assertFalse(UpdateRules.stillForced(true, 2))
        assertFalse(UpdateRules.stillForced(true, 7))
        assertFalse("an optional alert never becomes forced", UpdateRules.stillForced(false, 0))
    }
}
