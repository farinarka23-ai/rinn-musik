package com.auvalys.engine.recognition

import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The test vectors of docs/similarity/recognition-format-spec.md (section 9) and checks of the building blocks. */
class SignatureFormatTest {
    /** Bytes from a hex dump; a token of four hex digits at the start of a line is an offset and is skipped. */
    private fun hex(dump: String): ByteArray =
        dump.lines()
            .flatMap { line -> line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.let { if (it.firstOrNull()?.length == 4) it.drop(1) else it } }
            .map { it.toInt(16).toByte() }
            .toByteArray()

    private fun crcOfBody(bytes: ByteArray): Long = CRC32().apply { update(bytes, 8, bytes.size - 8) }.value

    @Test
    fun encoderMatchesTheSpecVector() {
        val peaks =
            mapOf(
                SignatureBand.LOWER_MID to listOf(SignaturePeak(3, 12000, 6400), SignaturePeak(3, 11000, 7680), SignaturePeak(400, 9000, 5760)),
                SignatureBand.HIGH to listOf(SignaturePeak(10, 8000, 38400)),
            )
        val sig = AudioSignature(SAMPLE_RATE, 80_000, peaks)
        val expected =
            hex(
                """
                0000  80 25 fe ca 83 08 a5 f1 34 00 00 00 00 9c 11 94
                0010  00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 18
                0020  00 00 00 00 00 00 00 00 80 47 01 00 00 00 7c 00
                0030  00 00 00 40 34 00 00 00 41 00 03 60 14 00 00 00
                0040  03 e0 2e 00 19 00 f8 2a 00 1e ff 90 01 00 00 00
                0050  28 23 80 16 43 00 03 60 05 00 00 00 0a 40 1f 00
                0060  96 00 00 00
                """,
            )
        val bytes = sig.encode()
        assertEquals(100, expected.size)
        assertContentEquals(expected, bytes)
        assertEquals(0xF1A50883L, crcOfBody(bytes))
        assertEquals(
            "data:audio/vnd.shazam.sig;base64,gCX+yoMIpfE0AAAAAJwRlAAAAAAAAAAAAAAAAAAAABgAAAAAAAAAAIBHAQAAAHwAAAAAQDQAAABBAANgFAAAAAPgLgAZAPgqAB7/kAEAAAAoI4AWQwADYAUAAAAKQB8AlgAAAA==",
            sig.dataUri(),
        )
    }

    @Test
    fun encoderSortsPeaksByPassAndKeepsEqualPassesInOrder() {
        val ordered = listOf(SignaturePeak(3, 12000, 6400), SignaturePeak(3, 11000, 7680), SignaturePeak(400, 9000, 5760))
        val shuffled = listOf(ordered[2], ordered[0], ordered[1])
        val a = AudioSignature(SAMPLE_RATE, 80_000, mapOf(SignatureBand.LOWER_MID to ordered)).encode()
        val b = AudioSignature(SAMPLE_RATE, 80_000, mapOf(SignatureBand.LOWER_MID to shuffled)).encode()
        assertContentEquals(a, b)
    }

    @Test
    fun threeSecondsOfSilenceGiveTheSpecBytes() {
        val sig = SignatureGenerator.of(ShortArray(48_000))
        assertEquals(0, sig.peakCount)
        assertEquals(48_000, sig.sampleCount)
        val expected =
            hex(
                "80 25 fe ca 13 e0 39 52 08 00 00 00 00 9c 11 94 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 18 " +
                    "00 00 00 00 00 00 00 00 80 ca 00 00 00 00 7c 00 00 00 00 40 08 00 00 00",
            )
        assertEquals(56, expected.size)
        assertContentEquals(expected, sig.encode())
        assertEquals(0x5239E013L, crcOfBody(sig.encode()))
    }

    @Test
    fun emptySignatureGivesTheSpecBytes() {
        val sig = AudioSignature(SAMPLE_RATE, 0, emptyMap())
        val expected =
            hex(
                "80 25 fe ca aa 38 3f b9 08 00 00 00 00 9c 11 94 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 18 " +
                    "00 00 00 00 00 00 00 00 00 0f 00 00 00 00 7c 00 00 00 00 40 08 00 00 00",
            )
        assertContentEquals(expected, sig.encode())
        assertEquals(0xB93F38AAL, crcOfBody(sig.encode()))
        assertEquals(0L, sig.durationMs)
        // a generator that was given nothing gives the same
        assertContentEquals(expected, SignatureGenerator().result().encode())
    }

    @Test
    fun sampleRateCodeOfOtherRates() {
        fun word28(rate: Int) = AudioSignature(rate, 0, emptyMap()).encode().let { (it[31].toInt() and 0xFF) shl 24 }
        assertEquals(1 shl 27, word28(8_000))
        assertEquals(5 shl 27, word28(44_100))
        assertEquals(6 shl 27, word28(48_000))
    }

