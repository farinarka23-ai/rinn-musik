package com.auvalys.engine.chord

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Analyser 3: a piece whose bass belongs to its neighbour joins it. The bass shares are the ones measured on "Penjaga
 * Hati" (Nadhif Basalamah) where Chordtela writes plain chords (Dm G, C G/B Am with capo 2 = Em A, D A/C# Bm).
 */
class BassAbsorbTest {
    private val rec = ChordRecognizer()
    private val qualities = Quality.entries

    private fun state(root: Int, q: Quality) = root * qualities.size + q.ordinal

    /** One beat of bass chroma with the given shares (pitch class to share). */
    private fun beat(vararg shares: Pair<Int, Double>) = DoubleArray(12).also { b -> shares.forEach { (pc, v) -> b[pc] = v } }

    private val A = 9
    private val B = 11
    private val D = 2
    private val E = 4
    private val FS = 6

    @Test
    fun aBeatOfFsMinorOverAnABassJoinsTheA() {
        // Em7 (4 beats, bass E) | F#m (1 beat, bass A 52 / F# 32) | A (4 beats, bass A)
        val bb = arrayOf(
            beat(E to 0.8), beat(E to 0.8), beat(E to 0.8), beat(E to 0.8),
            beat(A to 0.52, FS to 0.32),
            beat(A to 0.6), beat(A to 0.6), beat(A to 0.6), beat(A to 0.6),
        )
        val segs = arrayListOf(intArrayOf(0, 4, state(E, Quality.MIN7)), intArrayOf(4, 5, state(FS, Quality.MIN)), intArrayOf(5, 9, state(A, Quality.MAJ)))
        rec.bassAbsorb(segs, bb)
        assertEquals(2, segs.size)
        assertEquals(listOf(0, 4), segs[0].take(2))
        assertEquals(listOf(4, 9, state(A, Quality.MAJ)), segs[1].toList())
    }

    @Test
    fun aBeatOfDOverAnABassJoinsTheA() {
        // Em7 | D (1 beat, bass A 50 / F# 38) | A
        val bb = arrayOf(beat(E to 0.7), beat(E to 0.7), beat(A to 0.50, FS to 0.38, D to 0.05), beat(A to 0.5), beat(A to 0.5))
        val segs = arrayListOf(intArrayOf(0, 2, state(E, Quality.MIN7)), intArrayOf(2, 3, state(D, Quality.MAJ)), intArrayOf(3, 5, state(A, Quality.MAJ)))
        rec.bassAbsorb(segs, bb)
        assertEquals(listOf(listOf(0, 2, state(E, Quality.MIN7)), listOf(2, 5, state(A, Quality.MAJ))), segs.map { it.toList() })
    }

    @Test
    fun dOverABassBeforeBm7IsTheBm7() {
        // A/C# | D (2 beats, bass B 49 / D 43) | Bm7 (3 beats, bass B)
        val bb = arrayOf(beat(1 to 0.6), beat(1 to 0.6), beat(B to 0.49, D to 0.43), beat(B to 0.49, D to 0.43), beat(B to 0.7), beat(B to 0.7), beat(B to 0.7))
        val segs = arrayListOf(intArrayOf(0, 2, state(A, Quality.MAJ)), intArrayOf(2, 4, state(D, Quality.MAJ)), intArrayOf(4, 7, state(B, Quality.MIN7)))
        rec.bassAbsorb(segs, bb)
        assertEquals(listOf(listOf(0, 2, state(A, Quality.MAJ)), listOf(2, 7, state(B, Quality.MIN7))), segs.map { it.toList() })
    }

    @Test
    fun dOverAnAlmostEqualBBassBeforeBm7IsTheBm7Too() {
        // measured per beat the D can be a little louder than the B: still Bm7 (0.45 >= 0.8 x 0.5)
        val bb = arrayOf(beat(B to 0.45, D to 0.5), beat(B to 0.45, D to 0.5), beat(B to 0.7))
        val segs = arrayListOf(intArrayOf(0, 2, state(D, Quality.MAJ)), intArrayOf(2, 3, state(B, Quality.MIN7)))
        rec.bassAbsorb(segs, bb)
        assertEquals(listOf(listOf(0, 3, state(B, Quality.MIN7))), segs.map { it.toList() })
    }

    @Test
    fun realChordsStay() {
        // a passing G/B (bass B, its third) between C and Am stays: B is neither neighbour's root
        val bb = arrayOf(beat(0 to 0.7), beat(0 to 0.7), beat(B to 0.7), beat(A to 0.7), beat(A to 0.7))
        val segs = arrayListOf(intArrayOf(0, 2, state(0, Quality.MAJ)), intArrayOf(2, 3, state(7, Quality.MAJ)), intArrayOf(3, 5, state(A, Quality.MIN)))
        rec.bassAbsorb(segs, bb)
        assertEquals(3, segs.size)
        // a chord on its own root in the bass stays, however short
        val bb2 = arrayOf(beat(E to 0.7), beat(D to 0.72), beat(A to 0.5))
        val segs2 = arrayListOf(intArrayOf(0, 1, state(E, Quality.MIN7)), intArrayOf(1, 2, state(D, Quality.MAJ)), intArrayOf(2, 3, state(A, Quality.SUS4)))
        rec.bassAbsorb(segs2, bb2)
        assertEquals(3, segs2.size)
        // a long chord over another chord's root that is one of its own notes stays (four beats of D over A before A)
        val bb3 = arrayOf(beat(B to 0.7), beat(A to 0.5, D to 0.4), beat(A to 0.5, D to 0.4), beat(A to 0.5, D to 0.4), beat(A to 0.5, D to 0.4), beat(A to 0.7))
        val segs3 = arrayListOf(intArrayOf(0, 1, state(B, Quality.MIN)), intArrayOf(1, 5, state(D, Quality.MAJ)), intArrayOf(5, 6, state(A, Quality.MAJ)))
        rec.bassAbsorb(segs3, bb3)
        assertEquals(3, segs3.size)
    }
}
