package com.auvalys.engine.chord

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChordTheoryTest {
    private fun major(pc: Int) = Key(pc, false)

    private fun minor(pc: Int) = Key(pc, true)

    private fun names(key: Key) = (0 until 12).joinToString(" ") { Music.noteName(it, key) }

    @Test
    fun keyNames() {
        assertEquals("C", Music.keyName(major(0)))
        assertEquals("Db", Music.keyName(major(1)))
        assertEquals("F#", Music.keyName(major(6)))
        assertEquals("Bb", Music.keyName(major(10)))
        assertEquals("Am", Music.keyName(minor(9)))
        assertEquals("C#m", Music.keyName(minor(1)))
        assertEquals("Ebm", Music.keyName(minor(3)))
        assertEquals("G#m", Music.keyName(minor(8)))
    }

    @Test
    fun spellingFollowsTheKey() {
        // C major: Bb, Eb and Ab are borrowed (flat), C# and F# raised
        assertEquals("C C# D Eb E F F# G Ab A Bb B", names(major(0)))
        // sharp keys write their scale with sharps; borrowed chords stay flats
        assertEquals("C C# D Eb E F F# G G# A Bb B", names(major(7)))
        assertEquals("C C# D D# E F F# G G# A A# B", names(major(4)))
        // flat keys
        assertEquals("C Db D Eb E F F# G Ab A Bb B", names(major(5)))
        assertEquals("C Db D Eb E F Gb G Ab A Bb B", names(major(3)))
        // minor keys follow their notes: A minor has G# (leading tone) and Bb (flat two)
        assertEquals("C C# D D# E F F# G G# A Bb B", names(minor(9)))
        assertEquals("C C# D Eb E F F# G G# A Bb B", names(minor(2)))
        // without a key: sharps
        assertEquals("A#", Music.noteName(10, null))
    }

    @Test
    fun spellingNeverUsesOddNames() {
        for (k in 0 until 24) {
            val key = Key.ofIndex(k)
            for (pc in 0 until 12) {
                val n = Music.noteName(pc, key)
                assertTrue(n !in setOf("E#", "B#", "Cb", "Fb") && !n.contains("##") && !n.contains("bb"), "$n in ${Music.keyName(key)}")
                assertTrue(n.length <= 2, n)
            }
        }
    }

    @Test
    fun chordNames() {
        val g = Key(7, false)
        assertEquals("G", Music.chordName(Chord(7, Quality.MAJ), g))
        assertEquals("Em", Music.chordName(Chord(4, Quality.MIN), g))
        assertEquals("D7", Music.chordName(Chord(2, Quality.DOM7), g))
        assertEquals("Cmaj7", Music.chordName(Chord(0, Quality.MAJ7), g))
        assertEquals("Am7", Music.chordName(Chord(9, Quality.MIN7), g))
        assertEquals("Dsus4", Music.chordName(Chord(2, Quality.SUS4), g))
        assertEquals("Asus2", Music.chordName(Chord(9, Quality.SUS2), g))
        assertEquals("F#dim", Music.chordName(Chord(6, Quality.DIM), g))
        assertEquals("Gaug", Music.chordName(Chord(7, Quality.AUG), g))
        assertEquals("G/B", Music.chordName(Chord(7, Quality.MAJ, 11), g))
        assertEquals("D/F#", Music.chordName(Chord(2, Quality.MAJ, 6), g))
        // flats in a flat key
        assertEquals("Bb", Music.chordName(Chord(10, Quality.MAJ), Key(5, false)))
        assertEquals("Ebmaj7", Music.chordName(Chord(3, Quality.MAJ7), Key(10, false)))
    }

    @Test
    fun transposeWrapsAround() {
        val am = Chord(9, Quality.MIN)
        assertEquals(Chord(11, Quality.MIN), am.transposed(2))
        assertEquals(Chord(7, Quality.MIN), am.transposed(-2))
        assertEquals(am, am.transposed(12))
        assertEquals(am, am.transposed(-24))
        assertEquals(Chord(9, Quality.MAJ, 1), Chord(7, Quality.MAJ, 11).transposed(2))
        assertEquals(Key(1, true), Key(11, true).transposed(2))
    }

    @Test
    fun capoShapes() {
        // a song in Ab played with capo 1 uses G shapes
        val ab = Chord(8, Quality.MAJ)
        val shown = Music.shown(ab, transpose = 0, capo = 1, simplify = false)
        assertEquals(Chord(8, Quality.MAJ), shown.sounding)
        assertEquals(Chord(7, Quality.MAJ), shown.shape)
        // transpose first, then capo: Bb up 2 = C, capo 5 = G shape
        val s = Music.shown(Chord(10, Quality.MAJ), transpose = 2, capo = 5, simplify = false)
        assertEquals(Chord(0, Quality.MAJ), s.sounding)
        assertEquals(Chord(7, Quality.MAJ), s.shape)
        // the picker's inverse gives back the analysed chord
        for (t in -6..6) for (c in 0..7) for (r in 0 until 12) {
            val chord = Chord(r, Quality.MIN7)
            assertEquals(chord, Music.fromShape(Music.shown(chord, t, c, false).shape, t, c))
        }
        // no capo: shape and sound agree
        val e = Music.shown(Chord(4, Quality.MIN), 0, 0, false)
        assertEquals(e.sounding, e.shape)
    }

    @Test
    fun simplifyGivesTriads() {
        assertEquals(Quality.MAJ, Quality.DOM7.simple)
        assertEquals(Quality.MAJ, Quality.MAJ7.simple)
        assertEquals(Quality.MIN, Quality.MIN7.simple)
        assertEquals(Quality.MAJ, Quality.SUS2.simple)
        assertEquals(Quality.MAJ, Quality.SUS4.simple)
        assertEquals(Quality.MIN, Quality.DIM.simple)
        assertEquals(Quality.MAJ, Quality.AUG.simple)
        assertEquals(Chord(7, Quality.MAJ), Chord(7, Quality.DOM7, 11).simplified())
        val shown = Music.shown(Chord(2, Quality.MIN7), 0, 0, simplify = true)
        assertEquals(Chord(2, Quality.MIN), shown.shape)
        for (qq in Quality.entries) assertTrue(qq.simple.isTriad)
    }

    @Test
    fun chordKeysRoundTrip() {
        for (r in 0 until 12) for (qq in Quality.entries) for (b in listOf(-1, (r + 4) % 12)) {
            val c = Chord(r, qq, b)
            assertEquals(c, Chord.ofKey(c.key()))
        }
        assertNull(Chord.ofKey("12:MAJ:-1"))
        assertNull(Chord.ofKey("1:HUH:-1"))
        assertNull(Chord.ofKey("x"))
        assertNotNull(Chord.ofKey("0:MAJ:-1"))
    }

    @Test
    fun analysisJsonRoundTrip() {
        val a =
            ChordAnalysis(
                version = ChordAnalysis.VERSION,
                durationMs = 200_000,
                key = Key(9, true),
                keySpans = listOf(0L to Key(9, true), 150_000L to Key(10, true)),
                tuningCents = -12,
                bpm = 96.5,
                segments = listOf(ChordSegment(0, 1200, null), ChordSegment(1200, 4000, Chord(9, Quality.MIN)), ChordSegment(4000, 6000, Chord(7, Quality.MAJ, 11))),
            )
        val back = ChordAnalysis.fromJson(a.toJson())
        assertEquals(a, back)
        assertEquals(Key(10, true), back!!.keyAt(160_000))
        assertEquals(Key(9, true), back.keyAt(10_000))
        assertNull(ChordAnalysis.fromJson("{not json"))
    }
}
