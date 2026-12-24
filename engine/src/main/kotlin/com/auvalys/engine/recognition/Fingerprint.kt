package com.auvalys.engine.recognition

import java.util.Base64

/** The only sample rate the fingerprint is made at: mono 16-bit audio at 16 kHz. */
const val SAMPLE_RATE = 16_000

/**
 * The four frequency ranges the recognition format groups its peaks into, in the order they are written.
 *
 * A band holds the frequencies from [lowHz] (included) up to [highHz] (left out), except [HIGH], which keeps 5500 Hz
 * itself as well. A peak outside 250..5500 Hz belongs to no band and is not kept.
 */
enum class SignatureBand(val lowHz: Double, val highHz: Double) {
    LOW(250.0, 520.0),
    LOWER_MID(520.0, 1450.0),
    UPPER_MID(1450.0, 3500.0),
    HIGH(3500.0, 5500.0),
    ;

    /** The number the format writes for this band (0..3). */
    internal val code: Int get() = ordinal

    companion object {
        fun of(hz: Double): SignatureBand? {
            if (hz == HIGH.highHz) return HIGH
            return entries.firstOrNull { hz >= it.lowHz && hz < it.highHz }
        }
    }
}

/**
 * One spectral peak of a fingerprint.
 *
 * [pass] is the number of the analysis step it was found in (one step every [SignatureGenerator.HOP] samples),
 * [magnitude] its loudness on the format's log scale, and [bin] its frequency in 1/64 of an FFT bin.
 */
data class SignaturePeak(val pass: Int, val magnitude: Int, val bin: Int) {
    /** The frequency of the peak in Hz, for audio at [sampleRate]. */
    fun hz(sampleRate: Int = SAMPLE_RATE): Double = bin.toDouble() * sampleRate / (SignatureGenerator.FFT_SIZE * BIN_STEPS)

    internal companion object {
        /** A bin is split into this many steps in [bin]. */
        const val BIN_STEPS = 64
    }
}

/** A finished fingerprint: how much audio it covers and the peaks of each band (bands without peaks may be missing). */
class AudioSignature(val sampleRate: Int, val sampleCount: Int, val peaks: Map<SignatureBand, List<SignaturePeak>>) {
    val peakCount: Int get() = peaks.values.sumOf { it.size }

    /** The length of the audio the fingerprint was made from. */
    val durationMs: Long get() = if (sampleRate <= 0) 0L else sampleCount.toLong() * 1000L / sampleRate

    /** The fingerprint in the service's binary format. */
    fun encode(): ByteArray = SignatureEncoder.encode(this)

    /** The text form the service expects in its request. */
    fun dataUri(): String = DATA_URI_PREFIX + Base64.getEncoder().encodeToString(encode())

    private companion object {
        const val DATA_URI_PREFIX = "data:audio/vnd.shazam.sig;base64,"
    }
}
