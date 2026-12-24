package com.auvalys.music.feature.you

import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.LinearGradientPaint
import java.awt.RadialGradientPaint
import java.awt.geom.AffineTransform
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Point2D
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The streak flame as it was before v3 (commit 9650328, FlameView.kt), redrawn with java.awt, only so the preview sheets
 * can show it next to the current one. Same numbers as that file: three gradient teardrops, tongues, a radial glow, a
 * pool of light, a halo ring on the top tiers and embers.
 */
internal object OldFlameAwt {
    class Tier(val outer: LongArray, val middle: LongArray, val core: LongArray, val glow: Long, val tongues: Int, val embers: Int, val halo: Boolean)

    private fun l(vararg v: Long) = v

    val tiers =
        listOf(
            Tier(l(0xFFFF7A22, 0xFFFF9A3D), l(0xFFFF9A3D, 0xFFFFB347), l(0xFFFFC95E, 0xFFFFF0B0), 0xFFFF9A3D, 0, 0, false),
            Tier(l(0xFFFF7A22, 0xFFFF9A3D), l(0xFFFF9A3D, 0xFFFFB347), l(0xFFFFC95E, 0xFFFFF0B0), 0xFFFF9A3D, 0, 2, false),
            Tier(l(0xFFFF5A1F, 0xFFFF8A2B), l(0xFFFF8A2B, 0xFFFFB347), l(0xFFFFC95E, 0xFFFFF0B0), 0xFFFF7A22, 1, 4, false),
            Tier(l(0xFFF0361C, 0xFFFF6A22), l(0xFFFF6A22, 0xFFFFA030), l(0xFFFFC857, 0xFFFFF0B0), 0xFFFF5A1F, 2, 6, false),
            Tier(l(0xFFD81E3A, 0xFFFF4D2C), l(0xFFFF4D2C, 0xFFFF9A2E), l(0xFFFFC04D, 0xFFFFEDB0), 0xFFFF3D3D, 3, 9, false),
            Tier(l(0xFFB5156B, 0xFFFF3D6E), l(0xFFFF3D6E, 0xFFFF9A4D), l(0xFFFFB86B, 0xFFFFEBC8), 0xFFFF2E7E, 4, 12, false),
            Tier(l(0xFF1747E6, 0xFF2F8CFF), l(0xFF2F8CFF, 0xFF5CD6FF), l(0xFFB8F1FF, 0xFFFFFFFF), 0xFF2F8CFF, 4, 15, false),
            Tier(l(0xFF7B36FF, 0xFFA66BFF), l(0xFFA66BFF, 0xFFD9AEFF), l(0xFFF0DCFF, 0xFFFFFFFF), 0xFF8A3DFF, 4, 20, true),
            Tier(l(0xFFEE9A08, 0xFFFFC21A), l(0xFFFFC21A, 0xFFFFE680), l(0xFFFFF1B0, 0xFFFFFFFF), 0xFFFFB300, 4, 24, true),
            Tier(l(0xFFFF3DAE, 0xFF7C4DFF, 0xFF00B8FF), l(0xFF7C4DFF, 0xFF00D4FF, 0xFF5CFFB0), l(0xFFFFFFFF, 0xFFE8FFF6), 0xFF4DA6FF, 4, 28, true),
        )

    val unlit = Tier(l(0xFF4E4E55, 0xFF666670), l(0xFF7C7C86, 0xFF92929C), l(0xFFB6B6BF, 0xFFD6D6DD), 0x00000000, 0, 0, false)

    private val U = floatArrayOf(-0.0450f, 0.0450f, 0.1392f, 0.1955f, 0f, 0.4290f, 0.4290f, 0.4290f, 0.2611f, -0.0021f, -0.3903f, -0.4613f, -0.4613f, -0.4613f, -0.1097f)
    private val V = floatArrayOf(0.9812f, 0.5582f, 0.5886f, 0.5840f, 0f, 0.4285f, 0.3460f, 0.0489f, 0f, 0f, 0f, 0.2900f, 0.5179f, 0.6283f, 0.8925f)
    private const val DIP = 2.378f
    private val WX = floatArrayOf(1f, 1.1655f, 0.0065f, -0.0019f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0.7966f)
    private val WY = floatArrayOf(1f, -0.6542f, 0.7850f, 0.5787f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0.4020f)
    private const val SWAY = 0.108f
    private const val FLICKER = 0.04f
    private val TongueScale = floatArrayOf(0.770f, 0.707f, 0.960f, 0.904f)
    private val TongueWidth = floatArrayOf(0.660f, 0.632f, 0.543f, 0.358f)
    private val TongueShift = floatArrayOf(-0.170f, 0.184f, -0.054f, 0.042f)
    private val TongueLean = floatArrayOf(-0.270f, 0.223f, -0.220f, 0.141f)
    private val TongueMirror = booleanArrayOf(true, false, true, false)
    private const val TONGUE_WAVE = 0.035f

