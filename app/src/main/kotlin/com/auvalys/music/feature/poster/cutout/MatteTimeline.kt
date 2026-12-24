package com.auvalys.music.feature.poster.cutout

import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pixel work on mattes (one byte of alpha per pixel, 0 = background, 255 = person) for the video cut-out
 * (FEATURES.md 22.3 and 22.12). Plain JVM code (unit-tested).
 */
object MatteOps {
    /**
     * The network's matte (0..1) as bytes with the photo's edge rule (22.3): under 8 % becomes 0, over 96 % solid,
     * between stretched. Returns how many pixels are mostly person (over half).
     */
    fun fromNetwork(matte: FloatArray, out: ByteArray, n: Int = out.size): Int {
        var covered = 0
        for (i in 0 until n) {
            val a = matte[i]
            val v =
                when {
                    a < 0.08f -> 0
                    a > 0.96f -> 255
                    else -> ((a - 0.08f) / 0.88f * 255f).roundToInt().coerceIn(0, 255)
                }
            if (v > 127) covered++
            out[i] = v.toByte()
        }
        return covered
    }

    /** [a] towards [b] by [t] (0..1). */
    fun lerp(a: ByteArray, b: ByteArray, t: Float, out: ByteArray) {
        val k = (t.coerceIn(0f, 1f) * 256f).roundToInt()
        for (i in out.indices) {
            val x = a[i].toInt() and 0xFF
            val y = b[i].toInt() and 0xFF
            out[i] = (x + (((y - x) * k + 128) shr 8)).toByte()
        }
    }

