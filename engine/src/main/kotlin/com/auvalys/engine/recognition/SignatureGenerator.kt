package com.auvalys.engine.recognition

/**
 * Builds the fingerprint of mono 16 kHz audio while it is fed in, piece by piece.
 *
 * Every [HOP] new samples start one analysis pass over the [FFT_SIZE] most recent samples (samples before the start
 * count as silence). Audio beyond [maxSeconds] is ignored, and so is a last group shorter than [HOP].
 */
class SignatureGenerator(maxSeconds: Double = 12.0) {
    /** Number of passes the time limit allows. */
    private val passLimit: Int =
        if (!(maxSeconds > 0.0)) 0 else (maxSeconds * SAMPLE_RATE / HOP).coerceAtMost((Int.MAX_VALUE / HOP).toDouble()).toInt()

    /** The last [FFT_SIZE] samples; [next] is where the next one goes, which is also the oldest one kept. */
    private val recent = ShortArray(FFT_SIZE)
    private var next = 0
    private var sinceLastPass = 0

    private val spectrum = PowerSpectrum(FFT_SIZE)
    private val power = DoubleArray(spectrum.binCount)
    private val picker = PeakPicker(spectrum.binCount)

    /** True once the time limit is reached: later samples are ignored. */
    val isFull: Boolean get() = picker.passCount >= passLimit

    fun feed(input: ShortArray, offset: Int = 0, length: Int = input.size - offset) {
        require(offset >= 0 && length >= 0 && offset.toLong() + length <= input.size) {
            "range $offset + $length is outside an array of ${input.size}"
        }
        var from = offset
        val end = offset + length
        while (from < end && !isFull) {
            val take = minOf(HOP - sinceLastPass, end - from)
            for (i in from until from + take) {
                recent[next] = input[i]
                next = (next + 1) % FFT_SIZE
            }
            from += take
            sinceLastPass += take
            if (sinceLastPass == HOP) {
                sinceLastPass = 0
                spectrum.compute(recent, next, power)
                picker.add(power)
            }
        }
    }

    /** The fingerprint of everything analysed so far. */
    fun result(): AudioSignature = AudioSignature(SAMPLE_RATE, picker.passCount * HOP, picker.peaks())

    companion object {
        /** Samples in one analysis frame. */
        const val FFT_SIZE = 2048

        /** New samples between two passes. */
        const val HOP = 128

        /** The fingerprint of a whole recording at 16 kHz, cut at [maxSeconds]. */
        fun of(samples16k: ShortArray, maxSeconds: Double = 12.0): AudioSignature =
            SignatureGenerator(maxSeconds).apply { feed(samples16k) }.result()
    }
}
