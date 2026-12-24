package com.auvalys.music.feature.imports

import com.auvalys.music.AppGraph
import com.auvalys.engine.applemusic.AppleLinks
import com.auvalys.engine.applemusic.ApplePages
import com.auvalys.engine.model.Track
import com.auvalys.engine.spotify.SpotifyClient
import com.auvalys.engine.spotify.SpotifyKind
import com.auvalys.engine.spotify.SpotifyLinks
import com.auvalys.engine.spotify.SpotifyParsers
import com.auvalys.engine.spotify.SpotifyRef
import com.auvalys.engine.spotify.firstLinkIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

enum class ImportService(val importedFrom: String) {
    SPOTIFY("spotify"),
    APPLE_MUSIC("apple_music"),
}

/** Why an import stopped; each has its own message under the link field. */
class ImportProblem(val kind: Kind) : Exception(kind.name) {
    enum class Kind { NOT_RECOGNISED, UNREADABLE, EMPTY, NONE_FOUND, SAVE_FAILED }
}

sealed interface ImportProgress {
    data object Reading : ImportProgress

    /** Long Spotify playlists: the public page is scrolled in a hidden browser. */
    data class ReadingWhole(val read: Int, val total: Int?) : ImportProgress

    data class Finding(val found: Int, val checked: Int, val total: Int) : ImportProgress

    data object Saving : ImportProgress
}

/** What the hidden browser read of a long Spotify playlist. */
class LongRead(val songs: List<WantedSong>, val announced: Int?, val failure: String?)

data class ImportResult(
    val playlistId: String,
    val name: String,
    val saved: Int,
    /** "Title - Artist" of songs not found, in source order. */
    val missing: List<String>,
    /** The source says it has more songs than were read. */
    val declared: Int?,
    val read: Int,
    /** Technical details when reading the whole long playlist failed (only the first ones were imported). */
    val longReadFailure: String?,
)

/**
 * Import by link (FEATURES 30.3): read the public playlist or album page, find each song on YouTube Music (3 searches
 * at once, 150 ms pause after each) and save the found songs as a new local playlist in source order.
 */
class LinkImporter(private val graph: AppGraph) {
    private val http =
        graph.http.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    private val matcher = SongMatcher(graph.youtube)

    /** Is [text] a link this service can import? (Only checks the shape; short links count.) */
    fun recognises(service: ImportService, text: String): Boolean {
        val link = firstLinkIn(text) ?: return false
        return when (service) {
            ImportService.SPOTIFY -> SpotifyLinks.parse(link) != null || SpotifyLinks.isShortLink(link)
            ImportService.APPLE_MUSIC -> AppleLinks.parse(link) != null
        }
    }

