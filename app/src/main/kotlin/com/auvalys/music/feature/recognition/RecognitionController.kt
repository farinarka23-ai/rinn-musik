package com.auvalys.music.feature.recognition

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.RecognitionEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface RecognitionPhase {
    data object Ready : RecognitionPhase

    data object Listening : RecognitionPhase

    data object Processing : RecognitionPhase

    data class Success(val row: RecognitionEntity) : RecognitionPhase

    data object NoMatch : RecognitionPhase

    data class Failed(val failure: RecognitionFailure) : RecognitionPhase
}

/** State of one recognition screen. Lives as long as the screen; [reset] stops any recording. */
internal class RecognitionController(private val context: Context, private val graph: AppGraph, private val scope: CoroutineScope) {
    var phase: RecognitionPhase by mutableStateOf(RecognitionPhase.Ready)
        private set

    /** 0..1 while listening. */
    var progress by mutableFloatStateOf(0f)
        private set

    private var job: Job? = null

    val busy: Boolean get() = job?.isActive == true

    fun start() {
        if (busy) return
        progress = 0f
        phase = RecognitionPhase.Listening
        job =
            scope.launch {
                var recorder: MicRecorder? = null
                val ticker =
                    launch {
                        while (true) {
                            recorder?.let { progress = it.progress }
                            kotlinx.coroutines.delay(100)
                        }
                    }
                try {
                    val row =
                        Recognizer.listenAndIdentify(
                            context,
                            graph,
                            onRecorder = { recorder = it },
                            onProcessing = { phase = RecognitionPhase.Processing },
                        )
                    phase = if (row != null) RecognitionPhase.Success(row) else RecognitionPhase.NoMatch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RecognitionFailed) {
                    phase = RecognitionPhase.Failed(e.failure)
                } catch (e: Exception) {
                    phase = RecognitionPhase.Failed(RecognitionFailure.OTHER)
                } finally {
                    ticker.cancel()
                }
            }
    }

    /** Stops listening or looking up and goes back to the start state. */
    fun reset() {
        job?.cancel()
        job = null
        progress = 0f
        phase = RecognitionPhase.Ready
    }

    fun fail(failure: RecognitionFailure) {
        reset()
        phase = RecognitionPhase.Failed(failure)
    }

    /** Shows a stored result (from the notification or the history). */
    fun show(id: Long) {
        reset()
        scope.launch {
            val row = withContext(Dispatchers.IO) { runCatching { graph.db.recognitions().get(id) }.getOrNull() }
            if (row != null && !busy) phase = RecognitionPhase.Success(row)
        }
    }
}
