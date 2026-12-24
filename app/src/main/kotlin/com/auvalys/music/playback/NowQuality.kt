package com.auvalys.music.playback

import androidx.compose.runtime.Immutable
import com.auvalys.music.feature.playback.QualityPick
import com.auvalys.music.feature.playback.StreamQuality

/** Where the bytes of the playing song come from (the quality sheet's "Sumber"). */
enum class QualitySource { YOUTUBE, DOWNLOAD, PHONE, AUVALYS }

/** How the shown bit rate is known; the sheet says which. */
enum class BitrateKind {
    /** Measured: the file's size over the song's length. */
    AVERAGE,

    /** Written in the file itself (the container or frame headers the player read). */
    HEADER,

    /** YouTube's own number for the stream it sent. */
    DECLARED,
}

/** How the sound is stored. */
enum class Compression { LOSSY, LOSSLESS, NONE }

/** The one plain line under the quality sheet's rows, when there is something worth saying. */
enum class QualityHint { BEST_OF_SOURCE, HIGHER_AVAILABLE, FROM_CACHE, LOSSLESS_FILE }

/** The streaming setting that chose a YouTube stream: the network's row and what it gave. */
@Immutable
data class QualitySetting(
    /** True = "Kualitas di data seluler", false = "Kualitas di Wi-Fi". */
    val mobile: Boolean,
    /** The quality in force (Hemat while data saver applies). */
    val quality: StreamQuality,
    /** Data saver made it Hemat. */
    val saver: Boolean,
)

/**
 * The real quality of the song the main player plays (FEATURES 14.3, the full player's quality label and its sheet):
 * what the decoder was handed (codec, sample rate, channels) plus what the app knows about the bytes (the YouTube
 * stream it chose, the download or the phone file). Written by [QualityWatch] when the song's tracks are known; null
 * while nothing is known.
 */
@Immutable
data class NowQuality(
    val mediaId: String,
    val source: QualitySource,
    /** Codec shown to the user: Opus, AAC, HE-AAC, MP3, FLAC, ALAC, WAV, Vorbis ... */
    val codec: String,
    /** Container of a YouTube stream or download (WebM, M4A); null for phone files. */
    val container: String? = null,
    /** Bits per second, see [bitrateKind]. */
    val bitrate: Int? = null,
    val bitrateKind: BitrateKind? = null,
    val sampleRate: Int? = null,
    val channels: Int? = null,
    /** Bits per sample, only for lossless and PCM files (lossy codecs have none). */
    val bitDepth: Int? = null,
    val compression: Compression = Compression.LOSSY,
    val itag: Int? = null,
    /** YouTube: this stream is what Tinggi takes for this song (null = not known). */
    val best: Boolean? = null,
    /** YouTube: the setting in force when the stream was chosen; null when that is not known (a song from the cache). */
    val setting: QualitySetting? = null,
    /** Played from another official upload of the same song. */
    val otherUpload: Boolean = false,
    /**
     * YouTube: the bytes come from the player's cache, saved when the song played before (no stream was chosen now),
     * so they keep the quality of that time whatever the setting says today.
     */
    val fromCache: Boolean = false,
    /** Auvalys: the Hi-Fi tier that chose this stream, for the sheet's setting row. */
    val hifi: HifiQuality? = null,
)

