package com.auvalys.engine.lyrics

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LrcFormatTest {
    @Test
    fun lineSynced() {
        val doc = LrcFormat.parse("[ar:Someone]\n[offset:+200]\n[00:12.34]Hello there\n[00:15.5]Second line\n[01:02.345]Third")
        assertEquals(SyncKind.LINE, doc.kind)
        assertEquals(3, doc.lines.size)
        assertEquals(12_340, doc.lines[0].startMs)
        assertEquals(15_500, doc.lines[1].startMs)
        assertEquals(62_345, doc.lines[2].startMs)
        assertEquals("Hello there", doc.lines[0].text)
    }

    @Test
    fun repeatedStampsAndSorting() {
        val doc = LrcFormat.parse("[00:10.00][00:30.00]Chorus\n[00:20.00]Verse")
        assertEquals(listOf("Chorus", "Verse", "Chorus"), doc.lines.map { it.text })
        assertEquals(listOf(10_000L, 20_000L, 30_000L), doc.lines.map { it.startMs })
    }

    @Test
    fun wordTimingRoundTrip() {
        val text = "[00:12.340]v1:<00:12.340>Hel<00:12.600>lo <00:12.900>world<00:13.500>\n[00:14.000]v2:<00:14.000>Second<00:15.000>"
        val doc = LrcFormat.parse(text)
        assertEquals(SyncKind.WORD, doc.kind)
        val l = doc.lines[0]
        assertEquals("Hello world", l.text)
        assertEquals(3, l.pieces.size)
        assertEquals(Piece(0, 3, 12_340, 12_600), l.pieces[0])
        assertEquals(Piece(3, 5, 12_600, 12_900), l.pieces[1])
        assertEquals(Piece(6, 11, 12_900, 13_500), l.pieces[2])
        assertEquals(Agent.V1, l.agent)
        assertEquals(Agent.V2, doc.lines[1].agent)
        val again = LrcFormat.parse(LrcFormat.write(doc))
        assertEquals(doc, again)
    }

    @Test
    fun gapBetweenWordsSurvivesWriting() {
        val doc = LyricsDoc(listOf(LyricLine("a b", 1000, 3000, listOf(Piece(0, 1, 1000, 1200), Piece(2, 3, 2000, 3000)))))
        val back = LrcFormat.parse(LrcFormat.write(doc))
        assertEquals(doc.lines[0].pieces, back.lines[0].pieces)
    }

    @Test
    fun wordsBetweenTwoStampsShareTheTime() {
        val doc = LrcFormat.parse("[00:01.00]<00:01.00>one two <00:03.00>three<00:04.00>")
        val p = doc.lines[0].pieces
        assertEquals(3, p.size)
        assertEquals(1000, p[0].startMs)
        assertEquals(2000, p[0].endMs)
        assertEquals(2000, p[1].startMs)
        assertEquals(3000, p[2].startMs)
    }

    @Test
    fun lastWordWithoutEndStopsAtNextLine() {
        val doc = LrcFormat.parse("[00:01.00]<00:01.00>one <00:01.50>two\n[00:02.20]next")
        val last = doc.lines[0].pieces.last()
        assertEquals(1500, last.startMs)
        assertEquals(2200, last.endMs)
    }

    @Test
    fun backgroundLinesFollowTheirMainLine() {
        val doc = LrcFormat.parse("[00:05.00]Main\n[00:04.90]bg:(ooh)\n[00:10.00]Later")
        assertEquals(listOf("Main", "(ooh)", "Later"), doc.lines.map { it.text })
        assertTrue(doc.lines[1].background)
    }

    @Test
    fun plainTextAndEntities() {
        val doc = LrcFormat.parse("Rock &amp; roll\\nSecond &#39;line&#39;")
        assertEquals(SyncKind.NONE, doc.kind)
        assertEquals(listOf("Rock & roll", "Second 'line'"), doc.lines.map { it.text })
    }

    @Test
    fun unreadableTimedTextBecomesPlain() {
        val doc = LrcFormat.parse("[12,34]First\n[ab:cd]x\n<1,2>Second")
        assertEquals(SyncKind.NONE, doc.kind)
        assertEquals(listOf("First", "x", "Second"), doc.lines.map { it.text })
    }

    @Test
    fun creditsAreRemoved() {
        val doc = LrcFormat.parse("[00:01.00]Lyrics by Someone\n[00:02.00]Real line\n[00:03.00](Synced by X)\n[00:04.00]Music by Y")
        assertEquals(listOf("Real line"), doc.lines.map { it.text })
    }

    @Test
    fun wordBlockLine() {
        val doc = LrcFormat.parse("[00:01.00]hello world\n{hello:1.0:1.5|world:1.5:2.25}")
        val l = doc.lines.single()
        assertEquals(2, l.pieces.size)
        assertEquals(2250, l.pieces[1].endMs)
    }

    @Test
    fun stamps() {
        assertEquals(83_450, LrcFormat.parseStamp("01:23.45"))
        assertEquals(83_456, LrcFormat.parseStamp("01:23.456"))
        assertEquals(83_000, LrcFormat.parseStamp("1:23"))
        assertEquals(83_450, LrcFormat.parseStamp("01:23:45"))
        assertEquals(null, LrcFormat.parseStamp("ar:x"))
        assertEquals("01:23.450", LrcFormat.stamp(83_450))
    }
}

