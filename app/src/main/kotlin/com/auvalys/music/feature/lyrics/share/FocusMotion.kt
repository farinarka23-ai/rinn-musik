package com.auvalys.music.feature.lyrics.share

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * The maths of the "Fokus" look (no Android parts, unit-tested): which line the lyrics sit on at a time, how the view
 * glides there, how bright, sharp and large every line is, and how far the word fill has gone. It follows the app's own
 * lyrics view (FEATURES 7D.4-7D.6) as a pure function of the clip time, so the preview, a seek in the preview and every
 * frame of the export show the same thing.
 *
 * - **Anchor**: the first of the user's lines that has not ended (word-timed lines end with their last word; line-timed
 *   lines move on 250 ms before the next line starts); before the first line starts the view waits on it.
 * - **Glide**: a critically damped move to the anchor's top (half way after about 0.19 s, settled after about 0.75 s),
 *   lines further down start up to 0.2 s later (the wave).
 * - **Depth** by distance d from the (eased) anchor: opacity max(0.56 - 0.09 x max(d, 1), 0.18), scale 0.94, blur level
 *   min(d, 3); a line being sung is full opacity, scale 1, sharp. Changes ease over [DEPTH_MS].
 * - **Fill**: word-timed lines fill word by word along the wrapped text (the edge creeps across the space between two
 *   words); line-timed lines light up whole.
 */
object FocusMotion {
    /** Glide stiffness (1/s): remaining share (1 + 9 t) e^-9t. */
    const val OMEGA = 9f

    /** Depth (opacity, blur, scale) eases over this when the anchor moves. */
    const val DEPTH_MS = 380f

    /** A line lights up over this when it starts being sung, and dims over [LIT_OUT_MS] after it ends. */
    const val LIT_IN_MS = 200f
    const val LIT_OUT_MS = 320f

    /** Line-timed lines: the view moves on this long before the next line starts. */
    const val LINE_LEAD_MS = 250L

    /** The wave: rows below the anchor start 20 ms later per [WAVE_ROWS] text heights, at most [WAVE_MAX_MS]. */
    const val WAVE_MS = 20f
    const val WAVE_ROWS = 1.9f
    const val WAVE_MAX_MS = 200f

    /** Opacity of the unsung part of a line being sung. */
    const val UNSUNG = 0.4f

    /** The deepest blur level (lines further away keep it). */
    const val MAX_BLUR = 3

    /** One anchor change: from [timeMs] on, the view sits on the user's line [index]. */
    data class Step(val timeMs: Float, val index: Int)

    /**
     * The anchor's changes for the user's [lines] (clip-relative times; plain lines give one step). The first step is
     * at minus infinity on line 0.
     */
    fun steps(lines: List<VideoLine>): List<Step> {
        val out = ArrayList<Step>(lines.size)
        out += Step(Float.NEGATIVE_INFINITY, 0)
        var last = Float.NEGATIVE_INFINITY
        for (i in 0 until lines.size - 1) {
            val l = lines[i]
            if (l.startMs < 0 || l.endMs < 0) continue
            val lead = if (l.words.isEmpty()) LINE_LEAD_MS else 0L
            val at = max(last, (l.endMs - lead).toFloat())
            out += Step(at, i + 1)
            last = at
        }
        return out
    }

    /** The user's line the view sits on at [t]. */
    fun anchorAt(steps: List<Step>, t: Float): Int {
        var a = steps.firstOrNull()?.index ?: 0
        for (s in steps) if (s.timeMs <= t) a = s.index
        return a
    }

    /** The anchor as a continuous index: every change eased (smoothstep) over [DEPTH_MS]. */
    fun easedAnchor(steps: List<Step>, t: Float): Float {
        if (steps.isEmpty()) return 0f
        var a = steps[0].index.toFloat()
        for (k in 1 until steps.size) {
            val s = steps[k]
            a += (s.index - steps[k - 1].index) * smooth((t - s.timeMs) / DEPTH_MS)
        }
        return a
    }

    /**
     * The scroll position at [t]: every change of the target ([target] of the user's line index, px) is followed by a
     * critically damped response; the responses add up (the motion is linear), so the value depends on [t] alone.
     */
    fun glide(steps: List<Step>, target: (Int) -> Float, t: Float): Float {
        if (steps.isEmpty()) return 0f
        var y = target(steps[0].index)
        for (k in 1 until steps.size) {
            val s = steps[k]
            val jump = target(s.index) - target(steps[k - 1].index)
            if (jump != 0f) y += jump * response((t - s.timeMs) / 1000f)
        }
        return y
    }

