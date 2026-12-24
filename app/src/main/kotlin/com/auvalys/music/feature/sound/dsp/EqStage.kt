package com.auvalys.music.feature.sound.dsp

import com.auvalys.music.feature.sound.eq.EqConfig
import com.auvalys.music.feature.sound.eq.FilterType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The equalizer: a bank of biquads (Direct Form I, double precision, one state per channel).
 *
 * Click-free by design: a new curve with the same filters (a slider move) glides each band's gain in small steps and
 * recomputes coefficients without touching the filter memory; a curve with different filters (another profile, EQ on or
 * off) runs the old and the new bank side by side for 30 ms and cross-fades between them. The preamp glides over one
 * buffer. A non-finite output resets the filters and passes the dry sample, so it is never silent and never NaN.
 * Nothing here allocates per sample; a bank is allocated only when a different curve arrives.
 */
class EqStage {
    private var rate = 48_000.0
    private var channels = 2
    private var current: Bank? = null
    private var fading: Bank? = null
    private var fadePos = 0
    private var fadeLen = 1440
    private var appliedVersion = -1L
    private var preamp = 1.0
    private var preampTarget = 1.0

    fun configure(sampleRate: Int, channelCount: Int) {
        rate = sampleRate.toDouble()
        channels = channelCount
        fadeLen = max(64, (rate * 0.03).toInt())
        // the next update rebuilds the bank for the new rate
        appliedVersion = -1L
        current = null
        fading = null
    }

    fun reset() {
        current?.clear()
        fading = null
        fadePos = 0
        preamp = preampTarget
    }

    /** True when nothing needs to run (no curve, no fade, unity preamp). */
    val idle: Boolean get() = current == null && fading == null && preamp == 1.0 && preampTarget == 1.0

    /** Takes a new curve; [version] changes whenever [config] does. Call once per buffer, before [process]. */
    fun update(config: EqConfig?, version: Long) {
        if (version == appliedVersion) return
        appliedVersion = version
        preampTarget = if (config == null) 1.0 else dbToLinear(config.preampDb.coerceIn(-50.0, 50.0))
        val usable = config?.bands?.filter { it.enabled }.orEmpty()
        val old = current
        if (old != null && usable.isNotEmpty() && old.sameShape(usable)) {
            old.retarget(usable)
            return
        }
        val fresh = if (usable.isEmpty()) null else Bank(usable.size, channels).also { it.setup(usable, rate) }
        if (old == null && fresh == null) return
        fading = old
        fadePos = 0
        current = fresh
        if (old == null) {
            // nothing to fade from: fade in from the dry signal
            fading = DRY
        }
    }

    /** Processes [frames] interleaved frames of [buf] in place. */
    fun process(buf: FloatArray, frames: Int) {
        if (idle) return
        val ch = channels
        val cur = current
        val old = fading
        val p0 = preamp
        val p1 = preampTarget
        val step = if (frames > 0) (p1 - p0) / frames else 0.0
        var g = p0
        var i = 0
        for (f in 0 until frames) {
            if (cur != null && f and 31 == 0) cur.glide(rate)
            g += step
            val t = if (old != null) min(1.0, (fadePos + f).toDouble() / fadeLen) else 1.0
            for (c in 0 until ch) {
                val x = buf[i].toDouble()
                var y = if (cur != null) cur.tick(x, c) else x
                if (old != null && t < 1.0) {
                    val yo = if (old === DRY) x else old.tick(x, c)
                    y = yo + (y - yo) * t
                }
                y *= g
                var out = y.toFloat()
                if (out.isNaN() || out.isInfinite()) {
                    // never NaN, never silent: reset the filters and pass the dry sample
                    cur?.clear()
                    if (old != null && old !== DRY) old.clear()
                    out = x.toFloat()
                }
                buf[i] = out
                i++
            }
        }
        preamp = p1
        if (old != null) {
            fadePos += frames
            if (fadePos >= fadeLen) {
                fading = null
                fadePos = 0
            }
        }
    }

    private class Bank(val n: Int, val ch: Int) {
        val type = arrayOfNulls<FilterType>(n)
        val freq = DoubleArray(n)
        val q = DoubleArray(n)
        val gain = DoubleArray(n)
        val target = DoubleArray(n)
        val valid = BooleanArray(n)
        val b0 = DoubleArray(n)
        val b1 = DoubleArray(n)
        val b2 = DoubleArray(n)
        val a1 = DoubleArray(n)
        val a2 = DoubleArray(n)
        val x1 = DoubleArray(n * ch)
        val x2 = DoubleArray(n * ch)
        val y1 = DoubleArray(n * ch)
        val y2 = DoubleArray(n * ch)
        var gliding = false
        private val tmp = DoubleArray(5)

        fun setup(bands: List<com.auvalys.music.feature.sound.eq.EqBand>, rate: Double) {
            for (k in 0 until n) {
                val b = bands[k]
                type[k] = b.type
                freq[k] = b.freqHz
                q[k] = b.q
                gain[k] = if (b.gainDb.isFinite()) b.gainDb.coerceIn(-30.0, 30.0) else 0.0
                target[k] = gain[k]
                design(k, rate)
            }
        }

        fun sameShape(bands: List<com.auvalys.music.feature.sound.eq.EqBand>): Boolean {
            if (bands.size != n) return false
            for (k in 0 until n) {
                val b = bands[k]
                if (b.type != type[k] || b.freqHz != freq[k] || b.q != q[k]) return false
            }
            return true
        }

