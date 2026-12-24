package com.auvalys.music.feature.chord

import com.auvalys.engine.chord.Chord
import com.auvalys.engine.chord.ChordAnalysis
import com.auvalys.engine.chord.ChordSegment
import com.auvalys.engine.chord.Key
import com.auvalys.engine.chord.Quality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** The quiet swap from the quick look to the whole song: the chord being played stays until it ends. */
class ChordSwapTest {
    private fun analysis(version: Int, vararg segs: ChordSegment) =
        ChordAnalysis(version, segs.last().endMs, Key(0, false), listOf(0L to Key(0, false)), 0, 120.0, segs.toList())

    private val a = Chord(9, Quality.MAJ)
    private val b = Chord(11, Quality.MIN)
    private val c = Chord(1, Quality.MIN)
    private val x = Chord(4, Quality.MAJ)
    private val y = Chord(6, Quality.MIN)
    private val z = Chord(8, Quality.MIN)

    private val quick = analysis(ChordAnalysis.PROVISIONAL, ChordSegment(30_000, 32_000, a), ChordSegment(32_000, 34_000, b), ChordSegment(34_000, 36_000, c))
    private val whole = analysis(ChordAnalysis.VERSION, ChordSegment(0, 31_000, x), ChordSegment(31_000, 33_500, y), ChordSegment(33_500, 40_000, z))

    @Test
    fun theChordBeingPlayedStaysUntilItEnds() {
        val shown = ChordEngine.keepPlaying(quick, whole, nowMs = 32_500)
        assertEquals(
            listOf(ChordSegment(0, 31_000, x), ChordSegment(31_000, 32_000, y), ChordSegment(32_000, 34_000, b), ChordSegment(34_000, 40_000, z)),
            shown.segments,
        )
        assertEquals(whole.version, shown.version)
        assertEquals(whole.key, shown.key)
    }

    @Test
    fun aChangeJustAheadIsKeptToo() {
        // the position is read twice a second: a change within the next 0.7 s may already be on screen
        val shown = ChordEngine.keepPlaying(quick, whole, nowMs = 33_600)
        assertEquals(listOf(ChordSegment(0, 31_000, x), ChordSegment(31_000, 32_000, y), ChordSegment(32_000, 34_000, b), ChordSegment(34_000, 36_000, c), ChordSegment(36_000, 40_000, z)), shown.segments)
    }

    @Test
    fun outsideTheQuickLookTheWholeSongShowsAsItIs() {
        assertSame(whole, ChordEngine.keepPlaying(quick, whole, nowMs = 10_000))
        assertSame(whole, ChordEngine.keepPlaying(quick, whole, nowMs = 38_000))
    }
}