    /** Share of a step reached [seconds] after it (0 before it, 1 when settled). */
    fun response(seconds: Float): Float {
        if (seconds <= 0f) return 0f
        val x = OMEGA * seconds
        return 1f - (1f + x) * exp(-x)
    }

    /** How late a row [below] px under the anchor's top starts to move, for a text [size] px tall. */
    fun waveDelayMs(below: Float, size: Float): Float = if (below <= 0f || size <= 0f) 0f else min(WAVE_MAX_MS, below / (size * WAVE_ROWS) * WAVE_MS)

    /** How lit (0..1) a line from [startMs] to [endMs] (clip time) is at [t]; untimed lines are never lit. */
    fun lit(startMs: Long, endMs: Long, t: Float): Float {
        if (startMs < 0) return 0f
        val into = smooth((t - startMs) / LIT_IN_MS)
        val out = if (endMs > startMs) 1f - smooth((t - endMs) / LIT_OUT_MS) else 1f
        return min(into, out)
    }

    /** Opacity of a line [d] rows from the anchor when it is not being sung (the app's depth curve). */
    fun alphaFor(d: Float): Float = max(0.56f - 0.09f * max(d, 1f), 0.18f)

    /** Blur level (0 = sharp .. [MAX_BLUR]) of a line [d] rows from the anchor. */
    fun blurFor(d: Float): Float = min(max(d, 0f), MAX_BLUR.toFloat())

    /** Scale of a line by how lit it is (0.94 stepped back, 1 sung). */
    fun scaleFor(lit: Float): Float = 0.94f + 0.06f * lit.coerceIn(0f, 1f)

    /** Opacity of a line's sung part and of its unsung part: lit lines 1 / [UNSUNG], others [base]. */
    fun inks(base: Float, lit: Float, swept: Boolean): Pair<Float, Float> {
        val l = lit.coerceIn(0f, 1f)
        val full = l + (1f - l) * base
        val dim = if (swept) l * UNSUNG + (1f - l) * base else full
        return full to dim
    }

