package com.auvalys.music.feature.poster.enhance

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Rows of opaque ARGB pixels to read from or write to (a Bitmap on the phone, an IntArray in tests). */
internal interface Pixels {
    val width: Int
    val height: Int

    /** Copies the [w] x [h] block at ([x], [y]) into [dst] (row after row, stride [w]). */
    fun read(dst: IntArray, x: Int, y: Int, w: Int, h: Int)

    /** Writes [src] (stride [w]) to the [w] x [h] block at ([x], [y]). */
    fun write(src: IntArray, x: Int, y: Int, w: Int, h: Int)
}

/** An IntArray as [Pixels]. */
internal class ArrayPixels(override val width: Int, override val height: Int, val data: IntArray = IntArray(width * height)) : Pixels {
    override fun read(dst: IntArray, x: Int, y: Int, w: Int, h: Int) {
        for (r in 0 until h) System.arraycopy(data, (y + r) * width + x, dst, r * w, w)
    }

    override fun write(src: IntArray, x: Int, y: Int, w: Int, h: Int) {
        for (r in 0 until h) System.arraycopy(src, r * w, data, (y + r) * width + x, w)
    }
}

/**
 * The fast enhance of a photo or video frame on the CPU (FEATURES.md 22.13), the same for the editor's still, its
 * moving preview and every exported frame:
 * 1. clean-up at the source size: an edge-keeping smoothing of the brightness by its local statistics over 5 x 5
 *    (Lee's filter: where the variance is well under [FilterParams.noise]² the pixel becomes the mean, so compression
 *    blocks and grain in flat areas go, while edges and texture stay), applied to the colour as a brightness change;
 * 2. a sharper upscale than the drawing's bilinear one: Catmull-Rom (cubic) to the size the poster shows;
 * 3. edge sharpening at that size that cannot halo: an unsharp mask of the brightness (5 x 5 binomial) held inside the
 *    3 x 3 range around the pixel (plus a small overshoot), and faded out where that range is flat, so noise and blocks
 *    are not boosted;
 * 4. a little local contrast: the brightness against a wide blur (made at an eighth of the size), most in the mid tones.
 * It works in bands of [BAND] output rows, so its buffers stay small (a few hundred kB) whatever the size, and it can
 * compute only a part of the output ([run]'s `region`, what the poster shows). One instance per thread; the buffers are
 * kept for the next frame of the same size.
 */
internal class EnhanceFilter(private val p: FilterParams) {
    // weights of the cubic resampling, per output column / row: 4 source indices and 4 fixed-point weights
    private var hKey = 0L
    private var hIdx = IntArray(0)
    private var hW = IntArray(0)
    private var vKey = 0L
    private var vIdx = IntArray(0)
    private var vW = IntArray(0)

    // buffers, grown as needed
    private var win = IntArray(0)
    private var fI = FloatArray(0)
    private var fII = FloatArray(0)
    private var fM = FloatArray(0)
    private var fC = FloatArray(0)
    private var fT = FloatArray(0)
    private var rowSum = FloatArray(0)
    private var hBuf = IntArray(0)
    private var up = IntArray(0)
    private var yUp = IntArray(0)
    private var hb = IntArray(0)
    private var rMin = IntArray(0)
    private var rMax = IntArray(0)
    private var outBand = IntArray(0)
    private var strip = IntArray(0)
    private var cmap = FloatArray(0)
    private var cmapTmp = FloatArray(0)
    private var cxI = IntArray(0)
    private var cxF = FloatArray(0)

