package com.auvalys.music.feature.sound

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.auvalys.music.feature.sound.dsp.ColourStage
import com.auvalys.music.feature.sound.dsp.EqStage
import com.auvalys.music.feature.sound.dsp.LoudnessStage
import com.auvalys.music.playback.MoodBook
import com.auvalys.engine.mood.MoodMeter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * The app's own audio processing, one instance per player (FEATURES 15.0):
 * equalizer -> sound-style colour stage -> normalization with peak limiter.
 * Before them a [MoodMeter] listens once to every song not measured yet ("Acak sesuai suasana", 14.10).
 * The player's own silence skipping and speed/pitch stretcher follow after it.
 *
 * Handles 16-bit and float PCM, mono and stereo; any other stream (multichannel, other encodings) passes through
 * untouched. Settings come from [SoundEngine]; the renderer tells the chain when a new song's audio begins
 * ([onStreamStart]) so the song's loudness gain starts exactly at its first sample.
 */
@UnstableApi
class SoundChain : BaseAudioProcessor() {
    private val eqStage = EqStage()
    private val colour = ColourStage()
    private val loud = LoudnessStage()

    private var work = FloatArray(0)
    private var float = false
    private var channels = 2

    @Volatile private var pendingStream: String? = null
    @Volatile private var pendingStreamSet = false
    private var mediaId: String? = null
    private var appliedGain = 0.0
    private var meter: MoodMeter? = null
    private var meterId: String? = null

    /** Called on the playback thread when the first audio of [id]'s stream is about to be queued. */
    fun onStreamStart(id: String?) {
        pendingStream = id
        pendingStreamSet = true
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val ok =
            (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) &&
                inputAudioFormat.channelCount in 1..2 &&
                inputAudioFormat.sampleRate > 0
        return if (ok) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET
    }

    /**
     * Between two songs the audio sink drains the processors to the end of the stream and flushes them with the next
     * song's format. Such a flush (end of stream first, same format) keeps every filter memory and the 5 ms delay line,
     * so gapless songs stay gapless and click-free. Any other flush is a seek: everything is cleared.
     */
    override fun onFlush() {
        val f = inputAudioFormat
        val continuing = endedBeforeFlush
        endedBeforeFlush = false
        if (f == AudioProcessor.AudioFormat.NOT_SET) {
            configured = false
            return
        }
        val isFloat = f.encoding == C.ENCODING_PCM_FLOAT
        val same = configured && f.channelCount == channels && isFloat == float && f.sampleRate == lastRate
        channels = f.channelCount
        float = isFloat
        if (!same) {
            lastRate = f.sampleRate
            configured = true
            eqStage.configure(f.sampleRate, channels)
            colour.configure(f.sampleRate, channels)
            loud.configure(f.sampleRate, channels)
        } else if (!continuing) {
            eqStage.reset()
            colour.reset()
            loud.reset()
        }
    }

    private var lastRate = 0
    private var configured = false
    private var endedBeforeFlush = false

    override fun onReset() {
        work = FloatArray(0)
        lastRate = 0
        configured = false
        endedBeforeFlush = false
        mediaId = null
        appliedGain = 0.0
        MoodBook.learn(meterId, meter)
        meter = null
        meterId = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytesPerSample = if (float) 4 else 2
        val samples = inputBuffer.remaining() / bytesPerSample
        if (samples == 0) return
        val frames = samples / channels
        if (work.size < samples) work = FloatArray(samples)
        val buf = work

        // read
        inputBuffer.order(ByteOrder.nativeOrder())
        if (float) {
            for (i in 0 until samples) buf[i] = inputBuffer.getFloat()
        } else {
            for (i in 0 until samples) buf[i] = inputBuffer.getShort() / 32768f
        }

        applySettings()
        meter?.let { m ->
            m.push(buf, frames, channels)
            if (m.full) {
                MoodBook.learn(meterId, m)
                meter = null
            }
        }
        eqStage.process(buf, frames)
        colour.process(buf, frames)
        loud.process(buf, buf, frames)

        // write
        val out = replaceOutputBuffer(samples * bytesPerSample)
        if (float) {
            for (i in 0 until samples) out.putFloat(buf[i])
        } else {
            for (i in 0 until samples) out.putShort(toPcm16(buf[i]))
        }
        out.flip()
    }

    /**
     * The 5 ms still in the delay line are kept for the next stream (see [onFlush]); at the very end of playback they
     * are simply not played (the last 5 ms of a song).
     */
    override fun onQueueEndOfStream() {
        endedBeforeFlush = true
    }

    private fun applySettings() {
        eqStage.update(SoundEngine.eq, SoundEngine.eqVersion)
        val style = SoundEngine.style
        colour.setTargets(style.reverb, style.lofi, style.pan8d, style.fx)
        loud.enabled = SoundEngine.normalizationActive()
        if (pendingStreamSet) {
            pendingStreamSet = false
            mediaId = pendingStream
            appliedGain = SoundEngine.gainDb(mediaId)
            loud.startStream(appliedGain)
            // the song before is done: keep what was heard of it; a new song not measured yet gets a meter
            MoodBook.learn(meterId, meter)
            val id = mediaId
            meterId = id
            meter = if (id != null && lastRate > 0 && !MoodBook.measured(id)) MoodMeter(lastRate) else null
        } else {
            val g = SoundEngine.gainDb(mediaId)
            if (g != appliedGain) {
                appliedGain = g
                loud.setGain(g)
            }
        }
    }

    private fun toPcm16(x: Float): Short {
        val v = (x * 32768f).roundToInt()
        return (if (v > 32767) 32767 else if (v < -32768) -32768 else v).toShort()
    }
}
