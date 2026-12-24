package com.auvalys.engine.lyrics.sources

import com.auvalys.engine.lyrics.Candidate
import com.auvalys.engine.lyrics.HttpAnswer
import com.auvalys.engine.lyrics.LrcFormat
import com.auvalys.engine.lyrics.LyricsDoc
import com.auvalys.engine.lyrics.LyricsHttp
import com.auvalys.engine.lyrics.LyricsSource
import com.auvalys.engine.lyrics.SongQuery
import com.auvalys.engine.lyrics.SourceAnswer
import com.auvalys.engine.lyrics.SourceId
import com.auvalys.engine.lyrics.SyncKind
import com.auvalys.engine.lyrics.asMissOrFail
import kotlinx.serialization.json.JsonElement
import kotlin.math.abs

/**
 * SimpMusic lyrics (api-lyrics.simpmusic.org/v1/<YouTube video id>), shape from the service's own OpenAPI document:
 * `{"success": true, "data": [{songTitle, artistName, durationSeconds, plainLyric, syncedLyrics, richSyncLyrics}]}`.
 * Picks the entry closest in length within 10 s and prefers word timing, then line timing, then plain. The service
 * answers HTTP 403 ("only available to SimpMusic clients") to other apps, which counts as nothing.
 */
class SimpMusicSource(private val http: LyricsHttp) : LyricsSource {
    override val id = SourceId.SIMPMUSIC

    override suspend fun fetch(song: SongQuery): SourceAnswer {
        val vid = song.videoId?.takeIf { song.hasYouTubeId } ?: return SourceAnswer.Nothing
        val a = http.get("https://api-lyrics.simpmusic.org/v1/$vid")
        if (a !is HttpAnswer.Ok) return a.asMissOrFail()
        return SourceAnswer.of(parse(song, a.body))
    }

    internal fun parse(song: SongQuery, body: String): List<Candidate> {
        val root = parseJson(body) ?: return emptyList()
        if (root.obj("success").bool() == false) return emptyList()
        val entries = root.obj("data").array().ifEmpty { listOfNotNull(root.obj("data")) }
        val songMs = song.lengthMs
        val scored =
            entries.mapNotNull { e ->
                val durMs = e.obj("durationSeconds").double()?.let { (it * 1000).toLong() }
                if (songMs != null && durMs != null && abs(songMs - durMs) > 10_000) return@mapNotNull null
                val doc = best(e) ?: return@mapNotNull null
                Candidate(id, doc, e.obj("songTitle").string(), e.obj("artistName").string(), durMs, note = e.obj("albumName").string())
            }
        return scored.sortedWith(compareBy({ kindOrder(it.doc) }, { song.gapTo(it.durationMs) }))
    }

    private fun kindOrder(d: LyricsDoc) = when (d.kind) { SyncKind.WORD -> 0; SyncKind.LINE -> 1; SyncKind.NONE -> 2 }

    private fun best(e: JsonElement): LyricsDoc? {
        e.obj("richSyncLyrics").string()?.takeIf { it.isNotBlank() }?.let { LrcFormat.parse(it) }?.takeIf { it.kind == SyncKind.WORD }?.let { return it }
        e.obj("syncedLyrics").string()?.takeIf { it.isNotBlank() }?.let { LrcFormat.parse(it) }?.takeIf { it.synced }?.let { return it }
        e.obj("plainLyric").string()?.takeIf { it.isNotBlank() }?.let { return plainDoc(it) }
        return null
    }
}
