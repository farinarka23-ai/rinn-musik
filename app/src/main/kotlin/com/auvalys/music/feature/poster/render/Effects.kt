package com.auvalys.music.feature.poster.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.auvalys.music.feature.poster.Grade
import com.auvalys.music.feature.share.Gfx
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Picture-wide effects (FEATURES.md 22.6 and 22.7). All work on an output bitmap whose pixels are [outScale] x poster px. */
object Effects {
    private class GradeLut(val r: FloatArray, val g: FloatArray, val b: FloatArray, val saturation: Float)

    private val luts = HashMap<Grade, GradeLut>()

    private fun lut(grade: Grade): GradeLut =
        synchronized(luts) {
            luts.getOrPut(grade) {
                val (contrast, sat) =
                    when (grade) {
                        Grade.ORIGINAL -> 0f to 1f
                        Grade.WARM -> 0.20f to 0.97f
                        Grade.COOL -> 0.16f to 0.93f
                        Grade.NEON -> 0.30f to 1.06f
                        Grade.FILM -> 0.06f to 0.86f
                    }
                val r = FloatArray(256)
                val g = FloatArray(256)
                val b = FloatArray(256)
                for (i in 0..255) {
                    val x = i / 255f
                    val ss = x * x * (3f - 2f * x)
                    var y = x + contrast * 1.6f * (ss - x)
                    var yr = y
                    var yg = y
                    var yb = y
                    val hi = x * x
                    val lo = (1f - x) * (1f - x)
                    when (grade) {
                        Grade.WARM -> { yr += 0.05f * hi; yg += 0.015f * hi; yb -= 0.045f * hi }
                        Grade.COOL -> { yr -= 0.035f * hi; yb += 0.055f * hi }
                        Grade.NEON -> { yr += 0.045f * lo; yb += 0.085f * lo; yg -= 0.02f * lo }
                        Grade.FILM -> {
                            y = 0.05f + 0.92f * y
                            yr = y
                            yg = y + 0.015f * lo
                            yb = y - 0.005f * lo
                        }
                        Grade.ORIGINAL -> {}
                    }
                    r[i] = yr
                    g[i] = yg
                    b[i] = yb
                }
                GradeLut(r, g, b, sat)
            }
        }

    private val bayer = floatArrayOf(0f, 8f, 2f, 10f, 12f, 4f, 14f, 6f, 3f, 11f, 1f, 9f, 15f, 7f, 13f, 5f).map { (it + 0.5f) / 16f - 0.5f }.toFloatArray()

