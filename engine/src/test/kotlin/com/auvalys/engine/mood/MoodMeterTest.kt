package com.auvalys.engine.mood

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The meter on made-up audio: a dance beat, a soft pad, too little audio. Real songs: MoodLiveCompare. */
class MoodMeterTest {
    private val rate = 48_000

    /** [seconds] of stereo audio from [sample] (time in seconds -> -1..1), pushed in 20 ms blocks like the player does. */
    private fun measure(seconds: Int, sample: (Double) -> Float): SongMood? {
        val meter = MoodMeter(rate)
        val frames = rate / 50
        val buf = FloatArray(frames * 2)
        var t = 0
        while (t < seconds * rate) {
            for (f in 0 until frames) {
                val v = sample((t + f).toDouble() / rate)
                buf[2 * f] = v
                buf[2 * f + 1] = v
            }
            meter.push(buf, frames, 2)
            t += frames
        }
        return meter.result()
    }

    /** A loud mastered dance loop: kick on every beat, bass, bright open hi-hats on every eighth. */
    private fun dance(bpm: Double): (Double) -> Float {
        val noise = Random(7)
        val beat = 60.0 / bpm
        return { t ->
            val inBeat = t % beat
            val kick = 0.9 * exp(-inBeat / 0.08) * sin(2 * PI * 55 * inBeat)
            val eighth = t % (beat / 2)
            val hat = 0.35 * (noise.nextDouble() * 2 - 1) * exp(-eighth / 0.03)
            val bass = 0.3 * sin(2 * PI * 110 * t)
            (kick + hat + bass).coerceIn(-1.0, 1.0).toFloat()
        }
    }

    /** A quiet pad slowly swelling, one note and a little air. */
    private fun pad(): (Double) -> Float {
        val noise = Random(3)
        return { t ->
            val swell = 0.5 + 0.5 * sin(2 * PI * 0.07 * t)
            (0.12 * swell * sin(2 * PI * 220 * t) + 0.002 * (noise.nextDouble() * 2 - 1)).toFloat()
        }
    }

    @Test
    fun aDanceBeatIsLivelyWithItsTempo() {
        val m = assertNotNull(measure(70, dance(128.0)))
        assertTrue(abs(m.bpm - 128f) < 3f, "bpm ${m.bpm}")
        assertTrue(m.pulse > 0.3f, "pulse ${m.pulse}")
        assertTrue(m.energy > 0.5f, "energy ${m.energy}")
    }

    @Test
    fun aSoftPadIsCalmerThanADanceBeat() {
        val calm = assertNotNull(measure(70, pad()))
        val party = assertNotNull(measure(70, dance(128.0)))
        assertTrue(calm.levelDb < party.levelDb, "level ${calm.levelDb} vs ${party.levelDb}")
        assertTrue(calm.energy + 0.25f < party.energy, "energy ${calm.energy} vs ${party.energy}")
    }

    @Test
    fun tooLittleAudioGivesNothing() {
        // 8 s are skipped, 20 s must follow
        assertNull(measure(25, dance(120.0)))
        assertNull(measure(60) { 0f })
    }
}
