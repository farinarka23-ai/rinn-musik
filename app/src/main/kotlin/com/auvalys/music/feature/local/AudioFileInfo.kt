package com.auvalys.music.feature.local

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.InputStream

/**
 * What a music file on the phone really is (FEATURES 8.3, "Rincian" of a phone song): container/codec name, sample
 * rate, bit depth, channels and average bit rate. FLAC and WAV headers are read directly (exact bit depth); every other
 * format through the system's [MediaExtractor].
 */
data class AudioFileInfo(
    /** Short name shown to the user: FLAC, WAV, MP3, AAC, ALAC, Opus, Vorbis... */
    val format: String,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
    val channels: Int? = null,
    /** Average bits per second (file size over length when the file does not say). */
    val bitrate: Int? = null,
)

object AudioFileInfoReader {
    /** Reads [uri] (a content URI or file path); null when the file cannot be opened. Blocking: call off the main thread. */
    fun read(context: Context, uri: String, sizeBytes: Long?, durationSec: Int?): AudioFileInfo? {
        val parsed = Uri.parse(uri).let { if (it.scheme == null) Uri.fromFile(java.io.File(uri)) else it }
        val header = runCatching { context.contentResolver.openInputStream(parsed)?.use { readHeader(it) } }.getOrNull()
        val average = averageBitrate(sizeBytes, durationSec)
        header?.let { return it.copy(bitrate = it.bitrate ?: average) }
        return runCatching { fromExtractor(context, parsed) }.getOrNull()?.let { it.copy(bitrate = it.bitrate ?: average) }
    }

    fun averageBitrate(sizeBytes: Long?, durationSec: Int?): Int? {
        if (sizeBytes == null || sizeBytes <= 0 || durationSec == null || durationSec <= 0) return null
        return (sizeBytes * 8 / durationSec).toInt()
    }

    /** FLAC (after an optional ID3v2 tag) or WAV from the first bytes of [input]; null for anything else. */
    fun readHeader(input: InputStream): AudioFileInfo? {
        var head = input.readExactly(4) ?: return null
        if (head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) {
            // ID3v2 in front of a FLAC stream: "ID3", version (2 bytes), flags, syncsafe size; optional 10-byte footer
            val rest = input.readExactly(6) ?: return null
            val size = ((rest[2].toInt() and 0x7F) shl 21) or ((rest[3].toInt() and 0x7F) shl 14) or ((rest[4].toInt() and 0x7F) shl 7) or (rest[5].toInt() and 0x7F)
            val footer = if (rest[1].toInt() and 0x10 != 0) 10 else 0
            if (!input.skipExactly((size + footer).toLong())) return null
            head = input.readExactly(4) ?: return null
        }
        if (isTag(head, 0, "fLaC")) return parseFlacStreamInfo(input.readExactly(4 + 34) ?: return null)
        if (isTag(head, 0, "RIFF")) {
            val riff = input.readExactly(8) ?: return null
            return if (isTag(riff, 4, "WAVE")) parseWavChunks(input) else null
        }
        return null
    }

    /**
     * The 4-byte metadata block header plus the 34-byte STREAMINFO block that follow "fLaC" (FLAC format spec):
     * sample rate (20 bits), channels - 1 (3 bits), bits per sample - 1 (5 bits).
     */
    fun parseFlacStreamInfo(block: ByteArray): AudioFileInfo? {
        if (block.size < 4 + 18) return null
        if (block[0].toInt() and 0x7F != 0) return null // the first block must be STREAMINFO
        val s = 4
        fun u(i: Int) = block[s + i].toInt() and 0xFF
        val sampleRate = (u(10) shl 12) or (u(11) shl 4) or (u(12) shr 4)
        val channels = ((u(12) shr 1) and 0x07) + 1
        val bits = (((u(12) and 0x01) shl 4) or (u(13) shr 4)) + 1
        if (sampleRate <= 0) return null
        return AudioFileInfo("FLAC", sampleRate = sampleRate, bitDepth = bits, channels = channels)
    }