    /**
     * Colour grade, key light (an exposure gradient from the light side, up to 0.42 EV), vignette (about -0.84 EV x
     * strength at the corners), the darker bottom band (up to 16 %) and dithering, in one pass.
     */
    fun gradePass(
        bmp: Bitmap,
        posterW: Int,
        posterH: Int,
        outScale: Float,
        grade: Grade,
        keyLight: Float,
        lightAngleDeg: Float,
        vignette: Float,
        bandStart: Float,
    ) {
        val w = bmp.width
        val h = bmp.height
        val l = lut(grade)
        val sat = l.saturation
        // light comes from the side opposite to where shadows fall
        val a = Math.toRadians(lightAngleDeg.toDouble())
        val lx = -cos(a).toFloat()
        val ly = -sin(a).toFloat()
        val halfDiag = 0.5f * sqrt((posterW * posterW + posterH * posterH).toFloat())
        val ev = 0.42f * keyLight
        val stepGain = 2f.pow(ev * lx / halfDiag / outScale)
        val vigTable = FloatArray(1025) { i -> 2f.pow(-0.84f * vignette * (i / 1024f).pow(1.35f)) }
        val cx = w / 2f
        val cy = h / 2f
        val bandStartPx = bandStart * outScale
        val rows = 32
        val buf = IntArray(w * rows)
        var y0 = 0
        while (y0 < h) {
            val n = min(rows, h - y0)
            bmp.getPixels(buf, 0, w, 0, y0, w, n)
            for (ry in 0 until n) {
                val y = y0 + ry
                val py = y / outScale
                var gain = 2f.pow(ev * ((0f - posterW / 2f) * lx + (py - posterH / 2f) * ly) / halfDiag)
                val bt = if (y >= bandStartPx) ((y - bandStartPx) / (h - bandStartPx).coerceAtLeast(1f)).coerceIn(0f, 1f) else 0f
                val band = 1f - 0.16f * (bt * bt * (3f - 2f * bt))
                val dy = (y - cy) / cy
                val dy2 = dy * dy
                val rowOff = ry * w
                val brow = (y and 3) * 4
                for (x in 0 until w) {
                    val c = buf[rowOff + x]
                    val alpha = c ushr 24
                    var rr = l.r[(c shr 16) and 0xFF]
                    var gg = l.g[(c shr 8) and 0xFF]
                    var bb = l.b[c and 0xFF]
                    if (sat != 1f) {
                        val lum = 0.2126f * rr + 0.7152f * gg + 0.0722f * bb
                        rr = lum + sat * (rr - lum)
                        gg = lum + sat * (gg - lum)
                        bb = lum + sat * (bb - lum)
                    }
                    val dx = (x - cx) / cx
                    val rn = ((dx * dx + dy2) * 0.5f).coerceAtMost(1f)
                    val m = gain * band * vigTable[(rn * 1024f).toInt()]
                    val d = bayer[brow + (x and 3)]
                    val ir = (rr * m * 255f + d).roundToInt().coerceIn(0, 255)
                    val ig = (gg * m * 255f + d).roundToInt().coerceIn(0, 255)
                    val ib = (bb * m * 255f + d).roundToInt().coerceIn(0, 255)
                    buf[rowOff + x] = (alpha shl 24) or (ir shl 16) or (ig shl 8) or ib
                    gain *= stepGain
                }
            }
            bmp.setPixels(buf, 0, w, 0, y0, w, n)
            y0 += n
        }
    }

    /**
     * [gradePass] made fast for the frames of a moving poster: the key light, vignette and bottom band are the same in
     * every frame, so their gain per pixel is worked out once (fixed point); every frame then only looks up the colour
     * curve, applies the saturation and the gain, dithers and adds the frame's grain ([amount] of [grain], pattern of
     * [frame]). The result matches [gradePass] within a level. On frames with a short side of 1000 px or more (a
     * 1080p or 2K video) the grain comes in 2 x 2 px grains: per-pixel noise is the finest detail there is, and the
     * encoder turned it into blocks; at video size the coarser grain looks like film and costs far fewer bits.
     */
    class GradeMap(private val w: Int, private val h: Int, posterW: Int, posterH: Int, outScale: Float, private val grade: Grade, keyLight: Float, lightAngleDeg: Float, vignette: Float, bandStart: Float) {
        private val gain = IntArray(w * h)
        private val grainShift = if (min(w, h) >= 1000) 1 else 0
        private val lr = IntArray(256)
        private val lg = IntArray(256)
        private val lb = IntArray(256)
        private val sat: Int

