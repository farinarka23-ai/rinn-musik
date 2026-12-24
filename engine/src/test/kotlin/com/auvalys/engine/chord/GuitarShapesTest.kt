package com.auvalys.engine.chord

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GuitarShapesTest {
    private fun shape(root: Int, q: Quality, bass: Int = -1) = GuitarShapes.shapeFor(Chord(root, q, bass)).toString()

    @Test
    fun everyChordHasAPlayableShape() {
        for (root in 0 until 12) {
            for (q in Quality.entries) {
                val chord = Chord(root, q)
                val s = GuitarShapes.shapeFor(chord)
                val what = "${Music.chordName(chord, null)} $s"
                assertEquals(6, s.frets.size, what)
                val played = s.frets.count { it >= 0 }
                assertTrue(played >= 4, "$what: at least four strings")
                val notes = s.notes()
                val tones = chord.tones.toSet()
                assertTrue(notes.all { it in tones }, "$what: only chord tones")
                assertEquals(root, notes.first(), "$what: the root is the lowest note")
                // the colour of the chord is there: its third (or sus note), and the seventh of a seventh chord
                for (iv in q.intervals.filter { it != 0 && it != 7 }) assertTrue(Music.pc(root + iv) in notes, "$what: has the ${iv}-semitone note")
                val fretted = s.frets.filter { it > 0 }
                if (fretted.isNotEmpty()) assertTrue(fretted.max() - fretted.min() <= 3, "$what: fits in four frets")
                assertTrue(s.maxFret <= 12, "$what: below the 12th fret")
                if (s.barre > 0) {
                    assertEquals(s.minFret, s.barre, "$what: the barre is the lowest fret")
                    for (i in s.barreFrom..s.barreTo) assertTrue(s.frets[i] < 0 || s.frets[i] >= s.barre, "$what: nothing below the barre")
                    assertTrue(s.frets[s.barreFrom] == s.barre && s.frets[s.barreTo] == s.barre, "$what: the barre ends on played strings")
                }
                // at most four fingers: dots plus one for the barre
                assertTrue(s.dots().size + (if (s.barre > 0) 1 else 0) <= 4, "$what: four fingers")
            }
        }
    }

    @Test
    fun usualOpenShapes() {
        assertEquals("x32010", shape(0, Quality.MAJ))
        assertEquals("320003", shape(7, Quality.MAJ))
        assertEquals("xx0232", shape(2, Quality.MAJ))
        assertEquals("x02210", shape(9, Quality.MIN))
        assertEquals("022000", shape(4, Quality.MIN))
        assertEquals("022100", shape(4, Quality.MAJ))
        assertEquals("x02220", shape(9, Quality.MAJ))
        assertEquals("xx0231", shape(2, Quality.MIN))
        assertEquals("020100", shape(4, Quality.DOM7))
        assertEquals("x21202", shape(11, Quality.DOM7))
        // barre chords
        assertEquals("133211", shape(5, Quality.MAJ))
        assertEquals("x13331", shape(10, Quality.MAJ))
        assertEquals("x24432", shape(11, Quality.MIN))
        assertEquals("244222", shape(6, Quality.MIN))
        assertEquals("x35543", shape(0, Quality.MIN))
        assertEquals("466544", shape(8, Quality.MAJ))
        val f = GuitarShapes.shapeFor(Chord(5, Quality.MAJ))
        assertEquals(1, f.barre)
        assertEquals(0, f.barreFrom)
        assertEquals(5, f.barreTo)
        assertEquals(1, f.baseFret)
        // high barre forms give way to the four-string D-form near the nut
        val eb = GuitarShapes.shapeFor(Chord(3, Quality.MAJ))
        assertEquals("xx1343", eb.toString())
        assertEquals(1, eb.baseFret)
        assertEquals("x46664", shape(1, Quality.MAJ))
        assertEquals("x46464", shape(1, Quality.DOM7))
        val high = GuitarShapes.shapeFor(Chord(1, Quality.MIN))
        assertEquals("x46654", high.toString())
        assertEquals(4, high.baseFret)
        val g7 = GuitarShapes.shapeFor(Chord(9, Quality.SUS2).transposed(-3))
        assertTrue(g7.maxFret <= 12)
    }

    @Test
    fun slashChords() {
        assertEquals("x20003", shape(7, Quality.MAJ, 11))
        assertEquals("032010", shape(0, Quality.MAJ, 4))
        assertEquals("2x0232", shape(2, Quality.MAJ, 6))
        assertEquals("332010", shape(0, Quality.MAJ, 7))
        assertEquals("x33211", shape(5, Quality.MAJ, 0))
        assertEquals("302210", shape(9, Quality.MIN, 7))
        assertEquals("302010", shape(9, Quality.MIN7, 7))
        // every slash chord's diagram starts on its bass or falls back to the plain shape
        for (root in 0 until 12) for (q in Quality.entries) for (b in Chord(root, q).tones.drop(1)) {
            val c = Chord(root, q, b)
            val s = GuitarShapes.shapeFor(c)
            val plain = GuitarShapes.baseShape(root, q)
            assertTrue(s.notes().first() == b || s.toString() == plain.toString(), "${Music.chordName(c, null)} $s")
            val fretted = s.frets.filter { it > 0 }
            if (fretted.isNotEmpty()) assertTrue(fretted.max() - fretted.min() <= 3, "${Music.chordName(c, null)} $s span")
        }
    }
}
