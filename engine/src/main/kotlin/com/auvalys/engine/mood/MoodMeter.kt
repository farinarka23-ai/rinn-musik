package com.auvalys.engine.mood

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max

/** How lively a song sounds, measured by [MoodMeter] (owner, 28 Nov 2026: "abis lagu sad terus jadi dj kan ga lucu"). */
data class SongMood(
    /** 0 = calm (sad ballad, acoustic, slowed) .. 1 = party (DJ, EDM, funkot). */
    val energy: Float,
    /** The beat, 60-200 BPM. */
    val bpm: Float,
    /** How clear and steady the beat is, 0..1 (four-on-the-floor dance music is high, a ballad low). */
    val pulse: Float,
    /** Average level of the sounding parts as streamed, before any of the app's processing, dBFS. */
    val levelDb: Float,
    /** Share of the energy below about 120 Hz (kick, bass). */
    val bassShare: Float,
    /** Share of the energy above about 3 kHz (hi-hats, cymbals, bright synths). */
    val brightShare: Float,
)

/**
 * Listens to a song while it plays (any rate, mono or interleaved stereo, -1..1) and describes how lively it is. Cheap
 * enough for the audio thread of a weak phone: three one-pole filters and three sums per sample, and nothing at all once
 * it has heard enough. The first [SKIP_S] seconds (intros) are skipped, then [LISTEN_S] seconds are kept as 10 ms
 * energies; [result] works on those (about 0.5 M multiply-adds, run it off the audio thread).
 */
class MoodMeter(sampleRate: Int) {
    private val hop = max(1, sampleRate / HOPS_PER_S)
    private val bassK = onePole(120.0, sampleRate)
    private val brightK = onePole(3000.0, sampleRate)

    private var b1 = 0f
    private var b2 = 0f
    private var h1 = 0f
    private var sumAll = 0.0
    private var sumBass = 0.0
    private var sumBright = 0.0
    private var inHop = 0
    private var skipped = 0

    private val all = FloatArray(MAX_HOPS)
    private val bass = FloatArray(MAX_HOPS)
    private val bright = FloatArray(MAX_HOPS)

    /** 10 ms steps kept so far. */
    var hops = 0
        private set

    /** True once [LISTEN_S] seconds are in: [push] does nothing more. */
    val full: Boolean get() = hops >= MAX_HOPS

    /** True when enough was heard for a [result]. */
    val enough: Boolean get() = hops >= MIN_HOPS

    /** [frames] frames of [samples] with [channels] interleaved channels (1 or 2). */
    fun push(samples: FloatArray, frames: Int, channels: Int) {
        if (hops >= MAX_HOPS) return
        val step = if (channels >= 2) channels else 1
        var i = 0
        for (f in 0 until frames) {
            val x = if (step >= 2) (samples[i] + samples[i + 1]) * 0.5f else samples[i]
            i += step
            b1 += bassK * (x - b1)
            b2 += bassK * (b1 - b2)
            h1 += brightK * (x - h1)
            val hi = x - h1
            sumAll += (x * x).toDouble()
            sumBass += (b2 * b2).toDouble()
            sumBright += (hi * hi).toDouble()
            if (++inHop == hop) {
                endHop()
                if (hops >= MAX_HOPS) return
            }
        }
    }

    private fun endHop() {
        if (skipped < SKIP_HOPS) {
            skipped++
        } else {
            all[hops] = (sumAll / hop).toFloat()
            bass[hops] = (sumBass / hop).toFloat()
            bright[hops] = (sumBright / hop).toFloat()
            hops++
        }
        sumAll = 0.0
        sumBass = 0.0
        sumBright = 0.0
        inHop = 0
    }

    /** The song's mood from what was heard, or null when fewer than [MIN_S] seconds were (or it was all silence). */
    fun result(): SongMood? {
        val n = hops
        if (n < MIN_HOPS) return null
        // level and band shares over the sounding steps (above -60 dBFS)
        var e = 0.0
        var eb = 0.0
        var eh = 0.0
        var sounding = 0
        for (t in 0 until n) {
            if (all[t] < 1e-6f) continue
            e += all[t]
            eb += bass[t]
            eh += bright[t]
            sounding++
        }
        if (sounding < MIN_HOPS / 2 || e <= 0.0) return null
        val levelDb = 10 * log10(e / sounding)

        // onset envelope: rises of the full-band and the bass energy in dB
        val env = FloatArray(n)
        for (t in 1 until n) {
            val rf = db(all[t]) - db(all[t - 1])
            val rb = db(bass[t]) - db(bass[t - 1])
            env[t] = (max(0f, rf) + max(0f, rb))
        }
        val (bpm, pulse) = beat(env)
        val mood =
            SongMood(
                energy = 0f,
                bpm = bpm.toFloat(),
                pulse = pulse.toFloat(),
                levelDb = levelDb.toFloat(),
                bassShare = (eb / e).toFloat(),
                brightShare = (eh / e).toFloat(),
            )
        return mood.copy(energy = energyOf(mood))
    }

