package com.auvalys.music.feature.poster.export

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.util.Log
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.feature.poster.PosterShape
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The quality of a moving poster's MP4 (FEATURES.md 22.12): its size class ("Kualitas": 720p, 1080p or 2K, the short
 * side of the video), its frame rate (24, 30 or 60 fps) and the bitrate that follows from both. The size classes and
 * frame rates offered are the ones the phone's H.264 encoder can make. The plain maths has no Android parts
 * (unit-tested); [Encoders] asks the phone.
 */
object VideoQuality {
    /** The size classes: the short side of the video (the long side is at most 16/9 of it). */
    val HEIGHTS = listOf(720, 1080, 1440)

    val FPS = listOf(24, 30, 60)
    const val DEFAULT_FPS = 30

    /** The user's last choices; 0 = never chosen (the performance mode's "Kualitas video bagikan" decides). */
    val Height = Pref.int("poster_video_height", 0)
    val Fps = Pref.int("poster_video_fps", DEFAULT_FPS)

    /**
     * The video size of a poster of [shape] in the size class [height]: inside [height] x (16/9 [height]) (portrait
     * and square) or the other way round (landscape), both sides even and the shape kept. 1080 gives 1080 x 1920 for
     * 9:16, 1440 x 1080 for 4:3.
     */
    fun size(shape: PosterShape, height: Int): Pair<Int, Int> {
        val long = height * 16 / 9
        val (boxW, boxH) = if (shape.w > shape.h) long to height else height to long
        val k = min(boxW / shape.w.toFloat(), boxH / shape.h.toFloat())
        return even(shape.w * k) to even(shape.h * k)
    }

    /**
     * The bitrate (bit/s) of a [w] x [h] video at [fps]: 0.2 bits per pixel at 30 fps (1080 x 1920: 12.4 Mbit/s,
     * 720 x 1280: 5.5 Mbit/s), more frames a second cost less than their number (a frame is much like the one before):
     * x (fps / 30)^0.7, so 60 fps gets 1.62 times, 24 fps 0.86 times. The poster has fine detail that moves every
     * frame (the glass, a video background that breathes), which the old 5 / 3 Mbit/s turned into blocks.
     */
    fun bitrate(w: Int, h: Int, fps: Int): Int {
        val perFrame = w.toDouble() * h * BITS_PER_PIXEL * 30.0
        return (perFrame * (fps / 30.0).pow(0.7)).roundToInt().coerceIn(1_000_000, 60_000_000)
    }

    const val BITS_PER_PIXEL = 0.2

    /**
     * The size class used: [chosen] when it is offered ([offered]), else the default ([fallback], the performance
     * mode's), else the largest offered one below it.
     */
    fun height(chosen: Int, fallback: Int, offered: List<Int>): Int {
        if (offered.isEmpty()) return 720
        if (chosen in offered) return chosen
        val want = if (chosen > 0) chosen else fallback
        return offered.filter { it <= want }.maxOrNull() ?: offered.min()
    }

    /** The frame rate used: [chosen] when offered, else the fastest offered one below it (24 is always there). */
    fun fps(chosen: Int, offered: List<Int>): Int {
        if (chosen in offered) return chosen
        return offered.filter { it <= chosen }.maxOrNull() ?: offered.minOrNull() ?: DEFAULT_FPS
    }

    /**
     * How often the film grain changes in a video of [fps] (per second): every second frame (every fourth at 60 fps),
     * 12-15 times a second like film. Grain that changes every frame is noise the encoder cannot keep and turns into
     * blocks; the still and the first frame keep the same pattern.
     */
    fun grainRate(fps: Int): Int = if (fps >= 48) fps / 4 else fps / 2

    private fun even(v: Float): Int = max(2, (v / 2f).roundToInt() * 2)

    /**
     * What the phone's H.264 encoders can make. A size counts when one encoder takes it either way round (the export
     * may hand a portrait video to the encoder as landscape with a rotation flag); a frame rate when that encoder also
     * keeps up with it at that size. Asked once and kept.
     */
    object Encoders {
        private class Encoder(val name: String, val video: MediaCodecInfo.VideoCapabilities, val high: Boolean)

        @Volatile private var list: List<Encoder>? = null

        @Synchronized
        private fun encoders(): List<Encoder> =
            list ?: runCatching {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                    .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) } }
                    .mapNotNull { info ->
                        runCatching {
                            val c = info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
                            c.videoCapabilities?.let { v -> Encoder(info.name, v, c.profileLevels.any { it.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh }) }
                        }.getOrNull()
                    }
            }.getOrElse {
                Log.w("AuvalysPoster", "encoder list cannot be read", it)
                emptyList()
            }.also { list = it }

        private fun caps(): List<MediaCodecInfo.VideoCapabilities> = encoders().map { it.video }

        /** Whether an encoder makes [w] x [h] (either way round) at [fps]; with no list at all, 720p and 1080p at 30 or less count. */
        fun supports(w: Int, h: Int, fps: Int): Boolean {
            val list = caps()
            if (list.isEmpty()) return max(w, h) <= 1920 && fps <= 30
            return list.any { c -> fits(c, w, h, fps) || fits(c, h, w, fps) }
        }

        private fun fits(c: MediaCodecInfo.VideoCapabilities, w: Int, h: Int, fps: Int): Boolean =
            runCatching { c.isSizeSupported(w, h) && c.areSizeAndRateSupported(w, h, fps.toDouble()) }.getOrDefault(false)

        /** The size classes offered for [shape]: those the encoder makes at 24 fps at least (720p always). */
        fun heights(shape: PosterShape): List<Int> = HEIGHTS.filter { hh -> hh == 720 || size(shape, hh).let { (w, h) -> supports(w, h, 24) } }

        /** The frame rates offered for [shape] in the size class [height] (24 always). */
        fun fps(shape: PosterShape, height: Int): List<Int> {
            val (w, h) = size(shape, height)
            return FPS.filter { it == 24 || supports(w, h, it) }
        }

        /** For the log: every H.264 encoder, its largest size, its bitrate range and whether it has High profile. */
        fun describe(): String =
            encoders().joinToString("; ") { e ->
                val c = e.video
                "${e.name} ${c.supportedWidths.upper}x${c.supportedHeights.upper} ${c.bitrateRange.lower / 1000}-${c.bitrateRange.upper / 1000} kbit/s${if (e.high) " High" else " no High"}"
            }
    }

    /**
     * Test builds only (debug, preview): a file "sharevid-kbps" in the app's external files folder holding a number
     * forces that bitrate (kbit/s), to compare bitrates on one device. Release builds ignore it.
     */
    fun forcedBitrate(context: Context): Int? {
        if (com.auvalys.music.BuildConfig.BUILD_TYPE == "release") return null
        val dir = runCatching { context.getExternalFilesDir(null) }.getOrNull() ?: return null
        val f = java.io.File(dir, "sharevid-kbps")
        if (!f.exists()) return null
        return runCatching { f.readText().trim().toInt() * 1000 }.getOrNull()?.takeIf { it in 100_000..100_000_000 }
    }
}
