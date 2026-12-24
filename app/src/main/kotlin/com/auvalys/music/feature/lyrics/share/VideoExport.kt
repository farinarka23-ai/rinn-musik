package com.auvalys.music.feature.lyrics.share

import android.content.Context
import android.graphics.Canvas
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.source.MediaSource
import com.auvalys.music.AppGraph
import com.auvalys.music.BuildConfig
import com.auvalys.music.feature.share.video.VideoMaker
import java.io.File

/**
 * The lyrics share video (FEATURES.md 16.12) made by the app's shared video maker ([VideoMaker]): every frame drawn by
 * [VideoRenderer] over a still image track, the song clipped to the [ClipRange] with a short fade in and out.
 */
object VideoExport {
    const val FPS = VideoMaker.FPS

    /** The video size: 720x1280 when the performance mode says so ("Kualitas video bagikan"), else 1080x1920. */
    fun size(context: Context): Pair<Int, Int> {
        forcedHeight(context)?.let { return VideoRenderer.sizeFor(it == 720) }
        return VideoRenderer.sizeFor(!com.auvalys.music.feature.performance.PerfMode.current.video1080)
    }

    /**
     * Test builds only (debug, preview): an empty file "sharevid-720p" or "sharevid-1080p" in the app's external files
     * folder forces that size, so both can be measured on one device. Release builds ignore it.
     */
    fun forcedHeight(context: Context): Int? {
        if (BuildConfig.BUILD_TYPE == "release") return null
        val dir = runCatching { context.getExternalFilesDir(null) }.getOrNull() ?: return null
        return when {
            File(dir, "sharevid-720p").exists() -> 720
            File(dir, "sharevid-1080p").exists() -> 1080
            else -> null
        }
    }

    fun dataSources(context: Context, graph: AppGraph): DataSource.Factory = VideoMaker.dataSources(context, graph)

    fun mediaSources(context: Context, graph: AppGraph): MediaSource.Factory = VideoMaker.mediaSources(context, graph)

    /** The song's clip as a media item (its address is the one the queue plays, so the cache key is the same). */
    fun songItem(songId: String, clip: ClipRange): MediaItem = VideoMaker.songItem(songId, clip.startMs, clip.endMs)

    /** One running export. Create and call on the main thread; [progress] 0..1, then [onDone] or [onError]. */
    class Job(
        private val context: Context,
        private val graph: AppGraph,
        private val scene: VideoScene,
        private val songId: String,
        private val clip: ClipRange,
        private val out: File,
        private val onDone: (File, Long) -> Unit,
        private val onError: (Exception) -> Unit,
        /** The frame size (default [size]: 9:16 at the performance mode's quality). */
        frameSize: Pair<Int, Int>? = null,
    ) {
        private val size = frameSize ?: size(context)
        private var job: VideoMaker.Job? = null

        val progress: Float get() = job?.progress ?: 0f

        fun start() {
            val (w, h) = size
            val r = VideoRenderer(context, scene, w, h)
            val painter =
                object : VideoMaker.FramePainter {
                    override fun draw(canvas: Canvas, tMs: Float) = r.draw(canvas, tMs)

                    override fun release() = r.release()
                }
            val spec = VideoMaker.Spec(w, h, clip.lengthMs, painter, VideoMaker.Sound.Song(songId, clip.startMs, clip.endMs))
            job = VideoMaker.Job(context, graph, spec, out, onDone, onError).also { it.start() }
        }

        /** Stops the export and deletes the unfinished file (main thread). */
        fun cancel() {
            job?.cancel()
            job = null
        }
    }

    /**
     * Saves a finished video into Movies/Auvalys ([picture]: a PNG into Pictures/Auvalys). Null when it failed (Android
     * 8/9 also need the storage permission).
     */
    fun saveToGallery(context: Context, file: File, baseName: String, picture: Boolean = false): Uri? =
        VideoMaker.saveToGallery(context, file, baseName, if (picture) VideoMaker.SaveKind.PNG else VideoMaker.SaveKind.VIDEO)
}
