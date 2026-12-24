package com.auvalys.music.ui.player

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Small pictures made from the playing cover for the full player: the pre-blurred background (7B.3) and the brightness
 * of the top of the visible cover (the status scrim, 7B.5.1).
 */
internal object CoverBitmaps {
    private val blurred = LruCache<String, ImageBitmap>(6)
    private val luminance = LruCache<String, Float>(48)

    private suspend fun load(context: Context, url: String, px: Int): Bitmap? =
        try {
            val request = ImageRequest.Builder(context).data(url).size(px).allowHardware(false).build()
            val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult
            result?.image?.toBitmap()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }

    /**
     * The cover as a software bitmap of at most [px] px a side (the flying cover draws it with a shader), queued for
     * upload to the GPU right away so its first frame on screen does not wait for it.
     */
    suspend fun picture(context: Context, url: String, px: Int): Bitmap? {
        val bitmap = load(context, url, px) ?: return null
        if (bitmap.config == Bitmap.Config.HARDWARE) return null
        bitmap.prepareToDraw()
        return bitmap
    }

    /** The blurred picture of [url] if it was made already (no work). */
    fun cachedBlurred(url: String): ImageBitmap? = blurred.get(url)

    /** The top luminance of [url] for a box of [aspect] if it was measured already (no work). */
    fun cachedLuminance(url: String, aspect: Float): Float? = luminance.get("$url#${Math.round(aspect * 10f) / 10f}")

    /** The cover decoded at about 48 px and box-blurred (radius 7 px, 3 passes, edges clamped, alpha averaged too). */
    suspend fun blurred(context: Context, url: String): ImageBitmap? {
        blurred.get(url)?.let { return it }
        val src = load(context, url, 48) ?: return null
        val out =
            withContext(Dispatchers.Default) {
                val w = src.width
                val h = src.height
                if (w <= 0 || h <= 0) return@withContext null
                val px = IntArray(w * h)
                src.copy(Bitmap.Config.ARGB_8888, false).getPixels(px, 0, w, 0, 0, w, h)
                val tmp = IntArray(w * h)
                repeat(3) {
                    boxPass(px, tmp, w, h, 7, horizontal = true)
                    boxPass(tmp, px, w, h, 7, horizontal = false)
                }
                Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
            } ?: return null
        blurred.put(url, out)
        return out
    }

    /** The Panel kontrol's frosted cover: the blurred picture made 3 times larger and smoothed again, and how bright it is. */
    class Frost(val image: ImageBitmap, val luminance: Float)

    private val frosts = LruCache<String, Frost>(4)

    fun cachedFrost(url: String): Frost? = frosts.get(url)

    /**
     * The blurred picture of [url] (about 48 px) scaled 3 times (bilinear) and box-blurred again (radius 4 px, 2 passes):
     * stretched over the panel it has no visible steps; with its average luminance (alpha-weighted), for the veil.
     */
    suspend fun frost(context: Context, url: String): Frost? {
        frosts.get(url)?.let { return it }
        val small = blurred(context, url) ?: return null
        val out =
            withContext(Dispatchers.Default) {
                runCatching {
                    val sb = small.asAndroidBitmap()
                    val w = sb.width * 3
                    val h = sb.height * 3
                    if (w <= 0 || h <= 0) return@runCatching null
                    val big = Bitmap.createScaledBitmap(sb, w, h, true)
                    val px = IntArray(w * h)
                    big.getPixels(px, 0, w, 0, 0, w, h)
                    if (big !== sb) big.recycle()
                    val tmp = IntArray(w * h)
                    repeat(2) {
                        boxPass(px, tmp, w, h, 4, horizontal = true)
                        boxPass(tmp, px, w, h, 4, horizontal = false)
                    }
                    var sum = 0.0
                    for (p in px) {
                        val al = (p ushr 24) / 255.0
                        sum += al * (0.299 * ((p shr 16) and 0xFF) + 0.587 * ((p shr 8) and 0xFF) + 0.114 * (p and 0xFF)) / 255.0
                    }
                    Frost(Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap(), (sum / px.size).toFloat())
                }.getOrNull()
            } ?: return null
        frosts.put(url, out)
        return out
    }

