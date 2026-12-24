package com.auvalys.music.feature.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The decisions of the updater that need no Android. */
class UpdateRulesTest {
    // the quiet check on opening the app --------------------------------------------------------------------------------

    @Test
    fun theCheckOnOpeningRunsEveryTimeUnlessItJustRan() {
        assertTrue("first opening", UpdateRules.autoCheckDue(0L, 1_000L))
        assertFalse("turning the phone 10 s later", UpdateRules.autoCheckDue(100_000L, 110_000L))
        assertFalse("just under the gap", UpdateRules.autoCheckDue(100_000L, 100_000L + UpdateRules.AUTO_CHECK_GAP_MS - 1))
        assertTrue("a minute later", UpdateRules.autoCheckDue(100_000L, 100_000L + UpdateRules.AUTO_CHECK_GAP_MS))
        assertTrue("the clock went back", UpdateRules.autoCheckDue(500_000L, 100_000L))
    }

    // version codes ----------------------------------------------------------------------------------------------------

    /** The comparison of the old web check: the name without its "-beta.N" suffix, part by part. */
    private fun oldCompare(a: String, b: String): Int {
        val pa = a.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = pa.getOrElse(i) { 0 }.compareTo(pb.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    @Test
    fun theOldBetaSuffixBugIsGone() {
        // the old check saw beta 49 and beta 48 as the same version, so no beta was ever offered
        assertEquals("old check: equal", 0, oldCompare("5.0.0-beta.49", "5.0.0-beta.48"))
        // by code (500 + beta) the newer beta is newer
        assertTrue(UpdateRules.isNewer(549, 548))
        assertFalse(UpdateRules.isNewer(548, 549))
    }

    @Test
    fun onlyAHigherCodeIsAnUpdate() {
        assertTrue(UpdateRules.isNewer(549, 548))
        assertFalse("same code", UpdateRules.isNewer(548, 548))
        assertFalse("older code is never offered", UpdateRules.isNewer(547, 548))
        assertTrue("a release above the betas", UpdateRules.isNewer(600, 599))
    }

    @Test
    fun aForcedUpdateNeedsMinAboveTheInstalledCode() {
        assertFalse("min 0 = optional for everyone", UpdateRules.isForced(manifest(code = 549, min = 0), 548))
        assertFalse("installed is exactly min", UpdateRules.isForced(manifest(code = 549, min = 548), 548))
        assertTrue("installed below min", UpdateRules.isForced(manifest(code = 549, min = 549), 548))
        assertTrue("far below", UpdateRules.isForced(manifest(code = 549, min = 540), 520))
        assertFalse("above min: may skip", UpdateRules.isForced(manifest(code = 549, min = 540), 545))
    }

    @Test
    fun nothingIsForcedWhenThereIsNothingNewer() {
        assertFalse(UpdateRules.isForced(manifest(code = 549, min = 600), 549))
        assertFalse(UpdateRules.isForced(manifest(code = 549, min = 600), 560))
    }

    // notification once --------------------------------------------------------------------------------------------------

    @Test
    fun theNotificationComesOncePerNewCode() {
        fun due(code: Long, installed: Long = 548, last: Long = 0, on: Boolean = true, allowed: Boolean = true, visible: Boolean = false) =
            UpdateRules.shouldNotify(code, installed, last, on, allowed, visible)
        assertTrue("first time", due(549))
        assertFalse("same code again", due(549, last = 549))
        assertTrue("a newer code after that", due(550, last = 549))
        assertFalse("older than what was announced", due(549, last = 550))
        assertFalse("not newer than installed", due(548))
        assertFalse("setting off", due(549, on = false))
        assertFalse("notifications not allowed", due(549, allowed = false))
        assertFalse("the app is open: its alert tells the user", due(549, visible = true))
    }

    @Test
    fun theRememberedCodeNeverGoesDown() {
        assertEquals(549L, UpdateRules.notifiedAfter(0, 549))
        assertEquals(549L, UpdateRules.notifiedAfter(549, 548))
        assertEquals(550L, UpdateRules.notifiedAfter(549, 550))
    }

    // resume --------------------------------------------------------------------------------------------------------------

    @Test
    fun aPartialFileDecidesTheStart() {
        assertEquals(ResumePlan.Fresh, UpdateRules.resumePlan(0, 1000))
        assertEquals(ResumePlan.Resume(400), UpdateRules.resumePlan(400, 1000))
        assertEquals(ResumePlan.Complete, UpdateRules.resumePlan(1000, 1000))
        assertEquals("a bigger file is damaged", ResumePlan.Fresh, UpdateRules.resumePlan(1001, 1000))
        assertEquals("unknown total", ResumePlan.Fresh, UpdateRules.resumePlan(400, 0))
    }

    @Test
    fun theRangeHeaderAsksForTheRest() {
        assertEquals("bytes=0-", UpdateRules.rangeHeader(0))
        assertEquals("bytes=1048576-", UpdateRules.rangeHeader(1_048_576))
    }

    @Test
    fun contentRangeIsReadStrictly() {
        val r = UpdateRules.contentRange("bytes 400-999/1000")!!
        assertEquals(400L, r.start)
        assertEquals(999L, r.end)
        assertEquals(1000L, r.total)
        assertNull(UpdateRules.contentRange("bytes 400-999/*")!!.total)
        assertNull(UpdateRules.contentRange(null))
        assertNull(UpdateRules.contentRange(""))
        assertNull(UpdateRules.contentRange("items 1-2/3"))
        assertNull(UpdateRules.contentRange("bytes 9-3/10"))
        assertNull(UpdateRules.contentRange("bytes */1000"))
    }

    @Test
    fun theBusyWaitFollowsRetryAfterWithinReason() {
        assertEquals("the server's 30", 30L, UpdateRules.retryAfterSeconds("30"))
        assertEquals(7L, UpdateRules.retryAfterSeconds(" 7 "))
        assertEquals("no header", 30L, UpdateRules.retryAfterSeconds(null))
        assertEquals("a date, not seconds", 30L, UpdateRules.retryAfterSeconds("Wed, 21 Oct 2026 07:28:00 GMT"))
        assertEquals("garbage", 30L, UpdateRules.retryAfterSeconds("soon"))
        assertEquals("at least a second", 1L, UpdateRules.retryAfterSeconds("0"))
        assertEquals("negative", 1L, UpdateRules.retryAfterSeconds("-5"))
        assertEquals("never longer than two minutes", 120L, UpdateRules.retryAfterSeconds("3600"))
    }

    @Test
    fun aRangeAnswerMustContinueTheFile() {
        fun fits(h: String?, offset: Long = 400, total: Long = 1000) = UpdateRules.rangeFits(UpdateRules.contentRange(h), offset, total)
        assertTrue(fits("bytes 400-999/1000"))
        assertTrue("total unknown", fits("bytes 400-999/*"))
        assertFalse("starts elsewhere", fits("bytes 0-999/1000"))
        assertFalse("another total", fits("bytes 400-999/2000"))
        assertFalse("stops early", fits("bytes 400-899/1000"))
        assertFalse("no header", fits(null))
    }

    // progress ------------------------------------------------------------------------------------------------------------

    @Test
    fun progressMathsStaysInRange() {
        assertEquals(0f, UpdateRules.fraction(0, 1000), 0f)
        assertEquals(0.5f, UpdateRules.fraction(500, 1000), 0.0001f)
        assertEquals(1f, UpdateRules.fraction(1000, 1000), 0f)
        assertEquals("more than the total", 1f, UpdateRules.fraction(2000, 1000), 0f)
        assertEquals("negative", 0f, UpdateRules.fraction(-5, 1000), 0f)
        assertEquals("unknown total", 0f, UpdateRules.fraction(500, 0), 0f)
        assertEquals(50, UpdateRules.percent(500, 1000))
        assertEquals(99, UpdateRules.percent(999, 1000))
        assertEquals(100, UpdateRules.percent(1000, 1000))
        assertEquals(0, UpdateRules.percent(1, 100_000))
    }

    @Test
    fun sizesAreShownInMegabytesWithOneDecimal() {
        val id = Locale("in", "ID")
        assertEquals("62,1", UpdateRules.megabytes(62_107_932, id))
        assertEquals("62.1", UpdateRules.megabytes(62_107_932, Locale.US))
        assertEquals("0,0", UpdateRules.megabytes(0, id))
        assertEquals("0,0", UpdateRules.megabytes(-5, id))
        assertEquals("12,4", UpdateRules.megabytes(12_400_000, id))
    }

    @Test
    fun progressIsReportedNoMoreThanEveryQuarterSecondAndAlwaysAtTheEnd() {
        assertFalse("nothing new", UpdateRules.shouldReport(100, 0, 100, 1000, 1_000))
        assertFalse("too soon", UpdateRules.shouldReport(100, 0, 200, 1000, 100))
        assertTrue("long enough", UpdateRules.shouldReport(100, 0, 200, 1000, 250))
        assertTrue("the end is always reported", UpdateRules.shouldReport(900, 0, 1000, 1000, 10))
        assertFalse("the end only once", UpdateRules.shouldReport(1000, 0, 1000, 1000, 10_000))
    }

    @Test
    fun roomIsNeededForTheRestPlusAMargin() {
        assertEquals(1000L + UpdateRules.SPACE_MARGIN, UpdateRules.spaceNeeded(1000, 0))
        assertEquals(600L + UpdateRules.SPACE_MARGIN, UpdateRules.spaceNeeded(1000, 400))
        assertEquals(UpdateRules.SPACE_MARGIN, UpdateRules.spaceNeeded(1000, 1000))
    }

    // housekeeping ---------------------------------------------------------------------------------------------------------

    @Test
    fun housekeepingDeletesTheUsedApkAndStaleFiles() {
        val day = 24 * 3_600_000L
        val now = 100 * day
        val files =
            listOf(
                CacheEntry("Auvalys-548.apk", now - 1 * day), // installed: used
                CacheEntry("Auvalys-549.apk", now - 1 * day), // newer, fresh: kept for a retry
                CacheEntry("Auvalys-550.apk", now - 4 * day), // newer but untouched for 4 days
                CacheEntry("Auvalys-549.apk.part", now - 1 * day), // partial, fresh: kept for resuming
                CacheEntry("Auvalys-551.apk.part", now - 3 * day - 1), // partial, older than 3 days
                CacheEntry("Auvalys-540.apk.part", now - 1 * day), // partial of an old version
                CacheEntry("notes.txt", now - 50 * day), // not ours
                CacheEntry("Auvalys-abc.apk", now - 50 * day), // not a code
            )
        val gone = UpdateRules.staleFiles(files, now, installedCode = 548).toSet()
        assertEquals(setOf("Auvalys-548.apk", "Auvalys-550.apk", "Auvalys-551.apk.part", "Auvalys-540.apk.part"), gone)
    }

    @Test
    fun housekeepingKeepsEverythingFreshAndAhead() {
        val now = 10L * 24 * 3_600_000
        val files = listOf(CacheEntry("Auvalys-549.apk", now), CacheEntry("Auvalys-549.apk.part", now - 1000))
        assertTrue(UpdateRules.staleFiles(files, now, 548).isEmpty())
        assertTrue(UpdateRules.staleFiles(emptyList(), now, 548).isEmpty())
    }

    @Test
    fun theFileNamesFollowTheCode() {
        assertEquals("Auvalys-549.apk", UpdateRules.apkName(549))
        assertEquals("Auvalys-549.apk.part", UpdateRules.partName(549))
        // the names the downloader writes are the names the housekeeping knows
        assertEquals(listOf(UpdateRules.apkName(5)), UpdateRules.staleFiles(listOf(CacheEntry(UpdateRules.apkName(5), 0)), 1_000_000_000_000L, 5))
        assertEquals(listOf(UpdateRules.partName(5)), UpdateRules.staleFiles(listOf(CacheEntry(UpdateRules.partName(5), 0)), 1_000_000_000_000L, 5))
    }
}
