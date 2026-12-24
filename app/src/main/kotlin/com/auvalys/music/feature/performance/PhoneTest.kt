package com.auvalys.music.feature.performance

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay

/**
 * Tes HP (FEATURES 25.8): about 3 s of the test animation on screen; the first 0.4 s warm up and are not counted. Every
 * frame's interval is taken from the frame clock (dropped frames), and its work from the window's frame metrics.
 */
internal object PhoneTest {
    const val LENGTH_MS = 3_000L
    private const val WARM_MS = 400L

    /** What a test shows while it runs. */
    class Progress(val fraction: Float, val fps: Float)

    /**
     * Runs one test on the frame clock of the caller (a composition's effect) and returns its stats. [refreshHz] is the
     * screen's rate now; [onProgress] is called every frame.
     */
    suspend fun run(window: Window?, refreshHz: Float, onProgress: (Progress) -> Unit): FrameStats {
        val recorder = window?.let { runCatching { WorkRecorder(it) }.getOrNull() }
        val deltas = ArrayList<Long>(512)
        try {
            val start = withFrameNanos { it }
            var prev = start
            var counting = false
            while (true) {
                val t = withFrameNanos { it }
                val elapsedMs = (t - start) / 1_000_000L
                if (elapsedMs >= WARM_MS) {
                    if (!counting) {
                        counting = true
                        recorder?.recording = true
                    } else {
                        deltas += t - prev
                    }
                }
                prev = t
                val recent = deltas.takeLast(20)
                val fps = if (recent.isEmpty()) 0f else recent.size * 1e9f / recent.sum()
                onProgress(Progress((elapsedMs.toFloat() / LENGTH_MS).coerceIn(0f, 1f), fps))
                if (elapsedMs >= LENGTH_MS) break
            }
            recorder?.recording = false
            // the last frames' metrics arrive a little later
            delay(120)
            val budget = (1e9f / refreshHz.coerceIn(30f, 240f)).toLong()
            return FrameStats.of(deltas, recorder?.durations().orEmpty(), budget)
        } finally {
            recorder?.close()
        }
    }

    /** The window's frame metrics (total work of each frame) while [recording]. */
    private class WorkRecorder(private val window: Window) {
        @Volatile var recording = false
        private val list = ArrayList<Long>(512)
        private val thread = HandlerThread("perf-test").also { it.start() }
        private val listener =
            Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
                if (recording && metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 0L) {
                    // the frame's own work: its whole time without the wait before it started; the GPU's time when longer
                    var work = metrics.getMetric(FrameMetrics.TOTAL_DURATION) - metrics.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION)
                    if (Build.VERSION.SDK_INT >= 31) work = maxOf(work, metrics.getMetric(FrameMetrics.GPU_DURATION))
                    if (work > 0) synchronized(list) { list += work }
                }
            }

        init {
            window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
        }

        fun durations(): List<Long> = synchronized(list) { ArrayList(list) }

        fun close() {
            runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
            thread.quitSafely()
        }
    }
}
