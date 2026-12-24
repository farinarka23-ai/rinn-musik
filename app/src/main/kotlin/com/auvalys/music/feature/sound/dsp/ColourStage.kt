package com.auvalys.music.feature.sound.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * The sound-style colour stage: lo-fi filter -> reverb -> 8D pan -> soft limiter (FEATURES 15.1).
 *
 * Every part fades in and out (50 ms ramps), so switching styles never clicks. With all three parts off and their
 * tails gone the audio passes bit-exact. Filter memory is cleared on flush. No allocation per sample.
 */
class ColourStage {
    private var rate = 48_000.0
    private var channels = 2

    // targets (set once per buffer) and current mix values (ramped per sample)
    private var lofiTarget = 0.0
    private var lofiMix = 0.0
    private var amountTarget = 0.0
    private var amount = 0.0
    private var panTarget = 0.0
    private var panDepth = 0.0
    private var ramp = 1.0 / 2400

    // lo-fi one-pole low-pass at 4.2 kHz
    private var lpCoef = 0.0
    private val lpState = DoubleArray(2)

    // 8D pan
    private var panPhase = 0.0
    private var panStep = 0.0
    private var gainL = 1.0
    private var gainR = 1.0

    private val reverbL = Freeverb(0)
    private val reverbR = Freeverb(23)
    private var reverbRunning = false
    private var tailEnergy = 0.0

    fun configure(sampleRate: Int, channelCount: Int) {
        rate = sampleRate.toDouble()
        channels = channelCount
        ramp = 1.0 / (rate * 0.05)
        lpCoef = 1.0 - exp(-2.0 * PI * 4200.0 / rate)
        panStep = 2.0 * PI / (8.0 * rate)
        reverbL.configure(rate)
        reverbR.configure(rate)
        reset()
    }

    fun reset() {
        lpState.fill(0.0)
        reverbL.clear()
        reverbR.clear()
        reverbRunning = false
        tailEnergy = 0.0
        // jump to the targets: after a seek there is nothing to fade from
        lofiMix = lofiTarget
        amount = amountTarget
        panDepth = panTarget
    }

    fun setTargets(reverbAmount: Float, lofi: Boolean, pan8d: Boolean) {
        amountTarget = reverbAmount.toDouble().coerceIn(0.0, 1.5)
        lofiTarget = if (lofi) 1.0 else 0.0
        panTarget = if (pan8d && channels == 2) 1.0 else 0.0
    }

    /** Bit-exact passthrough possible. */
    val idle: Boolean
        get() = lofiMix == 0.0 && lofiTarget == 0.0 && amount == 0.0 && amountTarget == 0.0 && panDepth == 0.0 && panTarget == 0.0 && !reverbRunning

    fun process(buf: FloatArray, frames: Int) {
        if (idle) return
        val stereo = channels == 2
        var i = 0
        for (f in 0 until frames) {
            lofiMix = approach(lofiMix, lofiTarget)
            amount = approach(amount, amountTarget)
            panDepth = approach(panDepth, panTarget)
            if (f and 31 == 0) updatePan()
            if (amount > 0.0) reverbRunning = true

            var l = buf[i].toDouble()
            var r = if (stereo) buf[i + 1].toDouble() else l

            if (lofiMix > 0.0) {
                lpState[0] += lpCoef * (l - lpState[0])
                lpState[1] += lpCoef * (r - lpState[1])
                l += (lpState[0] * 1.1 - l) * lofiMix
                r += (lpState[1] * 1.1 - r) * lofiMix
            }

            if (reverbRunning) {
                val input = (l + r) * 0.5 * 0.015
                val wetL = reverbL.tick(input)
                val wetR = if (stereo) reverbR.tick(input) else wetL
                val wet = 3.5 * amount
                val dry = 1.0 - 0.12 * amount
                l = l * dry + wetL * wet
                r = r * dry + wetR * wet
                if (amount == 0.0) {
                    tailEnergy = tailEnergy * 0.999 + abs(wetL) + abs(wetR)
                    if (tailEnergy < 1e-7) {
                        reverbRunning = false
                        reverbL.clear()
                        reverbR.clear()
                    }
                } else {
                    tailEnergy = 1.0
                }
            }

            if (stereo && panDepth > 0.0) {
                l *= gainL
                r *= gainR
            }

            buf[i] = soft(l)
            if (stereo) buf[i + 1] = soft(r)
            i += channels
        }
    }

    private fun approach(v: Double, target: Double): Double =
        when {
            v < target -> min(target, v + ramp)
            v > target -> max(target, v - ramp)
            else -> v
        }

    /** Equal-power pan sweeping left -> right -> left once every 8 s; centre unity, extremes about +3 dB / silence. */
    private fun updatePan() {
        panPhase += panStep * 32
        if (panPhase > 2.0 * PI) panPhase -= 2.0 * PI
        val angle = PI / 4.0 + panDepth * (PI / 4.0) * sin(panPhase)
        gainL = cos(angle) * SQRT2
        gainR = sin(angle) * SQRT2
    }

    /** Soft limiter: bends anything above 0.8 of full scale toward 0.98 with a tanh curve. */
    private fun soft(x: Double): Float {
        val a = abs(x)
        if (a <= 0.8) return x.toFloat()
        val y = 0.8 + 0.18 * tanh((a - 0.8) / 0.18)
        return (if (x < 0) -y else y).toFloat()
    }

    /**
     * Schroeder/Freeverb room for one channel: 8 parallel combs (feedback 0.86, damping 0.25) into 4 series all-passes
     * (feedback 0.5). Delays at 44.1 kHz, scaled to the real rate; [spread] adds samples for stereo width.
     */
    private class Freeverb(private val spread: Int) {
        private var combs = Array(8) { DoubleArray(1) }
        private val combIdx = IntArray(8)
        private val combStore = DoubleArray(8)
        private var alls = Array(4) { DoubleArray(1) }
        private val allIdx = IntArray(4)

        fun configure(rate: Double) {
            val scale = rate / 44_100.0
            combs = Array(8) { DoubleArray(max(1, ((COMB[it] + spread) * scale).toInt())) }
            alls = Array(4) { DoubleArray(max(1, ((ALLPASS[it] + spread) * scale).toInt())) }
            clear()
        }

        fun clear() {
            for (c in combs) c.fill(0.0)
            for (a in alls) a.fill(0.0)
            combIdx.fill(0)
            allIdx.fill(0)
            combStore.fill(0.0)
        }

        fun tick(input: Double): Double {
            var out = 0.0
            for (k in 0 until 8) {
                val buf = combs[k]
                val idx = combIdx[k]
                val y = buf[idx]
                var store = y * (1 - DAMP) + combStore[k] * DAMP
                if (abs(store) < 1e-25) store = 0.0
                combStore[k] = store
                buf[idx] = input + store * FEEDBACK
                combIdx[k] = if (idx + 1 == buf.size) 0 else idx + 1
                out += y
            }
            for (k in 0 until 4) {
                val buf = alls[k]
                val idx = allIdx[k]
                val b = buf[idx]
                val y = -out + b
                var w = out + b * ALL_FEEDBACK
                if (abs(w) < 1e-25) w = 0.0
                buf[idx] = w
                allIdx[k] = if (idx + 1 == buf.size) 0 else idx + 1
                out = y
            }
            return out
        }

        companion object {
            val COMB = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
            val ALLPASS = intArrayOf(556, 441, 341, 225)
            const val FEEDBACK = 0.86
            const val DAMP = 0.25
            const val ALL_FEEDBACK = 0.5
        }
    }

    private companion object {
        val SQRT2 = sqrt(2.0)
    }
}
