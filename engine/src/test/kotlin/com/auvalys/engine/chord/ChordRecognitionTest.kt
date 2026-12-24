package com.auvalys.engine.chord

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Recognition of synthetic songs: per frame, per chord and the timing of the changes. */
class ChordRecognitionTest {
    private fun c(root: Int, q: Quality = Quality.MAJ, bass: Int = -1) = Chord(root, q, bass)

    private fun analyse(song: Synth.Song): ChordAnalysis {
        val a = ChordAnalyzer(song.rate)
        // fed in decoder-sized pieces
        var off = 0
        val piece = FloatArray(4096)
        while (off < song.pcm.size) {
            val n = minOf(piece.size, song.pcm.size - off)
            System.arraycopy(song.pcm, off, piece, 0, n)
            a.push(piece, n)
            off += n
        }
        return a.finish()
    }

    private fun chordAt(segs: List<ChordSegment>, ms: Long): Chord? = segs.firstOrNull { ms >= it.startMs && ms < it.endMs }?.chord

    private fun same(a: Chord?, b: Chord?, strict: Boolean): Boolean {
        if (a == null || b == null) return a == b
        if (strict) return a.root == b.root && a.quality == b.quality
        return a.root == b.root && a.quality.simple == b.quality.simple
    }

    /** Share of time (every 50 ms, 150 ms around each true change left out) where the labels agree. */
    private fun frameScore(result: ChordAnalysis, truth: List<ChordSegment>, strict: Boolean = true): Double {
        var ok = 0
        var all = 0
        val changes = truth.map { it.startMs }
        var t = truth.first().startMs
        val end = truth.last().endMs
        while (t < end) {
            if (changes.none { abs(it - t) < 150 }) {
                all++
                if (same(chordAt(result.segments, t), chordAt(truth, t), strict)) ok++
            }
            t += 50
        }
        return ok.toDouble() / all
    }

    /** Share of true chords whose middle has the right label. */
    private fun segmentScore(result: ChordAnalysis, truth: List<ChordSegment>, strict: Boolean = true): Double =
        truth.count { same(chordAt(result.segments, (it.startMs + it.endMs) / 2), it.chord, strict) }.toDouble() / truth.size

    /** Share of true changes that have a detected change within [tolMs]. */
    private fun changeScore(result: ChordAnalysis, truth: List<ChordSegment>, tolMs: Long = 250): Double {
        val found = result.segments.drop(1).map { it.startMs }
        // a chord followed by the same chord is no change
        val wanted = truth.drop(1).filterIndexed { i, t -> truth[i].chord != t.chord }.map { it.startMs }
        return wanted.count { w -> found.any { abs(it - w) <= tolMs } }.toDouble() / wanted.size
    }

    private fun report(name: String, a: ChordAnalysis, truth: List<ChordSegment>) {
        val names = a.segments.take(14).joinToString(" ") { s -> (s.chord?.let { Music.chordName(it, a.keyAt(s.startMs)) } ?: "N") + "@" + s.startMs / 100 / 10.0 }
        println(
            "chord-test $name: frames %.3f (triads %.3f) chords %.3f changes %.3f key %s tuning %d bpm %.1f | %s".format(
                frameScore(a, truth),
                frameScore(a, truth, strict = false),
                segmentScore(a, truth),
                changeScore(a, truth),
                a.key?.let { Music.keyName(it) },
                a.tuningCents,
                a.bpm,
                names,
            ),
        )
    }

    private fun repeat(times: Int, vararg prog: Pair<Chord, Int>) = (0 until times).flatMap { prog.toList() }

    @Test
    fun popProgressionInC() {
        val song = Synth.render(repeat(4, c(0) to 4, c(7) to 4, c(9, Quality.MIN) to 4, c(5) to 4), bpm = 120.0, detuneCents = 22.0)
        val a = analyse(song)
        report("C-G-Am-F", a, song.truth)
        assertTrue(frameScore(a, song.truth) >= 0.9, "frames")
        assertTrue(segmentScore(a, song.truth) >= 0.95, "chords")
        assertTrue(changeScore(a, song.truth) >= 0.9, "changes")
        assertEquals(Key(0, false), a.key)
        assertTrue(abs(a.tuningCents - 22) <= 6, "tuning ${a.tuningCents}")
        assertTrue(abs(a.bpm - 120) < 4, "tempo ${a.bpm}")
    }

    @Test
    fun twoFiveOneWithSevenths() {
        val song = Synth.render(repeat(4, c(0, Quality.MIN7) to 4, c(5, Quality.DOM7) to 4, c(10, Quality.MAJ7) to 8), bpm = 100.0, detuneCents = -15.0)
        val a = analyse(song)
        report("Cm7-F7-Bbmaj7", a, song.truth)
        assertTrue(segmentScore(a, song.truth, strict = false) >= 0.95, "roots and triads")
        // m7 and 7 are found; a maj7 is often read as its major triad (its seventh hides among the triad's harmonics)
        val m7 = song.truth.filter { it.chord!!.quality == Quality.MIN7 || it.chord!!.quality == Quality.DOM7 }
        assertTrue(m7.all { chordAt(a.segments, (it.startMs + it.endMs) / 2) == it.chord }, "m7 and 7")
        assertEquals(Key(10, false), a.key)
    }

