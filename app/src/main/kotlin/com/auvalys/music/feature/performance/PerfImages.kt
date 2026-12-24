package com.auvalys.music.feature.performance

import coil3.SingletonImageLoader
import coil3.compose.ConstraintsSizeResolver
import coil3.compose.DrawScopeSizeResolver
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.size.Dimension
import coil3.size.Size

/**
 * "Kualitas gambar: Hemat" (FEATURES 25.8): pictures shown on screen are decoded at 70 % of their box (exports,
 * notifications and the player's small helper pictures ask for an exact size and are left alone), and the picture
 * memory holds half of its normal size. Both follow the switch at once.
 */
object PerfImages : Interceptor {
    const val SCALE = 0.7f
    private const val MIN_PX = 48

    @Volatile private var cacheFull: Boolean? = null

    /** The memory's size as the loader was built (before this ever changed it). */
    private var normalMax = 0L

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val full = PerfMode.current.fullImages
        if (cacheFull != full) syncCache(chain, full)
        if (full) return chain.proceed()
        val resolver = chain.request.sizeResolver
        // only the sizes of on-screen pictures (Compose boxes); a fixed size was asked for on purpose
        if (resolver !is ConstraintsSizeResolver && resolver !is DrawScopeSizeResolver) return chain.proceed()
        val size = chain.size
        val smaller = Size(shrink(size.width), shrink(size.height))
        return chain.withSize(smaller).proceed()
    }

    private fun shrink(d: Dimension): Dimension =
        if (d is Dimension.Pixels && d.px > MIN_PX) Dimension((d.px * SCALE).toInt().coerceAtLeast(MIN_PX)) else d

    private fun syncCache(chain: Interceptor.Chain, full: Boolean) {
        runCatching {
            val cache = SingletonImageLoader.get(chain.request.context).memoryCache ?: return
            synchronized(this) {
                if (normalMax == 0L) normalMax = cache.maxSize
                cache.maxSize = if (full) normalMax else normalMax / 2
                cacheFull = full
            }
            android.util.Log.i("AuvalysPerf", "picture memory: ${cache.maxSize / (1024 * 1024)} MB (${if (full) "normal" else "hemat"})")
        }
    }
}
