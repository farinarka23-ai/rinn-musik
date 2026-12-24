package com.auvalys.music.feature.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Size
import coil3.ImageLoader
import coil3.Uri
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import coil3.size.pxOrElse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Covers of music files on the phone (content://media/.../audio/media/<id>). Never uses the network: the system
 * thumbnail on Android 10+, otherwise (or when that fails) the picture embedded in the file. Without either the
 * request fails and the list shows its plain tile.
 */
class LocalCoverFetcher(private val context: Context, private val uri: android.net.Uri, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult =
        withContext(Dispatchers.IO) {
            val w = options.size.width.pxOrElse { DEFAULT_PX }
            val h = options.size.height.pxOrElse { DEFAULT_PX }
            val px = maxOf(w, h).coerceIn(MIN_PX, MAX_PX)
            val bitmap = systemThumbnail(px) ?: embeddedPicture(px) ?: throw IOException("no cover in $uri")
            ImageFetchResult(image = bitmap.asImage(), isSampled = true, dataSource = DataSource.DISK)
        }

    private fun systemThumbnail(px: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < 29) return null
        return runCatching { context.contentResolver.loadThumbnail(uri, Size(px, px), null) }.getOrNull()
    }

    private fun embeddedPicture(px: Int): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val bytes = retriever.embeddedPicture ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= px && bounds.outHeight / (sample * 2) >= px) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    class Factory(context: Context) : Fetcher.Factory<Uri> {
        private val app = context.applicationContext

        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (!isPhoneAudio(data)) return null
            return LocalCoverFetcher(app, android.net.Uri.parse(data.toString()), options)
        }
    }

    companion object {
        const val DEFAULT_PX = 512
        const val MIN_PX = 96
        const val MAX_PX = 1024

        fun isPhoneAudio(data: Uri): Boolean = data.scheme == "content" && data.authority == "media" && data.path?.contains("/audio/media/") == true
    }
}
