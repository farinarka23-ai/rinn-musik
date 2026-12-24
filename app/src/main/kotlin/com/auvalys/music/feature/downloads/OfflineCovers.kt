package com.auvalys.music.feature.downloads

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.util.Log
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import com.auvalys.music.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Permanent medium-size (544 px) copies of covers, so downloaded songs, their albums and recently played songs show
 * their pictures offline. Kept in app files (not the cache), keyed by the image address without its size part.
 * At most 3 MB per picture and 150 MB in total; when over, the oldest go until 135 MB are left.
 */
object OfflineCovers {
    private const val TAG = "AuvalysCovers"
    private const val MAX_FILE = 3L * 1024 * 1024
    private const val MAX_TOTAL = 150L * 1024 * 1024
    private const val TRIM_TO = 135L * 1024 * 1024

    private val lock = Mutex()

    @Volatile private var client: OkHttpClient? = null

    fun dir(context: Context): File = File(context.filesDir, "covers_offline")

    private fun http(graph: AppGraph): OkHttpClient =
        client ?: graph.http.newBuilder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build().also { client = it }

    private fun isGoogleImage(url: String) = url.contains("googleusercontent.com") || url.contains("ggpht.com")

    /** The address without its size part (same picture at any size = one copy). */
    fun keyOf(url: String): String {
        if (isGoogleImage(url)) {
            val i = url.lastIndexOf('=')
            if (i > 0) {
                val tail = url.substring(i + 1)
                if (tail.isNotEmpty() && tail[0] in "wsh" && tail.getOrNull(1)?.isDigit() == true) return url.substring(0, i)
            }
            return url
        }
        if (url.contains("ytimg.com")) return url.substringBefore('?')
        return url
    }

    private fun fileName(key: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** The kept copy of a picture, or null. */
    fun fileFor(context: Context, url: String): File? {
        if (!url.startsWith("http")) return null
        val f = File(dir(context), fileName(keyOf(url)))
        return f.takeIf { it.isFile && it.length() > 0 }
    }

    /** Keeps a copy of [url] when there is none yet. Returns true when a copy exists afterwards. */
    suspend fun save(context: Context, graph: AppGraph, url: String?): Boolean {
        if (url == null || !url.startsWith("http")) return false
        if (fileFor(context, url) != null) return true
        return withContext(Dispatchers.IO) {
            val key = keyOf(url)
            val target = File(dir(context), fileName(key))
            val fetch = if (isGoogleImage(url) && key != url) "$key=w544-h544-l90-rj" else url
            try {
                dir(context).mkdirs()
                val tmp = File(target.path + ".tmp")
                http(graph).newCall(Request.Builder().url(fetch).get().build()).execute().use { r ->
                    if (!r.isSuccessful) return@withContext false
                    val body = r.body ?: return@withContext false
                    if (body.contentLength() > MAX_FILE) return@withContext false
                    var size = 0L
                    tmp.outputStream().use { out ->
                        val input = body.byteStream()
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            size += n
                            if (size > MAX_FILE) {
                                out.close()
                                tmp.delete()
                                return@withContext false
                            }
                            out.write(buf, 0, n)
                        }
                    }
                    if (size == 0L) {
                        tmp.delete()
                        return@withContext false
                    }
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                trim(context)
                true
            } catch (e: Exception) {
                Log.d(TAG, "keeping cover failed: ${e.message}")
                false
            }
        }
    }

    /** Deletes the oldest copies when the store is over 150 MB, down to 135 MB. */
    private suspend fun trim(context: Context) {
        lock.withLock {
            val files = dir(context).listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
            var total = files.sumOf { it.length() }
            if (total <= MAX_TOTAL) return
            for (f in files.sortedBy { it.lastModified() }) {
                if (total <= TRIM_TO) break
                val len = f.length()
                if (f.delete()) total -= len
            }
        }
    }

    fun sizeBytes(context: Context): Long = dir(context).listFiles()?.sumOf { it.length() } ?: 0L

    /**
     * 30 s after the player starts: copies the covers of downloads first, then of library songs, 120 ms apart.
     * Stops when there is no network, the network is metered, or data saver is on.
     */
    suspend fun backgroundPass(context: Context, graph: AppGraph) {
        runCatching {
            val urls = LinkedHashSet<String>()
            val done = graph.db.downloads().allNow().filter { it.state == Downloads.DONE }.map { it.songId }
            val songs = com.auvalys.music.feature.library.chunked(done) { graph.db.songs().getMany(it) }
            for (s in songs) s.thumbnailUrl?.let(urls::add)
            for (albumId in songs.mapNotNull { it.albumId }.distinct()) graph.db.albums().get(albumId)?.thumbnailUrl?.let(urls::add)
            for (s in graph.db.songs().library().first()) s.thumbnailUrl?.let(urls::add)
            for (url in urls) {
                if (!url.startsWith("http") || fileFor(context, url) != null) continue
                if (!backgroundAllowed(context)) return
                save(context, graph, url)
                delay(120)
            }
        }.onFailure { Log.w(TAG, "background cover pass stopped", it) }
    }

    private fun backgroundAllowed(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        if (!DownloadEngine.hasNetwork(context)) return false
        if (cm.isActiveNetworkMetered) return false
        if (Build.VERSION.SDK_INT >= 24 && cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED) return false
        return true
    }
}

/** Shows the kept copy of a cover when loading it fails (offline, removed picture). */
class OfflineCoverInterceptor(private val context: Context) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val result = chain.proceed()
        if (result !is ErrorResult) return result
        val url =
            when (val data = chain.request.data) {
                is String -> data
                is android.net.Uri -> data.toString()
                is coil3.Uri -> data.toString()
                else -> return result
            }
        val file = OfflineCovers.fileFor(context, url) ?: return result
        return chain.withRequest(chain.request.newBuilder().data(file).build()).proceed()
    }
}