    /**
     * The tempo and how clear it is: the envelope without its slow trend (0.5 s mean), normalised autocorrelation over
     * 60-200 BPM, the best lag weighted towards moderate tempi (log-normal around 115 BPM, one octave wide) so a song is
     * not read at double or half speed; pulse = the unweighted correlation at that lag.
     */
    private fun beat(onset: FloatArray): Pair<Double, Double> {
        val n = onset.size
        val win = HOPS_PER_S / 4
        val prefix = DoubleArray(n + 1)
        for (i in 0 until n) prefix[i + 1] = prefix[i] + onset[i]
        val env = DoubleArray(n)
        for (i in 0 until n) {
            val a = (i - win).coerceAtLeast(0)
            val b = (i + win + 1).coerceAtMost(n)
            env[i] = (onset[i] - (prefix[b] - prefix[a]) / (b - a)).coerceAtLeast(0.0)
        }
        var zero = 0.0
        for (v in env) zero += v * v
        zero /= n
        if (zero < 1e-12) return 0.0 to 0.0
        val minLag = HOPS_PER_S * 60 / 200
        val maxLag = HOPS_PER_S * 60 / 60
        var best = minLag
        var bestScore = Double.NEGATIVE_INFINITY
        var bestR = 0.0
        val r = DoubleArray(maxLag + 2)
        for (lag in minLag - 1..maxLag + 1) {
            var s = 0.0
            for (i in lag until n) s += env[i] * env[i - lag]
            r[lag] = s / (n - lag) / zero
        }
        for (lag in minLag..maxLag) {
            val bpm = 60.0 * HOPS_PER_S / lag
            val oct = ln(bpm / 115.0) / ln(2.0)
            val score = r[lag] * exp(-0.5 * oct * oct)
            if (score > bestScore) {
                bestScore = score
                best = lag
                bestR = r[lag]
            }
        }
        // parabolic refinement of the period
        val a = r[best - 1]
        val b = r[best]
        val c = r[best + 1]
        val den = a - 2 * b + c
        val shift = if (den < 0) (0.5 * (a - c) / den).coerceIn(-0.5, 0.5) else 0.0
        return 60.0 * HOPS_PER_S / (best + shift) to bestR.coerceIn(0.0, 1.0)
    }

    companion object {
        const val HOPS_PER_S = 100
        const val SKIP_S = 8
        const val LISTEN_S = 60
        const val MIN_S = 20
        private const val SKIP_HOPS = SKIP_S * HOPS_PER_S
        private const val MAX_HOPS = LISTEN_S * HOPS_PER_S
        private const val MIN_HOPS = MIN_S * HOPS_PER_S

        private fun onePole(hz: Double, rate: Int): Float = (1 - exp(-2 * Math.PI * hz / rate)).toFloat()

        private fun db(x: Float): Float = 10f * log10(x + 1e-9f)

        /**
         * The energy: loud masters, a clear beat and bright highs make a song lively. Level -18..-8 dBFS -> 0..1 (x 0.45),
         * pulse 0.20..0.45 -> 0..1 (x 0.30), bright share 0.015..0.055 -> 0..1 (x 0.25). Calibrated 28 Nov 2026 on 22
         * songs (MoodLiveCompare): Indonesian and English ballads and ordinary songs 0.04-0.47 (Penjaga Hati 0.22, Aku
         * Ikhlas 0.44, Someone You Loved 0.47, its slowed edit 0.04), upbeat pop 0.61-0.70 (Uptown Funk 0.63, Faded 0.70),
         * DJ / funkot / remixes 0.66-0.87. Tempo and the count of drum hits did not separate them and are not used.
         */
        fun energyOf(m: SongMood): Float {
            fun ramp(x: Float, a: Float, b: Float) = ((x - a) / (b - a)).coerceIn(0f, 1f)
            return (0.45f * ramp(m.levelDb, -18f, -8f) + 0.30f * ramp(m.pulse, 0.20f, 0.45f) + 0.25f * ramp(m.brightShare, 0.015f, 0.055f))
                .coerceIn(0f, 1f)
        }
    }
}
