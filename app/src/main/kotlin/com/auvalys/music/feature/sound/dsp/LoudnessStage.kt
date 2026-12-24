package com.auvalys.music.feature.sound.dsp

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tanh

/**
 * Volume normalization with a look-ahead peak limiter (FEATURES 15.2), deliberately the last of the app's stages.
 *
 * - The stage always delays audio by 5 ms, also when off, so switching it never shifts timing.
 * - Gain changes glide over 40 ms; a new stream starts directly at its gain ([startStream]).
 * - Limiter: 5 ms look-ahead, ceiling -0.5 dBFS, soft knee from -1 dBFS, fast attack within the look-ahead, 120 ms
 *   release; it keeps running while the gain glides back to 1 after switching off.
 * - Non-finite input samples become silence. Between gapless songs the delay line carries over (see SoundChain).
 */
class LoudnessStage {
    private var rate = 48_000.0
    private var channels = 2
    private var delay = 240

    private var ring = FloatArray(0)
    private var writePos = 0
    private var filled = 0

    // sliding window maximum of the gained frame peaks (monotonic deque over the look-ahead)
    private var dqIndex = LongArray(0)
    private var dqValue = FloatArray(0)
    private var dqHead = 0
    private var dqSize = 0
    private var frameCounter = 0L

    private var gain = 1.0
    private var gainTarget = 1.0
    private var glideStep = 0.0
    private var env = 1.0
    private var attack = 0.0
    private var release = 0.0
    @Volatile var enabled = false

    fun configure(sampleRate: Int, channelCount: Int) {
        rate = sampleRate.toDouble()
        channels = channelCount
        delay = max(1, (rate * 0.005).toInt())
        ring = FloatArray(delay * channels)
        dqIndex = LongArray(delay + 2)
        dqValue = FloatArray(delay + 2)
        attack = 1.0 - exp(-1.0 / (rate * 0.001))
        release = 1.0 - exp(-1.0 / (rate * 0.120))
        reset()
    }

    /** Clears the delay line and the limiter (seek / flush); the gain stays. */
    fun reset() {
        ring.fill(0f)
        writePos = 0
        filled = 0
        dqHead = 0
        dqSize = 0
        frameCounter = 0
        env = 1.0
    }

    /** A new stream begins: its gain applies at once, without a glide. */
    fun startStream(gainDb: Double) {
        gainTarget = dbToLinear(gainDb)
        gain = gainTarget
        glideStep = 0.0
    }

    /** A setting changed mid-stream: glide to the new gain over 40 ms. */
    fun setGain(gainDb: Double) {
        val t = dbToLinear(gainDb)
        if (t == gainTarget) return
        gainTarget = t
        glideStep = (gainTarget - gain) / (rate * 0.040)
    }

    private val limiting: Boolean get() = enabled || gain != 1.0 || gainTarget != 1.0 || env < 1.0

    /**
     * Processes [frames] frames from [input] into [output] (both interleaved, may be the same array). Output lags by
     * the 5 ms delay; the first 5 ms after a reset are silence.
     */
    fun process(input: FloatArray, output: FloatArray, frames: Int) {
        val ch = channels
        val limit = limiting
        var i = 0
        for (f in 0 until frames) {
            // gain glide
            if (glideStep != 0.0) {
                gain += glideStep
                if ((glideStep > 0 && gain >= gainTarget) || (glideStep < 0 && gain <= gainTarget)) {
                    gain = gainTarget
                    glideStep = 0.0
                }
            }
            val g = gain
            var peak = 0f
            val base = writePos * ch
            for (c in 0 until ch) {
                var x = input[i + c]
                if (x.isNaN() || x.isInfinite()) x = 0f
                val s = if (g == 1.0) x else (x * g).toFloat()
                val delayed = ring[base + c]
                ring[base + c] = s
                output[i + c] = delayed
                val a = abs(s)
                if (a > peak) peak = a
            }
            if (limit) {
                pushPeak(peak)
                // the window covers every frame between the one leaving now and the newest one
                val m = windowMax()
                val wanted = if (m <= KNEE) 1.0 else curve(m.toDouble()) / m
                env += (wanted - env) * (if (wanted < env) attack else release)
                if (env > 0.99999 && wanted >= 1.0) env = 1.0
                if (env < 1.0) {
                    for (c in 0 until ch) {
                        val y = output[i + c] * env
                        output[i + c] = y.coerceIn(-CEILING, CEILING).toFloat()
                    }
                } else {
                    for (c in 0 until ch) output[i + c] = output[i + c].coerceIn(-CEILING_F, CEILING_F)
                }
            }
            writePos = if (writePos + 1 == delay) 0 else writePos + 1
            if (filled < delay) filled++
            frameCounter++
            i += ch
        }
    }

    private fun pushPeak(p: Float) {
        val cap = dqIndex.size
        // drop smaller values from the back
        while (dqSize > 0) {
            val back = (dqHead + dqSize - 1) % cap
            if (dqValue[back] <= p) dqSize-- else break
        }
        val pos = (dqHead + dqSize) % cap
        dqIndex[pos] = frameCounter
        dqValue[pos] = p
        dqSize++
        // drop values that left the window (older than delay frames)
        while (dqSize > 0 && dqIndex[dqHead] <= frameCounter - delay - 1) {
            dqHead = (dqHead + 1) % cap
            dqSize--
        }
    }

    private fun windowMax(): Float = if (dqSize == 0) 0f else dqValue[dqHead]

    private fun curve(p: Double): Double = KNEE + (CEILING - KNEE) * tanh((p - KNEE) / (CEILING - KNEE))

    companion object {
        /** -0.5 dBFS. */
        const val CEILING = 0.94406
        const val CEILING_F = 0.94406f
        /** -1 dBFS. */
        const val KNEE = 0.89125f

        fun dbToLinear(db: Double): Double = 10.0.pow(db / 20.0)
    }
}
