package com.auvalys.music.feature.share

import android.Manifest
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saving and sharing pictures made by the app (posters, song cards, streak and recap pictures).
 *
 * Saving follows the MediaStore rules of each Android version, the way that works on Xiaomi and Samsung too:
 * - Android 10+: a pending row in the Images collection of the primary volume with RELATIVE_PATH "Pictures/Auvalys/",
 *   written, then published; a failed write deletes the row again. No permission.
 * - Android 8 and 9: a plain file in the public Pictures/Auvalys folder (needs WRITE_EXTERNAL_STORAGE, asked by the
 *   caller), then announced to the media scanner.
 * Sharing never touches the gallery: the picture goes to a cache copy (kept for 1 hour) offered through the app's
 * FileProvider.
 */
object ImageSaver {
    enum class Format(val mime: String, val ext: String, val compress: Bitmap.CompressFormat) {
        PNG("image/png", "png", Bitmap.CompressFormat.PNG),
        JPEG("image/jpeg", "jpg", Bitmap.CompressFormat.JPEG),
    }

    private const val FOLDER = "Rinn Music"
    /** Inside the cache folder the app's FileProvider ("<applicationId>.files", owned by the library) shares. */
    private const val SHARE_DIR = "shared/pictures"
    private const val SHARE_KEEP_MS = 60 * 60 * 1000L

    /** True when saving needs the storage permission first (Android 8 and 9 only). */
    fun needsPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < 29 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED

    const val STORAGE_PERMISSION = Manifest.permission.WRITE_EXTERNAL_STORAGE

    /** "<prefix>-yyyyMMdd-HHmmss". */
    fun timestampName(prefix: String): String = prefix + "-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    /** Saves [bitmap] into Pictures/Auvalys. Returns the picture's address, or null when it failed. Never throws. */
    fun saveToGallery(context: Context, bitmap: Bitmap, baseName: String, format: Format, quality: Int = 100): Uri? =
        try {
            if (Build.VERSION.SDK_INT >= 29) saveQ(context, bitmap, baseName, format, quality) else saveLegacy(context, bitmap, baseName, format, quality)
        } catch (t: Throwable) {
            Log.w("AuvalysImages", "saving failed", t)
            null
        }

    private fun saveQ(context: Context, bitmap: Bitmap, baseName: String, format: Format, quality: Int): Uri? {
        val resolver = context.contentResolver
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values =
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "$baseName.${format.ext}")
                put(MediaStore.Images.Media.MIME_TYPE, format.mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + FOLDER + "/")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        val uri = resolver.insert(collection, values) ?: return null
        try {
            val ok = resolver.openOutputStream(uri, "w")?.use { write(bitmap, format, quality, it) } ?: false
            if (!ok) throw IllegalStateException("nothing written")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            return uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(context: Context, bitmap: Bitmap, baseName: String, format: Format, quality: Int): Uri? {
        if (needsPermission(context)) return null
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), FOLDER)
        if (!dir.isDirectory && !dir.mkdirs()) return null
        var file = File(dir, "$baseName.${format.ext}")
        var n = 1
        while (file.exists()) file = File(dir, "$baseName (${n++}).${format.ext}")
        val ok = FileOutputStream(file).use { write(bitmap, format, quality, it) }
        if (!ok) {
            file.delete()
            return null
        }
        runCatching { MediaScannerConnection.scanFile(context.applicationContext, arrayOf(file.absolutePath), arrayOf(format.mime), null) }
        return Uri.fromFile(file)
    }

    private fun write(bitmap: Bitmap, format: Format, quality: Int, out: OutputStream): Boolean {
        val q = if (format == Format.PNG) 100 else quality.coerceIn(1, 100)
        // JPEG has no transparency: put the picture on black first so see-through parts do not turn grey
        val source =
            if (format == Format.JPEG && bitmap.hasAlpha()) {
                Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also {
                    android.graphics.Canvas(it).apply { drawColor(android.graphics.Color.BLACK); drawBitmap(bitmap, 0f, 0f, null) }
                }
            } else {
                bitmap
            }
        val ok = source.compress(format.compress, q, out)
        if (source !== bitmap) source.recycle()
        out.flush()
        return ok
    }

    /** A cache copy for the share sheet; old copies (over 1 hour) are removed. Returns a FileProvider address. */
    fun shareCopy(context: Context, bitmap: Bitmap, baseName: String, format: Format, quality: Int = 100): Uri? =
        try {
            val dir = File(context.cacheDir, SHARE_DIR).apply { mkdirs() }
            val cutoff = System.currentTimeMillis() - SHARE_KEEP_MS
            dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
            val file = File(dir, "$baseName.${format.ext}")
            val ok = FileOutputStream(file).use { write(bitmap, format, quality, it) }
            if (ok) FileProvider.getUriForFile(context, context.packageName + ".files", file) else null
        } catch (t: Throwable) {
            Log.w("AuvalysImages", "share copy failed", t)
            null
        }

    /** Opens the system share sheet for a picture. Returns false when nothing could handle it. */
    fun openShareSheet(context: Context, uri: Uri, mime: String, chooserTitle: CharSequence?): Boolean =
        try {
            val send =
                Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri(null, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            val chooser = Intent.createChooser(send, chooserTitle)
            if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
            true
        } catch (t: Throwable) {
            Log.w("AuvalysImages", "share failed", t)
            false
        }

    /** Saves a share copy and opens the share sheet in one step. */
    fun share(context: Context, bitmap: Bitmap, baseName: String, format: Format = Format.PNG, quality: Int = 100, chooserTitle: CharSequence? = null): Boolean {
        val uri = shareCopy(context, bitmap, baseName, format, quality) ?: return false
        return openShareSheet(context, uri, format.mime, chooserTitle)
    }
}