    @Test
    fun windowStartsAsTheSpecSaysAndIsSymmetric() {
        val n = SignatureGenerator.FFT_SIZE
        val first = (0 until 3).map { PowerSpectrum.windowAt(it, n) }
        val expected = listOf(2.3508e-6, 9.4032e-6, 2.1157e-5)
        for ((got, want) in first.zip(expected)) assertTrue(abs(got - want) / want < 1e-4, "window $got, expected $want")
        for (i in 0 until n) assertEquals(PowerSpectrum.windowAt(i, n), PowerSpectrum.windowAt(n - 1 - i, n), 1e-12)
    }

    @Test
    fun fftMatchesAPlainFourierSum() {
        val random = Random(7)
        for (size in listOf(4, 8, 64, 2048)) {
            val fft = RealFft(size)
            val input = DoubleArray(size) { random.nextDouble(-30000.0, 30000.0) }
            val re = DoubleArray(fft.binCount)
            val im = DoubleArray(fft.binCount)
            fft.transform(input, re, im)
            val bins = if (size > 64) listOf(0, 1, 2, 100, 511, 512, 1023, 1024) else (0..size / 2).toList()
            for (k in bins) {
                var sr = 0.0
                var si = 0.0
                for (t in 0 until size) {
                    val angle = 2 * PI * k * t / size
                    sr += input[t] * cos(angle)
                    si -= input[t] * sin(angle)
                }
                val tolerance = 1e-9 * size * 30000
                assertEquals(sr, re[k], tolerance, "size $size bin $k (real)")
                assertEquals(si, im[k], tolerance, "size $size bin $k (imaginary)")
            }
        }
    }

    @Test
    fun powerOfAToneLandsInItsBin() {
        val n = SignatureGenerator.FFT_SIZE
        val spectrum = PowerSpectrum(n)
        val out = DoubleArray(spectrum.binCount)
        // 64 cycles per frame: exactly bin 64
        val ring = ShortArray(n) { (10000 * sin(2 * PI * 64 * it / n)).toInt().toShort() }
        spectrum.compute(ring, 0, out)
        assertEquals(64, out.indices.maxBy { out[it] })
        val silence = DoubleArray(spectrum.binCount)
        spectrum.compute(ShortArray(n), 0, silence)
        assertTrue(silence.all { it == 1e-10 })
    }

    @Test
    fun bandLookupFollowsTheEdges() {
        assertNull(SignatureBand.of(249.9))
        assertEquals(SignatureBand.LOW, SignatureBand.of(250.0))
        assertEquals(SignatureBand.LOWER_MID, SignatureBand.of(520.0))
        assertEquals(SignatureBand.UPPER_MID, SignatureBand.of(1450.0))
        assertEquals(SignatureBand.HIGH, SignatureBand.of(3500.0))
        assertEquals(SignatureBand.HIGH, SignatureBand.of(5500.0))
        assertNull(SignatureBand.of(5500.1))
        assertEquals(781.25, SignaturePeak(0, 0, 6400).hz())
    }

    @Test
    fun feedingInPiecesGivesTheSameFingerprint() {
        val random = Random(3)
        val audio = ShortArray(5 * SAMPLE_RATE) { (8000 * sin(2 * PI * 700 * it / SAMPLE_RATE) * (1 + sin(it / 900.0)) + random.nextInt(-300, 300)).toInt().toShort() }
        val whole = SignatureGenerator.of(audio)
        val generator = SignatureGenerator()
        var at = 0
        while (at < audio.size) {
            val n = minOf(random.nextInt(1, 700), audio.size - at)
            generator.feed(audio, at, n)
            at += n
        }
        assertContentEquals(whole.encode(), generator.result().encode())
        assertTrue(whole.peakCount > 0)
    }

    @Test
    fun aShortLastGroupIsNotCounted() {
        val sig = SignatureGenerator.of(ShortArray(1000))
        assertEquals(7 * SignatureGenerator.HOP, sig.sampleCount)
        val generator = SignatureGenerator(maxSeconds = 1.0)
        generator.feed(ShortArray(SAMPLE_RATE + 500))
        assertTrue(generator.isFull)
        assertEquals(125 * SignatureGenerator.HOP, generator.result().sampleCount)
    }

    @Test
    fun peaksComeInPassOrderAndOnlyFromExaminedPasses() {
        val audio = ShortArray(4 * SAMPLE_RATE) { (9000 * sin(2 * PI * 1000 * it / SAMPLE_RATE) * sin(PI * it / 2400.0)).toInt().toShort() }
        val sig = SignatureGenerator.of(audio)
        val passes = sig.sampleCount / SignatureGenerator.HOP
        for (list in sig.peaks.values) {
            assertTrue(list.zipWithNext().all { (a, b) -> a.pass < b.pass || (a.pass == b.pass && a.bin <= b.bin) })
            assertTrue(list.all { it.pass in 0..passes - 46 })
        }
    }
}
