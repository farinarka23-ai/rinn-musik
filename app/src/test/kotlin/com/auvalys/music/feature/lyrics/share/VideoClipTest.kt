package com.auvalys.music.feature.lyrics.share

import com.auvalys.engine.lyrics.LyricLine
import com.auvalys.engine.lyrics.LyricsDoc
import com.auvalys.engine.lyrics.Piece
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The share video's clip: selection to song times, lead-in, tail, the 5-30 s limits, nudging, plain lyrics. */
class VideoClipTest {
    private val song = 200_000L

    private fun lineDoc(vararg lines: Pair<String, Long>) = LyricsDoc(lines.map { LyricLine(it.first, it.second) })

    @Test
    fun selectionStartsWithALeadInAndEndsAfterTheLastLine() {
        val doc = lineDoc("a" to 10_000, "b" to 13_000, "c" to 16_000, "d" to 19_000)
        val lines = VideoClip.timedLines(doc, listOf(1, 2), 0)
        assertEquals(13_000L, lines[0].startMs)
        // a line-timed line ends where the next one starts
        assertEquals(16_000L, lines[0].endMs)
        assertEquals(19_000L, lines[1].endMs)
        val clip = VideoClip.forLines(lines, song)
        assertEquals(13_000L - VideoClip.LEAD_IN_MS, clip.startMs)
        assertEquals(19_000L + VideoClip.TAIL_MS, clip.endMs)
    }

    @Test
    fun wordTimedLinesEndWithTheirLastWord() {
        val doc =
            LyricsDoc(
                listOf(
                    LyricLine("hello world", 5_000, 6_400, listOf(Piece(0, 5, 5_000, 5_500), Piece(6, 11, 5_600, 6_400))),
                    LyricLine("next one", 9_000, 10_000, listOf(Piece(0, 4, 9_000, 9_400), Piece(5, 8, 9_500, 10_000))),
                ),
            )
        val lines = VideoClip.timedLines(doc, listOf(0), 0)
        assertEquals(6_400L, lines[0].endMs)
        assertEquals(2, lines[0].words.size)
        assertEquals(5_600L, lines[0].words[1].startMs)
        // 0.8 s lead-in + 1.4 s of singing + 0.6 s tail is under 5 s: the end moves out to reach the minimum
        val clip = VideoClip.forLines(lines, song)
        assertEquals(4_200L, clip.startMs)
        assertEquals(VideoClip.MIN_MS, clip.lengthMs)
    }

    @Test
    fun theLyricsOffsetMovesTimesIntoSongTime() {
        // the lyrics view looks lines up at position + offset, so a line stamped 10 s plays at 10 s - offset
        val doc = lineDoc("a" to 10_000, "b" to 12_000)
        val lines = VideoClip.timedLines(doc, listOf(0), 500)
        assertEquals(9_500L, lines[0].startMs)
        assertEquals(11_500L, lines[0].endMs)
    }

    @Test
    fun longSelectionsAreCutAtThirtySeconds() {
        val doc = lineDoc("a" to 10_000, "b" to 20_000, "c" to 30_000, "d" to 40_000, "e" to 50_000, "f" to 60_000)
        val lines = VideoClip.timedLines(doc, listOf(0, 1, 2, 3, 4), 0)
        val clip = VideoClip.forLines(lines, song)
        assertEquals(9_200L, clip.startMs)
        assertEquals(VideoClip.MAX_MS, clip.lengthMs)
    }

    @Test
    fun aLongInstrumentalAfterTheLastLineIsNotIncluded() {
        val doc = lineDoc("verse end" to 30_000, "after the break" to 70_000)
        val lines = VideoClip.timedLines(doc, listOf(0), 0)
        assertEquals(30_000L + VideoClip.LINE_MAX_MS, lines[0].endMs)
    }

    @Test
    fun theLastLineOfTheSongGetsAnEstimate() {
        val doc = lineDoc("one two three four" to 30_000)
        val lines = VideoClip.timedLines(doc, listOf(0), 0)
        assertEquals(30_000L + 1_200 + 4 * 450, lines[0].endMs)
        assertTrue(VideoClip.estimateMs("x") >= 2_500)
        assertEquals(VideoClip.LINE_MAX_MS, VideoClip.estimateMs((1..40).joinToString(" ") { "w" }))
    }

    @Test
    fun clipsStayInsideTheSong() {
        // at the very start: no negative start, the lead-in is cut
        val start = VideoClip.timedLines(lineDoc("a" to 300, "b" to 4_000), listOf(0), 0)
        assertEquals(0L, VideoClip.forLines(start, song).startMs)
        // at the very end: the end stops at the song's end and the start moves back to keep 5 s
        val end = VideoClip.timedLines(lineDoc("a" to 198_500), listOf(0), 0)
        val clip = VideoClip.forLines(end, song)
        assertEquals(song, clip.endMs)
        assertEquals(VideoClip.MIN_MS, clip.lengthMs)
        // unknown song length: no end limit
        assertEquals(VideoClip.MIN_MS, VideoClip.forLines(end, 0).lengthMs)
    }

    @Test
    fun theNudgeMovesOnlyTheStartAndIsLimited() {
        val lines = VideoClip.timedLines(lineDoc("a" to 20_000, "b" to 24_000, "c" to 28_000), listOf(0, 1), 0)
        val base = VideoClip.forLines(lines, song)
        val earlier = VideoClip.forLines(lines, song, -2_000)
        assertEquals(base.startMs - 2_000, earlier.startMs)
        assertEquals(base.endMs, earlier.endMs)
        val far = VideoClip.forLines(lines, song, -60_000)
        assertEquals(base.startMs - VideoClip.NUDGE_LIMIT_MS, far.startMs)
        // a later start that would leave under 5 s keeps 5 s
        val later = VideoClip.forLines(lines, song, 6_000)
        assertEquals(base.startMs + 6_000, later.startMs)
        assertEquals(VideoClip.MIN_MS, later.lengthMs)
    }