/** Pure rules of the quality label and sheet (unit-tested in QualityTextTest). */
object QualityText {
    /** The user-facing codec name from the decoder's MIME type and codec string (RFC 6381, e.g. "mp4a.40.5"). */
    fun codecName(mime: String?, codecs: String? = null): String? {
        val m = mime?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val c = codecs?.trim('"', ' ')?.lowercase().orEmpty()
        return when (m) {
            "audio/opus" -> "Opus"
            "audio/mp4a-latm", "audio/aac" -> if (c.startsWith("mp4a.40.5") || c.startsWith("mp4a.40.29")) "HE-AAC" else "AAC"
            "audio/mpeg" -> "MP3"
            "audio/mpeg-l1", "audio/mpeg-l2" -> "MP2"
            "audio/flac" -> "FLAC"
            "audio/alac" -> "ALAC"
            "audio/raw", "audio/wav", "audio/x-wav", "audio/wave" -> "WAV"
            "audio/vorbis" -> "Vorbis"
            "audio/ac3" -> "AC-3"
            "audio/eac3" -> "E-AC-3"
            "audio/3gpp" -> "AMR"
            "audio/amr-wb" -> "AMR-WB"
            // a YouTube stream's MIME type names the container; the codec is in its codecs= part
            "audio/webm", "audio/mp4" -> codecName(codecMime(c), c)
            else -> if (m.startsWith("audio/")) m.substringAfter('/').uppercase() else null
        }
    }

    /** The decoder MIME type that a codecs= value stands for (YouTube's "opus", "mp4a.40.2"). */
    private fun codecMime(codecs: String): String? =
        when {
            codecs.startsWith("opus") -> "audio/opus"
            codecs.startsWith("mp4a") -> "audio/mp4a-latm"
            codecs.startsWith("vorbis") -> "audio/vorbis"
            codecs.startsWith("flac") -> "audio/flac"
            else -> null
        }

    /** The codecs= part of a YouTube MIME type ("audio/webm; codecs=\"opus\"" -> "opus"). */
    fun codecsOf(mime: String?): String? = mime?.substringAfter("codecs=", "")?.trim('"', ' ')?.takeIf { it.isNotEmpty() }

    /** The container name of a YouTube stream or download ("audio/webm..." -> WebM, "audio/mp4..." -> M4A). */
    fun containerName(mime: String?): String? =
        when (mime?.substringBefore(';')?.trim()?.lowercase()) {
            "audio/webm" -> "WebM"
            "audio/mp4" -> "M4A"
            else -> null
        }

    /** True when the decoder's codec and a stored stream description are the same codec (else the record is old). */
    fun sameCodec(decoderCodec: String?, streamMime: String?): Boolean {
        val stream = codecName(streamMime, codecsOf(streamMime)) ?: return false
        val a = decoderCodec ?: return false
        // HE-AAC streams are AAC to the decoder and the other way round
        fun family(n: String) = if (n == "HE-AAC") "AAC" else n
        return family(a) == family(stream)
    }

    /** How a codec stores the sound. */
    fun compression(codec: String?): Compression =
        when (codec) {
            "FLAC", "ALAC" -> Compression.LOSSLESS
            "WAV" -> Compression.NONE
            else -> Compression.LOSSY
        }

    /**
     * Only a file on the phone or an Auvalys API stream can be lossless: YouTube sends lossy audio only, and a download is
     * a copy of a YouTube stream, whatever its container says.
     */
    fun compressionFor(source: QualitySource, codec: String?): Compression =
        if (source == QualitySource.PHONE || source == QualitySource.AUVALYS) compression(codec) else Compression.LOSSY

    /** Where the playing bytes come from. */
    fun source(phoneFile: Boolean, downloaded: Boolean): QualitySource =
        when {
            phoneFile -> QualitySource.PHONE
            downloaded -> QualitySource.DOWNLOAD
            else -> QualitySource.YOUTUBE
        }

    /** Average bits per second of [bytes] played over [durationMs]; null when unknown or not believable. */
    fun averageBitrate(bytes: Long?, durationMs: Long?): Int? {
        if (bytes == null || bytes <= 0 || durationMs == null || durationMs < 1_000) return null
        val bps = bytes * 8_000 / durationMs
        return bps.takeIf { it in 4_000..50_000_000 }?.toInt()
    }

