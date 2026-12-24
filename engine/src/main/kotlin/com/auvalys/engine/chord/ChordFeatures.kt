package com.auvalys.engine.chord

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What the recogniser works from, measured once over the whole song:
 * - an onset envelope (how much the sound grows from one short frame to the next) for the beat tracker;
 * - per analysis frame a 12-bin treble chroma, a 12-bin bass chroma and the frame's energy;
 * - the tuning of the recording (semitones away from A = 440 Hz, -0.5..0.5).
 */
class ChordFeatures(
    val onset: FloatArray,
    /** Onset frames per second and the time (s) of frame 0. */
    val onsetRate: Double,
    val onsetStart: Double,
    /** frames x 12, row-major. */
    val treble: FloatArray,
    val bass: FloatArray,
    val energy: FloatArray,
    val frameRate: Double,
    val frameStart: Double,
    val tuning: Double,
    val seconds: Double,
) {
    val frames: Int get() = energy.size

    fun frameTime(i: Int): Double = frameStart + i / frameRate
}

/**
 * Turns mono audio at any sample rate into [ChordFeatures], streaming: the audio is low-passed and thinned to about
 * 11 kHz (onsets) and then to about 5.5 kHz (pitch), so nothing of the song is kept in memory except the measured
 * frames. Pitch frames are 2048 samples (about 0.37 s, 2.7 Hz per bin) every 512 samples; their spectral peaks are kept
 * until the tuning is known and then folded into chroma.
 */
internal class FeatureExtractor(val inputRate: Int) {
    private val d1 = (inputRate / 11025.0).roundToInt().coerceAtLeast(1)
    val rate1 = inputRate.toDouble() / d1
    val rate2 = rate1 / 2
    private val dec1 = Decimator(d1)
    private val dec2 = Decimator(2)
    private var inputSamples = 0L

    val seconds: Double get() = inputSamples.toDouble() / inputRate

    // ---- onsets: 1024-sample frames every 256 samples at rate1, energy in 40 log-spaced bands ----
    private val onN = 1024
    private val onHop = 256
    private val onFft = FloatFft(onN)
    private val onPower = FloatArray(onFft.bins)
    private val bandOf: IntArray
    private val bands = 40
    private val bandE = FloatArray(bands)
    private val prevLog = FloatArray(bands)
    private var onFrames = 0
    private val flux = FloatList(16384)
    private val onSlicer = FrameSlicer(onN, onHop) { onsetFrame(it) }

    // ---- pitch: 2048-sample frames every 512 samples at rate2 ----
    private val pN = 2048
    private val pHop = 512
    private val pFft = FloatFft(pN)
    private val pPower = FloatArray(pFft.bins)
    private val mag = FloatArray(pFft.bins)
    private val prefix = DoubleArray(pFft.bins + 1)
    private val binHz = rate2 / pN
    private val loBin = (34.0 / binHz).toInt().coerceAtLeast(2)
    private val hiBin = (2150.0 / binHz).toInt().coerceAtMost(pFft.bins - 3)
    private val peakFreq = FloatList(65536)
    private val peakAmp = FloatList(65536)
    private val frameFirst = IntList()
    private val frameEnergy = FloatList(4096)
    private val candF = FloatArray(1024)
    private val candA = FloatArray(1024)
    private var tunCos = 0.0
    private var tunSin = 0.0
    private val pSlicer = FrameSlicer(pN, pHop) { pitchFrame(it) }

    init {
        val lo = 50.0
        val hi = minOf(5000.0, rate1 * 0.47)
        bandOf = IntArray(onFft.bins) { k ->
            val f = k * rate1 / onN
            if (f < lo || f > hi) -1 else (ln(f / lo) / ln(hi / lo) * bands).toInt().coerceIn(0, bands - 1)
        }
    }

    fun push(mono: FloatArray, n: Int) {
        inputSamples += n
        dec1.push(mono, n) { a, c ->
            onSlicer.push(a, c)
            dec2.push(a, c) { b, m -> pSlicer.push(b, m) }
        }
    }

    private fun onsetFrame(frame: FloatArray) {
        onFft.power(frame, onPower)
        bandE.fill(0f)
        for (k in onPower.indices) {
            val b = bandOf[k]
            if (b >= 0) bandE[b] += onPower[k]
        }
        var sum = 0f
        for (b in 0 until bands) {
            val l = ln(1f + bandE[b])
            if (onFrames > 0) {
                val d = l - prevLog[b]
                if (d > 0f) sum += d
            }
            prevLog[b] = l
        }
        flux.add(sum)
        onFrames++
    }

