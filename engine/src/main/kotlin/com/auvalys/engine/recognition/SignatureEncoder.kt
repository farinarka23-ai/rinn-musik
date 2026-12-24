package com.auvalys.engine.recognition

import java.util.zip.CRC32

/**
 * Writes an [AudioSignature] in the recognition service's binary format: a 56-byte header, then one chunk per band
 * that has peaks. All numbers are little-endian.
 */
internal object SignatureEncoder {
    private const val MAGIC = 0xCAFE2580.toInt()
    private const val FORMAT_MARK = 0x94119C00.toInt()
    private const val WORD_AT_44 = 0x007C0000
    private const val WORD_AT_48 = 0x40000000
    private const val BAND_TAG = 0x60030040

    /** The two length fields count everything after this many bytes. */
    private const val LENGTH_BASE = 48

    /** A pass gap this large or larger cannot fit in one byte and is written as an absolute pass number. */
    private const val LONG_GAP = 0xFF

    /** Rate codes of the header (stored shifted left by 27 bits). */
    private val rateCodes = mapOf(8_000 to 1, 11_025 to 2, 16_000 to 3, 32_000 to 4, 44_100 to 5, 48_000 to 6)

    fun encode(signature: AudioSignature): ByteArray {
        val rateCode =
            requireNotNull(rateCodes[signature.sampleRate]) { "the format has no code for ${signature.sampleRate} Hz" }
        val out = LittleEndianBytes()

        out.int32(MAGIC)
        val crcAt = out.size
        out.int32(0) // CRC, filled in at the end
        val firstLengthAt = out.size
        out.int32(0) // length, filled in at the end
        out.int32(FORMAT_MARK)
        out.zeros(12)
        out.int32(rateCode shl 27)
        out.zeros(8)
        out.int32(signature.sampleCount + signature.sampleRate * 24 / 100)
        out.int32(WORD_AT_44)
        out.int32(WORD_AT_48)
        val secondLengthAt = out.size
        out.int32(0) // length again

        for (band in SignatureBand.entries) {
            val peaks = signature.peaks[band].orEmpty()
            if (peaks.isEmpty()) continue
            writeBand(out, band, peaks)
        }

        val total = out.size
        out.int32At(firstLengthAt, total - LENGTH_BASE)
        out.int32At(secondLengthAt, total - LENGTH_BASE)
        val bytes = out.toByteArray()
        val checksum = CRC32().apply { update(bytes, crcAt + 4, total - (crcAt + 4)) }.value
        out.int32At(crcAt, checksum.toInt())
        return out.toByteArray()
    }

    private fun writeBand(out: LittleEndianBytes, band: SignatureBand, peaks: List<SignaturePeak>) {
        out.int32(BAND_TAG + band.code)
        val lengthAt = out.size
        out.int32(0)
        val recordsStart = out.size

        // records are written as a gap from the previous peak's pass, so they must come in pass order
        var previousPass = 0
        for (peak in peaks.sortedBy { it.pass }) {
            if (peak.pass - previousPass >= LONG_GAP) {
                out.int8(LONG_GAP)
                out.int32(peak.pass)
                previousPass = peak.pass
            }
            out.int8(peak.pass - previousPass)
            out.int16(peak.magnitude.coerceIn(0, 0xFFFF))
            out.int16(peak.bin.coerceIn(0, 0xFFFF))
            previousPass = peak.pass
        }

        out.int32At(lengthAt, out.size - recordsStart)
        while (out.size % 4 != 0) out.int8(0)
    }
}

/** A growing byte array that writes little-endian integers. */
internal class LittleEndianBytes(initialCapacity: Int = 256) {
    private var data = ByteArray(initialCapacity)

    var size = 0
        private set

    fun int8(value: Int) {
        ensure(1)
        data[size++] = value.toByte()
    }

    fun int16(value: Int) {
        ensure(2)
        data[size++] = value.toByte()
        data[size++] = (value ushr 8).toByte()
    }

    fun int32(value: Int) {
        ensure(4)
        int32At(size, value)
        size += 4
    }

    fun zeros(count: Int) {
        ensure(count)
        size += count // the array is zero-filled and never written past size before
    }

    /** Overwrites four bytes that were already written. */
    fun int32At(position: Int, value: Int) {
        data[position] = value.toByte()
        data[position + 1] = (value ushr 8).toByte()
        data[position + 2] = (value ushr 16).toByte()
        data[position + 3] = (value ushr 24).toByte()
    }

    fun toByteArray(): ByteArray = data.copyOf(size)

    private fun ensure(extra: Int) {
        if (size + extra <= data.size) return
        var capacity = maxOf(data.size * 2, 16)
        while (capacity < size + extra) capacity *= 2
        data = data.copyOf(capacity)
    }
}