    /** The brightness (0..255) of [n] ARGB pixels, for the picture-change test of [MatteTimeline]. */
    fun luma(px: IntArray, out: ByteArray, n: Int = out.size) {
        for (i in 0 until n) {
            val c = px[i]
            // 0.299 R + 0.587 G + 0.114 B in 256ths
            out[i] = ((((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29 + 128) shr 8).toByte()
        }
    }

    /**
     * How many pixels of two [w] x [h] pictures changed brightness by more than [threshold] steps, counted in blocks of
     * 2 x 2 pixels (their average; fine texture and the jagged edges of a scaled frame do not count).
     */
    fun moved(a: ByteArray, b: ByteArray, w: Int, h: Int, threshold: Int = 24): Int {
        var n = 0
        var y = 0
        while (y + 1 < h) {
            var x = 0
            while (x + 1 < w) {
                val i = y * w + x
                val sa = (a[i].toInt() and 0xFF) + (a[i + 1].toInt() and 0xFF) + (a[i + w].toInt() and 0xFF) + (a[i + w + 1].toInt() and 0xFF)
                val sb = (b[i].toInt() and 0xFF) + (b[i + 1].toInt() and 0xFF) + (b[i + w].toInt() and 0xFF) + (b[i + w + 1].toInt() and 0xFF)
                if (abs(sa - sb) > threshold * 4) n += 4
                x += 2
            }
            y += 2
        }
        return n
    }

    /**
     * The final edge (instead of the photo's colour pull, too slow for every video frame): the soft rim is pulled in a
     * little and given a smooth S-curve, so less of the old background shows where the person stands over a card.
     */
    fun edge(src: ByteArray, out: ByteArray) {
        for (i in out.indices) out[i] = EDGE[src[i].toInt() and 0xFF]
    }

    private val EDGE =
        ByteArray(256) { v ->
            val x = ((v / 255f - 0.16f) / 0.74f).coerceIn(0f, 1f)
            (x * x * (3f - 2f * x) * 255f).roundToInt().toByte()
        }

    /**
     * Pulls the matte in by one pixel (the smallest value of each 3 x 3 neighbourhood): its soft rim then lies on the
     * person instead of the old background, so no light seam shows where the person stands over a card (the video's
     * stand-in for the photo's colour pull).
     */
    fun erode(src: ByteArray, w: Int, h: Int, out: ByteArray) {
        for (y in 0 until h) {
            val y0 = max(0, y - 1)
            val y1 = min(h - 1, y + 1)
            for (x in 0 until w) {
                val x0 = max(0, x - 1)
                val x1 = min(w - 1, x + 1)
                var m = 255
                for (yy in y0..y1) {
                    val row = yy * w
                    for (xx in x0..x1) {
                        val v = src[row + xx].toInt() and 0xFF
                        if (v < m) m = v
                    }
                }
                out[y * w + x] = m.toByte()
            }
        }
    }

    /**
     * A soft blur of a [w] x [h] matte (three box passes each way, about a Gaussian of [sigma] px), for the person's
     * shadow. [a] and [tmp] must each hold w x h values.
     */
    fun blur(src: ByteArray, w: Int, h: Int, sigma: Float, out: ByteArray, a: IntArray, tmp: IntArray) {
        val r = boxRadius(sigma)
        val n = w * h
        if (r <= 0) {
            System.arraycopy(src, 0, out, 0, n)
            return
        }
        for (i in 0 until n) a[i] = src[i].toInt() and 0xFF
        repeat(3) {
            boxRows(a, tmp, w, h, r)
            boxCols(tmp, a, w, h, r)
        }
        for (i in 0 until n) out[i] = a[i].coerceIn(0, 255).toByte()
    }

    /** One box average of radius [r] of [a] (w x h) in place; [tmp] holds w x h values. */
    fun box(a: IntArray, w: Int, h: Int, r: Int, tmp: IntArray) {
        if (r <= 0) return
        boxRows(a, tmp, w, h, r)
        boxCols(tmp, a, w, h, r)
    }

    /** The box radius whose three passes give about a Gaussian of [sigma] (variance r (r + 1) for three passes). */
    fun boxRadius(sigma: Float): Int = if (sigma <= 0.3f) 0 else (sqrt(sigma * sigma + 0.25f) - 0.5f).roundToInt().coerceAtLeast(1)

    internal fun boxRows(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val span = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var sum = 0
            // edges repeat the outermost value
            for (k in -r..r) sum += src[row + k.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                dst[row + x] = (sum + span / 2) / span
                sum += src[row + min(w - 1, x + r + 1)] - src[row + max(0, x - r)]
            }
        }
    }

    internal fun boxCols(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val span = 2 * r + 1
        for (x in 0 until w) {
            var sum = 0
            for (k in -r..r) sum += src[k.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                dst[y * w + x] = (sum + span / 2) / span
                sum += src[min(h - 1, y + r + 1) * w + x] - src[max(0, y - r) * w + x]
            }
        }
    }

    /** A matte packed for the disk (it is mostly 0 and 255, so it shrinks to a few percent). */
    fun pack(src: ByteArray, deflater: Deflater, out: java.io.ByteArrayOutputStream): ByteArray {
        deflater.reset()
        deflater.setInput(src)
        deflater.finish()
        out.reset()
        val buf = ByteArray(16 * 1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Unpacks [length] bytes of [packed] into [out] (exactly out.size bytes); false when it does not fit. */
    fun unpack(packed: ByteArray, length: Int, inflater: Inflater, out: ByteArray): Boolean {
        inflater.reset()
        inflater.setInput(packed, 0, length)
        var n = 0
        while (n < out.size && !inflater.finished()) {
            val got = inflater.inflate(out, n, out.size - n)
            if (got == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            n += got
        }
        return n == out.size
    }
}


/**
 * Turns the network's mattes of some frames into a steady matte for every frame (FEATURES.md 22.12). The network, run on
 * each video frame on its own, changes its mind from frame to frame about unclear parts (a faded copy of the figure in
 * the background, dark shadows, a glow): over a still background such a part comes and goes, and a card behind it
 * pops in and out. So the matte may only change where the picture changes:
 * - every frame's brightness is compared with the picture at the moment each pixel's matte was last set; where it
 *   changed (the person moved), the matte follows the network at once (the middle of 5 runs around the frame, which
 *   drops a run that lost an arm without lagging behind real movement);
 * - where the picture stayed, the matte holds; it only becomes person when the network said so in at least 3 of 4 runs
 *   over about a second around the frame ([LONG] runs each side), and stops being person when it said so in half or
 *   fewer: a part the network is unsure about stays out, steadily, instead of flickering;
 * - it starts from [prior] (the high-quality cut-out of the part's first frame, the poster's still) or, without one,
 *   from the network, with that rule applied at once.
 * Then the edge is pulled in by a pixel and given a smooth S-curve. The frames' pictures come in through [frame] (every
 * frame, in order), the network's mattes through [add] (some frames, in order); frames come out in order through [emit]
 * (index, matte; the array is reused after the call) about [LONG] runs behind. Plain JVM code (unit-tested).
 */
class MatteTimeline(private val w: Int, private val h: Int, private val prior: ByteArray? = null, private val emit: (Int, ByteArray) -> Unit) {
    companion object {
        /** Network runs each side for the middle value that is followed where the picture moves. */
        const val SHORT = 2

        /** Network runs each side over which the network's opinion is counted where the picture stays. */
        const val LONG = 8

        /** Where the picture stays, a part becomes person when at least this share of the runs said so... */
        const val ON = 0.75f

        /** ...and stops being person when at most this share said so. */
        const val OFF = 0.5f

        /** How far such a change moves per frame (a short fade instead of a jump). */
        const val RATE = 0.3f

        /** Brightness change (0..255, averaged over 5 x 5 pixels) under which the picture counts as unchanged... */
        const val CALM = 4f

        /** ...and from which the matte follows the network fully. */
        const val MOVE = 14f
    }

    private val size = w * h

    private class Key(val index: Int, val raw: ByteArray)

    private class Picture(val index: Int, val luma: ByteArray)

    // the network's mattes still needed (keys[k] is run number first + k)
    private val keys = ArrayList<Key>()
    private var first = 0
    private var added = 0

    // the next run whose middle value and count are worked out
    private var centre = 0

    // per pixel: how many runs of the window [winLo, winHi) said person (at most 2 LONG + 1)
    private val count = ByteArray(size)
    private var winLo = 0
    private var winHi = 0

    private val pictures = ArrayDeque<Picture>()
    private var lastPicture = -1

    // the last two runs worked out: frame index, middle value, share that said person (0..255)
    private var prevIndex = -1
    private var prevMedian = ByteArray(size)
    private var prevShare = ByteArray(size)
    private var curMedian = ByteArray(size)
    private var curShare = ByteArray(size)

    // the matte and the picture each pixel's matte was set at
    private val state = FloatArray(size)
    private val ref = FloatArray(size)
    private var started = false

    private val target = ByteArray(size)
    private val share = ByteArray(size)
    private val y = IntArray(size)
    private val d = IntArray(size)
    private val tmp = IntArray(size)
    private val rounded = ByteArray(size)
    private val eroded = ByteArray(size)
    private val out = ByteArray(size)
    private val sorted = IntArray(2 * SHORT + 1)
    private var next = 0
    private var finished = false

    /** Frames emitted so far. */
    val emitted: Int get() = next

    /** The picture of frame [index] (its brightness at the matte's size; every frame, in order). Kept, not copied. */
    fun frame(index: Int, luma: ByteArray) {
        check(!finished) { "finished" }
        require(luma.size == size) { "wrong size" }
        require(index > lastPicture) { "frames must come in order" }
        pictures.addLast(Picture(index, luma))
        lastPicture = index
    }

    /** The network's matte of frame [index] (later than the last one added). [raw] is kept, not copied. */
    fun add(index: Int, raw: ByteArray) {
        check(!finished) { "finished" }
        require(raw.size == size) { "wrong size" }
        require(keys.isEmpty() || index > keys.last().index) { "frames must come in order" }
        keys += Key(index, raw)
        added++
        while (centre + LONG < added) ready(centre++)
    }

    /** No more mattes; frames up to [lastIndex] are emitted (after the last matte they hold it). */
    fun finish(lastIndex: Int) {
        if (finished) return
        finished = true
        if (added == 0) return
        while (centre < added) ready(centre++)
        while (next <= lastIndex) push(next, prevMedian, prevShare, prevMedian, prevShare, 0f)
    }

    private fun key(n: Int): Key = keys[n - first]

    /** Run [c]'s middle value and share; then the frames up to its own are emitted. */
    private fun ready(c: Int) {
        // the window of counted runs moves to [c - LONG, c + LONG]
        val lo = max(0, c - LONG)
        val hi = min(added, c + LONG + 1)
        while (winHi < hi) count(key(winHi++).raw, 1)
        while (winLo < lo) count(key(winLo++).raw, -1)
        val n = winHi - winLo
        for (i in 0 until size) curShare[i] = (((count[i].toInt() and 0xFF) * 255 + n / 2) / n).toByte()
        median(c)
        val k = key(c)
        if (prevIndex < 0) {
            // frames before the first run take it
            while (next < k.index) push(next, curMedian, curShare, curMedian, curShare, 0f)
        } else {
            val span = (k.index - prevIndex).toFloat()
            while (next < k.index) push(next, prevMedian, prevShare, curMedian, curShare, (next - prevIndex) / span)
        }
        prevIndex = k.index
        prevMedian = curMedian.also { curMedian = prevMedian }
        prevShare = curShare.also { curShare = prevShare }
        // runs that left the window (and the middle values) are not needed any more
        while (first < winLo && first < c + 1 - SHORT) {
            keys.removeAt(0)
            first++
        }
    }

    private fun count(raw: ByteArray, by: Int) {
        for (i in 0 until size) if ((raw[i].toInt() and 0xFF) >= 128) count[i] = (count[i] + by).toByte()
    }

    /** The middle value of the runs [c - SHORT, c + SHORT] (the nearest run stands in past either end). */
    private fun median(c: Int) {
        val a = Array(2 * SHORT + 1) { j -> key((c - SHORT + j).coerceIn(first, added - 1)).raw }
        val v = sorted
        for (i in 0 until size) {
            val x0 = a[0][i]
            var same = true
            for (j in 1 until a.size) {
                if (a[j][i] != x0) {
                    same = false
                    break
                }
            }
            if (same) {
                curMedian[i] = x0
                continue
            }
            for (j in a.indices) {
                val x = a[j][i].toInt() and 0xFF
                var p = j
                while (p > 0 && v[p - 1] > x) {
                    v[p] = v[p - 1]
                    p--
                }
                v[p] = x
            }
            curMedian[i] = v[a.size / 2].toByte()
        }
    }

    /** Emits frame [f]: the network's values blended from A to B by [t], held where the picture did not change. */
    private fun push(f: Int, medA: ByteArray, shareA: ByteArray, medB: ByteArray, shareB: ByteArray, t: Float) {
        MatteOps.lerp(medA, medB, t, target)
        MatteOps.lerp(shareA, shareB, t, share)
        while (pictures.isNotEmpty() && pictures.first().index < f) pictures.removeFirst()
        val pic = pictures.firstOrNull()?.takeIf { it.index == f }?.also { pictures.removeFirst() }
        // the picture, softened over 3 x 3 pixels (in 16ths of a step)
        if (pic != null) {
            for (i in 0 until size) y[i] = (pic.luma[i].toInt() and 0xFF) shl 4
            MatteOps.box(y, w, h, 1, tmp)
        }
        val on = (ON * 255f).roundToInt()
        val off = (OFF * 255f).roundToInt()
        if (!started) {
            started = true
            val start = prior ?: target
            for (i in 0 until size) {
                state[i] = want((start[i].toInt() and 0xFF).toFloat(), (target[i].toInt() and 0xFF).toFloat(), share[i].toInt() and 0xFF, on, off)
                ref[i] = if (pic != null) y[i] / 16f else 0f
            }
        }
        if (pic != null) {
            for (i in 0 until size) d[i] = abs(y[i] - (ref[i] * 16f).roundToInt())
            MatteOps.box(d, w, h, 2, tmp)
        }
        val span = MOVE - CALM
        for (i in 0 until size) {
            // without its picture the frame follows the network
            val g = if (pic == null) 1f else ((d[i] / 16f - CALM) / span).coerceIn(0f, 1f)
            val s = state[i]
            val tv = (target[i].toInt() and 0xFF).toFloat()
            val hold = want(s, tv, share[i].toInt() and 0xFF, on, off)
            val v = s + g * (tv - s) + (1f - g) * RATE * (hold - s)
            state[i] = v
            if (pic != null && g > 0f) ref[i] += g * (y[i] / 16f - ref[i])
            rounded[i] = v.roundToInt().coerceIn(0, 255).toByte()
        }
        MatteOps.erode(rounded, w, h, eroded)
        MatteOps.edge(eroded, out)
        emit(f, out)
        next = f + 1
    }

    /** Where the picture stays: the value [s] moves to the network's [tv] only when the runs agree firmly enough. */
    private fun want(s: Float, tv: Float, share: Int, on: Int, off: Int): Float =
        when {
            share >= on && tv > s -> tv
            share <= off && tv < s -> tv
            else -> s
        }
}