    private fun pitchFrame(frame: FloatArray) {
        pFft.power(frame, pPower)
        var energy = 0.0
        var max = 0f
        prefix[0] = 0.0
        for (k in pPower.indices) {
            val m = sqrt(pPower[k])
            mag[k] = m
            prefix[k + 1] = prefix[k] + m
            energy += pPower[k]
            if (k in loBin..hiBin && m > max) max = m
        }
        frameFirst.add(peakFreq.size)
        frameEnergy.add(energy.toFloat())
        if (max <= 0f) return
        val floorAbs = max * 1e-3f
        var count = 0
        for (k in loBin..hiBin) {
            val m = mag[k]
            if (m <= floorAbs || m <= mag[k - 1] || m < mag[k + 1]) continue
            // stands out of its neighbourhood (about +-27 Hz) by 6 dB
            val a = (k - 10).coerceAtLeast(0)
            val b = (k + 11).coerceAtMost(mag.size)
            val local = ((prefix[b] - prefix[a]) / (b - a)).toFloat()
            if (m < 2f * local) continue
            // parabola through the log magnitudes of the three bins
            val la = ln(mag[k - 1] + 1e-12f)
            val lb = ln(m + 1e-12f)
            val lc = ln(mag[k + 1] + 1e-12f)
            val den = la - 2 * lb + lc
            val delta = if (den < 0f) (0.5f * (la - lc) / den).coerceIn(-0.5f, 0.5f) else 0f
            val f = ((k + delta) * binHz).toFloat()
            val amp = exp(lb - 0.25f * (la - lc) * delta)
            if (count < candF.size) {
                candF[count] = f
                candA[count] = amp
                count++
            }
        }
        // keep the 48 strongest
        var limit = 0f
        if (count > MAX_PEAKS) {
            val sorted = candA.copyOf(count)
            sorted.sort()
            limit = sorted[count - MAX_PEAKS]
        }
        var kept = 0
        for (i in 0 until count) {
            if (candA[i] < limit || kept >= MAX_PEAKS) continue
            peakFreq.add(candF[i])
            peakAmp.add(candA[i])
            kept++
            val f = candF[i]
            if (f in 80f..1600f) {
                val semis = 12.0 * ln(f / 440.0) / LN2
                val dev = semis - Math.round(semis)
                val w = candA[i].toDouble()
                tunCos += w * cos(2 * PI * dev)
                tunSin += w * sin(2 * PI * dev)
            }
        }
    }

    fun finish(): ChordFeatures {
        val tuning = if (tunCos == 0.0 && tunSin == 0.0) 0.0 else atan2(tunSin, tunCos) / (2 * PI)
        val frames = frameEnergy.size
        val treble = FloatArray(frames * 12)
        val bass = FloatArray(frames * 12)
        for (fr in 0 until frames) {
            val a = frameFirst[fr]
            val b = if (fr + 1 < frames) frameFirst[fr + 1] else peakFreq.size
            for (i in a until b) {
                val midi = 69.0 + 12.0 * ln(peakFreq[i] / 440.0) / LN2 - tuning
                val n = Math.round(midi).toInt()
                val d = midi - n
                val w = cos(PI * d).let { it * it }
                val c = (sqrt(peakAmp[i].toDouble()) * w).toFloat()
                val pc = ((n % 12) + 12) % 12
                val tw = taper(midi, 45.0, 52.0, 84.0, 96.0)
                if (tw > 0) treble[fr * 12 + pc] += (c * tw).toFloat()
                val bw = taper(midi, 28.0, 31.0, 50.0, 56.0)
                if (bw > 0) bass[fr * 12 + pc] += (c * bw).toFloat()
            }
        }
        return ChordFeatures(
            onset = flux.toArray(),
            onsetRate = rate1 / onHop,
            onsetStart = onN / 2.0 / rate1,
            treble = treble,
            bass = bass,
            energy = frameEnergy.toArray(),
            frameRate = rate2 / pHop,
            frameStart = pN / 2.0 / rate2,
            tuning = tuning,
            seconds = seconds,
        )
    }

    private companion object {
        const val MAX_PEAKS = 48
        val LN2 = ln(2.0)

        /** 0 below [a], rising (raised cosine) to 1 at [b], 1 until [c], falling to 0 at [d]. */
        fun taper(x: Double, a: Double, b: Double, c: Double, d: Double): Double =
            when {
                x <= a || x >= d -> 0.0
                x < b -> 0.5 - 0.5 * cos(PI * (x - a) / (b - a))
                x <= c -> 1.0
                else -> 0.5 + 0.5 * cos(PI * (x - c) / (d - c))
            }
    }
}

/** An int list that grows (no boxing). */
internal class IntList(capacity: Int = 1024) {
    private var data = IntArray(capacity)
    var size = 0
        private set

    fun add(v: Int) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }

    operator fun get(i: Int): Int = data[i]
}
