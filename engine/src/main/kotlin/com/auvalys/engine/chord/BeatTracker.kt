package com.auvalys.engine.chord

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Finds the beats of a song from its onset envelope: the tempo from the envelope's self-similarity (weighted towards
 * moderate tempi, so a song is not read at double or half speed without reason), then the beat times by dynamic
 * programming: every beat sits on a strong onset and beats keep close to one period apart.
 */
internal object BeatTracker {
    class Beats(val times: DoubleArray, val bpm: Double, val confident: Boolean)

    fun track(onset: FloatArray, rate: Double, start: Double, seconds: Double): Beats {
        val n = onset.size
        if (n < (rate * 4).toInt()) return grid(seconds, 0.5, 120.0)
        // remove the slow trend (0.5 s running mean), keep the rises, normalise
        val win = (rate * 0.25).toInt().coerceAtLeast(1)
        val prefix = DoubleArray(n + 1)
        for (i in 0 until n) prefix[i + 1] = prefix[i] + onset[i]
        val env = DoubleArray(n)
        for (i in 0 until n) {
            val a = (i - win).coerceAtLeast(0)
            val b = (i + win + 1).coerceAtMost(n)
            val mean = (prefix[b] - prefix[a]) / (b - a)
            env[i] = (onset[i] - mean).coerceAtLeast(0.0)
        }
        var sq = 0.0
        for (v in env) sq += v * v
        val std = sqrt(sq / n)
        if (std < 1e-9) return grid(seconds, 0.5, 120.0)
        for (i in 0 until n) env[i] /= std

        // tempo: autocorrelation over 50-200 BPM, weighted by a log-normal around 115 BPM (one octave wide)
        val minLag = (rate * 60 / 200).toInt().coerceAtLeast(2)
        val maxLag = (rate * 60 / 50).toInt().coerceAtMost(n / 2)
        if (maxLag <= minLag + 2) return grid(seconds, 0.5, 120.0)
        val ac = DoubleArray(maxLag + 2)
        for (lag in minLag - 1..maxLag + 1) {
            var s = 0.0
            for (i in lag until n) s += env[i] * env[i - lag]
            ac[lag] = s / (n - lag)
        }
        var zero = 0.0
        for (v in env) zero += v * v
        zero /= n
        var best = -1
        var bestScore = Double.NEGATIVE_INFINITY
        for (lag in minLag..maxLag) {
            val bpm = 60 * rate / lag
            val oct = ln(bpm / 115.0) / ln(2.0)
            val prior = exp(-0.5 * oct * oct / (0.9 * 0.9))
            val score = ac[lag] * prior
            if (score > bestScore) {
                bestScore = score
                best = lag
            }
        }
        // parabolic refinement of the period
        val y0 = ac[best - 1]
        val y1 = ac[best]
        val y2 = ac[best + 1]
        val den = y0 - 2 * y1 + y2
        val period = best + if (den < 0) (0.5 * (y0 - y2) / den).coerceIn(-0.5, 0.5) else 0.0
        val bpm = 60 * rate / period
        // a weak periodicity: no clear beat (rubato, speech, ambient)
        val confident = zero > 0 && ac[best] / zero > 0.08

        // dynamic programming: score(t) = env(t) + best earlier beat 0.5-2 periods back, penalised by how far the gap
        // is from one period (squared log ratio, tightness 100)
        val score = DoubleArray(n)
        val back = IntArray(n) { -1 }
        val lo = (period / 2).toInt().coerceAtLeast(1)
        val hi = (period * 2).toInt()
        val penalty = DoubleArray(hi + 1) { d -> if (d == 0) 0.0 else ln(d / period).let { 100.0 * it * it } }
        for (t in 0 until n) {
            var bestPrev = -1
            var bestVal = 0.0
            val from = (t - hi).coerceAtLeast(0)
            val to = t - lo
            var tau = to
            while (tau >= from) {
                val v = score[tau] - penalty[t - tau]
                if (bestPrev < 0 || v > bestVal) {
                    bestVal = v
                    bestPrev = tau
                }
                tau--
            }
            score[t] = env[t] + if (bestPrev >= 0 && bestVal > 0) bestVal else 0.0
            back[t] = if (bestPrev >= 0 && bestVal > 0) bestPrev else -1
        }
        // end on the best beat of the last period
        var end = n - 1
        var endVal = Double.NEGATIVE_INFINITY
        for (t in (n - period.toInt() - 1).coerceAtLeast(0) until n) {
            if (score[t] > endVal) {
                endVal = score[t]
                end = t
            }
        }
        val frames = ArrayList<Int>()
        var t = end
        while (t >= 0) {
            frames += t
            t = back[t]
        }
        frames.reverse()
        if (frames.size < 4) return grid(seconds, 60.0 / bpm.coerceIn(50.0, 200.0), bpm)
        val beats = ArrayList<Double>()
        val step = period / rate
        // fill the start and the end of the song with beats one period apart
        var first = start + frames[0] / rate
        val lead = ArrayList<Double>()
        while (first - step > 0.02) {
            first -= step
            lead += first
        }
        lead.reverse()
        beats += lead
        for (f in frames) beats += start + f / rate
        var last = beats.last()
        while (last + step < seconds - 0.02) {
            last += step
            beats += last
        }
        // never two beats closer than a third of a period (a fill-in at a weak spot of the path)
        val clean = ArrayList<Double>()
        for (b in beats) if (clean.isEmpty() || b - clean.last() > step / 3) clean += b
        return Beats(clean.toDoubleArray(), bpm, confident)
    }

    /** Evenly spaced beats [step] s apart (no beat found). */
    fun grid(seconds: Double, step: Double, bpm: Double): Beats {
        val count = (seconds / step).toInt().coerceAtLeast(1)
        return Beats(DoubleArray(count) { it * step }, bpm, false)
    }
}
