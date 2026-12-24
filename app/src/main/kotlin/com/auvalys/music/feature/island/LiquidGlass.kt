package com.auvalys.music.feature.island

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The "Liquid glass" island style (18.9): the cover cropped to fill, saturation x1.5, frosted, seen through a veil, with
 * a bent lens edge that pulls the picture inward near the rim and a soft inner glow along the edge. One picture is made
 * for the pill and one for the card (each cropped to its own shape, so the pill shows a band of the cover and is never
 * squashed); the renderer cross-fades them during the morph. Made in the background at half the island's size (at most
 * 720 px on the long side).
 */
internal object LiquidGlass {
    class Result(val pill: Bitmap, val card: Bitmap, val light: Boolean)

    private val cache = LinkedHashMap<String, Result>()

    private const val VEIL_DARK = 0xFF14121A.toInt()
    private const val VEIL_LIGHT = 0xFFFFFFFF.toInt()

    /** A picture being made: pixels after the blur, and its average brightness. */
    private class Stage(val px: IntArray, val w: Int, val h: Int, val radius: Float, val depth: Float, val luma: Float, val linear: Float)

    fun make(cover: Bitmap?, geo: IslandGeometry, config: IslandConfig, appDark: Boolean): Result {
        val key =
            "${System.identityHashCode(cover)}|${geo.pillW.roundToInt()}x${geo.pillH.roundToInt()}|${geo.cardW.roundToInt()}x${geo.cardH.roundToInt()}|" +
                "${geo.pillRadius.roundToInt()}|${geo.cardRadius.roundToInt()}|${config.coverBlur}|$appDark"
        synchronized(cache) { cache[key] }?.let { return it }
        val pill = stage(cover, geo, config, geo.pillW, geo.pillH, geo.pillRadius)
        val card = stage(cover, geo, config, geo.cardW, geo.cardH, geo.cardRadius)
        // one text colour for both: white ink over a dark glass, dark ink over a light one (follows light/dark)
        val linear = (pill.linear + card.linear) / 2f
        val light = if (appDark) linear > 0.62f else linear > 0.32f
        val r = Result(finish(pill, light), finish(card, light), light)
        synchronized(cache) {
            cache[key] = r
            while (cache.size > 4) cache.remove(cache.keys.first())
        }
        return r
    }

