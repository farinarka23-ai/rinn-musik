package com.auvalys.music.feature.performance

import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.feature.canvas.CanvasPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The performance mode's rules: Otomatis per phone, the fixed levels, Kustom, the old switches, Tes HP. */
class PerfRulesTest {
    private fun phone(sdk: Int = 34, lowRam: Boolean = false, heap: Int = 256, ramMb: Long = 3_700, cores: Int = 8, hz: Float = 90f, perfClass: Int = 0) =
        DeviceProfile(sdk, lowRam, heap, ramMb, cores, hz, perfClass)

    private val goPhone = phone(sdk = 30, lowRam = true, heap = 96, ramMb = 1_900, cores = 4, hz = 60f)
    private val twoGb = phone(sdk = 33, heap = 192, ramMb = 1_850, hz = 60f)
    private val threeGb = phone(sdk = 34, heap = 256, ramMb = 2_850)
    private val oldAndroid = phone(sdk = 28, ramMb = 3_700)
    private val smallHeap = phone(sdk = 34, heap = 112, ramMb = 3_800)
    private val midA13 = phone(sdk = 33, ramMb = 3_700)
    private val midA12 = phone(sdk = 31, ramMb = 5_600)
    private val midHeap160 = phone(sdk = 34, heap = 160, ramMb = 3_700)
    private val android11 = phone(sdk = 30, ramMb = 3_800)
    private val budget8 = phone(sdk = 34, ramMb = 7_600, hz = 90f)
    private val flagship = phone(sdk = 35, heap = 512, ramMb = 11_500, hz = 120f, perfClass = 34)
    private val mid60Hz = phone(sdk = 34, ramMb = 3_700, hz = 60f)

    // ---- Otomatis ----

    @Test
    fun otomatisPicksHematForWeakPhones() {
        for (d in listOf(goPhone, twoGb, threeGb, oldAndroid, smallHeap)) assertEquals("$d", PerfLevel.SAVER, PerfRules.autoLevel(d, powerSave = false))
    }

    @Test
    fun otomatisPicksSeimbangForMidPhones() {
        for (d in listOf(midA13, midA12, midHeap160, android11, mid60Hz)) assertEquals("$d", PerfLevel.BALANCED, PerfRules.autoLevel(d, powerSave = false))
    }

    @Test
    fun otomatisPicksMaksimalOnlyForStrongPhonesOnAndroid13() {
        assertEquals(PerfLevel.MAX, PerfRules.autoLevel(flagship, powerSave = false))
        assertEquals(PerfLevel.MAX, PerfRules.autoLevel(budget8, powerSave = false))
        // the same memory on Android 12, or a 60 Hz screen without a declared performance class, stays Seimbang
        assertEquals(PerfLevel.BALANCED, PerfRules.autoLevel(budget8.copy(sdk = 32), powerSave = false))
        assertEquals(PerfLevel.BALANCED, PerfRules.autoLevel(budget8.copy(maxRefreshHz = 60f), powerSave = false))
        assertEquals(PerfLevel.MAX, PerfRules.autoLevel(budget8.copy(maxRefreshHz = 60f, mediaPerfClass = 33), powerSave = false))
    }

    @Test
    fun batterySaverMakesOtomatisHemat() {
        assertEquals(PerfLevel.SAVER, PerfRules.autoLevel(flagship, powerSave = true))
        assertEquals(PerfChoices.AllOff, PerfRules.effective(PerfLevel.AUTO, PerfChoices.AllOn, flagship, powerSave = true))
        // a level picked by hand is not changed by battery saver (the effects' own guards still apply)
        assertEquals(PerfRules.choicesFor(PerfLevel.MAX, flagship), PerfRules.effective(PerfLevel.MAX, PerfChoices.AllOff, flagship, powerSave = true))
    }

