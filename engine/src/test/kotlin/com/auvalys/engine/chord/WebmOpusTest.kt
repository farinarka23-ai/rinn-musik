package com.auvalys.engine.chord

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The own WebM reader: finds every Opus packet with its time, and refuses what it does not handle. */
class WebmOpusTest {
    private fun idBytes(id: Long): ByteArray {
        val n = (64 - java.lang.Long.numberOfLeadingZeros(id) + 7) / 8
        return ByteArray(n) { k -> (id shr (8 * (n - 1 - k))).toByte() }
    }

    /** A size of [len] bytes (or the shortest), or the "unknown" size. */
    private fun sizeBytes(v: Long, len: Int = 0, unknown: Boolean = false): ByteArray {
        if (unknown) return byteArrayOf(0x01, -1, -1, -1, -1, -1, -1, -1)
        var n = if (len > 0) len else 1
        while (len == 0 && v >= (1L shl (7 * n)) - 1) n++
        val marked = v or (1L shl (7 * n))
        return ByteArray(n) { k -> (marked shr (8 * (n - 1 - k))).toByte() }
    }

    private fun uint(v: Long): ByteArray {
        var n = 1
        while (n < 8 && v >= (1L shl (8 * n))) n++
        return ByteArray(n) { k -> (v shr (8 * (n - 1 - k))).toByte() }
    }

    private fun el(id: Long, body: ByteArray, sizeLen: Int = 0, unknown: Boolean = false): ByteArray = idBytes(id) + sizeBytes(body.size.toLong(), sizeLen, unknown) + body

    private fun els(vararg parts: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> parts.forEach { o.write(it) } }.toByteArray()

    private val head = ByteArray(19).also {
        "OpusHead".toByteArray(Charsets.US_ASCII).copyInto(it)
        it[8] = 1
        it[9] = 2
        it[18] = 0
    }

    private class Packet(val time: Long, val bytes: ByteArray)

    /**
     * A WebM file like YouTube's: header, segment with seek head, info, an Opus track and a video track, a void, clusters
     * of 5 s (blocks of both tracks, some in block groups), cues at the end. [lace] sets the lacing flag on one block.
     */
    private fun file(packets: List<Packet>, lace: Boolean = false, unknownCluster: Boolean = false, docType: String = "webm"): ByteArray {
        val ebml = el(0x1A45DFA3, els(el(0x4286, uint(1)), el(0x4282, docType.toByteArray()), el(0x4287, uint(4))))
        val info = el(0x1549A966, els(el(0x2AD7B1, uint(1_000_000)), el(0x4489, java.lang.Double.doubleToLongBits(packets.size * 20.0).let { bits -> ByteArray(8) { k -> (bits shr (8 * (7 - k))).toByte() } })))
        val opus = el(0xAE, els(el(0xD7, uint(1)), el(0x83, uint(2)), el(0x86, "A_OPUS".toByteArray()), el(0x63A2, head), el(0x56AA, uint(6_500_000))))
        val video = el(0xAE, els(el(0xD7, uint(2)), el(0x83, uint(1)), el(0x86, "V_VP9".toByteArray())))
        val tracks = el(0x1654AE6B, els(video, opus))
        val clusters = ByteArrayOutputStream()
        packets.chunked(250).forEachIndexed { c, group ->
            val base = c * 5000L
            val body = ByteArrayOutputStream()
            body.write(el(0xE7, uint(base)))
            group.forEachIndexed { k, p ->
                val rel = (p.time / 1000 - base).toInt()
                val flags = if (lace && c == 1 && k == 3) 0x82 else 0x80
                val block = byteArrayOf(0x81.toByte(), (rel shr 8).toByte(), rel.toByte(), flags.toByte()) + p.bytes
                if (k % 7 == 3) body.write(el(0xA0, el(0xA1, block))) else body.write(el(0xA3, block, sizeLen = if (k % 2 == 0) 2 else 0))
                if (k % 50 == 0) body.write(el(0xA3, byteArrayOf(0x82.toByte(), 0, 0, 0x80.toByte(), 9, 9, 9)))
            }
            clusters.write(el(0x1F43B675, body.toByteArray(), sizeLen = 8, unknown = unknownCluster))
        }
        val cues = el(0x1C53BB6B, el(0xBB, els(el(0xB3, uint(0)), el(0xB7, els(el(0xF7, uint(1)), el(0xF1, uint(0)))))))
        val segment = els(el(0x114D9B74, ByteArray(12)), info, tracks, el(0xEC, ByteArray(30)), clusters.toByteArray(), cues)
        return ebml + el(0x18538067, segment, sizeLen = 8)
    }

    private fun packets(count: Int) = List(count) { i -> Packet(i * 20_000L, ByteArray(40 + i % 300) { k -> (i * 31 + k).toByte() }) }

    private fun read(bytes: ByteArray) =
        WebmOpus.read(bytes.size.toLong()) { p, b, o, l ->
            val n = minOf(l.toLong(), bytes.size - p).toInt()
            bytes.copyInto(b, o, p.toInt(), p.toInt() + n)
            n
        }

    @Test
    fun everyOpusPacketWithItsTime() {
        val ps = packets(1234)
        val bytes = file(ps)
        val w = assertNotNull(read(bytes))
        assertContentEquals(head, w.head)
        assertEquals(1234 * 20_000L, w.durationUs)
        assertEquals(ps.size, w.count)
        for (i in ps.indices) {
            assertEquals(ps[i].time, w.timeUs(i), "time of packet $i")
            assertContentEquals(ps[i].bytes, bytes.copyOfRange(w.offset(i).toInt(), w.offset(i).toInt() + w.size(i)), "bytes of packet $i")
        }
        assertEquals(0, w.indexAt(0))
        assertEquals(0, w.indexAt(-5))
        assertEquals(500, w.indexAt(10_000_000))
        assertEquals(500, w.indexAt(10_019_999))
        assertEquals(ps.size - 1, w.indexAt(Long.MAX_VALUE))
    }

    @Test
    fun whatItDoesNotHandleGoesToTheSystemExtractor() {
        val ps = packets(600)
        assertNull(read(file(ps, lace = true)), "laced blocks")
        assertNull(read(file(ps, unknownCluster = true)), "clusters of unknown size")
        assertNull(read(file(ps, docType = "mkv-ish")), "not WebM")
        assertNotNull(read(file(ps, docType = "matroska")))
        assertNull(read("ID3\u0004 not a webm file".toByteArray()))
        assertNull(read(ByteArray(0)))
        // a file cut short is left to the system extractor too
        val whole = file(ps)
        assertNull(read(whole.copyOf(whole.size / 2)))
    }

    @Test
    fun theStartOfASongStillLoading() {
        val ps = packets(1500)
        val whole = file(ps)
        val have = whole.size * 2 / 5
        val w = assertNotNull(WebmOpus.read(have.toLong(), partial = true) { p, b, o, l -> val n = minOf(l, have - p.toInt()); whole.copyInto(b, o, p.toInt(), p.toInt() + n); n })
        // every packet found ends within the bytes there, and they are the first ones of the song
        assertTrue(w.count in 400 until 1500, "found ${w.count}")
        assertTrue(w.offset(w.count - 1) + w.size(w.count - 1) <= have)
        for (i in 0 until w.count) assertEquals(ps[i].time, w.timeUs(i))
        assertEquals(1500 * 20_000L, w.durationUs, "the length comes from the start of the file")
    }
}
