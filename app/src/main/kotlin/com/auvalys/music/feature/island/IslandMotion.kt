package com.auvalys.music.feature.island

import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A spring value solved in closed form (no integration drift), restarted from the current position and speed
 * whenever its target changes. [overshoot] false clamps it so it never passes the target (18.8).
 */
class Spring(private val damping: Float, stiffness: Float, private val overshoot: Boolean = true) {
    private val w0 = sqrt(stiffness)
    private var x0 = 0f
    private var v0 = 0f
    private var start = 0L
    var target = 0f
        private set

    fun snap(value: Float) {
        x0 = value
        v0 = 0f
        target = value
        start = SystemClock.uptimeMillis()
    }

    fun animateTo(value: Float, now: Long = SystemClock.uptimeMillis()) {
        if (value == target && !running(now)) return
        val x = value(now)
        val v = velocity(now)
        x0 = x
        v0 = v
        target = value
        start = now
    }

    fun value(now: Long = SystemClock.uptimeMillis()): Float {
        val t = (now - start).coerceAtLeast(0) / 1000f
        val d = x0 - target
        val x =
            if (damping < 1f) {
                val wd = w0 * sqrt(1f - damping * damping)
                val a = d
                val b = (v0 + damping * w0 * d) / wd
                target + exp(-damping * w0 * t) * (a * cos(wd * t) + b * sin(wd * t))
            } else {
                target + (d + (v0 + w0 * d) * t) * exp(-w0 * t)
            }
        if (!overshoot) {
            val lo = minOf(x0, target)
            val hi = maxOf(x0, target)
            return x.coerceIn(lo, hi)
        }
        return x
    }

    private fun velocity(now: Long): Float {
        val dt = 8L
        return (value(now + dt) - value(now)) / (dt / 1000f)
    }

    fun running(now: Long = SystemClock.uptimeMillis()): Boolean = abs(value(now) - target) > 0.001f || (now - start) < 50

    companion object {
        /** Appearing: damping 0.85, stiffness 200, never past full size. */
        fun appear() = Spring(0.85f, 200f, overshoot = false)

        /** Opening and closing ("calm", fixed): damping 0.92, stiffness 200. */
        fun morph() = Spring(0.92f, 200f)

        /** Lyric page lines: damping 0.85, stiffness 150. */
        fun page() = Spring(0.85f, 150f)

        /** Pressed buttons shrink to 82 % with a bouncy spring. */
        fun press() = Spring(0.5f, 700f)
    }
}

/** A tween over [durationMs]; [easeIn] starts slowly and speeds up (for things that leave). */
class Tween(private val durationMs: Long, private val easeIn: Boolean = false) {
    private var from = 0f
    private var to = 0f
    private var start = 0L

    fun run(fromValue: Float, toValue: Float, now: Long = SystemClock.uptimeMillis()) {
        from = fromValue
        to = toValue
        start = now
    }

    fun value(now: Long = SystemClock.uptimeMillis()): Float {
        val p = ((now - start).toFloat() / durationMs).coerceIn(0f, 1f)
        val e = if (easeIn) p * p * (1.6f - 0.6f * p) else p
        return from + (to - from) * e
    }

    fun done(now: Long = SystemClock.uptimeMillis()): Boolean = now - start >= durationMs
}

/**
 * The one turning angle of the cover (14 s per turn while playing, kept while paused), shared by the pill and the
 * card windows so the cover never jumps at a handover (lesson c).
 */
object SpinClock {
    private var base = 0f
    private var since = 0L
    private var playing = false

    fun setPlaying(on: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (on == playing) return
        base = angle(now)
        since = now
        playing = on
    }

    fun angle(now: Long = SystemClock.uptimeMillis()): Float =
        if (!playing) base else (base + (now - since) / 14_000f * 360f) % 360f
}
