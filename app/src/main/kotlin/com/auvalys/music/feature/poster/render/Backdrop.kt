package com.auvalys.music.feature.poster.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import com.auvalys.music.feature.share.Gfx
import kotlin.math.abs
import kotlin.math.max

/** Colours read from the songs' covers, computed once per set of covers. */
class CoverColors(
    /** One main colour per song (vibrant, else the mean, else a calm blue). */
    val main: List<Int>,
    /** Hue the covers share most (36 bins of 10 degrees), or null for colourless covers. */
    val sharedHue: Float?,
    /** How strongly that hue dominates, 0..1. */
    val hueWeight: Float,
) {
    companion object {
        fun of(covers: List<Bitmap?>): CoverColors {
            val main = covers.map { b -> if (b == null) 0xFF6F9CC8.toInt() else (Gfx.vibrant(b) ?: Gfx.mean(b)) }
            val bins = FloatArray(36)
            var total = 0f
            val hsl = FloatArray(3)
            for (b in covers) {
                if (b == null) continue
                for (px in Gfx.sample(b, 20)) {
                    ColorUtils.colorToHSL(px, hsl)
                    total += 1f
                    if (hsl[1] < 0.15f || hsl[2] < 0.08f || hsl[2] > 0.92f) continue
                    bins[(hsl[0] / 10f).toInt().coerceIn(0, 35)] += hsl[1]
                }
            }
            var best = 0
            for (i in 1 until 36) if (bins[i] > bins[best]) best = i
            val weight = if (total > 0f) bins[best] / total else 0f
            val hue = if (weight < 0.04f) null else best * 10f + 5f
            return CoverColors(main, hue, (weight * 4f).coerceIn(0f, 1f))
        }
    }
}

/** The four background styles (FEATURES.md 22.6). Everything is drawn in poster pixels. */
object Backdrop {
    /**
     * The studio backdrop used without a photo: the covers' shared hue at low saturation, very dark at the edges with a
     * lit ellipse behind the cards. Warm hues (12-52 degrees) become oxblood; colourless covers a charcoal blue.
     */
    fun studio(c: Canvas, w: Int, h: Int, colors: CoverColors, focusX: Float, focusY: Float) {
        var hue = colors.sharedHue ?: 215f
        var sat = if (colors.sharedHue == null) 0.16f else 0.16f + 0.10f * colors.hueWeight
        if (colors.sharedHue != null && hue in 12f..52f) {
            hue = 354f
            sat = 0.34f
        }
        c.drawColor(Gfx.hsl(hue, sat, 0.075f))
        val rx = w * 0.78f
        val ry = h * 0.52f
        val p =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
                shader =
                    RadialGradient(0f, 0f, 1f, intArrayOf(Gfx.hsl(hue, sat, 0.255f), Gfx.hsl(hue, sat, 0.17f), Gfx.hsl(hue, sat, 0.075f)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP).apply {
                        setLocalMatrix(Matrix().apply { setScale(rx, ry); postTranslate(focusX, focusY) })
                    }
            }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
    }

    /** The first cover at 1.25x, heavily blurred, under 40 % black. [blurredCover] is a small pre-blurred copy. */
    fun blurredCover(c: Canvas, w: Int, h: Int, blurredCover: Bitmap) {
        val dst = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val grow = 0.125f
        dst.inset(-w * grow, -h * grow)
        Gfx.drawCrop(c, blurredCover, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        c.drawColor(Gfx.withAlpha(Color.BLACK, 0.4f))
    }

    /** A small, strongly blurred copy of a cover for [blurredCover]. */
    fun preBlur(cover: Bitmap): Bitmap {
        val small = Bitmap.createScaledBitmap(cover, 48, 48, true)
        val out = small.copy(Bitmap.Config.ARGB_8888, true)
        if (small !== cover && small !== out) small.recycle()
        Gfx.blurInPlace(out, 4)
        return out
    }

    /** Up to three cover colours (lightness 0.30 / 0.24 / 0.12, saturation 0.38-0.72), lit from the upper left. */
    fun gradient(c: Canvas, w: Int, h: Int, colors: CoverColors) {
        val base = colors.main.ifEmpty { listOf(0xFF6F9CC8.toInt()) }
        val picks = List(3) { i -> base[i % base.size] }
        val ls = floatArrayOf(0.30f, 0.24f, 0.12f)
        val cols =
            IntArray(3) { i ->
                val hsl = Gfx.toHsl(picks[i])
                // a single cover still gives three tones: shift the hue a little for the 2nd and 3rd stop
                val hue = if (base.size == 1) hsl[0] + i * 14f else hsl[0]
                Gfx.hsl(hue, hsl[1].coerceIn(0.38f, 0.72f), ls[i])
            }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, 0f, w * 0.7f, h.toFloat(), cols, floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP) })
        val r = max(w, h) * 0.7f
        c.drawCircle(w * 0.15f, h * 0.1f, r, Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { shader = RadialGradient(w * 0.15f, h * 0.1f, r, Gfx.withAlpha(Color.WHITE, 0.10f), Gfx.withAlpha(Color.WHITE, 0f), Shader.TileMode.CLAMP) })
    }

    /** A flat deep tone of the first cover (saturation 0.34-0.62, lightness 0.2). */
    fun plain(c: Canvas, colors: CoverColors) {
        val hsl = Gfx.toHsl(colors.main.firstOrNull() ?: 0xFF6F9CC8.toInt())
        c.drawColor(Gfx.hsl(hsl[0], hsl[1].coerceIn(0.34f, 0.62f), 0.2f))
    }

    /** Colour for the card light gels: a cover colour with saturation 0.18-0.62 and lightness 0.5-0.6. */
    fun gelColor(c: Int): Int {
        val hsl = Gfx.toHsl(c)
        return Gfx.hsl(hsl[0], hsl[1].coerceIn(0.18f, 0.62f), hsl[2].coerceIn(0.5f, 0.6f))
    }

    /**
     * The card light: two screen-blended gels at (170, 360) r 820 and (930, 1500) r 760 of a 1080 x 1920 poster, moved and
     * sized with the shape.
     */
    fun cardLight(c: Canvas, w: Int, h: Int, colorA: Int, colorB: Int, strength: Float) {
        if (strength <= 0.005f) return
        val k = kotlin.math.sqrt((w.toFloat() * h) / (1080f * 1920f))
        Effects.gel(c, 170f / 1080f * w, 360f / 1920f * h, 820f * k, colorA, strength)
        Effects.gel(c, 930f / 1080f * w, 1500f / 1920f * h, 760f * k, colorB, strength)
    }

    @Suppress("unused")
    private fun near(a: Float, b: Float) = abs(a - b) < 0.001f
}
