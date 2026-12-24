package com.auvalys.music.feature.profile

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A square of a picture in its own pixels: the part that becomes the profile photo. */
internal data class CropSquare(val left: Int, val top: Int, val side: Int)

/**
 * Where the picture lies under the circle of "Atur foto": [scale] = screen px per picture px; [x] and [y] = the
 * picture's top-left corner relative to the circle's top-left corner, in screen px (0 or less while the circle is
 * covered).
 */
internal data class CropFrame(val scale: Float, val x: Float, val y: Float)

/**
 * The math of "Atur foto" (pure, tested): a [width] x [height] picture under a circle of [circle] screen px. Every
 * point (a finger, a tap) is given relative to the circle's top-left corner. While the fingers are down the picture
 * may go past its limits with resistance; [settle] brings it back, and a settled frame always covers the circle.
 */
internal class AvatarCropBox(val width: Int, val height: Int, val circle: Float) {
    init {
        require(width > 0 && height > 0 && circle > 0f) { "empty picture or circle" }
    }

    /** The smallest scale: the picture's short side fills the circle. */
    val minScale: Float = circle / min(width, height)

    /** The largest scale: [MAX_ZOOM] x [minScale], but the circle never shows fewer than [MIN_CROP] picture px. */
    val maxScale: Float = max(minScale, min(minScale * MAX_ZOOM, circle / MIN_CROP))

    private val lnMin = ln(minScale)
    private val lnMax = ln(maxScale)

    /** Centred at the smallest scale (the centred square of the picture). */
    fun initial(): CropFrame = CropFrame(minScale, (circle - width * minScale) / 2f, (circle - height * minScale) / 2f)

    /**
     * One step of a pinch or a drag: [zoom] around the fingers' centroid and the centroid moved by [panX], [panY] to
     * ([cx], [cy]). Past the limits the picture follows the fingers with resistance (no hard stop).
     */
    fun gesture(f: CropFrame, zoom: Float, panX: Float, panY: Float, cx: Float, cy: Float): CropFrame {
        val z = if (zoom > 0f && zoom.isFinite()) zoom else 1f
        val s = if (z == 1f) f.scale else exp(soft(ln(f.scale), ln(z), lnMin, lnMax)).coerceIn(minScale * LOOSE_MIN, maxScale * LOOSE_MAX)
        // the point that was under the fingers before this step stays under them
        val zx = around(f.x, cx - panX, s / f.scale)
        val zy = around(f.y, cy - panY, s / f.scale)
        val w = width * s
        val h = height * s
        return CropFrame(s, soft(zx, panX, lo(w), hi(w)), soft(zy, panY, lo(h), hi(h)))
    }

    /** Where the picture comes to rest when the fingers lift: the scale back in its limits around ([fx], [fy]), then moved so the circle is covered. */
    fun settle(f: CropFrame, fx: Float = circle / 2f, fy: Float = circle / 2f): CropFrame = zoomTo(f, f.scale.coerceIn(minScale, maxScale), fx, fy)

    /** A double tap at ([fx], [fy]): from the smallest scale to about [TAP_ZOOM] x there, otherwise back to the smallest. */
    fun doubleTap(f: CropFrame, fx: Float, fy: Float): CropFrame {
        val s = if (f.scale > minScale * 1.05f) minScale else min(minScale * TAP_ZOOM, maxScale)
        return zoomTo(f, s, fx, fy)
    }

    /** True when [f] is in its limits and covers the whole circle (within [slack] px). */
    fun covers(f: CropFrame, slack: Float = 0.01f): Boolean =
        f.scale >= minScale * (1f - 1e-5f) && f.scale <= maxScale * (1f + 1e-5f) &&
            f.x <= slack && f.y <= slack && f.x + width * f.scale >= circle - slack && f.y + height * f.scale >= circle - slack

    /** The picture's square under the circle of [f], in picture px, always inside the picture. */
    fun crop(f: CropFrame): CropSquare {
        val side = (circle / f.scale).roundToInt().coerceIn(1, min(width, height))
        val left = (-f.x / f.scale).roundToInt().coerceIn(0, width - side)
        val top = (-f.y / f.scale).roundToInt().coerceIn(0, height - side)
        return CropSquare(left, top, side)
    }

    /** Scale [s] around ([fx], [fy]), then the circle covered. */
    private fun zoomTo(f: CropFrame, s: Float, fx: Float, fy: Float): CropFrame {
        val w = width * s
        val h = height * s
        return CropFrame(s, around(f.x, fx, s / f.scale).coerceIn(lo(w), hi(w)), around(f.y, fy, s / f.scale).coerceIn(lo(h), hi(h)))
    }

    // a corner at [v] after zooming by [k] around [p] (unchanged, not rounded, when k is 1)
    private fun around(v: Float, p: Float, k: Float): Float = if (k == 1f) v else p - (p - v) * k

    // the range of x (or y) that keeps the circle covered by a side of len px; the centre when it cannot
    private fun lo(len: Float): Float = if (len >= circle) circle - len else (circle - len) / 2f

    private fun hi(len: Float): Float = if (len >= circle) 0f else (circle - len) / 2f

    companion object {
        /** The largest scale against the smallest. */
        const val MAX_ZOOM = 4f

        /** The fewest picture px across the circle. */
        const val MIN_CROP = 128f

        /** A double tap's zoom against the smallest scale. */
        const val TAP_ZOOM = 2f

        /** How much of a move past a limit the picture follows. */
        const val GIVE = 0.4f

        // hard bounds of the scale while the fingers are down
        private const val LOOSE_MIN = 0.6f
        private const val LOOSE_MAX = 1.6f

        /** [a] to [b] by [t]; between two frames that cover the circle every frame covers it too. */
        fun lerp(a: CropFrame, b: CropFrame, t: Float): CropFrame =
            CropFrame(a.scale + (b.scale - a.scale) * t, a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

        /** [v] moved by [d]: in full inside lo..hi (and back towards it), by [GIVE] past it. */
        internal fun soft(v: Float, d: Float, lo: Float, hi: Float): Float =
            when {
                d > 0f -> if (v >= hi) v + d * GIVE else (hi - v).let { room -> if (d <= room) v + d else hi + (d - room) * GIVE }
                d < 0f -> if (v <= lo) v + d * GIVE else (v - lo).let { room -> if (-d <= room) v + d else lo + (d + room) * GIVE }
                else -> v
            }
    }
}
