package com.auvalys.music.feature.poster.motion

import com.auvalys.music.feature.poster.CardState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The floating motion of a moving poster (FEATURES.md 22.12), as plain maths (no Android parts, unit-tested).
 *
 * Every movement is a sum of waves whose frequency is a whole number of cycles per loop, so the last frame flows into
 * the first. Each wave is shifted so it is zero at the start: frame 0 is exactly the still poster (the motion photo's
 * still and the editor's switch from still to motion match without a jump).
 *
 * - Cards: a gentle bob (up and down with a little sideways drift), a slow tilt both ways and a small turn, each card
 *   with its own phase; the lift follows the bob, so the shadow grows and softens as the card rises.
 * - Light sweep: a band of light glides across each card's glass about every 5 s, card after card from left to right.
 * - Depth: the photo or video (with the cut-out person) breathes (a slow zoom of up to 2.8 % with a pan inside the room
 *   the zoom makes); stickers and texts move a little against it.
 * - Twinkle: glints and Kilau stickers pulse in brightness and size and turn a few degrees, each at its own pace.
 *
 * Distances are poster pixels of a 1080 px wide poster and scale with the poster's short side.
 */
class PosterMotion(
    val lengthMs: Long,
    private val rest: List<CardState>,
    posterW: Int,
    posterH: Int,
    private val fps: Int = 30,
    /**
     * The background (photo, video, cut-out person) breathes; false ("Diam", 22.12) = it stays exactly in place, so do
     * the stickers' and texts' depth shift against it (they keep their own small sway); the cards move as always.
     */
    private val background: Boolean = true,
) {
    private val unit = min(posterW, posterH) / 1080f
    private val cx = posterW / 2f
    private val cy = posterH / 2f
    private val w = posterW
    private val h = posterH

    private val kBob = max(1, (lengthSec / 4.2).roundToInt())
    private val kTilt = max(1, (lengthSec / 6.0).roundToInt())
    private val sweepRounds = max(1, (lengthSec / 5.0).roundToInt())

    /** Cards ranked from left to right (the order of the light sweep). */
    private val rank: IntArray =
        rest.indices.sortedBy { rest[it].x }.let { order -> IntArray(rest.size).also { r -> order.forEachIndexed { pos, i -> r[i] = pos } } }

    private val lengthSec: Double get() = lengthMs / 1000.0

    /** The frame number at [tMs] (grain changes every frame; frame 0 is the still). */
    fun frameAt(tMs: Double): Int = ((tMs / 1000.0) * fps).roundToInt()

    /** The pose at [tMs] of the loop; [amount] 0 = the still poster, 1 = full motion. */
    fun pose(tMs: Double, amount: Float = 1f): MotionPose {
        val a = amount.coerceIn(0f, 1f)
        val t = (((tMs % lengthMs) + lengthMs) % lengthMs) / lengthMs.toDouble() // 0..1 of the loop
        if (a <= 0f) return MotionPose.rest(rest, frameAt(tMs))
        val cards = ArrayList<CardState>(rest.size)
        val lifts = FloatArray(rest.size)
        val moves = FloatArray(rest.size * 2)
        val sweeps = FloatArray(rest.size)
        rest.forEachIndexed { i, c ->
            val phase = i * GOLDEN + 0.7
            val bob = kBob + (i % 2)
            val dy = 13f * unit * wave(t, bob, phase) * a
            val dx = 5f * unit * wave(t, kTilt, phase + 1.9) * a
            val side = 5.5f * wave(t, kTilt, phase + 1.1) * a
            val forward = 4f * wave(t, kTilt, phase + 2.3) * a
            val turn = 1.4f * wave(t, 1, phase + 0.4) * a
            // the card rises as it moves up (dy < 0): a higher card throws a longer, softer shadow
            val lift = -0.09f * wave(t, bob, phase) * a
            cards += c.copy(
                x = c.x + dx,
                y = c.y + dy,
                turn = c.turn + turn,
                tiltSide = (c.tiltSide + side).coerceIn(-64f, 64f),
                tiltForward = (c.tiltForward + forward).coerceIn(-48f, 48f),
                lift = (c.lift + lift).coerceIn(0f, 1f),
            )
            lifts[i] = lift
            moves[i * 2] = dx
            moves[i * 2 + 1] = dy
            sweeps[i] = sweepAt(t, rank[i], rest.size)
        }
        // the background breathes: zoom 1 .. 1.028, a pan inside the room the zoom makes
        val breath = if (background) (0.5 - 0.5 * cos(2 * PI * t)).toFloat() else 0f
        val zoom = 1f + 0.028f * breath * a
        val roomX = (zoom - 1f) * w / 2f * 0.85f
        val roomY = (zoom - 1f) * h / 2f * 0.85f
        val bgDx = if (background) roomX * sin(2 * PI * t + 0.9).toFloat() else 0f
        val bgDy = if (background) roomY * sin(2 * PI * 2 * t + 0.3).toFloat() * 0.8f else 0f
        // stickers and texts: a little against the background, plus their own slow sway
        val frontDx = -0.45f * bgDx + 3f * unit * wave(t, 1, 2.0) * a
        val frontDy = -0.45f * bgDy + 2.5f * unit * wave(t, 2, 1.2) * a
        return MotionPose(
            frame = frameAt(tMs),
            amount = a,
            cards = cards,
            cardMoves = moves,
            liftDeltas = lifts,
            sweeps = sweeps,
            bgZoom = zoom,
            bgDx = bgDx,
            bgDy = bgDy,
            bgCx = cx,
            bgCy = cy,
            frontDx = frontDx,
            frontDy = frontDy,
            loop = t.toFloat(),
        )
    }

    /** Where the light sweep is on the card ranked [rank] (0..1 across the glass), or -1 when there is none now. */
    private fun sweepAt(t: Double, rank: Int, count: Int): Float {
        val durSec = 1.5
        for (r in 0 until sweepRounds) {
            val startSec = r * lengthSec / sweepRounds + 0.55 + rank * 0.17
            var phase = (t * lengthSec - startSec) % lengthSec
            if (phase < 0) phase += lengthSec
            if (phase < durSec) {
                val x = phase / durSec
                return (x * x * (3 - 2 * x)).toFloat()
            }
        }
        @Suppress("UNUSED_VARIABLE") val unused = count
        return -1f
    }

    companion object {
        private const val GOLDEN = 2.399963

        /** Whether the background of [doc] breathes: an uploaded photo or video only when "Bergerak" (the studio backdrop always). */
        fun backgroundMoves(doc: com.auvalys.music.feature.poster.PosterDoc, hasPhoto: Boolean): Boolean = doc.photo.moves || !hasPhoto

        /**
         * One wave of [k] whole cycles per loop at loop position [t] (0..1), shifted so it is 0 at t = 0 and scaled so it
         * never leaves -1..1.
         */
        fun wave(t: Double, k: Int, phase: Double): Float {
            val s0 = sin(phase)
            return ((sin(2 * PI * k * t + phase) - s0) / (1 + abs(s0))).toFloat()
        }

        /**
         * How bright a twinkling glint or Kilau sticker is (0.55..1) and how large (0.86..1.14) at loop position
         * [loop]; [seed] picks its pace (1-3 pulses per loop) and phase. 1 and 1 at the start of the loop.
         */
        fun twinkle(loop: Float, seed: Int, amount: Float): Twinkle {
            if (amount <= 0f) return Twinkle.STILL
            val k = 1 + ((seed and 0x7fffffff) % 3)
            val pulse = (0.5 - 0.5 * cos(2 * PI * k * loop)).toFloat() // 0 at the start
            val swing = wave(loop.toDouble(), 1, (seed % 7) * 0.9)
            return Twinkle(1f - 0.45f * pulse * amount, 1f + 0.14f * swing * amount, 7f * swing * amount)
        }
    }
}

/** A glint's or Kilau sticker's moment: brightness multiplier, size multiplier, extra turn in degrees. */
data class Twinkle(val alpha: Float, val scale: Float, val turn: Float) {
    companion object {
        val STILL = Twinkle(1f, 1f, 0f)
    }
}

/** Everything that moves at one moment of the loop (poster pixels, degrees). */
class MotionPose(
    val frame: Int,
    val amount: Float,
    /** The cards as they stand now. */
    val cards: List<CardState>,
    /** dx, dy of each card from its rest place. */
    val cardMoves: FloatArray,
    /** Lift change of each card. */
    val liftDeltas: FloatArray,
    /** The light sweep across each card: 0..1, or -1 for none. */
    val sweeps: FloatArray,
    /** Background zoom around ([bgCx], [bgCy]) and pan. */
    val bgZoom: Float,
    val bgDx: Float,
    val bgDy: Float,
    val bgCx: Float,
    val bgCy: Float,
    /** Stickers and texts offset. */
    val frontDx: Float,
    val frontDy: Float,
    /** Position in the loop, 0..1. */
    val loop: Float,
) {
    val still: Boolean get() = amount <= 0f

    companion object {
        fun rest(cards: List<CardState>, frame: Int = 0): MotionPose =
            MotionPose(frame, 0f, cards, FloatArray(cards.size * 2), FloatArray(cards.size), FloatArray(cards.size) { -1f }, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
    }
}
