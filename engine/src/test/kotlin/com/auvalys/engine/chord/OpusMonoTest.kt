package com.auvalys.engine.chord

import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusEncoder
import io.github.jaredmdobson.concentus.OpusSignal
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The in-process Opus path: packets decoded straight to 12 kHz mono still give the right chords, fast. */
class OpusMonoTest {
    /** A synthetic song encoded as 48 kHz stereo Opus packets of 20 ms at 160 kbps, like YouTube's music streams. */
    private fun opusSong(prog: List<Pair<Chord, Int>>, bpm: Double): Pair<List<ByteArray>, Synth.Song> {
        val song = Synth.render(prog, bpm = bpm, rate = 48000, drums = true)
        val enc = OpusEncoder(48000, 2, OpusApplication.OPUS_APPLICATION_AUDIO)
        enc.setBitrate(160_000)
        enc.setSignalType(OpusSignal.OPUS_SIGNAL_MUSIC)
        val frame = 960
        val pcm = ShortArray(frame * 2)
        val out = ByteArray(1500)
        val packets = ArrayList<ByteArray>()
        var i = 0
        while (i + frame <= song.pcm.size) {
            for (k in 0 until frame) {
                val v = (song.pcm[i + k] * 12000f).toInt().coerceIn(-32768, 32767).toShort()
                pcm[2 * k] = v
                pcm[2 * k + 1] = v
            }
            packets += out.copyOf(enc.encode(pcm, 0, frame, out, 0, out.size))
            i += frame
        }
        return packets to song
    }

    @Test
    fun decodedOpusGivesTheChords() {
        val prog = (0 until 4).flatMap { listOf(Chord(0, Quality.MAJ) to 4, Chord(7, Quality.MAJ) to 4, Chord(9, Quality.MIN) to 4, Chord(5, Quality.MAJ) to 4) }
        val (packets, song) = opusSong(prog, 120.0)
        val dec = OpusMono(12_000)
        val buf = FloatArray(dec.maxSamples)
        val analyzer = ChordAnalyzer(12_000)
        val t0 = System.nanoTime()
        var samples = 0
        var decoding = 0L
        for (p in packets) {
            val d0 = System.nanoTime()
            val n = dec.decode(p, p.size, buf)
            decoding += System.nanoTime() - d0
            assertEquals(240, n, "20 ms at 12 kHz")
            samples += n
            analyzer.push(buf, n)
        }
        val a = analyzer.finish()
        println("opus-test ${packets.size} packets (${packets.size / 50} s) decoded in ${decoding / 1_000_000} ms, decoded and analysed in ${(System.nanoTime() - t0) / 1_000_000} ms")
        assertEquals(Key(0, false), a.key)
        val hits = song.truth.count { t -> a.segments.firstOrNull { (t.startMs + t.endMs) / 2 in it.startMs until it.endMs }?.chord == t.chord }
        assertTrue(hits >= song.truth.size - 1, "chords $hits of ${song.truth.size}")
        assertTrue(abs(samples / 12_000.0 - packets.size * 0.02) < 0.05)
    }

    @Test
    fun piecesDecodedApartJoinLikeOneStream() {
        // the app decodes 10 s pieces on several threads, each with a fresh decoder that starts 0.4 s early
        val prog = (0 until 4).flatMap { listOf(Chord(2, Quality.MAJ) to 4, Chord(7, Quality.MAJ) to 4, Chord(11, Quality.MIN) to 4, Chord(9, Quality.MAJ) to 4) }
        val (packets, _) = opusSong(prog, 112.0)
        val whole = FloatArray(packets.size * 240)
        OpusMono(12_000).let { d ->
            val buf = FloatArray(d.maxSamples)
            packets.forEachIndexed { i, p -> d.decode(p, p.size, buf).also { n -> buf.copyInto(whole, i * 240, 0, n) } }
        }
        val piece = 500 // packets of 20 ms: 10 s
        val settle = 20 // 0.4 s
        val joined = FloatArray(whole.size)
        for (start in packets.indices step piece) {
            val d = OpusMono(12_000)
            val buf = FloatArray(d.maxSamples)
            for (i in (start - settle).coerceAtLeast(0) until minOf(start + piece, packets.size)) {
                val n = d.decode(packets[i], packets[i].size, buf)
                if (i >= start) buf.copyInto(joined, i * 240, 0, n)
            }
        }
        var err = 0.0
        var sig = 0.0
        for (k in whole.indices) {
            err += (whole[k] - joined[k]).toDouble().let { it * it }
            sig += whole[k].toDouble().let { it * it }
        }
        assertTrue(sig > 0)
        assertTrue(err / sig < 1e-4, "pieces differ from one stream: ${err / sig}")
        val a = ChordAnalyzer(12_000).also { it.push(whole) }.finish()
        val b = ChordAnalyzer(12_000).also { it.push(joined) }.finish()
        assertEquals(a.key, b.key)
        assertEquals(a.segments.map { it.chord }, b.segments.map { it.chord })
    }

    @Test
    fun opusHeadDecidesWhatIsDecodedHere() {
        fun head(channels: Int, family: Int) = ByteArray(19).also {
            "OpusHead".toByteArray(Charsets.US_ASCII).copyInto(it)
            it[8] = 1
            it[9] = channels.toByte()
            it[18] = family.toByte()
        }
        assertTrue(OpusMono.supports(head(2, 0)))
        assertTrue(OpusMono.supports(head(1, 0)))
        assertFalse(OpusMono.supports(head(6, 1)), "surround goes to the platform decoder")
        assertFalse(OpusMono.supports(null))
        assertFalse(OpusMono.supports(ByteArray(19)))
    }

    @Test
    fun aPartOfTheSongKeepsItsPlaceInTime() {
        // the quick look analyses 16 s from 30 s on: its chords come out at song time, marked provisional
        val prog = (0 until 2).flatMap { listOf(Chord(2, Quality.MAJ) to 4, Chord(9, Quality.MAJ) to 4) }
        val song = Synth.render(prog, bpm = 120.0)
        val a = ChordAnalyzer(song.rate, startMs = 30_000).also { it.push(song.pcm) }.finish(provisional = true)
        assertEquals(ChordAnalysis.PROVISIONAL, a.version)
        assertTrue(a.segments.first().startMs >= 30_000)
        assertTrue(a.segments.last().endMs <= 30_000 + song.pcm.size * 1000L / song.rate + 1)
        val d = a.segments.first { it.chord == Chord(2, Quality.MAJ) }
        assertTrue(d.startMs < 31_000, "D starts at the start of the part: ${d.startMs}")
        assertTrue(a.keySpans.all { it.first >= 30_000 })
        // a whole-song result is not provisional
        assertEquals(ChordAnalysis.VERSION, ChordAnalyzer(song.rate).also { it.push(song.pcm) }.finish().version)
    }
}
