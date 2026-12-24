package com.auvalys.engine.chord

import com.auvalys.engine.lyrics.LyricLine
import com.auvalys.engine.lyrics.LyricsDoc
import com.auvalys.engine.lyrics.LyricsTimeline
import com.auvalys.engine.lyrics.Piece
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChordEditsTest {
    private val c = Chord(0, Quality.MAJ)
    private val g = Chord(7, Quality.MAJ)
    private val am = Chord(9, Quality.MIN)
    private val f = Chord(5, Quality.MAJ)
    private val em = Chord(4, Quality.MIN)

    @Test
    fun editsLayOverTheAnalysis() {
        val segs = listOf(ChordSegment(0, 2000, c), ChordSegment(2000, 4000, g), ChordSegment(4000, 6000, am))
        val out = ChordEdits.apply(segs, listOf(ChordEdit(2000, 4000, em)))
        assertEquals(listOf(ChordSegment(0, 2000, c), ChordSegment(2000, 4000, em), ChordSegment(4000, 6000, am)), out)
        // an edit across a boundary cuts both neighbours
        val out2 = ChordEdits.apply(segs, listOf(ChordEdit(1500, 2500, f)))
        assertEquals(listOf(ChordSegment(0, 1500, c), ChordSegment(1500, 2500, f), ChordSegment(2500, 4000, g), ChordSegment(4000, 6000, am)), out2)
        // the same chord as a neighbour joins it
        val out3 = ChordEdits.apply(segs, listOf(ChordEdit(2000, 4000, c)))
        assertEquals(listOf(ChordSegment(0, 4000, c), ChordSegment(4000, 6000, am)), out3)
    }

    @Test
    fun editsSurviveANewAnalysis() {
        val edits = listOf(ChordEdit(2000, 4000, em))
        // the analyser runs again and finds other boundaries: the edited stretch keeps the user's chord
        val again = listOf(ChordSegment(0, 2300, c), ChordSegment(2300, 3900, g), ChordSegment(3900, 6000, am))
        val out = ChordEdits.apply(again, edits)
        assertEquals(em, out.first { 3000L in it.startMs until it.endMs }.chord)
        assertEquals(c, out.first { 1000L in it.startMs until it.endMs }.chord)
        assertEquals(am, out.first { 5000L in it.startMs until it.endMs }.chord)
    }

    @Test
    fun addingAndRemovingEdits() {
        var edits = ChordEdits.add(emptyList(), ChordEdit(0, 4000, f))
        edits = ChordEdits.add(edits, ChordEdit(1000, 2000, g))
        assertEquals(listOf(ChordEdit(0, 1000, f), ChordEdit(2000, 4000, f), ChordEdit(1000, 2000, g)).sortedBy { it.startMs }, edits.sortedBy { it.startMs })
        edits = ChordEdits.remove(edits, 1000, 2000)
        assertEquals(listOf(ChordEdit(0, 1000, f), ChordEdit(2000, 4000, f)), edits)
        assertTrue(ChordEdits.editedAt(edits, 500))
        assertTrue(!ChordEdits.editedAt(edits, 1500))
        // no chord is an edit too
        val out = ChordEdits.apply(listOf(ChordSegment(0, 3000, c)), listOf(ChordEdit(1000, 2000, null)))
        assertEquals(listOf(ChordSegment(0, 1000, c), ChordSegment(1000, 2000, null), ChordSegment(2000, 3000, c)), out)
    }

    /** "Aku cinta kamu" with word timing 10.0-10.5, 11.0-11.6, 12.0-13.0; the next line at 14 s. */
    private fun wordDoc(): LyricsDoc {
        val text = "Aku cinta kamu"
        val line = LyricLine(text, 10_000, 13_000, listOf(Piece(0, 3, 10_000, 10_500), Piece(4, 9, 11_000, 11_600), Piece(10, 14, 12_000, 13_000)))
        return LyricsDoc(listOf(line, LyricLine("Selamanya", 14_000)))
    }

    @Test
    fun chordsSitOverTheirWords() {
        val doc = wordDoc()
        val tl = LyricsTimeline(doc)
        val segs = listOf(ChordSegment(8_000, 11_000, c), ChordSegment(11_000, 12_000, g), ChordSegment(12_000, 13_500, am), ChordSegment(13_500, 20_000, f))
        val marks = LyricChords.place(doc, tl, segs, 0)
        val first = marks[0]
        // C sounds when the line starts: over "Aku"; G with "cinta"; Am with "kamu"; F after the last word
        assertEquals(listOf(0 to false, 4 to false, 10 to false, 14 to true), first.map { it.char to it.trailing })
        assertEquals(listOf(0, 1, 2, 3), first.map { it.segment })
        // the next line starts inside F: F over its first letter
        assertEquals(listOf(0), marks[1].map { it.char })
        assertEquals(3, marks[1].single().segment)
    }

    @Test
    fun theTimingOffsetMovesChordsWithTheLyrics() {
        val doc = wordDoc()
        val tl = LyricsTimeline(doc)
        // lyrics 300 ms earlier than the audio: a chord at 10.7 s of audio is at 11.0 s of the lyrics ("cinta")
        val segs = listOf(ChordSegment(0, 10_700, c), ChordSegment(10_700, 20_000, g))
        val marks = LyricChords.place(doc, tl, segs, 300)
        assertEquals(listOf(0, 4), marks[0].map { it.char })
    }

    @Test
    fun lineTimingUsesTheShareOfTheLine() {
        // "satu dua tiga empat" from 0 to 4 s (next line at 4 s): a chord at 2 s sits on "tiga" (char 9)
        val doc = LyricsDoc(listOf(LyricLine("satu dua tiga empat", 0), LyricLine("lima", 4_000)))
        val tl = LyricsTimeline(doc)
        val segs = listOf(ChordSegment(0, 2_000, c), ChordSegment(2_000, 4_000, g), ChordSegment(4_000, 8_000, am))
        val marks = LyricChords.place(doc, tl, segs, 0)
        assertEquals(listOf(0, 9), marks[0].map { it.char })
        assertEquals(listOf(0), marks[1].map { it.char })
        // no-chord stretches give no label
        val none = LyricChords.place(doc, tl, listOf(ChordSegment(0, 8_000, null)), 0)
        assertTrue(none.all { it.isEmpty() })
    }
}
