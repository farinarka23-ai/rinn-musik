package com.auvalys.music.feature.poster.cutout

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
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
import com.auvalys.music.feature.poster.export.PosterClip
import com.auvalys.music.feature.poster.render.FrameMatte
import com.auvalys.music.feature.poster.render.VideoFrame
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The person cut-out for a video background (FEATURES.md 22.3 and 22.12). The video's part (and the 0.4 s before it that
 * the loop's end cross-fades into) is read by Media3's Transformer in its analysing mode (decoded, turned upright, HDR
 * mapped to SDR and dropped to 30 frames a second exactly like the export, nothing encoded), each frame comes back at
 * the size of the editor's moving preview; the same MODNet network as the photo runs on a smaller input (or the photo's
 * size, [CutQuality.FINE]) on every second frame (and on the frame between when the picture moved a lot);
 * [MatteTimeline] turns that into a steady matte for every frame that changes only where the picture changes, starting
 * from the photo-quality cut-out of the part's first frame. Everything goes to the poster's cache folder, not the
 * memory: the preview frames as JPEGs and the mattes packed ([FramePack]); [VideoMatte] reads them back for the editor
 * and the exports. Runs on one background thread at low priority and can be cancelled at any time.
 */
@OptIn(UnstableApi::class)
object VideoCutout {
    private const val TAG = "AuvalysCutout"
    internal const val MASKS = "masks.pack"
    internal const val FRAMES = "frames.pack"
    // the steady matte of 28 Nov 2026 writes "matte.json": a folder from before (with "meta.json") is not found and is deleted,
    // so an old, flickering cut-out is never shown again
    private const val META = "matte.json"
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The network's short side for video frames: [CutQuality.FAST] 256 (224 on weak phones), as every frame costs;
     * [CutQuality.FINE] 320 (the photo's 384 took about 7 times as long as Cepat on the emulator, 320 about twice).
     */
    fun netShort(lowEnd: Boolean, quality: CutQuality = CutQuality.FAST): Int =
        when (quality) {
            CutQuality.FINE -> 320
            CutQuality.FAST -> if (lowEnd) 224 else 256
        }

    /**
     * Long side of the frames kept for the editor's moving preview (its own sizes, 22.12); a fine cut-out reads them at
     * 720 px on every phone, so its 320 px network input is not blown up from a smaller frame.
     */
    fun previewLong(lowEnd: Boolean, quality: CutQuality = CutQuality.FAST): Int = if (lowEnd && quality == CutQuality.FAST) 540 else 720

    /**
     * The network also runs on the frame between two when more than this share of the picture changed clearly (blocks of
     * 2 x 2 pixels by more than 24 of 255 in brightness: the person moved fast); smaller moves are blended. Flicker of
     * the network alone no longer costs extra runs.
     */
    private const val MOVE_SHARE = 0.03f

    class Outcome(val matte: VideoMatte?, val problem: CutoutProblem?)

    fun delete(dir: File) {
        runCatching { dir.deleteRecursively() }
    }

    /** The newest finished cut-out under [root] (one folder per run) that fits the part; all others are deleted. */
    fun find(root: File, uri: String, startMs: Long, lengthMs: Long): VideoMatte? {
        var found: VideoMatte? = null
        root.listFiles()?.sortedByDescending { it.lastModified() }?.forEach { d -> if (found == null) found = open(d, uri, startMs, lengthMs) else delete(d) }
        return found
    }

    /** The finished cut-out in [dir] when it fits the poster's part, else null (one that does not fit is deleted). */
    fun open(dir: File, uri: String, startMs: Long, lengthMs: Long): VideoMatte? {
        val meta = runCatching { json.decodeFromString(VideoCutMeta.serializer(), File(dir, META).readText()) }.getOrNull()
        if (meta == null || !meta.covers(uri, startMs, lengthMs)) {
            delete(dir)
            return null
        }
        return runCatching { VideoMatte(dir, meta) }.getOrElse {
            Log.w(TAG, "video cut-out cannot be read", it)
            delete(dir)
            null
        }
    }

    /**
     * Works out the cut-out of [uri] (upright [videoW] x [videoH]) for the part at [startMs] lasting [lengthMs] with
     * [fadeMs] of lead-in, into [dir] (emptied first). [still] is the part's first frame (a trial run picks a network
     * size that fits in memory) and [stillMask] its photo-quality cut-out (or null), where the steady matte starts.
     * [progress] gets 0..1 (on a background thread).
     */
    suspend fun run(
        context: Context,
        uri: Uri,
        videoW: Int,
        videoH: Int,
        startMs: Long,
        lengthMs: Long,
        fadeMs: Long,
        still: Bitmap,
        stillMask: Bitmap?,
        dir: File,
        lowEnd: Boolean,
        quality: CutQuality,
        cancel: PersonCutout.Cancel,
        progress: (Float) -> Unit,
    ): Outcome {
        if (!PersonCutout.supported) return Outcome(null, CutoutProblem.NOT_SUPPORTED)
        delete(dir)
        dir.mkdirs()
        val plan = VideoCutPlan(startMs, lengthMs, fadeMs)
        val (pw, ph) = VideoCutPlan.previewSize(videoW, videoH, previewLong(lowEnd, quality))
        val t0 = SystemClock.elapsedRealtime()
        val work = Work(context, plan, pw, ph, dir, cancel, progress)
        var ok = false
        try {
            // a size that does not fit in memory falls back to a smaller one
            val sizes = listOf(netShort(lowEnd, quality), netShort(lowEnd), 192).distinct()
            val problem = work.prepare(still, stillMask, sizes)
            if (problem != null) return Outcome(null, problem)
            if (plan.leadInFrames > 0) {
                analyse(context, uri, startMs - fadeMs, startMs, work, lead = true)?.let { e ->
                    // without the lead-in the loop's end blends toward the part's first mattes; only a stop or a
                    // failure of the work itself ends the cut-out
                    if (cancel.cancelled || work.failure != null || e is CancellationException) return Outcome(null, work.problemOf(e))
                    Log.w(TAG, "video cut-out: the frames before the part could not be read", e)
                }
            }
            analyse(context, uri, startMs, startMs + lengthMs, work, lead = false)?.let { return Outcome(null, work.problemOf(it)) }
            if (cancel.cancelled) throw CancellationException()
            val result = work.finish(uri.toString(), videoW, videoH, quality)
            val took = SystemClock.elapsedRealtime() - t0
            Log.i(
                TAG,
                "video cut-out ($quality): ${work.frames} frames ($pw x $ph), ${work.runs} network runs (${work.extraRuns} for fast moves) " +
                    "at ${work.nw}x${work.nh} on ${work.threads} threads, ${work.runMs()} ms/run, steady matte ${work.steadyMs()} ms/frame, " +
                    "${work.frameMs(took)} ms/frame, total ${took / 100 / 10.0} s, disk ${work.diskKb()} kB, " +
                    "coverage ${(work.coverage() * 100).roundToInt()} %, result ${result.problem ?: "ok"}",
            )
            ok = result.matte != null
            return result
        } finally {
            work.release()
            if (!ok) delete(dir)
        }
    }

    /** Reads frames [fromMs, toMs) of [uri] through the analysing Transformer into [work]; null when done, else the error. */
    private suspend fun analyse(context: Context, uri: Uri, fromMs: Long, toMs: Long, work: Work, lead: Boolean): Throwable? =
        suspendCancellableCoroutine { cont: CancellableContinuation<Throwable?> ->
            val thread = HandlerThread("poster-videocut-read", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
            val handler = Handler(thread.looper)
            val done = AtomicBoolean(false)
            var transformer: Transformer? = null
            fun finish(error: Throwable?) {
                if (!done.compareAndSet(false, true)) return
                handler.post {
                    runCatching { transformer?.cancel() }
                    transformer = null
                    thread.quitSafely()
                }
                if (cont.isActive) cont.resume(error)
            }
            val processor =
                object : ByteBufferGlEffect.Processor<Unit> {
                    private var inW = 0
                    private var inH = 0
                    private var firstUs = Long.MIN_VALUE

                    override fun configure(inputWidth: Int, inputHeight: Int): Size {
                        inW = inputWidth
                        inH = inputHeight
                        val k = minOf(1f, work.pw / inputWidth.toFloat(), work.ph / inputHeight.toFloat()).let { if (it <= 0f) 1f else it }
                        return Size(max(2, (inputWidth * k).roundToInt()), max(2, (inputHeight * k).roundToInt()))
                    }

                    override fun getScaledRegion(presentationTimeUs: Long): GlRect = GlRect(0, 0, inW, inH)

                    override fun processImage(image: ByteBufferGlEffect.Image, presentationTimeUs: Long): ListenableFuture<Unit> {
                        if (work.stopped) {
                            work.failure?.let { finish(it) } ?: finish(CancellationException())
                            return Futures.immediateFuture(Unit)
                        }
                        if (firstUs == Long.MIN_VALUE) firstUs = presentationTimeUs
                        val rel = presentationTimeUs - firstUs
                        return work.submit(image, if (lead) work.plan.leadInTimeUs(rel) else rel)
                    }

                    override fun finishProcessingAndBlend(outputFrame: androidx.media3.common.GlTextureInfo, presentationTimeUs: Long, result: Unit) {}

                    override fun release() {}
                }
            val listener =
                object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) = finish(null)

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        Log.w(TAG, "video cut-out: reading failed", exportException)
                        finish(work.failure ?: exportException)
                    }
                }
            cont.invokeOnCancellation { finish(CancellationException()) }
            handler.post {
                try {
                    val effects = ArrayList<Effect>()
                    // the same frames as the export: 30 a second, turned upright
                    effects += FrameDropEffect.createDefaultFrameDropEffect(30f)
                    effects += ByteBufferGlEffect(processor)
                    // nothing is encoded; the frames leave the pipeline small
                    effects += Presentation.createForWidthAndHeight(64, 64, Presentation.LAYOUT_SCALE_TO_FIT)
                    val item =
                        MediaItem.Builder()
                            .setUri(uri)
                            .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(fromMs.coerceAtLeast(0)).setEndPositionMs(toMs).build())
                            .build()
                    val edited = EditedMediaItem.Builder(item).setRemoveAudio(true).setEffects(Effects(emptyList(), effects)).build()
                    val composition =
                        Composition.Builder(listOf(EditedMediaItemSequence.withVideoFrom(listOf(edited))))
                            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                            .build()
                    val base = Transformer.Builder(context.applicationContext).setLooper(thread.looper).addListener(listener).build()
                    val t = ExperimentalAnalyzerModeFactory.buildAnalyzer(context.applicationContext, base)
                    transformer = t
                    t.start(composition, File(work.dir, "read.tmp").absolutePath)
                } catch (e: Throwable) {
                    Log.w(TAG, "video cut-out: reading could not start", e)
                    finish(e)
                }
            }
        }

    /** The frames of one cut-out: copied off the GL thread, then worked on one at a time on a background thread. */
    private class Work(
        private val context: Context,
        val plan: VideoCutPlan,
        val pw: Int,
        val ph: Int,
        val dir: File,
        private val cancel: PersonCutout.Cancel,
        private val progress: (Float) -> Unit,
    ) {
        val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3)
        private val executor =
            Executors.newSingleThreadExecutor { r ->
                Thread({
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    r.run()
                }, "poster-videocut").apply { isDaemon = true }
            }
        private val worker = MoreExecutors.listeningDecorator(executor)
        private var session: OrtSession? = null
        private var inputName = ""
        var nw = 0
            private set
        var nh = 0
            private set
        private var plane = 0
        private var input: FloatBuffer? = null
        private var output: FloatArray = FloatArray(0)
        private var runOptions: OrtSession.RunOptions? = null

        private val framePack = FramePack.Writer(File(dir, FRAMES))
        private val maskPack = FramePack.Writer(File(dir, MASKS))
        private val times = ArrayList<Long>()
        private var timeline: MatteTimeline? = null
        private val deflater = Deflater(Deflater.BEST_SPEED)
        private val packed = ByteArrayOutputStream(32 * 1024)
        private val jpeg = ByteArrayOutputStream(64 * 1024)
        private val raws = ConcurrentLinkedQueue<Bitmap>()
        private var upright: Bitmap? = null
        private var net: Bitmap? = null
        private var netPixels = IntArray(0)
        private var pendingPixels = IntArray(0)
        private var pendingIndex = -1
        private var lastLuma: ByteArray? = null
        private var index = 0
        private var processed = 0
        private var coveredSum = 0.0
        var runs = 0
            private set
        var extraRuns = 0
            private set
        private var runNanos = 0L
        private var steadyNanos = 0L
        private var firstMain = -1

        @Volatile var failure: Throwable? = null
            private set

        val stopped: Boolean get() = cancel.cancelled || failure != null
        val frames: Int get() = processed

        /**
         * Opens the network on the worker thread and tries it on [still] at each size of [shorts] until one fits; the
         * steady matte starts from [stillMask] at that size.
         */
        fun prepare(still: Bitmap, stillMask: Bitmap?, shorts: List<Int>): CutoutProblem? =
            worker.submit<CutoutProblem?> {
                val sess =
                    try {
                        PersonCutout.openSession(context, threads)
                    } catch (t: Throwable) {
                        Log.w(TAG, "video cut-out: model could not be loaded", t)
                        return@submit if (t is OutOfMemoryError) CutoutProblem.OUT_OF_MEMORY else CutoutProblem.FAILED
                    }
                session = sess
                inputName = sess.inputNames.first()
                runOptions = OrtSession.RunOptions().also { cancel.run = it }
                for (short in shorts) {
                    if (cancel.cancelled) return@submit null
                    val (w, h) = VideoCutPlan.netSize(pw, ph, short)
                    if (!PersonCutout.enoughMemory(context, w, h)) continue
                    try {
                        size(w, h)
                        val px = pixelsOf(still)
                        val t0 = System.nanoTime()
                        infer(px)
                        Log.i(TAG, "video cut-out: trial run at ${w}x$h took ${(System.nanoTime() - t0) / 1_000_000} ms")
                        // the trial does not count
                        runs = 0
                        runNanos = 0
                        coveredSum = 0.0
                        timeline = MatteTimeline(nw, nh, priorOf(stillMask)) { i, m -> writeMatte(i, m) }
                        return@submit null
                    } catch (t: Throwable) {
                        if (cancel.cancelled) return@submit null
                        Log.w(TAG, "video cut-out at $w x $h failed, trying smaller", t)
                        System.gc()
                    }
                }
                CutoutProblem.OUT_OF_MEMORY
            }.get()

        private fun size(w: Int, h: Int) {
            nw = w
            nh = h
            plane = w * h
            input = ByteBuffer.allocateDirect(4 * 3 * plane).order(ByteOrder.nativeOrder()).asFloatBuffer()
            output = FloatArray(plane)
            net?.recycle()
            net = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            netPixels = IntArray(plane)
            pendingPixels = IntArray(plane)
        }

        /** [mask] (the still's cut-out, ALPHA_8) at the network's size, or null. */
        private fun priorOf(mask: Bitmap?): ByteArray? {
            if (mask == null || mask.isRecycled) return null
            return runCatching {
                val small = Bitmap.createScaledBitmap(mask, nw, nh, true)
                val stride = small.rowBytes
                val buf = ByteBuffer.allocate(stride * nh)
                small.copyPixelsToBuffer(buf)
                if (small !== mask) small.recycle()
                val a = buf.array()
                if (stride == nw) a.copyOf(plane) else ByteArray(plane).also { o -> for (y in 0 until nh) System.arraycopy(a, y * stride, o, y * nw, nw) }
            }.onFailure { Log.w(TAG, "video cut-out: the still's cut-out cannot be used", it) }.getOrNull()
        }

        /** The network's input pixels of [frame] (scaled to the network size). */
        private fun pixelsOf(frame: Bitmap): IntArray {
            val n = net!!
            Canvas(n).drawBitmap(frame, null, Rect(0, 0, nw, nh), Paint(Paint.FILTER_BITMAP_FLAG))
            n.getPixels(netPixels, 0, nw, 0, 0, nw, nh)
            return netPixels
        }

        /** Copies the frame off the GL thread (rows come bottom-up) and queues it; the future ends when it is done. */
        fun submit(image: ByteBufferGlEffect.Image, timeUs: Long): ListenableFuture<Unit> {
            val raw = raws.poll()?.takeIf { it.width == image.width && it.height == image.height } ?: Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
            image.pixelBuffer.rewind()
            raw.copyPixelsFromBuffer(image.pixelBuffer)
            return worker.submit<Unit> {
                try {
                    if (!stopped) process(raw, timeUs)
                } catch (e: CancellationException) {
                    // stopped
                } catch (t: Throwable) {
                    if (!cancel.cancelled) {
                        Log.w(TAG, "video cut-out: frame failed", t)
                        failure = t
                    }
                } finally {
                    if (raws.size < 4) raws.offer(raw) else raw.recycle()
                }
            }
        }

        private fun process(raw: Bitmap, timeUs: Long) {
            val up = upright?.takeIf { it.width == raw.width && it.height == raw.height } ?: Bitmap.createBitmap(raw.width, raw.height, Bitmap.Config.ARGB_8888).also { upright?.recycle(); upright = it }
            Canvas(up).drawBitmap(raw, Matrix().apply { setScale(1f, -1f); postTranslate(0f, raw.height.toFloat()) }, null)
            // the editor's moving preview draws from these frames, so the person stays exactly on its frame
            jpeg.reset()
            up.compress(Bitmap.CompressFormat.JPEG, 82, jpeg)
            framePack.append(timeUs, jpeg.toByteArray())
            val i = index++
            times += timeUs
            if (timeUs >= 0 && firstMain < 0) firstMain = i
            val px = pixelsOf(up)
            val tl = timeline!!
            // every frame's picture: the steady matte changes only where it changes
            val luma = ByteArray(plane)
            MatteOps.luma(px, luma, plane)
            var t1 = System.nanoTime()
            tl.frame(i, luma)
            steadyNanos += System.nanoTime() - t1
            if (i % 2 == 0) {
                val key = infer(px)
                // the picture moved a lot: the frame between gets its own matte instead of a blend
                val prev = lastLuma
                val extra = if (pendingIndex >= 0 && prev != null && MatteOps.moved(prev, luma, nw, nh) > plane * MOVE_SHARE) infer(pendingPixels) else null
                t1 = System.nanoTime()
                if (extra != null) {
                    extraRuns++
                    tl.add(pendingIndex, extra)
                }
                pendingIndex = -1
                tl.add(i, key)
                steadyNanos += System.nanoTime() - t1
                lastLuma = luma
            } else {
                System.arraycopy(px, 0, pendingPixels, 0, plane)
                pendingIndex = i
            }
            processed++
            progress((processed / plan.totalFrames.toFloat()).coerceAtMost(0.99f))
        }

        private fun infer(px: IntArray): ByteArray {
            val sess = session ?: error("no session")
            val buf = input!!
            for (k in 0 until plane) {
                val c = px[k]
                buf.put(k, (((c shr 16) and 0xFF) / 255f - 0.5f) / 0.5f)
                buf.put(plane + k, (((c shr 8) and 0xFF) / 255f - 0.5f) / 0.5f)
                buf.put(2 * plane + k, ((c and 0xFF) / 255f - 0.5f) / 0.5f)
            }
            buf.rewind()
            if (cancel.cancelled) throw CancellationException()
            val t0 = System.nanoTime()
            OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), buf, longArrayOf(1, 3, nh.toLong(), nw.toLong())).use { tensor ->
                sess.run(mapOf(inputName to tensor), runOptions).use { result ->
                    if (cancel.cancelled) throw CancellationException()
                    val out = result.get(0) as? OnnxTensor ?: error("no output")
                    val fb = out.floatBuffer
                    fb.get(output, 0, min(plane, fb.remaining()))
                }
            }
            runNanos += System.nanoTime() - t0
            runs++
            val m = ByteArray(plane)
            coveredSum += MatteOps.fromNetwork(output, m) / plane.toDouble()
            return m
        }

        private fun writeMatte(i: Int, m: ByteArray) {
            maskPack.append(times[i], MatteOps.pack(m, deflater, packed))
        }

        /** After the last frame: the remaining mattes, the files' indexes and the description. */
        fun finish(uri: String, videoW: Int, videoH: Int, quality: CutQuality): Outcome =
            worker.submit<Outcome> {
                val tl = timeline ?: return@submit Outcome(null, CutoutProblem.FAILED)
                if (processed == 0 || firstMain < 0) return@submit Outcome(null, CutoutProblem.FAILED)
                if (pendingIndex >= 0) {
                    tl.add(pendingIndex, infer(pendingPixels))
                    pendingIndex = -1
                }
                val t1 = System.nanoTime()
                tl.finish(index - 1)
                steadyNanos += System.nanoTime() - t1
                framePack.close()
                maskPack.close()
                // a person on under 2 % of the picture (on average) = no person, as for a photo
                if (coverage() < 0.02) return@submit Outcome(null, CutoutProblem.NO_PERSON)
                val meta = VideoCutMeta(uri = uri, startMs = plan.startMs, lengthMs = plan.lengthMs, fadeMs = plan.fadeMs, frames = processed, maskW = nw, maskH = nh, previewW = upright?.width ?: pw, previewH = upright?.height ?: ph, videoW = videoW, videoH = videoH, quality = quality)
                val tmp = File(dir, "$META.part")
                tmp.writeText(json.encodeToString(VideoCutMeta.serializer(), meta))
                if (!tmp.renameTo(File(dir, META))) return@submit Outcome(null, CutoutProblem.FAILED)
                Outcome(VideoMatte(dir, meta), null)
            }.get()

        fun problemOf(t: Throwable): CutoutProblem? =
            when {
                cancel.cancelled || t is CancellationException -> throw CancellationException()
                t is OutOfMemoryError || failure is OutOfMemoryError -> CutoutProblem.OUT_OF_MEMORY
                else -> CutoutProblem.FAILED
            }

        fun coverage(): Double = if (runs == 0) 0.0 else coveredSum / runs

        fun runMs(): Long = if (runs == 0) 0 else runNanos / runs / 1_000_000

        fun frameMs(totalMs: Long): Long = if (processed == 0) 0 else totalMs / processed

        fun steadyMs(): String = if (processed == 0) "0" else "%.1f".format(java.util.Locale.ROOT, steadyNanos / 1e6 / processed)

        fun diskKb(): Long = (File(dir, FRAMES).length() + File(dir, MASKS).length()) / 1024

        fun release() {
            cancel.run = null
            executor.shutdown()
            val idle = runCatching { executor.awaitTermination(5, TimeUnit.SECONDS) }.getOrDefault(false)
            framePack.abandon()
            maskPack.abandon()
            // a frame still being worked on (it was told to stop) keeps its memory rather than crash; the collector frees it
            if (!idle) {
                Log.w(TAG, "video cut-out: worker still busy after stop")
                return
            }
            runCatching { session?.close() }
            session = null
            runCatching { runOptions?.close() }
            deflater.end()
            upright?.recycle()
            net?.recycle()
            while (true) raws.poll()?.recycle() ?: break
        }
    }
}