    /**
     * How far the fill of a word-timed line has gone at [t], in px along the wrapped text ([total] = every visual line's
     * width plus the soft edge). [startOf] / [endOf] give a word's start and end along the text (the caller adds the
     * small word offset): the first word starts at 0, the last ends at [total]; between two words the edge creeps
     * across the space.
     */
    fun along(words: List<VideoWord>, t: Float, total: Float, startOf: (Int) -> Float, endOf: (Int) -> Float): Float {
        if (words.isEmpty()) return total
        if (t <= words.first().startMs) return 0f
        if (t >= words.last().endMs) return total
        for (k in words.indices) {
            val w = words[k]
            if (t < w.startMs) {
                val a = if (k == 0) 0f else end(k - 1, words, total, endOf)
                val b = start(k, startOf)
                val prevEnd = if (k == 0) w.startMs else words[k - 1].endMs
                val f = ((t - prevEnd) / (w.startMs - prevEnd).coerceAtLeast(1)).coerceIn(0f, 1f)
                return (a + (b - a) * f).coerceIn(0f, total)
            }
            if (t < w.endMs) {
                val f = ((t - w.startMs) / (w.endMs - w.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
                val a = start(k, startOf)
                return (a + (end(k, words, total, endOf) - a) * f).coerceIn(0f, total)
            }
        }
        return total
    }

    private fun start(k: Int, startOf: (Int) -> Float): Float = if (k == 0) 0f else startOf(k)

    private fun end(k: Int, words: List<VideoWord>, total: Float, endOf: (Int) -> Float): Float = if (k == words.lastIndex) total else endOf(k)

    /** The time (clip time) at [fraction] of a word-timed line, from its first word's start to its last word's end. */
    fun timeAtFraction(words: List<VideoWord>, fraction: Float): Float {
        if (words.isEmpty()) return 0f
        val a = words.first().startMs.toFloat()
        val b = words.last().endMs.toFloat()
        return a + (b - a) * fraction.coerceIn(0f, 1f)
    }

    /** Distance of row [row] from the eased anchor row. */
    fun distance(row: Int, anchorRow: Float): Float = abs(row - anchorRow)

    fun smooth(x: Float): Float {
        val v = x.coerceIn(0f, 1f)
        return v * v * (3 - 2 * v)
    }
}

/** A rectangle in px (plain numbers, so the layout maths runs in unit tests). */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerY: Float get() = (top + bottom) / 2f

    fun inside(o: Box): Boolean = left >= o.left - 0.5f && top >= o.top - 0.5f && right <= o.right + 0.5f && bottom <= o.bottom + 0.5f

    fun overlaps(o: Box): Boolean = left < o.right && o.left < right && top < o.bottom && o.top < bottom
}

/**
 * Where the parts of a "Fokus" frame go, for any size (pure, unit-tested). One unit = the short side / 1080.
 * - Upright and square frames: the cover (120 units) with title and artist at the top, the Auvalys mark at the bottom,
 *   the lyrics between them; the anchor line's top sits at 30 % of the lyrics area.
 * - Landscape frames: a column on the left (38 %) with a large cover, title, artist and the mark; the lyrics fill the
 *   rest; the anchor line's top sits at 36 %.
 * - Kaca adds the frosted panel 50 units in from the edges; everything else keeps 56 units inside it (84 units from the
 *   edges without the panel).
 * The lyric size starts at 96 units (9:16), 88 (4:5, 16:9) or 80 (1:1) and gets smaller when a line needs it.
 */
data class FocusGeometry(
    val unit: Float,
    val panel: Box?,
    val cover: Box,
    val textLeft: Float,
    val textRight: Float,
    val titleBase: Float,
    val artistBase: Float,
    val titleSize: Float,
    val artistSize: Float,
    val markLeft: Float,
    val markTop: Float,
    val markSize: Float,
    val nameSize: Float,
    val area: Box,
    val textUnits: Float,
    val anchorShare: Float,
    val landscape: Boolean,
) {
    companion object {
        fun of(width: Int, height: Int, glass: Boolean): FocusGeometry {
            val u = ShareFit.unit(width, height)
            val w = width / u
            val h = height / u
            val p = if (glass) 106f else 84f
            val panel = if (glass) Box(50 * u, 50 * u, (w - 50) * u, (h - 50) * u) else null
            val mark = 46f
            val markTop = h - p - mark
            if (w > h * 1.25f) {
                val col = w * 0.38f
                val room = markTop - 40f - p
                val side = min(col - p - 40f, room - 130f).coerceAtLeast(120f)
                val top = p + (room - side - 130f) / 2f
                val cover = Box(p * u, top * u, (p + side) * u, (top + side) * u)
                return FocusGeometry(
                    unit = u, panel = panel, cover = cover,
                    textLeft = p * u, textRight = (col - 20f) * u,
                    titleBase = (top + side + 66f) * u, artistBase = (top + side + 112f) * u,
                    titleSize = 44 * u, artistSize = 34 * u,
                    markLeft = p * u, markTop = markTop * u, markSize = mark * u, nameSize = 36 * u,
                    area = Box((col + 40f) * u, p * u, (w - p) * u, (h - p) * u),
                    textUnits = 88f, anchorShare = 0.36f, landscape = true,
                )
            }
            val side = 120f
            val cover = Box(p * u, p * u, (p + side) * u, (p + side) * u)
            val tall = h / w
            return FocusGeometry(
                unit = u, panel = panel, cover = cover,
                textLeft = (p + side + 30f) * u, textRight = (w - p) * u,
                titleBase = (p + side / 2f - 6f) * u, artistBase = (p + side / 2f + 40f) * u,
                titleSize = 44 * u, artistSize = 34 * u,
                markLeft = p * u, markTop = markTop * u, markSize = mark * u, nameSize = 36 * u,
                area = Box(p * u, (p + side + 44f) * u, (w - p) * u, (markTop - 44f) * u),
                textUnits = if (tall >= 1.7f) 96f else if (tall >= 1.2f) 88f else 80f,
                anchorShare = 0.30f, landscape = false,
            )
        }
    }
}

/** The box blur of the "Fokus" masks: running sums, so a pass costs the same for any radius (pure, unit-tested). */
object MaskBlur {
    /** Running box sum along each row (outside the picture counts as empty). */
    fun rows(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val n = 2 * r + 1
        for (y in 0 until h) {
            val o = y * w
            var sum = 0
            for (k in 0..r) if (k < w) sum += src[o + k]
            for (x in 0 until w) {
                dst[o + x] = (sum + n / 2) / n
                val add = x + r + 1
                val sub = x - r
                if (add < w) sum += src[o + add]
                if (sub >= 0) sum -= src[o + sub]
            }
        }
    }

    /** Running box sum down each column. */
    fun columns(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val n = 2 * r + 1
        for (x in 0 until w) {
            var sum = 0
            for (k in 0..r) if (k < h) sum += src[k * w + x]
            for (y in 0 until h) {
                dst[y * w + x] = (sum + n / 2) / n
                val add = y + r + 1
                val sub = y - r
                if (add < h) sum += src[add * w + x]
                if (sub >= 0) sum -= src[sub * w + x]
            }
        }
    }
}
