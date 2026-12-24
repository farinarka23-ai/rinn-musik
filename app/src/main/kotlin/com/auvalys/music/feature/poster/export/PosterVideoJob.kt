package com.auvalys.music.feature.poster.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import com.auvalys.music.AppGraph
import com.auvalys.music.feature.poster.Background
import com.auvalys.music.feature.poster.PosterDoc
import com.auvalys.music.feature.poster.PosterSound
import com.auvalys.music.feature.poster.motion.PosterMotion
import com.auvalys.music.feature.poster.render.PhotoLayer
import com.auvalys.music.feature.poster.render.PosterRenderer
import com.auvalys.music.feature.poster.render.PosterScene
import com.auvalys.music.feature.poster.render.RenderInput
import com.auvalys.music.feature.poster.render.SceneMode
import com.auvalys.music.feature.poster.render.VideoFrame
import com.auvalys.music.feature.share.video.VideoMaker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * One moving poster export (FEATURES.md 22.12): the poster's loop as an MP4 made by the shared [VideoMaker] at the
 * chosen size class and frame rate ([VideoQuality]), every frame drawn by the same [PosterScene] as the editor (the
 * glass, the light, the floating cards) on several threads ([FrameFarm]). Over a video the part's frames are read
 * beside the export ([VideoFrames]) and each poster frame draws the video's frame of its moment as the background (a
 * 30 fps video in a 60 fps export shows each frame twice); the loop's last 0.4 s cross-fade into the frames just before
 * the part, so the end flows into the start. Prepare with [prepare] (off the main thread), then [start] and maybe
 * [cancel] on the main thread.
 */