/**
 * A finished video cut-out on the disk (FEATURES.md 22.12): the steady matte of every frame and the small frames of the
 * editor's moving preview, matched to the loop by their time from the part's start. Reads are positional, so the
 * export's drawing threads may read at once; each thread keeps its own working memory.
 */
class VideoMatte internal constructor(val dir: File, val meta: VideoCutMeta) : Closeable {
    private val masks = FramePack.Reader(File(dir, VideoCutout.MASKS))
    private val frames = FramePack.Reader(File(dir, VideoCutout.FRAMES))
    private val plan = VideoCutPlan(meta.startMs, meta.lengthMs, meta.fadeMs)
    @Volatile private var closed = false

    fun covers(uri: String, startMs: Long, lengthMs: Long): Boolean = !closed && meta.covers(uri, startMs, lengthMs)

    private class Scratch(size: Int) {
        var packed = ByteArray(8 * 1024)
        val a = ByteArray(size)
        val b = ByteArray(size)
        val inflater = Inflater()
    }

    private val scratch = ThreadLocal<Scratch>()

    private fun scratch(): Scratch = scratch.get() ?: Scratch(meta.maskW * meta.maskH).also { scratch.set(it) }

    private fun readMask(timeUs: Long, s: Scratch, into: ByteArray): Boolean {
        val i = masks.nearest(timeUs)
        if (i < 0) return false
        if (s.packed.size < masks.length(i)) s.packed = ByteArray(masks.length(i) * 2)
        val n = masks.read(i, s.packed)
        return MatteOps.unpack(s.packed, n, s.inflater, into)
    }