    /**
     * The bit rate to show and how it is known: the measured average first (a YouTube stream or a download is nothing
     * but sound, so its size over its length describes the very bytes that play), then what the file's headers say,
     * then YouTube's number. [preferHeader] (a lossy file on the phone) puts the header first: tags and cover pictures
     * make such a file larger than its sound. A lossless file's header value is the decoded PCM rate, not the file's,
     * so it is never used for one.
     */
    fun pickBitrate(average: Int?, header: Int?, declared: Int?, lossless: Boolean, preferHeader: Boolean = false): Pair<Int, BitrateKind>? {
        val avg = average?.takeIf { it > 0 }
        val head = header?.takeIf { it > 0 && !lossless }
        val dec = declared?.takeIf { it > 0 }
        return when {
            preferHeader && head != null -> head to BitrateKind.HEADER
            avg != null -> avg to BitrateKind.AVERAGE
            head != null -> head to BitrateKind.HEADER
            dec != null -> dec to BitrateKind.DECLARED
            else -> null
        }
    }

    /** Bits per second as whole kbps, rounded. */
    fun kbps(bps: Int): Int = (bps + 500) / 1000

    /** A sample rate in kHz without trailing zeros: 48000 -> "48", 44100 -> "44.1", 22050 -> "22.05" ([sep] = decimal mark). */
    fun khz(sampleRate: Int, sep: Char = '.'): String {
        val whole = sampleRate / 1000
        val frac = sampleRate % 1000
        if (frac == 0) return whole.toString()
        return whole.toString() + sep + frac.toString().padStart(3, '0').trimEnd('0')
    }

    /**
     * The player's label: lossless and PCM files show bit depth and sample rate ("FLAC · 24-bit/96 kHz"), everything
     * else the bit rate ("Opus · 135 kbps"); just the codec when the numbers are not known. Null = show nothing.
     */
    fun label(q: NowQuality?, sep: Char = '.'): String? {
        q ?: return null
        val codec = q.codec.takeIf { it.isNotBlank() } ?: return null
        if (q.compression != Compression.LOSSY) {
            val rate = q.sampleRate?.takeIf { it > 0 }?.let { khz(it, sep) + " kHz" }
            val depth = q.bitDepth?.takeIf { it > 0 }?.let { "$it-bit" }
            return when {
                depth != null && rate != null -> "$codec · $depth/$rate"
                rate != null -> "$codec · $rate"
                depth != null -> "$codec · $depth"
                else -> codec
            }
        }
        val bps = q.bitrate?.takeIf { it > 0 } ?: return codec
        return "$codec · ${kbps(bps)} kbps"
    }

    /** The label when the full one does not fit between the times: the codec alone. */
    fun shortLabel(q: NowQuality?): String? = q?.codec?.takeIf { it.isNotBlank() }

    /** The streaming setting in force: the network's row and its value, Hemat while data saver applies. */
    fun settingInForce(wifi: StreamQuality, mobile: StreamQuality, dataSaver: Boolean, saverMobileOnly: Boolean, metered: Boolean): QualitySetting {
        val saver = QualityPick.saverApplies(dataSaver, saverMobileOnly, metered)
        return QualitySetting(mobile = metered, quality = QualityPick.effective(wifi, mobile, dataSaver, saverMobileOnly, metered), saver = saver)
    }

    /** The plain line under the sheet's rows, or null. */
    fun hint(q: NowQuality): QualityHint? =
        when (q.source) {
            QualitySource.PHONE -> if (q.compression != Compression.LOSSY) QualityHint.LOSSLESS_FILE else null
            QualitySource.AUVALYS -> if (q.compression != Compression.LOSSY) QualityHint.LOSSLESS_FILE else null
            QualitySource.YOUTUBE ->
                when {
                    // the cache keeps the quality of the earlier play: say so, it explains a number below the setting
                    q.fromCache -> QualityHint.FROM_CACHE
                    q.best == true -> QualityHint.BEST_OF_SOURCE
                    q.best == false && q.setting != null && q.setting.quality != StreamQuality.HIGH -> QualityHint.HIGHER_AVAILABLE
                    else -> null
                }
            QualitySource.DOWNLOAD -> null
        }
}