class PosterVideoJob(
    private val context: Context,
    private val graph: AppGraph,
    private val doc: PosterDoc,
    private val input: RenderInput,
    /** The size class: the video's short side (720, 1080 or 1440). */
    sizeClass: Int,
    /** Frames a second (24, 30 or 60). */
    val fps: Int,
    /** Where the song plays now when it is the poster's song (ms), else -1. */
    private val playingMs: Long,
    private val out: File,
    /** The video's cut-out person (its matte per frame), or null. */
    private val matte: com.auvalys.music.feature.poster.cutout.VideoMatte? = null,
    /** The bitrate (bit/s), or null for the quality's own ([VideoQuality.bitrate]). */
    bitrate: Int? = null,
) {
    val lengthMs: Long = PosterClip.length(doc.motion.lengthSec, doc.video?.durationMs) * 1000L
    val size: Pair<Int, Int> = VideoQuality.size(doc.shape, sizeClass)
    val bitrate: Int = bitrate ?: VideoQuality.bitrate(size.first, size.second, fps)
    private val renderer = PosterRenderer()
    private var leadIn: List<Bitmap> = emptyList()
    private var fadeMs = 0L
    private var job: VideoMaker.Job? = null
    private var spec: VideoMaker.Spec? = null
    private var frames: VideoFrames? = null

    val progress: Float get() = job?.progress ?: 0f

    /** The sound it will have. */
    val sound: PosterSound = PosterClip.sound(doc.motion.sound, doc.video != null, doc.video?.hasAudio == true)

    /** Builds the drawing, starts reading the video's frames and reads the frames for the loop's cross-fade (a background thread). */
    suspend fun prepare() {
        val (w, h) = size
        val video = doc.video
        val videoShown = video != null && doc.background == Background.ORIGINAL
        // the cut-out person comes from the video frames, also in front of another background style
        val person = video != null && matte != null
        val t0 = SystemClock.elapsedRealtime()
        // the motion is a function of time; its frame number only picks the film grain, which changes 12-15 times a second
        val motion = PosterMotion(lengthMs, doc.cards, doc.w, doc.h, VideoQuality.grainRate(fps), PosterMotion.backgroundMoves(doc, input.photo != null))
        val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3)
        var reader: VideoFrames? = null
        var captureInfo = "none"
        val videoStart = video?.let { PosterClip.videoStart(it.startMs, lengthMs, it.durationMs) } ?: 0L
        if (video != null && (videoShown || person)) {
            val uri = Uri.parse(video.uri)
            // the frames are read at the size the poster shows them (not more than the video)
            val photo = input.photo
            val (dw, dh) =
                if (photo != null) {
                    val r = renderer.photoRect(doc, PhotoLayer(photo.bitmap, video.width, video.height))
                    (r.width() * w / doc.w) to (r.height() * h / doc.h)
                } else {
                    w.toFloat() to h.toFloat()
                }
            val (cw, ch) = PosterClip.captureSize(video.width, video.height, dw, dh, (max(w, h) * 1.5f).roundToInt())
            // the enhance (FEATURES.md 22.13) runs on the graphics chip in the reader's chain before the read-back and may
            // upscale the frames: each video frame is enhanced once, whatever the export's fps
            val enhance = com.auvalys.music.feature.poster.enhance.EnhanceGl.forExport(doc, w / doc.w.toFloat())
            val big = enhance?.let { com.auvalys.music.feature.poster.enhance.EnhanceGl.exportSize(doc, video.width, video.height, video.width, video.height, w / doc.w.toFloat()) }?.takeIf { it.width > cw }
            val rw = big?.width ?: cw
            val rh = big?.height ?: ch
            fadeMs = PosterClip.loopFadeMs(videoStart)
            val info = VideoSource.Info(video.durationMs, video.width, video.height, 0, video.hasAudio)
            leadIn = withContext(Dispatchers.IO) { VideoSource.leadIn(context, uri, videoStart, fadeMs, max(2, cw / 2), max(2, ch / 2), info) }
            if (leadIn.isEmpty()) fadeMs = 0
            reader = VideoFrames(context, uri, videoStart, videoStart + lengthMs, rw, rh, fps, VideoFrames.capacity(threads, rw, rh), listOfNotNull(enhance)) { frame, timeUs -> loopBlend(frame, timeUs / 1000f) }
            captureInfo = "${rw}x$rh from $videoStart" + if (enhance != null) " (enhance ${doc.photo.enhance} on the graphics chip)" else ""
        }
        val vmSound =
            when (sound) {
                PosterSound.SONG -> {
                    val song = doc.songs.getOrNull(doc.motion.songIndex) ?: doc.songs.first()
                    val songMs = (song.durationSec ?: 0) * 1000L
                    val start = PosterClip.songStart(doc.motion.songStartMs, playingMs, lengthMs, songMs)
                    VideoMaker.Sound.Song(song.id, start, start + lengthMs)
                }
                PosterSound.VIDEO -> VideoMaker.Sound.Video(Uri.parse(video!!.uri), videoStart, videoStart + lengthMs)
                PosterSound.NONE -> VideoMaker.Sound.None
            }
        val mode = if (videoShown) SceneMode.VIDEO_EXPORT else SceneMode.MOTION
        val frameCount = (lengthMs * fps / 1000).toInt()
        val toScene: ((VideoFrames.Frame) -> VideoFrame)? =
            if (reader != null && video != null) ({ f -> VideoFrame(background(f.bitmap, f.timeUs / 1000f), video.width, video.height, matteAt(f.timeUs / 1000f)) }) else null
        val farm = FrameFarm(threads, frameCount, fps, w, h, motion, reader, toScene) { PosterScene(renderer, doc, input, w, h, full = true, lite = false, mode = mode) }
        frames = reader
        reader?.start()
        val painter =
            object : VideoMaker.FramePainter {
                private var released = false

                override fun draw(canvas: Canvas, tMs: Float) {
                    val b = farm.take((tMs * fps / 1000f).roundToInt())
                    canvas.drawBitmap(b, 0f, 0f, null)
                    farm.give(b)
                }

                override fun release() {
                    if (released) return
                    released = true
                    farm.stop()
                    Log.i("AuvalysPoster", "video frames on $threads threads: ${farm.timing()}")
                    reader?.let { Log.i("AuvalysPoster", it.timing()) }
                    if (matteReads > 0) Log.i("AuvalysCutout", "video export with cut-out: matte read ${matteNanos / matteReads / 10_000 / 100.0} ms/frame over $matteReads frames, the person and its shadow are in glints+person")
                    reader?.stop()
                    renderer.clear()
                    leadIn.forEach { it.recycle() }
                    leadIn = emptyList()
                }
            }
        spec = VideoMaker.Spec(w, h, lengthMs, painter, vmSound, fps, bitrate)
        Log.i(
            "AuvalysPoster",
            "video export prepared in ${SystemClock.elapsedRealtime() - t0} ms: ${w}x$h $fps fps ${bitrate / 1000} kbit/s, $lengthMs ms, $sound, $threads drawing threads, " +
                "video $captureInfo, loop fade $fadeMs ms; encoders ${VideoQuality.Encoders.describe()}",
        )
    }

    /**
     * The one place where a decoded frame of the video background is handed to the scene: on the drawing thread, for
     * each poster frame that shows it (at 60 fps over a 30 fps video twice). [frame] is upright at the size it is read,
     * already with the loop's cross-fade, and shared with the other drawing threads (read it, do not change it); [tMs]
     * is its time from the part's start. Returns what the scene draws: [frame] itself, or a picture this thread keeps
     * until its next frame.
     */
    private fun background(frame: Bitmap, tMs: Float): Bitmap = frame

    @Volatile private var matteNanos = 0L
    @Volatile private var matteReads = 0

    /** The cut-out person's matte for the video frame of [tMs] (cross-faded at the loop's end like the frame), or null. */
    private fun matteAt(tMs: Float): com.auvalys.music.feature.poster.render.FrameMatte? {
        val m = matte ?: return null
        val t0 = System.nanoTime()
        val fm = m.matteAt(tMs, lengthMs, fadeMs, leadIn.size)
        synchronized(this) {
            matteNanos += System.nanoTime() - t0
            matteReads++
        }
        return fm
    }

    /**
     * The end of the loop cross-fades into the frames just before the part, so the last frame flows into the first. On
     * the reading thread, once per decoded frame (in place, before any drawing thread sees it).
     */
    private fun loopBlend(frame: Bitmap, tMs: Float): Bitmap {
        val fade = PosterClip.loopFade(tMs, lengthMs, fadeMs, leadIn.size) ?: return frame
        val a = (fade.alpha * 255).roundToInt()
        if (a <= 0) return frame
        Canvas(frame).drawBitmap(leadIn[fade.index], null, RectF(0f, 0f, frame.width.toFloat(), frame.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = a })
        return frame
    }

    /** Starts the export (main thread); [onDone] with the MP4 and the time it took, or [onError]. */
    fun start(onDone: (File, Long) -> Unit, onError: (Exception) -> Unit) {
        val s = spec ?: error("not prepared")
        job = VideoMaker.Job(context, graph, s, out, onDone, onError).also { it.start() }
    }

    fun cancel() {
        val j = job
        // a running job releases its painter itself; a prepared one that never started is released here
        if (j != null) j.cancel() else spec?.painter?.let { runCatching { it.release() } }
        job = null
        if (spec == null) {
            frames?.stop()
            leadIn.forEach { it.recycle() }
        }
        spec = null
    }
}
