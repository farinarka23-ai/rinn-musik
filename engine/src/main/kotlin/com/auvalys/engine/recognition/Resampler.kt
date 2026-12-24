package com.auvalys.engine.recognition

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Converts 16-bit mono audio from one sample rate to another with a windowed-sinc low-pass, so sound above the new
 * Nyquist frequency does not fold back as false peaks. Used to bring 44.1 kHz microphone audio down to 16 kHz.
 */
class Resampler(private val fromRate: Int, private val toRate: Int, private val halfTaps: Int = 24) {
    /** Cut-off as a fraction of the input rate: 90 % of the lower Nyquist frequency. */
    private val cutoff = 0.45 * minOf(fromRate, toRate) / fromRate

    // the rate ratio is a fraction up/down; output sample n sits at input position n * down / up
    private val g = gcd(fromRate, toRate)
    private val up = toRate / g
    private val down = fromRate / g

    /** Filter taps for each of the [up] possible fractional positions (null when there are too many phases). */
    private val table: Array<DoubleArray>? =
        if (up <= 2048) Array(up) { phase -> taps(phase.toDouble() / up) } else null

    fun outputLength(inputLength: Int): Int = ((inputLength.toLong() * up) / down).toInt()

    fun process(input: ShortArray, length: Int = input.size): ShortArray {
        if (fromRate == toRate) return input.copyOf(length)
        val out = ShortArray(outputLength(length))
        for (n in out.indices) {
            val num = n.toLong() * down
            val base = (num / up).toInt()
            val phase = (num % up).toInt()
            val coefficients = table?.get(phase) ?: taps(phase.toDouble() / up)
            var acc = 0.0
            // taps cover input samples base - halfTaps + 1 .. base + halfTaps
            for (t in 0 until 2 * halfTaps) {
                val i = base - halfTaps + 1 + t
                if (i < 0 || i >= length) continue
                acc += input[i] * coefficients[t]
            }
            out[n] = acc.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    /** Coefficients for an output sample that sits [frac] (0..1) after input sample `base`. */
    private fun taps(frac: Double): DoubleArray {
        val c = DoubleArray(2 * halfTaps)
        var sum = 0.0
        for (t in 0 until 2 * halfTaps) {
            // distance from the output position to input sample base - halfTaps + 1 + t
            val d = (t - halfTaps + 1) - frac
            val x = 2.0 * cutoff * d
            val sinc = if (abs(x) < 1e-12) 1.0 else sin(PI * x) / (PI * x)
            // Blackman window over the span
            val w = (d + halfTaps) / (2.0 * halfTaps)
            val window = if (w <= 0.0 || w >= 1.0) 0.0 else 0.42 - 0.5 * cos(2 * PI * w) + 0.08 * cos(4 * PI * w)
            c[t] = sinc * window
            sum += c[t]
        }
        // unity gain at 0 Hz
        if (sum != 0.0) for (t in c.indices) c[t] /= sum
        return c
    }

    private companion object {
        fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
    }
}
