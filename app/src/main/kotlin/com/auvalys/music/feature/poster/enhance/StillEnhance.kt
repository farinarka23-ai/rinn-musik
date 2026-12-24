package com.auvalys.music.feature.poster.enhance

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.auvalys.music.feature.poster.PosterDoc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The enhanced still of the poster's photo or video (FEATURES.md 22.13): what the editor's preview, its moving preview
 * over a photo, and the picture and photo exports draw instead of the plain photo. [update] is called with every change;
 * the work runs in the background on one low-priority thread (the editor stays usable), and [onChanged] (main thread)
 * says when [result] changed.
 * - Tajam / HD: the fast filter ([EnhanceFilter]) at the size the poster shows the photo (at most twice its size).
 * - HD on a small photo: the filter first (at once), then the super-resolution network ([SuperResolution]) with the
 *   progress pill and Batal; Batal keeps the filter's result. The network's result is kept in the session folder, so
 *   it is not made again after the app was killed. A video always gets the filter (the network is far too slow for
 *   its frames, and the still must look like the frames).
 */
class StillEnhance(
    private val context: Context,
    private val scope: CoroutineScope,
    /** The session folder for the network's result, or null. */
    private val folder: () -> File?,
    /** True while something else heavy runs (the cut-out): the network waits for it. */
    private val othersBusy: () -> Boolean,
    private val onChanged: () -> Unit,
) {
    /** 0..1 while a long enhance runs (the pill), else null. */
    var progress by mutableStateOf<Float?>(null)
        private set

    /** The enhanced still, or null (none, or not ready yet). */
    private var result: Bitmap? = null
    private var resultSource: Bitmap? = null

    /** The enhanced still of [source] when it is ready, else null (the plain photo shows). */
    fun resultFor(source: Bitmap?): Bitmap? = result?.takeIf { source != null && resultSource === source && !it.isRecycled }

    /** What [result] is. */
    private var made: Want? = null
    private var wanted: Want? = null
    private var job: Job? = null
    private var cancel: SuperResolution.Cancel? = null

    /** Batal on the network: the same photo and size do not start it again by themselves. */
    private var declined: Want? = null

    private val worker = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "poster-enhance").apply { isDaemon = true } }.asCoroutineDispatcher()

    /** What should be shown: the level and the size for [source]; [aiIn] = the network's input size, or null. */
    private data class Want(val source: Bitmap, val level: EnhanceLevel, val outW: Int, val outH: Int, val ai: Pair<Int, Int>?) {
        fun close(o: Want?): Boolean =
            o != null && o.source === source && o.level == level && o.ai == ai &&
                abs(o.outW - outW) <= max(8, outW / 10) && abs(o.outH - outH) <= max(8, outH / 10)
    }

    /** The photo (or video still) [source] of [doc] is shown; [video]: it is a video's frame. */
    fun update(source: Bitmap?, doc: PosterDoc, video: Boolean) {
        val level = doc.photo.enhance
        if (source == null || source.isRecycled || level == EnhanceLevel.OFF) {
            if (job != null || result != null || wanted != null) {
                stop()
                wanted = null
                made = null
                result = null
                resultSource = null
                onChanged()
            }
            return
        }
        val w = source.width
        val h = source.height
        val display = EnhanceGeometry.displayScale(doc, w, h, w, 1f)
        val ai = if (level == EnhanceLevel.HD && !video && SuperResolution.supported) SuperResolution.inputSize(w, h, display, AI_MAX_PIXELS) else null
        val k =
            if (ai != null) {
                // the network's whole picture (4 times its input), at most 2048 px: the same for any zoom or shape, so
                // moving the photo never makes it again
                min(SuperResolution.SCALE.toFloat() * ai.first / w, MAX_SIDE / max(w, h).toFloat()).coerceAtLeast(1f)
            } else {
                EnhanceGeometry.upscale(display, w, h)
            }
        val want = Want(source, level, max(2, (w * k).roundToInt()), max(2, (h * k).roundToInt()), ai)
        if (want.close(wanted)) return
        wanted = want
        if (want.close(made)) {
            stop()
            return
        }
        stop()
        job = scope.launch { make(want) }
    }

    private suspend fun make(want: Want) {
        // a quick series of changes (a slider) makes only the last one
        delay(250)
        val t0 = SystemClock.elapsedRealtime()
        val slow = scope.launch {
            delay(400)
            if (progress == null) progress = 0f
        }
        val filtered =
            try {
                withContext(worker) { filter(want) }
            } catch (e: OutOfMemoryError) {
                null
            } finally {
                slow.cancel()
            }
        if (wanted !== want) return
        if (filtered != null) {
            Log.i(TAG, "enhance ${want.level} still ${want.source.width}x${want.source.height} -> ${want.outW}x${want.outH} in ${SystemClock.elapsedRealtime() - t0} ms")
            show(filtered, want.copy(ai = null))
        }
        val ai = want.ai
        if (ai == null || want.close(declined)) {
            progress = null
            if (filtered != null) made = want
            return
        }
        // the network, after the cut-out (both at once are too much for a weak phone)
        progress = 0f
        while (othersBusy()) delay(300)
        val cached = withContext(worker) { readCache(want) }
        val net =
            cached ?: run {
                val c = SuperResolution.Cancel()
                cancel = c
                try {
                    withContext(worker) {
                        val input = if (ai.first == want.source.width && ai.second == want.source.height) want.source else Bitmap.createScaledBitmap(want.source, ai.first, ai.second, true)
                        try {
                            SuperResolution.run(context, input, want.outW, want.outH, c) { p -> scope.launch { if (cancel === c && !c.cancelled) progress = p } }
                        } finally {
                            if (input !== want.source) input.recycle()
                        }
                    }.also { b -> withContext(worker) { writeCache(want, b) } }
                } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                    null
                } catch (e: OutOfMemoryError) {
                    Log.w(TAG, "enhance HD out of memory")
                    null
                } catch (t: Throwable) {
                    Log.w(TAG, "enhance HD failed", t)
                    null
                } finally {
                    if (cancel === c) cancel = null
                }
            }
        if (wanted !== want) {
            if (net != null && net !== result) net.recycle()
            return
        }
        progress = null
        made = want
        if (net != null) {
            Log.i(TAG, "enhance HD still ${want.source.width}x${want.source.height} -> ${want.outW}x${want.outH} ready after ${SystemClock.elapsedRealtime() - t0} ms" + (if (cached != null) " (kept from before)" else ""))
            show(net, want)
        }
    }

    private fun filter(want: Want): Bitmap? {
        val params = FilterParams.of(want.level) ?: return null
        val out = Bitmap.createBitmap(want.outW, want.outH, Bitmap.Config.ARGB_8888)
        EnhanceFilter(params).run(BitmapPixels(want.source), BitmapPixels(out))
        return out
    }

    private fun show(b: Bitmap, what: Want) {
        // the old picture may still be in a render: the collector frees it
        result = b
        resultSource = what.source
        onChanged()
    }

    /** Batal on the pill: stops the network; the filter's picture stays. */
    fun cancel() {
        val w = wanted
        cancel?.cancel()
        if (w?.ai != null) declined = w
        progress = null
        // what is shown now counts as done for this photo
        made = w
    }

    private fun stop() {
        cancel?.cancel()
        cancel = null
        job?.cancel()
        job = null
        progress = null
    }

    fun release() {
        stop()
        worker.close()
    }

    // ---- the network's result in the session folder --------------------------------------------------------------

    private fun key(want: Want): String = "${System.identityHashCode(want.source)}|${want.source.width}x${want.source.height}|${want.outW}x${want.outH}|${want.ai}|${sourceStamp(want.source)}"

    /** A cheap fingerprint of the photo's pixels (a 16 x 16 sample), so a kept result fits only the same photo. */
    private fun sourceStamp(b: Bitmap): Int {
        var h = 17
        for (y in 0 until 16) for (x in 0 until 16) h = 31 * h + b.getPixel(x * (b.width - 1) / 15, y * (b.height - 1) / 15)
        return h
    }

    private fun readCache(want: Want): Bitmap? {
        val dir = folder() ?: return null
        val keyFile = File(dir, "enhance-hd.txt")
        val pic = File(dir, "enhance-hd.jpg")
        if (!keyFile.isFile || !pic.isFile) return null
        val stored = runCatching { keyFile.readText() }.getOrNull() ?: return null
        // the identity part differs after a restart: compare the rest
        if (stored.substringAfter('|') != key(want).substringAfter('|')) return null
        return runCatching { BitmapFactory.decodeFile(pic.absolutePath, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }) }.getOrNull()
            ?.takeIf { it.width == want.outW && it.height == want.outH }
    }

    private fun writeCache(want: Want, b: Bitmap) {
        val dir = folder() ?: return
        runCatching {
            val tmp = File(dir, "enhance-hd.jpg.part")
            FileOutputStream(tmp).use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            File(dir, "enhance-hd.jpg").delete()
            tmp.renameTo(File(dir, "enhance-hd.jpg"))
            File(dir, "enhance-hd.txt").writeText(key(want))
        }
    }

    companion object {
        private const val TAG = "AuvalysPoster"

        /** The network's input at most (larger photos are shrunk first): about a minute on a weak phone. */
        const val AI_MAX_PIXELS = 300_000

        /** The enhanced photo's long side at most (the photo's own limit). */
        const val MAX_SIDE = 2048f
    }
}