    @Test
    fun freeClipsStartAtThePositionWithinLimits() {
        assertEquals(ClipRange(42_000, 57_000), VideoClip.forFree(42_000, VideoClip.FREE_DEFAULT_MS, song))
        assertEquals(30_000L, VideoClip.forFree(0, 90_000, song).lengthMs)
        assertEquals(5_000L, VideoClip.forFree(0, 1_000, song).lengthMs)
        // near the end the start moves back
        assertEquals(ClipRange(185_000, 200_000), VideoClip.forFree(195_000, 15_000, song))
    }

    @Test
    fun plainLyricsHaveNoTimes() {
        val doc = LyricsDoc(listOf(LyricLine("one"), LyricLine("two"), LyricLine("three")))
        val idx = VideoClip.match(doc, listOf("two", "three"), 50_000)
        assertEquals(listOf(1, 2), idx)
        val lines = VideoClip.timedLines(doc, idx!!, 0)
        assertFalse(VideoClip.synced(lines))
        assertEquals(-1L, lines[0].startMs)
    }

    @Test
    fun aRepeatedChorusIsMatchedNearThePlayingPosition() {
        val doc = lineDoc("verse" to 5_000, "chorus 1" to 20_000, "chorus 2" to 23_000, "verse 2" to 40_000, "chorus 1" to 60_000, "chorus 2" to 63_000)
        assertEquals(listOf(1, 2), VideoClip.match(doc, listOf("chorus 1", "chorus 2"), 21_000))
        assertEquals(listOf(4, 5), VideoClip.match(doc, listOf("chorus 1", "chorus 2"), 58_000))
        // lines that are not next to each other (the selection may skip lines)
        assertEquals(listOf(0, 2), VideoClip.match(doc, listOf("verse", "chorus 2"), 0))
        // the lyrics changed: not found
        assertNull(VideoClip.match(doc, listOf("chorus 1", "gone"), 0))
        assertNull(VideoClip.match(doc, emptyList(), 0))
    }

    @Test
    fun relativeTimesCountFromTheClipStart() {
        val lines = VideoClip.timedLines(LyricsDoc(listOf(LyricLine("a b", 10_000, 11_000, listOf(Piece(0, 1, 10_000, 10_400), Piece(2, 3, 10_500, 11_000))))), listOf(0), 0)
        val clip = VideoClip.forLines(lines, song)
        val rel = VideoClip.relative(lines, clip)
        assertEquals(VideoClip.LEAD_IN_MS, rel[0].startMs)
        assertEquals(VideoClip.LEAD_IN_MS + 500, rel[0].words[1].startMs)
    }

    @Test
    fun theSoundFadesInAndOut() {
        assertEquals(0.0, VideoClip.gain(0.0, 10_000.0), 1e-9)
        assertEquals(1.0, VideoClip.gain(5_000.0, 10_000.0), 1e-9)
        assertEquals(0.0, VideoClip.gain(10_000.0, 10_000.0), 1e-9)
        assertTrue(VideoClip.gain(VideoClip.FADE_IN_MS / 2, 10_000.0) in 0.4..0.6)
        assertTrue(VideoClip.gain(10_000.0 - VideoClip.FADE_OUT_MS / 2, 10_000.0) in 0.4..0.6)
    }

    @Test
    fun focusShowsTheSongsLinesAroundThePickedOnes() {
        val doc =
            LyricsDoc(
                listOf(
                    LyricLine("one", 1_000), LyricLine("", 2_000), LyricLine("two", 3_000), LyricLine("(ooh)", 3_500, background = true),
                    LyricLine("three", 4_000), LyricLine("four", 5_000), LyricLine("five", 6_000), LyricLine("six", 7_000), LyricLine("seven", 8_000),
                    LyricLine("eight", 9_000),
                ),
            )
        val (before, after) = VideoClip.around(doc, listOf(4, 5), offsetMs = 100)
        // blank lines and background vocals are skipped; at most 2 before and 3 after
        assertEquals(listOf("one", "two"), before.map { it.text })
        assertEquals(listOf("five", "six", "seven"), after.map { it.text })
        assertEquals(2_900L, before[1].startMs)
        // at the song's start and end there are fewer
        val (b2, a2) = VideoClip.around(doc, listOf(0), 0)
        assertTrue(b2.isEmpty())
        assertEquals(listOf("two", "three", "four"), a2.map { it.text })
        val (b3, a3) = VideoClip.around(doc, listOf(9), 0)
        assertEquals(listOf("six", "seven"), b3.map { it.text })
        assertTrue(a3.isEmpty())
        assertTrue(VideoClip.around(doc, emptyList(), 0).first.isEmpty())
    }

    @Test
    fun aChorusBackingLineWithTheSameWordsIsNeverPicked() {
        // the chorus line is sung twice, each time with a backing line of the same words (sung a little earlier)
        val doc =
            LyricsDoc(
                listOf(
                    LyricLine("verse", 50_000),
                    LyricLine("chorus", 58_500), LyricLine("chorus", 57_900, background = true),
                    LyricLine("chorus", 60_400), LyricLine("chorus", 60_000, background = true),
                    LyricLine("after", 62_300),
                ),
            )
        assertEquals(listOf(1, 3), VideoClip.match(doc, listOf("chorus", "chorus"), 58_000))
        assertEquals(listOf(1), VideoClip.match(doc, listOf("chorus"), 58_000))
        assertEquals(listOf(3), VideoClip.match(doc, listOf("chorus"), 60_500))
    }
}
