package com.auvalys.music.feature.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import com.auvalys.music.playback.PlayerConnection
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.exp

/**
 * The lyrics clock (7D.5): it moves by the frame time x the playback speed; the gap to the player's reading closes with
 * a 300 ms time constant, at most 25 % faster or 50 % slower than real time, never backwards. It jumps when the reading
 * is 500 ms or more ahead or 1300 ms or more behind, and when the speed changes; a reading that stops moving while
 * playing (casting) is carried at most 800 ms forward. Paused, it stands exactly at the player's position.
 */
class LyricsClock {
    private var shown = 0.0
    private var lastFrame = 0L
    private var started = false
    private var lastReading = Long.MIN_VALUE
    private var lastSpeed = 1f

    /** Set when the last update was a jump (a seek); the view then moves at once. */
    var jumped = false
        private set

    fun update(frameNanos: Long, reported: Long, playing: Boolean, speed: Float = 1f): Long {
        val dt = if (lastFrame == 0L) 0.0 else ((frameNanos - lastFrame) / 1_000_000.0).coerceIn(0.0, 120.0)
        lastFrame = frameNanos
        jumped = false
        fun jumpTo(v: Long): Long {
            shown = v.toDouble()
            lastReading = v
            lastSpeed = speed
            return v
        }
        if (!started) {
            started = true
            return jumpTo(reported)
        }
        if (!playing) {
            if (abs(reported - shown) > 600) jumped = true
            return jumpTo(reported)
        }
        if (speed != lastSpeed) {
            jumped = true
            return jumpTo(reported)
        }
        val advance = dt * speed
        val diff = reported - (shown + advance)
        if (diff >= 500.0 || diff <= -1300.0) {
            jumped = true
            return jumpTo(reported)
        }
        val correction = diff * (1.0 - exp(-dt / 300.0))
        var next = shown + (advance + correction).coerceIn(advance * 0.5, advance * 1.25).coerceAtLeast(0.0)
        if (reported == lastReading) next = minOf(next, reported + 800.0)
        lastReading = reported
        shown = maxOf(shown, next)
        return shown.toLong()
    }
}
/** Per-frame state of one lyrics view: the lyrics time and the frame time (only while something moves). */
@Stable
class LyricsTicker {
    /** Playing position plus the song's offset, in ms. */
    var time by mutableLongStateOf(0L)

    /** Last frame time in ns while the scroll glides; readers re-draw only then. */
    var frame by mutableLongStateOf(0L)

    /** Increases on every seek (jump of the clock). */
    var seeks by mutableLongStateOf(0L)

    var nowNanos = 0L
        internal set

    /** The offset the time includes (to turn lyrics times back into song positions). */
    var offsetUsed = 0L

    /** The timing bar is open: a tapped line sets the offset through [onAlign]. */
    var aligning = false
    var onAlign: ((Long) -> Unit)? = null

    /**
     * Called in the first frame after the ticker stood still (the view was kept hidden): the time has jumped to the
     * song's position, and the view should sit on the sung line at once, as on a first show.
     */
    var onReveal: (() -> Unit)? = null
}

/**
 * Drives [LyricsTicker] from the player: every frame while playing or while [busy] says something animates, about
 * 12 times a second otherwise. While [paused] says so (the view is kept but not on screen) it stands still and asks for
 * no frames; when it goes on again it starts from the song's position (no seek, no catching up) and calls
 * [LyricsTicker.onReveal] in that first frame.
 */
