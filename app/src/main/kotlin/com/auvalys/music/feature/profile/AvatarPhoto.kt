package com.auvalys.music.feature.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The sizes of a profile photo (DENGAR-BERSAMA-2.md 3.1). Pure, tested. */
internal object AvatarCrop {
    /** The photo's side in px (the server keeps 512 px too). */
    const val SIDE = 512

    /** JPEG quality. */
    const val QUALITY = 85

    /** Pictures above this many pixels are refused before decoding (a weak phone would run out of memory). */
    const val MAX_PIXELS = 200_000_000L

    /** The short side of the picture "Atur foto" works on: enough to zoom in 2x and still give [SIDE] px. */
    const val WORK_SIDE = 1024

    /** The long side of that picture at most (a weak phone's memory and its largest texture). */
    const val WORK_LONG = 3072

    /** The largest power-of-two step that still leaves the short side at least [side] px (decoding reads less). */
    fun sampleSize(width: Int, height: Int, side: Int = SIDE): Int {
        val short = min(width, height)
        if (short <= 0) return 1
        var s = 1
        while (short / (s * 2) >= side) s *= 2
        return s
    }

    /**
     * The size a [width] x [height] picture is decoded at for the editor: the short side at most [WORK_SIDE], the long
     * side at most [WORK_LONG], never larger than the picture. Width and height; 0 x 0 for an empty picture.
     */
    fun workSize(width: Int, height: Int): IntArray {
        if (width <= 0 || height <= 0) return intArrayOf(0, 0)
        val f = min(1.0, min(WORK_SIDE.toDouble() / min(width, height), WORK_LONG.toDouble() / max(width, height)))
        return intArrayOf((width * f).roundToInt().coerceAtLeast(1), (height * f).roundToInt().coerceAtLeast(1))
    }

    /** The centred square of a [width] x [height] picture: left, top and its side. */
    fun square(width: Int, height: Int): IntArray {
        val s = min(width, height).coerceAtLeast(0)
        return intArrayOf((width - s) / 2, (height - s) / 2, s)
    }

    /** The side of the photo made from a square of [square] px: [SIDE], never larger than the picture itself. */
    fun outSide(square: Int): Int = min(square, SIDE).coerceAtLeast(1)
}

/**
 * A picture loaded for "Atur foto", shared by the editor and the upload: the editor holds it while it shows, the
 * upload [hold]s it until the photo is encoded, and the last one to [release] it recycles it.
 */
internal class AvatarPicture(val bitmap: Bitmap) {
    private val holders = AtomicInteger(1)

    /** False once it is recycled. */
    fun hold(): Boolean {
        while (true) {
            val n = holders.get()
            if (n <= 0) return false
            if (holders.compareAndSet(n, n + 1)) return true
        }
    }

    fun release() {
        if (holders.decrementAndGet() == 0) bitmap.recycle()
    }
}

/**
 * The profile photo from a picture the user picked: [load] decodes it once for the editor (downsampled to
 * [AvatarCrop.workSize], turned the way the camera held it), [encode] saves the square the user chose at
 * [AvatarCrop.SIDE] px as JPEG ([AvatarCrop.QUALITY]). Clear parts become white. The server decodes it again and
 * strips any metadata.
 */
internal object AvatarPhoto {
    private const val TAG = "AuvalysProfile"

    sealed interface Loaded {
        class Ok(val bitmap: Bitmap) : Loaded

        data object Unreadable : Loaded

        data object TooLarge : Loaded
    }

    private class TooLargeException : RuntimeException()

    suspend fun load(context: Context, uri: Uri): Loaded =
        withContext(Dispatchers.Default) {
            try {
                decode(context, uri)?.let { Loaded.Ok(it) } ?: Loaded.Unreadable
            } catch (_: TooLargeException) {
                Loaded.TooLarge
            } catch (_: OutOfMemoryError) {
                System.gc()
                Loaded.TooLarge
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                Log.w(TAG, "photo cannot be read: ${t.javaClass.simpleName}")
                Loaded.Unreadable
            }
        }

    private fun decode(context: Context, uri: Uri): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) {
            // ImageDecoder turns the picture by its EXIF itself, reads HEIF and WebP and scales to any size
            val viaDecoder =
                try {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                        val w = info.size.width
                        val h = info.size.height
                        if (w.toLong() * h > AvatarCrop.MAX_PIXELS) throw TooLargeException()
                        val (tw, th) = AvatarCrop.workSize(w, h)
                        if (tw > 0 && th > 0 && (tw != w || th != h)) decoder.setTargetSize(tw, th)
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                } catch (e: TooLargeException) {
                    throw e
                } catch (e: OutOfMemoryError) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            if (viaDecoder != null) return viaDecoder
        }
        return decodeOld(context, uri)
    }

    /** BitmapFactory with the EXIF turn and the last scaling step applied by hand (Android 8, pictures ImageDecoder refused). */
    private fun decodeOld(context: Context, uri: Uri): Bitmap? {
        val cr = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        (cr.openInputStream(uri) ?: return null).use { BitmapFactory.decodeStream(it, null, bounds) }
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        if (w.toLong() * h > AvatarCrop.MAX_PIXELS) throw TooLargeException()
        val work = AvatarCrop.workSize(w, h)
        val workShort = min(work[0], work[1])
        val opts = BitmapFactory.Options().apply { inSampleSize = AvatarCrop.sampleSize(w, h, workShort); inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val decoded = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val orientation =
            runCatching { cr.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) } }.getOrNull()
                ?: ExifInterface.ORIENTATION_NORMAL
        val m = Matrix()
        // sampling goes in powers of two only: the rest of the way to the work size
        val f = workShort.toFloat() / min(decoded.width, decoded.height)
        if (f < 0.995f) m.postScale(f, f)
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.postRotate(90f)
                m.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.postRotate(270f)
                m.postScale(-1f, 1f)
            }
        }
        if (m.isIdentity) return decoded
        val turned = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
        if (turned !== decoded) decoded.recycle()
        return turned
    }

    /**
     * The square [crop] of [src] at [AvatarCrop.SIDE] px (never enlarged) as JPEG, white under clear parts; null when
     * it cannot be made. Blocking: call it off the main thread.
     */
    fun encode(src: Bitmap, crop: CropSquare): ByteArray? {
        val dst =
            try {
                Bitmap.createBitmap(AvatarCrop.outSide(crop.side), AvatarCrop.outSide(crop.side), Bitmap.Config.ARGB_8888)
            } catch (_: OutOfMemoryError) {
                return null
            }
        return try {
            val out = dst.width
            Canvas(dst).apply {
                drawColor(Color.WHITE)
                drawBitmap(src, Rect(crop.left, crop.top, crop.left + crop.side, crop.top + crop.side), Rect(0, 0, out, out), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            }
            val bytes = ByteArrayOutputStream(64 * 1024)
            if (!dst.compress(Bitmap.CompressFormat.JPEG, AvatarCrop.QUALITY, bytes)) return null
            bytes.toByteArray()
        } catch (t: Throwable) {
            Log.w(TAG, "photo cannot be saved: ${t.javaClass.simpleName}")
            null
        } finally {
            dst.recycle()
        }
    }
}