    /**
     * Enhances [src] into [dst] (its own size: the upscale is from [src]'s size to [dst]'s). [region] (x0, y0, x1, y1
     * in [dst] pixels) limits the work to what is shown; the rest of [dst] is left as it was.
     */
    fun run(src: Pixels, dst: Pixels, region: IntArray? = null) {
        val sw = src.width
        val sh = src.height
        val dw = dst.width
        val dh = dst.height
        if (sw < 2 || sh < 2 || dw < 2 || dh < 2) return
        val ox0 = (region?.get(0) ?: 0).coerceIn(0, dw)
        val oy0 = (region?.get(1) ?: 0).coerceIn(0, dh)
        val ox1 = (region?.get(2) ?: dw).coerceIn(ox0, dw)
        val oy1 = (region?.get(3) ?: dh).coerceIn(oy0, dh)
        if (ox1 - ox0 < 1 || oy1 - oy0 < 1) return
        weights(sw, dw, horizontal = true)
        weights(sh, dh, horizontal = false)
        clarityMap(src)
        val ow = ox1 - ox0
        // what the sharpening of the region needs of the upscaled picture: 2 more pixels on every side
        val ux0 = max(0, ox0 - 2)
        val ux1 = min(dw, ox1 + 2)
        val uw = ux1 - ux0
        // the source columns of those (cubic taps), and the smoothing's margin around them; the same size needs no taps
        val same = sw == dw && sh == dh
        val sx0 = if (same) ux0 else hIdx[4 * ux0]
        val sx1 = if (same) ux1 else hIdx[4 * (ux1 - 1) + 3] + 1
        val wx0 = max(0, sx0 - MARGIN)
        val wx1 = min(sw, sx1 + MARGIN)
        val ww = wx1 - wx0
        columnsOfClarity(ox0, ow, dw)
        var by = oy0
        while (by < oy1) {
            val be = min(by + BAND, oy1)
            val uy0 = max(0, by - 2)
            val uy1 = min(dh, be + 2)
            val uh = uy1 - uy0
            val sy0 = if (same) uy0 else vIdx[4 * uy0]
            val sy1 = if (same) uy1 else vIdx[4 * (uy1 - 1) + 3] + 1
            val wy0 = max(0, sy0 - MARGIN)
            val wy1 = min(sh, sy1 + MARGIN)
            val wh = wy1 - wy0
            // 1. the source window, cleaned up
            win = grow(win, ww * wh)
            src.read(win, wx0, wy0, ww, wh)
            if (p.noise > 0f) denoise(ww, wh)
            up = grow(up, uh * uw)
            if (same) {
                // no upscale: the cleaned rows themselves
                for (y in uy0 until uy1) System.arraycopy(win, (y - wy0) * ww + (ux0 - wx0), up, (y - uy0) * uw, uw)
            } else {
                upscale(ww, wy0, wx0, sy0, sy1, ux0, ux1, uw, uy0, uy1)
            }
            // 3 + 4. sharpening and local contrast for the band's rows
            val bh = be - by
            outBand = grow(outBand, bh * ow)
            sharpen(uw, uh, ux0, uy0, ox0, ow, by, be, dh)
            dst.write(outBand, ox0, by, ow, bh)
            by = be
        }
    }

    /** 2. cubic upscale of the cleaned window: across (source rows [sy0, sy1)), then down (upscaled rows [uy0, uy1)). */
    private fun upscale(ww: Int, wy0: Int, wx0: Int, sy0: Int, sy1: Int, ux0: Int, ux1: Int, uw: Int, uy0: Int, uy1: Int) {
        val hRows = sy1 - sy0
        hBuf = grow(hBuf, hRows * uw)
        for (r in 0 until hRows) {
            val srow = (sy0 + r - wy0) * ww - wx0
            val orow = r * uw - ux0
            for (x in ux0 until ux1) {
                val k = 4 * x
                hBuf[orow + x] = mix4(win[srow + hIdx[k]], win[srow + hIdx[k + 1]], win[srow + hIdx[k + 2]], win[srow + hIdx[k + 3]], hW[k], hW[k + 1], hW[k + 2], hW[k + 3])
            }
        }
        for (y in uy0 until uy1) {
            val k = 4 * y
            val r0 = (vIdx[k] - sy0) * uw
            val r1 = (vIdx[k + 1] - sy0) * uw
            val r2 = (vIdx[k + 2] - sy0) * uw
            val r3 = (vIdx[k + 3] - sy0) * uw
            val w0 = vW[k]
            val w1 = vW[k + 1]
            val w2 = vW[k + 2]
            val w3 = vW[k + 3]
            val orow = (y - uy0) * uw
            for (x in 0 until uw) up[orow + x] = mix4(hBuf[r0 + x], hBuf[r1 + x], hBuf[r2 + x], hBuf[r3 + x], w0, w1, w2, w3)
        }
    }

