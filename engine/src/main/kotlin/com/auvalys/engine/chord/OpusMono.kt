package com.auvalys.engine.chord

import io.github.jaredmdobson.concentus.OpusDecoder

/**
 * Decodes Opus packets in-process (Concentus, a pure-Java Opus decoder, BSD-3-Clause) straight to mono at a low rate,
 * for the chord analysis: no codec round trips per packet, and a 12 kHz mono stream is all the analyser needs. Only
 * mono and stereo streams (channel mapping family 0); throws on a packet it cannot decode (the caller falls back to
 * the platform decoder). One instance per stream, one thread.
 */
class OpusMono(val sampleRate: Int = 12_000) {
    private val decoder = OpusDecoder(sampleRate, 1)

    /** Up to 120 ms per packet. */
    private val pcm = ShortArray(sampleRate * 120 / 1000)

    /** Decodes one packet ([length] bytes of [packet]) into [out] (-1..1); returns the samples written. */
    fun decode(packet: ByteArray, length: Int, out: FloatArray): Int {
        val n = decoder.decode(packet, 0, length, pcm, 0, pcm.size, false)
        for (i in 0 until n) out[i] = pcm[i] / 32768f
        return n
    }

    /** Samples a packet can hold at most (size [decode]'s output for it). */
    val maxSamples: Int get() = pcm.size

    companion object {
        /**
         * True when an "OpusHead" header (the codec-specific data of an Opus track) describes a stream this decoder takes:
         * version 1, one or two channels, channel mapping family 0.
         */
        fun supports(head: ByteArray?): Boolean {
            if (head == null || head.size < 19) return false
            val magic = String(head, 0, 8, Charsets.US_ASCII)
            if (magic != "OpusHead") return false
            val channels = head[9].toInt() and 0xFF
            val family = head[18].toInt() and 0xFF
            return channels in 1..2 && family == 0
        }
    }
}