    private fun stage(cover: Bitmap?, geo: IslandGeometry, config: IslandConfig, wFull: Float, hFull: Float, radiusFull: Float): Stage {
        var w = (wFull / 2).roundToInt().coerceAtLeast(8)
        var h = (hFull / 2).roundToInt().coerceAtLeast(8)
        var k = 0.5f
        val longSide = max(w, h)
        if (longSide > 720) {
            k *= 720f / longSide
            w = w * 720 / longSide
            h = h * 720 / longSide
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        if (cover == null || cover.isRecycled) {
            canvas.drawColor(IslandColors.LIQUID_SCENE)
        } else {
            val scale = max(w.toFloat() / cover.width, h.toFloat() / cover.height)
            val sw = (w / scale).roundToInt().coerceIn(1, cover.width)
            val sh = (h / scale).roundToInt().coerceIn(1, cover.height)
            val src = Rect((cover.width - sw) / 2, (cover.height - sh) / 2, (cover.width + sw) / 2, (cover.height + sh) / 2)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.5f) }) }
            canvas.drawBitmap(cover, src, Rect(0, 0, w, h), paint)
        }
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        bmp.recycle()
        // blur strength = 18 dp x min(1, height / 72 dp) x (0.3 + cover blur / 100); three box passes approach a Gaussian
        val heightDp = hFull / geo.density
        val strength = 18f * geo.density * k * min(1f, heightDp / 72f) * (0.3f + config.coverBlur / 100f)
        val r = (strength * 0.85f).roundToInt().coerceIn(1, 48)
        val tmp = IntArray(px.size)
        repeat(3) { boxBlur(px, tmp, w, h, r) }
        var luma = 0.0
        var linear = 0.0
        var count = 0
        var i = 0
        while (i < px.size) {
            val c = px[i]
            val rr = (c shr 16) and 0xFF
            val gg = (c shr 8) and 0xFF
            val bb = c and 0xFF
            luma += (0.299 * rr + 0.587 * gg + 0.114 * bb) / 255.0
            linear += CoverPalette.luminance(c).toDouble()
            count++
            i += 5
        }
        val depth = min(24f * geo.density * k, h / 3f)
        return Stage(px, w, h, (radiusFull * k).coerceAtMost(min(w, h) / 2f), depth, (luma / count).toFloat(), (linear / count).toFloat())
    }

    /** Veil (thicker only over covers that need it), lens edge and the soft inner glow. */
    private fun finish(s: Stage, light: Boolean): Bitmap {
        val px = s.px
        // dark: #14121A from 30 % up to 68 % over very light covers; light: white from 34 % up to 60 % over dark covers
        val veil = if (light) VEIL_LIGHT else VEIL_DARK
        val a = if (light) 0.34f + 0.26f * smooth(0.55f, 0.20f, s.luma) else 0.30f + 0.38f * smooth(0.55f, 0.85f, s.luma)
        val vr = ((veil shr 16) and 0xFF) * a
        val vg = ((veil shr 8) and 0xFF) * a
        val vb = (veil and 0xFF) * a
        val keep = 1f - a
        for (i in px.indices) {
            val c = px[i]
            val r = (((c shr 16) and 0xFF) * keep + vr).toInt()
            val g = (((c shr 8) and 0xFF) * keep + vg).toInt()
            val b = ((c and 0xFF) * keep + vb).toInt()
            px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val out = lens(px, s.w, s.h, s.depth, s.radius, if (light) 0.20f else 0.15f)
        return Bitmap.createBitmap(out, s.w, s.h, Bitmap.Config.ARGB_8888)
    }

    /**
     * The cover scaled to [size] x [size] and softly blurred in software (three box passes of [radius]): looks the same
     * on every Android version and costs nothing per frame (used by the lock-screen lyrics backdrop).
     */
    fun softCover(cover: Bitmap, size: Int, radius: Int): Bitmap {
        val bmp = Bitmap.createScaledBitmap(cover, size, size, true)
        val px = IntArray(size * size)
        bmp.getPixels(px, 0, size, 0, 0, size, size)
        if (bmp !== cover) bmp.recycle()
        val tmp = IntArray(px.size)
        repeat(3) { boxBlur(px, tmp, size, size, radius) }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    private fun smooth(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** One horizontal and one vertical box blur pass (three passes approach a Gaussian). */
    private fun boxBlur(px: IntArray, tmp: IntArray, w: Int, h: Int, r: Int) {
        val div = r * 2 + 1
        for (y in 0 until h) {
            var rr = 0
            var rg = 0
            var rb = 0
            val row = y * w
            for (i in -r..r) {
                val c = px[row + i.coerceIn(0, w - 1)]
                rr += (c shr 16) and 0xFF
                rg += (c shr 8) and 0xFF
                rb += c and 0xFF
            }
            for (x in 0 until w) {
                tmp[row + x] = (0xFF shl 24) or ((rr / div) shl 16) or ((rg / div) shl 8) or (rb / div)
                val out = px[row + (x - r).coerceIn(0, w - 1)]
                val inn = px[row + (x + r + 1).coerceIn(0, w - 1)]
                rr += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                rg += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                rb += (inn and 0xFF) - (out and 0xFF)
            }
        }
        for (x in 0 until w) {
            var rr = 0
            var rg = 0
            var rb = 0
            for (i in -r..r) {
                val c = tmp[i.coerceIn(0, h - 1) * w + x]
                rr += (c shr 16) and 0xFF
                rg += (c shr 8) and 0xFF
                rb += c and 0xFF
            }
            for (y in 0 until h) {
                px[y * w + x] = (0xFF shl 24) or ((rr / div) shl 16) or ((rg / div) shl 8) or (rb / div)
                val out = tmp[(y - r).coerceIn(0, h - 1) * w + x]
                val inn = tmp[(y + r + 1).coerceIn(0, h - 1) * w + x]
                rr += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                rg += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                rb += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }

    /**
     * Near the rounded rim the picture is pulled inward (along the edge's normal) by up to 1.6x the edge depth, like a
     * thick glass lens, and lit by a soft inner glow of [glow] white at the very edge.
     */
    private fun lens(px: IntArray, w: Int, h: Int, depth: Float, radius: Float, glow: Float): IntArray {
        if (depth < 1f) return px
        val out = IntArray(px.size)
        val cx = (w - 1) / 2f
        val cy = (h - 1) / 2f
        val hw = w / 2f
        val hh = h / 2f
        val rad = radius.coerceIn(0f, min(hw, hh))
        val glowDepth = depth * 0.7f
        for (y in 0 until h) {
            for (x in 0 until w) {
                val px0 = x - cx
                val py0 = y - cy
                // signed distance to the rounded rectangle (negative inside) and the outward normal
                val qx = abs(px0) - (hw - rad)
                val qy = abs(py0) - (hh - rad)
                var nx: Float
                var ny: Float
                val d: Float
                if (qx > 0f && qy > 0f) {
                    val len = sqrt(qx * qx + qy * qy).coerceAtLeast(0.0001f)
                    d = rad - len
                    nx = qx / len
                    ny = qy / len
                } else if (qx > qy) {
                    d = rad - qx
                    nx = 1f
                    ny = 0f
                } else {
                    d = rad - qy
                    nx = 0f
                    ny = 1f
                }
                if (px0 < 0f) nx = -nx
                if (py0 < 0f) ny = -ny
                val i = y * w + x
                if (d >= depth) {
                    out[i] = px[i]
                    continue
                }
                val t = 1f - (d / depth).coerceIn(0f, 1f)
                val pull = 1.6f * depth * t * t
                val sx = (x - nx * pull).roundToInt().coerceIn(0, w - 1)
                val sy = (y - ny * pull).roundToInt().coerceIn(0, h - 1)
                var c = px[sy * w + sx]
                if (d < glowDepth) {
                    val g = (1f - d.coerceAtLeast(0f) / glowDepth)
                    val a = glow * g * g
                    val r = (((c shr 16) and 0xFF) + (255 - ((c shr 16) and 0xFF)) * a).toInt()
                    val gg = (((c shr 8) and 0xFF) + (255 - ((c shr 8) and 0xFF)) * a).toInt()
                    val b = ((c and 0xFF) + (255 - (c and 0xFF)) * a).toInt()
                    c = (0xFF shl 24) or (r shl 16) or (gg shl 8) or b
                }
                out[i] = c
            }
        }
        return out
    }
}
