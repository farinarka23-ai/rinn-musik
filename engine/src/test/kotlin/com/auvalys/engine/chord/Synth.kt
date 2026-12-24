package com.auvalys.engine.chord

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Test songs made of additive tones: a re-struck chord pad (each note with ten harmonics falling as 1/h), a bass
 * note per beat, optional drums (kick, snare, hi-hat), an optional melody that also sings notes outside the chord,
 * white noise and a detuning of the whole song.
 */
internal object Synth {
    class Song(val pcm: FloatArray, val rate: Int, val truth: List<ChordSegment>, val beats: DoubleArray)

    fun render(
        progression: List<Pair<Chord, Int>>,
        bpm: Double = 120.0,
        rate: Int = 22050,
        detuneCents: Double = 0.0,
        noise: Double = 0.003,
        drums: Boolean = true,
        melody: Boolean = false,
        leadSilence: Double = 0.0,
        seed: Long = 7,
    ): Song {
        val rnd = Random(seed)
        val beat = 60.0 / bpm
        val totalBeats = progression.sumOf { it.second }
        val seconds = leadSilence + totalBeats * beat + 1.0
        val n = (seconds * rate).toInt()
        val out = FloatArray(n)
        val tune = 2.0.pow(detuneCents / 1200)
        fun hz(midi: Double) = 440.0 * 2.0.pow((midi - 69) / 12) * tune

        fun note(midi: Double, start: Double, len: Double, gain: Double, harmonics: Int = 10, vibrato: Double = 0.0) {
            val f0 = hz(midi)
            val a = (start * rate).toInt().coerceAtLeast(0)
            val b = ((start + len) * rate).toInt().coerceAtMost(n)
            val phases = DoubleArray(harmonics) { rnd.nextDouble() * 2 * PI }
            for (h in 1..harmonics) {
                val f = f0 * h
                if (f > rate * 0.45) break
                val amp = gain / h
                val ph = phases[h - 1]
                // vibrato of [vibrato] cents at 5.5 Hz, as phase modulation
                val depth = f * (2.0.pow(vibrato / 1200) - 1) / 5.5
                for (i in a until b) {
                    val t = (i - a).toDouble() / rate
                    // attack 6 ms, decay towards 35 % with 0.5 s, release over the last 30 ms
                    val env = (t / 0.006).coerceAtMost(1.0) * (0.35 + 0.65 * exp(-t / 0.5)) * ((b - i).toDouble() / (0.03 * rate)).coerceAtMost(1.0)
                    val vib = if (vibrato > 0) depth * sin(2 * PI * 5.5 * t) else 0.0
                    out[i] += (amp * env * sin(2 * PI * f * t + ph + vib)).toFloat()
                }
            }
        }

        val truth = ArrayList<ChordSegment>()
        val beatTimes = ArrayList<Double>()
        if (leadSilence > 0) truth += ChordSegment(0, (leadSilence * 1000).toLong(), null)
        var t = leadSilence
        for ((chord, beats) in progression) {
            val start = t
            for (k in 0 until beats) {
                beatTimes += t
                // the pad: root a fifth below middle C's octave, the chord tones above it
                note(48.0 + chord.root, t, beat, 0.10)
                for (iv in chord.quality.intervals) note(60.0 + chord.root + iv, t, beat, 0.08)
                val bassPc = if (chord.bass >= 0) chord.bass else chord.root
                note(36.0 + bassPc, t, beat, 0.16, harmonics = 6)
                t += beat
            }
            truth += ChordSegment((start * 1000).toLong(), (t * 1000).toLong(), chord)
            if (melody) {
                // eighth notes: mostly chord tones, every third one a step outside the chord
                var m = start
                var i = 0
                while (m < t - 1e-6) {
                    val tones = chord.tones
                    val pc = if (i % 3 == 2) Music.pc(tones[0] + 2) else tones[rnd.nextInt(tones.size)]
                    note(72.0 + pc, m, beat / 2, 0.09, harmonics = 6, vibrato = 35.0)
                    m += beat / 2
                    i++
                }
            }
        }
        if (drums) {
            for ((k, bt) in beatTimes.withIndex()) {
                val bar = k % 4
                if (bar == 0 || bar == 2) kick(out, rate, bt)
                if (bar == 1 || bar == 3) snare(out, rate, bt, rnd)
                hat(out, rate, bt, rnd)
                hat(out, rate, bt + beat / 2, rnd)
            }
        }
        for (i in 0 until n) out[i] += (noise * (rnd.nextDouble() * 2 - 1)).toFloat()
        return Song(out, rate, truth, beatTimes.toDoubleArray())
    }

    private fun kick(out: FloatArray, rate: Int, t: Double) {
        val a = (t * rate).toInt()
        var ph = 0.0
        for (i in 0 until (0.18 * rate).toInt()) {
            val k = a + i
            if (k >= out.size) break
            val s = i.toDouble() / rate
            val f = 50 + 70 * exp(-s / 0.03)
            ph += 2 * PI * f / rate
            out[k] += (0.5 * exp(-s / 0.07) * sin(ph)).toFloat()
        }
    }

    private fun snare(out: FloatArray, rate: Int, t: Double, rnd: Random) {
        val a = (t * rate).toInt()
        for (i in 0 until (0.15 * rate).toInt()) {
            val k = a + i
            if (k >= out.size) break
            val s = i.toDouble() / rate
            out[k] += (0.25 * exp(-s / 0.05) * (rnd.nextDouble() * 2 - 1) + 0.12 * exp(-s / 0.04) * sin(2 * PI * 190 * s)).toFloat()
        }
    }

    private fun hat(out: FloatArray, rate: Int, t: Double, rnd: Random) {
        val a = (t * rate).toInt()
        var prev = 0.0
        for (i in 0 until (0.04 * rate).toInt()) {
            val k = a + i
            if (k >= out.size) break
            val s = i.toDouble() / rate
            val w = rnd.nextDouble() * 2 - 1
            // a first difference keeps mostly the highs
            out[k] += (0.12 * exp(-s / 0.012) * (w - prev)).toFloat()
            prev = w
        }
    }
}
