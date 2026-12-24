package com.auvalys.music.feature.share.video

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaScannerConnection
import android.media.metrics.LogSessionId
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.effect.CanvasOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Codec
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.TransformationRequest
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.Features
import com.auvalys.music.playback.SongSources
import com.auvalys.music.playback.SongUris
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The app's share videos with Media3 Transformer (H.264 + AAC in MP4), used by the lyrics share video (FEATURES.md
 * 16.12, 30 fps) and the moving poster (22.12, 24, 30 or 60 fps):
 * - picture: a still "image" track of the video's length at the frame rate asked for, every frame drawn by a
 *   [FramePainter] into an overlay that covers the whole frame (a poster over a video reads the video's frames itself
 *   and draws them);
 * - sound ([Sound]): a part of a song through the player's own sources (phone file, finished download, the player's
 *   cache under the same key, then the network), a part of a gallery video's own sound, or none; with a short fade in
 *   and out.
 * The encoders are the phone's (on Android 10 and newer Transformer asks for H.264 High profile when the encoder has
 * it); Transformer falls back to a size and bitrate the encoder supports, and the log says what it got.
 */
@OptIn(UnstableApi::class)
object VideoMaker {
    private const val TAG = "AuvalysVideo"
    const val FPS = 30

    /** Draws the frames of a share video, in order, on the video processing thread. */
    interface FramePainter {
        /** Draws the frame at [tMs] onto [canvas] (the video's size). */
        fun draw(canvas: Canvas, tMs: Float)

        fun release()
    }

    sealed interface Sound {
        /** [songId] from [startMs] until [endMs] (song time). */
        data class Song(val songId: String, val startMs: Long, val endMs: Long) : Sound

        /** A gallery video's own sound from [startMs] until [endMs] (a video poster). */
        data class Video(val uri: Uri, val startMs: Long, val endMs: Long) : Sound

        data object None : Sound
    }

    /**
     * The bitrate of a share video by its size: 5 Mbit/s when the short side is 1080 or more, else 3 Mbit/s (16.12).
     * Before, it went by the area of 1080 x 1920, so a 1:1 or 4:5 video at 1080 got only 3 Mbit/s.
     */
    fun defaultBitrate(width: Int, height: Int): Int = if (min(width, height) >= 1080) 5_000_000 else 3_000_000

    /** What to make: [width] x [height], [lengthMs] long, [fps] frames a second at [bitrate] bit/s. */
    class Spec(
        val width: Int,
        val height: Int,
        val lengthMs: Long,
        val painter: FramePainter,
        val sound: Sound,
        val fps: Int = FPS,
        val bitrate: Int = defaultBitrate(width, height),
    )

    /** The player's source chain: SongSources (cache, then network) wrapped by the plugins (phone files, downloads). */
    fun dataSources(context: Context, graph: AppGraph): DataSource.Factory {
        var f: DataSource.Factory = SongSources.factory(context, graph)
        for (p in Features.playerPlugins()) f = runCatching { p.wrapDataSource(context, graph, f) }.getOrDefault(f)
        return f
    }

    fun mediaSources(context: Context, graph: AppGraph): MediaSource.Factory = DefaultMediaSourceFactory(dataSources(context, graph))

