package com.auvalys.music.feature.poster.render

import android.graphics.Bitmap
import android.graphics.Matrix
import com.auvalys.music.feature.poster.CARD_H
import com.auvalys.music.feature.poster.CARD_W
import com.auvalys.music.feature.poster.GlassStyle
import com.auvalys.music.feature.share.Gfx
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The body of a card's liquid glass (FEATURES.md 22.4): what is behind the card, seen through it. Worked out on the
 * CPU in the card's own plane at about a third of the output pixels (the picture behind is blurred anyway), so it is
 * the same on every Android version and cheap enough for every frame of a moving poster:
 * - the blurred background ([frost]) sampled through the card in perspective, slightly magnified (depth);
 * - a lens near the rim: the samples bend outward, so the rim shows what lies just beyond the edge, compressed, the
 *   way a thick rounded glass edge does; the bend is strongest at the edge and fades over a band set by Thickness;
 * - a faint colour fringe in that band (red, green and blue bend by slightly different amounts);
 * - vibrancy (more saturation, a touch brighter), a light tint of the cover colour, the milky haze of Frost;
 * - a dark veil for the card's texts: from Opacity, made darker over bright backgrounds so white text stays readable,
 *   a little heavier toward the bottom where the texts are.
 * The rim light, sheen and sweep are drawn on top by [CardPainter] (they follow the card's tilt).
 */
object GlassBody {
    /** Reusable pixels of one card's body (one per card and drawing thread). */
    class Buffer {
        var bitmap: Bitmap? = null
        var pixels = IntArray(0)
        var pre = IntArray(0)
        var points = FloatArray(0)
        var rim = FloatArray(0)
        var rimIndex = IntArray(0)
        var bend = FloatArray(0)

        fun release() {
            bitmap?.recycle()
            bitmap = null
        }
    }

    /** The frost picture as pixels (read once per picture); [toPoster] places it on the poster. */
    class Frost(val bitmap: Bitmap, val toPoster: Matrix, val pixels: IntArray = read(bitmap)) {
        val w = bitmap.width
        val h = bitmap.height

        /** The same pixels placed with [extra] after [toPoster] (the background's drift). */
        fun moved(extra: Matrix): Frost = Frost(bitmap, Matrix(toPoster).apply { postConcat(extra) }, pixels)

        companion object {
            private fun read(b: Bitmap): IntArray = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        }
    }

    /** Signed distance inside a rounded rectangle (positive inside) and its outward normal in [n]. */
    fun inside(u: Float, v: Float, w: Float, h: Float, r: Float, n: FloatArray): Float {
        val cx = w / 2f
        val cy = h / 2f
        val dx = u - cx
        val dy = v - cy
        val qx = kotlin.math.abs(dx) - (cx - r)
        val qy = kotlin.math.abs(dy) - (cy - r)
        val sx = if (dx < 0f) -1f else 1f
        val sy = if (dy < 0f) -1f else 1f
        return if (qx > 0f && qy > 0f) {
            val len = sqrt(qx * qx + qy * qy).coerceAtLeast(1e-4f)
            n[0] = sx * qx / len
            n[1] = sy * qy / len
            r - len
        } else if (qx > qy) {
            n[0] = sx
            n[1] = 0f
            r - qx
        } else {
            n[0] = 0f
            n[1] = sy
            r - qy
        }
    }

    /** How dark the text veil is: from Opacity, darker over a bright body ([meanLum] 0..1). */
    fun veil(opacity: Float, meanLum: Float): Float {
        val base = 0.02f + 0.45f * opacity.coerceIn(0f, 1f).pow(3)
        val needed = if (meanLum > 0.40f) (1f - 0.40f / meanLum) * 0.95f else 0f
        return max(base, needed).coerceIn(0f, 0.8f)
    }

    /** The lens band (card units) and the outward bend at its edge (card units), from Thickness. */
    fun lens(g: GlassStyle): Pair<Float, Float> = (30f + 50f * g.thickness) to (12f + 40f * g.thickness)

    /** How strongly a point [d] card units inside the edge bends (1 at the edge, 0 past the band). */
    fun bendAt(d: Float, band: Float): Float {
        val q = (1f - d / band).coerceIn(0f, 1f)
        return q * q * sqrt(q)
    }

    /**
     * Works out the body of a card seen through [faceToPoster] (card units to poster px) over [frost]. [pxPerUnit] is
     * how many output pixels one card unit covers; the body is made at about one sample per [cellPx] output pixels.
     * [fringe] adds the colour fringe. Returns the body (CARD_W x CARD_H card units stretched over its pixels).
     */
    fun render(
        buf: Buffer,
        frost: Frost,
        faceToPoster: Matrix,
        g: GlassStyle,
        tint: Int,
        pxPerUnit: Float,
        cellPx: Float,
        fringe: Boolean,
        /** Where the light comes from in the card's own plane (degrees, 0 = right, 90 = down). */
        lightDeg: Float = 295f,
    ): Bitmap {
        val unitsPerCell = (cellPx / pxPerUnit.coerceAtLeast(0.05f)).coerceIn(1.2f, 14f)
        val gw = ceil(CARD_W / unitsPerCell).toInt().coerceIn(12, 220)
        val gh = ceil(CARD_H / unitsPerCell).toInt().coerceIn(18, 330)
        val n = gw * gh
        if (buf.bitmap?.let { it.width != gw || it.height != gh || it.isRecycled } != false) {
            buf.bitmap?.recycle()
            buf.bitmap = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888)
        }
        if (buf.pixels.size != n) {
            buf.pixels = IntArray(n)
            buf.pre = IntArray(n)
            buf.points = FloatArray(n * 2)
            buf.bend = FloatArray(n)
            buf.rim = FloatArray(n * 4)
            buf.rimIndex = IntArray(n)
        }
        val r = CardPainter.radius(g)
        val (band, push) = lens(g)
        val cu = CARD_W / gw
        val cv = CARD_H / gh
        val ccx = CARD_W / 2f
        val ccy = CARD_H / 2f
        // depth: the middle is seen a little magnified
        val mag = 1f / 1.035f
        val nrm = FloatArray(2)
        val pts = buf.points
        val rim = buf.rim
        val rimIdx = buf.rimIndex
        var rims = 0
        var i = 0
        for (y in 0 until gh) {
            val v = (y + 0.5f) * cv
            for (x in 0 until gw) {
                val u = (x + 0.5f) * cu
                val d = max(0f, inside(u, v, CARD_W, CARD_H, r, nrm))
                val b = bendAt(d, band)
                buf.bend[i] = b
                val off = push * b
                val su = ccx + (u + nrm[0] * off - ccx) * mag
                val sv = ccy + (v + nrm[1] * off - ccy) * mag
                pts[i * 2] = su
                pts[i * 2 + 1] = sv
                if (fringe && b > 0.02f) {
                    // red bends a little more, blue a little less
                    val offR = off * 1.10f
                    val offB = off * 0.90f
                    rim[rims * 4] = ccx + (u + nrm[0] * offR - ccx) * mag
                    rim[rims * 4 + 1] = ccy + (v + nrm[1] * offR - ccy) * mag
                    rim[rims * 4 + 2] = ccx + (u + nrm[0] * offB - ccx) * mag
                    rim[rims * 4 + 3] = ccy + (v + nrm[1] * offB - ccy) * mag
                    rimIdx[rims] = i
                    rims++
                }
                i++
            }
        }
        val fromPoster = Matrix().also { frost.toPoster.invert(it) }
        val toFrost = Matrix(faceToPoster).apply { postConcat(fromPoster) }
        toFrost.mapPoints(pts, 0, pts, 0, n)
        if (rims > 0) toFrost.mapPoints(rim, 0, rim, 0, rims * 2)

        // sample, vibrancy, edge light, tint and milk
        val hsl = Gfx.toHsl(tint)
        val tintC = Gfx.hsl(hsl[0], hsl[1].coerceIn(0.2f, 0.65f), 0.62f)
        val tintA = 0.06f + 0.12f * g.opacity
        val tR = ((tintC shr 16) and 0xFF) * tintA
        val tG = ((tintC shr 8) and 0xFF) * tintA
        val tB = (tintC and 0xFF) * tintA
        val milkA = 0.24f * g.frost * g.frost
        val keep = (1f - tintA) * (1f - milkA)
        val milkR = 0xEE * milkA
        val milkG = 0xF1 * milkA
        val milkB = 0xF6 * milkA
        val sat = 1.42f
        // Fresnel: the glass reflects more light toward its rim, most on the side facing the light; a soft shade
        // just inside the rim on the far side gives the glass its volume
        val la = Math.toRadians(lightDeg.toDouble())
        val lxf = kotlin.math.cos(la).toFloat()
        val lyf = kotlin.math.sin(la).toFloat()
        val refl = g.reflection
        val fresBase = (0.10f + 0.24f * refl) * 255f
        val nrm2 = FloatArray(2)
        val pre = buf.pre
        var lumSum = 0.0
        var lumN = 0
        var rimAt = 0
        for (k in 0 until n) {
            val c = sample(frost, pts[k * 2], pts[k * 2 + 1])
            var rr = ((c shr 16) and 0xFF).toFloat()
            var gg = ((c shr 8) and 0xFF).toFloat()
            var bb = (c and 0xFF).toFloat()
            if (rimAt < rims && rimIdx[rimAt] == k) {
                rr = ((sample(frost, rim[rimAt * 4], rim[rimAt * 4 + 1]) shr 16) and 0xFF).toFloat()
                bb = (sample(frost, rim[rimAt * 4 + 2], rim[rimAt * 4 + 3]) and 0xFF).toFloat()
                rimAt++
            }
            val lum = 0.2126f * rr + 0.7152f * gg + 0.0722f * bb
            rr = lum + sat * (rr - lum)
            gg = lum + sat * (gg - lum)
            bb = lum + sat * (bb - lum)
            // light gathers in the thick rim of the glass
            val bend = buf.bend[k]
            val edge = 1.03f + 0.07f * bend
            var add = 0f
            var shade = 1f
            if (bend > 0.001f) {
                val gx = k % gw
                val gy = k / gw
                inside((gx + 0.5f) * cu, (gy + 0.5f) * cv, CARD_W, CARD_H, r, nrm2)
                val facing = nrm2[0] * lxf + nrm2[1] * lyf
                add = fresBase * bend * sqrt(bend) * (0.5f + 0.5f * max(0f, facing))
                // a soft shade where the rim curves away from the light
                val q = sqrt(bend)
                shade = 1f - 0.16f * max(0f, -facing) * (4f * q * (1f - q))
            }
            rr = ((rr * edge * keep + tR * (1f - milkA) + milkR) * shade + add).coerceIn(0f, 255f)
            gg = ((gg * edge * keep + tG * (1f - milkA) + milkG) * shade + add).coerceIn(0f, 255f)
            bb = ((bb * edge * keep + tB * (1f - milkA) + milkB) * shade + add).coerceIn(0f, 255f)
            pre[k] = (0xFF shl 24) or (rr.roundToInt() shl 16) or (gg.roundToInt() shl 8) or bb.roundToInt()
            lumSum += (0.2126f * rr + 0.7152f * gg + 0.0722f * bb) / 255f
            lumN++
        }
        val meanLum = if (lumN == 0) 0f else (lumSum / lumN).toFloat()
        val veil = veil(g.opacity, meanLum)
        val ink = Gfx.mix(0xFF0A0D13.toInt(), tint, 0.16f)
        val iR = (ink shr 16) and 0xFF
        val iG = (ink shr 8) and 0xFF
        val iB = ink and 0xFF
        val out = buf.pixels
        for (y in 0 until gh) {
            // a little heavier toward the texts at the bottom
            val a = (veil * (0.62f + 0.52f * (y + 0.5f) / gh)).coerceIn(0f, 0.86f)
            val ka = 1f - a
            val ar = iR * a
            val ag = iG * a
            val ab = iB * a
            val row = y * gw
            for (x in 0 until gw) {
                val c = pre[row + x]
                val r2 = (((c shr 16) and 0xFF) * ka + ar).roundToInt()
                val g2 = (((c shr 8) and 0xFF) * ka + ag).roundToInt()
                val b2 = ((c and 0xFF) * ka + ab).roundToInt()
                out[row + x] = (0xFF shl 24) or (r2 shl 16) or (g2 shl 8) or b2
            }
        }
        val bmp = buf.bitmap!!
        bmp.setPixels(out, 0, gw, 0, 0, gw, gh)
        return bmp
    }

    /** Bilinear sample of the frost at frost pixel ([x], [y]) (clamped at the edges). */
    private fun sample(f: Frost, x: Float, y: Float): Int {
        val fx = (x - 0.5f).coerceIn(0f, (f.w - 1).toFloat())
        val fy = (y - 0.5f).coerceIn(0f, (f.h - 1).toFloat())
        val x0 = fx.toInt()
        val y0 = fy.toInt()
        val x1 = min(x0 + 1, f.w - 1)
        val y1 = min(y0 + 1, f.h - 1)
        val ax = fx - x0
        val ay = fy - y0
        val p = f.pixels
        val c00 = p[y0 * f.w + x0]
        val c10 = p[y0 * f.w + x1]
        val c01 = p[y1 * f.w + x0]
        val c11 = p[y1 * f.w + x1]
        fun ch(shift: Int): Int {
            val a = ((c00 shr shift) and 0xFF) * (1 - ax) + ((c10 shr shift) and 0xFF) * ax
            val b = ((c01 shr shift) and 0xFF) * (1 - ax) + ((c11 shr shift) and 0xFF) * ax
            return (a * (1 - ay) + b * ay).roundToInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
