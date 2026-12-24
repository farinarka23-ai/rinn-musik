package com.auvalys.music.feature.account.auvalys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the automatic backup runs (AKUN-AUVALYS.md section 3, "When"). */
class CloudScheduleTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L
    private val hour = 60 * min

    private fun input(
        signedIn: Boolean = true,
        allowed: Boolean = true,
        online: Boolean = true,
        dirty: Boolean = true,
        first: Long = now - 2 * min,
        last: Long = now - 2 * min,
        upload: Long = now - 24 * hour,
        failed: Long = 0L,
        quiet: Long = 0L,
        background: Boolean = false,
        manual: Boolean = false,
    ) = CloudSchedule.Input(now, signedIn, allowed, online, dirty, first, last, upload, failed, quiet, background, manual)

    @Test
    fun aChangeWaitsTenQuietMinutes() {
        assertEquals("ten minutes after the last change", CloudSchedule.Decision.Wait(now + 8 * min), CloudSchedule.decide(input()))
        assertEquals("quiet long enough", CloudSchedule.Decision.Run, CloudSchedule.decide(input(first = now - 11 * min, last = now - 10 * min)))
    }

    @Test
    fun steadyChangesWaitAtMostHalfAnHour() {
        assertEquals("30 minutes after the first change", CloudSchedule.Decision.Run, CloudSchedule.decide(input(first = now - 30 * min, last = now - 1 * min)))
        assertEquals("not yet", CloudSchedule.Decision.Wait(now + 5 * min), CloudSchedule.decide(input(first = now - 25 * min, last = now - 1 * min)))
    }

    @Test
    fun goingToTheBackgroundRunsAtOnce() {
        assertEquals("background", CloudSchedule.Decision.Run, CloudSchedule.decide(input(last = now, background = true)))
    }

    @Test
    fun atMostOnceInTwoHours() {
        assertEquals("one hour after the last upload", CloudSchedule.Decision.Wait(now + hour), CloudSchedule.decide(input(upload = now - hour, background = true)))
        assertEquals("manual ignores it", CloudSchedule.Decision.Run, CloudSchedule.decide(input(upload = now - hour, manual = true)))
    }

    @Test
    fun failuresAndTheServerSlowItDown() {
        assertEquals("after a failure", CloudSchedule.Decision.Wait(now + 20 * min), CloudSchedule.decide(input(failed = now - 10 * min, background = true)))
        assertEquals("Retry-After", CloudSchedule.Decision.Wait(now + 2 * hour), CloudSchedule.decide(input(quiet = now + 2 * hour, background = true)))
    }

    @Test
    fun nothingRunsWithoutAReason() {
        assertEquals("signed out", CloudSchedule.Decision.Idle, CloudSchedule.decide(input(signedIn = false, manual = true)))
        assertEquals("nothing changed", CloudSchedule.Decision.Idle, CloudSchedule.decide(input(dirty = false, background = true)))
        assertEquals("offline", CloudSchedule.Decision.Idle, CloudSchedule.decide(input(online = false, background = true)))
        assertEquals("the restore choice is open", CloudSchedule.Decision.Idle, CloudSchedule.decide(input(allowed = false, background = true)))
        assertEquals("manual while the choice is open", CloudSchedule.Decision.Run, CloudSchedule.decide(input(allowed = false, manual = true)))
    }

    @Test
    fun aChangeWorthABackup() {
        val base = CloudMarks("l1", "p1", "s1", "x1", 100)
        assertTrue("never backed up", CloudSchedule.worth(null, base))
        assertFalse("same", CloudSchedule.worth(base, base.copy()))
        assertTrue("a like", CloudSchedule.worth(base, base.copy(library = "l2")))
        assertTrue("a playlist", CloudSchedule.worth(base, base.copy(playlists = "p2")))
        assertTrue("a saved album", CloudSchedule.worth(base, base.copy(saved = "s2")))
        assertTrue("a setting", CloudSchedule.worth(base, base.copy(settings = "x2")))
        assertFalse("19 new plays", CloudSchedule.worth(base, base.copy(plays = 119)))
        assertTrue("20 new plays", CloudSchedule.worth(base, base.copy(plays = 120)))
        assertTrue("history cleared", CloudSchedule.worth(base, base.copy(plays = 10)))
    }

    @Test
    fun theSettingsMarkIgnoresSecretsAndOrder() {
        val a = CloudSchedule.settingsMark(linkedMapOf("theme" to "dark", "crossfade" to 4, "langs" to setOf("id", "en")))
        val b = CloudSchedule.settingsMark(linkedMapOf("langs" to setOf("en", "id"), "crossfade" to 4, "theme" to "dark"))
        assertEquals("order does not matter", a, b)
        val c = CloudSchedule.settingsMark(linkedMapOf("theme" to "dark", "crossfade" to 4, "langs" to setOf("id", "en"), "youtube_cookie" to "SAPISID=x", "account_name" to "Rizal"))
        assertEquals("secrets do not count", a, c)
        val d = CloudSchedule.settingsMark(linkedMapOf("theme" to "dark", "crossfade" to 4, "langs" to setOf("id", "en"), "local_last_scan_at" to 99L, "perf_test_fps" to 58))
        assertEquals("this phone's own state does not count", a, d)
        assertNotEquals("a real change counts", a, CloudSchedule.settingsMark(linkedMapOf("theme" to "light", "crossfade" to 4, "langs" to setOf("id", "en"))))
    }
}
