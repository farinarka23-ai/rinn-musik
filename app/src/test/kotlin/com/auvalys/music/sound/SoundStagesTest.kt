package com.auvalys.music.sound

import com.auvalys.music.feature.sound.dsp.ColourStage
import com.auvalys.music.feature.sound.dsp.EqStage
import com.auvalys.music.feature.sound.dsp.LoudnessStage
import com.auvalys.music.feature.sound.eq.BUILT_IN_PRESETS
import com.auvalys.music.feature.sound.eq.EqMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class SoundStagesTest {
    private val rate = 48_000

    private fun sine(frames: Int, freq: Double, amp: Double, start: Int = 0): FloatArray {
        val b = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val v = (amp * sin(2 * PI * freq * (start + f) / rate)).toFloat()
            b[2 * f] = v
            b[2 * f + 1] = v
        }
        return b
    }

    @Test
    fun flatEqualizerPassesBitExact() {
        val eq = EqStage()
        eq.configure(rate, 2)
        eq.update(EqMath.sliderConfig(List(10) { 0.0 }), 1)
        val input = sine(4800, 440.0, 0.5)
        val copy = input.copyOf()
        eq.process(copy, 4800)
        // the flat slider curve has no active band: after the fade-in from dry the audio is unchanged
        val again = sine(4800, 440.0, 0.5, 4800)
        val copy2 = again.copyOf()
        eq.process(copy2, 4800)
        for (i in again.indices) assertEquals(again[i], copy2[i], 1e-6f)
    }

    @Test
    fun sliderMovesAreClickFreeAndFinite() {
        val eq = EqStage()
        eq.configure(rate, 2)
        eq.update(EqMath.sliderConfig(BUILT_IN_PRESETS[1].gains.toList()), 1)
        var pos = 0
        var maxJump = 0f
        var last = 0f
        for (block in 0 until 40) {
            // move the bass band up and down by 6 dB every block
            val g = BUILT_IN_PRESETS[1].gains.toMutableList()
            g[0] = if (block % 2 == 0) 12.0 else 0.0
            eq.update(EqMath.sliderConfig(g), 2L + block)
            val buf = sine(480, 100.0, 0.3, pos)
            eq.process(buf, 480)
            for (f in 0 until 480) {
                val v = buf[2 * f]
                assertTrue(v.isFinite())
                if (pos + f > 0) maxJump = maxOf(maxJump, abs(v - last))
                last = v
            }
            pos += 480
        }
        // a 100 Hz sine moves at most ~0.04 per sample at this level; a click would jump far more
        assertTrue("jump $maxJump", maxJump < 0.12f)
    }

    @Test
    fun equalizerNeverOutputsNaN() {
        val eq = EqStage()
        eq.configure(rate, 2)
        eq.update(EqMath.sliderConfig(List(10) { 12.0 }), 1)
        val buf = FloatArray(2000) { if (it % 7 == 0) Float.MAX_VALUE else -1f }
        eq.process(buf, 1000)
        assertTrue(buf.all { it.isFinite() })
    }

    @Test
    fun colourStageIsBitExactWhenOffAndBoundedWhenOn() {
        val c = ColourStage()
        c.configure(rate, 2)
        c.setTargets(0f, lofi = false, pan8d = false)
        val input = sine(4800, 440.0, 0.9)
        val copy = input.copyOf()
        c.process(copy, 4800)
        assertTrue(input.contentEquals(copy))

        c.setTargets(1.5f, lofi = true, pan8d = true)
        var peak = 0f
        for (block in 0 until 50) {
            val buf = sine(4800, 440.0, 1.0, block * 4800)
            c.process(buf, 4800)
            for (v in buf) {
                assertTrue(v.isFinite())
                peak = maxOf(peak, abs(v))
            }
        }
        assertTrue("peak $peak", peak <= 0.98f + 1e-4f)

        // off again: once the tail has died away the stage is bit-exact again
        c.setTargets(0f, lofi = false, pan8d = false)
        repeat(200) { c.process(FloatArray(9600), 4800) }
        assertTrue(c.idle)
    }

    @Test
    fun loudnessDelaysFiveMillisecondsAndKeepsTheCeiling() {
        val l = LoudnessStage()
        l.configure(rate, 2)
        l.enabled = false
        val impulse = FloatArray(2000)
        impulse[0] = 0.5f
        impulse[1] = 0.5f
        val out = FloatArray(2000)
        l.process(impulse, out, 1000)
        assertEquals(0.5f, out[2 * 240], 0f)
        assertEquals(0f, out[0], 0f)

        l.reset()
        l.enabled = true
        l.startStream(6.0)
        var peak = 0f
        for (block in 0 until 20) {
            val buf = sine(4800, 1000.0, 1.0, block * 4800)
            l.process(buf, buf, 4800)
            for (v in buf) peak = maxOf(peak, abs(v))
        }
        assertTrue("peak $peak", peak <= LoudnessStage.CEILING_F + 1e-5f)

        val bad = FloatArray(200) { Float.NaN }
        l.process(bad, bad, 100)
        assertTrue(bad.all { it.isFinite() })
    }

    @Test
    fun autoPreampLowersBoosts() {
        val bass = EqMath.autoPreamp(EqMath.sliderBands(BUILT_IN_PRESETS[1].gains.toList()))
        assertTrue("preamp $bass", bass < -5.0 && bass >= -18.0)
        assertEquals(0.0, EqMath.autoPreamp(EqMath.sliderBands(List(10) { 0.0 })), 0.0)
        assertEquals(0.0, EqMath.autoPreamp(EqMath.sliderBands(List(10) { -3.0 })), 0.0)
    }
}
