package com.auvalys.music.feature.poster.export

import android.graphics.Bitmap
import android.os.Process
import android.util.Log
import com.auvalys.music.feature.poster.motion.PosterMotion
import com.auvalys.music.feature.poster.render.PosterScene
import com.auvalys.music.feature.poster.render.VideoFrame

/**
 * Draws the frames of a moving poster on several threads at once (FEATURES.md 22.12): the frames do not depend on each
 * other, so [threads] workers, each with its own scene, draw ahead of the encoder (at most a few frames), and [take]
 * hands them out in order. Frame i shows the moment i / [fps] s of the loop. Over a video, [video] gives each frame the
 * video's frame of that moment ([videoFrame] turns it into the scene's, with its cut-out matte) and is told which
 * moments are no longer needed, so it keeps only a few frames.
 */
class FrameFarm(
    private val threads: Int,
    private val frameCount: Int,
    private val fps: Int,
    private val width: Int,
    private val height: Int,
    private val motion: PosterMotion,
    private val video: VideoFrames? = null,
    private val videoFrame: ((VideoFrames.Frame) -> VideoFrame)? = null,
    makeScene: () -> PosterScene,
) {
    private val lock = Object()
    private val ready = HashMap<Int, Bitmap>()
    private val pool = ArrayList<Bitmap>()
    @Volatile private var wanted = 0
    @Volatile private var stopped = false
    private var failure: Throwable? = null
    private val scenes = arrayOfNulls<PosterScene>(threads)

    /** The frame each worker draws now or next (Int.MAX_VALUE when done): no frame before the smallest is needed. */
    private val current = IntArray(threads) { it }
    private val workers =
        List(threads) { k ->
            Thread({ work(k, makeScene) }, "poster-frames-$k").apply {
                isDaemon = true
                start()
            }
        }

    /** The moment of frame [i] (µs). */
    private fun timeUs(i: Int): Long = i * 1_000_000L / fps

    private fun work(k: Int, makeScene: () -> PosterScene) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE)
        try {
            val scene = makeScene()
            scenes[k] = scene
            var i = k
            while (!stopped && i < frameCount) {
                synchronized(lock) { while (!stopped && i > wanted + threads + 1) lock.wait() }
                if (stopped) break
                val bmp = synchronized(lock) { pool.removeLastOrNull() } ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val tUs = timeUs(i)
                val vf = video?.acquire(tUs)
                try {
                    scene.draw(bmp, motion.pose(tUs / 1000.0), vf?.let { videoFrame!!(it) })
                } finally {
                    vf?.let { video!!.release(it) }
                }
                synchronized(lock) {
                    ready[i] = bmp
                    current[k] = i + threads
                    lock.notifyAll()
                }
                i += threads
                advanceVideo()
            }
        } catch (t: Throwable) {
            if (!stopped) Log.w("AuvalysPoster", "frame worker $k failed", t)
            synchronized(lock) {
                failure = t
                lock.notifyAll()
            }
        } finally {
            synchronized(lock) { current[k] = Int.MAX_VALUE }
            advanceVideo()
        }
    }

    /** Tells the video which moments are still to come. */
    private fun advanceVideo() {
        val v = video ?: return
        val low = synchronized(lock) { current.min() }
        if (low < frameCount) v.advance(timeUs(low))
    }

    /** The frame at [index] (waits until it is drawn); give it back with [give] once used. */
    fun take(index: Int): Bitmap {
        val i = index.coerceIn(0, frameCount - 1)
        synchronized(lock) {
            if (i > wanted) wanted = i
            lock.notifyAll()
            val deadline = System.currentTimeMillis() + 60_000
            while (true) {
                ready.remove(i)?.let { return it }
                failure?.let { throw IllegalStateException("frame drawing failed", it) }
                check(!stopped && System.currentTimeMillis() < deadline) { "frame $i not drawn" }
                lock.wait(200)
            }
        }
    }

    fun give(b: Bitmap) {
        synchronized(lock) { if (pool.size < threads + 2) pool += b else b.recycle() }
    }

    /** Per-part drawing times of the first worker's scene (for the log). */
    fun timing(): String = scenes.firstOrNull()?.timing() ?: ""

    /** Stops the workers and frees the frames; the video's own frames are freed by its owner afterwards. */
    fun stop() {
        synchronized(lock) {
            stopped = true
            lock.notifyAll()
        }
        // a worker waiting for a video frame wakes up
        video?.interrupt()
        workers.forEach { runCatching { it.join(3_000) } }
        scenes.forEach { it?.release() }
        synchronized(lock) {
            ready.values.forEach { it.recycle() }
            ready.clear()
            pool.forEach { it.recycle() }
            pool.clear()
        }
    }
}