    @Test
    fun shownLevelIsOtomatisPickOrTheLevelItself() {
        assertEquals(PerfLevel.SAVER, PerfRules.shownLevel(PerfLevel.AUTO, goPhone, false))
        assertEquals(PerfLevel.CUSTOM, PerfRules.shownLevel(PerfLevel.CUSTOM, goPhone, false))
        assertEquals(PerfLevel.MAX, PerfRules.shownLevel(PerfLevel.MAX, goPhone, false))
    }

    // ---- fixed levels ----

    @Test
    fun hematTurnsEverythingOff() {
        assertEquals(PerfChoices.AllOff, PerfRules.choicesFor(PerfLevel.SAVER, flagship))
        assertEquals(0, PerfRules.choicesFor(PerfLevel.SAVER, flagship).onCount)
    }

    @Test
    fun seimbangKeepsTodaysRulesOnAMidPhone() {
        assertEquals(PerfChoices.AllOn, PerfRules.choicesFor(PerfLevel.BALANCED, midA13))
        // Android 12 and a heap under 192 MB started with frost before: still no blur and no lens
        val a12 = PerfRules.choicesFor(PerfLevel.BALANCED, midA12)
        assertFalse(a12.glassBlur)
        assertFalse(a12.glassLens)
        assertTrue(a12.lyricBlur)
        assertTrue(a12.animatedCovers)
        assertFalse(PerfRules.choicesFor(PerfLevel.BALANCED, midHeap160).glassBlur)
        // under 3 GB: no animated covers, 720p share videos (the old weak-phone rule)
        val weak = PerfRules.choicesFor(PerfLevel.BALANCED, threeGb)
        assertFalse(weak.animatedCovers)
        assertFalse(weak.video1080)
        assertTrue(weak.smoothMotion)
    }

    @Test
    fun maksimalTurnsOnWhatTheAndroidVersionAllows() {
        assertEquals(PerfChoices.AllOn, PerfRules.choicesFor(PerfLevel.MAX, flagship))
        val a12 = PerfRules.choicesFor(PerfLevel.MAX, midA12)
        assertTrue(a12.glassBlur)
        assertFalse(a12.glassLens)
        val a11 = PerfRules.choicesFor(PerfLevel.MAX, android11)
        assertFalse(a11.glassBlur)
        assertFalse(a11.lyricBlur)
        assertTrue(a11.animatedCovers)
        assertTrue(PerfRules.choicesFor(PerfLevel.MAX, threeGb).video1080)
    }

    @Test
    fun aSixtyHertzScreenHasNoHighRefresh() {
        assertFalse(PerfRules.choicesFor(PerfLevel.MAX, mid60Hz).highRefresh)
        assertFalse(PerfRules.effective(PerfLevel.CUSTOM, PerfChoices.AllOn, mid60Hz, false).highRefresh)
    }

    @Test
    fun theLensNeedsLowRamOffAndAndroid13() {
        assertFalse(PerfRules.choicesFor(PerfLevel.MAX, goPhone.copy(sdk = 34)).glassLens)
        assertTrue(PerfRules.choicesFor(PerfLevel.MAX, goPhone.copy(sdk = 34)).glassBlur)
    }

    // ---- Kustom ----

    @Test
    fun kustomUsesItsOwnSwitches() {
        val mine = PerfChoices.AllOff.copy(animatedCovers = true, smoothMotion = true, video1080 = true)
        assertEquals(mine, PerfRules.effective(PerfLevel.CUSTOM, mine, flagship, powerSave = false))
        // battery saver does not override Kustom either
        assertEquals(mine, PerfRules.effective(PerfLevel.CUSTOM, mine, flagship, powerSave = true))
    }

    @Test
    fun kustomIsLimitedToWhatThePhoneCanDo() {
        val lensWithoutBlur = PerfChoices.AllOn.copy(glassBlur = false)
        assertFalse(PerfRules.effective(PerfLevel.CUSTOM, lensWithoutBlur, flagship, false).glassLens)
        val onA11 = PerfRules.effective(PerfLevel.CUSTOM, PerfChoices.AllOn, android11, false)
        assertFalse(onA11.glassBlur)
        assertFalse(onA11.glassLens)
        assertFalse(onA11.lyricBlur)
        assertTrue(onA11.fullImages)
    }

