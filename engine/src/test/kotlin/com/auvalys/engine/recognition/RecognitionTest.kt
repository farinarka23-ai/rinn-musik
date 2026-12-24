package com.auvalys.engine.recognition

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecognitionTest {
    private val tones = listOf(400.0, 1000.0, 2500.0, 4500.0)

    /** Short tone bursts (Gaussian envelope), one every 300 ms, cycling through one tone per band. */
    private fun bursts(seconds: Double, rate: Int = SAMPLE_RATE): ShortArray {
        val n = (seconds * rate).toInt()
        val out = DoubleArray(n)
        var t0 = 0.15
        var i = 0
        while (t0 < seconds - 0.1) {
            val f = tones[i % tones.size]
            val center = (t0 * rate).toInt()
            val sigma = 0.012 * rate
            for (k in (center - 4 * sigma.toInt()).coerceAtLeast(0) until (center + 4 * sigma.toInt()).coerceAtMost(n)) {
                val env = exp(-0.5 * ((k - center) / sigma) * ((k - center) / sigma))
                out[k] += 9000.0 * env * sin(2 * PI * f * k / rate)
            }
            t0 += 0.3
            i++
        }
        return ShortArray(n) { out[it].toInt().toShort() }
    }

    @Test
    fun toneBurstsGivePeaksInTheirBands() {
        val sig = SignatureGenerator.of(bursts(6.0))
        println("peaks per band: " + sig.peaks.mapValues { it.value.size })
        assertTrue(sig.peakCount > 0)
        for ((band, tone) in SignatureBand.entries.zip(tones)) {
            val peaks = sig.peaks[band].orEmpty()
            assertTrue(peaks.isNotEmpty(), "no peak in $band")
            assertTrue(peaks.any { abs(it.hz() - tone) < 15 }, "no peak near $tone Hz in $band: ${peaks.map { it.hz() }.take(5)}")
        }
        val all = sig.peaks.values.flatten()
        // the strongest peak of every band is one of the tones (burst edges add a few weaker side peaks)
        for (band in SignatureBand.entries) {
            val top = sig.peaks[band].orEmpty().maxBy { it.magnitude }
            assertTrue(tones.any { abs(top.hz() - it) < 15 }, "strongest peak of $band at ${top.hz()} Hz")
        }
        // peaks are numbered by FFT pass and sit near the burst times (one pass = 8 ms)
        assertTrue(all.all { it.pass in 0..(6 * SAMPLE_RATE / 128) })
    }

    @Test
    fun silenceGivesNoPeaks() {
        val sig = SignatureGenerator.of(ShortArray(3 * SAMPLE_RATE))
        assertEquals(0, sig.peakCount)
        assertEquals(3 * SAMPLE_RATE, sig.sampleCount)
    }

    @Test
    fun stopsAtTheTimeLimit() {
        val sig = SignatureGenerator.of(bursts(14.0), maxSeconds = 12.0)
        assertEquals(12 * SAMPLE_RATE, sig.sampleCount)
        assertEquals(12_000, sig.durationMs)
    }

    @Test
    fun encoderWritesHeaderCrcAndBands() {
        val peaks =
            mapOf(
                SignatureBand.LOWER_MID to listOf(SignaturePeak(3, 12000, 64 * 100), SignaturePeak(3, 11000, 64 * 120), SignaturePeak(400, 9000, 64 * 90)),
                SignatureBand.HIGH to listOf(SignaturePeak(10, 8000, 64 * 600)),
            )
        val sig = AudioSignature(SAMPLE_RATE, 5 * SAMPLE_RATE, peaks)
        val bytes = sig.encode()
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0xCAFE2580.toInt(), b.getInt(0))
        val crc = CRC32().apply { update(bytes, 8, bytes.size - 8) }.value.toInt()
        assertEquals(crc, b.getInt(4))
        assertEquals(bytes.size - 48, b.getInt(8))
        assertEquals(0x94119C00.toInt(), b.getInt(12))
        assertEquals(3 shl 27, b.getInt(28))
        assertEquals((5 * SAMPLE_RATE + SAMPLE_RATE * 0.24).toInt(), b.getInt(40))
        assertEquals((15 shl 19) + 0x40000, b.getInt(44))
        assertEquals(0x40000000, b.getInt(48))
        assertEquals(bytes.size - 48, b.getInt(52))
        assertEquals(0, bytes.size % 4)

        // read the bands back
        val decoded = HashMap<Int, MutableList<SignaturePeak>>()
        var pos = 56
        while (pos < bytes.size) {
            val tag = b.getInt(pos)
            val len = b.getInt(pos + 4)
            val band = tag - 0x60030040
            var p = pos + 8
            val end = p + len
            var pass = 0
            while (p < end) {
                var delta = bytes[p].toInt() and 0xFF
                if (delta == 0xFF) {
                    pass = b.getInt(p + 1)
                    p += 5
                    delta = bytes[p].toInt() and 0xFF
                }
                p++
                pass += delta
                val mag = b.getShort(p).toInt() and 0xFFFF
                val bin = b.getShort(p + 2).toInt() and 0xFFFF
                p += 4
                decoded.getOrPut(band) { ArrayList() } += SignaturePeak(pass, mag, bin)
            }
            pos = end + (4 - len % 4) % 4
        }
        assertEquals(peaks[SignatureBand.LOWER_MID], decoded[1])
        assertEquals(peaks[SignatureBand.HIGH], decoded[3])
        assertTrue(sig.dataUri().startsWith("data:audio/vnd.shazam.sig;base64,"))
    }

    @Test
    fun resamplerKeepsLowTonesAndRemovesHighOnes() {
        val rate = 44_100
        fun tone(f: Double) = ShortArray(rate) { (10000 * sin(2 * PI * f * it / rate)).toInt().toShort() }
        val r = Resampler(rate, SAMPLE_RATE)
        val low = r.process(tone(1000.0))
        assertEquals(16_000, low.size)
        fun rms(s: ShortArray) = sqrt(s.drop(200).dropLast(200).sumOf { it.toDouble() * it } / (s.size - 400))
        val lowRms = rms(low)
        assertTrue(abs(lowRms - 10000 / sqrt(2.0)) < 300, "1 kHz rms $lowRms")
        // 1 kHz at 16 kHz: 16 samples per period, so a sample 16 later is nearly the same
        assertTrue((1000 until 2000).all { abs(low[it] - low[it + 16]) < 400 })
        val high = r.process(tone(12_000.0))
        assertTrue(rms(high) < 100, "12 kHz leaked: ${rms(high)}")
    }

    @Test
    fun parsesAnAnswer() {
        val answer =
            """
            {"matches":[{"id":"1"}],"track":{"key":"1","title":"Hati-Hati di Jalan","subtitle":"Tulus",
             "images":{"coverart":"https://example.org/400.jpg","coverarthq":"https://example.org/800.jpg"},
             "genres":{"primary":"Pop"},"isrc":"IDA012200001","url":"https://www.shazam.com/track/1/hati",
             "hub":{"options":[{"actions":[{"type":"applemusicopen","uri":"https://music.apple.com/id/album/x?i=1"}]}],
                    "providers":[{"type":"SPOTIFY","actions":[{"uri":"spotify:search:Hati-Hati%20di%20Jalan%20Tulus"}]}]},
             "sections":[{"type":"SONG","metadata":[{"title":"Album","text":"Manusia"},{"title":"Label","text":"Tulus Company"},{"title":"Released","text":"2022"}]},
                         {"type":"LYRICS","text":["satu","dua"]},
                         {"type":"VIDEO","youtubeurl":{"actions":[{"uri":"https://youtu.be/abcdefghijk?autoplay=1"}]}}]}}
            """.trimIndent()
        val song = assertNotNull(ShazamClient.parseAnswer(Json.parseToJsonElement(answer)))
        assertEquals("Hati-Hati di Jalan", song.title)
        assertEquals("Tulus", song.artist)
        assertEquals("Manusia", song.album)
        assertEquals("Tulus Company", song.recordLabel)
        assertEquals("2022", song.released)
        assertEquals("Pop", song.genreName)
        assertEquals("https://example.org/800.jpg", song.artworkLargeUrl)
        assertEquals("https://music.apple.com/id/album/x?i=1", song.appleLink)
        assertEquals("spotify:search:Hati-Hati%20di%20Jalan%20Tulus", song.spotifyLink)
        assertEquals("abcdefghijk", song.matchedVideoId)
        assertEquals(listOf("satu", "dua"), song.lyrics)
        assertNull(ShazamClient.parseAnswer(Json.parseToJsonElement("""{"matches":[],"tagid":"x"}""")))
    }

    /** A real answer of the service (saved on 24 Nov 2026 from [liveRecognisesMusicFromAFile]). */
    @Test
    fun parsesARealAnswer() {
        val text = assertNotNull(javaClass.getResource("/recognition/shazam-match.json")).readText()
        val song = assertNotNull(ShazamClient.parseAnswer(Json.parseToJsonElement(text)))
        assertEquals("Monkeys Spinning Monkeys", song.title)
        assertEquals("Kevin MacLeod & Kevin", song.artist)
        assertEquals("Monkeys Spinning Monkeys - Single", song.album)
        assertEquals("Soundtrack", song.genreName)
        assertEquals("2019", song.released)
        assertEquals("Kevin MacLeod", song.recordLabel)
        assertEquals("USUAN1400011", song.isrcCode)
        assertEquals("https://www.shazam.com/track/218585963/monkeys-spinning-monkeys", song.shazamLink)
        assertEquals("https://music.apple.com/us/album/monkeys-spinning-monkeys/1667933650?i=1667934060", song.appleLink)
        assertEquals("spotify:search:Monkeys%20Spinning%20Monkeys%20Kevin%20MacLeod", song.spotifyLink)
        assertTrue(song.artworkUrl!!.endsWith("/400x400cc.jpg"))
        assertTrue(song.artworkLargeUrl!!.endsWith("/800x800cc.jpg"))
    }

    /** Sends a fingerprint of tone bursts to the real service: it must be accepted (answered, no match). */
    @Test
    fun liveServiceAcceptsTheFingerprint() =
        runBlocking {
            assumeTrue(System.getProperty("auvalys.live") == "true")
            val outcome = ShazamClient(OkHttpClient()).recognize(SignatureGenerator.of(bursts(8.0)))
            println("tone bursts: $outcome")
            assertEquals(RecognitionOutcome.NoMatch, outcome)
        }

    /**
     * Recognises real music when AUVALYS_RECOGNITION_PCM names a raw 16 kHz mono 16-bit little-endian file (kept outside
     * the repository). Runs only with `-Plive=true`.
     */
    @Test
    fun liveRecognisesMusicFromAFile() =
        runBlocking {
            assumeTrue(System.getProperty("auvalys.live") == "true")
            val path = System.getenv("AUVALYS_RECOGNITION_PCM")
            assumeTrue(path != null && File(path).isFile)
            val bytes = File(path!!).readBytes()
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val samples = ShortArray(bytes.size / 2) { bb.getShort(it * 2) }
            val sig = SignatureGenerator.of(samples)
            println("file fingerprint: ${sig.peakCount} peaks, ${sig.durationMs} ms")
            val save = System.getenv("AUVALYS_RECOGNITION_SAVE")
            val outcome = ShazamClient(OkHttpClient(), onAnswer = { body -> save?.let { File(it).writeText(body) } }).recognize(sig)
            println("file: $outcome")
            assertTrue(outcome is RecognitionOutcome.Match)
        }
}