        init {
            val a = Math.toRadians(lightAngleDeg.toDouble())
            val lx = -cos(a).toFloat()
            val ly = -sin(a).toFloat()
            val halfDiag = 0.5f * sqrt((posterW * posterW + posterH * posterH).toFloat())
            val ev = 0.42f * keyLight
            val stepGain = 2f.pow(ev * lx / halfDiag / outScale)
            val vigTable = FloatArray(1025) { i -> 2f.pow(-0.84f * vignette * (i / 1024f).pow(1.35f)) }
            val cx = w / 2f
            val cy = h / 2f
            val bandStartPx = bandStart * outScale
            for (y in 0 until h) {
                val py = y / outScale
                var g = 2f.pow(ev * ((0f - posterW / 2f) * lx + (py - posterH / 2f) * ly) / halfDiag)
                val bt = if (y >= bandStartPx) ((y - bandStartPx) / (h - bandStartPx).coerceAtLeast(1f)).coerceIn(0f, 1f) else 0f
                val band = 1f - 0.16f * (bt * bt * (3f - 2f * bt))
                val dy = (y - cy) / cy
                val dy2 = dy * dy
                val row = y * w
                for (x in 0 until w) {
                    val dx = (x - cx) / cx
                    val rn = ((dx * dx + dy2) * 0.5f).coerceAtMost(1f)
                    gain[row + x] = (g * band * vigTable[(rn * 1024f).toInt()] * 4096f).roundToInt()
                    g *= stepGain
                }
            }
            val l = lut(grade)
            for (i in 0..255) {
                lr[i] = (l.r[i] * 255f * 16f).roundToInt()
                lg[i] = (l.g[i] * 255f * 16f).roundToInt()
                lb[i] = (l.b[i] * 255f * 16f).roundToInt()
            }
            sat = (l.saturation * 256f).roundToInt()
        }

        fun apply(bmp: Bitmap, grain: Float, frame: Int) {
            val rows = 32
            val amp = (15f * grain * 256f).roundToInt()
            val buf = IntArray(w * rows)
            val bayer = BAYER256
            val lr = lr
            val lg = lg
            val lb = lb
            val gain = gain
            val sat = sat
            val curve = grade != Grade.ORIGINAL
            val gs = grainShift
            var y0 = 0
            while (y0 < h) {
                val n = min(rows, h - y0)
                bmp.getPixels(buf, 0, w, 0, y0, w, n)
                for (ry in 0 until n) {
                    val y = y0 + ry
                    val brow = (y and 3) * 4
                    val off = ry * w
                    val grow = y * w
                    for (x in 0 until w) {
                        val c = buf[off + x]
                        // curve values in 1/16 levels (the original grade has none)
                        var r: Int
                        var g: Int
                        var b: Int
                        if (curve) {
                            r = lr[(c shr 16) and 0xFF]
                            g = lg[(c shr 8) and 0xFF]
                            b = lb[c and 0xFF]
                            if (sat != 256) {
                                val lum = (54 * r + 183 * g + 19 * b) shr 8
                                r = lum + (((r - lum) * sat) shr 8)
                                g = lum + (((g - lum) * sat) shr 8)
                                b = lum + (((b - lum) * sat) shr 8)
                            }
                        } else {
                            r = ((c shr 16) and 0xFF) shl 4
                            g = ((c shr 8) and 0xFF) shl 4
                            b = (c and 0xFF) shl 4
                        }
                        val m = gain[grow + x]
                        // 1/16 levels x Q12 gain -> 1/256 levels (fits an Int); dither and grain in 1/256 levels
                        var d = bayer[brow + (x and 3)] + 128
                        if (amp != 0) {
                            var hsh = (x shr gs) * 374761393 + (y shr gs) * 668265263 + frame * 1013904223
                            hsh = (hsh xor (hsh ushr 13)) * 1274126177
                            hsh = hsh xor (hsh ushr 16)
                            d += (((hsh and 0xFFFF) - 32768) * amp) shr 15
                        }
                        var ir = (((r * m) shr 8) + d) shr 8
                        var ig = (((g * m) shr 8) + d) shr 8
                        var ib = (((b * m) shr 8) + d) shr 8
                        if (ir < 0) ir = 0 else if (ir > 255) ir = 255
                        if (ig < 0) ig = 0 else if (ig > 255) ig = 255
                        if (ib < 0) ib = 0 else if (ib > 255) ib = 255
                        buf[off + x] = (c and ALPHA) or (ir shl 16) or (ig shl 8) or ib
                    }
                }
                bmp.setPixels(buf, 0, w, 0, y0, w, n)
                y0 += n
            }
        }

