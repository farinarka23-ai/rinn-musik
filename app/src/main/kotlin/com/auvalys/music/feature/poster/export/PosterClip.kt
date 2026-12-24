package com.auvalys.music.feature.poster.export

import com.auvalys.music.feature.poster.PosterSound
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The rules of a moving poster's length, video part, song part, sound and the size its video frames are read at
 * (FEATURES.md 22.12; the video's own size and frame rate: [VideoQuality]), as plain
 * maths (no Android parts, unit-tested).
 */
object PosterClip {
    /** The lengths the user can pick (seconds). */
    val LENGTHS = listOf(8, 10, 12, 15)
    const val DEFAULT_LENGTH = 10

    /** The shortest video part a video poster accepts. */
    const val MIN_VIDEO_MS = 2_000L

    /** How long the end of a video poster cross-fades into its start (frames from just before the start). */
    const val LOOP_FADE_MS = 400L

    /**
     * The lengths offered: all of [LENGTHS] without a video; with a video of [videoMs] only those that fit, or the
     * video's own length (whole seconds, at least [MIN_VIDEO_MS]) when it is shorter than the shortest one.
     */
    fun lengths(videoMs: Long?): List<Int> {
        if (videoMs == null || videoMs <= 0) return LENGTHS
        val fit = LENGTHS.filter { it * 1000L <= videoMs }
        if (fit.isNotEmpty()) return fit
        val own = (videoMs / 1000).toInt()
        return if (own * 1000L >= MIN_VIDEO_MS) listOf(own) else emptyList()
    }

    /** The length used: [chosen] when offered, else the nearest offered one (or [DEFAULT_LENGTH]). */
    fun length(chosen: Int, videoMs: Long?): Int {
        val options = lengths(videoMs)
        if (options.isEmpty()) return DEFAULT_LENGTH
        if (chosen in options) return chosen
        return options.minByOrNull { kotlin.math.abs(it - chosen) } ?: options.first()
    }

    /** The video part's start: inside the video so the whole length fits (0 when the video is shorter). */
    fun videoStart(startMs: Long, lengthMs: Long, videoMs: Long): Long = startMs.coerceIn(0, max(0, videoMs - lengthMs))

    /**
     * Where a new video part starts: a little after the video's start, so the end can cross-fade into frames just
     * before it ([LOOP_FADE_MS]); at 0 when the video has no room for that.
     */
    fun defaultVideoStart(lengthMs: Long, videoMs: Long): Long = if (videoMs >= lengthMs + LOOP_FADE_MS) LOOP_FADE_MS else 0L

    /** How much of the loop cross-fades: up to [LOOP_FADE_MS], as far as there are frames before the start. */
    fun loopFadeMs(startMs: Long): Long = min(LOOP_FADE_MS, max(0, startMs))

    /**
     * At a moment of the loop's cross-fade: how much of the lead-in shows (0..1) and which lead-in frame (the lead-in is
     * read at 30 fps whatever the export's frame rate; the moment picks its frame by time).
     */
    class LoopFade(val alpha: Float, val index: Int)

    /**
     * The loop's end cross-fade at [tMs] of a loop of [lengthMs] whose last [fadeMs] blend into the [frames] frames
     * read just before the part (30 fps from the part's start minus [fadeMs]), so the last frame flows into the first;
     * null before the cross-fade or without one. The video frame and the cut-out person's matte use the same values.
     */
    fun loopFade(tMs: Float, lengthMs: Long, fadeMs: Long, frames: Int): LoopFade? {
        if (fadeMs <= 0 || frames <= 0) return null
        val from = lengthMs - fadeMs
        if (tMs < from) return null
        val f = ((tMs - from) / fadeMs).coerceIn(0f, 1f)
        val alpha = f * f * (3 - 2 * f)
        if (alpha <= 0f) return null
        val index = ((tMs - from) * 30f / 1000f).toInt().coerceIn(0, frames - 1)
        return LoopFade(alpha, index)
    }

    /**
     * The song part's start for a song of [songMs] (0 = unknown) and a poster of [lengthMs]: [chosenMs] when set (>= 0),
     * else the place the song is playing ([playingMs] >= 0), else 30 % into the song (often near the first chorus).
     * Always inside the song so the whole length fits.
     */
    fun songStart(chosenMs: Long, playingMs: Long, lengthMs: Long, songMs: Long): Long {
        val wanted =
            when {
                chosenMs >= 0 -> chosenMs
                playingMs >= 0 -> playingMs
                songMs > 0 -> (songMs * 0.3).toLong()
                else -> 30_000L
            }
        return if (songMs > 0) wanted.coerceIn(0, max(0, songMs - lengthMs)) else wanted.coerceAtLeast(0)
    }

    /**
     * The sounds offered: the song, the video's own sound (only with a video that has sound) and none. A choice that is
     * not offered falls back to the song.
     */
    fun sounds(hasVideo: Boolean, videoHasAudio: Boolean): List<PosterSound> =
        if (hasVideo && videoHasAudio) listOf(PosterSound.SONG, PosterSound.VIDEO, PosterSound.NONE) else listOf(PosterSound.SONG, PosterSound.NONE)

    fun sound(chosen: PosterSound, hasVideo: Boolean, videoHasAudio: Boolean): PosterSound = if (chosen in sounds(hasVideo, videoHasAudio)) chosen else PosterSound.SONG

    private fun even(v: Float): Int = max(2, (v / 2f).roundToInt() * 2)

    /**
     * The size the video frames are read back at: what the poster shows of the video, at most the video itself and
     * at most [maxLong] on the long side. [displayW] x [displayH] is the video's drawn size on the output.
     */
    fun captureSize(videoW: Int, videoH: Int, displayW: Float, displayH: Float, maxLong: Int): Pair<Int, Int> {
        val k = min(1f, max(displayW / videoW, displayH / videoH)).coerceAtLeast(0.05f)
        var w = videoW * k
        var h = videoH * k
        val long = max(w, h)
        if (long > maxLong) {
            w *= maxLong / long
            h *= maxLong / long
        }
        return even(w) to even(h)
    }
}
