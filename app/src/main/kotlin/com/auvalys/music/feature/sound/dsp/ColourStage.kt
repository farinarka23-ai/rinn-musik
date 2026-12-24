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

/** Extra effects of the sound styles. */
enum class SoundFx { NONE, BASS, KARAOKE, ECHO, WIDE, UNDERWATER, NEXT_ROOM, RADIO, TELEPHONE, VINYL, PULSE }

/**
 * The sound-style colour stage: effect -> lo-fi filter -> reverb -> 8D pan -> soft limiter (FEATURES 15.1).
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

    // extra effect: fades out before another one takes its place
    private var fxTarget = SoundFx.NONE
    private var fx = SoundFx.NONE
    private var fxMix = 0.0
    private val low = DoubleArray(2)
    private val high = DoubleArray(2)
    private var echoBuf = Array(2) { DoubleArray(1) }
    private var echoPos = 0
    private var pulsePhase = 0.0
    private var noise = 0x2545F491
    private var fxL = 0.0
    private var fxR = 0.0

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
        echoBuf = Array(2) { DoubleArray(max(1, (rate * 0.28).toInt())) }
        reverbL.configure(rate)
        reverbR.configure(rate)
        reset()
    }

    fun reset() {
        lpState.fill(0.0)
        fx = fxTarget
        fxMix = if (fx == SoundFx.NONE) 0.0 else 1.0
        clearFx()
        reverbL.clear()
        reverbR.clear()
        reverbRunning = false
        tailEnergy = 0.0
        // jump to the targets: after a seek there is nothing to fade from
        lofiMix = lofiTarget
        amount = amountTarget
        panDepth = panTarget
    }

    fun setTargets(reverbAmount: Float, lofi: Boolean, pan8d: Boolean, effect: SoundFx = SoundFx.NONE) {
        fxTarget = effect
        amountTarget = reverbAmount.toDouble().coerceIn(0.0, 1.5)
        lofiTarget = if (lofi) 1.0 else 0.0
        panTarget = if (pan8d && channels == 2) 1.0 else 0.0
    }

    /** Bit-exact passthrough possible. */
    val idle: Boolean
        get() = lofiMix == 0.0 && lofiTarget == 0.0 && amount == 0.0 && amountTarget == 0.0 && panDepth == 0.0 && panTarget == 0.0 && !reverbRunning && fx == SoundFx.NONE && fxTarget == SoundFx.NONE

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

            if (fx != fxTarget) {
                fxMix = approach(fxMix, 0.0)
                if (fxMix == 0.0) {
                    fx = fxTarget
                    clearFx()
                }
            } else if (fx != SoundFx.NONE) {
                fxMix = approach(fxMix, 1.0)
            }
            if (fx != SoundFx.NONE) {
                effect(l, r, stereo)
                l += (fxL - l) * fxMix
                r += (fxR - r) * fxMix
            }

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

    private fun clearFx() {
        low.fill(0.0)
        high.fill(0.0)
        for (b in echoBuf) b.fill(0.0)
        echoPos = 0
        pulsePhase = 0.0
    }

    private fun coef(hz: Double): Double = 1.0 - exp(-2.0 * PI * hz / rate)

    /** One-pole low-pass of channel [ch] with its state in [state]. */
    private fun lowPass(state: DoubleArray, ch: Int, x: Double, k: Double): Double {
        state[ch] += k * (x - state[ch])
        if (abs(state[ch]) < 1e-25) state[ch] = 0.0
        return state[ch]
    }

    /** Keeps only the band between [from] and [to] Hz, with [gain]. */
    private fun band(ch: Int, x: Double, from: Double, to: Double, gain: Double): Double {
        val top = lowPass(low, ch, x, coef(to))
        return (top - lowPass(high, ch, top, coef(from))) * gain
    }

    /** Writes the effect's version of one frame to [fxL] and [fxR]. */
    private fun effect(l: Double, r: Double, stereo: Boolean) {
        fxL = l
        fxR = r
        when (fx) {
            SoundFx.NONE -> {}
            SoundFx.BASS -> {
                val k = coef(140.0)
                fxL = l * 0.85 + lowPass(low, 0, l, k) * 1.1
                fxR = r * 0.85 + lowPass(low, 1, r, k) * 1.1
            }
            SoundFx.KARAOKE ->
                // the voice is usually in the middle: keep the sides and give the bass back
                if (stereo) {
                    val bass = lowPass(low, 0, (l + r) * 0.5, coef(160.0))
                    fxL = (l - r) * 0.8 + bass
                    fxR = (r - l) * 0.8 + bass
                }
            SoundFx.ECHO -> {
                val oldL = echoBuf[0][echoPos]
                val oldR = echoBuf[1][echoPos]
                echoBuf[0][echoPos] = l + oldL * 0.4
                echoBuf[1][echoPos] = r + oldR * 0.4
                echoPos = (echoPos + 1) % echoBuf[0].size
                fxL = l * 0.9 + oldL * 0.45
                fxR = r * 0.9 + oldR * 0.45
            }
            SoundFx.WIDE ->
                if (stereo) {
                    val mid = (l + r) * 0.5
                    val side = (l - r) * 0.9
                    fxL = mid + side
                    fxR = mid - side
                }
            SoundFx.UNDERWATER -> {
                val k = coef(550.0)
                fxL = lowPass(low, 0, l, k) * 1.25
                fxR = lowPass(low, 1, r, k) * 1.25
            }
            SoundFx.NEXT_ROOM -> {
                val k = coef(900.0)
                fxL = lowPass(high, 0, lowPass(low, 0, l, k), k)
                fxR = lowPass(high, 1, lowPass(low, 1, r, k), k)
            }
            SoundFx.RADIO -> {
                fxL = band(0, l, 400.0, 3500.0, 1.5)
                fxR = band(1, r, 400.0, 3500.0, 1.5)
            }
            SoundFx.TELEPHONE -> {
                val m = band(0, (l + r) * 0.5, 700.0, 2800.0, 2.0)
                fxL = m
                fxR = m
            }
            SoundFx.VINYL -> {
                noise = noise xor (noise shl 13)
                noise = noise xor (noise ushr 17)
                noise = noise xor (noise shl 5)
                // a rare short click over a very quiet hiss
                val crackle = if ((noise and 0x3FFF) == 0) 0.08 else (noise % 1000) * 0.000003
                val k = coef(7000.0)
                fxL = lowPass(low, 0, l, k) + crackle
                fxR = lowPass(low, 1, r, k) + crackle
            }
            SoundFx.PULSE -> {
                pulsePhase += 2.0 * PI * 2.0 / rate
                if (pulsePhase > 2.0 * PI) pulsePhase -= 2.0 * PI
                val g = 0.7 + 0.3 * cos(pulsePhase)
                fxL = l * g
                fxR = r * g
            }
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