class TtmlTest {
    private val wordTtml =
        """<?xml version="1.0" encoding="UTF-8"?>
<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" itunes:timing="Word">
<head><metadata><ttm:agent type="person" xml:id="v1"/><ttm:agent type="person" xml:id="v2"/></metadata></head>
<body dur="3:30.000"><div begin="12.000" end="20.000">
<p begin="12.000" end="14.000" ttm:agent="v1"><span begin="12.000" end="12.400">Hel</span><span begin="12.400" end="12.800">lo</span> <span begin="12.900" end="14.000">world</span><span ttm:role="x-bg"><span begin="13.000" end="13.600">(ooh</span> <span begin="13.600" end="14.000">yeah)</span></span></p>
<p begin="15.000" end="16.000" ttm:agent="v2"><span begin="15.000" end="16.000">Second</span><span ttm:role="x-translation">Kedua</span></p>
</div></body></tt>"""

    @Test
    fun wordTimedTtml() {
        val r = assertNotNull(Ttml.parse(wordTtml))
        assertEquals(210_000, r.bodyDurationMs)
        val doc = r.doc
        assertEquals(SyncKind.WORD, doc.kind)
        assertEquals(listOf("Hello world", "ooh yeah", "Second"), doc.lines.map { it.text })
        val first = doc.lines[0]
        assertEquals(12_000, first.startMs)
        assertEquals(3, first.pieces.size)
        assertEquals(Agent.V1, first.agent)
        assertTrue(doc.lines[1].background)
        assertEquals(Piece(0, 3, 13_000, 13_600), doc.lines[1].pieces[0])
        assertEquals(Agent.V2, doc.lines[2].agent)
        // round trip through the stored form keeps everything
        assertEquals(doc, LrcFormat.parse(LrcFormat.write(doc)))
    }

    @Test
    fun lineTimedTtmlKeepsLineEnds() {
        val xml =
            """<tt xmlns="http://www.w3.org/ns/ttml" itunes:timing="Line"><body><div>
<p begin="00:01.000" end="00:03.000">First &amp; best</p>
<p begin="00:10.000" end="00:12.000">Second</p></div></body></tt>"""
        val doc = assertNotNull(Ttml.parse(xml)).doc
        assertEquals(SyncKind.LINE, doc.kind)
        assertEquals(listOf("First & best", "", "Second", ""), doc.lines.map { it.text })
        assertEquals(3000, doc.lines[1].startMs)
    }

    @Test
    fun times() {
        assertEquals(12_345, Ttml.time("12.345"))
        assertEquals(62_345, Ttml.time("1:02.345"))
        assertEquals(3_723_456, Ttml.time("01:02:03.456"))
        assertEquals(1_500, Ttml.time("1.5s"))
        assertEquals(250, Ttml.time("250ms"))
    }

    @Test
    fun brokenXmlGivesNull() {
        assertEquals(null, Ttml.parse("not xml at all"))
    }
}

class TitlesTest {
    @Test
    fun titleForms() {
        assertEquals("Song (Live)", Titles.versionKept("Song (Live) [Remastered 2011]"))
        assertEquals("Song", Titles.versionKept("Song (feat. Someone) (Official Music Video)"))
        assertEquals("Song", Titles.bracketless("Song (Live)"))
        assertEquals("Song", Titles.versionKept("Song ft. Guest - Remastered"))
        assertEquals("Song - DNMO Remix", Titles.versionKept("Song - DNMO Remix"))
        assertEquals("Song", Titles.bracketless("Song - Live at Wembley"))
        assertEquals("Artist - Song", Titles.bracketless("Artist - Song (Lirik)"))
    }