    private fun c(v: Long, a: Float = 1f): Color {
        val argb = v.toInt()
        val alpha = (((argb ushr 24) and 0xFF) * a).toInt().coerceIn(0, 255)
        return Color((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF, alpha)
    }

    /** [p] = the old 2400 ms loop position. */
    fun draw(g: Graphics2D, t: Tier, lit: Boolean, p: Float, x: Float, y: Float, w: Float, h: Float) {
        val fh = minOf(h * 0.78f, w * 1.1f)
        val fw = fh * 0.86f
        val cx = x + w / 2f
        val base = y + h * 0.94f
        val tau = (2 * PI).toFloat()
        val pulse = 0.8f + 0.2f * sin(tau * p)
        val sway = fw * SWAY * (if (lit) 0.6f * sin(tau * p) + 0.4f * sin(2 * tau * p + 1.3f) else 0.12f * sin(tau * p))
        val lift = if (lit) fh * FLICKER * sin(3 * tau * p) else 0f
        val old = g.composite
        fun shape(scale: Float, sw: Float, lf: Float, dx: Float = 0f, widthScale: Float = scale, mirror: Boolean = false): Path2D.Float {
            val ww = if (mirror) -fw * widthScale else fw * widthScale
            val hh = fh * scale
            val x0 = cx + dx
            val path = Path2D.Float()
            path.moveTo(x0 + U[0] * ww + sw * WX[0], base - V[0] * hh - lf * WY[0])
            var i = 1
            while (i < 15) {
                val a = i
                val b = i + 1
                val cc = (i + 2) % 15
                var ax = x0 + U[a] * ww + sw * WX[a]
                var ay = base - V[a] * hh - lf * WY[a]
                if (a == 4) {
                    val nx = x0 + U[3] * ww + sw * WX[3]
                    val ny = base - V[3] * hh - lf * WY[3]
                    ax = nx + DIP * (nx - (x0 + U[2] * ww + sw * WX[2]))
                    ay = ny + DIP * (ny - (base - V[2] * hh - lf * WY[2]))
                }
                path.curveTo(ax, ay, x0 + U[b] * ww + sw * WX[b], base - V[b] * hh - lf * WY[b], x0 + U[cc] * ww + sw * WX[cc], base - V[cc] * hh - lf * WY[cc])
                i += 3
            }
            path.closePath()
            return path
        }
        fun vertical(colors: LongArray, scale: Float, alpha: Float = 1f): java.awt.Paint {
            val top = base - fh * V[0] * scale
            val fr = FloatArray(colors.size) { it.toFloat() / (colors.size - 1) }
            return LinearGradientPaint(Point2D.Float(cx, top), Point2D.Float(cx, base + 0.01f), fr, Array(colors.size) { c(colors[it], alpha) })
        }
        if (lit) {
            val gc = Point2D.Float(cx, base - fh * 0.45f)
            g.paint = RadialGradientPaint(gc, fh * 1.05f, floatArrayOf(0f, 1f), arrayOf(c(t.glow, 150f / 255f * pulse), c(t.glow, 0f)))
            g.fill(Ellipse2D.Float(gc.x - fh * 1.05f, gc.y - fh * 1.05f, fh * 2.1f, fh * 2.1f))
            val pr = fw * 0.75f
            val save = g.transform
            g.transform(AffineTransform().apply { translate(cx.toDouble(), base.toDouble()); scale(1.0, 0.22); translate(-cx.toDouble(), -base.toDouble()) })
            g.paint = RadialGradientPaint(Point2D.Float(cx, base), pr, floatArrayOf(0f, 1f), arrayOf(c(t.middle.last(), 120f / 255f * pulse), c(t.middle.last(), 0f)))
            g.fill(Ellipse2D.Float(cx - pr, base - pr, pr * 2, pr * 2))
            g.transform = save
            if (t.halo) {
                val hc = Point2D.Float(cx, base - fh * 0.5f)
                val hr = fh * 0.54f
                g.stroke = BasicStroke(fh * 0.018f)
                g.color = c(t.core.first(), 0.8f)
                g.draw(Ellipse2D.Float(hc.x - hr, hc.y - hr, hr * 2, hr * 2))
                for (j in 0 until 3) {
                    val ang = tau * j / 3f - 0.9f + tau * p
                    val r = fh * 0.026f
                    g.color = c(t.core.first())
                    g.fill(Ellipse2D.Float(hc.x + hr * cos(ang) - r, hc.y + hr * sin(ang) - r, r * 2, r * 2))
                }
            }
            for (i in 0 until t.tongues) {
                val s = TongueScale[i]
                val lean = fw * (TongueLean[i] + TONGUE_WAVE * sin(tau * (p + i * 0.23f)))
                g.paint = vertical(t.outer, s, 215f / 255f)
                g.fill(shape(s, lean, lift * s, TongueShift[i] * fw, TongueWidth[i], TongueMirror[i]))
            }
        }
        g.paint = vertical(t.outer, 1f)
        g.fill(shape(1f, sway, lift))
        g.paint = vertical(t.middle, 0.68f)
        g.fill(shape(0.68f, sway * 0.68f * 0.8f, lift * 0.68f))
        g.paint = vertical(t.core, 0.38f)
        g.fill(shape(0.38f, sway * 0.38f * 0.6f, lift * 0.38f))
        if (lit) {
            for (i in 0 until t.embers) {
                val start = (i * 0.618034f) % 1f
                val column = (i * 0.754878f + 0.31f) % 1f
                val size = (i * 0.569840f + 0.17f) % 1f
                val life = (p + start) % 1f
                val ex = cx + (column - 0.5f) * fw * 0.95f + sin(tau * (life + column)) * fw * 0.06f
                val ey = base - fh * (0.4f + life * 0.8f)
                val r = fh * (0.011f + 0.012f * size)
                g.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, ((1f - life) * 0.9f).coerceIn(0f, 1f))
                g.color = c(t.core.first())
                g.fill(Ellipse2D.Float(ex - r, ey - r, r * 2, r * 2))
            }
        }
        g.composite = old
    }
}
