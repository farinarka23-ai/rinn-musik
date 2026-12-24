package com.auvalys.engine.lyrics.sources

import com.auvalys.engine.lyrics.Candidate
import com.auvalys.engine.lyrics.HttpAnswer
import com.auvalys.engine.lyrics.LrcFormat
import com.auvalys.engine.lyrics.LyricsHttp
import com.auvalys.engine.lyrics.LyricsSource
import com.auvalys.engine.lyrics.SongQuery
import com.auvalys.engine.lyrics.SourceAnswer
import com.auvalys.engine.lyrics.SourceId
import com.auvalys.engine.lyrics.SyncKind
import com.auvalys.engine.lyrics.Titles
import kotlinx.serialization.json.JsonElement

/**
 * LrcLib (lrclib.net, documented public API). Up to five searches until one gives results (16.1); every word-timed
 * (Lyricsfile), line-synced and plain text of every hit is rated and the best taken. Version-kept title first, then
 * the bracket-less title.
 */
class LrcLibSource(private val http: LyricsHttp) : LyricsSource {
    override val id = SourceId.LRCLIB

    override suspend fun fetch(song: SongQuery): SourceAnswer = run(song, forSearch = false)

    override suspend fun search(song: SongQuery): SourceAnswer = run(song, forSearch = true)

    private suspend fun run(song: SongQuery, forSearch: Boolean): SourceAnswer {
        val kept = Titles.versionKept(song.title)
        val bare = Titles.bracketless(song.title)
        var failure: String? = null
        var answered = false
        var fallback: List<Candidate> = emptyList()
        val passes = if (bare != kept) listOf(kept to false, bare to Titles.hasVersion(song.title)) else listOf(kept to false)
        for ((title, dropped) in passes) {
            when (val hits = hits(song, title)) {
                is Hits.Failed -> failure = hits.reason
                is Hits.Found -> {
                    answered = true
                    val cands = ordered(song, hits.list.flatMap { candidates(it, dropped) })
                    if (cands.isEmpty()) continue
                    if (forSearch) return SourceAnswer.of(forList(song, cands))
                    if (cands.any { usable(song, it) }) return SourceAnswer.of(cands.take(6))
                    if (fallback.isEmpty()) fallback = cands.take(3)
                }
            }
        }
        if (fallback.isNotEmpty()) return SourceAnswer.of(fallback)
        return if (!answered && failure != null) SourceAnswer.Unreachable(failure) else SourceAnswer.Nothing
    }

    private sealed interface Hits {
        data class Found(val list: List<JsonElement>) : Hits

        data class Failed(val reason: String) : Hits
    }

    /** The five strategies, stopping at the first that gives results. */
    private suspend fun hits(song: SongQuery, title: String): Hits {
        val base = "https://lrclib.net/api/search"
        val strategies =
            listOf(
                url(base, "track_name" to title, "artist_name" to song.primaryArtist.ifBlank { null }, "album_name" to song.album?.ifBlank { null }),
                url(base, "track_name" to title),
                url(base, "q" to "${song.primaryArtist} $title".trim()),
                url(base, "q" to title),
                url(base, "track_name" to song.title, "artist_name" to song.artist.ifBlank { null }),
            ).distinct()
        var failure: String? = null
        var answered = false
        for (u in strategies) {
            when (val a = http.get(u)) {
                is HttpAnswer.Ok -> {
                    answered = true
                    val list = parseJson(a.body).array()
                    if (list.isNotEmpty()) return Hits.Found(list)
                }
                is HttpAnswer.Miss -> answered = true
                is HttpAnswer.Fail -> failure = a.reason
            }
        }
        return if (!answered && failure != null) Hits.Failed(failure) else Hits.Found(emptyList())
    }

    /** Word-timed, line-synced and plain candidates of one hit. */
    internal fun candidates(hit: JsonElement, versionDropped: Boolean): List<Candidate> {
        if (hit.obj("instrumental").bool() == true) return emptyList()
        val title = hit.obj("trackName").string() ?: hit.obj("name").string()
        val artist = hit.obj("artistName").string()
        val dur = hit.obj("duration").double()?.let { (it * 1000).toLong() }
        val album = hit.obj("albumName").string()
        val out = ArrayList<Candidate>()
        fun add(doc: com.auvalys.engine.lyrics.LyricsDoc?) {
            if (doc != null && !doc.isEmpty) out += Candidate(id, doc, title, artist, dur, versionDropped = versionDropped, note = album)
        }
        if (hit.obj("hasWordSync").bool() == true) hit.obj("lyricsfile").string()?.let { add(Lyricsfile.parse(it)?.takeIf { d -> d.kind == SyncKind.WORD }) }
        hit.obj("syncedLyrics").string()?.takeIf { it.isNotBlank() }?.let { add(LrcFormat.parse(it).takeIf { d -> d.synced }) }
        hit.obj("plainLyrics").string()?.takeIf { it.isNotBlank() }?.let { add(plainDoc(it)) }
        return out
    }

    /** The manual search list: synced texts within 5 s (at most 5), plus one plain text. */
    private fun forList(song: SongQuery, cands: List<Candidate>): List<Candidate> {
        val synced = cands.filter { it.doc.synced && !song.tooFar(it.durationMs, 5_000) }.take(5)
        val plain = cands.firstOrNull { !it.doc.synced }
        return synced + listOfNotNull(plain)
    }
}
