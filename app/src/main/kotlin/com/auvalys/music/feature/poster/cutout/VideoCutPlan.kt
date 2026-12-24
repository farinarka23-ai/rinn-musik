package com.auvalys.music.feature.poster.cutout

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Which frames a video cut-out covers (FEATURES.md 22.12) and when a finished one still fits the poster, as plain maths
 * (unit-tested). Times are relative to the part's start: the lead-in (the [fadeMs] just before the start, which the
 * loop's end cross-fades into) has negative times, the part itself runs from 0 to [lengthMs].
 */
class VideoCutPlan(val startMs: Long, val lengthMs: Long, val fadeMs: Long, val fps: Int = 30) {
    /** Frames of the lead-in (read as their own short clip just before the part). */
    val leadInFrames: Int = ((fadeMs * fps + 999) / 1000).toInt()

    /** Frames of the part itself. */
    val mainFrames: Int = ((lengthMs * fps + 999) / 1000).toInt()

    val totalFrames: Int get() = leadInFrames + mainFrames

    /** Time (µs, negative) of a lead-in frame read [relUs] after the lead-in clip's first frame. */
    fun leadInTimeUs(relUs: Long): Long = relUs - fadeMs * 1000

    /** Time of the lead-in frame the loop's end blends in at lead-in frame number [i] (µs). */
    fun leadInFrameUs(i: Int): Long = -fadeMs * 1000 + i * 1_000_000L / fps

    companion object {
        /** Size of the frames kept for the editor's moving preview: the video at most [longSide] px long, even sides. */
        fun previewSize(videoW: Int, videoH: Int, longSide: Int): Pair<Int, Int> {
            val k = min(1f, longSide / max(videoW, videoH).toFloat())
            return even(videoW * k) to even(videoH * k)
        }

        /** The network's input for a frame of [w] x [h]: short side [short], long side at most 1024, multiples of 32. */
        fun netSize(w: Int, h: Int, short: Int): Pair<Int, Int> {
            val k = short / min(w, h).toFloat()
            var nw = (w * k / 32f).roundToInt() * 32
            var nh = (h * k / 32f).roundToInt() * 32
            if (max(nw, nh) > 1024) {
                val f = 1024f / max(nw, nh)
                nw = (nw * f / 32f).toInt() * 32
                nh = (nh * f / 32f).toInt() * 32
            }
            return max(32, nw) to max(32, nh)
        }

        private fun even(v: Float) = max(2, (v / 2f).roundToInt() * 2)
    }
}

/**
 * How finely a video is cut out (FEATURES.md 22.12, "Kualitas potong"): [FAST] runs the network on a small picture
 * (short side 256, 224 on weak phones), [FINE] on a larger one (short side 320) for finer edges and small parts such as
 * a hand or a held object, about twice as long.
 */
enum class CutQuality { FAST, FINE }

/**
 * What a finished video cut-out on the disk is for (its `matte.json`, written last, so a cut-out that was interrupted
 * has none and is thrown away).
 */
@Serializable
data class VideoCutMeta(
    val version: Int = VERSION,
    val uri: String,
    val startMs: Long,
    val lengthMs: Long,
    val fadeMs: Long,
    val frames: Int,
    val maskW: Int,
    val maskH: Int,
    val previewW: Int,
    val previewH: Int,
    val videoW: Int,
    val videoH: Int,
    val quality: CutQuality = CutQuality.FAST,
) {
    /**
     * Whether it still fits a poster whose video is [uri] with its part at [startMs] lasting [lengthMs]: the same video
     * and start (the frames are matched to the part by their time from the start) and a part no longer than the one
     * worked out. Anything else needs a new cut-out; a mask that does not fit is never shown.
     */
    fun covers(uri: String, startMs: Long, lengthMs: Long): Boolean =
        version == VERSION && this.uri == uri && this.startMs == startMs && lengthMs <= this.lengthMs && frames > 0

    companion object {
        const val VERSION = 1
    }
}
