package com.auvalys.music.feature.poster

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import com.auvalys.music.feature.poster.render.Highlight
import com.auvalys.music.feature.share.Gfx
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Loading the user's photo (FEATURES.md 22.3). */
object PhotoLoader {
    sealed interface Result {
        class Ok(val bitmap: Bitmap) : Result

        data object Unreadable : Result

        data object TooLarge : Result

        data object OutOfMemory : Result
    }

    /**
     * Reads a picture: EXIF orientation applied, long side reduced to [maxSide] px, pictures over 400 megapixels
     * refused, transparent pixels turned black.
     */
    fun load(context: Context, uri: Uri, maxSide: Int): Result =
        try {
            val cr = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            // a bounds-only decode always returns null: only a stream that cannot be opened means unreadable
            (cr.openInputStream(uri) ?: return Result.Unreadable).use { BitmapFactory.decodeStream(it, null, bounds) }
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return Result.Unreadable
            if (w.toLong() * h > 400_000_000L) return Result.TooLarge
            var sample = 1
            while (max(w, h) / (sample * 2) >= maxSide) sample *= 2
            val decoded =
                cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }) }
                    ?: return Result.Unreadable
            val orientation = runCatching { cr.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) } }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
            val m = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            }
            val k = min(1f, maxSide / max(decoded.width, decoded.height).toFloat())
            m.preScale(k, k)
            val oriented = if (m.isIdentity) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true).also { if (it !== decoded) decoded.recycle() }
            // transparent parts become black, and the photo is always an opaque ARGB picture
            val opaque = Bitmap.createBitmap(oriented.width, oriented.height, Bitmap.Config.ARGB_8888)
            Canvas(opaque).apply {
                drawColor(Color.BLACK)
                drawBitmap(oriented, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
            }
            if (oriented !== opaque) oriented.recycle()
            Result.Ok(opaque)
        } catch (_: OutOfMemoryError) {
            System.gc()
            Result.OutOfMemory
        } catch (t: Throwable) {
            android.util.Log.w("AuvalysPoster", "photo cannot be read", t)
            Result.Unreadable
        }

    /** Keeps the photo as JPEG quality 95 so the editor survives the app being killed. */
    fun cache(bitmap: Bitmap, file: File): Boolean =
        runCatching {
            val tmp = File(file.parentFile, file.name + ".part")
            FileOutputStream(tmp).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            file.delete()
            tmp.renameTo(file)
        }.getOrDefault(false)

    fun readCached(file: File): Bitmap? =
        runCatching { BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888; inMutable = false }) }.getOrNull()

    /**
     * Real highlights of the photo for the sparkles: pixels with every channel at least 236 and at least 60 above their
     * surroundings; at most 64 per photo, in full-photo pixels.
     */
    fun highlights(photo: Bitmap): List<Highlight> {
        val side = 256
        val k = side / max(photo.width, photo.height).toFloat()
        val sw = max(4, (photo.width * k).roundToInt())
        val sh = max(4, (photo.height * k).roundToInt())
        val small = Bitmap.createScaledBitmap(photo, sw, sh, true)
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        val around = small.copy(Bitmap.Config.ARGB_8888, true)
        if (small !== photo) small.recycle()
        Gfx.blurInPlace(around, 5)
        val bg = IntArray(sw * sh)
        around.getPixels(bg, 0, sw, 0, 0, sw, sh)
        around.recycle()
        val cell = 8
        val best = HashMap<Int, Highlight>()
        for (y in 0 until sh) for (x in 0 until sw) {
            val c = px[y * sw + x]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            if (r < 236 || g < 236 || b < 236) continue
            val lum = (r + g + b) / 3f
            val q = bg[y * sw + x]
            val mean = (((q shr 16) and 0xFF) + ((q shr 8) and 0xFF) + (q and 0xFF)) / 3f
            val lift = lum - mean
            if (lift < 60f) continue
            val strength = ((lift - 60f) / 90f + 0.4f).coerceIn(0f, 1f)
            val key = (y / cell) * 1000 + x / cell
            val old = best[key]
            if (old == null || old.strength < strength) best[key] = Highlight((x + 0.5f) / k, (y + 0.5f) / k, strength)
        }
        return best.values.sortedByDescending { it.strength }.take(64)
    }
}
