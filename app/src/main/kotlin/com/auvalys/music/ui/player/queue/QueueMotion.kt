package com.auvalys.music.ui.player.queue

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The numbers of the queue sheet's motion (FEATURES 14.5), kept free of Compose so they can be tested. p = how far the
 * sheet is open: 0 = closed (only the player's action bar shows), 1 = open; above 1 while it is pulled up past the top.
 */
internal object QueueMotion {
    /** Opening: a relaxed glide without a visible bounce (within 0.2 % of its place after about 0.45 s). */
    const val OPEN_DAMPING = 0.9f
    const val OPEN_STIFFNESS = 170f

    /** Back to open after the finger let go of a pulled sheet: a little quicker than a fresh opening. */
    const val SETTLE_DAMPING = 0.92f
    const val SETTLE_STIFFNESS = 320f

    /** Closing: firmer, no overshoot (within 0.5 % after about 0.35 s); a fling's speed is carried into it. */
    const val CLOSE_DAMPING = 1f
    const val CLOSE_STIFFNESS = 450f

    /** A release faster than this (dp per second) goes the way of the fling. */
    const val FLING_DP_PER_S = 520f

    /** Released slower than a fling: closes when the sheet was pulled down below this much of its height. */
    const val CLOSE_BELOW = 0.6f

    /** How far (dp) the sheet can be pulled up past the top; the finger meets more and more resistance. */
    const val RUBBER_DP = 20f

    /** Speed limit of a carried fling, in sheet heights per second. */
    const val MAX_VELOCITY = 12f

    /** The gap between the status bar and the open sheet's top, dp: the dimmed player shows there. */
    const val TOP_GAP_DP = 10f

    /** The sheet's widest, dp (centred on large screens; the whole width on a phone). */
    const val MAX_WIDTH_DP = 640

    /**
     * "Siapkan layar di latar": the sheet is built ahead this long after the full player came to rest open, once no
     * finger has touched the screen for [KEEP_QUIET_MS] (and the main thread is idle).
     */
    const val KEEP_AFTER_MS = 700L
    const val KEEP_QUIET_MS = 400L

    /** A sheet built ahead lets its list grow by this many rows a frame (its rows are composed over a few frames). */
    const val BUILD_ROWS_PER_FRAME = 3

    /** The player behind an open sheet (when the performance mode allows): scaled to 1 - this, corners in dp. */
    const val DEPTH_SCALE = 0.06f
    const val DEPTH_CORNER_DP = 22f

    /** The black dim laid over the player behind the sheet, at full open. */
    const val DIM_LIGHT = 0.28f
    const val DIM_DARK = 0.36f

    // the rows' entrance after an opening: the first rows fade and rise in one after the other
    const val ENTRANCE_DELAY_MS = 60f
    const val ENTRANCE_STAGGER_MS = 25f
    const val ENTRANCE_ROW_MS = 280f
    const val ENTRANCE_RISE_DP = 8f

    /** Rows from this rank on come in together with the last staggered one. */
    const val ENTRANCE_RANKS = 8

    /** The entrance clock's end: every row is in. */
    const val ENTRANCE_DONE_MS = ENTRANCE_DELAY_MS + (ENTRANCE_RANKS - 1) * ENTRANCE_STAGGER_MS + ENTRANCE_ROW_MS

    /** Where the finger's release sends the sheet: 1 (open) or 0 (closed). [velocityUp] in px/s, positive = up. */
    fun releaseTarget(progress: Float, velocityUp: Float, flingPx: Float): Float =
        when {
            velocityUp >= flingPx -> 1f
            velocityUp <= -flingPx -> 0f
            progress >= CLOSE_BELOW -> 1f
            else -> 0f
        }

    /** The finger's speed in sheet heights per second (what the spring starts with), limited. */
    fun carriedVelocity(velocityUp: Float, travelPx: Float): Float = (velocityUp / travelPx.coerceAtLeast(1f)).coerceIn(-MAX_VELOCITY, MAX_VELOCITY)

    /**
     * The sheet after the finger moved it up by [dyUp] px: 1:1 inside 0..1; past the top each step counts less the
     * further it is pulled (none at [rubberPx]); never below 0.
     */
    fun dragged(progress: Float, dyUp: Float, travelPx: Float, rubberPx: Float): Float {
        val travel = travelPx.coerceAtLeast(1f)
        var dy = dyUp
        if (dy > 0f && progress >= 1f) {
            val over = (progress - 1f) * travel
            val room = (1f - over / rubberPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
            dy *= room * room * 0.55f
        } else if (dy > 0f && progress + dy / travel > 1f) {
            // the part beyond the top already meets the resistance
            val inside = (1f - progress) * travel
            val rest = dy - inside
            return dragged(1f, rest, travel, rubberPx)
        }
        val max = 1f + rubberPx / travel
        return (progress + dy / travel).coerceIn(0f, max)
    }

    /**
     * Whether the player behind the open queue sinks back like an iOS sheet stack (scale, corners, black around). Off
     * since 29 Nov 2026 (the owner: nothing may shrink behind a sheet); the player only dims.
     */
    const val PLAYER_SINKS = false

    /** How deep the player behind sinks (0..1): it follows the sheet, never past open (it also drives the dim). */
    fun depth(progress: Float): Float = progress.coerceIn(0f, 1f)

    /** The black dim over the player behind the sheet. */
    fun dim(progress: Float, dark: Boolean): Float = depth(progress) * (if (dark) DIM_DARK else DIM_LIGHT)

    /** The sheet's offset down from its open place, px: below the screen when closed, a little up when over-pulled. */
    fun sheetOffset(progress: Float, travelPx: Float): Float = (1f - progress) * travelPx

    /**
     * A row's entrance (0..1, eased) at [timeMs] of the entrance clock; [rank] = its place among the rows on screen when
     * the opening began (rows above the first one do not wait).
     */
    fun entrance(rank: Int, timeMs: Float): Float {
        val r = rank.coerceIn(0, ENTRANCE_RANKS - 1)
        val t = ((timeMs - ENTRANCE_DELAY_MS - r * ENTRANCE_STAGGER_MS) / ENTRANCE_ROW_MS).coerceIn(0f, 1f)
        val u = 1f - t
        return 1f - u * u * u
    }

    /**
     * Time (s) until a spring from 0 to 1 (mass 1, [damping] ratio, [stiffness], start speed [velocity] in units/s) stays
     * within [tolerance] of 1; and the furthest it went past 1. For the tests and the spec numbers.
     */
    fun settle(damping: Float, stiffness: Float, velocity: Float = 0f, tolerance: Float = 0.005f): Pair<Float, Float> {
        val k = stiffness.toDouble()
        val c = 2.0 * damping * sqrt(k)
        var x = 0.0
        var v = velocity.toDouble()
        val dt = 1.0 / 2000.0
        var t = 0.0
        var lastOut = 0.0
        var over = 0.0
        while (t < 3.0) {
            // semi-implicit Euler at 2 kHz: plenty for these springs
            val a = -k * (x - 1.0) - c * v
            v += a * dt
            x += v * dt
            t += dt
            if (abs(x - 1.0) > tolerance) lastOut = t
            if (x - 1.0 > over) over = x - 1.0
        }
        return lastOut.toFloat() to over.toFloat()
    }
}