    @Test
    fun versions() {
        assertEquals(setOf("dnmo remix"), Titles.versions("Song (DNMO Remix)"))
        assertTrue(Titles.versions("Song (Official Video)").isEmpty())
        assertTrue(Titles.versions("Song (Original Mix)").isEmpty())
        assertEquals(setOf("taylor s version"), Titles.versions("Song (Taylor's Version)"))
        assertTrue(Titles.hasVersion("Song (Slowed + Reverb)"))
    }

    @Test
    fun sameRecording() {
        val song = SongQuery("Hati-Hati di Jalan", listOf("Tulus"), durationSec = 242)
        assertEquals(Titles.Verdict.SAME, Titles.compare(song, "Hati Hati Di Jalan", "TULUS").verdict)
        assertEquals(Titles.Verdict.OTHER_VERSION, Titles.compare(song, "Hati-Hati di Jalan (Live)", "Tulus").verdict)
        assertEquals(Titles.Verdict.OTHER_SONG, Titles.compare(song, "Monokrom", "Tulus").verdict)
        assertEquals(Titles.Verdict.OTHER_SONG, Titles.compare(song, "Hati-Hati di Jalan", "Someone Else").verdict)
        // "Artist - Song" uploads also read as "Song"
        val upload = SongQuery("Tulus - Hati-Hati di Jalan (Lirik)", listOf("Lyric Channel"))
        assertEquals(Titles.Verdict.SAME, Titles.compare(upload, "Hati-Hati di Jalan", null).verdict)
        // a guest the song does not have
        assertEquals(Titles.Verdict.OTHER_VERSION, Titles.compare(song, "Hati-Hati di Jalan (feat. Raisa)", "Tulus").verdict)
        // different scripts: the length decides
        val jp = SongQuery("Idol", listOf("YOASOBI"))
        assertEquals(Titles.Verdict.SAME, Titles.compare(jp, "アイドル", "YOASOBI").verdict)
    }

    @Test
    fun artistsInOtherScripts() {
        assertTrue(Titles.artistsMatch(listOf("Jay Chou"), "周杰伦"))
        assertTrue(Titles.artistsMatch(listOf("YOASOBI"), "YOASOBI (ヨアソビ)"))
        assertFalse(Titles.artistsMatch(listOf("Drake"), "Adele"))
    }

    @Test
    fun scripts() {
        assertEquals(Titles.Script.CJK, Titles.script("夜に駆ける"))
        assertEquals(Titles.Script.HANGUL, Titles.script("사랑해"))
        assertEquals(Titles.Script.LATIN, Titles.script("Hello"))
        assertEquals(Titles.Script.CYRILLIC, Titles.script("Привет"))
    }
}

class RatingTest {
    private fun doc(lastMs: Long, words: Boolean = false): LyricsDoc =
        LyricsDoc(
            listOf(
                LyricLine("one", 10_000, if (words) 11_000 else -1, if (words) listOf(Piece(0, 3, 10_000, 11_000)) else emptyList()),
                LyricLine("two", lastMs, if (words) lastMs + 500 else -1, if (words) listOf(Piece(0, 3, lastMs, lastMs + 500)) else emptyList()),
            ),
        )

    private val song = SongQuery("Song", listOf("Artist"), durationSec = 200)

    @Test
    fun ranks() {
        assertEquals(Rank.VERIFIED_WORD, Rating.rate(song, Candidate(SourceId.LRCLIB, doc(190_000, true), "Song", "Artist", 201_000)).rank)
        assertEquals(Rank.VERIFIED_LINE, Rating.rate(song, Candidate(SourceId.LRCLIB, doc(190_000), "Song", "Artist", 198_000)).rank)
        assertEquals(Rank.LOOSE, Rating.rate(song, Candidate(SourceId.LRCLIB, doc(190_000), "Song", "Artist", 206_000)).rank)
        assertEquals(Rank.REJECTED, Rating.rate(song, Candidate(SourceId.LRCLIB, doc(190_000), "Song", "Artist", 230_000)).rank)
        assertEquals(Rank.SHORT, Rating.rate(song, Candidate(SourceId.LRCLIB, doc(60_000), "Song", "Artist", 200_000)).rank)
        assertEquals(Rank.REJECTED, Rating.rate(song, Candidate(SourceId.LRCLIB, doc(215_000), "Song", "Artist", 200_000)).rank)
        assertEquals(Rank.PLAIN, Rating.rate(song, Candidate(SourceId.LRCLIB, LyricsDoc(listOf(LyricLine("x"))), "Song", "Artist")).rank)
        assertEquals(Rank.REJECTED, Rating.rate(song, Candidate(SourceId.LRCLIB, doc(190_000), "Other", "Artist", 200_000)).rank)
        // a video-keyed source may be 10 s off
        assertEquals(Rank.VERIFIED_LINE, Rating.rate(song, Candidate(SourceId.SIMPMUSIC, doc(190_000), null, null, 208_000)).rank)
        // music video, much longer: distant
        val video = song.copy(isVideo = true, durationSec = 240)
        assertEquals(Rank.DISTANT, Rating.rate(video, Candidate(SourceId.LRCLIB, doc(190_000), "Song", "Artist", 205_000)).rank)
        // no title reported and the song has version words: loose
        val live = SongQuery("Song (Live)", listOf("Artist"), durationSec = 200)
        assertEquals(Rank.LOOSE, Rating.rate(live, Candidate(SourceId.BETTER_LYRICS, doc(190_000, true), null, null, 200_000)).rank)
    }

