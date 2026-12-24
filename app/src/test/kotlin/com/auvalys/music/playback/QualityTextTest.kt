package com.auvalys.music.playback

import com.auvalys.music.feature.playback.QualityPick
import com.auvalys.music.feature.playback.StreamQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The full player's quality label and its sheet (FEATURES 14.3): names, numbers, honesty rules. */
class QualityTextTest {
    private fun q(
        codec: String,
        source: QualitySource = QualitySource.YOUTUBE,
        bitrate: Int? = null,
        sampleRate: Int? = null,
        bitDepth: Int? = null,
        best: Boolean? = null,
        setting: QualitySetting? = null,
        fromCache: Boolean = false,
    ) = NowQuality(
        mediaId = "id",
        source = source,
        codec = codec,
        bitrate = bitrate,
        bitrateKind = bitrate?.let { BitrateKind.AVERAGE },
        sampleRate = sampleRate,
        bitDepth = bitDepth,
        compression = QualityText.compressionFor(source, codec),
        best = best,
        setting = setting,
        fromCache = fromCache,
    )

    @Test
    fun codecNamesFromTheDecoder() {
        assertEquals("Opus", QualityText.codecName("audio/opus", "opus"))
        assertEquals("AAC", QualityText.codecName("audio/mp4a-latm", "mp4a.40.2"))
        assertEquals("HE-AAC", QualityText.codecName("audio/mp4a-latm", "mp4a.40.5"))
        assertEquals("HE-AAC", QualityText.codecName("audio/mp4a-latm", "mp4a.40.29"))
        assertEquals("AAC", QualityText.codecName("audio/mp4a-latm", null))
        assertEquals("MP3", QualityText.codecName("audio/mpeg"))
        assertEquals("FLAC", QualityText.codecName("audio/flac"))
        assertEquals("ALAC", QualityText.codecName("audio/alac"))
        assertEquals("WAV", QualityText.codecName("audio/raw"))
        assertEquals("Vorbis", QualityText.codecName("audio/vorbis"))
        assertNull(QualityText.codecName(null))
        assertNull(QualityText.codecName(""))
        assertNull(QualityText.codecName("video/avc"))
    }

    @Test
    fun codecNamesFromYouTubeMimeTypes() {
        assertEquals("Opus", QualityText.codecName("audio/webm; codecs=\"opus\"", QualityText.codecsOf("audio/webm; codecs=\"opus\"")))
        assertEquals("AAC", QualityText.codecName("audio/mp4; codecs=\"mp4a.40.2\"", QualityText.codecsOf("audio/mp4; codecs=\"mp4a.40.2\"")))
        assertEquals("HE-AAC", QualityText.codecName("audio/mp4; codecs=\"mp4a.40.5\"", QualityText.codecsOf("audio/mp4; codecs=\"mp4a.40.5\"")))
        assertEquals("opus", QualityText.codecsOf("audio/webm; codecs=\"opus\""))
        assertNull(QualityText.codecsOf("audio/mpeg"))
    }

    @Test
    fun containers() {
        assertEquals("WebM", QualityText.containerName("audio/webm; codecs=\"opus\""))
        assertEquals("M4A", QualityText.containerName("audio/mp4; codecs=\"mp4a.40.2\""))
        assertNull(QualityText.containerName("audio/flac"))
        assertNull(QualityText.containerName(null))
    }

    @Test
    fun aStoredStreamCountsOnlyForTheCodecThatReallyPlays() {
        assertTrue(QualityText.sameCodec("Opus", "audio/webm; codecs=\"opus\""))
        assertTrue(QualityText.sameCodec("AAC", "audio/mp4; codecs=\"mp4a.40.2\""))
        assertTrue(QualityText.sameCodec("AAC", "audio/mp4; codecs=\"mp4a.40.5\""))
        assertTrue(QualityText.sameCodec("HE-AAC", "audio/mp4; codecs=\"mp4a.40.2\""))
        assertFalse(QualityText.sameCodec("Opus", "audio/mp4; codecs=\"mp4a.40.2\""))
        assertFalse(QualityText.sameCodec(null, "audio/webm; codecs=\"opus\""))
        assertFalse(QualityText.sameCodec("Opus", null))
    }

