package com.auvalys.music.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The Auvalys mark, variant A (the owner's pick, 27 Nov 2026): an open arc over three sound bars in one flat colour on
 * a 512 x 512 grid. Arc: a filled band around (256, 248), radii 155 to 201 (mean 178, stroke 46), its ends cut along the
 * radius 29 degrees below the horizontal. Bars: 46 wide with 7-unit corners, 33 apart, bottoms at y 420, heights
 * 158 / 240 / 184 (left, middle, right). The mark's box is x 55..457, y 47..420. White on dark grounds and on its tile
 * (#1C1C1E to #0B0B0C with a light rim), dark ink #1A1A1A on light pages; no gradient, glow or light on the mark. The
 * colours live in tools/logo/look.json (generated into [AuvalysMarkLook]); the launcher drawables are generated from the
 * same file and geometry by tools/logo/make_icons.py.
 */
object AuvalysMark {
    const val CX = 256f
    const val CY = 248f
    const val RADIUS = 178f
    const val STROKE = 46f
    const val OUTER = RADIUS + STROKE / 2f
    const val INNER = RADIUS - STROKE / 2f

    /** Degrees the arc's ends sit below the horizontal. */
    const val OPEN = 29f

    /** The arc in canvas degrees (clockwise from 3 o'clock): from the lower left over the top to the lower right. */
    const val SWEEP = 180f + 2f * OPEN

    val BarLeft = floatArrayOf(300f, 356f, 412f)
    val BarHeight = floatArrayOf(170f, 300f, 230f)
    const val BAR_W = 40f
    const val BAR_BOTTOM = 420f
    const val BAR_CORNER = 7f

    /** The mark's box on the grid. */
    const val LEFT = 70f
    const val TOP = 92f
    const val RIGHT = 452f
    const val BOTTOM = 420f
    const val BOX_W = RIGHT - LEFT
    const val BOX_H = BOTTOM - TOP

    /** The middle of the box: callers place the mark by this point. */
    const val MID_X = (LEFT + RIGHT) / 2f
    const val MID_Y = (TOP + BOTTOM) / 2f

    /** The mark's colours: [color] for the arc, [bars] for the bars (the loader's accent; the same colour otherwise). */
    class Look(val color: Color, val bars: Color = color)

    /** The mark for a page: white on dark pages, dark ink on light ones. */
    fun forPage(dark: Boolean): Look = Look(if (dark) AuvalysMarkLook.OnDark else AuvalysMarkLook.OnLight)

    /**
     * The bars' heights (fractions of the full ones) for a loader at [phase] 0..1: each bar moves between [low] and 1 on
     * a sine, a third of a period after the one on its left, so a soft wave runs left to right.
     */
    fun levels(phase: Float, low: Float, out: FloatArray = FloatArray(3)): FloatArray {
        for (i in 0..2) {
            val t = phase - i / 3f
            val w = 0.5f - 0.5f * cos(2f * Math.PI.toFloat() * t)
            out[i] = low + (1f - low) * w
        }
        return out
    }

    // ---- the app tile (the default launcher icon as one picture) -------------------------------------------------

    /**
     * The corners of the tile: a continuous-curvature rounded square (corner radius 22.37 % of the side, smoothing 0.6),
     * as one list of path steps on a square of side [side]: per corner a cubic, an arc of the corner circle and a cubic.
     * Returned as (kind, values) pairs so the maths can be checked without Android: kind 0 = line to (x, y), 1 = cubic
     * (x1, y1, x2, y2, x, y), 2 = arc (left, top, right, bottom, startDeg, sweepDeg).
     */
    fun squircleSteps(side: Float): List<Pair<Int, FloatArray>> {
        val w = side
        val r = 0.2237f * side
        val s = 0.6f
        val p = (1f + s) * r
        val arcMeasure = Math.toRadians(90.0 * (1.0 - s))
        val arcLen = (sin(arcMeasure / 2.0) * r * sqrt(2.0)).toFloat()
        val alpha = Math.toRadians((90.0 - 90.0 * (1.0 - s)) / 2.0)
        val p3p4 = (r * tan(alpha / 2.0)).toFloat()
        val beta = Math.toRadians(45.0 * s)
        val c = (p3p4 * cos(beta)).toFloat()
        val d = (c * tan(beta)).toFloat()
        val b = (p - arcLen - c - d) / 3f
        val a = 2f * b
        val x0 = w - p
        val half = w / 2f
        // the top-right corner; the others are it turned by 90 degrees about the middle
        fun rot(x: Float, y: Float, k: Int): Pair<Float, Float> {
            var px = x
            var py = y
            repeat(k) {
                val nx = half - (py - half)
                val ny = half + (px - half)
                px = nx
                py = ny
            }
            return px to py
        }
        val out = ArrayList<Pair<Int, FloatArray>>()
        val qx = x0 + a + b + c + arcLen
        val qy = d + arcLen
        for (k in 0..3) {
            val (lx, ly) = rot(w - p, 0f, k)
            out += 0 to floatArrayOf(lx, ly)
            val (c1x, c1y) = rot(x0 + a, 0f, k)
            val (c2x, c2y) = rot(x0 + a + b, 0f, k)
            val (e1x, e1y) = rot(x0 + a + b + c, d, k)
            out += 1 to floatArrayOf(c1x, c1y, c2x, c2y, e1x, e1y)
            // the corner circle: centre (w - r, r) turned with the corner, the arc symmetric about its 45 degree line
            val (ccx, ccy) = rot(w - r, r, k)
            val start = -45f - 45f * (1f - s) + 90f * k
            out += 2 to floatArrayOf(ccx - r, ccy - r, ccx + r, ccy + r, start, 90f * (1f - s))
            val (d1x, d1y) = rot(qx + d, qy + c, k)
            val (d2x, d2y) = rot(qx + d, qy + b + c, k)
            val (e2x, e2y) = rot(qx + d, qy + a + b + c, k)
            out += 1 to floatArrayOf(d1x, d1y, d2x, d2y, e2x, e2y)
        }
        return out
    }

    fun squirclePath(side: Float, left: Float = 0f, top: Float = 0f): Path {
        val path = Path()
        var first = true
        for ((kind, v) in squircleSteps(side)) {
            when (kind) {
                0 -> if (first) {
                    path.moveTo(left + v[0], top + v[1])
                    first = false
                } else {
                    path.lineTo(left + v[0], top + v[1])
                }
                1 -> path.cubicTo(left + v[0], top + v[1], left + v[2], top + v[3], left + v[4], top + v[5])
                else -> path.arcTo(Rect(left + v[0], top + v[1], left + v[2], top + v[3]), v[4], v[5], false)
            }
        }
        path.close()
        return path
    }

    // ---- the shapes ----------------------------------------------------------------------------------------------

    private val OuterRect = Rect(CX - OUTER, CY - OUTER, CX + OUTER, CY + OUTER)
    private val InnerRect = Rect(CX - INNER, CY - INNER, CX + INNER, CY + INNER)

    /** The arc band from [start] over [sweep] degrees, both ends cut along the radius. */
    internal fun addArc(path: Path, start: Float, sweep: Float) {
        path.arcTo(OuterRect, start, sweep, true)
        val end = Math.toRadians((start + sweep).toDouble())
        path.lineTo(CX + INNER * cos(end).toFloat(), CY + INNER * sin(end).toFloat())
        path.arcTo(InnerRect, start + sweep, -sweep, false)
        path.close()
    }

    /** Bar [i] at [height] grid units, standing on the bottom; its corners shrink when it is shorter than 14. */
    internal fun addBar(path: Path, i: Int, height: Float) {
        val r = min(BAR_CORNER, height / 2f)
        path.addRoundRect(RoundRect(BarLeft[i], BAR_BOTTOM - height, BarLeft[i] + BAR_W, BAR_BOTTOM, CornerRadius(r, r)))
    }
}

/** The "R" on the 512 grid; the counter winds the other way so it stays open. Same shape as tools/logo/model.py. */
private fun letterR(): Path = Path().apply {
    moveTo(70f, 92f); lineTo(175f, 92f)
    cubicTo(235f, 92f, 272f, 128f, 272f, 185f)
    cubicTo(272f, 228f, 250f, 258f, 214f, 270f)
    lineTo(278f, 420f); lineTo(210f, 420f); lineTo(153f, 282f); lineTo(132f, 282f); lineTo(132f, 420f); lineTo(70f, 420f); close()
    moveTo(132f, 148f); lineTo(132f, 228f); lineTo(172f, 228f)
    cubicTo(198f, 228f, 210f, 212f, 210f, 188f)
    cubicTo(210f, 164f, 198f, 148f, 172f, 148f); close()
}

/**
 * Draws the Auvalys mark with the middle of its box at [centre], [scale] px per grid unit (by default the 512 grid fills
 * the smaller side, so the mark takes about 78 % of the width). [arc] 0..1: how much of the arc shows, growing from its
 * top both ways (its flat ends follow); [bars]: the bars' heights as fractions of the full ones (1 = full, may overshoot),
 * null = full; [alpha] the whole mark.
 */
fun DrawScope.drawAuvalysMark(
    look: AuvalysMark.Look,
    scale: Float = size.minDimension / 512f,
    centre: Offset = center,
    arc: Float = 1f,
    bars: FloatArray? = null,
    alpha: Float = 1f,
) {
    if (alpha <= 0f) return
    val m = AuvalysMark
    val a = arc.coerceIn(0f, 1f)
    withTransform({
        translate(centre.x - m.MID_X * scale, centre.y - m.MID_Y * scale)
        scale(scale, scale, pivot = Offset.Zero)
    }) {
        if (a > 0f) {
            // the letter R, revealed from the bottom up as [a] grows
            clipRect(0f, m.BOTTOM - m.BOX_H * a, 512f, m.BOTTOM) {
                drawPath(letterR(), look.color, alpha = alpha)
            }
        }
        val barPath = Path()
        for (i in 0..2) {
            val h = m.BarHeight[i] * (bars?.getOrNull(i) ?: 1f).coerceAtLeast(0f)
            if (h > 0.5f) m.addBar(barPath, i, h)
        }
        drawPath(barPath, look.bars, alpha = alpha)
    }
}

/**
 * The app tile: the default launcher icon (variant A) as one picture in the smaller square of the scope, centred: a
 * dark squircle (#1C1C1E to #0B0B0C) with a light rim and the white mark. [clip] false fills the whole square (for
 * places that cut their own shape).
 */
fun DrawScope.drawAuvalysTile(clip: Boolean = true) {
    val side = size.minDimension
    val left = (size.width - side) / 2f
    val top = (size.height - side) / 2f
    val k = side / 1024f
    val body: DrawScope.() -> Unit = {
        drawRect(Brush.verticalGradient(0f to AuvalysMarkLook.TileTop, 1f to AuvalysMarkLook.TileBottom, startY = top, endY = top + side), Offset(left, top), Size(side, side))
        // the mark: grid (256, 248) at (512, 522) of the 1024 tile, 1.536 tile px per grid unit
        drawAuvalysMark(
            AuvalysMark.Look(AuvalysMarkLook.OnDark),
            scale = 1.536f * k,
            centre = Offset(left + 512f * k, top + (522f + (AuvalysMark.MID_Y - AuvalysMark.CY) * 1.536f) * k),
        )
    }
    if (!clip) {
        body()
        return
    }
    val shape = AuvalysMark.squirclePath(side, left, top)
    clipPath(shape) { body() }
    // the rim: a light edge, strongest at the top (10 units wide on the 1024 tile, half of it inside)
    drawPath(
        shape,
        Brush.verticalGradient(*AuvalysMarkLook.TileRim.toTypedArray(), startY = top, endY = top + side),
        style = Stroke(AuvalysMarkLook.TILE_RIM_WIDTH * k),
    )
}
