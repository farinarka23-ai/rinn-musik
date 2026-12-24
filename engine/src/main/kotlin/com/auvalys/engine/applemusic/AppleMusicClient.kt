package com.auvalys.engine.applemusic

import com.auvalys.engine.json.at
import com.auvalys.engine.json.items
import com.auvalys.engine.json.num
import com.auvalys.engine.json.str
import com.auvalys.engine.spotify.PlayingSong
import com.auvalys.engine.spotify.TextMatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.Duration
import java.util.Base64

/** Where the Apple Music web token is kept between runs. */
interface AppleTokenStore {
    /** The stored token and its expiry (epoch ms), or null. */
    fun load(): Pair<String, Long>?

    fun save(token: String, expiresAtMs: Long)
}

class MemoryAppleTokenStore : AppleTokenStore {
    @Volatile private var v: Pair<String, Long>? = null

    override fun load() = v

    override fun save(token: String, expiresAtMs: Long) {
        v = token to expiresAtMs
    }
}

/** An album of Apple Music's catalog with its motion artwork playlists (HLS master addresses), best first. */
data class AppleAlbum(val id: String, val name: String, val artistName: String, val motionVideos: List<String>)

data class AppleSong(val id: String, val name: String, val artistName: String, val albumName: String?, val albumId: String?, val durationMs: Long?)

class AppleMusicException(val status: Int, message: String) : IOException(message)

/**
 * Apple Music motion artwork (FEATURES 20): catalog lookups on amp-api.music.apple.com with the public token Apple's
 * own web player uses, and turning the HLS motion video into one plain MP4. Only public catalog data is read; no Apple
 * account is involved.
 */