    /** A part of a song as a media item (its address is the one the queue plays, so the cache key is the same). */
    fun songItem(songId: String, startMs: Long, endMs: Long): MediaItem =
        MediaItem.Builder()
            .setMediaId(songId)
            .setUri(SongUris.song(songId))
            .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs).setEndPositionMs(endMs).build())
            .build()

    /** One running export. Create and call on the main thread; then [onDone] or [onError] (main thread). */
    class Job(
        private val context: Context,
        private val graph: AppGraph,
        private val spec: Spec,
        private val out: File,
        private val onDone: (File, Long) -> Unit,
        private val onError: (Exception) -> Unit,
    ) {
        private var transformer: Transformer? = null
        private var startedAt = 0L

        /** Time of the last frame drawn, in µs (what the progress shows). */
        @Volatile var drawnUs = 0L
            private set

        @Volatile private var frames = 0
        @Volatile private var drawNanos = 0L

        val progress: Float get() = (drawnUs / (spec.lengthMs * 1000f)).coerceIn(0f, 0.99f)

        fun start() {
            val w = spec.width
            val h = spec.height
            val fps = spec.fps
            val painter = spec.painter
            val dump = Dump.dir(context)
            val overlay =
                object : CanvasOverlay(true) {
                    override fun onDraw(canvas: Canvas, presentationTimeUs: Long) {
                        val t0 = System.nanoTime()
                        val dumpAt = dump?.let { Dump.index(presentationTimeUs, fps) }
                        if (dump != null && dumpAt != null) {
                            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            painter.draw(Canvas(b), presentationTimeUs / 1000f)
                            Dump.save(dump, dumpAt, b)
                            canvas.drawBitmap(b, 0f, 0f, null)
                            b.recycle()
                        } else {
                            painter.draw(canvas, presentationTimeUs / 1000f)
                        }
                        drawNanos += System.nanoTime() - t0
                        frames++
                        drawnUs = presentationTimeUs
                    }
                }
            val lengthUs = spec.lengthMs * 1000
            val fade = FadeProcessor(spec.lengthMs)
            val picture =
                EditedMediaItem.Builder(
                    MediaItem.Builder().setUri(Uri.parse("auvalys-frame://still.png")).setMimeType(MimeTypes.IMAGE_PNG).setImageDurationMs(spec.lengthMs).build(),
                )
                    .setDurationUs(lengthUs)
                    .setFrameRate(fps)
                    .setEffects(Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_STRETCH_TO_FIT), OverlayEffect(listOf(overlay)))))
                    .build()
            val sequences = ArrayList<EditedMediaItemSequence>()
            sequences += EditedMediaItemSequence.withVideoFrom(listOf(picture))
            val sound = spec.sound
            val soundItem =
                when (sound) {
                    is Sound.Song -> songItem(sound.songId, sound.startMs, sound.endMs)
                    is Sound.Video ->
                        MediaItem.Builder()
                            .setUri(sound.uri)
                            .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(sound.startMs).setEndPositionMs(sound.endMs).build())
                            .build()
                    Sound.None -> null
                }
            if (soundItem != null) {
                val item = EditedMediaItem.Builder(soundItem).setRemoveVideo(true).setEffects(Effects(listOf<AudioProcessor>(fade), emptyList())).build()
                sequences += EditedMediaItemSequence.withAudioFrom(listOf(item))
            }
            val composition = Composition.Builder(sequences).build()
            val encoders =
                FrameRateEncoders(
                    DefaultEncoderFactory.Builder(context.applicationContext)
                        .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(spec.bitrate).build())
                        .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(128_000).build())
                        .setEnableFallback(true)
                        .build(),
                    fps,
                )
            val loaders =
                DefaultAssetLoaderFactory(
                    context.applicationContext,
                    DefaultDecoderFactory.Builder(context.applicationContext).build(),
                    Clock.DEFAULT,
                    mediaSources(context, graph),
                    StillLoader(),
                )
            val t =
                Transformer.Builder(context.applicationContext)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(encoders)
                    .setAssetLoaderFactory(loaders)
                    // the song may come from the network: give a slow connection time before giving up
                    .setMaxDelayBetweenMuxerSamplesMs(30_000)
                    .addListener(
                        object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                val took = SystemClock.elapsedRealtime() - startedAt
                                Log.i(
                                    TAG,
                                    "video ${w}x$h $fps fps ${spec.lengthMs} ms (${spec.sound}) made in $took ms, $frames frames drawn in ${drawNanos / 1_000_000} ms, " +
                                        "${out.length()} bytes, audio ${exportResult.audioEncoderName}, video ${exportResult.videoEncoderName} " +
                                        "${exportResult.width}x${exportResult.height} ${exportResult.videoFrameCount} frames, asked ${spec.bitrate / 1000} kbit/s, got ${exportResult.averageVideoBitrate / 1000} kbit/s",
                                )
                                release()
                                onDone(out, took)
                            }

                            override fun onFallbackApplied(composition: Composition, originalTransformationRequest: TransformationRequest, fallbackTransformationRequest: TransformationRequest) {
                                Log.w(TAG, "encoder fallback: asked $originalTransformationRequest, got $fallbackTransformationRequest")
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                Log.w(TAG, "video failed", exportException)
                                release()
                                out.delete()
                                onError(exportException)
                            }
                        },
                    )
                    .build()
            transformer = t
            startedAt = SystemClock.elapsedRealtime()
            out.parentFile?.mkdirs()
            t.start(composition, out.absolutePath)
        }

        /** Stops the export and deletes the unfinished file (main thread). */
        fun cancel() {
            runCatching { transformer?.cancel() }
            release()
            out.delete()
        }

        private fun release() {
            transformer = null
            runCatching { spec.painter.release() }
        }
    }


    /**
     * Test builds only (debug, preview): with an empty file "sharevid-dump" in the app's external files folder, the
     * frames drawn at 1, 3, 5 and 8 s are also saved as PNG ("dump/frame-<s>s.png" there), the lossless picture the
     * encoder got, to compare with the MP4. Release builds ignore it.
     */
    private object Dump {
        private val SECONDS = intArrayOf(1, 3, 5, 8)

        fun dir(context: Context): File? {
            if (com.auvalys.music.BuildConfig.BUILD_TYPE == "release") return null
            val base = runCatching { context.getExternalFilesDir(null) }.getOrNull() ?: return null
            if (!File(base, "sharevid-dump").exists()) return null
            return File(base, "dump").apply { mkdirs() }
        }

        /** The second this frame is the nearest one to (one of [SECONDS]), or null. */
        fun index(tUs: Long, fps: Int): Int? {
            val half = 500_000L / fps
            return SECONDS.firstOrNull { s -> tUs > s * 1_000_000L - half && tUs <= s * 1_000_000L + half }
        }

        fun save(dir: File, second: Int, bmp: Bitmap) {
            runCatching { File(dir, "frame-${second}s.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
    }

    /**
     * The encoders, told the video's real frame rate. The image track's frames carry none, so the encoder was set up for
     * 30 fps and spread the bitrate over 30 frames a second whatever came: measured on the emulator, a 60 fps video got
     * twice the bitrate asked for and a 24 fps one 0.82 times.
     */
    private class FrameRateEncoders(private val base: Codec.EncoderFactory, private val fps: Int) : Codec.EncoderFactory {
        override fun createForAudioEncoding(format: Format, logSessionId: LogSessionId?): Codec = base.createForAudioEncoding(format, logSessionId)

        override fun createForVideoEncoding(format: Format, logSessionId: LogSessionId?): Codec =
            base.createForVideoEncoding(if (format.frameRate == fps.toFloat()) format else format.buildUpon().setFrameRate(fps.toFloat()).build(), logSessionId)

        override fun audioNeedsEncoding(): Boolean = base.audioNeedsEncoding()

        override fun videoNeedsEncoding(): Boolean = base.videoNeedsEncoding()
    }

    /** The image track's picture: 9x16 black pixels (scaled to the video size; the overlay covers it anyway). */
    private class StillLoader : BitmapLoader {
        private val still = Bitmap.createBitmap(9, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLACK) }

        override fun supportsMimeType(mimeType: String): Boolean = MimeTypes.isImage(mimeType)

        override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = Futures.immediateFuture(still)

        override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = Futures.immediateFuture(still)
    }

    /** Fades the sound in and out ([fadeGain]); 16-bit and float PCM. */
    private class FadeProcessor(private val lengthMs: Long) : BaseAudioProcessor() {
        private var frames = 0L

        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
                throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
            }
            return inputAudioFormat
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val remaining = inputBuffer.remaining()
            if (remaining == 0) return
            inputBuffer.order(ByteOrder.nativeOrder())
            val format = inputAudioFormat
            val channels = format.channelCount
            val rate = format.sampleRate.toDouble()
            val n = remaining / format.bytesPerFrame
            val out = replaceOutputBuffer(n * format.bytesPerFrame)
            val float = format.encoding == C.ENCODING_PCM_FLOAT
            for (i in 0 until n) {
                val g = fadeGain((frames + i) * 1000.0 / rate, lengthMs.toDouble()).toFloat()
                for (k in 0 until channels) {
                    if (float) {
                        out.putFloat(inputBuffer.getFloat() * g)
                    } else {
                        out.putShort((inputBuffer.getShort() * g).roundToInt().coerceIn(-32768, 32767).toShort())
                    }
                }
            }
            // a partial frame at the end (never expected) is passed on unchanged
            while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
            frames += n
            out.flip()
        }

        override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
            frames = 0
        }
    }

    /** Gain of the sound at [tMs] of a video of [lengthMs]: 0.35 s fade in, 0.8 s fade out (both eased). */
    fun fadeGain(tMs: Double, lengthMs: Double): Double {
        val fadeIn = (tMs / FADE_IN_MS).coerceIn(0.0, 1.0)
        val fadeOut = ((lengthMs - tMs) / FADE_OUT_MS).coerceIn(0.0, 1.0)
        val g = minOf(fadeIn, fadeOut)
        return g * g * (3 - 2 * g)
    }

    const val FADE_IN_MS = 350.0
    const val FADE_OUT_MS = 800.0

    /** What a saved file is. */
    enum class SaveKind(val mime: String, val ext: String, val picture: Boolean) {
        VIDEO("video/mp4", "mp4", false),
        PNG("image/png", "png", true),
        JPEG("image/jpeg", "jpg", true),

        /** A motion photo: a JPEG named "...MP.jpg" (the name its readers look for). */
        MOTION_PHOTO("image/jpeg", "MP.jpg", true),
    }

    /**
     * Saves a finished file into Movies/Auvalys (videos) or Pictures/Auvalys (pictures). Null when it failed (Android
     * 8/9 also need the storage permission).
     */
    fun saveToGallery(context: Context, file: File, baseName: String, kind: SaveKind): Uri? =
        try {
            if (Build.VERSION.SDK_INT >= 29) saveQ(context, file, baseName, kind) else saveLegacy(context, file, baseName, kind)
        } catch (t: Throwable) {
            Log.w(TAG, "saving failed", t)
            null
        }

    private fun saveQ(context: Context, file: File, baseName: String, kind: SaveKind): Uri? {
        val resolver = context.contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "$baseName.${kind.ext}")
                put(MediaStore.MediaColumns.MIME_TYPE, kind.mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, (if (kind.picture) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_MOVIES) + "/Rinn Music/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        val collection =
            if (kind.picture) MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: return null
        try {
            val written = resolver.openOutputStream(uri, "w")?.use { o -> FileInputStream(file).use { it.copyTo(o) } } ?: 0L
            if (written <= 0L) throw IllegalStateException("nothing written")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(context: Context, file: File, baseName: String, kind: SaveKind): Uri? {
        val dir = File(Environment.getExternalStoragePublicDirectory(if (kind.picture) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_MOVIES), "Auvalys")
        if (!dir.isDirectory && !dir.mkdirs()) return null
        var target = File(dir, "$baseName.${kind.ext}")
        var n = 1
        while (target.exists()) target = File(dir, "$baseName-${n++}.${kind.ext}")
        file.copyTo(target)
        runCatching { MediaScannerConnection.scanFile(context.applicationContext, arrayOf(target.absolutePath), arrayOf(kind.mime), null) }
        return Uri.fromFile(target)
    }
}
