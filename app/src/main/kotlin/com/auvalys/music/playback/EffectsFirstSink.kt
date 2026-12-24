package com.auvalys.music.playback

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.google.common.collect.ImmutableList
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * The audio sink of "Presisi keluaran: 32-bit float" (b67). Media3's own sink skips every audio processor once it writes
 * float, so the app's effects ([com.auvalys.music.feature.sound.SoundChain]: equalizer, sound style, normalization) run
 * here first, in float, and the result goes on to the inner sink as float.
 *
 * Per configuration (per song) it picks what leaves it: float, or 16-bit when the output is the phone's own speaker or
 * this phone refused float once ([OutputRoute]). Decoders are asked for float only when float leaves.
 *
 * The contract kept with the renderer: [handleBuffer] says true only when its buffer is fully taken; processed bytes the
 * inner sink could not take yet are handed on first at the next call (and the same buffer object is offered again until
 * it is empty, as the inner sink requires). A new format while sound is still in the effects is applied only after the
 * old stream has drained out of them (queueEndOfStream, then flush), which is also what keeps the effects' filter memory
 * across gapless songs. Everything else is forwarded unchanged.
 */
@OptIn(UnstableApi::class)
internal class EffectsFirstSink(private val inner: AudioSink, effects: List<AudioProcessor>) : ForwardingAudioSink(inner) {
    private val front = ToFloatStage()
    private val back = ToInt16Stage()
    private val pipeline = AudioProcessingPipeline(ImmutableList.builder<AudioProcessor>().add(front).addAll(effects).add(back).build())

    private class Config(val format: Format, val bufferSize: Int, val channels: IntArray?)

    /** The configuration in use, and one that waits for the old stream to leave the effects. */
    private var applied: Config? = null
    private var pending: Config? = null

    /** The current stream goes through [pipeline] (false: straight to [inner]). */
    private var processing = false
    private var queuedSinceFlush = false
    private var endQueued = false

    /** Processed bytes not taken yet by the inner sink, with the time they were made at. */
    private var out: ByteBuffer? = null
    private var outPtsUs = 0L
    private var lastInputPtsUs = 0L

    /** Float leaves this sink in the current configuration (for the decoder question and the status). */
    @Volatile var floatOut = false
        private set
    @Volatile var fallback: FloatFallback? = null
        private set

    private fun wantFloat(): FloatFallback? =
        when {
            OutputRoute.floatRefused -> FloatFallback.DEVICE
            OutputRoute.speaker -> FloatFallback.SPEAKER
            else -> null
        }

    private fun isPcm(format: Format) = MimeTypes.AUDIO_RAW == format.sampleMimeType && Util.isEncodingLinearPcm(format.pcmEncoding)

    override fun getFormatSupport(format: Format): Int {
        if (!isPcm(format)) return inner.getFormatSupport(format)
        // any linear PCM is taken (it is converted here); float is "direct" only when float would leave and the inner
        // sink can write it, so decoders are asked for float only then
        val target = if (wantFloat() == null) C.ENCODING_PCM_FLOAT else C.ENCODING_PCM_16BIT
        val support = inner.getFormatSupport(format.buildUpon().setPcmEncoding(target).build())
        if (support == AudioSink.SINK_FORMAT_UNSUPPORTED) return support
        return if (format.pcmEncoding == target) support else AudioSink.SINK_FORMAT_SUPPORTED_WITH_TRANSCODING
    }

