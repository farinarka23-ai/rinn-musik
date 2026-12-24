package com.auvalys.music.feature.poster.export

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A video from the gallery as a poster background (FEATURES.md 22.12): what it is (length, upright size, sound) and
 * single frames (the poster's still and the frames just before the part, for the loop's cross-fade). Read with the
 * platform's MediaMetadataRetriever; every call opens and closes its own.
 */
object VideoSource {
    private const val TAG = "AuvalysPoster"

    class Info(val durationMs: Long, val width: Int, val height: Int, val rotation: Int, val hasAudio: Boolean)

    /** The video's facts, or null when it cannot be read (or has no picture). */
    fun read(context: Context, uri: Uri): Info? =
        withRetriever(context, uri) { r ->
            if (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") return@withRetriever null
            val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return@withRetriever null
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return@withRetriever null
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return@withRetriever null
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val audio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            val turned = ((rot % 360) + 360) % 180 == 90
            if (w <= 0 || h <= 0 || duration <= 0) null else Info(duration, if (turned) h else w, if (turned) w else h, rot, audio)
        }

    /** Keeps the right to read [uri] after the app was closed (photo picker addresses allow it; others may not). */
    fun keepAccess(context: Context, uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** The upright frame at [timeMs], at most [maxSide] on its long side; [info] gives the upright size. */
    fun frame(context: Context, uri: Uri, timeMs: Long, maxSide: Int, info: Info): Bitmap? =
        withRetriever(context, uri) { r -> grab(r, timeMs, maxSide, info, MediaMetadataRetriever.OPTION_CLOSEST) }

    /**
     * The frames of the [fadeMs] just before [startMs] at 30 fps, at [w] x [h] (the loop's end cross-fades into them,
     * so the last frame flows into the first). Empty when they cannot be read.
     */
    fun leadIn(context: Context, uri: Uri, startMs: Long, fadeMs: Long, w: Int, h: Int, info: Info): List<Bitmap> {
        if (fadeMs <= 0) return emptyList()
        val n = (fadeMs * 30 / 1000).toInt().coerceAtLeast(1)
        return withRetriever(context, uri) { r ->
            val out = ArrayList<Bitmap>(n)
            for (i in 0 until n) {
                val t = startMs - fadeMs + i * 1000L / 30
                val b = grab(r, t.coerceAtLeast(0), max(w, h), info, MediaMetadataRetriever.OPTION_CLOSEST) ?: break
                out += if (b.width == w && b.height == h) b else Bitmap.createScaledBitmap(b, w, h, true).also { if (it !== b) b.recycle() }
            }
            if (out.size < n) {
                out.forEach { it.recycle() }
                emptyList()
            } else {
                out
            }
        } ?: emptyList()
    }

    private fun grab(r: MediaMetadataRetriever, timeMs: Long, maxSide: Int, info: Info, option: Int): Bitmap? {
        val us = timeMs * 1000
        val raw =
            try {
                if (Build.VERSION.SDK_INT >= 27) {
                    // a square box: the frame keeps its shape inside it, turned or not
                    val side = minOf(maxSide, max(info.width, info.height))
                    r.getScaledFrameAtTime(us, option, side, side)
                } else {
                    r.getFrameAtTime(us, option)
                }
            } catch (e: RuntimeException) {
                Log.w(TAG, "frame at $timeMs ms failed", e)
                null
            } catch (e: OutOfMemoryError) {
                null
            } ?: return null
        return upright(raw, info, maxSide)
    }

    /** Turns a frame upright when the retriever left it turned, and scales it to at most [maxSide]. */
    private fun upright(b: Bitmap, info: Info, maxSide: Int): Bitmap {
        var bmp = b
        val wantPortrait = info.height > info.width
        val isPortrait = bmp.height > bmp.width
        if (info.width != info.height && wantPortrait != isPortrait) {
            val m = Matrix().apply { postRotate(info.rotation.toFloat()) }
            bmp = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true).also { if (it !== b) b.recycle() }
        }
        val long = max(bmp.width, bmp.height)
        if (long > maxSide) {
            val k = maxSide / long.toFloat()
            bmp = Bitmap.createScaledBitmap(bmp, max(1, (bmp.width * k).roundToInt()), max(1, (bmp.height * k).roundToInt()), true).also { if (it !== bmp) bmp.recycle() }
        }
        if (bmp.config != Bitmap.Config.ARGB_8888) bmp = bmp.copy(Bitmap.Config.ARGB_8888, false).also { bmp.recycle() }
        return bmp
    }

    private fun <T> withRetriever(context: Context, uri: Uri, block: (MediaMetadataRetriever) -> T?): T? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            block(r)
        } catch (e: RuntimeException) {
            Log.w(TAG, "video $uri cannot be read", e)
            null
        } finally {
            runCatching { r.release() }
        }
    }
}