    private fun boxPass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        val div = 2 * r + 1
        for (line in 0 until lines) {
            var a = 0
            var rr = 0
            var g = 0
            var b = 0
            fun at(i: Int): Int {
                val k = i.coerceIn(0, len - 1)
                return if (horizontal) src[line * w + k] else src[k * w + line]
            }
            for (i in -r..r) {
                val p = at(i)
                a += p ushr 24
                rr += (p shr 16) and 0xFF
                g += (p shr 8) and 0xFF
                b += p and 0xFF
            }
            for (i in 0 until len) {
                val idx = if (horizontal) line * w + i else i * w + line
                dst[idx] = ((a / div) shl 24) or ((rr / div) shl 16) or ((g / div) shl 8) or (b / div)
                val out = at(i - r)
                val inn = at(i + r + 1)
                a += (inn ushr 24) - (out ushr 24)
                rr += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                g += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                b += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }

    /**
     * Average luminance (0.299 R + 0.587 G + 0.114 B, times alpha) of the top 15 % of the part of the cover that is
     * visible after a centre crop into a box of [aspect] (width / height); cached per cover and aspect (0.1 steps).
     */
    suspend fun topLuminance(context: Context, url: String, aspect: Float): Float? {
        val a = Math.round(aspect * 10f) / 10f
        val key = "$url#$a"
        luminance.get(key)?.let { return it }
        val src = load(context, url, 64) ?: return null
        val value =
            withContext(Dispatchers.Default) {
                val w = src.width
                val h = src.height
                if (w <= 0 || h <= 0 || a <= 0f) return@withContext null
                // visible part of the image in a box of that aspect, centred
                val visW: Float
                val visH: Float
                if (w.toFloat() / h > a) {
                    visH = h.toFloat()
                    visW = h * a
                } else {
                    visW = w.toFloat()
                    visH = w / a
                }
                val left = ((w - visW) / 2f).toInt().coerceAtLeast(0)
                val top = ((h - visH) / 2f).toInt().coerceAtLeast(0)
                val right = (left + visW).toInt().coerceAtMost(w)
                val bottom = (top + visH * 0.15f).toInt().coerceIn(top + 1, h)
                val bmp = src.copy(Bitmap.Config.ARGB_8888, false)
                var sum = 0.0
                var n = 0
                for (y in top until bottom) {
                    for (x in left until right) {
                        val p = bmp.getPixel(x, y)
                        val al = (p ushr 24) / 255.0
                        val l = (0.299 * ((p shr 16) and 0xFF) + 0.587 * ((p shr 8) and 0xFF) + 0.114 * (p and 0xFF)) / 255.0
                        sum += l * al
                        n++
                    }
                }
                if (n == 0) null else (sum / n).toFloat()
            } ?: return null
        luminance.put(key, value)
        return value
    }
}

/** The pre-blurred background picture of [url]; the previous one stays while the next is prepared. */
@Composable
internal fun rememberBlurredCover(url: String?): ImageBitmap? {
    val context = LocalContext.current
    // a picture made before is there in the first frame (the player background is composed anew at every opening)
    var shown by remember { mutableStateOf(url?.let { CoverBitmaps.cachedBlurred(it) }) }
    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect
        CoverBitmaps.blurred(context, url)?.let { shown = it }
    }
    return shown
}

/** The Panel kontrol's frosted cover of [url]; the previous one stays while the next is prepared. */
@Composable
internal fun rememberFrost(url: String?): CoverBitmaps.Frost? {
    val context = LocalContext.current
    var shown by remember { mutableStateOf(url?.let { CoverBitmaps.cachedFrost(it) }) }
    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect
        CoverBitmaps.frost(context, url)?.let { shown = it }
    }
    return shown
}

/** The luminance of the top of the visible cover, or null until known. */
@Composable
internal fun rememberTopLuminance(url: String?, aspect: Float): Float? {
    val context = LocalContext.current
    var value by remember(url) { mutableStateOf(url?.let { CoverBitmaps.cachedLuminance(it, aspect) }) }
    LaunchedEffect(url, Math.round(aspect * 10f)) {
        if (url == null) return@LaunchedEffect
        value = CoverBitmaps.topLuminance(context, url, aspect)
    }
    return value
}