        fun retarget(bands: List<com.auvalys.music.feature.sound.eq.EqBand>) {
            for (k in 0 until n) {
                val g = bands[k].gainDb
                target[k] = if (g.isFinite()) g.coerceIn(-30.0, 30.0) else 0.0
            }
            gliding = true
        }

        /** Moves each band at most 0.25 dB toward its target (called every 32 frames: 12 dB in about 35 ms). */
        fun glide(rate: Double) {
            if (!gliding) return
            var moving = false
            for (k in 0 until n) {
                val d = target[k] - gain[k]
                if (d == 0.0) continue
                gain[k] = if (abs(d) <= 0.25) target[k] else gain[k] + 0.25 * kotlin.math.sign(d)
                design(k, rate)
                if (gain[k] != target[k]) moving = true
            }
            gliding = moving
        }

        private fun design(k: Int, rate: Double) {
            valid[k] = coefficients(type[k]!!, freq[k], gain[k], q[k], rate, tmp)
            if (valid[k]) {
                b0[k] = tmp[0]
                b1[k] = tmp[1]
                b2[k] = tmp[2]
                a1[k] = tmp[3]
                a2[k] = tmp[4]
            }
        }

        fun tick(input: Double, c: Int): Double {
            var x = input
            var s = c * n
            for (k in 0 until n) {
                if (valid[k]) {
                    val y = b0[k] * x + b1[k] * x1[s] + b2[k] * x2[s] - a1[k] * y1[s] - a2[k] * y2[s]
                    x2[s] = x1[s]
                    x1[s] = x
                    y2[s] = y1[s]
                    y1[s] = if (abs(y) < 1e-30) 0.0 else y
                    x = y1[s]
                }
                s++
            }
            return x
        }

        fun clear() {
            x1.fill(0.0)
            x2.fill(0.0)
            y1.fill(0.0)
            y2.fill(0.0)
        }
    }

    private companion object {
        /** Marker for "fade from the unprocessed signal". */
        val DRY = Bank(0, 1)

        fun dbToLinear(db: Double): Double = 10.0.pow(db / 20.0)

        /**
         * Audio EQ Cookbook coefficients into [out] (b0, b1, b2, a1, a2; a0 = 1). False = skip the band (at or above
         * half the sample rate, 0 Hz or below, Q of 0 or below, non-finite values).
         */
        fun coefficients(type: FilterType, f: Double, gainDb: Double, q: Double, rate: Double, out: DoubleArray): Boolean {
            if (!(f > 0.0) || f >= rate / 2.0 || !f.isFinite() || !gainDb.isFinite()) return false
            val needsQ = type == FilterType.PEAK || type == FilterType.LOW_PASS || type == FilterType.HIGH_PASS
            if (needsQ && !(q > 0.0)) return false
            val w0 = 2.0 * PI * f / rate
            val cw = cos(w0)
            val sw = sin(w0)
            val a = 10.0.pow(gainDb / 40.0)
            val b0: Double
            val b1: Double
            val b2: Double
            val a0: Double
            val a1: Double
            val a2: Double
            when (type) {
                FilterType.PEAK -> {
                    val alpha = sw / (2.0 * q)
                    b0 = 1 + alpha * a
                    b1 = -2 * cw
                    b2 = 1 - alpha * a
                    a0 = 1 + alpha / a
                    a1 = -2 * cw
                    a2 = 1 - alpha / a
                }
                FilterType.LOW_SHELF -> {
                    val sa = 2 * sqrt(a) * (sw / 2.0 * sqrt(2.0))
                    b0 = a * ((a + 1) - (a - 1) * cw + sa)
                    b1 = 2 * a * ((a - 1) - (a + 1) * cw)
                    b2 = a * ((a + 1) - (a - 1) * cw - sa)
                    a0 = (a + 1) + (a - 1) * cw + sa
                    a1 = -2 * ((a - 1) + (a + 1) * cw)
                    a2 = (a + 1) + (a - 1) * cw - sa
                }
                FilterType.HIGH_SHELF -> {
                    val sa = 2 * sqrt(a) * (sw / 2.0 * sqrt(2.0))
                    b0 = a * ((a + 1) + (a - 1) * cw + sa)
                    b1 = -2 * a * ((a - 1) + (a + 1) * cw)
                    b2 = a * ((a + 1) + (a - 1) * cw - sa)
                    a0 = (a + 1) - (a - 1) * cw + sa
                    a1 = 2 * ((a - 1) - (a + 1) * cw)
                    a2 = (a + 1) - (a - 1) * cw - sa
                }
                FilterType.LOW_PASS -> {
                    val alpha = sw / (2.0 * q)
                    b0 = (1 - cw) / 2
                    b1 = 1 - cw
                    b2 = (1 - cw) / 2
                    a0 = 1 + alpha
                    a1 = -2 * cw
                    a2 = 1 - alpha
                }
                FilterType.HIGH_PASS -> {
                    val alpha = sw / (2.0 * q)
                    b0 = (1 + cw) / 2
                    b1 = -(1 + cw)
                    b2 = (1 + cw) / 2
                    a0 = 1 + alpha
                    a1 = -2 * cw
                    a2 = 1 - alpha
                }
            }
            if (!a0.isFinite() || abs(a0) < 1e-12) return false
            out[0] = b0 / a0
            out[1] = b1 / a0
            out[2] = b2 / a0
            out[3] = a1 / a0
            out[4] = a2 / a0
            for (v in out) if (!v.isFinite()) return false
            return true
        }
    }
}
