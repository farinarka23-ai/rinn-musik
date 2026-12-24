package com.auvalys.music.feature.poster.cutout

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The plain maths of the photo cut-out (FEATURES.md 22.3), unit-tested:
 * - [combine]: the network sees the photo and its mirror image; a part is person only as far as both runs agree
 *   (their geometric mean), so a part it is unsure about (a faded copy of a figure in the background, a shadow, a dark
 *   patch) drops out while the person itself, seen the same both ways, stays;
 * - [tidy]: loose specks away from the person go and small holes inside it are closed;
 * - [edgeColours]: the colours of the soft edge without the old background (no light or dark seam where the person
 *   stands over a card), from the compositing rule picture = alpha x person + (1 - alpha) x background, with the
 *   person's and the background's colours near each edge estimated from the solid pixels around it.
 */
object PhotoMatte {
    /** A loose piece smaller than this share of the picture (and than a quarter of the biggest piece) goes. */
    const val SPECK = 0.004f

    /** A hole inside the person smaller than this share of the picture is closed. */
    const val HOLE = 0.001f

    /**
     * The matte (0..255, the photo's edge rule: under 8 % -> 0, over 96 % solid) of two network runs of [w] x [h]:
     * [a] on the photo, [mirrored] on its mirror image (left and right swapped). Returns how many pixels are mostly
     * person.
     */
    fun combine(a: FloatArray, mirrored: FloatArray, w: Int, h: Int, out: ByteArray): Int {
        var covered = 0
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val i = row + x
                val v = sqrt(edgeRule(a[i]) * edgeRule(mirrored[row + w - 1 - x]))
                val b = (v * 255f).roundToInt().coerceIn(0, 255)
                if (b > 127) covered++
                out[i] = b.toByte()
            }
        }
        return covered
    }

    private fun edgeRule(v: Float): Float =
        when {
            v < 0.08f -> 0f
            v > 0.96f -> 1f
            else -> (v - 0.08f) / 0.88f
        }

    /**
     * Removes loose pieces of person (8-connected, value over half) smaller than [SPECK] of the picture and a quarter of
     * the biggest piece, with their soft rim, and closes holes (4-connected background not touching the border) smaller
     * than [HOLE]. Returns how many pixels changed.
     */
    fun tidy(m: ByteArray, w: Int, h: Int): Int {
        val n = w * h
        if (n == 0) return 0
        val label = IntArray(n)
        val stack = IntArray(n)
        var changed = 0
        // the person's pieces
        val sizes = ArrayList<Int>()
        for (i in 0 until n) {
            if (label[i] != 0 || u(m[i]) <= 127) continue
            sizes += fill(m, w, h, i, sizes.size + 1, label, stack, person = true, eight = true)
        }
        if (sizes.size > 1) {
            val biggest = sizes.max()
            val drop = BooleanArray(sizes.size + 1) { k -> k > 0 && sizes[k - 1] < SPECK * n && sizes[k - 1] < biggest / 4 }
            if (drop.any { it }) {
                for (i in 0 until n) {
                    if (drop[label[i]]) {
                        m[i] = 0
                        changed++
                    }
                }
                // their soft rim (under half) within 2 px of a dropped piece, away from a kept piece
                val rim = ByteArray(n)
                for (y in 0 until h) for (x in 0 until w) {
                    val i = y * w + x
                    if (!drop[label[i]]) continue
                    for (dy in -2..2) for (dx in -2..2) {
                        val yy = y + dy
                        val xx = x + dx
                        if (yy in 0 until h && xx in 0 until w) rim[yy * w + xx] = 1
                    }
                }
                for (i in 0 until n) {
                    if (rim[i].toInt() == 1 && label[i] == 0 && m[i].toInt() != 0) {
                        m[i] = 0
                        changed++
                    }
                }
            }
        }
        // holes: background pieces that do not reach the border
        label.fill(0)
        val holes = ArrayList<Int>()
        for (i in 0 until n) {
            if (label[i] != 0 || u(m[i]) > 127) continue
            holes += fill(m, w, h, i, holes.size + 1, label, stack, person = false, eight = false)
        }
        val close = BooleanArray(holes.size + 1) { k -> k > 0 && holes[k - 1] < HOLE * n }
        for (x in 0 until w) {
            close[label[x]] = false
            close[label[(h - 1) * w + x]] = false
        }
        for (y in 0 until h) {
            close[label[y * w]] = false
            close[label[y * w + w - 1]] = false
        }
        for (i in 0 until n) {
            if (close[label[i]]) {
                m[i] = 255.toByte()
                changed++
            }
        }
        return changed
    }

    private fun u(b: Byte) = b.toInt() and 0xFF

    /** Flood-fills the piece at [start] with [id]; returns its size. */
    private fun fill(m: ByteArray, w: Int, h: Int, start: Int, id: Int, label: IntArray, stack: IntArray, person: Boolean, eight: Boolean): Int {
        var top = 0
        stack[top++] = start
        label[start] = id
        var size = 0
        while (top > 0) {
            val i = stack[--top]
            size++
            val x = i % w
            val y = i / w
            for (dy in -1..1) for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                if (!eight && dx != 0 && dy != 0) continue
                val xx = x + dx
                val yy = y + dy
                if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue
                val j = yy * w + xx
                if (label[j] != 0) continue
                if ((u(m[j]) > 127) != person) continue
                label[j] = id
                stack[top++] = j
            }
        }
        return size
    }

    /**
     * The person's and the background's colours near the edge, worked out on a small copy ([sw] x [sh] ARGB [px] with
     * its matte [alpha]): the average of the solid person pixels (and of the clear background pixels) within [radius]
     * small pixels. Returns two packed RGB arrays (person, background); a pixel with no solid neighbours keeps its
     * own colour.
     */
    fun nearColours(px: IntArray, alpha: ByteArray, sw: Int, sh: Int, radius: Int): Pair<IntArray, IntArray> {
        val n = sw * sh
        val person = IntArray(n)
        val back = IntArray(n)
        val r = IntArray(n)
        val g = IntArray(n)
        val b = IntArray(n)
        val wt = IntArray(n)
        val tmp = IntArray(n)
        for (pass in 0..1) {
            for (i in 0 until n) {
                val a = u(alpha[i])
                val on = if (pass == 0) a >= 243 else a <= 12
                val k = if (on) 1024 else 0
                val c = px[i]
                r[i] = ((c shr 16) and 0xFF) * k
                g[i] = ((c shr 8) and 0xFF) * k
                b[i] = (c and 0xFF) * k
                wt[i] = k
            }
            MatteOps.box(r, sw, sh, radius, tmp)
            MatteOps.box(g, sw, sh, radius, tmp)
            MatteOps.box(b, sw, sh, radius, tmp)
            MatteOps.box(wt, sw, sh, radius, tmp)
            val out = if (pass == 0) person else back
            for (i in 0 until n) {
                val k = wt[i]
                out[i] =
                    if (k <= 0) {
                        px[i] and 0xFFFFFF
                    } else {
                        (min(255, (r[i] + k / 2) / k) shl 16) or (min(255, (g[i] + k / 2) / k) shl 8) or min(255, (b[i] + k / 2) / k)
                    }
            }
        }
        return person to back
    }

    /** Bilinear sample of a packed RGB [w] x [h] picture at (x, y) in its pixels (centres at +0.5), as r, g, b into [out]. */
    fun sample(rgb: IntArray, w: Int, h: Int, x: Float, y: Float, out: FloatArray) {
        val fx = (x - 0.5f).coerceIn(0f, (w - 1).toFloat())
        val fy = (y - 0.5f).coerceIn(0f, (h - 1).toFloat())
        val x0 = fx.toInt()
        val y0 = fy.toInt()
        val x1 = min(w - 1, x0 + 1)
        val y1 = min(h - 1, y0 + 1)
        val tx = fx - x0
        val ty = fy - y0
        val c00 = rgb[y0 * w + x0]
        val c10 = rgb[y0 * w + x1]
        val c01 = rgb[y1 * w + x0]
        val c11 = rgb[y1 * w + x1]
        for (ch in 0..2) {
            val s = 16 - 8 * ch
            val a = ((c00 shr s) and 0xFF) + (((c10 shr s) and 0xFF) - ((c00 shr s) and 0xFF)) * tx
            val bb = ((c01 shr s) and 0xFF) + (((c11 shr s) and 0xFF) - ((c01 shr s) and 0xFF)) * tx
            out[ch] = a + (bb - a) * ty
        }
    }

    /**
     * The colour of an edge pixel [c] (packed RGB) with matte [a] (1..254) once the old background is taken out:
     * person = (picture - (1 - alpha) x background) / alpha, trusted more the more solid the pixel is, else the nearby
     * person colour [near] ([back] the nearby background colour; both r, g, b).
     */
    fun edgeColour(c: Int, a: Int, near: FloatArray, back: FloatArray): Int {
        val al = a / 255f
        val t = ((al - 0.25f) / 0.5f).coerceIn(0f, 1f)
        var out = 0
        for (ch in 0..2) {
            val s = 16 - 8 * ch
            val p = ((c shr s) and 0xFF).toFloat()
            val solved = ((p - (1f - al) * back[ch]) / max(al, 0.001f)).coerceIn(0f, 255f)
            val v = near[ch] + (solved - near[ch]) * t
            out = out or (v.roundToInt().coerceIn(0, 255) shl s)
        }
        return out
    }
}
