package com.auvalys.engine.recognition

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Forward discrete Fourier transform of [size] real samples (a power of two, at least 4), giving bins 0..size/2.
 *
 * The real input is treated as size/2 complex numbers (even samples as real parts, odd samples as imaginary parts),
 * transformed with an in-place radix-2 FFT of half the length, and then separated into the spectrum of the even and
 * of the odd samples, which combine into the full spectrum. One instance keeps its work arrays, so it is not safe to
 * use from two threads at once.
 */
internal class RealFft(val size: Int) {
    init {
        require(size >= 4 && size and (size - 1) == 0) { "size must be a power of two of at least 4, was $size" }
    }

    /** Number of output bins: 0 .. size/2. */
    val binCount: Int = size / 2 + 1

    private val half = size / 2
    private val halfBits = Integer.numberOfTrailingZeros(half)

    /** Where input pair n goes so the butterflies can run in place. */
    private val scatter = IntArray(half) { Integer.reverse(it) ushr (32 - halfBits) }

    /** e^(-2 pi i t / half) for t < half / 2: the rotations of the half-length FFT. */
    private val rotRe = DoubleArray(half / 2) { cos(2 * PI * it / half) }
    private val rotIm = DoubleArray(half / 2) { -sin(2 * PI * it / half) }

    /** cos and sin of 2 pi k / size for k = 0 .. size/2: used to join the even and odd spectra. */
    private val joinCos = DoubleArray(binCount) { cos(2 * PI * it / size) }
    private val joinSin = DoubleArray(binCount) { sin(2 * PI * it / size) }

    private val zRe = DoubleArray(half)
    private val zIm = DoubleArray(half)

    /** Transforms [input] (exactly [size] values) into [outRe] and [outIm] (at least [binCount] values each). */
    fun transform(input: DoubleArray, outRe: DoubleArray, outIm: DoubleArray) {
        require(input.size >= size && outRe.size >= binCount && outIm.size >= binCount)

        for (n in 0 until half) {
            val to = scatter[n]
            zRe[to] = input[2 * n]
            zIm[to] = input[2 * n + 1]
        }
        butterflies()

        for (k in 0..half) {
            val a = if (k == half) 0 else k
            val b = if (k == 0) 0 else half - k
            val aRe = zRe[a]
            val aIm = zIm[a]
            val bRe = zRe[b]
            val bIm = zIm[b]
            // spectrum of the even samples and of the odd samples at bin k
            val evenRe = 0.5 * (aRe + bRe)
            val evenIm = 0.5 * (aIm - bIm)
            val oddRe = 0.5 * (aIm + bIm)
            val oddIm = 0.5 * (bRe - aRe)
            // the odd samples are one sample late: rotate their spectrum by e^(-2 pi i k / size)
            val c = joinCos[k]
            val s = joinSin[k]
            outRe[k] = evenRe + c * oddRe + s * oddIm
            outIm[k] = evenIm + c * oddIm - s * oddRe
        }
    }

    private fun butterflies() {
        var span = 1
        while (span < half) {
            val stride = half / (2 * span)
            var group = 0
            while (group < half) {
                for (j in 0 until span) {
                    val wRe = rotRe[j * stride]
                    val wIm = rotIm[j * stride]
                    val top = group + j
                    val bottom = top + span
                    val tRe = zRe[bottom] * wRe - zIm[bottom] * wIm
                    val tIm = zRe[bottom] * wIm + zIm[bottom] * wRe
                    zRe[bottom] = zRe[top] - tRe
                    zIm[bottom] = zIm[top] - tIm
                    zRe[top] += tRe
                    zIm[top] += tIm
                }
                group += 2 * span
            }
            span *= 2
        }
    }
}