    // ---- the old switches ----

    @Test
    fun nothingStoredMeansNothingToCarryOver() {
        assertNull(PerfRules.migrate(OldSwitches(null, null, null, null), midA13))
    }

    @Test
    fun storedDefaultsStayOtomatis() {
        // the blur written at first start by the old rule, the others at their defaults
        assertNull(PerfRules.migrate(OldSwitches(true, true, true, true), midA13))
        assertNull(PerfRules.migrate(OldSwitches(false, null, null, null), midA12))
        assertNull(PerfRules.migrate(OldSwitches(true, true, true, true), threeGb))
    }

    @Test
    fun aSwitchTurnedOffStaysOff() {
        val lens = assertKustom(PerfRules.migrate(OldSwitches(true, false, null, null), midA13))
        assertFalse(lens.glassLens)
        assertTrue(lens.glassBlur)
        assertTrue(lens.animatedCovers)
        assertTrue(lens.highRefresh)

        val covers = assertKustom(PerfRules.migrate(OldSwitches(null, null, false, null), flagship))
        assertFalse(covers.animatedCovers)
        assertEquals(PerfChoices.AllOn.copy(animatedCovers = false), covers)

        val refresh = assertKustom(PerfRules.migrate(OldSwitches(null, null, null, false), midA13))
        assertFalse(refresh.highRefresh)
        assertTrue(refresh.smoothMotion)

        // the blur off where the old rule had written on was the user's
        val blur = assertKustom(PerfRules.migrate(OldSwitches(false, true, true, true), midA13))
        assertFalse(blur.glassBlur)
        assertFalse(PerfRules.limit(blur, midA13).glassLens)
    }

    @Test
    fun aBlurTurnedOnWhereTheOldRuleSaidOffStaysOn() {
        val a12 = assertKustom(PerfRules.migrate(OldSwitches(true, null, null, null), midA12))
        assertTrue(a12.glassBlur)
        // Android 12 has no lens
        assertFalse(PerfRules.limit(a12, midA12).glassLens)
        val heap160 = assertKustom(PerfRules.migrate(OldSwitches(true, null, null, null), midHeap160))
        assertTrue(heap160.glassBlur)
        assertTrue(PerfRules.limit(heap160, midHeap160).glassLens)
    }

    @Test
    fun anOffThatOtomatisGivesAnywayIsNotKustom() {
        // Hemat has no animated covers and 60 Hz already
        assertNull(PerfRules.migrate(OldSwitches(null, null, false, false), threeGb))
        // a 60 Hz screen has nothing to turn off
        assertNull(PerfRules.migrate(OldSwitches(null, null, null, false), mid60Hz))
    }

    @Test
    fun kustomKeepsTheRestOfOtomatisChoices() {
        val weak = assertKustom(PerfRules.migrate(OldSwitches(true, null, null, null), threeGb.copy(sdk = 31)))
        // Hemat's switches, with the user's blur
        assertEquals(PerfChoices.AllOff.copy(glassBlur = true, glassLens = true), weak)
        assertTrue(PerfRules.limit(weak, threeGb.copy(sdk = 31)).glassBlur)
    }

    @Test
    fun theOldKeysAreTheOnesThePagesUsed() {
        assertEquals(listOf(LookPrefs.GlassBlur.name, LookPrefs.GlassLens.name, CanvasPrefs.Enabled.name, LookPrefs.HighRefreshRate.name), PerfPrefs.oldKeys)
    }

    @Test
    fun kustomHasOneStoredSwitchPerChoice() {
        assertEquals(PerfChoices.COUNT, PerfPrefs.custom.size)
        assertEquals(PerfChoices.COUNT, PerfChoices.AllOn.toList().size)
        assertEquals(PerfPrefs.custom.size, PerfPrefs.custom.map { it.name }.toSet().size)
        assertTrue(PerfPrefs.custom.all { it.name.startsWith("perf_custom_") && it.default })
    }

