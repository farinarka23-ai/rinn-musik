package com.auvalys.music.feature.lyrics.share

import com.auvalys.music.R
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The shape of a lyrics share (picture and video): 1:1, 4:5, 9:16 and 16:9. Sizes (no Android parts, unit-tested):
 * - picture export: 2160 wide for 1:1 and 4:5, long side 2880 for 9:16 and 16:9;
 * - picture preview: 720 wide for 1:1 and 4:5, long side 960 for 9:16 and 16:9;
 * - video: the short side 1080 (720 on a weak phone), so the long side is at most 1920 (1280).
 */
enum class ShareRatio(val label: Int, val across: Int, val down: Int) {
    SQUARE(R.string.lyrics_share_ratio_square, 1, 1),
    PORTRAIT(R.string.lyrics_share_ratio_portrait, 4, 5),
    STORY(R.string.lyrics_share_ratio_story, 9, 16),
    WIDE(R.string.lyrics_share_ratio_wide, 16, 9),
    ;

    /** Width / height. */
    val aspect: Float get() = across.toFloat() / down

    val landscape: Boolean get() = across > down

    /** The exported picture. */
    fun pictureSize(): Pair<Int, Int> = sized(if (this == SQUARE || this == PORTRAIT) 2160 else 1620)

    /** The studio's preview picture (drawn by the same code, smaller). */
    fun previewSize(): Pair<Int, Int> = sized(if (this == SQUARE || this == PORTRAIT) 720 else 540)

    /** The video frame: short side 1080, or 720 on a weak phone. */
    fun videoSize(weak: Boolean): Pair<Int, Int> = sized(if (weak) 720 else 1080)

    /** Width and height with [short] as the short side (even numbers, as video encoders want). */
    private fun sized(short: Int): Pair<Int, Int> {
        val long = (short.toFloat() * maxOf(across, down) / minOf(across, down)).roundToInt().let { it - it % 2 }
        return if (landscape) long to short else if (across == down) short to short else short to long
    }
}

/** Fitting a picture of [aspect] (width / height) inside a box, centred with nothing cut (pure, unit-tested). */
object ShareFit {
    /** The largest width and height of [aspect] that fit in [boxW] x [boxH]. */
    fun fit(boxW: Float, boxH: Float, aspect: Float): Pair<Float, Float> {
        if (boxW <= 0f || boxH <= 0f || aspect <= 0f) return 0f to 0f
        return if (boxW / boxH > aspect) boxH * aspect to boxH else boxW to boxW / aspect
    }

    /** One drawing unit of a share frame: the short side / 1080 (the looks are designed on a 1080 short side). */
    fun unit(width: Int, height: Int): Float = min(width, height) / 1080f
}