class AppleMusicClient(
    base: OkHttpClient,
    private val tokens: AppleTokenStore = MemoryAppleTokenStore(),
    private val storefront: String = "us",
    /** A copy shipped with the app, tried before reading a fresh one; empty when none is shipped. */
    private val builtInToken: String? = null,
) {
    private val api =
        base.newBuilder().connectTimeout(Duration.ofSeconds(6)).readTimeout(Duration.ofSeconds(10)).callTimeout(Duration.ofSeconds(15)).build()
    private val slow =
        base.newBuilder().connectTimeout(Duration.ofSeconds(6)).readTimeout(Duration.ofSeconds(15)).callTimeout(Duration.ofSeconds(40)).build()
    private val tokenLock = Mutex()

    @Volatile private var failedScrapeAt = 0L

    @Volatile private var rejected: String? = null

    // ---------------------------------------------------------------- token

    private suspend fun token(): String? {
        val now = System.currentTimeMillis()
        tokens.load()?.let { (t, exp) -> if (t != rejected && exp - now > DAY_MS) return t }
        builtInToken?.takeIf { it.isNotBlank() && it != rejected }?.let { t ->
            val exp = jwtExpiry(t)
            if (exp != null && exp - now > DAY_MS) return t
        }
        return tokenLock.withLock {
            tokens.load()?.let { (t, exp) -> if (t != rejected && exp - System.currentTimeMillis() > DAY_MS) return@withLock t }
            if (System.currentTimeMillis() - failedScrapeAt < 30 * 60_000L) return@withLock null
            val fresh = runCatching { scrapeToken() }.getOrNull()
            if (fresh == null) {
                failedScrapeAt = System.currentTimeMillis()
                null
            } else {
                tokens.save(fresh, jwtExpiry(fresh) ?: (System.currentTimeMillis() + 7 * DAY_MS))
                fresh
            }
        }
    }

    /** Reads the web player's token from the script bundles of music.apple.com/us/new. */
    private suspend fun scrapeToken(): String? {
        val page = get(slow, "https://music.apple.com/us/new", emptyMap(), 8L * 1024 * 1024)
        val scripts = SCRIPT.findAll(page).map { it.groupValues[1] }.distinct().toList()
        for (s in scripts.take(6)) {
            val url = if (s.startsWith("http")) s else "https://music.apple.com$s"
            if (!url.startsWith("https://music.apple.com/")) continue
            val js = runCatching { get(slow, url, emptyMap(), 16L * 1024 * 1024) }.getOrNull() ?: continue
            for (m in JWT.findAll(js)) {
                val t = m.value
                val exp = jwtExpiry(t) ?: continue
                if (exp > System.currentTimeMillis()) return t
            }
        }
        return null
    }

    // ---------------------------------------------------------------- catalog

    private suspend fun catalog(path: String, params: Map<String, String>): JsonElement? {
        repeat(2) { attempt ->
            val t = token() ?: return null
            val url =
                "https://amp-api.music.apple.com/v1/catalog/$storefront/$path".toHttpUrl().newBuilder().apply {
                    for ((k, v) in params) addQueryParameter(k, v)
                }.build().toString()
            try {
                val text =
                    get(
                        api,
                        url,
                        mapOf(
                            "Authorization" to "Bearer $t",
                            "Origin" to "https://music.apple.com",
                            "Referer" to "https://music.apple.com/",
                            "Accept" to "application/json",
                        ),
                        4L * 1024 * 1024,
                    )
                return ApplePages.element(text)
            } catch (e: AppleMusicException) {
                if ((e.status == 401 || e.status == 403) && attempt == 0) {
                    rejected = t
                    return@repeat
                }
                if (e.status == 404) return null
                throw e
            }
        }
        return null
    }

    private fun motionOf(attrs: JsonElement?): List<String> {
        val v = attrs.at("editorialVideo")
        return listOf("motionDetailSquare", "motionSquareVideo1x1", "motionDetailTall", "motionTallVideo3x4")
            .mapNotNull { v.at(it, "video").str()?.takeIf { u -> u.startsWith("https://") } }
    }

    private fun albumOf(d: JsonElement): AppleAlbum? {
        val id = d.at("id").str() ?: return null
        val a = d.at("attributes")
        return AppleAlbum(id, a.at("name").str().orEmpty(), a.at("artistName").str().orEmpty(), motionOf(a))
    }

    suspend fun searchAlbums(term: String, limit: Int = 10): List<AppleAlbum> {
        val root = catalog("search", mapOf("term" to term, "types" to "albums", "limit" to "$limit", "extend" to "editorialVideo")) ?: return emptyList()
        return root.at("results", "albums", "data").items().mapNotNull(::albumOf)
    }

    suspend fun searchSongs(term: String, limit: Int = 10): List<AppleSong> {
        val root = catalog("search", mapOf("term" to term, "types" to "songs", "limit" to "$limit")) ?: return emptyList()
        return root.at("results", "songs", "data").items().mapNotNull { d ->
            val id = d.at("id").str() ?: return@mapNotNull null
            val a = d.at("attributes")
            val albumId =
                d.at("relationships", "albums", "data", 0, "id").str()
                    ?: a.at("url").str()?.let { u -> ALBUM_IN_URL.find(u)?.groupValues?.get(1) }
            AppleSong(id, a.at("name").str().orEmpty(), a.at("artistName").str().orEmpty(), a.at("albumName").str(), albumId, a.at("durationInMillis").num())
        }
    }

    suspend fun album(id: String): AppleAlbum? {
        val root = catalog("albums/$id", mapOf("extend" to "editorialVideo")) ?: return null
        return root.at("data", 0)?.let(::albumOf)
    }

    /**
     * The motion artwork playlists for [song], best first, or empty. Step 1 by album: the matching album decides (a
     * matching album without video means none). Step 2 through the song: the first matching song's album.
     */
    suspend fun motionArtwork(song: PlayingSong): List<String> {
        val artist = song.primaryArtist
        if (artist.isBlank()) return emptyList()
        val albumName = song.album?.takeIf { it.isNotBlank() }
        if (albumName != null) {
            val albums = searchAlbums("$artist $albumName")
            val hit = albums.firstOrNull { titleMatches(it.name, albumName) && artistMatches(it.artistName, artist) }
            if (hit != null) return hit.motionVideos
        }
        val songs = searchSongs("$artist ${TextMatch.cleanTitle(song.title)}")
        val s = songs.firstOrNull { titleMatches(it.name, song.title) && artistMatches(it.artistName, artist) } ?: return emptyList()
        val albumId = s.albumId ?: return emptyList()
        return album(albumId)?.motionVideos.orEmpty()
    }

    /** One plain MP4 address for an HLS motion playlist, or null. */
    suspend fun resolveMp4(masterUrl: String): String? {
        val master = get(slow, masterUrl, emptyMap(), 2L * 1024 * 1024)
        val variant = Hls.choose(Hls.variants(master, masterUrl)) ?: return null
        val media = get(slow, variant.uri, emptyMap(), 4L * 1024 * 1024)
        return Hls.singleFile(media, variant.uri)
    }

    /** Downloads [url] into [sink], at most [maxBytes]. */
    suspend fun download(url: String, maxBytes: Long, sink: java.io.OutputStream) {
        if (!url.startsWith("https://")) throw AppleMusicException(0, "refused")
        val req = Request.Builder().url(url).header("User-Agent", UA).build()
        withContext(Dispatchers.IO) {
            slow.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw AppleMusicException(r.code, "HTTP ${r.code}")
                val body = r.body ?: throw AppleMusicException(0, "empty")
                if (body.contentLength() > maxBytes) throw AppleMusicException(0, "too large")
                val src = body.byteStream()
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = src.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw AppleMusicException(0, "too large")
                    sink.write(buf, 0, n)
                }
            }
        }
    }

    private suspend fun get(client: OkHttpClient, url: String, headers: Map<String, String>, maxBytes: Long): String =
        withContext(Dispatchers.IO) {
            val b = Request.Builder().url(url).header("User-Agent", UA)
            for ((k, v) in headers) b.header(k, v)
            try {
                client.newCall(b.build()).execute().use { r ->
                    if (!r.isSuccessful) throw AppleMusicException(r.code, "HTTP ${r.code}")
                    val body = r.body ?: return@use ""
                    if (body.contentLength() > maxBytes) throw AppleMusicException(0, "too large")
                    val src = body.source()
                    if (src.request(maxBytes + 1)) throw AppleMusicException(0, "too large")
                    src.buffer.readUtf8()
                }
            } catch (e: AppleMusicException) {
                throw e
            } catch (e: IOException) {
                throw AppleMusicException(0, "network: ${e.javaClass.simpleName}")
            }
        }

    companion object {
        /** The desktop browser user agent (sealed in the app, see [com.auvalys.engine.net.BrowserAgents]). */
        val UA: String get() = com.auvalys.engine.net.BrowserAgents.chrome142
        private const val DAY_MS = 24L * 3600 * 1000
        private val SCRIPT = Regex("""<script[^>]+src="(/assets/[^"]+\.js|https://music\.apple\.com/assets/[^"]+\.js)"""")
        private val JWT = Regex("eyJh[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{20,}\\.[A-Za-z0-9_-]{20,}")
        private val ALBUM_IN_URL = Regex("/album/(?:[^/?]+/)?([0-9]+)")

        /** Expiry of a JWT in epoch ms (its "exp" claim), or null. */
        fun jwtExpiry(token: String): Long? {
            val parts = token.split('.')
            if (parts.size != 3) return null
            val payload = runCatching { String(Base64.getUrlDecoder().decode(parts[1].padEnd((parts[1].length + 3) / 4 * 4, '=')), Charsets.UTF_8) }.getOrNull() ?: return null
            val o = runCatching { ApplePages.element(payload) as? JsonObject }.getOrNull() ?: return null
            val exp = runCatching { o["exp"]?.jsonPrimitive?.content?.toLongOrNull() }.getOrNull() ?: return null
            return exp * 1000
        }

        /** Equal after normalisation, or one a whole-word prefix of the other (at least 4 characters). */
        fun titleMatches(a: String, b: String): Boolean {
            val x = TextMatch.normalize(TextMatch.cleanTitle(a))
            val y = TextMatch.normalize(TextMatch.cleanTitle(b))
            if (x.isEmpty() || y.isEmpty()) return false
            return x == y || TextMatch.isWordPrefix(x, y)
        }

        /** Whole-word containment either way. */
        fun artistMatches(candidate: String, wanted: String): Boolean {
            val c = TextMatch.normalize(candidate)
            val w = TextMatch.normalize(wanted)
            if (c.isEmpty() || w.isEmpty()) return false
            return TextMatch.containsWords(c, w) || TextMatch.containsWords(w, c)
        }
    }
}