    suspend fun run(
        service: ImportService,
        text: String,
        defaultName: String,
        onProgress: (ImportProgress) -> Unit,
        readLong: suspend (SpotifyRef, (Int, Int?) -> Unit) -> LongRead?,
    ): ImportResult {
        onProgress(ImportProgress.Reading)
        val link = firstLinkIn(text) ?: throw ImportProblem(ImportProblem.Kind.NOT_RECOGNISED)
        var title: String?
        var cover: String?
        var songs: List<WantedSong>
        var declared: Int? = null
        var longFailure: String? = null
        when (service) {
            ImportService.SPOTIFY -> {
                val ref = spotifyRef(link) ?: throw ImportProblem(ImportProblem.Kind.NOT_RECOGNISED)
                val html = page("https://open.spotify.com/embed/${ref.kind.path}/${ref.id}")
                val embed = SpotifyParsers.embed(html) ?: throw ImportProblem(ImportProblem.Kind.UNREADABLE)
                title = embed.title
                cover = embed.coverUrl
                songs = embed.tracks.map { WantedSong(it.title, it.artists, it.durationMs?.let { ms -> (ms / 1000).toInt() }) }
                if (ref.kind == SpotifyKind.PLAYLIST && embed.tracks.size >= 100) {
                    onProgress(ImportProgress.ReadingWhole(0, null))
                    val long = readLong(ref) { read, total -> onProgress(ImportProgress.ReadingWhole(read, total)) }
                    if (long == null) {
                        longFailure = "The embedded browser (Android System WebView) is not available."
                    } else {
                        // a result that is not better than the first 100 keeps the 100
                        if (long.songs.size > songs.size) songs = long.songs
                        declared = long.announced
                        longFailure = long.failure
                    }
                }
            }
            ImportService.APPLE_MUSIC -> {
                val ref = AppleLinks.parse(link) ?: throw ImportProblem(ImportProblem.Kind.NOT_RECOGNISED)
                val apple = ApplePages.parse(page(ref.pageUrl)) ?: throw ImportProblem(ImportProblem.Kind.UNREADABLE)
                title = apple.title
                cover = apple.coverUrl
                songs = apple.tracks.map { WantedSong(it.title, it.artists, it.durationMs?.let { ms -> (ms / 1000).toInt() }, it.album) }
                declared = apple.declaredCount
            }
        }
        if (songs.isEmpty()) throw ImportProblem(ImportProblem.Kind.EMPTY)

        // finding songs on YouTube Music
        val total = songs.size
        val found = arrayOfNulls<Track>(total)
        val checked = AtomicInteger(0)
        val hits = AtomicInteger(0)
        onProgress(ImportProgress.Finding(0, 0, total))
        val gate = Semaphore(3)
        coroutineScope {
            songs.mapIndexed { i, s ->
                async {
                    gate.withPermit {
                        val t = runCatching { matcher.match(s) }.getOrElse { e -> if (e is kotlinx.coroutines.CancellationException) throw e else null }
                        found[i] = t
                        if (t != null) hits.incrementAndGet()
                        onProgress(ImportProgress.Finding(hits.get(), checked.incrementAndGet(), total))
                        delay(150)
                    }
                }
            }.forEach { it.await() }
        }
        val matched = found.filterNotNull()
        if (matched.isEmpty()) throw ImportProblem(ImportProblem.Kind.NONE_FOUND)

        onProgress(ImportProgress.Saving)
        val name = title?.takeIf { it.isNotBlank() } ?: defaultName
        val id =
            try {
                PlaylistSaver.save(graph, name, cover, matched, service.importedFrom)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                throw ImportProblem(ImportProblem.Kind.SAVE_FAILED)
            }
        val missing = songs.indices.filter { found[it] == null }.map { songs[it].label }
        return ImportResult(id, name, matched.distinctBy { it.videoId }.size, missing, declared, songs.size, longFailure)
    }

    private suspend fun spotifyRef(link: String): SpotifyRef? {
        SpotifyLinks.parse(link)?.let { return it }
        if (!SpotifyLinks.isShortLink(link)) return null
        // short links: follow the redirects, or find an open.spotify.com link in the landing page
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url(link).header("User-Agent", SpotifyClient.DESKTOP_UA).build()
                http.newCall(req).execute().use { r ->
                    SpotifyLinks.parse(r.request.url.toString())
                        ?: r.body?.let { b -> SpotifyLinks.findInPage(readLimited(b.source(), 2_000_000)) }
                }
            }.getOrNull()
        }
    }

    /** A public page (desktop Chrome, English); pages over 12 million characters are refused. */
    private suspend fun page(url: String): String =
        withContext(Dispatchers.IO) {
            try {
                val req =
                    Request.Builder().url(url)
                        .header("User-Agent", SpotifyClient.DESKTOP_UA)
                        .header("Accept-Language", "en-US,en;q=0.8")
                        .build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw ImportProblem(ImportProblem.Kind.UNREADABLE)
                    val body = r.body ?: throw ImportProblem(ImportProblem.Kind.UNREADABLE)
                    readLimited(body.source(), 12_000_000).also { if (it.length >= 12_000_000) throw ImportProblem(ImportProblem.Kind.UNREADABLE) }
                }
            } catch (e: IOException) {
                throw ImportProblem(ImportProblem.Kind.UNREADABLE)
            }
        }

    private fun readLimited(src: okio.BufferedSource, maxChars: Long): String {
        src.request(maxChars * 2)
        return src.buffer.readUtf8().let { if (it.length > maxChars) it.substring(0, maxChars.toInt()) else it }
    }
}
