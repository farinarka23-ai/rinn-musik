package com.auvalys.music.feature.poster.enhance

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import com.auvalys.music.feature.poster.PosterDoc
import com.auvalys.music.feature.poster.render.PosterRenderer
import com.auvalys.music.feature.poster.render.VideoFrame
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A Bitmap (opaque ARGB_8888) as [Pixels]. */
internal class BitmapPixels(private val bitmap: Bitmap) : Pixels {
    override val width: Int get() = bitmap.width
    override val height: Int get() = bitmap.height

    override fun read(dst: IntArray, x: Int, y: Int, w: Int, h: Int) = bitmap.getPixels(dst, 0, w, x, y, w, h)

    override fun write(src: IntArray, x: Int, y: Int, w: Int, h: Int) = bitmap.setPixels(src, 0, w, x, y, w, h)
}

/** Where and how big the enhanced picture is drawn (FEATURES.md 22.13). */
object EnhanceGeometry {
    /** No upscale for less than this (the drawing's own scaling is fine there). */
    private const val MIN_UP = 1.1f

    /** At most twice the size, and at most this many pixels for the whole upscaled picture. */
    private const val MAX_UP = 2f
    private const val MAX_PIXELS = 2_400_000f

    /** The renderer's placing maths only (no caches are used). */
    private val placer by lazy { PosterRenderer() }

    /**
     * How many output pixels one pixel of a [bmpW]-wide picture of a [fullW] x [fullH] photo or video covers on the
     * poster, where the poster is drawn [outScale] output pixels per poster pixel.
     */
    fun displayScale(doc: PosterDoc, fullW: Int, fullH: Int, bmpW: Int, outScale: Float): Float {
        val p = doc.photo
        val rot = ((p.rotation % 360) + 360) % 360
        val rw = if (rot % 180 == 0) fullW else fullH
        val rh = if (rot % 180 == 0) fullH else fullW
        val base = max(doc.w / rw.toFloat(), doc.h / rh.toFloat())
        return base * p.zoom * fullW / bmpW.toFloat() * outScale
    }

    /** The upscale of the fast filter for a [bmpW] x [bmpH] picture shown at [display] (1 = none). */
    fun upscale(display: Float, bmpW: Int, bmpH: Int): Float {
        if (display < MIN_UP) return 1f
        val byPixels = sqrt(MAX_PIXELS / (bmpW.toFloat() * bmpH))
        return min(display, min(MAX_UP, byPixels)).coerceAtLeast(1f)
    }

    /**
     * The part of the upscaled picture ([outW] x [outH], made from a [bmpW] x [bmpH] picture) that the poster can show
     * at rest (its motion only zooms in from there), with a margin for the background's blur; null = all of it.
     */
    fun visible(doc: PosterDoc, fullW: Int, fullH: Int, bmpW: Int, bmpH: Int, outW: Int, outH: Int): IntArray? {
        val m = placer.photoMatrix(doc, fullW, fullH, bmpW, bmpH)
        val inv = Matrix()
        if (!m.invert(inv)) return null
        val r = RectF(0f, 0f, doc.w.toFloat(), doc.h.toFloat())
        inv.mapRect(r)
        // 40 poster px (the background's blur reaches 36) and 4 % of the picture
        val posterPerPx = m.mapRadius(1f).coerceAtLeast(1e-3f)
        val margin = 40f / posterPerPx + 0.04f * max(bmpW, bmpH)
        r.inset(-margin, -margin)
        val kx = outW / bmpW.toFloat()
        val ky = outH / bmpH.toFloat()
        val x0 = (r.left * kx).toInt().coerceIn(0, outW)
        val y0 = (r.top * ky).toInt().coerceIn(0, outH)
        val x1 = kotlin.math.ceil(r.right * kx).toInt().coerceIn(x0, outW)
        val y1 = kotlin.math.ceil(r.bottom * ky).toInt().coerceIn(y0, outH)
        if (x0 == 0 && y0 == 0 && x1 == outW && y1 == outH) return null
        return intArrayOf(x0, y0, x1, y1)
    }
}

/**
 * The CPU enhance of video frames as they come (FEATURES.md 22.13), for the editor's moving preview of a video with its
 * cut-out (which draws the kept frames itself): every frame goes to [apply] and comes back enhanced and upscaled; the
 * scene places it like the frame (same video size, so the person's matte still fits). Each thread has its own filter
 * and output picture, reused frame after frame: the picture [apply] returns is valid until that thread's next call.
 * Only the part the poster shows is worked on. [release] frees the pictures and logs the cost. (The export's frames
 * go through the same steps on the graphics chip, [EnhanceGl]: on the CPU they cost about 0.9 s a frame.)
 */