        private companion object {
            const val ALPHA = 0xFF shl 24
            val BAYER256 = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5).map { (((it + 0.5f) / 16f - 0.5f) * 256f).roundToInt() }.toIntArray()
        }
    }

    /** Glow: the brightest parts (above about 86 %) bleed warm light: about 8 px at 40 % plus about 24 px at 10 %. */
    fun bloom(bmp: Bitmap, glow: Float, outScale: Float, f: Int = 4) {
        if (glow <= 0.01f) return
        val sw = max(2, bmp.width / f)
        val sh = max(2, bmp.height / f)
        val small = Bitmap.createScaledBitmap(bmp, sw, sh, true)
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        var any = false
        for (i in px.indices) {
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val lum = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
            val t = ((lum - 0.86f) / 0.14f).coerceIn(0f, 1f)
            if (t > 0f) any = true
            val v = t * 255f
            px[i] = (0xFF shl 24) or ((v).roundToInt().coerceIn(0, 255) shl 16) or ((v * 0.78f).roundToInt() shl 8) or (v * 0.6f).roundToInt()
        }
        if (!any) {
            small.recycle()
            return
        }
        small.setPixels(px, 0, sw, 0, 0, sw, sh)
        val near = small.copy(Bitmap.Config.ARGB_8888, true)
        Gfx.blurInPlace(near, max(1, (8f * outScale / f / 1.7f).roundToInt()))
        Gfx.blurInPlace(small, max(1, (24f * outScale / f / 1.7f).roundToInt()))
        // both glows are screened together at the small size first (screening is order-free), then once over the picture
        val nearAlpha = (255 * (glow * 1.6f * 0.4f / 0.4f).coerceAtMost(1f) * 0.55f).roundToInt()
        val farAlpha = (255 * (glow * 1.6f * 0.25f).coerceAtMost(1f)).roundToInt()
        val both = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        Canvas(both).apply {
            drawColor(android.graphics.Color.BLACK)
            drawBitmap(near, 0f, 0f, Paint().apply { alpha = nearAlpha; xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) })
            drawBitmap(small, 0f, 0f, Paint().apply { alpha = farAlpha; xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) })
        }
        val c = Canvas(bmp)
        val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }
        c.drawBitmap(both, null, RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()), p)
        both.recycle()
        near.recycle()
        small.recycle()
    }

    /**
     * Film grain: a luminance noise pattern of up to +-15 levels. [frame] changes the pattern for each frame of a moving
     * poster (frame 0 is the still's pattern).
     */
    fun grain(bmp: Bitmap, amount: Float, frame: Int = 0) {
        if (amount <= 0.01f) return
        val w = bmp.width
        val h = bmp.height
        val amp = 15f * amount
        val rows = 32
        val buf = IntArray(w * rows)
        var y0 = 0
        while (y0 < h) {
            val n = min(rows, h - y0)
            bmp.getPixels(buf, 0, w, 0, y0, w, n)
            for (ry in 0 until n) {
                val y = y0 + ry
                for (x in 0 until w) {
                    var hsh = x * 374761393 + y * 668265263 + frame * 1013904223
                    hsh = (hsh xor (hsh ushr 13)) * 1274126177
                    hsh = hsh xor (hsh ushr 16)
                    val noise = ((hsh and 0xFFFF) / 32767.5f - 1f) * amp
                    val i = ry * w + x
                    val c = buf[i]
                    val d = noise.roundToInt()
                    val r = (((c shr 16) and 0xFF) + d).coerceIn(0, 255)
                    val g = (((c shr 8) and 0xFF) + d).coerceIn(0, 255)
                    val b = ((c and 0xFF) + d).coerceIn(0, 255)
                    buf[i] = (c and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
                }
            }
            bmp.setPixels(buf, 0, w, 0, y0, w, n)
            y0 += n
        }
    }

    /** A soft gel of light (screen blend), used for the card light. */
    fun gel(c: Canvas, x: Float, y: Float, radius: Float, color: Int, strength: Float) {
        if (strength <= 0.005f) return
        val p =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(x, y, radius, intArrayOf(Gfx.withAlpha(color, strength), Gfx.withAlpha(color, strength * 0.45f), Gfx.withAlpha(color, 0f)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            }
        c.drawCircle(x, y, radius, p)
    }

    /** The tip colour of glints per colour grade. */
    fun glintTint(grade: Grade): Int =
        when (grade) {
            Grade.ORIGINAL -> 0xFFFFF3E2.toInt()
            Grade.COOL -> 0xFFCFE4FF.toInt()
            Grade.NEON -> 0xFFE6D2FF.toInt()
            else -> 0xFFFFE2BC.toInt()
        }

    /**
     * One glint: a bright core, four spikes at 20 and 110 degrees and four thinner ones at 42 % length between them;
     * [turn] turns the spikes (a twinkling glint).
     */
    fun drawGlint(c: Canvas, x: Float, y: Float, length: Float, tint: Int, strength: Float, turn: Float = 0f) {
        if (turn != 0f) {
            c.save()
            c.rotate(turn, x, y)
            drawGlint(c, x, y, length, tint, strength, 0f)
            c.restore()
            return
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }
        val core = max(2f, length * 0.16f)
        p.shader = RadialGradient(x, y, core * 2.2f, intArrayOf(Gfx.withAlpha(Color.WHITE, strength), Gfx.withAlpha(tint, strength * 0.5f), Gfx.withAlpha(tint, 0f)), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, core * 2.2f, p)
        fun spike(angle: Float, len: Float, width: Float, a: Float) {
            val rad = Math.toRadians(angle.toDouble())
            val dx = cos(rad).toFloat()
            val dy = sin(rad).toFloat()
            val ex = x + dx * len
            val ey = y + dy * len
            val nx = -dy * width / 2f
            val ny = dx * width / 2f
            val path =
                Path().apply {
                    moveTo(x + nx, y + ny)
                    lineTo(ex, ey)
                    lineTo(x - nx, y - ny)
                    close()
                }
            p.shader = LinearGradient(x, y, ex, ey, intArrayOf(Gfx.withAlpha(Color.WHITE, a), Gfx.withAlpha(tint, a * 0.55f), Gfx.withAlpha(tint, 0f)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            c.drawPath(path, p)
        }
        val w = max(1.2f, length * 0.045f)
        for (base in floatArrayOf(20f, 110f, 200f, 290f)) spike(base, length, w, strength)
        for (base in floatArrayOf(65f, 155f, 245f, 335f)) spike(base, length * 0.42f, w * 0.6f, strength * 0.7f)
    }

    /** An anamorphic lens streak: a thin horizontal line of light, brightest at its source. */
    fun drawStreak(c: Canvas, x: Float, y: Float, left: Float, right: Float, strength: Float, tint: Int) {
        if (right - left < 4f) return
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }
        val span = max(x - left, right - x).coerceAtLeast(1f)
        val l = ((x - left) / (right - left)).coerceIn(0f, 1f)
        for ((h, a) in listOf(10f to 0.18f, 3.5f to 0.55f, 1.4f to 0.9f)) {
            p.shader =
                LinearGradient(
                    left, y, right, y,
                    intArrayOf(Gfx.withAlpha(tint, 0f), Gfx.withAlpha(tint, a * strength * 0.6f), Gfx.withAlpha(Color.WHITE, a * strength), Gfx.withAlpha(tint, a * strength * 0.6f), Gfx.withAlpha(tint, 0f)),
                    floatArrayOf(0f, (l * 0.6f).coerceAtLeast(0.001f), l, (l + (1f - l) * 0.4f).coerceAtMost(0.999f), 1f),
                    Shader.TileMode.CLAMP,
                )
            c.drawOval(RectF(left, y - h / 2f, right, y + h / 2f), p)
        }
        @Suppress("UNUSED_VARIABLE") val unused = span
    }
}
