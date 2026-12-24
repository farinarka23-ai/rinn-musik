package com.auvalys.music.playback

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.auvalys.music.AppGraph
import com.auvalys.music.feature.downloads.SongCache
import com.auvalys.music.feature.playback.PlaybackPrefs
import com.auvalys.music.feature.sound.SoundEngine
import kotlinx.coroutines.runBlocking
import java.io.IOException

/** A song on the phone reached the YouTube path (no local source took it). */
class PhoneFileException(val songId: String) : IOException("$songId is a file on the phone that could not be opened")

/**
 * Where song bytes come from, inside the library's source (which serves phone songs and finished downloads first):
 * "auvalys://song/<id>" (or "zaneva://song/<id>" and "auralys://song/<id>" from before the renames) is resolved to a YouTube address, or to the complete cached copy without any network, then
 * read through the app's one song cache ([SongCache], its size and on/off switch from the Storage settings) and in
 * bounded ranges.
 *
 * One cached song is always one format: the cache entry records the format (itag) of its bytes, and bytes of another
 * format are dropped before a new address is read into it.
 */
@OptIn(UnstableApi::class)
object SongSources {
    private const val TAG = "AuvalysSources"
    private const val META_ITAG = "auvalys-itag"

    fun factory(context: Context, graph: AppGraph): DataSource.Factory {
        val app = context.applicationContext
        val ranged = RangedDataSource.Factory(OkHttpDataSource.Factory(graph.http))
        return ResolvingDataSource.Factory(SongCache.factory(app, ranged)) { spec -> resolve(app, graph, spec) }
    }

    private fun resolve(app: Context, graph: AppGraph, spec: DataSpec): DataSpec {
        if (!SongUris.isSongScheme(spec.uri.scheme) || spec.uri.host != SongUris.SONG_HOST) return spec
        val id = spec.uri.lastPathSegment ?: throw IOException("no song id")
        if (id.startsWith(LOCAL_PREFIX)) throw PhoneFileException(id)
        if (SoundEngine.loudnessOf(id) == null) {
            runCatching { runBlocking { graph.db.formats().get(id) } }.getOrNull()?.let { SoundEngine.rememberLoudness(id, it.loudnessDb) }
        }
        graph.streams.peek(id)?.let { return withEntry(app, spec, id, it) }
        // the format family the settings ask for now: a Hi-Fi tier has its own cached bytes, so a song that was played
        // before as a YouTube stream never serves those bytes while Hi-Fi is on
        val wanted = if (graph.prefs.now(PlaybackPrefs.HifiEnabled)) graph.streams.effectiveHifiQuality().cacheVariant else null
        val wantedKey = SongCache.keyOf(id, wanted)
        if (SongCache.active) {
            // a completely cached song needs no address at all (also offline)
            if (SongCache.fullyCached(id, wanted) != null) return spec.buildUpon().setUri(cachedUri(id)).setKey(wantedKey).build()
            // offline: play what is cached; the gap after it fails like any network error and is retried
            if (!NetworkWatch.online && hasCachedStart(app, wantedKey)) return spec.buildUpon().setUri(cachedUri(id)).setKey(wantedKey).build()
        }
        val entry = runBlocking { graph.streams.get(id) }
        return withEntry(app, spec, id, entry)
    }

    /** The format family of an address: a Hi-Fi tier when the address came from the Auvalys API, else the plain one. */
    private fun variantOf(entry: StreamUrlCache.Entry): String? = HifiQuality.fromItag(entry.format.itag)?.cacheVariant

    private fun withEntry(app: Context, spec: DataSpec, id: String, entry: StreamUrlCache.Entry): DataSpec {
        val key = SongCache.keyOf(id, variantOf(entry))
        if (SongCache.active) keepFormat(app, key, entry.format.itag)
        return spec.buildUpon()
            .setUri(entry.format.url.toUri())
            .setKey(key)
            .setHttpRequestHeaders(spec.httpRequestHeaders + if (entry.userAgent.isEmpty()) emptyMap() else mapOf("User-Agent" to entry.userAgent))
            .build()
    }

    /** Drops cached bytes of another format, then marks the entry with [itag]. */
    private fun keepFormat(app: Context, key: String, itag: Int) {
        runCatching {
            val cache = SongCache.get(app)
            val stored = cache.getContentMetadata(key).get(META_ITAG, -1L)
            if (stored == itag.toLong()) return
            if (cache.getCachedSpans(key).isNotEmpty()) cache.removeResource(key)
            cache.applyContentMetadataMutations(key, ContentMetadataMutations().set(META_ITAG, itag.toLong()))
        }.onFailure { Log.w(TAG, "checking the cached format failed", it) }
    }

    private fun hasCachedStart(app: Context, key: String): Boolean =
        runCatching { SongCache.get(app).getCachedBytes(key, 0, 1) > 0 }.getOrDefault(false)

    private fun cachedUri(id: String): Uri = SongUris.cached(id).toUri()
}