    override fun supportsFormat(format: Format): Boolean = getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        val c = Config(inputFormat, specifiedBufferSize, outputChannels)
        if (processing && queuedSinceFlush) {
            // the old stream still has to drain out of the effects: applied in handleBuffer
            pending = c
            return
        }
        pending = null
        apply(c)
    }

    private fun apply(c: Config) {
        applied = c
        endQueued = false
        queuedSinceFlush = false
        out = null
        val format = c.format
        if (!isPcm(format)) {
            processing = false
            floatOut = false
            inner.configure(format, c.bufferSize, c.channels)
            return
        }
        var reason = wantFloat()
        if (reason == null) {
            val probe = format.buildUpon().setPcmEncoding(C.ENCODING_PCM_FLOAT).build()
            if (inner.getFormatSupport(probe) != AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY) reason = FloatFallback.DEVICE
        }
        front.toFloat = reason == null
        back.toInt16 = reason != null
        val outFormat =
            try {
                pipeline.configure(AudioProcessor.AudioFormat(format))
            } catch (e: AudioProcessor.UnhandledAudioFormatException) {
                Log.w(TAG, "effects cannot take $format; it plays untouched", e)
                null
            }
        if (outFormat != null) pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
        processing = outFormat != null && pipeline.isOperational()
        val innerFormat =
            if (processing && outFormat != null) {
                format.buildUpon().setPcmEncoding(outFormat.encoding).setSampleRate(outFormat.sampleRate).setChannelCount(outFormat.channelCount).build()
            } else {
                format
            }
        floatOut = innerFormat.pcmEncoding == C.ENCODING_PCM_FLOAT
        fallback = if (floatOut) null else reason
        inner.configure(innerFormat, c.bufferSize, c.channels)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        try {
            if (pending == null && !processing) return inner.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            // 1. what the inner sink did not take last time goes first
            if (!handOn()) return false
            // 2. a new format waits until the old stream has left the effects
            pending?.let { next ->
                if (processing) {
                    if (!endQueued) {
                        pipeline.queueEndOfStream()
                        endQueued = true
                    }
                    if (!drainEnded()) return false
                }
                pending = null
                apply(next)
                if (!processing) return inner.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            }
            // 3. this buffer through the effects, as far as the inner sink takes the result
            lastInputPtsUs = presentationTimeUs
            var guard = 0
            while (buffer.hasRemaining() && guard++ < 64) {
                val before = buffer.remaining()
                pipeline.queueInput(buffer)
                queuedSinceFlush = true
                if (!handOn()) return false
                if (buffer.remaining() == before && !pipeline.getOutput().hasRemaining()) break
            }
            return !buffer.hasRemaining()
        } catch (e: AudioSink.InitializationException) {
            // a phone that cannot open float: 16-bit for the rest of the session, this song included
            if (!floatOut || OutputRoute.floatRefused) throw e
            Log.w(TAG, "float output refused; 16-bit from now on", e)
            OutputRoute.floatRefused = true
            applied?.let { c ->
                inner.flush()
                apply(c)
            }
            return false
        }
    }

    /** Hands processed bytes to the inner sink; false while it is full. */
    private fun handOn(): Boolean {
        val held = out
        val o = if (held != null && held.hasRemaining()) held else pipeline.getOutput().also { if (it.hasRemaining()) outPtsUs = lastInputPtsUs }
        if (!o.hasRemaining()) {
            out = null
            return true
        }
        out = o
        inner.handleBuffer(o, outPtsUs, 1)
        if (o.hasRemaining()) return false
        out = null
        return true
    }

    /** Drains the effects after their end of stream; true once everything left them and the inner sink took it. */
    private fun drainEnded(): Boolean {
        var guard = 0
        while (guard++ < 64) {
            if (!handOn()) return false
            if (pipeline.isEnded()) return true
        }
        return false
    }

    override fun playToEndOfStream() {
        if (processing) {
            if (!handOn()) return
            if (!endQueued) {
                pipeline.queueEndOfStream()
                endQueued = true
            }
            if (!drainEnded()) return
        }
        inner.playToEndOfStream()
    }

    override fun isEnded(): Boolean = (!processing || (endQueued && pipeline.isEnded() && out?.hasRemaining() != true)) && inner.isEnded()

    override fun hasPendingData(): Boolean = inner.hasPendingData() || out?.hasRemaining() == true

    override fun flush() {
        out = null
        endQueued = false
        queuedSinceFlush = false
        inner.flush()
        val next = pending
        pending = null
        if (next != null) {
            apply(next)
        } else if (processing) {
            pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
        }
    }

    override fun reset() {
        out = null
        pending = null
        applied = null
        processing = false
        endQueued = false
        queuedSinceFlush = false
        pipeline.reset()
        inner.reset()
    }

    private companion object {
        const val TAG = "AuvalysOutput"
    }
}

/** First stage: integer PCM becomes float. When float does not leave, 16-bit input is left alone (the effects take it). */
@OptIn(UnstableApi::class)
internal class ToFloatStage : BaseAudioProcessor() {
    @Volatile var toFloat = true

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_FLOAT -> AudioProcessor.AudioFormat.NOT_SET
            C.ENCODING_PCM_16BIT -> if (toFloat) floatOf(inputAudioFormat) else AudioProcessor.AudioFormat.NOT_SET
            C.ENCODING_PCM_8BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT -> floatOf(inputAudioFormat)
            else -> throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }

    private fun floatOf(f: AudioProcessor.AudioFormat) = AudioProcessor.AudioFormat(f.sampleRate, f.channelCount, C.ENCODING_PCM_FLOAT)

    override fun queueInput(inputBuffer: ByteBuffer) {
        inputBuffer.order(ByteOrder.nativeOrder())
        val enc = inputAudioFormat.encoding
        val bytes = inputBuffer.remaining()
        val samples =
            when (enc) {
                C.ENCODING_PCM_8BIT -> bytes
                C.ENCODING_PCM_16BIT -> bytes / 2
                C.ENCODING_PCM_24BIT -> bytes / 3
                else -> bytes / 4
            }
        if (samples == 0) return
        val outBuf = replaceOutputBuffer(samples * 4)
        when (enc) {
            C.ENCODING_PCM_8BIT -> repeat(samples) { outBuf.putFloat(((inputBuffer.get().toInt() and 0xFF) - 128) / 128f) }
            C.ENCODING_PCM_16BIT -> repeat(samples) { outBuf.putFloat(inputBuffer.getShort() / 32768f) }
            C.ENCODING_PCM_24BIT ->
                repeat(samples) {
                    val b0 = inputBuffer.get().toInt() and 0xFF
                    val b1 = inputBuffer.get().toInt() and 0xFF
                    val b2 = inputBuffer.get().toInt() // signed: carries the sign
                    outBuf.putFloat(((b2 shl 16) or (b1 shl 8) or b0) / 8388608f)
                }
            else -> repeat(samples) { outBuf.putFloat((inputBuffer.getInt() / 2147483648.0).toFloat()) }
        }
        inputBuffer.position(inputBuffer.limit())
        outBuf.flip()
    }
}

/** Last stage: float becomes 16-bit, only when 16-bit is what leaves (the phone's speaker, or float refused). */
@OptIn(UnstableApi::class)
internal class ToInt16Stage : BaseAudioProcessor() {
    @Volatile var toInt16 = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (toInt16 && inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) {
            AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, C.ENCODING_PCM_16BIT)
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }

    override fun queueInput(inputBuffer: ByteBuffer) {
        inputBuffer.order(ByteOrder.nativeOrder())
        val samples = inputBuffer.remaining() / 4
        if (samples == 0) return
        val outBuf = replaceOutputBuffer(samples * 2)
        repeat(samples) {
            val v = (inputBuffer.getFloat() * 32768f).roundToInt()
            outBuf.putShort((if (v > 32767) 32767 else if (v < -32768) -32768 else v).toShort())
        }
        inputBuffer.position(inputBuffer.limit())
        outBuf.flip()
    }
}
