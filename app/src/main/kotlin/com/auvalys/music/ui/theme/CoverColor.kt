package com.auvalys.music.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.palette.graphics.Palette
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.materialkolor.score.Score
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The colour of a cover (spec 1.7): the thumbnail loaded at 128 px (no hardware bitmap, caches on), its swatches from
 * AndroidX Palette (at most 8 colours, Palette's own resize and filter), ranked by MaterialKolor's Material Color
 * Utilities [Score] (HCT, chroma at least 5, hue share above 1 %, 0.7 x proportion + the chroma term). A cover
 * without a usable colourful swatch has no colour (null: no wash, no tint). Kept per thumbnail URL for the session.
 */
object CoverColor {
    /** Colour of the cover that is playing now (null = nothing playing, not known yet, or no usable colour). */
    var current: Color? by mutableStateOf(null)
        internal set

    private val cache = LruCache<String, Int>(512)
    private val gradientCache = LruCache<String, Int>(64)

    /** Score's fallback; never a real colour (alpha 0), so it marks "no usable colour". */
    private const val SENTINEL = 0x00C0FFEE
    private const val NONE = 0x00000001
    private const val GREY = 0xFF2A2A2A.toInt()

    private suspend fun load(context: Context, url: String, px: Int): Bitmap? =
        try {
            val request =
                ImageRequest.Builder(context)
                    .data(url)
                    .size(px)
                    .allowHardware(false)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .networkCachePolicy(CachePolicy.ENABLED)
                    .build()
            (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }

    /** rgb -> population of the swatches of [bitmap] ([maxColors] null = Palette's default 16). */
    private fun swatches(bitmap: Bitmap, maxColors: Int?): Map<Int, Int> {
        val bmp = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        val builder = Palette.from(bmp)
        if (maxColors != null) builder.maximumColorCount(maxColors)
        return builder.generate().swatches.associate { (it.rgb or (0xFF shl 24)) to it.population }
    }

    /** The top-ranked swatch: `Score.score(map, desired = 1, fallback, filter = true)`. */
    private fun best(swatches: Map<Int, Int>, fallback: Int): Int = Score.score(swatches, 1, fallback, true).firstOrNull() ?: fallback

    /** The cover colour of [url], or null (nothing colourful). */
    suspend fun of(context: Context, url: String?): Color? {
        if (url.isNullOrEmpty()) return null
        cache.get(url)?.let { return if (it == NONE) null else Color(it) }
        val bitmap = load(context, url, 128) ?: return null
        val color =
            withContext(Dispatchers.Default) {
                runCatching {
                    val best = best(swatches(bitmap, 8), SENTINEL)
                    if (best == SENTINEL) NONE else best
                }.getOrDefault(NONE)
            }
        cache.put(url, color)
        return if (color == NONE) null else Color(color)
    }

    /**
     * The base of the mini player's "Gradien" background (6.4.3): the cover at 64 px, Palette's default 16 colours,
     * the top-ranked colour with the fallback #2A2A2A.
     */
    suspend fun forGradient(context: Context, url: String?): Color? {
        if (url.isNullOrEmpty()) return null
        gradientCache.get(url)?.let { return Color(it) }
        val bitmap = load(context, url, 64) ?: return null
        val color =
            withContext(Dispatchers.Default) {
                runCatching { best(swatches(bitmap, null), GREY) }.getOrDefault(GREY)
            }
        gradientCache.put(url, color)
        return Color(color)
    }
}
