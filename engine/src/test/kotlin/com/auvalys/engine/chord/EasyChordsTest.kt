package com.auvalys.engine.chord

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EasyChordsTest {
    private fun maj(r: Int) = Chord(r, Quality.MAJ)

    private fun min(r: Int) = Chord(r, Quality.MIN)

    /** Each chord two seconds, the progression four times. */
    private fun song(vararg chords: Chord): List<ChordSegment> {
        val out = ArrayList<ChordSegment>()
        var t = 0L
        repeat(4) {
            for (c in chords) {
                out += ChordSegment(t, t + 2000, c)
                t += 2000
            }
        }
        return out
    }

    /** The shapes of one pass of [segs] moved by [shift], named as chord sheets write them. */
    private fun shapes(segs: List<ChordSegment>, shift: Int, key: Key?): List<String> =
        segs.take(segs.size / 4).map { Music.sheetName(EasyChords.easyShape(it.chord!!.transposed(shift)), key?.transposed(shift)) }

    @Test
    fun gMajorNeedsNoCapo() {
        // "Aku Ikhlas"-like: G Gmaj7 C Cm D Em Am Bm B E in G; capo 7 would be a little easier but too high
        val key = Key(7, false)
        val segs = song(maj(7), Chord(7, Quality.MAJ7), maj(0), min(0), maj(2), min(4), min(9), min(11), maj(11), maj(4))
        val c = EasyChords.choose(segs, 0, key)
        assertEquals(0, c.capo)
        assertEquals(EasyChords.Family.G, c.family)
        // the easy version plays triads: Gmaj7 is a G
        assertEquals(listOf("G", "G", "C", "Cm", "D", "Em", "Am", "Bm", "B", "E"), shapes(segs, 0, key))
    }

    @Test
    fun penjagaHatiPlaysLikeChordtela() {
        // Nadhif Basalamah "Penjaga Hati" as heard (D): Em A D A/C# Bm, Em A D Dsus4 D; chorus G D G A D A/C# Bm A G A.
        // Chordtela writes it with capo 2 in C shapes: Dm G C G/B Am, Dm G C Csus4 C; F C F G C -G/B Am -G F G.
        val key = Key(2, false)
        val verse = listOf(min(4), maj(9), maj(2), Chord(9, Quality.MAJ, 1), min(11), min(4), maj(9), maj(2), Chord(2, Quality.SUS4), maj(2))
        val chorus = listOf(maj(7), maj(2), maj(7), maj(9), maj(2), Chord(9, Quality.MAJ, 1), min(11), maj(9), maj(7), maj(9))
        val segs = song(*(verse + chorus).toTypedArray())
        val c = EasyChords.choose(segs, 0, key)
        assertEquals(2, c.capo)
        assertEquals(EasyChords.Family.C, c.family)
        assertTrue(c.available)
        assertEquals(
            listOf("Dm", "G", "C", "G/B", "Am", "Dm", "G", "C", "Csus4", "C", "F", "C", "F", "G", "C", "G/B", "Am", "G", "F", "G"),
            shapes(segs, -2, key),
        )
        // what our analysis heard on the phone (with sevenths and an F#m for the A): still capo 2, all open shapes
        val heard = song(Chord(4, Quality.MIN7), min(6), maj(2), Chord(9, Quality.DOM7), Chord(11, Quality.MIN7))
        val h = EasyChords.choose(heard, 0, key)
        assertEquals(2, h.capo)
        assertEquals(listOf("Dm", "Em", "C", "G", "Am"), shapes(heard, -2, key))
    }

    @Test
    fun keysWithBarreChordsMoveToOpenShapes() {
        // A major with F#m: capo 2, G shapes (G D Em C)
        val a = EasyChords.choose(song(maj(9), maj(4), min(6), maj(2)), 0, Key(9, false))
        assertEquals(2, a.capo)
        assertEquals(EasyChords.Family.G, a.family)
        // E major with B and C#m: capo 4, C shapes (C G Am F)
        val e = EasyChords.choose(song(maj(4), maj(11), min(1), maj(9)), 0, Key(4, false))
        assertEquals(4, e.capo)
        assertEquals(EasyChords.Family.C, e.family)
        // F major with Bb: capo 5, C shapes
        assertEquals(5, EasyChords.choose(song(maj(5), maj(0), min(2), maj(10)), 0, Key(5, false)).capo)
        // Bb major: capo 3, G shapes
        val bb = EasyChords.choose(song(maj(10), maj(5), min(7), maj(3)), 0, Key(10, false))
        assertEquals(3, bb.capo)
        assertEquals(EasyChords.Family.G, bb.family)
    }

    @Test
    fun bMajorGoesToCapoFourWithGShapes() {
        // "Negoro Angin"-like: B G#m C#m F# D#m E in B
        val key = Key(11, false)
        val segs = song(maj(11), min(8), min(1), maj(6), min(3), maj(4))
        val c = EasyChords.choose(segs, 0, key)
        assertEquals(4, c.capo)
        assertEquals(EasyChords.Family.G, c.family)
        assertEquals(listOf("G", "Em", "Am", "D", "Bm", "C"), shapes(segs, -4, key))
        assertTrue(c.available)
    }

    @Test
    fun ebMajorGoesToCapoThreeWithCShapes() {
        // capo 1 (D A Bm G, G family) scores as well; the C family in C wins
        val key = Key(3, false)
        val segs = song(maj(3), maj(10), min(0), maj(8))
        val c = EasyChords.choose(segs, 0, key)
        assertEquals(3, c.capo)
        assertEquals(EasyChords.Family.C, c.family)
        assertEquals(listOf("C", "G", "Am", "F"), shapes(segs, -3, key))
        // capo 1 in D shapes (D A Bm G): Bm is a barre chord
        assertEquals(0.9375, EasyChords.score(segs, -1, 1, key).score, 1e-9)
    }

    @Test
    fun openChordsStayWithoutCapo() {
        // I IV V where all three are open shapes: C F G, D G A, A D E, G C D
        for (t in listOf(0, 2, 9, 7)) {
            val k = Key(t, false)
            assertEquals(0, EasyChords.choose(song(maj(t), maj((t + 5) % 12), maj((t + 7) % 12)), 0, k).capo, Music.keyName(k))
        }
        // minor songs on open shapes: Am Dm Em, Em Am Bm
        assertEquals(0, EasyChords.choose(song(min(9), min(2), min(4)), 0, Key(9, true)).capo)
        assertEquals(0, EasyChords.choose(song(min(4), min(9), min(11)), 0, Key(4, true)).capo)
        // D G A Em without Bm stays in D
        assertEquals(0, EasyChords.choose(song(maj(2), maj(7), maj(9), min(4)), 0, Key(2, false)).capo)
    }

    @Test
    fun transpositionComesFirst() {
        // C G Am F moved up 3 sounds in Eb: capo 3 with the same shapes
        val segs = song(maj(0), maj(7), min(9), maj(5))
        assertEquals(3, EasyChords.choose(segs, 3, Key(3, false)).capo)
        assertEquals(0, EasyChords.choose(segs, 0, Key(0, false)).capo)
    }

    @Test
    fun keyOfCWithoutCapo() {
        // G -> C is +5; triads (Gmaj7 -> C), borrowed minors, secondary dominants and the open slash shapes stay
        val g = Key(7, false)
        assertEquals(5, EasyChords.toC(g))
        val segs = song(maj(7), Chord(7, Quality.MAJ7), maj(0), min(0), maj(11), maj(4), Chord(2, Quality.MAJ, 6))
        assertEquals(listOf("C", "C", "F", "Fm", "E", "A", "G/B"), shapes(segs, EasyChords.toC(g), g))
        // B -> C is +1 (F#/A# becomes G/B)
        val b = Key(11, false)
        assertEquals(1, EasyChords.toC(b))
        assertEquals(listOf("C", "Am", "Dm", "G", "Em", "F", "E", "Gm", "G/B"), shapes(song(maj(11), min(8), min(1), maj(6), min(3), maj(4), maj(3), min(6), Chord(6, Quality.MAJ, 10)), 1, b))
        // minor songs go to A minor; the shortest way, at most six semitones
        assertEquals(5, EasyChords.toC(Key(4, true)))
        assertEquals(3, EasyChords.toC(Key(6, true)))
        assertEquals(-5, EasyChords.toC(Key(5, false)))
        assertEquals(6, EasyChords.toC(Key(6, false)))
    }

    @Test
    fun easyShapesAreTriads() {
        // sevenths, dim, aug and sus without an open shape become the major or minor triad
        assertEquals(maj(0), EasyChords.easyShape(Chord(0, Quality.MAJ7)))
        assertEquals(min(9), EasyChords.easyShape(Chord(9, Quality.MIN7)))
        assertEquals(maj(7), EasyChords.easyShape(Chord(7, Quality.SUS4)))
        assertEquals(maj(5), EasyChords.easyShape(Chord(5, Quality.SUS2)))
        // the open sus shapes chord sheets write stay
        assertEquals(Chord(0, Quality.SUS4), EasyChords.easyShape(Chord(0, Quality.SUS4)))
        assertEquals(Chord(2, Quality.SUS4), EasyChords.easyShape(Chord(2, Quality.SUS4)))
        assertEquals(Chord(9, Quality.SUS2), EasyChords.easyShape(Chord(9, Quality.SUS2)))
        assertEquals(maj(7), EasyChords.easyShape(Chord(7, Quality.DOM7)))
        assertEquals(min(11), EasyChords.easyShape(Chord(11, Quality.DIM)))
        // the four open slash shapes keep their bass (also when heard as a seventh)
        assertEquals(Chord(7, Quality.MAJ, 11), EasyChords.easyShape(Chord(7, Quality.MAJ, 11)))
        assertEquals(Chord(9, Quality.MIN, 7), EasyChords.easyShape(Chord(9, Quality.MIN, 7)))
        assertEquals(Chord(2, Quality.MAJ, 6), EasyChords.easyShape(Chord(2, Quality.DOM7, 6)))
        assertEquals(Chord(0, Quality.MAJ, 4), EasyChords.easyShape(Chord(0, Quality.MAJ, 4)))
        // other slash chords lose the bass
        assertEquals(maj(5), EasyChords.easyShape(Chord(5, Quality.MAJ, 9)))
        assertEquals(maj(9), EasyChords.easyShape(Chord(9, Quality.MAJ, 1)))
        // how easy a shape is to finger
        assertEquals(1.0, EasyChords.weight(maj(0)))
        assertEquals(1.0, EasyChords.weight(min(4)))
        assertEquals(0.9, EasyChords.weight(maj(5)))
        assertEquals(0.75, EasyChords.weight(min(11)))
        assertEquals(0.25, EasyChords.weight(min(6)))
        assertEquals(0.25, EasyChords.weight(maj(10)))
    }

    @Test
    fun noEasyVersionBelowTheThreshold() {
        // all twelve major chords: at any capo at most half are open shapes
        val segs = song(*(0 until 12).map { maj((it * 7) % 12) }.toTypedArray())
        val c = EasyChords.choose(segs, 0, Key(6, false))
        assertFalse(c.available, "playable ${c.playableTime}")
        assertTrue(EasyChords.choose(song(maj(0), maj(7), min(9), maj(5)), 0, Key(0, false)).available)
        // exactly at the line: 3 of 4 on playable shapes is enough
        val e = EasyChords.score(song(maj(0), maj(7), min(9), maj(8)), 0)
        assertEquals(0.75, e.playableTime, 1e-9)
        assertTrue(e.available)
    }

    @Test
    fun quickChordsGetADash() {
        assertTrue(EasyChords.quick(300, 120.0))
        assertFalse(EasyChords.quick(600, 120.0))
        assertTrue(EasyChords.quick(400, 0.0))
        assertFalse(EasyChords.quick(1000, 0.0))
    }

    @Test
    fun sheetNamesUseSharps() {
        val eb = Key(3, false)
        assertEquals("D#", Music.sheetName(maj(3), eb))
        assertEquals("A#m", Music.sheetName(min(10), eb))
        assertEquals("G#", Music.sheetName(maj(8), eb))
        // a slash bass keeps the key's spelling
        assertEquals("F#/Bb", Music.sheetName(Chord(6, Quality.MAJ, 10), Key(5, false)))
        assertEquals("D#", Music.sheetKeyName(eb))
        assertEquals("G#m", Music.sheetKeyName(Key(8, true)))
    }

    @Test
    fun editsSurviveSwitchingVersions() {
        val segs = song(maj(3), maj(10), min(0), maj(8))
        // the user changed the second chord (Bb) to Gm, as heard
        val edits = listOf(ChordEdit(2000, 4000, min(7)))
        val withEdit = ChordEdits.apply(segs, edits)
        val key = Key(3, false)
        val easy = EasyChords.choose(withEdit, 0, key)
        // with a capo (3): Em
        assertEquals(min(4), EasyChords.easyShape(withEdit[1].chord!!.transposed(-easy.capo)))
        // in C without capo (-3): Em too
        assertEquals(min(4), EasyChords.easyShape(withEdit[1].chord!!.transposed(EasyChords.toC(key))))
        // original: the chord as heard
        assertEquals(min(7), withEdit[1].chord)
        // the edits are the same whatever the version
        assertEquals(edits, ChordEdits.remove(edits, 10_000, 12_000))
    }
}
