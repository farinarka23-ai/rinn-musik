package com.auvalys.music.feature.recognition

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.RecognitionEntity
import com.auvalys.engine.recognition.RecognitionException
import com.auvalys.engine.recognition.RecognitionOutcome
import com.auvalys.engine.recognition.RecognizedSong
import com.auvalys.engine.recognition.Resampler
import com.auvalys.engine.recognition.SAMPLE_RATE
import com.auvalys.engine.recognition.ShazamClient
import com.auvalys.engine.recognition.SignatureGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Why a recognition failed, as the screens and the notification explain it. */
enum class RecognitionFailure {
    PERMISSION,
    MICROPHONE,
    NETWORK,
    BUSY,
    UNAVAILABLE,
    OTHER,
}

class RecognitionFailed(val failure: RecognitionFailure, cause: Throwable? = null) : Exception(failure.name, cause)

/** Records from the microphone into a fixed buffer; [filled] tells how many samples are in. */
internal class MicRecorder(seconds: Int, val rate: Int = RECORD_RATE) {
    val buffer = ShortArray(seconds * rate)
    private val _filled = MutableStateFlow(0)
    val filled: StateFlow<Int> = _filled
    private val _ended = MutableStateFlow(false)

    val progress: Float get() = _filled.value.toFloat() / buffer.size

    /** Records until the buffer is full; cancelling the coroutine stops and releases the microphone at once. */
    @SuppressLint("MissingPermission")
    suspend fun record(context: Context) =
        withContext(Dispatchers.IO) {
            try {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    throw RecognitionFailed(RecognitionFailure.PERMISSION)
                }
                val minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                if (minBuffer <= 0) throw RecognitionFailed(RecognitionFailure.MICROPHONE)
                val recorder =
                    try {
                        AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuffer, rate))
                    } catch (e: SecurityException) {
                        throw RecognitionFailed(RecognitionFailure.PERMISSION, e)
                    } catch (e: Exception) {
                        throw RecognitionFailed(RecognitionFailure.MICROPHONE, e)
                    }
                try {
                    if (recorder.state != AudioRecord.STATE_INITIALIZED) throw RecognitionFailed(RecognitionFailure.MICROPHONE)
                    try {
                        recorder.startRecording()
                    } catch (e: Exception) {
                        throw RecognitionFailed(RecognitionFailure.MICROPHONE, e)
                    }
                    if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw RecognitionFailed(RecognitionFailure.MICROPHONE)
                    var pos = 0
                    val chunk = rate / 10
                    var empty = 0
                    while (pos < buffer.size) {
                        ensureActive()
                        val n = recorder.read(buffer, pos, min(chunk, buffer.size - pos))
                        if (n < 0) throw RecognitionFailed(RecognitionFailure.MICROPHONE)
                        if (n == 0 && ++empty > 50) throw RecognitionFailed(RecognitionFailure.MICROPHONE)
                        pos += n
                        _filled.value = pos
                    }
                    // a microphone switched off in the system settings delivers pure silence
                    if (buffer.all { abs(it.toInt()) <= 2 }) throw RecognitionFailed(RecognitionFailure.MICROPHONE)
                } finally {
                    runCatching { recorder.stop() }
                    runCatching { recorder.release() }
                }
            } finally {
                _ended.value = true
            }
        }

    /** Waits until [samples] are recorded; false when the recording ended before that. */
    suspend fun awaitSamples(samples: Int): Boolean {
        val needed = min(samples, buffer.size)
        combine(_filled, _ended) { f, ended -> f >= needed || ended }.first { it }
        return _filled.value >= needed
    }

    companion object {
        const val RECORD_RATE = 44_100
    }
}

/** Recording, fingerprint, lookup and saving to the history; shared by the screen and the background service. */
internal object Recognizer {
    private const val SECONDS = 12
    private const val EARLY_SECONDS = 6

    @Volatile private var client: ShazamClient? = null

    private fun client(graph: AppGraph): ShazamClient =
        client ?: synchronized(this) { client ?: ShazamClient(graph.http).also { client = it } }

    /**
     * Listens for up to 12 s and identifies the song. After 6 s a first lookup runs while recording goes on; when it
     * already finds the song the microphone stops early. [onRecorder] receives the recorder (for a progress display),
     * [onProcessing] is called when recording is done and only the lookup is left. Returns the saved history row, or
     * null when nothing matched. Throws [RecognitionFailed].
     */
    suspend fun listenAndIdentify(
        context: Context,
        graph: AppGraph,
        onRecorder: (MicRecorder) -> Unit = {},
        onProcessing: () -> Unit = {},
    ): RecognitionEntity? =
        try {
            coroutineScope {
                val recorder = MicRecorder(SECONDS)
                onRecorder(recorder)
                val recording = async { recorder.record(context.applicationContext) }
                val early =
                    async(Dispatchers.Default) {
                        if (!recorder.awaitSamples(EARLY_SECONDS * recorder.rate)) return@async null
                        val samples = recorder.buffer.copyOf(EARLY_SECONDS * recorder.rate)
                        try {
                            lookup(graph, samples, recorder.rate)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // the full lookup below tries again and reports the error
                            null
                        }
                    }
                val first = early.await()
                if (first is RecognitionOutcome.Match) {
                    recording.cancel()
                    return@coroutineScope save(graph, first.song)
                }
                recording.await()
                onProcessing()
                when (val outcome = lookup(graph, recorder.buffer, recorder.rate)) {
                    is RecognitionOutcome.Match -> save(graph, outcome.song)
                    RecognitionOutcome.NoMatch -> null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RecognitionFailed) {
            throw e
        } catch (e: RecognitionException) {
            throw RecognitionFailed(
                when (e.reason) {
                    RecognitionException.Reason.NETWORK -> RecognitionFailure.NETWORK
                    RecognitionException.Reason.RATE_LIMITED -> RecognitionFailure.BUSY
                    RecognitionException.Reason.UNAVAILABLE -> RecognitionFailure.UNAVAILABLE
                    RecognitionException.Reason.BAD_ANSWER -> RecognitionFailure.OTHER
                },
                e,
            )
        } catch (e: OutOfMemoryError) {
            throw RecognitionFailed(RecognitionFailure.OTHER, e)
        } catch (e: Exception) {
            throw RecognitionFailed(RecognitionFailure.OTHER, e)
        }

    private suspend fun lookup(graph: AppGraph, samples: ShortArray, rate: Int): RecognitionOutcome {
        val signature =
            withContext(Dispatchers.Default) {
                val mono16k = Resampler(rate, SAMPLE_RATE).process(samples)
                SignatureGenerator.of(mono16k, SECONDS.toDouble())
            }
        if (signature.peakCount == 0) return RecognitionOutcome.NoMatch
        return client(graph).recognize(signature)
    }

    private suspend fun save(graph: AppGraph, song: RecognizedSong): RecognitionEntity {
        val row =
            RecognitionEntity(
                title = song.title,
                artist = song.artist,
                album = song.album,
                artworkUrl = song.artworkUrl,
                artworkLargeUrl = song.artworkLargeUrl,
                genreName = song.genreName,
                released = song.released,
                recordLabel = song.recordLabel,
                shazamLink = song.shazamLink,
                appleLink = song.appleLink,
                spotifyLink = song.spotifyLink,
                isrcCode = song.isrcCode,
                matchedVideoId = song.matchedVideoId,
                recognizedAt = System.currentTimeMillis(),
            )
        return withContext(Dispatchers.IO) {
            val id = runCatching { graph.db.recognitions().insert(row) }.getOrDefault(0L)
            row.copy(id = id)
        }
    }

    fun hasMicPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
}