    @Test
    fun minorKey() {
        val song = Synth.render(repeat(4, c(9, Quality.MIN) to 4, c(2, Quality.MIN) to 4, c(4) to 4, c(9, Quality.MIN) to 4), bpm = 90.0, detuneCents = 8.0)
        val a = analyse(song)
        report("Am-Dm-E-Am", a, song.truth)
        assertTrue(frameScore(a, song.truth) >= 0.9, "frames")
        assertTrue(segmentScore(a, song.truth) >= 0.95, "chords")
        assertEquals(Key(9, true), a.key)
    }

    @Test
    fun melodyOverEmCGD() {
        val song = Synth.render(repeat(4, c(4, Quality.MIN) to 4, c(0) to 4, c(7) to 4, c(2) to 4), bpm = 110.0, melody = true, detuneCents = -30.0, noise = 0.01)
        val a = analyse(song)
        report("Em-C-G-D melody", a, song.truth)
        assertTrue(frameScore(a, song.truth) >= 0.85, "frames")
        assertTrue(segmentScore(a, song.truth) >= 0.9, "chords")
        assertTrue(changeScore(a, song.truth) >= 0.85, "changes")
    }

    @Test
    fun slashBass() {
        val song = Synth.render(repeat(3, c(0) to 4, c(7, bass = 11) to 4, c(9, Quality.MIN) to 4, c(5) to 4), bpm = 100.0)
        val a = analyse(song)
        report("C-G/B-Am-F", a, song.truth)
        assertTrue(segmentScore(a, song.truth) >= 0.95, "chords")
        val gb = song.truth.filter { it.chord?.bass == 11 }
        val withBass = gb.count { t -> chordAt(a.segments, (t.startMs + t.endMs) / 2)?.bass == 11 }
        assertTrue(withBass >= gb.size - 1, "G/B found $withBass of ${gb.size}")
        // a plain chord never gets a bass of its own
        val plain = song.truth.filter { it.chord?.bass == -1 }
        assertTrue(plain.all { t -> chordAt(a.segments, (t.startMs + t.endMs) / 2)?.bass == -1 }, "no false slash")
    }

    @Test
    fun silenceBeforeTheMusic() {
        val song = Synth.render(repeat(2, c(2) to 4, c(9) to 4, c(11, Quality.MIN) to 4, c(7) to 4), bpm = 96.0, leadSilence = 3.0, noise = 0.0005)
        val a = analyse(song)
        report("silence then D-A-Bm-G", a, song.truth)
        assertNull(a.segments.first().chord, "no chord in the silence")
        val firstChord = a.segments.first { it.chord != null }
        assertTrue(abs(firstChord.startMs - 3000) <= 350, "music starts at ${firstChord.startMs}")
        assertTrue(segmentScore(a, song.truth.drop(1)) >= 0.95, "chords")
    }

    @Test
    fun keyChangeIsFollowed() {
        val song =
            Synth.render(
                repeat(4, c(0) to 4, c(7) to 4, c(9, Quality.MIN) to 4, c(5) to 4) + repeat(4, c(1) to 4, c(8) to 4, c(10, Quality.MIN) to 4, c(6) to 4),
                bpm = 120.0,
            )
        val a = analyse(song)
        report("C then Db", a, song.truth)
        assertTrue(segmentScore(a, song.truth) >= 0.95, "chords")
        assertNotNull(a.keySpans.firstOrNull { it.second == Key(1, false) && it.first > 25_000 }, "key change to Db: ${a.keySpans}")
        // chords after the change are written with flats
        val late = a.segments.filter { it.startMs > 40_000 && it.chord != null }.map { Music.chordName(it.chord!!, a.keyAt(it.startMs)) }.toSet()
        assertTrue(late.containsAll(listOf("Db", "Ab", "Bbm", "Gb")), "$late")
    }

    @Test
    fun noBeatStillGivesChords() {
        // a slow pad without drums, half notes at 60 BPM
        val song = Synth.render(repeat(3, c(5) to 4, c(0) to 4, c(2, Quality.MIN) to 4, c(10) to 4), bpm = 60.0, drums = false)
        val a = analyse(song)
        report("pad F-C-Dm-Bb", a, song.truth)
        assertTrue(segmentScore(a, song.truth) >= 0.9, "chords")
        assertTrue(changeScore(a, song.truth, tolMs = 400) >= 0.8, "changes")
    }

    @Test
    fun fourMinuteSongIsFast() {
        val prog = repeat(30, c(7) to 4, c(2) to 4, c(4, Quality.MIN) to 4, c(0) to 4)
        val song = Synth.render(prog, bpm = 120.0, rate = 44100, drums = true)
        val t0 = System.nanoTime()
        val a = analyse(song)
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("chord-test 4 min song (${song.pcm.size / 44100} s at 44.1 kHz) analysed in $ms ms")
        report("G-D-Em-C 4 min", a, song.truth)
        assertTrue(segmentScore(a, song.truth) >= 0.95, "chords")
        assertTrue(ms < 20_000, "took $ms ms")
    }
}
