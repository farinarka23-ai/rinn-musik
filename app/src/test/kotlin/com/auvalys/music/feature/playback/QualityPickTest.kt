package com.auvalys.music.feature.playback

import com.auvalys.engine.model.AudioFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Kualitas di Wi-Fi / data seluler / unduhan" (FEATURES 14.15): which of YouTube's streams each choice takes. */
class QualityPickTest {
    @Test
    fun everyNetworkStartsAtTheBestQuality() {
        assertEquals(StreamQuality.HIGH, PlaybackPrefs.QualityWifi.default)
        assertEquals(StreamQuality.HIGH, PlaybackPrefs.QualityMobile.default)
        assertEquals(StreamQuality.HIGH, PlaybackPrefs.QualityDownload.default)
    }

    private fun f(itag: Int, opus: Boolean, kbps: Int) =
        AudioFormat(itag, if (opus) "audio/webm; codecs=\"opus\"" else "audio/mp4; codecs=\"mp4a.40.2\"", kbps * 1000, "u$itag", null, 48_000, 2, null)

    // YouTube's usual set: three Opus streams and one AAC stream
    private val usual = listOf(f(251, true, 160), f(250, true, 70), f(249, true, 50), f(140, false, 128))

    @Test
    fun usualSet() {
        assertEquals(251, QualityPick.pick(usual, StreamQuality.HIGH)?.itag)
        assertEquals(250, QualityPick.pick(usual, StreamQuality.MEDIUM)?.itag)
        assertEquals(249, QualityPick.pick(usual, StreamQuality.LOW)?.itag)
    }

    @Test
    fun aacOnlyClient() {
        val aac = listOf(f(140, false, 128), f(139, false, 48))
        assertEquals(140, QualityPick.pick(aac, StreamQuality.HIGH)?.itag)
        assertEquals(139, QualityPick.pick(aac, StreamQuality.MEDIUM)?.itag)
        assertEquals(139, QualityPick.pick(aac, StreamQuality.LOW)?.itag)
    }

    @Test
    fun mediumWithoutAMiddleStream() {
        // nothing at or under 110 kbps but the smallest: the smallest
        assertEquals(249, QualityPick.pick(listOf(f(251, true, 160), f(249, true, 50)), StreamQuality.MEDIUM)?.itag)
        // only a big stream: that one
        assertEquals(251, QualityPick.pick(listOf(f(251, true, 160)), StreamQuality.MEDIUM)?.itag)
    }

    @Test
    fun empty() {
        assertNull(QualityPick.pick(emptyList(), StreamQuality.HIGH))
    }

    @Test
    fun effectiveQuality() {
        val h = StreamQuality.HIGH
        val m = StreamQuality.MEDIUM
        assertEquals(h, QualityPick.effective(h, m, dataSaver = false, saverMobileOnly = true, metered = false))
        assertEquals(m, QualityPick.effective(h, m, dataSaver = false, saverMobileOnly = true, metered = true))
        // data saver only on mobile data: Wi-Fi keeps its choice
        assertEquals(h, QualityPick.effective(h, m, dataSaver = true, saverMobileOnly = true, metered = false))
        assertEquals(StreamQuality.LOW, QualityPick.effective(h, m, dataSaver = true, saverMobileOnly = true, metered = true))
        // data saver everywhere
        assertEquals(StreamQuality.LOW, QualityPick.effective(h, m, dataSaver = true, saverMobileOnly = false, metered = false))
    }

    @Test
    fun oldSettingMoves() {
        assertNull(QualityMigration.mapOld(null))
        assertNull(QualityMigration.mapOld("AUTO"))
        assertNull(QualityMigration.mapOld("SOMETHING_ELSE"))
        assertEquals(Triple(StreamQuality.HIGH, StreamQuality.HIGH, StreamQuality.HIGH), QualityMigration.mapOld("HIGH"))
        assertEquals(Triple(StreamQuality.LOW, StreamQuality.LOW, StreamQuality.LOW), QualityMigration.mapOld("LOW"))
    }
}
