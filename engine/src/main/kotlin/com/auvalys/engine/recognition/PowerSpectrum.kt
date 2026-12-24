package com.auvalys.engine.recognition

import kotlin.math.PI
import kotlin.math.cos

/**
 * The power spectrum of one analysis frame: the frame is shaped with a raised-cosine window, transformed, and every
 * bin's squared magnitude is scaled down and given a small floor so a logarithm of it is always defined.
 *
 * Samples are taken as the raw 16-bit values (not scaled to -1..1); the scale of the result depends on that.
 */
internal class PowerSpectrum(private val frameSize: Int) {
    private val fft = RealFft(frameSize)

    val binCount: Int get() = fft.binCount

    /**
     * Raised cosine over frameSize + 2 points with its two zero end points left out, so no sample of the frame is
     * multiplied by zero: w[i] = 0.5 - 0.5 cos(2 pi (i + 1) / (frameSize + 1)).
     */
    private val window = DoubleArray(frameSize) { windowAt(it, frameSize) }

    private val frame = DoubleArray(frameSize)
    private val re = DoubleArray(fft.binCount)
    private val im = DoubleArray(fft.binCount)

    /**
     * Computes the spectrum of the [frameSize] samples held in the circular buffer [ring] (whose length is
     * [frameSize]), starting with the oldest one at [oldest], and writes [binCount] values into [out].
     */
    fun compute(ring: ShortArray, oldest: Int, out: DoubleArray) {
        require(ring.size == frameSize && out.size >= binCount)
        var from = oldest
        for (i in 0 until frameSize) {
            frame[i] = ring[from] * window[i]
            from++
            if (from == frameSize) from = 0
        }
        fft.transform(frame, re, im)
        for (k in 0 until binCount) {
            val p = (re[k] * re[k] + im[k] * im[k]) * POWER_SCALE
            out[k] = if (p < POWER_FLOOR) POWER_FLOOR else p
        }
    }

    internal companion object {
        /** Squared magnitudes are divided by 2^17. */
        const val POWER_SCALE = 1.0 / 131_072.0

        /** No bin is reported below this power. */
        const val POWER_FLOOR = 1e-10

        /** The window value for sample [i] of a frame of [frameSize] samples. */
        fun windowAt(i: Int, frameSize: Int): Double = 0.5 - 0.5 * cos(2 * PI * (i + 1) / (frameSize + 1))
    }
}