    /** Walks RIFF chunks after "WAVE" until "fmt " (at most 64 chunks). */
    fun parseWavChunks(input: InputStream): AudioFileInfo? {
        repeat(64) {
            val h = input.readExactly(8) ?: return null
            val size = (h[4].toLong() and 0xFF) or ((h[5].toLong() and 0xFF) shl 8) or ((h[6].toLong() and 0xFF) shl 16) or ((h[7].toLong() and 0xFF) shl 24)
            if (isTag(h, 0, "fmt ")) {
                val f = input.readExactly(16) ?: return null
                fun le16(i: Int) = (f[i].toInt() and 0xFF) or ((f[i + 1].toInt() and 0xFF) shl 8)
                fun le32(i: Int) = le16(i) or (le16(i + 2) shl 16)
                val code = le16(0)
                val channels = le16(2)
                val rate = le32(4)
                val byteRate = le32(8)
                val bits = le16(14)
                val name = if (code == 3) "WAV (float)" else "WAV"
                return AudioFileInfo(name, sampleRate = rate.takeIf { it > 0 }, bitDepth = bits.takeIf { it > 0 }, channels = channels.takeIf { it > 0 }, bitrate = (byteRate * 8L).toInt().takeIf { it > 0 })
            }
            // chunks are padded to an even size
            if (!input.skipExactly(size + (size and 1))) return null
        }
        return null
    }

    private fun fromExtractor(context: Context, uri: Uri): AudioFileInfo? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("audio/")) continue
                fun int(key: String) = if (f.containsKey(key)) runCatching { f.getInteger(key) }.getOrNull() else null
                val bits =
                    int("bits-per-sample")
                        ?: int(MediaFormat.KEY_PCM_ENCODING)?.let {
                            when (it) {
                                android.media.AudioFormat.ENCODING_PCM_8BIT -> 8
                                android.media.AudioFormat.ENCODING_PCM_16BIT -> 16
                                android.media.AudioFormat.ENCODING_PCM_FLOAT -> 32
                                else -> null
                            }
                        }
                return AudioFileInfo(
                    formatName(mime),
                    sampleRate = int(MediaFormat.KEY_SAMPLE_RATE),
                    bitDepth = bits,
                    channels = int(MediaFormat.KEY_CHANNEL_COUNT),
                    bitrate = int(MediaFormat.KEY_BIT_RATE)?.takeIf { it > 0 },
                )
            }
            return null
        } finally {
            ex.release()
        }
    }

    /** The user-facing name of an audio MIME type. */
    fun formatName(mime: String): String =
        when (mime.lowercase()) {
            "audio/flac" -> "FLAC"
            "audio/alac" -> "ALAC"
            "audio/mpeg" -> "MP3"
            "audio/mp4a-latm" -> "AAC"
            "audio/opus" -> "Opus"
            "audio/vorbis" -> "Vorbis"
            "audio/raw" -> "WAV"
            "audio/ac3" -> "AC-3"
            "audio/eac3" -> "E-AC-3"
            "audio/3gpp", "audio/amr-wb" -> "AMR"
            else -> mime.substringAfter('/').uppercase()
        }

    private fun isTag(b: ByteArray, at: Int, tag: String): Boolean = b.size >= at + 4 && (0 until 4).all { b[at + it] == tag[it].code.toByte() }

    private fun InputStream.readExactly(n: Int): ByteArray? {
        if (n <= 0) return ByteArray(0)
        val out = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = read(out, got, n - got)
            if (r < 0) return null
            got += r
        }
        return out
    }

    private fun InputStream.skipExactly(n: Long): Boolean {
        var left = n
        while (left > 0) {
            val s = skip(left)
            if (s > 0) {
                left -= s
            } else {
                if (read() < 0) return false
                left--
            }
        }
        return true
    }
}
