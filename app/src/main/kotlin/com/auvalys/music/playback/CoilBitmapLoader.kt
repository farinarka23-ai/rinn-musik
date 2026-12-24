package com.auvalys.music.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import coil3.SingletonImageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Artwork for the media notification, the lock screen and cars, loaded through the app's own image loader, so phone
 * covers (content:// and file:// art), offline copies and web covers all work the same as in the app. Bitmaps are
 * software bitmaps of at most [maxPx] pixels (full-size or hardware bitmaps crashed some phones' media controls).
 */
@OptIn(UnstableApi::class)
internal class CoilBitmapLoader(context: Context, private val maxPx: Int = 512) : BitmapLoader {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
        val f = SettableFuture.create<Bitmap>()
        scope.launch {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
                BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?: throw IOException("artwork could not be decoded")
            }.onSuccess { f.set(it) }.onFailure { f.setException(it) }
        }
        return f
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val f = SettableFuture.create<Bitmap>()
        scope.launch {
            try {
                val request = ImageRequest.Builder(app).data(uri).size(maxPx).allowHardware(false).build()
                when (val result = SingletonImageLoader.get(app).execute(request)) {
                    is SuccessResult -> f.set(result.image.toBitmap())
                    is ErrorResult -> f.setException(result.throwable)
                }
            } catch (e: Throwable) {
                f.setException(e)
            }
        }
        return f
    }
}
