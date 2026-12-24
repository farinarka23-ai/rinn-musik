package com.auvalys.engine.chord

import java.io.EOFException
import java.io.IOException

/**
 * Reads where the packets of the Opus track of a WebM (Matroska) file are, with our own reading of the container
 * (EBML, RFC 8794; Matroska, RFC 9559), so the chord analysis needs no system extractor. Only what Opus in WebM needs:
 * blocks without lacing and without content encoding; anything else gives null and the platform extractor reads it.
 * Packet times are in microseconds.
 */
class WebmOpus private constructor(
    /** The track's CodecPrivate: the OpusHead. */
    val head: ByteArray,
    /** Length from the file's Info (0 when it has none). */
    val durationUs: Long,
    private val offsets: LongArray,
    private val sizes: IntArray,
    private val times: LongArray,
) {
    val count: Int get() = offsets.size

    fun offset(i: Int): Long = offsets[i]

    fun size(i: Int): Int = sizes[i]

    fun timeUs(i: Int): Long = times[i]

    /** The last packet that starts at or before [us] (0 when none does). */
    fun indexAt(us: Long): Int {
        var lo = 0
        var hi = count - 1
        var best = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (times[mid] <= us) {
                best = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return best
    }

    /** Random reads of the file: fills [buffer] from [position], returns the bytes read (0 or less at the end). */
    fun interface Bytes {
        fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int
    }

    companion object {
        private const val EBML = 0x1A45DFA3L
        private const val DOC_TYPE = 0x4282L
        private const val SEGMENT = 0x18538067L
        private const val INFO = 0x1549A966L
        private const val TIMESTAMP_SCALE = 0x2AD7B1L
        private const val DURATION = 0x4489L
        private const val TRACKS = 0x1654AE6BL
        private const val TRACK_ENTRY = 0xAEL
        private const val TRACK_NUMBER = 0xD7L
        private const val TRACK_TYPE = 0x83L
        private const val CODEC_ID = 0x86L
        private const val CODEC_PRIVATE = 0x63A2L
        private const val CONTENT_ENCODINGS = 0x6D80L
        private const val CLUSTER = 0x1F43B675L
        private const val CLUSTER_TIMESTAMP = 0xE7L
        private const val SIMPLE_BLOCK = 0xA3L
        private const val BLOCK_GROUP = 0xA0L
        private const val BLOCK = 0xA1L

        /**
         * The Opus track of the file of [size] bytes, or null when it is not WebM with Opus this reader handles. With
         * [partial], [size] bytes are only the start of the file (a song still loading): the packets found in them.
         */
        fun read(size: Long, partial: Boolean = false, bytes: Bytes): WebmOpus? {
            val parser = Parser(Reader(size, bytes))
            return try {
                parser.parse()
            } catch (e: Unsupported) {
                null
            } catch (e: EOFException) {
                if (partial) parser.result(size) else null
            }
        }
    }

    private class Unsupported(why: String) : IOException(why)

    /** A buffered reader over [Bytes] that keeps a position. */
    private class Reader(val size: Long, private val bytes: Bytes) {
        private val buf = ByteArray(64 * 1024)
        private var start = 0L
        private var length = 0
        var pos = 0L

        fun byte(): Int {
            if (pos < start || pos >= start + length) fill()
            val b = buf[(pos - start).toInt()].toInt() and 0xFF
            pos++
            return b
        }

        private fun fill() {
            if (pos >= size) throw EOFException("end of file at $pos")
            start = pos
            length = 0
            while (length < buf.size && start + length < size) {
                val n = bytes.read(start + length, buf, length, minOf(buf.size - length.toLong(), size - start - length).toInt())
                if (n <= 0) break
                length += n
            }
            if (length == 0) throw EOFException("nothing read at $pos")
        }

        /** An element id, with its length marker (1 to 4 bytes). */
        fun id(): Long {
            val b = byte()
            val n = Integer.numberOfLeadingZeros(b) - 23
            if (b == 0 || n > 4) throw Unsupported("bad element id at ${pos - 1}")
            var v = b.toLong()
            repeat(n - 1) { v = (v shl 8) or byte().toLong() }
            return v
        }

        /** An element size (1 to 8 bytes), -1 for "unknown". */
        fun size(): Long {
            val b = byte()
            if (b == 0) throw Unsupported("bad element size at ${pos - 1}")
            val n = Integer.numberOfLeadingZeros(b) - 23
            var v = (b and (0xFF shr n)).toLong()
            var ones = v == (0xFF shr n).toLong()
            repeat(n - 1) {
                val x = byte()
                if (x != 0xFF) ones = false
                v = (v shl 8) or x.toLong()
            }
            return if (ones) -1 else v
        }

        fun uint(n: Long): Long {
            if (n > 8) throw Unsupported("integer of $n bytes")
            var v = 0L
            repeat(n.toInt()) { v = (v shl 8) or byte().toLong() }
            return v
        }

        fun float(n: Long): Double =
            when (n) {
                4L -> java.lang.Float.intBitsToFloat(uint(4).toInt()).toDouble()
                8L -> java.lang.Double.longBitsToDouble(uint(8))
                0L -> 0.0
                else -> throw Unsupported("float of $n bytes")
            }

        fun bytes(n: Long): ByteArray {
            if (n > 1 shl 20) throw Unsupported("element of $n bytes")
            return ByteArray(n.toInt()) { byte().toByte() }
        }
    }

    private class Parser(private val r: Reader) {
        private var scale = 1_000_000L
        private var duration = 0.0
        private var track = -1L
        private var head: ByteArray? = null
        private var offsets = LongArray(4096)
        private var sizes = IntArray(4096)
        private var times = LongArray(4096)
        private var n = 0

        fun parse(): WebmOpus? {
            if (r.id() != EBML) return null
            val headerSize = r.size()
            if (headerSize < 0) throw Unsupported("EBML header of unknown size")
            val headerEnd = r.pos + headerSize
            var docType = ""
            while (r.pos < headerEnd) {
                val id = r.id()
                val s = r.size()
                if (s < 0) throw Unsupported("unknown size in the EBML header")
                if (id == DOC_TYPE) docType = String(r.bytes(s), Charsets.US_ASCII).trimEnd('\u0000') else r.pos += s
            }
            if (docType != "webm" && docType != "matroska") return null
            r.pos = headerEnd
            if (r.id() != SEGMENT) return null
            val segmentSize = r.size()
            val segmentEnd = if (segmentSize < 0) r.size else minOf(r.size, r.pos + segmentSize)
            while (r.pos < segmentEnd) {
                val id = r.id()
                val s = r.size()
                if (s < 0) throw Unsupported("element of unknown size") // live files: the extractor reads them
                val end = r.pos + s
                when (id) {
                    INFO -> info(end)
                    TRACKS -> tracks(end)
                    CLUSTER -> cluster(end)
                }
                r.pos = end
            }
            return result(r.size)
        }

        /** What was found, without packets that do not end within the first [limit] bytes. */
        fun result(limit: Long): WebmOpus? {
            val h = head ?: return null
            while (n > 0 && offsets[n - 1] + sizes[n - 1] > limit) n--
            if (n == 0) return null
            val us = (duration * scale / 1000.0).toLong()
            return WebmOpus(h, us, offsets.copyOf(n), sizes.copyOf(n), times.copyOf(n))
        }

        private fun info(end: Long) {
            while (r.pos < end) {
                val id = r.id()
                val s = r.size()
                val e = r.pos + s
                when (id) {
                    TIMESTAMP_SCALE -> scale = r.uint(s).takeIf { it > 0 } ?: 1_000_000L
                    DURATION -> duration = r.float(s)
                }
                r.pos = e
            }
        }

        private fun tracks(end: Long) {
            while (r.pos < end) {
                val id = r.id()
                val s = r.size()
                val e = r.pos + s
                if (id == TRACK_ENTRY && head == null) entry(e)
                r.pos = e
            }
        }

        private fun entry(end: Long) {
            var number = -1L
            var type = -1L
            var codec = ""
            var priv: ByteArray? = null
            var encoded = false
            while (r.pos < end) {
                val id = r.id()
                val s = r.size()
                val e = r.pos + s
                when (id) {
                    TRACK_NUMBER -> number = r.uint(s)
                    TRACK_TYPE -> type = r.uint(s)
                    CODEC_ID -> codec = String(r.bytes(s), Charsets.US_ASCII).trimEnd('\u0000')
                    CODEC_PRIVATE -> priv = r.bytes(s)
                    CONTENT_ENCODINGS -> encoded = true
                }
                r.pos = e
            }
            if (type == 2L && codec == "A_OPUS") {
                if (encoded) throw Unsupported("encoded Opus track")
                track = number
                head = priv ?: throw Unsupported("Opus track without its head")
            }
        }

        private fun cluster(end: Long) {
            var base = 0L
            while (r.pos < end) {
                val id = r.id()
                val s = r.size()
                if (s < 0) throw Unsupported("element of unknown size in a cluster")
                val e = r.pos + s
                when (id) {
                    CLUSTER_TIMESTAMP -> base = r.uint(s)
                    SIMPLE_BLOCK -> block(base, e)
                    BLOCK_GROUP -> {
                        while (r.pos < e) {
                            val bid = r.id()
                            val bs = r.size()
                            val be = r.pos + bs
                            if (bid == BLOCK) block(base, be)
                            r.pos = be
                        }
                    }
                }
                r.pos = e
            }
        }

        /** One block: track number, relative time (signed 16 bit), flags, then the frame. */
        private fun block(base: Long, end: Long) {
            val number = r.size()
            if (number != track || track < 0) return
            val rel = ((r.byte() shl 8) or r.byte()).toShort().toLong()
            val flags = r.byte()
            if (flags and 0x06 != 0) throw Unsupported("laced blocks")
            val size = end - r.pos
            if (size <= 0) return
            if (n == offsets.size) {
                offsets = offsets.copyOf(n * 2)
                sizes = sizes.copyOf(n * 2)
                times = times.copyOf(n * 2)
            }
            offsets[n] = r.pos
            sizes[n] = size.toInt()
            times[n] = (base + rel) * scale / 1000
            n++
        }
    }
}