    @Test
    fun onlyAFileOnThePhoneCanBeLossless() {
        assertEquals(Compression.LOSSLESS, QualityText.compressionFor(QualitySource.PHONE, "FLAC"))
        assertEquals(Compression.LOSSLESS, QualityText.compressionFor(QualitySource.PHONE, "ALAC"))
        assertEquals(Compression.NONE, QualityText.compressionFor(QualitySource.PHONE, "WAV"))
        assertEquals(Compression.LOSSY, QualityText.compressionFor(QualitySource.PHONE, "MP3"))
        assertEquals(Compression.LOSSY, QualityText.compressionFor(QualitySource.PHONE, "Opus"))
        // YouTube sends lossy audio only, and a download is a copy of a YouTube stream
        assertEquals(Compression.LOSSY, QualityText.compressionFor(QualitySource.YOUTUBE, "FLAC"))
        assertEquals(Compression.LOSSY, QualityText.compressionFor(QualitySource.DOWNLOAD, "FLAC"))
        assertEquals(Compression.LOSSY, QualityText.compressionFor(QualitySource.YOUTUBE, "Opus"))
    }

    @Test
    fun sourceMapping() {
        assertEquals(QualitySource.PHONE, QualityText.source(phoneFile = true, downloaded = false))
        assertEquals(QualitySource.PHONE, QualityText.source(phoneFile = true, downloaded = true))
        assertEquals(QualitySource.DOWNLOAD, QualityText.source(phoneFile = false, downloaded = true))
        assertEquals(QualitySource.YOUTUBE, QualityText.source(phoneFile = false, downloaded = false))
    }

    @Test
    fun averageBitrateFromSizeAndLength() {
        // 3,000,000 bytes over 3 minutes = 133,333 bits per second
        assertEquals(133_333, QualityText.averageBitrate(3_000_000L, 180_000L))
        assertNull(QualityText.averageBitrate(null, 180_000L))
        assertNull(QualityText.averageBitrate(3_000_000L, null))
        assertNull(QualityText.averageBitrate(0L, 180_000L))
        assertNull(QualityText.averageBitrate(3_000_000L, 500L))
        // not believable (a length far too short for the size)
        assertNull(QualityText.averageBitrate(900_000_000L, 2_000L))
    }

    @Test
    fun whichBitrateIsShownAndHowItIsKnown() {
        assertEquals(131_000 to BitrateKind.AVERAGE, QualityText.pickBitrate(131_000, 128_000, 160_000, lossless = false))
        assertEquals(128_000 to BitrateKind.HEADER, QualityText.pickBitrate(null, 128_000, 160_000, lossless = false))
        assertEquals(160_000 to BitrateKind.DECLARED, QualityText.pickBitrate(null, null, 160_000, lossless = false))
        assertEquals(160_000 to BitrateKind.DECLARED, QualityText.pickBitrate(0, -1, 160_000, lossless = false))
        assertNull(QualityText.pickBitrate(null, null, null, lossless = false))
        // a lossy phone file: its header first (tags and cover pictures make the file larger than its sound)
        assertEquals(320_000 to BitrateKind.HEADER, QualityText.pickBitrate(343_000, 320_000, null, lossless = false, preferHeader = true))
        assertEquals(343_000 to BitrateKind.AVERAGE, QualityText.pickBitrate(343_000, null, null, lossless = false, preferHeader = true))
        // a lossless file's header value is the decoded PCM rate: never shown
        assertEquals(2_400_000 to BitrateKind.AVERAGE, QualityText.pickBitrate(2_400_000, 4_608_000, null, lossless = true, preferHeader = true))
        assertNull(QualityText.pickBitrate(null, 4_608_000, null, lossless = true))
    }

    @Test
    fun numbers() {
        assertEquals(135, QualityText.kbps(135_499))
        assertEquals(136, QualityText.kbps(135_500))
        assertEquals("48", QualityText.khz(48_000))
        assertEquals("96", QualityText.khz(96_000))
        assertEquals("44.1", QualityText.khz(44_100))
        assertEquals("44,1", QualityText.khz(44_100, ','))
        assertEquals("88.2", QualityText.khz(88_200))
        assertEquals("22.05", QualityText.khz(22_050))
        assertEquals("11.025", QualityText.khz(11_025))
    }