class FrameEnhancer(
    private val doc: PosterDoc,
    /** Output pixels per poster pixel (the video's width / the poster's). */
    private val outScale: Float,
    /** Where the timing goes in the log. */
    private val what: String,
    /** Used from several threads (each gets its own filter and picture); else from one thread only. */
    private val threads: Boolean = true,
    /** Upscale to the shown size (else the frames keep their size: the preview's cheaper way). */
    private val upscale: Boolean = true,
) {
    private val params = FilterParams.of(doc.photo.enhance)
    private val fullW = doc.video?.width ?: 0
    private val fullH = doc.video?.height ?: 0

    /** False when the level is Mati (then [apply] gives the frame back as it is). */
    val active: Boolean get() = params != null && fullW > 0 && fullH > 0

    private class Worker(val filter: EnhanceFilter) {
        var out: Bitmap? = null
        var key = 0L
        var region: IntArray? = null
    }

    private val local = ThreadLocal<Worker>()
    private var single: Worker? = null
    private val workers = java.util.Collections.synchronizedList(ArrayList<Worker>())
    private val nanos = java.util.concurrent.atomic.AtomicLong()
    private val frames = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var sizes = ""

    fun apply(frame: Bitmap): Bitmap {
        val p = params ?: return frame
        if (!active) return frame
        val w =
            if (threads) {
                local.get() ?: Worker(EnhanceFilter(p)).also {
                    local.set(it)
                    workers += it
                }
            } else {
                single ?: Worker(EnhanceFilter(p)).also { single = it }
            }
        val bw = frame.width
        val bh = frame.height
        val key = (bw.toLong() shl 32) or bh.toLong()
        if (w.key != key || w.out == null || w.out!!.isRecycled) {
            val k = if (upscale) EnhanceGeometry.upscale(EnhanceGeometry.displayScale(doc, fullW, fullH, bw, outScale), bw, bh) else 1f
            val ow = max(2, (bw * k).roundToInt())
            val oh = max(2, (bh * k).roundToInt())
            w.out?.recycle()
            w.out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLACK) }
            w.region = EnhanceGeometry.visible(doc, fullW, fullH, bw, bh, ow, oh)
            w.key = key
            sizes = "${bw}x$bh -> ${ow}x$oh" + (w.region?.let { r -> " (shown ${r[2] - r[0]}x${r[3] - r[1]})" } ?: "")
        }
        val out = w.out!!
        val t0 = SystemClock.elapsedRealtimeNanos()
        w.filter.run(BitmapPixels(frame), BitmapPixels(out), w.region)
        nanos.addAndGet(SystemClock.elapsedRealtimeNanos() - t0)
        if (frames.incrementAndGet() % 120 == 0 && !threads) Log.i(TAG, "enhance $what: ${timing()}")
        return out
    }

    /** Average cost so far, for the log. */
    fun timing(): String {
        val n = frames.get()
        return if (n == 0) "no frames" else "${doc.photo.enhance} $sizes: ${(nanos.get() / n / 10_000) / 100.0} ms/frame over $n frames"
    }

    fun release() {
        if (frames.get() > 0) Log.i(TAG, "enhance $what: ${timing()}")
        synchronized(workers) {
            workers.forEach { it.out?.recycle(); it.out = null }
            workers.clear()
        }
    }

    companion object {
        const val TAG = "AuvalysPoster"

        /**
         * The editor's moving preview of a video with its cut-out (it draws the kept frames itself, one thread): every
         * frame [frames] gives is enhanced for a preview [previewW] wide. Not released: its one picture goes with it.
         */
        fun forPreview(doc: PosterDoc, previewW: Int, frames: (Double) -> VideoFrame?): (Double) -> VideoFrame? {
            // the kept frames are about the preview's size: cleaned and sharpened at their size (no upscale), so a
            // frame costs a few tens of ms
            val e = FrameEnhancer(doc, previewW / doc.w.toFloat(), "preview", threads = false, upscale = false).takeIf { it.active } ?: return frames
            return { t -> frames(t)?.let { f -> VideoFrame(e.apply(f.bitmap), f.fullW, f.fullH, f.matte) } }
        }
    }
}
