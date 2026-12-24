package com.auvalys.music.feature.poster.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.util.GlRect
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.ByteBufferGlEffect
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExperimentalAnalyzerModeFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.io.File
import java.util.TreeMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The frames of a video background for an export (FEATURES.md 22.12). The part [startMs] until [endMs] of [uri] is read
 * by Media3's Transformer in its analysing mode (decoded, turned upright, HDR mapped to SDR, nothing encoded) and every
 * frame comes back at [captureW] x [captureH] at most. Frames faster than [fps] are dropped (a 60 fps video in a 30 fps
 * export); a slower video keeps all its frames and an export faster than the video shows each frame more than once.
 *
 * The export draws its frames on several threads, each frame at its own time; [acquire] hands the video frame of a
 * moment (the newest frame that started by then, see [pick]). Only a few frames wait in memory ([capacity]): reading
 * pauses until the drawing has moved past the oldest ones ([advance]). Times are µs from the part's first frame, the
 * same times as the video cut-out's mattes.
 */
@OptIn(UnstableApi::class)
class VideoFrames(
    private val context: Context,
    private val uri: Uri,
    private val startMs: Long,
    private val endMs: Long,
    private val captureW: Int,
    private val captureH: Int,
    private val fps: Int,
    private val capacity: Int,
    /** Graphics-chip effects on every frame before it is read back (the poster's enhance, FEATURES.md 22.13). */
    private val effects: List<Effect> = emptyList(),
    /** Each frame once, upright, on the reading thread before it is used; may change it or hand back another bitmap. */
    private val prepare: (Bitmap, Long) -> Bitmap,
) {
    /** A frame of the video at [timeUs] from the part's start. */
    class Frame internal constructor(val bitmap: Bitmap, val timeUs: Long) {
        internal var refs = 0
    }

    private val lock = Object()
    private val frames = TreeMap<Long, Frame>()
    private var ended = false
    private var failure: Throwable? = null
    private var keepFromUs = Long.MIN_VALUE

    /** Threads waiting in [acquire] for a frame not read yet: the reading then never waits for room. */
    private var waiting = 0

    /** Time of the last frame kept (a frame much closer than an export frame after it is skipped). */
    private var lastKeptUs = Long.MIN_VALUE
    @Volatile private var stopped = false
    private val pool = ArrayList<Bitmap>()
    private val raws = ConcurrentLinkedQueue<Bitmap>()
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var transformer: Transformer? = null
    private val worker =
        Executors.newSingleThreadExecutor { r ->
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE)
                r.run()
            }, "poster-video-read").apply { isDaemon = true }
        }
    private val reader = MoreExecutors.listeningDecorator(worker)
    private val tmp = File(context.cacheDir, "poster-video-read-${System.nanoTime()}.tmp")

    /** Frames read so far, and the time spent copying and preparing them (log). */
    @Volatile var count = 0
        private set
    @Volatile private var skipped = 0
    @Volatile private var readNanos = 0L
    @Volatile private var waitNanos = 0L

    /** Starts reading (any thread). */
    fun start() {
        val t = HandlerThread("poster-video-reader", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
        thread = t
        val h = Handler(t.looper)
        handler = h
        h.post {
            try {
                val effects = ArrayList<Effect>()
                effects += FrameDropEffect.createDefaultFrameDropEffect(fps.toFloat())
                effects += this@VideoFrames.effects
                effects += ByteBufferGlEffect(Processor())
                // nothing is encoded; the frames leave the pipeline small
                effects += Presentation.createForWidthAndHeight(64, 64, Presentation.LAYOUT_SCALE_TO_FIT)
                val item =
                    MediaItem.Builder()
                        .setUri(uri)
                        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs).setEndPositionMs(endMs).build())
                        .build()
                val edited = EditedMediaItem.Builder(item).setRemoveAudio(true).setEffects(Effects(emptyList(), effects)).build()
                val composition =
                    Composition.Builder(listOf(EditedMediaItemSequence.withVideoFrom(listOf(edited))))
                        .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                        .build()
                val listener =
                    object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) = finish(null)

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) = finish(exportException)
                    }
                val base = Transformer.Builder(context.applicationContext).setLooper(t.looper).addListener(listener).build()
                val tr = ExperimentalAnalyzerModeFactory.buildAnalyzer(context.applicationContext, base)
                transformer = tr
                tr.start(composition, tmp.absolutePath)
            } catch (e: Throwable) {
                finish(e)
            }
        }
    }

    /** The reading ended: after the last frame was stored ([error] null), or with [error]. */
    private fun finish(error: Throwable?) {
        if (error != null && !stopped) Log.w(TAG, "video frames: reading failed", error)
        // the frames still being prepared go first: the end counts after the last one is stored
        runCatching {
            worker.execute {
                synchronized(lock) {
                    if (error != null) failure = error else ended = true
                    lock.notifyAll()
                }
            }
        }.onFailure {
            synchronized(lock) {
                if (error != null) failure = error else ended = true
                lock.notifyAll()
            }
        }
        tmp.delete()
    }

    private inner class Processor : ByteBufferGlEffect.Processor<Unit> {
        private var inW = 0
        private var inH = 0
        private var firstUs = Long.MIN_VALUE

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            inW = inputWidth
            inH = inputHeight
            // the readback keeps the input's shape, at most the size asked for
            val k = minOf(1f, captureW / inputWidth.toFloat(), captureH / inputHeight.toFloat()).let { if (it <= 0f) 1f else it }
            return Size(max(2, (inputWidth * k).roundToInt()), max(2, (inputHeight * k).roundToInt()))
        }

        override fun getScaledRegion(presentationTimeUs: Long): GlRect = GlRect(0, 0, inW, inH)

        override fun processImage(image: ByteBufferGlEffect.Image, presentationTimeUs: Long): ListenableFuture<Unit> {
            if (stopped) return Futures.immediateFuture(Unit)
            if (firstUs == Long.MIN_VALUE) firstUs = presentationTimeUs
            val rel = presentationTimeUs - firstUs
            val raw = raws.poll()?.takeIf { it.width == image.width && it.height == image.height } ?: Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
            image.pixelBuffer.rewind()
            raw.copyPixelsFromBuffer(image.pixelBuffer)
            // turned upright and stored on the reading thread; the pipeline waits for it, so reading pauses while the
            // drawing is behind
            if (stopped || worker.isShutdown) {
                raw.recycle()
                return Futures.immediateFuture(Unit)
            }
            return reader.submit<Unit> {
                try {
                    if (!stopped) store(raw, rel)
                } catch (t: Throwable) {
                    if (!stopped) {
                        Log.w(TAG, "video frames: frame failed", t)
                        synchronized(lock) {
                            failure = t
                            lock.notifyAll()
                        }
                    }
                } finally {
                    if (raws.size < 2) raws.offer(raw) else raw.recycle()
                }
            }
        }

        override fun finishProcessingAndBlend(outputFrame: GlTextureInfo, presentationTimeUs: Long, result: Unit) {}

        override fun release() {}
    }

    private fun store(raw: Bitmap, timeUs: Long) {
        // a video faster than the export (60 fps into 30): only about one frame per export frame is kept. Media3's own
        // frame dropping kept every frame of a 30 fps video at 24 fps (measured), so it is done here as well
        if (!keep(lastKeptUs, timeUs, fps)) {
            skipped++
            return
        }
        lastKeptUs = timeUs
        val t0 = System.nanoTime()
        val up = synchronized(lock) { pool.removeLastOrNull()?.takeIf { it.width == raw.width && it.height == raw.height } } ?: Bitmap.createBitmap(raw.width, raw.height, Bitmap.Config.ARGB_8888)
        // GL rows come bottom-up
        Canvas(up).drawBitmap(raw, Matrix().apply { setScale(1f, -1f); postTranslate(0f, raw.height.toFloat()) }, null)
        val ready = prepare(up, timeUs)
        if (ready !== up) recycleOrPool(up)
        val t1 = System.nanoTime()
        synchronized(lock) {
            // room for a few frames only, unless a drawing thread waits for this very frame (never a standstill)
            while (!stopped && frames.size >= capacity && waiting == 0) {
                evict()
                if (frames.size < capacity) break
                lock.wait(100)
            }
            if (stopped) {
                ready.recycle()
                return
            }
            frames[timeUs] = Frame(ready, timeUs)
            count++
            lock.notifyAll()
        }
        readNanos += t1 - t0
        waitNanos += System.nanoTime() - t1
    }

    /**
     * The video frame for the export's moment [tUs] (waits until it is read); give it back with [release]. Fails when
     * the reading failed or nothing came within a minute.
     */
    fun acquire(tUs: Long): Frame {
        val half = 500_000L / fps
        synchronized(lock) {
            val deadline = System.currentTimeMillis() + 60_000
            while (true) {
                failure?.let { throw IllegalStateException("video frames failed", it) }
                check(!stopped) { "stopped" }
                val newest = frames.lastEntry()
                if (ended || (newest != null && newest.key > tUs + half)) {
                    val f = frames.floorEntry(pick(tUs, fps))?.value ?: frames.firstEntry()?.value ?: error("the video has no frames")
                    f.refs++
                    return f
                }
                check(System.currentTimeMillis() < deadline) { "video frame at $tUs µs not read" }
                waiting++
                try {
                    lock.notifyAll()
                    lock.wait(200)
                } finally {
                    waiting--
                }
            }
        }
    }

    fun release(frame: Frame) {
        synchronized(lock) {
            frame.refs--
            evict()
            lock.notifyAll()
        }
    }

    /** No moment before [tUs] will be asked for any more: older frames may go. */
    fun advance(tUs: Long) {
        synchronized(lock) {
            if (tUs <= keepFromUs) return
            keepFromUs = tUs
            evict()
            lock.notifyAll()
        }
    }

    /** Drops the frames no moment from [keepFromUs] on can pick (the one it picks stays). Holds [lock]. */
    private fun evict() {
        if (keepFromUs == Long.MIN_VALUE) return
        val keep = frames.floorKey(pick(keepFromUs, fps)) ?: return
        val it = frames.headMap(keep, false).values.iterator()
        while (it.hasNext()) {
            val f = it.next()
            if (f.refs > 0) continue
            it.remove()
            recycleOrPoolLocked(f.bitmap)
        }
    }

    private fun recycleOrPool(b: Bitmap) = synchronized(lock) { recycleOrPoolLocked(b) }

    private fun recycleOrPoolLocked(b: Bitmap) {
        if (!stopped && pool.size < 3) pool += b else b.recycle()
    }

    /** For the log. */
    fun timing(): String = "video frames read: $count (skipped $skipped), ${if (count > 0) readNanos / count / 10_000 / 100.0 else 0.0} ms/frame to copy and prepare, waited ${waitNanos / 1_000_000} ms for the drawing"

    /** Stops reading and wakes every thread waiting for a frame (they fail); the frames stay until [stop]. */
    fun interrupt() {
        stopped = true
        synchronized(lock) { lock.notifyAll() }
    }

    /** Stops reading and frees every frame (call once the drawing has stopped). */
    fun stop() {
        interrupt()
        handler?.post {
            runCatching { transformer?.cancel() }
            transformer = null
            thread?.quitSafely()
        }
        worker.shutdown()
        runCatching { worker.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS) }
        synchronized(lock) {
            frames.values.forEach { it.bitmap.recycle() }
            frames.clear()
            pool.forEach { it.recycle() }
            pool.clear()
        }
        while (true) raws.poll()?.recycle() ?: break
        tmp.delete()
    }

    companion object {
        private const val TAG = "AuvalysPoster"

        /**
         * The video time whose frame shows at the export's moment [tUs] at [fps]: the newest frame that started by
         * half an export frame after it. A slower video then shows each frame on the export frames it covers (a 30 fps
         * video in a 60 fps export: twice), and a frame kept for a slower export (24 fps from 30: it lies within half a
         * video frame of the export's moment) is found even when it starts a little after the moment.
         */
        fun pick(tUs: Long, fps: Int): Long = tUs + 500_000L / fps

        /**
         * Whether a frame at [timeUs] is kept after one kept at [lastUs] in a [fps] export: when it is at least 3/4 of an
         * export frame later. A 60 fps video in a 30 fps export keeps every second frame; a 30 fps video in a 24 fps
         * export keeps all (the moments pick among them).
         */
        fun keep(lastUs: Long, timeUs: Long, fps: Int): Boolean = lastUs == Long.MIN_VALUE || timeUs - lastUs >= 750_000L / fps

        /** How many frames of [w] x [h] may wait: enough for [threads] drawing threads, at most about 96 MB. */
        fun capacity(threads: Int, w: Int, h: Int): Int {
            val bytes = w.toLong() * h * 4
            val byMemory = (96L * 1024 * 1024 / bytes.coerceAtLeast(1)).toInt()
            return byMemory.coerceIn(threads + 4, 2 * threads + 4)
        }
    }
}
