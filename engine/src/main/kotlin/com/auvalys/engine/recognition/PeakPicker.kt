package com.auvalys.engine.recognition

import java.util.EnumMap
import kotlin.math.ln

/**
 * Finds the spectral peaks of a stream of power spectra, one spectrum per analysis pass.
 *
 * Besides the plain spectra it keeps "spread" spectra: each bin of a spread spectrum is the loudest value of that bin
 * and the two above it, taken over the pass itself and three later passes. A bin of a pass is a peak when it is loud
 * enough and louder than the spread spectra at fixed distances around it in frequency and in time, so a peak has to
 * stand out from its whole neighbourhood, not only from the bins right next to it.
 *
 * Because the time test looks ahead, a pass is examined [LOOKAHEAD] passes after it arrives; the last [LOOKAHEAD]
 * passes of a stream are never examined.
 */
internal class PeakPicker(private val binCount: Int) {
    /** Plain spectra of the last [LOOKAHEAD] + 1 passes. */
    private val plain = SpectrumRing(LOOKAHEAD + 1, binCount)

    /** Finished spread spectra, enough to cover every pass the time test can reach. */
    private val spread = SpectrumRing(SPREAD_KEPT, binCount)

    private val silent = DoubleArray(binCount)
    private val found = EnumMap<SignatureBand, MutableList<SignaturePeak>>(SignatureBand::class.java)
    private val before = arrayOfNulls<DoubleArray>(TIME_STEPS.size)
    private val after = arrayOfNulls<DoubleArray>(TIME_STEPS.size)

    /** Number of passes added so far. */
    var passCount = 0
        private set

    /** Adds the spectrum of the next pass (the values are copied). */
    fun add(power: DoubleArray) {
        val pass = passCount
        power.copyInto(plain.slot(pass), endIndex = binCount)
        passCount++
        // the newest pass completes the spread spectrum that started SPREAD_REACH passes earlier
        buildSpread(pass - SPREAD_REACH, pass)
        val ready = pass - LOOKAHEAD
        if (ready >= 0) examine(ready)
    }

    /** The peaks found so far, by band, each list in pass order. Bands without a peak are left out. */
    fun peaks(): Map<SignatureBand, List<SignaturePeak>> {
        val copy = EnumMap<SignatureBand, List<SignaturePeak>>(SignatureBand::class.java)
        for ((band, list) in found) if (list.isNotEmpty()) copy[band] = list.toList()
        return copy
    }

    /** Spread spectrum of pass [start]: passes before the stream and not yet seen count as silence (0). */
    private fun buildSpread(start: Int, newest: Int) {
        val out = spread.slot(start)
        out.fill(0.0)
        for (step in SPREAD_PASSES) {
            val pass = start + step
            if (pass < 0 || pass > newest) continue
            val source = plain.slot(pass)
            val lastWide = binCount - 3
            for (k in 0..lastWide) {
                var v = source[k]
                if (source[k + 1] > v) v = source[k + 1]
                if (source[k + 2] > v) v = source[k + 2]
                if (v > out[k]) out[k] = v
            }
            // the top two bins have no two bins above them and keep their own value
            for (k in lastWide + 1 until binCount) if (source[k] > out[k]) out[k] = source[k]
        }
    }

    /** The finished spread spectrum of [pass]; long before the stream it is silence. */
    private fun spreadOf(pass: Int): DoubleArray = if (pass < -SPREAD_REACH) silent else spread.slot(pass)

    private fun examine(pass: Int) {
        val power = plain.slot(pass)
        val centre = pass - REFERENCE_LAG
        val reference = spreadOf(centre)
        for (i in TIME_STEPS.indices) {
            before[i] = spreadOf(centre - TIME_STEPS[i])
            after[i] = spreadOf(centre + TIME_STEPS[i])
        }

        for (k in FIRST_BIN..LAST_BIN) {
            val v = power[k]
            if (v < MIN_POWER) continue
            // the reference is read one bin lower than the bin under test
            val at = k - 1
            if (v < reference[at]) continue
            if (!standsOutInFrequency(v, reference, at)) continue
            if (!standsOutInTime(v, at)) continue
            record(pass, power, k)
        }
    }

    private fun standsOutInFrequency(v: Double, reference: DoubleArray, at: Int): Boolean {
        for (d in FREQUENCY_STEPS) {
            if (v <= reference[at - d] || v <= reference[at + d]) return false
        }
        return true
    }

    private fun standsOutInTime(v: Double, at: Int): Boolean {
        for (i in TIME_STEPS.indices) {
            if (v <= before[i]!![at] || v <= after[i]!![at]) return false
        }
        return true
    }

    /** Refines the peak's frequency from its two neighbour bins and keeps it if it falls in a band. */
    private fun record(pass: Int, power: DoubleArray, k: Int) {
        val centre = logLevel(power[k])
        val lower = logLevel(power[k - 1])
        val upper = logLevel(power[k + 1])
        val curvature = 2 * centre - lower - upper
        if (curvature <= 0.0) return
        // vertex of the parabola through the three log levels, in 1/64 of a bin
        val steps = SignaturePeak.BIN_STEPS
        val position = steps * k + (steps / 2) * (upper - lower) / curvature
        val hz = position * SAMPLE_RATE / (SignatureGenerator.FFT_SIZE * steps)
        val band = SignatureBand.of(hz) ?: return
        val peak = SignaturePeak(pass, centre.toInt().coerceIn(0, 0xFFFF), position.toInt().coerceIn(0, 0xFFFF))
        found.getOrPut(band) { ArrayList() }.add(peak)
    }

    internal companion object {
        /** Lowest power a peak may have (also the floor of the log scale). */
        const val MIN_POWER = 1.0 / 64

        /** Bins examined in every pass. */
        const val FIRST_BIN = 10
        const val LAST_BIN = 1014

        /** The spread spectrum used as reference lies this many passes before the pass under test. */
        const val REFERENCE_LAG = 3

        /** Passes combined into one spread spectrum, counted from its own pass. */
        val SPREAD_PASSES = intArrayOf(0, 1, 3, 6)
        const val SPREAD_REACH = 6

        /** Distances (in bins, both directions) of the frequency neighbours from the reference bin. */
        val FREQUENCY_STEPS = intArrayOf(2, 3, 6, 9)

        /** Distances (in passes, both directions) of the time neighbours from the reference pass. */
        val TIME_STEPS = intArrayOf(4, 7, 14, 21, 28, 35, 42)
        private const val TIME_REACH = 42

        /** A pass can be examined once its furthest later neighbour's spread spectrum is finished. */
        const val LOOKAHEAD = -REFERENCE_LAG + TIME_REACH + SPREAD_REACH

        /** Spread spectra from the earliest to the latest neighbour of the pass under test. */
        private const val SPREAD_KEPT = 2 * TIME_REACH + 1

        /** The format's log scale: ln(power) * 1477.3 + 6144, never below the value for [MIN_POWER]. */
        fun logLevel(power: Double): Double = ln(if (power < MIN_POWER) MIN_POWER else power) * 1477.3 + 6144.0
    }
}

/** A fixed number of spectra reused in turn, addressed by pass number. */
internal class SpectrumRing(private val capacity: Int, binCount: Int) {
    private val slots = Array(capacity) { DoubleArray(binCount) }

    fun slot(pass: Int): DoubleArray = slots[Math.floorMod(pass, capacity)]
}
