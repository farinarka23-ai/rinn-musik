package com.auvalys.music.feature.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream

/** "Rincian" of a song on the phone: FLAC and WAV headers read directly (FEATURES 8.3). */
class AudioFileInfoTest {
    /** "fLaC" + a STREAMINFO block for [rate] Hz, [channels] channels, [bits] bits per sample, then some frame bytes. */
    private fun flac(rate: Int, channels: Int, bits: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray())
        out.write(byteArrayOf(0x80.toByte(), 0, 0, 34)) // last block, type 0 (STREAMINFO), 34 bytes
        val si = ByteArray(34)
        si[0] = 0x10; si[2] = 0x10 // block sizes 4096
        si[10] = (rate shr 12).toByte()
        si[11] = (rate shr 4).toByte()
        si[12] = (((rate and 0x0F) shl 4) or ((channels - 1) shl 1) or ((bits - 1) shr 4)).toByte()
        si[13] = (((bits - 1) and 0x0F) shl 4).toByte()
        out.write(si)
        out.write(ByteArray(100) { 0x55 })
        return out.toByteArray()
    }

    private fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())

    private fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())

    private fun wav(rate: Int, channels: Int, bits: Int, code: Int = 1): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray()); out.write(le32(1000)); out.write("WAVE".toByteArray())
        // an odd-sized chunk in front of "fmt " (padded to an even size)
        out.write("LIST".toByteArray()); out.write(le32(5)); out.write(byteArrayOf(1, 2, 3, 4, 5, 0))
        out.write("fmt ".toByteArray()); out.write(le32(16))
        out.write(le16(code)); out.write(le16(channels)); out.write(le32(rate))
        out.write(le32(rate * channels * bits / 8)); out.write(le16(channels * bits / 8)); out.write(le16(bits))
        out.write("data".toByteArray()); out.write(le32(0))
        return out.toByteArray()
    }

    @Test
    fun hiResFlac() {
        val info = AudioFileInfoReader.readHeader(flac(96_000, 2, 24).inputStream())
        assertEquals(AudioFileInfo("FLAC", sampleRate = 96_000, bitDepth = 24, channels = 2), info)
    }

    @Test
    fun cdFlac() {
        val info = AudioFileInfoReader.readHeader(flac(44_100, 2, 16).inputStream())
        assertEquals(44_100, info?.sampleRate)
        assertEquals(16, info?.bitDepth)
    }

    @Test
    fun flacBehindAnId3Tag() {
        val tagBody = ByteArray(300) { 7 }
        val size = tagBody.size
        val id3 = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0, ((size shr 21) and 0x7F).toByte(), ((size shr 14) and 0x7F).toByte(), ((size shr 7) and 0x7F).toByte(), (size and 0x7F).toByte())
        val info = AudioFileInfoReader.readHeader((id3 + tagBody + flac(48_000, 1, 24)).inputStream())
        assertEquals(AudioFileInfo("FLAC", sampleRate = 48_000, bitDepth = 24, channels = 1), info)
    }

    @Test
    fun wav() {
        val info = AudioFileInfoReader.readHeader(wav(44_100, 2, 16).inputStream())
        assertEquals(AudioFileInfo("WAV", sampleRate = 44_100, bitDepth = 16, channels = 2, bitrate = 1_411_200), info)
        assertEquals("WAV (float)", AudioFileInfoReader.readHeader(wav(48_000, 2, 32, code = 3).inputStream())?.format)
    }

    @Test
    fun otherFormatsAreLeftToTheSystem() {
        assertNull(AudioFileInfoReader.readHeader("ID3".toByteArray().inputStream()))
        assertNull(AudioFileInfoReader.readHeader(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64, 0, 0, 0, 0).inputStream()))
        assertNull(AudioFileInfoReader.readHeader(ByteArray(0).inputStream()))
    }

    @Test
    fun averageBitrate() {
        assertEquals(1_000_000, AudioFileInfoReader.averageBitrate(1_250_000L, 10))
        assertNull(AudioFileInfoReader.averageBitrate(null, 10))
        assertNull(AudioFileInfoReader.averageBitrate(1000L, 0))
    }

    @Test
    fun names() {
        assertEquals("FLAC", AudioFileInfoReader.formatName("audio/flac"))
        assertEquals("AAC", AudioFileInfoReader.formatName("audio/mp4a-latm"))
        assertEquals("Opus", AudioFileInfoReader.formatName("audio/opus"))
        assertEquals("X-WAV", AudioFileInfoReader.formatName("audio/x-wav"))
    }
}
