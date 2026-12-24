package com.auvalys.music.feature.downloads

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import com.auvalys.music.graph
import com.auvalys.music.playback.SongUris
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.TreeSet

/**
 * The player cache: the one [SimpleCache] of the app (folder cacheDir/audio). Its size limit and the on/off switch
 * follow the Storage settings and apply at once, without a restart. A song's cache key is its item URI
 * ("auvalys://song/<id>"), so one song is one cached resource. Keys are made from the song id only, so an item that still
 * plays an older "zaneva://song/<id>" or "auralys://song/<id>" address reaches the same cached bytes.
 */
@OptIn(UnstableApi::class)
object SongCache {
    private const val TAG = "AuvalysCache"

    @Volatile private var cache: SimpleCache? = null

    private val evictor = AdjustableLruEvictor(1024 * DownloadPrefs.MB)

    @Volatile private var enabled = true

    @Volatile private var maxMb = 1024

    @Volatile private var watching = false

    fun keyOf(songId: String): String = SongUris.song(songId)

    /**
     * The key of one song in one format family. [variant] null is the ordinary (YouTube) key and stays exactly what
     * [keyOf] always was, so caches and downloads written before keep working; a Hi-Fi tier adds its own suffix, so
     * FLAC bytes and YouTube bytes of the same song never share an entry.
     */
    fun keyOf(songId: String, variant: String?): String = if (variant == null) keyOf(songId) else keyOf(songId) + "#" + variant

    /** Is every byte of the song in the cache, in the format family [variant]? Returns its length when it is. */
    fun fullyCached(songId: String, variant: String?): Long? {
        val c = cache ?: return null
        val key = keyOf(songId, variant)
        return runCatching {
            val length = ContentMetadata.getContentLength(c.getContentMetadata(key))
            if (length > 0 && c.isCached(key, 0, length)) length else null
        }.getOrNull()
    }

    /** The cache; made on first use (call it off the main thread when you can, it reads its index). */
    fun get(context: Context): SimpleCache {
        cache?.let { return it }
        return synchronized(this) {
            cache ?: SimpleCache(
                File(context.applicationContext.cacheDir, "audio"),
                evictor,
                StandaloneDatabaseProvider(context.applicationContext),
            ).also {
                cache = it
                watchSettings(context)
            }
        }
    }

    /** The cache if it was made already (never makes it). */
    fun peek(): SimpleCache? = cache

    /** True while the player may read and write the cache. */
    val active: Boolean get() = enabled && maxMb != 0

    private fun limitBytes(mb: Int): Long = if (mb < 0) Long.MAX_VALUE else mb * DownloadPrefs.MB

    /** Follows the two settings for the rest of the process. */
    fun watchSettings(context: Context) {
        if (watching) return
        watching = true
        val graph = context.applicationContext.graph
        graph.scope.launch(Dispatchers.IO) {
            graph.prefs.flow(DownloadPrefs.CacheEnabled).collect { enabled = it }
        }
        graph.scope.launch(Dispatchers.IO) {
            graph.prefs.flow(DownloadPrefs.CacheMaxMb).collect { mb ->
                maxMb = mb
                val c = cache ?: return@collect
                runCatching { evictor.setLimit(c, limitBytes(mb)) }.onFailure { Log.w(TAG, "applying cache limit failed", it) }
                if (mb == 0) clearNow(context)
            }
        }
    }

    /**
     * The data source factory the player uses: reads and writes the cache while it is on, and goes straight to
     * [upstream] while it is off or set to 0.
     */
    fun factory(context: Context, upstream: DataSource.Factory): DataSource.Factory {
        val app = context.applicationContext
        watchSettings(app)
        return object : DataSource.Factory {
            private val cached by lazy {
                CacheDataSource.Factory()
                    .setCache(get(app))
                    .setUpstreamDataSourceFactory(upstream)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            }

            override fun createDataSource(): DataSource = if (active) cached.createDataSource() else upstream.createDataSource()
        }
    }

    /** Bytes the cache holds now (0 when it was not made yet). */
    fun usedBytes(): Long = runCatching { cache?.cacheSpace ?: 0L }.getOrDefault(0L)

    /** Is every byte of the song in the cache? Returns its length when it is, else null. */
    fun fullyCached(songId: String): Long? {
        val c = cache ?: return null
        val key = keyOf(songId)
        return runCatching {
            val length = ContentMetadata.getContentLength(c.getContentMetadata(key))
            if (length > 0 && c.isCached(key, 0, length)) length else null
        }.getOrNull()
    }

    /** Removes one song's bytes (worker thread). */
    fun removeSong(context: Context, songId: String) {
        val c = cache ?: if (File(context.cacheDir, "audio").exists()) get(context) else return
        // every format family of the song: the plain key and each Hi-Fi tier's own entry
        val keys = listOf(keyOf(songId)) + com.auvalys.music.playback.HifiQuality.entries.map { keyOf(songId, it.cacheVariant) }
        for (key in keys) runCatching { c.removeResource(key) }.onFailure { Log.w(TAG, "removing $songId from cache failed", it) }
    }

    /** Removes every cached song (worker thread). */
    fun clearNow(context: Context) {
        val c = runCatching { get(context) }.getOrNull() ?: return
        runCatching {
            for (key in c.keys.toList()) c.removeResource(key)
        }.onFailure { Log.w(TAG, "clearing cache failed", it) }
    }

    /**
     * Least-recently-used eviction like Media3's own, but the limit can change while the cache runs. All callbacks
     * come under the cache's lock; [setLimit] takes the same lock.
     */
    private class AdjustableLruEvictor(@Volatile private var maxBytes: Long) : CacheEvictor {
        private val spans =
            TreeSet<CacheSpan> { a, b ->
                when {
                    a.lastTouchTimestamp < b.lastTouchTimestamp -> -1
                    a.lastTouchTimestamp > b.lastTouchTimestamp -> 1
                    else -> a.compareTo(b)
                }
            }
        private var current = 0L

        fun setLimit(cache: Cache, bytes: Long) {
            synchronized(cache) {
                maxBytes = bytes
                evict(cache, 0)
            }
        }

        override fun requiresCacheSpanTouches(): Boolean = true

        override fun onCacheInitialized() {}

        override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
            if (length != C.LENGTH_UNSET.toLong()) evict(cache, length)
        }

        override fun onSpanAdded(cache: Cache, span: CacheSpan) {
            spans.add(span)
            current += span.length
            evict(cache, 0)
        }

        override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
            if (spans.remove(span)) current -= span.length
        }

        override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
            onSpanRemoved(cache, oldSpan)
            onSpanAdded(cache, newSpan)
        }

        private fun evict(cache: Cache, required: Long) {
            val limit = maxBytes
            if (limit == Long.MAX_VALUE) return
            while (current + required > limit && spans.isNotEmpty()) {
                val oldest = spans.first()
                try {
                    cache.removeSpan(oldest)
                } catch (e: Exception) {
                    Log.w(TAG, "evicting failed", e)
                }
                // never loop forever when the cache did not report the removal
                if (spans.isNotEmpty() && spans.first() === oldest) {
                    spans.remove(oldest)
                    current -= oldest.length
                }
            }
        }
    }
}