    @Test
    fun labels() {
        assertEquals("Opus · 135 kbps", QualityText.label(q("Opus", bitrate = 135_200, sampleRate = 48_000)))
        assertEquals("AAC · 128 kbps", QualityText.label(q("AAC", bitrate = 128_000)))
        assertEquals("MP3 · 320 kbps", QualityText.label(q("MP3", QualitySource.PHONE, bitrate = 320_000, sampleRate = 44_100)))
        assertEquals("FLAC · 24-bit/96 kHz", QualityText.label(q("FLAC", QualitySource.PHONE, bitrate = 2_400_000, sampleRate = 96_000, bitDepth = 24)))
        assertEquals("FLAC · 16-bit/44,1 kHz", QualityText.label(q("FLAC", QualitySource.PHONE, sampleRate = 44_100, bitDepth = 16), ','))
        assertEquals("FLAC · 44.1 kHz", QualityText.label(q("FLAC", QualitySource.PHONE, sampleRate = 44_100)))
        assertEquals("WAV · 16-bit/48 kHz", QualityText.label(q("WAV", QualitySource.PHONE, sampleRate = 48_000, bitDepth = 16)))
        assertEquals("FLAC", QualityText.label(q("FLAC", QualitySource.PHONE)))
        // a lossy codec never shows a bit depth, and without a bit rate only its name
        assertEquals("Opus", QualityText.label(q("Opus", sampleRate = 48_000, bitDepth = 16)))
        assertNull(QualityText.label(null))
        assertNull(QualityText.label(q(" ")))
    }

    @Test
    fun theShortLabelIsTheCodec() {
        assertEquals("Opus", QualityText.shortLabel(q("Opus", bitrate = 135_000)))
        assertEquals("FLAC", QualityText.shortLabel(q("FLAC", QualitySource.PHONE, sampleRate = 96_000, bitDepth = 24)))
        assertNull(QualityText.shortLabel(null))
    }

    @Test
    fun theSettingInForce() {
        val h = StreamQuality.HIGH
        val m = StreamQuality.MEDIUM
        assertEquals(QualitySetting(mobile = false, quality = h, saver = false), QualityText.settingInForce(h, m, dataSaver = false, saverMobileOnly = true, metered = false))
        assertEquals(QualitySetting(mobile = true, quality = m, saver = false), QualityText.settingInForce(h, m, dataSaver = false, saverMobileOnly = true, metered = true))
        assertEquals(QualitySetting(mobile = true, quality = StreamQuality.LOW, saver = true), QualityText.settingInForce(h, m, dataSaver = true, saverMobileOnly = true, metered = true))
        // data saver only on mobile data: Wi-Fi keeps its own choice
        assertEquals(QualitySetting(mobile = false, quality = h, saver = false), QualityText.settingInForce(h, m, dataSaver = true, saverMobileOnly = true, metered = false))
        assertEquals(QualitySetting(mobile = false, quality = StreamQuality.LOW, saver = true), QualityText.settingInForce(h, m, dataSaver = true, saverMobileOnly = false, metered = false))
        assertTrue(QualityPick.saverApplies(dataSaver = true, saverMobileOnly = false, metered = false))
        assertFalse(QualityPick.saverApplies(dataSaver = false, saverMobileOnly = false, metered = true))
    }

    @Test
    fun hints() {
        val wifiHigh = QualitySetting(false, StreamQuality.HIGH, false)
        val wifiMedium = QualitySetting(false, StreamQuality.MEDIUM, false)
        assertEquals(QualityHint.BEST_OF_SOURCE, QualityText.hint(q("Opus", best = true, setting = wifiHigh)))
        assertEquals(QualityHint.HIGHER_AVAILABLE, QualityText.hint(q("Opus", best = false, setting = wifiMedium)))
        // Tinggi already chosen (an AAC-only client, another upload): nothing to suggest
        assertNull(QualityText.hint(q("AAC", best = false, setting = wifiHigh)))
        assertNull(QualityText.hint(q("Opus", best = null, setting = wifiMedium)))
        // from the cache: the quality of the earlier play, whatever the setting says now
        assertEquals(QualityHint.FROM_CACHE, QualityText.hint(q("Opus", bitrate = 70_000, fromCache = true)))
        assertEquals(QualityHint.FROM_CACHE, QualityText.hint(q("Opus", best = true, setting = wifiHigh, fromCache = true)))
        assertEquals(QualityHint.LOSSLESS_FILE, QualityText.hint(q("FLAC", QualitySource.PHONE)))
        assertEquals(QualityHint.LOSSLESS_FILE, QualityText.hint(q("WAV", QualitySource.PHONE)))
        assertNull(QualityText.hint(q("MP3", QualitySource.PHONE)))
        assertNull(QualityText.hint(q("Opus", QualitySource.DOWNLOAD)))
    }
}