    // ---- 1. the edge-keeping smoothing (local statistics: mean + v / (v + noise²) x (pixel - mean)) ----------------

    private fun denoise(w: Int, h: Int) {
        val n = w * h
        fI = growF(fI, n)
        fII = growF(fII, n)
        fM = growF(fM, n)
        fC = growF(fC, n)
        fT = growF(fT, n)
        val I = fI
        val II = fII
        for (i in 0 until n) {
            val c = win[i]
            val y = 0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)
            I[i] = y
            II[i] = y * y
        }
        box(I, fM, w, h)
        box(II, fC, w, h)
        val e2 = p.noise * p.noise
        for (i in 0 until n) {
            val m = fM[i]
            val v = max(0f, fC[i] - m * m)
            val y = I[i]
            // a pixel in a busy area (variance well over the noise level) stays, in a flat one it becomes the mean
            val d = (m + v / (v + e2) * (y - m) - y).roundToInt()
            if (d == 0) continue
            val c = win[i]
            val r = clamp(((c shr 16) and 0xFF) + d)
            val g = clamp(((c shr 8) and 0xFF) + d)
            val b = clamp((c and 0xFF) + d)
            win[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    /** A box mean of radius [R] (edges clamped) of [src] into [dst], both [w] x [h]. */
    private fun box(src: FloatArray, dst: FloatArray, w: Int, h: Int) {
        val k = 1f / (2 * R + 1)
        // across, into fT
        for (y in 0 until h) {
            val o = y * w
            var s = 0f
            for (d in -R..R) s += src[o + (d.coerceIn(0, w - 1))]
            for (x in 0 until w) {
                fT[o + x] = s * k
                s += src[o + min(x + R + 1, w - 1)] - src[o + max(x - R, 0)]
            }
        }
        // down, a running sum of whole rows
        rowSum = growF(rowSum, w)
        val rs = rowSum
        java.util.Arrays.fill(rs, 0, w, 0f)
        for (d in -R..R) {
            val o = d.coerceIn(0, h - 1) * w
            for (x in 0 until w) rs[x] += fT[o + x]
        }
        for (y in 0 until h) {
            val o = y * w
            for (x in 0 until w) dst[o + x] = rs[x] * k
            val add = min(y + R + 1, h - 1) * w
            val sub = max(y - R, 0) * w
            for (x in 0 until w) rs[x] += fT[add + x] - fT[sub + x]
        }
    }

    // ---- 2. cubic resampling ---------------------------------------------------------------------------------------

    /** Catmull-Rom taps (4 indices and fixed-point weights summing to [ONE]) of every output column or row. */
    private fun weights(sn: Int, dn: Int, horizontal: Boolean) {
        val key = (sn.toLong() shl 32) or dn.toLong()
        if (horizontal && key == hKey) return
        if (!horizontal && key == vKey) return
        val idx = IntArray(4 * dn)
        val wt = IntArray(4 * dn)
        val scale = sn / dn.toDouble()
        for (o in 0 until dn) {
            val x = (o + 0.5) * scale - 0.5
            val i = kotlin.math.floor(x).toInt()
            val t = x - i
            val t2 = t * t
            val t3 = t2 * t
            val w0 = (-t3 + 2 * t2 - t) / 2
            val w1 = (3 * t3 - 5 * t2 + 2) / 2
            val w2 = (-3 * t3 + 4 * t2 + t) / 2
            val iw0 = (w0 * ONE).roundToInt()
            val iw1 = (w1 * ONE).roundToInt()
            val iw2 = (w2 * ONE).roundToInt()
            val iw3 = ONE - iw0 - iw1 - iw2
            for (k in 0..3) idx[4 * o + k] = (i - 1 + k).coerceIn(0, sn - 1)
            wt[4 * o] = iw0
            wt[4 * o + 1] = iw1
            wt[4 * o + 2] = iw2
            wt[4 * o + 3] = iw3
        }
        if (horizontal) {
            hKey = key
            hIdx = idx
            hW = wt
        } else {
            vKey = key
            vIdx = idx
            vW = wt
        }
    }

    // ---- 3 + 4. sharpening and local contrast ---------------------------------------------------------------------

    private fun sharpen(uw: Int, uh: Int, ux0: Int, uy0: Int, ox0: Int, ow: Int, by: Int, be: Int, dh: Int) {
        val n = uw * uh
        yUp = grow(yUp, n)
        hb = grow(hb, n)
        rMin = grow(rMin, n)
        rMax = grow(rMax, n)
        val Y = yUp
        for (i in 0 until n) {
            val c = up[i]
            Y[i] = (77 * ((c shr 16) and 0xFF) + 150 * ((c shr 8) and 0xFF) + 29 * (c and 0xFF) + 128) shr 8
        }
        // across: binomial 1 4 6 4 1, and the 3-wide min / max
        for (r in 0 until uh) {
            val o = r * uw
            for (x in 0 until uw) {
                val a = Y[o + max(x - 2, 0)]
                val b = Y[o + max(x - 1, 0)]
                val c = Y[o + x]
                val d = Y[o + min(x + 1, uw - 1)]
                val e = Y[o + min(x + 2, uw - 1)]
                hb[o + x] = a + 4 * b + 6 * c + 4 * d + e
                rMin[o + x] = min(b, min(c, d))
                rMax[o + x] = max(b, max(c, d))
            }
        }
        val amount = p.sharpen
        val over = p.overshoot
        val clar = p.clarity
        val span = FilterParams.FLAT_HIGH - FilterParams.FLAT_LOW
        val cw = cmapW
        val chh = cmapH
        for (y in by until be) {
            val r = y - uy0
            val rm2 = max(r - 2, 0) * uw
            val rm1 = max(r - 1, 0) * uw
            val r0 = r * uw
            val rp1 = min(r + 1, uh - 1) * uw
            val rp2 = min(r + 2, uh - 1) * uw
            // the clarity map's row for this output row
            val cy = ((y + 0.5f) * chh / dh - 0.5f).coerceIn(0f, (chh - 1).toFloat())
            val cyi = min(cy.toInt(), chh - 1)
            val cyn = min(cyi + 1, chh - 1)
            val fy = cy - cyi
            val orow = (y - by) * ow
            for (j in 0 until ow) {
                val x = ox0 + j - ux0
                val yc = Y[r0 + x]
                val blur = (hb[rm2 + x] + 4 * hb[rm1 + x] + 6 * hb[r0 + x] + 4 * hb[rp1 + x] + hb[rp2 + x]) * (1f / 256f)
                val mn = min(rMin[rm1 + x], min(rMin[r0 + x], rMin[rp1 + x]))
                val mx = max(rMax[rm1 + x], max(rMax[r0 + x], rMax[rp1 + x]))
                val range = (mx - mn).toFloat()
                var g = ((range - FilterParams.FLAT_LOW) / span).coerceIn(0f, 1f)
                g = g * g * (3 - 2 * g) * amount
                var s = yc + g * (yc - blur)
                val lo = mn - over * range
                val hi = mx + over * range
                if (s < lo) s = lo else if (s > hi) s = hi
                if (clar > 0f) {
                    val cxi = cxI[j]
                    val cxn = min(cxi + 1, cw - 1)
                    val fx = cxF[j]
                    val top = cmap[cyi * cw + cxi] * (1 - fx) + cmap[cyi * cw + cxn] * fx
                    val bot = cmap[cyn * cw + cxi] * (1 - fx) + cmap[cyn * cw + cxn] * fx
                    val wide = top + (bot - top) * fy
                    val t = yc * (2f / 255f) - 1f
                    s += clar * (yc - wide) * (1f - t * t)
                }
                val d = (s - yc).roundToInt()
                val c = up[r0 + x]
                outBand[orow + j] =
                    if (d == 0) {
                        c
                    } else {
                        (0xFF shl 24) or (clamp(((c shr 16) and 0xFF) + d) shl 16) or (clamp(((c shr 8) and 0xFF) + d) shl 8) or clamp((c and 0xFF) + d)
                    }
            }
        }
    }

    private var cmapW = 1
    private var cmapH = 1

    /** The brightness at an eighth of the size, blurred (two boxes of radius 2): the wide surroundings for clarity. */
    private fun clarityMap(src: Pixels) {
        val sw = src.width
        val sh = src.height
        val cw = max(1, (sw + 7) / 8)
        val ch = max(1, (sh + 7) / 8)
        cmapW = cw
        cmapH = ch
        cmap = growF(cmap, cw * ch)
        cmapTmp = growF(cmapTmp, cw * ch)
        if (p.clarity <= 0f) return
        java.util.Arrays.fill(cmap, 0, cw * ch, 0f)
        val counts = FloatArray(cw * ch)
        strip = grow(strip, sw * 8)
        var y0 = 0
        while (y0 < sh) {
            val rows = min(8, sh - y0)
            src.read(strip, 0, y0, sw, rows)
            val cy = y0 / 8
            for (r in 0 until rows) {
                val o = r * sw
                for (x in 0 until sw) {
                    val c = strip[o + x]
                    cmap[cy * cw + x / 8] += 0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)
                    counts[cy * cw + x / 8] += 1f
                }
            }
            y0 += 8
        }
        for (i in 0 until cw * ch) cmap[i] = if (counts[i] > 0f) cmap[i] / counts[i] else 0f
        repeat(2) { smallBox(cw, ch) }
    }

    private fun smallBox(w: Int, h: Int) {
        val k = 1f / 5f
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f
            for (d in -2..2) s += cmap[y * w + (x + d).coerceIn(0, w - 1)]
            cmapTmp[y * w + x] = s * k
        }
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f
            for (d in -2..2) s += cmapTmp[(y + d).coerceIn(0, h - 1) * w + x]
            cmap[y * w + x] = s * k
        }
    }

    private fun columnsOfClarity(ox0: Int, ow: Int, dw: Int) {
        cxI = grow(cxI, ow)
        cxF = growF(cxF, ow)
        for (j in 0 until ow) {
            val cx = ((ox0 + j + 0.5f) * cmapW / dw - 0.5f).coerceIn(0f, (cmapW - 1).toFloat())
            val i = min(cx.toInt(), cmapW - 1)
            cxI[j] = i
            cxF[j] = cx - i
        }
    }

    companion object {
        /** Output rows per band. */
        const val BAND = 64

        /** Radius of the smoothing's box (5 x 5); it needs [MARGIN] rows and columns around a window. */
        private const val R = 2
        private const val MARGIN = R

        private const val ONE = 4096

        private fun clamp(v: Int): Int = if (v < 0) 0 else if (v > 255) 255 else v

        private fun mix4(a: Int, b: Int, c: Int, d: Int, wa: Int, wb: Int, wc: Int, wd: Int): Int {
            val r = (((a shr 16) and 0xFF) * wa + ((b shr 16) and 0xFF) * wb + ((c shr 16) and 0xFF) * wc + ((d shr 16) and 0xFF) * wd + ONE / 2) shr 12
            val g = (((a shr 8) and 0xFF) * wa + ((b shr 8) and 0xFF) * wb + ((c shr 8) and 0xFF) * wc + ((d shr 8) and 0xFF) * wd + ONE / 2) shr 12
            val bl = ((a and 0xFF) * wa + (b and 0xFF) * wb + (c and 0xFF) * wc + (d and 0xFF) * wd + ONE / 2) shr 12
            return (0xFF shl 24) or (clamp(r) shl 16) or (clamp(g) shl 8) or clamp(bl)
        }

        private fun grow(a: IntArray, n: Int): IntArray = if (a.size >= n) a else IntArray(n + n / 4)

        private fun growF(a: FloatArray, n: Int): FloatArray = if (a.size >= n) a else FloatArray(n + n / 4)
    }
}
