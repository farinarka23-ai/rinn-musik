package com.auvalys.music.feature.poster.motion

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.auvalys.music.feature.poster.PosterDoc
import com.auvalys.music.feature.poster.render.PosterRenderer
import com.auvalys.music.feature.poster.render.PosterScene
import com.auvalys.music.feature.poster.render.RenderInput
import com.auvalys.music.feature.poster.render.SceneMode
import com.auvalys.music.feature.poster.render.VideoFrame

/**
 * The editor's moving preview (FEATURES.md 22.12): a thread draws the poster's frames with the same scene the export
 * uses, at the preview's size, about 30 times a second (fewer on a slow phone; the motion keeps its pace because every
 * frame is drawn for the time it is shown), and hands each finished frame to [onFrame] on the main thread. Three
 * pictures take turns, so the one on screen is never drawn into. [show] with null stops it (the still shows again).
 */
class MotionPreview(private val renderer: PosterRenderer, private val onFrame: (Frame?) -> Unit) {
    /**
     * What to animate. A new request (another document) rebuilds the scene. [frames] gives the video frame (with the
     * cut-out person's matte) for a time of the loop, when the preview draws the video itself (a video with a cut-out).
     */
    class Request(
        val doc: PosterDoc,
        val input: RenderInput,
        val width: Int,
        val height: Int,
        val lite: Boolean,
        val mode: SceneMode,
        val lengthMs: Long,
        val frames: ((Double) -> VideoFrame?)? = null,
    )

    /**
     * A frame on screen and the background's place in it; [videoUnder]: the video plays under it on screen and moves
     * the same way (else the frame shows the video itself, or there is none).
     */
    class Frame(val image: ImageBitmap, val pose: MotionPose, val lengthMs: Long, val videoUnder: Boolean)

    private val lock = Object()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var wanted: Request? = null
    @Volatile private var released = false
    private var shown = false
    private val thread = Thread(::loop, "poster-motion").apply { isDaemon = true; start() }

    /** Starts (or changes) the moving preview; null stops it. */
    fun show(request: Request?) {
        synchronized(lock) {
            if (request === wanted) return
            wanted = request
            lock.notifyAll()
        }
    }

    fun release() {
        synchronized(lock) {
            released = true
            wanted = null
            lock.notifyAll()
        }
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY + 2)
        var scene: PosterScene? = null
        var builtFor: Request? = null
        var motion: PosterMotion? = null
        var startedAt = 0L
        val buffers = arrayOfNulls<Bitmap>(3)
        var next = 0
        while (!released) {
            val req = wanted
            if (req == null) {
                scene?.release()
                scene = null
                builtFor = null
                if (shown) {
                    shown = false
                    main.post { if (wanted == null) onFrame(null) }
                }
                synchronized(lock) { if (wanted == null && !released) lock.wait() }
                continue
            }
            try {
                if (builtFor !== req || scene == null) {
                    scene?.release()
                    val t0 = SystemClock.uptimeMillis()
                    scene = PosterScene(renderer, req.doc, req.input, req.width, req.height, full = false, lite = req.lite, mode = req.mode)
                    motion = PosterMotion(req.lengthMs, req.doc.cards, req.doc.w, req.doc.h, background = PosterMotion.backgroundMoves(req.doc, req.input.photo != null))
                    builtFor = req
                    startedAt = SystemClock.uptimeMillis()
                    Log.i("AuvalysPoster", "moving preview ready in ${startedAt - t0} ms (${req.width}x${req.height}, ${req.mode})")
                }
                val frameStart = SystemClock.uptimeMillis()
                val t = (frameStart - startedAt).toDouble()
                // the motion eases in over the first second (frame 0 is the still, so nothing jumps)
                val ease = (t / 1000.0).coerceIn(0.0, 1.0).let { (it * it * (3 - 2 * it)).toFloat() }
                val pose = motion!!.pose(t, ease)
                val buf = buffers[next]?.takeIf { it.width == req.width && it.height == req.height && !it.isRecycled }
                    // never recycled here: the screen may still be drawing an older one (the collector frees them)
                    ?: Bitmap.createBitmap(req.width, req.height, Bitmap.Config.ARGB_8888).also { buffers[next] = it }
                next = (next + 1) % buffers.size
                // a video drawn by the preview itself: the frame of this moment of the loop (not eased: it is real time)
                scene.draw(buf, pose, req.frames?.invoke(t))
                if (scene.frames % 120 == 0) Log.i("AuvalysPoster", "moving preview ${req.width}x${req.height}: ${scene.timing()}")
                if (wanted === req) {
                    val frame = Frame(buf.asImageBitmap(), pose, req.lengthMs, req.mode == SceneMode.VIDEO_PREVIEW)
                    shown = true
                    main.post { if (wanted === req) onFrame(frame) }
                }
                val took = SystemClock.uptimeMillis() - frameStart
                val wait = FRAME_MS - took
                if (wait > 0) synchronized(lock) { if (wanted === req && !released) lock.wait(wait) }
            } catch (e: OutOfMemoryError) {
                Log.w("AuvalysPoster", "moving preview out of memory")
                scene?.release()
                scene = null
                builtFor = null
                renderer.clear()
                synchronized(lock) { if (wanted === req) wanted = null }
            } catch (t: Throwable) {
                Log.w("AuvalysPoster", "moving preview failed", t)
                scene?.release()
                scene = null
                builtFor = null
                synchronized(lock) { if (wanted === req) wanted = null }
            }
        }
        scene?.release()
        main.post { onFrame(null) }
    }

    private companion object {
        const val FRAME_MS = 33L
    }
}