    @Test
    fun outlierIsSetAside() {
        fun c(first: Long, last: Long) = Rated(Candidate(SourceId.LRCLIB, LyricsDoc(listOf(LyricLine("a", first), LyricLine("b", last)))), Rank.VERIFIED_LINE)
        val a = c(10_000, 180_000)
        val b = c(10_500, 181_000)
        val odd = c(30_000, 150_000)
        val kept = Rating.dropOutliers(listOf(odd, a, b))
        assertEquals(listOf(a, b), kept)
    }
}

class OrderTest {
    @Test
    fun savedOrderIsUpdated() {
        val saved = listOf("lrclib", "kugou", "unknown", "lrclib", "betterlyrics")
        val order = SourceId.normalizeOrder(saved)
        assertEquals(SourceId.LRCLIB, order.first())
        assertEquals(SourceId.entries.size, order.size)
        assertEquals(listOf(SourceId.YT_SUBTITLES, SourceId.YT_MUSIC), order.takeLast(2))
        // BiniLyrics follows BetterLyrics in the default order, so it goes just before the first saved source after it
        assertTrue(order.indexOf(SourceId.BINI_LYRICS) > 0)
    }
}

class FinderTest {
    private class Fake(override val id: SourceId, val delayMs: Long, val answer: (SongQuery) -> SourceAnswer) : LyricsSource {
        var calls = 0

        override suspend fun fetch(song: SongQuery): SourceAnswer {
            calls++
            delay(delayMs)
            return answer(song)
        }
    }

    private val song = SongQuery("Song", listOf("Artist"), durationSec = 200, videoId = "abcdefghijk")

    private fun lines(words: Boolean) =
        LyricsDoc(
            listOf(
                LyricLine("one", 10_000, if (words) 11_000 else -1, if (words) listOf(Piece(0, 3, 10_000, 11_000)) else emptyList()),
                LyricLine("two", 190_000, if (words) 191_000 else -1, if (words) listOf(Piece(0, 3, 190_000, 191_000)) else emptyList()),
            ),
        )

    private fun found(id: SourceId, words: Boolean) = SourceAnswer.Found(listOf(Candidate(id, lines(words), "Song", "Artist", 200_000)))

    @Test
    fun wordTimedLowerDownBeatsLineTimed() =
        runBlocking {
            val sources =
                listOf(
                    Fake(SourceId.BETTER_LYRICS, 10) { found(SourceId.BETTER_LYRICS, false) },
                    Fake(SourceId.LRCLIB, 200) { found(SourceId.LRCLIB, true) },
                )
            val f = LyricsFinder(sources, CoroutineScope(SupervisorJob() + Dispatchers.Default))
            val r = f.find(song, FinderSettings(order = listOf(SourceId.BETTER_LYRICS, SourceId.LRCLIB), enabled = setOf(SourceId.BETTER_LYRICS, SourceId.LRCLIB)))
            val found = assertIs<FindResult.Found>(r)
            assertEquals(SourceId.LRCLIB, found.lyrics.source)
        }

    @Test
    fun verifiedWordAnswerStopsWaiting() =
        runBlocking {
            val slow = Fake(SourceId.KUGOU, 5_000) { found(SourceId.KUGOU, false) }
            val sources = listOf(Fake(SourceId.BETTER_LYRICS, 10) { found(SourceId.BETTER_LYRICS, true) }, slow)
            val f = LyricsFinder(sources, CoroutineScope(SupervisorJob() + Dispatchers.Default))
            val start = System.currentTimeMillis()
            val r = f.find(song, FinderSettings(order = listOf(SourceId.BETTER_LYRICS, SourceId.KUGOU), enabled = setOf(SourceId.BETTER_LYRICS, SourceId.KUGOU)))
            assertIs<FindResult.Found>(r)
            assertTrue(System.currentTimeMillis() - start < 2_000)
        }