    private fun assertKustom(c: PerfChoices?): PerfChoices {
        assertNotNull(c)
        return c!!
    }

    // ---- Tes HP ----

    private fun frames(n: Int, ms: Float) = List(n) { (ms * 1_000_000).toLong() }

    private val budget60 = 16_666_667L

    @Test
    fun frameStatsCountDroppedFrames() {
        val deltas = frames(97, 16.7f) + frames(3, 33.4f)
        val s = FrameStats.of(deltas, emptyList(), budget60)
        assertEquals(100, s.frames)
        assertEquals(0.03f, s.slowShare, 0.0001f)
        assertEquals(16.7f, s.p50Ms, 0.05f)
        assertEquals(16.7f, s.p90Ms, 0.05f)
        assertEquals(58.1f, s.fps, 0.3f)
        // the frames' own work wins over the intervals for the percentiles
        val work = frames(85, 6f) + frames(15, 14f)
        val w = FrameStats.of(deltas, work, budget60)
        assertEquals(6f, w.p50Ms, 0.01f)
        assertEquals(14f, w.p90Ms, 0.01f)
        assertEquals(0.03f, w.slowShare, 0.0001f)
    }

    private val smooth = FrameStats.of(frames(160, 16.7f), frames(160, 7f), budget60)
    private val janky = FrameStats.of(frames(100, 16.7f) + frames(60, 50f), frames(160, 30f), budget60)
    private val moderate = FrameStats.of(frames(140, 16.7f) + frames(16, 33.4f), frames(156, 17.5f), budget60)

    @Test
    fun tesHpKeepsWeakPhonesOnHemat() {
        assertEquals(PerfLevel.SAVER, PerfRules.recommend(goPhone, smooth))
        assertEquals(PerfLevel.SAVER, PerfRules.recommend(threeGb, smooth))
    }

    @Test
    fun tesHpSaysHematWhenFramesAreLate() {
        assertEquals(PerfLevel.SAVER, PerfRules.recommend(flagship, janky))
        assertEquals(PerfLevel.SAVER, PerfRules.recommend(midA13, janky))
        // a tenth late with heavy frames is Hemat too
        val someLateAndHeavy = FrameStats.of(frames(140, 16.7f) + frames(20, 33.4f), frames(160, 28f), budget60)
        assertEquals(PerfLevel.SAVER, PerfRules.recommend(flagship, someLateAndHeavy))
    }

    @Test
    fun longFrameWorkWithoutDroppedFramesIsNotHemat() {
        // pipelined frames: every frame on time although each one's work is longer than one budget
        val pipelined = FrameStats.of(frames(170, 16.7f), frames(170, 40f), budget60)
        assertEquals(0f, pipelined.slowShare, 0f)
        assertEquals(PerfLevel.BALANCED, PerfRules.recommend(flagship, pipelined))
        val alittleOver = FrameStats.of(frames(170, 16.7f), frames(170, 25f), budget60)
        assertEquals(PerfLevel.MAX, PerfRules.recommend(flagship, alittleOver))
    }

    @Test
    fun tesHpSaysMaksimalOnlyWithRoomAndSmoothFrames() {
        assertEquals(PerfLevel.MAX, PerfRules.recommend(flagship, smooth))
        assertEquals(PerfLevel.MAX, PerfRules.recommend(midA12, smooth))
        // 4 GB: smooth, but Seimbang
        assertEquals(PerfLevel.BALANCED, PerfRules.recommend(midA13, smooth))
        // some late frames: Seimbang
        assertEquals(PerfLevel.BALANCED, PerfRules.recommend(flagship, moderate))
    }

    @Test
    fun aTooShortTestFallsBackToThePhone() {
        val short = FrameStats.of(frames(10, 50f), emptyList(), budget60)
        assertEquals(PerfLevel.MAX, PerfRules.recommend(flagship, short))
        assertEquals(PerfLevel.BALANCED, PerfRules.recommend(midA13, short))
    }
}
