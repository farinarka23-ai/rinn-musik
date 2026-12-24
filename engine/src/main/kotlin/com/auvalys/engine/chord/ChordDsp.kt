package com.auvalys.engine.chord

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Magnitude spectrum of [size] real samples (a power of two): the samples are taken as size/2 complex values, run
 * through an in-place radix-2 FFT of half the length, and the two interleaved half spectra are joined. Float work
 * arrays, kept per instance (one thread per instance).
 */
internal class FloatFft(val size: Int) {
    init {
        require(size >= 8 && size and (size - 1) == 0) { "size must be a power of two, was $size" }
    }

    val bins: Int = size / 2 + 1
    private val half = size / 2
    private val bits = Integer.numberOfTrailingZeros(half)
    private val order = IntArray(half) { Integer.reverse(it) ushr (32 - bits) }
    private val wr = FloatArray(half / 2) { cos(2 * PI * it / half).toFloat() }
    private val wi = FloatArray(half / 2) { (-sin(2 * PI * it / half)).toFloat() }
    private val jc = FloatArray(bins) { cos(2 * PI * it / size).toFloat() }
    private val js = FloatArray(bins) { sin(2 * PI * it / size).toFloat() }
    private val re = FloatArray(half)
    private val im = FloatArray(half)

    /** Hann window of this size. */
    val hann = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / size)).toFloat() }

    /** Squared magnitudes of the windowed [frame] into [power] (at least [bins] values). */
    fun power(frame: FloatArray, power: FloatArray) {
        for (n in 0 until half) {
            val to = order[n]
            re[to] = frame[2 * n] * hann[2 * n]
            im[to] = frame[2 * n + 1] * hann[2 * n + 1]
        }
        var span = 1
        while (span < half) {
            val stride = half / (2 * span)
            var group = 0
            while (group < half) {
                var w = 0
                for (j in 0 until span) {
                    val c = wr[w]
                    val s = wi[w]
                    val top = group + j
                    val bot = top + span
                    val tr = re[bot] * c - im[bot] * s
                    val ti = re[bot] * s + im[bot] * c
                    re[bot] = re[top] - tr
                    im[bot] = im[top] - ti
                    re[top] += tr
                    im[top] += ti
                    w += stride
                }
                group += 2 * span
            }
            span *= 2
        }
        for (k in 0..half) {
            val a = if (k == half) 0 else k
            val b = if (k == 0) 0 else half - k
            val ar = re[a]
            val ai = im[a]
            val br = re[b]
            val bi = im[b]
            val er = 0.5f * (ar + br)
            val ei = 0.5f * (ai - bi)
            val or = 0.5f * (ai + bi)
            val oi = 0.5f * (br - ar)
            val c = jc[k]
            val s = js[k]
            val xr = er + c * or + s * oi
            val xi = ei + c * oi - s * or
            power[k] = xr * xr + xi * xi
        }
    }
}

/**
 * Low-pass filter and keep every [factor]-th sample, streaming. The filter is a Blackman-windowed sinc with its
 * cut-off at [cutoff] x the output rate's Nyquist frequency. The output is aligned in time with the input: output
 * sample k sits at input sample k x factor.
 */
internal class Decimator(private val factor: Int, cutoff: Double = 0.9, halfTaps: Int = 6 * factor) {
    private val taps: FloatArray
    private val len: Int
    private val buf: FloatArray
    private val result: FloatArray
    private var fill: Int
    private var pos = 0

    init {
        require(factor >= 1)
        len = 2 * halfTaps + 1
        val fc = 0.5 * cutoff / factor
        val t = DoubleArray(len)
        var sum = 0.0
        for (i in 0 until len) {
            val d = (i - halfTaps).toDouble()
            val x = 2 * fc * d
            val sinc = if (abs(x) < 1e-12) 1.0 else sin(PI * x) / (PI * x)
            val w = 0.42 + 0.5 * cos(PI * d / (halfTaps + 1)) + 0.08 * cos(2 * PI * d / (halfTaps + 1))
            t[i] = sinc * w
            sum += t[i]
        }
        taps = FloatArray(len) { (t[it] / sum).toFloat() }
        buf = FloatArray(len + 8192)
        result = FloatArray(buf.size / factor + 1)
        // half a filter of silence in front keeps the output aligned with the input
        fill = halfTaps
    }

    /** Filters [n] samples of [input] and hands the output samples to [out] (array and count; valid only during the call). */
    fun push(input: FloatArray, n: Int, out: (FloatArray, Int) -> Unit) {
        if (factor == 1) {
            out(input, n)
            return
        }
        var off = 0
        while (off < n) {
            val take = minOf(n - off, buf.size - fill)
            System.arraycopy(input, off, buf, fill, take)
            fill += take
            off += take
            var count = 0
            while (pos + len <= fill) {
                var acc = 0f
                var i = pos
                for (k in 0 until len) {
                    acc += buf[i] * taps[k]
                    i++
                }
                result[count++] = acc
                pos += factor
            }
            if (count > 0) out(result, count)
            // keep what the next outputs still need (pos < fill: the filter is longer than the step)
            val keep = fill - pos
            System.arraycopy(buf, pos, buf, 0, keep)
            fill = keep
            pos = 0
        }
    }
}

/** Collects samples into frames of [size] samples every [hop] samples, streaming. */
internal class FrameSlicer(private val size: Int, private val hop: Int, private val onFrame: (FloatArray) -> Unit) {
    private val ring = FloatArray(size)
    private val frame = FloatArray(size)
    private var filled = 0
    private var sinceLast = 0
    private var head = 0
    var frames = 0
        private set

    fun push(input: FloatArray, n: Int) {
        for (i in 0 until n) {
            ring[head] = input[i]
            head++
            if (head == size) head = 0
            if (filled < size) filled++
            sinceLast++
            // the first frame needs a full window, the next ones one hop more each
            if (filled == size && (frames == 0 && sinceLast >= size || frames > 0 && sinceLast >= hop)) {
                sinceLast = 0
                var from = head
                for (k in 0 until size) {
                    frame[k] = ring[from]
                    from++
                    if (from == size) from = 0
                }
                frames++
                onFrame(frame)
            }
        }
    }
}

/** A float list that grows (no boxing). */
internal class FloatList(capacity: Int = 1024) {
    var data = FloatArray(capacity)
        private set
    var size = 0
        private set

    fun add(v: Float) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }

    operator fun get(i: Int): Float = data[i]

    fun toArray(): FloatArray = data.copyOf(size)
}