    @Test
    fun lesserAnswerWaitsAtMostTwoAndAHalfSeconds() =
        runBlocking {
            val sources =
                listOf(
                    Fake(SourceId.BETTER_LYRICS, 6_000) { SourceAnswer.Nothing },
                    Fake(SourceId.LRCLIB, 10) { found(SourceId.LRCLIB, false) },
                )
            val f = LyricsFinder(sources, CoroutineScope(SupervisorJob() + Dispatchers.Default))
            val start = System.currentTimeMillis()
            val r = f.find(song, FinderSettings(order = listOf(SourceId.BETTER_LYRICS, SourceId.LRCLIB), enabled = setOf(SourceId.BETTER_LYRICS, SourceId.LRCLIB)))
            val took = System.currentTimeMillis() - start
            assertIs<FindResult.Found>(r)
            assertTrue(took in 2_300..4_000, "took $took ms")
        }

    @Test
    fun notFoundVersusNoConnection() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val settings = FinderSettings(order = listOf(SourceId.BETTER_LYRICS, SourceId.LRCLIB), enabled = setOf(SourceId.BETTER_LYRICS, SourceId.LRCLIB))
            val nothing = LyricsFinder(listOf(Fake(SourceId.BETTER_LYRICS, 1) { SourceAnswer.Nothing }, Fake(SourceId.LRCLIB, 1) { SourceAnswer.Unreachable("x") }), scope)
            assertIs<FindResult.NotFound>(nothing.find(song, settings))
            val offline = LyricsFinder(listOf(Fake(SourceId.BETTER_LYRICS, 1) { SourceAnswer.Unreachable("x") }, Fake(SourceId.LRCLIB, 1) { SourceAnswer.Unreachable("x") }), scope)
            assertEquals(FindResult.NoConnection, offline.find(song, settings))
        }

    @Test
    fun pickIsAskedFirstAndForgottenWhenEmpty() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val kugou = Fake(SourceId.KUGOU, 1) { SourceAnswer.Nothing }
            val lrclib = Fake(SourceId.LRCLIB, 1) { found(SourceId.LRCLIB, false) }
            val f = LyricsFinder(listOf(kugou, lrclib), scope)
            val r = f.find(song, FinderSettings(order = listOf(SourceId.KUGOU, SourceId.LRCLIB), enabled = setOf(SourceId.KUGOU, SourceId.LRCLIB)), pick = SourceId.KUGOU)
            assertIs<FindResult.Found>(r)
            assertEquals(1, kugou.calls) // the race reused the pick's answer
        }

    @Test
    fun sameSongSharesOneLookup() =
        runBlocking {
            val src = Fake(SourceId.LRCLIB, 300) { found(SourceId.LRCLIB, false) }
            val f = LyricsFinder(listOf(src), CoroutineScope(SupervisorJob() + Dispatchers.Default))
            val settings = FinderSettings(order = listOf(SourceId.LRCLIB), enabled = setOf(SourceId.LRCLIB))
            val a = async { f.find(song, settings) }
            val b = async { f.find(song, settings) }
            assertIs<FindResult.Found>(a.await())
            assertIs<FindResult.Found>(b.await())
            assertEquals(1, src.calls)
        }

    @Test
    fun lastLineSweepUsesTheNaturalLength() {
        // the last line-timed line sweeps over min(4 s, max(1.6 s, 95 ms x chars)): 10 chars -> 1.6 s, 60 chars -> 4 s
        val short = LyricsTimeline(LrcFormat.parse("[00:01.00]first\n[00:05.00]0123456789"))
        assertEquals(5000L + 1600L, short.sweepEnd[1])
        val long = LyricsTimeline(LrcFormat.parse("[00:01.00]first\n[00:05.00]" + "x".repeat(60)))
        assertEquals(5000L + 4000L, long.sweepEnd[1])
    }

    @Test
    fun timelineSweep() {
        val doc = LrcFormat.parse("[00:01.00]<00:01.00>ab <00:02.00>cd<00:03.00>\n[00:05.00]next line")
        val t = LyricsTimeline(doc)
        assertEquals(0f, t.filledChars(0, 900))
        assertEquals(1f, t.filledChars(0, 1500), 0.01f)
        assertEquals(2f, t.filledChars(0, 1999), 0.05f)
        assertEquals(5f, t.filledChars(0, 3100))
        assertEquals(0, t.singleLineAt(1000))
        assertEquals(-1, t.singleLineAt(4000))
        assertEquals(1, t.singleLineAt(4900))
        assertTrue(t.isActive(0, 2500))
        assertFalse(t.isActive(0, 3100))
    }
}