@Composable
fun rememberLyricsTicker(
    player: PlayerConnection,
    offsetMs: Long,
    frozen: () -> Boolean = { false },
    busy: () -> Boolean = { false },
    paused: () -> Boolean = { false },
): LyricsTicker {
    val ticker = remember { LyricsTicker() }
    val offset by rememberUpdatedState(offsetMs)
    val isBusy by rememberUpdatedState(busy)
    val isFrozen by rememberUpdatedState(frozen)
    val isPaused by rememberUpdatedState(paused)
    LaunchedEffect(player) {
        var clock = LyricsClock()
        var revealing = false
        while (true) {
            if (isPaused()) {
                snapshotFlow { isPaused() }.first { !it }
                clock = LyricsClock()
                revealing = true
            }
            withFrameNanos { now ->
                ticker.nowNanos = now
                if (!isFrozen()) {
                    // while the progress bar is held the lyrics follow the finger (live preview)
                    val scrub = com.auvalys.music.ui.player.LyricsBridge.scrubMs
                    val speed = player.controller?.playbackParameters?.speed ?: 1f
                    val t = if (scrub >= 0) clock.update(now, scrub, false) else clock.update(now, player.positionMs(), player.isPlaying, speed)
                    if (clock.jumped) ticker.seeks++
                    val shown = t + offset
                    if (shown != ticker.time) ticker.time = shown
                }
                if (revealing) {
                    revealing = false
                    ticker.onReveal?.invoke()
                }
                if (isBusy()) ticker.frame = now
            }
            if (!player.isPlaying && !isBusy() && !isPaused()) delay(80)
        }
    }
    return ticker
}

/**
 * The scroll motion of the lyrics: a critically damped glide (half way after about 0.19 s, settled after about
 * 0.75 s). Older glides are kept briefly so that rows further from the active line can follow with a small delay
 * (20 ms per row), which gives the soft "wave". Manual dragging bypasses all of it.
 */
class ScrollGlide {
    private val size = 6
    private val start = LongArray(size)
    private val from = FloatArray(size)
    private val vel = FloatArray(size)
    private val to = FloatArray(size)
    private var count = 0
    private var head = -1

    /** Manual position (null = following the song). */
    var manual: Float? = null
        private set

    private var lastChange = 0L

    val target: Float get() = if (head < 0) 0f else to[head]

    private fun push(t: Long, x0: Float, v0: Float, target: Float) {
        head = (head + 1) % size
        start[head] = t
        from[head] = x0
        vel[head] = v0
        to[head] = target
        if (count < size) count++
        lastChange = t
    }

    /** Segment active at [t] (the newest one that started by then). */
    private fun segmentAt(t: Long): Int {
        var idx = head
        for (k in 0 until count) {
            if (start[idx] <= t) return idx
            idx = (idx - 1 + size) % size
        }
        return idx
    }

    fun valueAt(t: Long): Float {
        manual?.let { return it }
        if (head < 0) return 0f
        val s = segmentAt(t)
        val dt = ((t - start[s]).coerceAtLeast(0)) / 1e9f
        if (start[s] > t) return from[s]
        val c1 = from[s] - to[s]
        val c2 = vel[s] + OMEGA * c1
        return to[s] + (c1 + c2 * dt) * exp(-OMEGA * dt)
    }

    private fun velocityAt(t: Long): Float {
        if (head < 0) return 0f
        val s = segmentAt(t)
        val dt = ((t - start[s]).coerceAtLeast(0)) / 1e9f
        val c1 = from[s] - to[s]
        val c2 = vel[s] + OMEGA * c1
        return (c2 - OMEGA * (c1 + c2 * dt)) * exp(-OMEGA * dt)
    }

    /** Glides to [target] from wherever the view is now. */
    fun glideTo(target: Float, now: Long) {
        if (head >= 0 && manual == null && abs(to[head] - target) < 0.5f) return
        val m = manual
        if (m != null) {
            manual = null
            push(now, m, 0f, target)
            return
        }
        if (head < 0) {
            push(now, target, 0f, target)
            return
        }
        push(now, valueAt(now), velocityAt(now), target)
    }

    /** Jumps to [target] at once (first show, seeks). */
    fun snapTo(target: Float, now: Long) {
        manual = null
        count = 0
        head = -1
        push(now, target, 0f, target)
    }

    fun setManual(value: Float, now: Long) {
        manual = value
        lastChange = now
    }

    /** True while a glide (including the delayed rows) is still moving. */
    fun moving(now: Long): Boolean = manual == null && head >= 0 && now - lastChange < SETTLE_NS

    companion object {
        /** Critically damped: remaining share (1 + 9 t) e^-9t (half way after about 0.19 s, settled after about 0.75 s). */
        const val OMEGA = 9f

        /** 0.75 s to settle plus 10 rows x 20 ms of delay. */
        const val SETTLE_NS = 1_000_000_000L
        const val ROW_DELAY_NS = 20_000_000L
    }
}