    /**
     * The matte of the frame at [tMs] of the loop ([lengthMs] long, its last [fadeMs] cross-fading into [leadIn] frames
     * before the part, exactly as the video frames are blended). The array belongs to the calling thread until its
     * next call; null when it cannot be read.
     */
    fun matteAt(tMs: Float, lengthMs: Long, fadeMs: Long, leadIn: Int): FrameMatte? {
        if (closed) return null
        return try {
            val s = scratch()
            if (!readMask((tMs * 1000).toLong(), s, s.a)) return null
            val fade = PosterClip.loopFade(tMs, lengthMs, fadeMs, leadIn)
            val k = fade?.let { (it.alpha * 255).roundToInt() } ?: 0
            if (fade != null && k > 0 && readMask(plan.leadInFrameUs(fade.index), s, s.b)) MatteOps.lerp(s.a, s.b, k / 255f, s.a)
            FrameMatte(s.a, meta.maskW, meta.maskH)
        } catch (e: java.io.IOException) {
            null
        }
    }

    /** The editor's moving preview: its frames and their mattes (one thread). */
    fun previewSource(lengthMs: Long, fadeMs: Long): (Double) -> VideoFrame? {
        val leadIn = plan.leadInFrames.takeIf { fadeMs > 0 && meta.fadeMs == fadeMs } ?: 0
        var frame: Bitmap? = null
        var lead: Bitmap? = null
        var buf = ByteArray(64 * 1024)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        fun decode(i: Int, reuse: Bitmap?): Bitmap? {
            val n = frames.length(i)
            if (buf.size < n) buf = ByteArray(n * 2)
            frames.read(i, buf)
            val opts = BitmapFactory.Options().apply {
                inMutable = true
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inBitmap = reuse?.takeIf { !it.isRecycled }
            }
            return try {
                BitmapFactory.decodeByteArray(buf, 0, n, opts)
            } catch (e: IllegalArgumentException) {
                BitmapFactory.decodeByteArray(buf, 0, n, BitmapFactory.Options().apply { inMutable = true })
            }
        }
        return { tMs ->
            if (closed) {
                null
            } else {
                try {
                    val t = (((tMs % lengthMs) + lengthMs) % lengthMs).toFloat()
                    val i = frames.nearest((t * 1000).toLong())
                    val f = if (i >= 0) decode(i, frame) else null
                    if (f != null) {
                        frame = f
                        val fade = PosterClip.loopFade(t, lengthMs, fadeMs, leadIn)
                        val a = fade?.let { (it.alpha * 255).roundToInt() } ?: 0
                        if (fade != null && a > 0) {
                            val j = frames.nearest(plan.leadInFrameUs(fade.index))
                            val l = if (j >= 0) decode(j, lead) else null
                            if (l != null) {
                                lead = l
                                Canvas(f).drawBitmap(l, null, RectF(0f, 0f, f.width.toFloat(), f.height.toFloat()), paint.apply { alpha = a })
                            }
                        }
                        VideoFrame(f, meta.videoW, meta.videoH, matteAt(t, lengthMs, fadeMs, leadIn))
                    } else {
                        null
                    }
                } catch (e: java.io.IOException) {
                    null
                }
            }
        }
    }

    override fun close() {
        closed = true
        masks.close()
        frames.close()
    }
}
