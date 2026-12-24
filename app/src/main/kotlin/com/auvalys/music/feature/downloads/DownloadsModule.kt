package com.auvalys.music.feature.downloads

import android.content.Context
import android.util.Log
import coil3.ComponentRegistry
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.PlayerPlugin
import com.auvalys.music.feature.library.LocalIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import okio.Path.Companion.toOkioPath

/** Hooks of the downloads area, used by [com.auvalys.music.feature.library.LibraryFeature]. */
object DownloadsModule {
    private const val TAG = "AuvalysDownloads"

    fun onAppStart(context: Context, graph: AppGraph) {
        val app = context.applicationContext
        DownloadEngine.init(app, graph)
        SongCache.watchSettings(app)
        watchLikes(app, graph)
    }

    fun playerPlugin(): PlayerPlugin? = DownloadsPlugin

    /** Image loader parts (offline cover copies). */
    fun addImageComponents(context: Context, registry: ComponentRegistry.Builder) {
        registry.add(OfflineCoverInterceptor(context.applicationContext))
    }

    /** Image loader settings: disk cache size from Storage settings (read at start), memory cache 25 %. */
    fun configureImages(context: Context, builder: ImageLoader.Builder): ImageLoader.Builder {
        val app = context.applicationContext
        val mb = runCatching { app.getSharedPreferences(IMAGE_PREFS, Context.MODE_PRIVATE).getInt(IMAGE_KEY, 512) }.getOrDefault(512)
        builder.memoryCache { MemoryCache.Builder().maxSizePercent(app, 0.25).build() }
        if (mb <= 0) {
            builder.diskCache { null }
        } else {
            builder.diskCache {
                DiskCache.Builder()
                    .directory(app.cacheDir.resolve("image_cache").toOkioPath())
                    .maxSizeBytes(mb * DownloadPrefs.MB)
                    .build()
            }
        }
        return builder
    }

    /*
     * The image loader is built before the settings store can be read without blocking, so the image cache size is
     * mirrored into a tiny SharedPreferences file whenever it changes.
     */
    internal const val IMAGE_PREFS = "downloads_images"
    internal const val IMAGE_KEY = "image_cache_max_mb"

    internal fun mirrorImageLimit(context: Context, mb: Int) {
        runCatching { context.getSharedPreferences(IMAGE_PREFS, Context.MODE_PRIVATE).edit().putInt(IMAGE_KEY, mb).apply() }
    }

    /** Likes made outside the library's own menus (player heart, notification): auto-download when switched on. */
    private fun watchLikes(context: Context, graph: AppGraph) {
        graph.scope.launch(Dispatchers.IO) {
            graph.prefs.flow(DownloadPrefs.ImageCacheMaxMb).collect { mirrorImageLimit(context, it) }
        }
        graph.scope.launch(Dispatchers.IO) {
            var previous: Set<String>? = null
            runCatching {
                graph.db.songs().likedIds().distinctUntilChanged().collect { rows ->
                    val now = System.currentTimeMillis()
                    val current = rows.mapTo(HashSet(rows.size)) { it.id }
                    val before = previous
                    previous = current
                    if (before == null) return@collect
                    val fresh = rows.filter { it.id !in before && !LocalIds.isLocal(it.id) && now - it.likedAt <= 60_000 }.map { it.id }
                    // a big jump is an account sync, not the user
                    if (fresh.isEmpty() || fresh.size > 5) return@collect
                    if (graph.prefs.now(DownloadPrefs.AutoOnLike)) DownloadEngine.enqueue(context, graph, fresh)
                }
            }.onFailure { Log.w(TAG, "watching likes stopped", it) }
        }
    }
}
