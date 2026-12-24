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
import com.auvalys.engine.lyrics.Titles
import com.auvalys.engine.lyrics.Ttml
import com.auvalys.engine.lyrics.asMissOrFail
import kotlinx.serialization.json.JsonElement

/*
 * Services that answer with Apple-style TTML documents: BetterLyrics, BiniLyrics, lrc.red and Unison.
 */

/**
 * BetterLyrics (lyrics-api.boidu.dev/getLyrics with s, a, d, al). Asked with the version-kept title, then the
 * bracket-less one. The server does not say what it matched, so candidates carry no title; the document's body
 * duration is used for the length check. Uncached queries need an API key there (HTTP 401 = nothing).
 */
class BetterLyricsSource(private val http: LyricsHttp) : LyricsSource {
    override val id = SourceId.BETTER_LYRICS

    override suspend fun fetch(song: SongQuery): SourceAnswer {
        val kept = Titles.versionKept(song.title)
        val bare = Titles.bracketless(song.title)
        var last: SourceAnswer = SourceAnswer.Nothing
        val tries = if (bare != kept) listOf(kept to false, bare to (Titles.versions(song.title).isNotEmpty())) else listOf(kept to false)
        for ((title, dropped) in tries) {
            val u =
                url(
                    "https://lyrics-api.boidu.dev/getLyrics",
                    "s" to title,
                    "a" to song.artist,
                    "d" to song.durationSec?.takeIf { it > 0 }?.toString(),
                    "al" to song.album?.ifBlank { null },
                )
            when (val a = http.get(u, headers = mapOf("User-Agent" to LyricsHttp.DESKTOP_BROWSER_UA))) {
                is HttpAnswer.Ok -> {
                    val c = parse(a.body, dropped) ?: continue
                    return SourceAnswer.of(listOf(c))
                }
                else -> last = a.asMissOrFail()
            }
        }
        return last
    }

    internal fun parse(body: String, versionDropped: Boolean): Candidate? {
        val ttml = parseJson(body).obj("ttml").string() ?: return null
        val r = Ttml.parse(ttml) ?: return null
        if (r.doc.isEmpty) return null
        return Candidate(id, r.doc, title = null, artist = null, durationMs = r.bodyDurationMs, reportsMatch = false, versionDropped = versionDropped)
    }
}

/**
 * BiniLyrics (lyrics-api.binimum.org, which now redirects to lrc.red/api/v1): a list of hits with title, artist,
 * length, ISRC, timing type and a TTML link (followed only if https). A hit is used only if it is the same recording
 * and within [maxGapMs]; the closest length wins.
 */
class BiniLyricsSource(private val http: LyricsHttp, private val maxGapMs: Long = 8_000, override val id: SourceId = SourceId.BINI_LYRICS) : LyricsSource {
    override suspend fun fetch(song: SongQuery): SourceAnswer = run(song, limit = 1)

    override suspend fun search(song: SongQuery): SourceAnswer = run(song, limit = 3)

    private suspend fun run(song: SongQuery, limit: Int): SourceAnswer {
        val u =
            url(
                "https://lyrics-api.binimum.org/",
                "track" to Titles.versionKept(song.title),
                "artist" to song.artist,
                "album" to song.album?.ifBlank { null },
                "duration" to song.durationSec?.takeIf { it > 0 }?.toString(),
            )
        val a = http.get(u)
        if (a !is HttpAnswer.Ok) return a.asMissOrFail()
        val hits = hits(song, a.body)
        if (hits.isEmpty()) return SourceAnswer.Nothing
        val out = ArrayList<Candidate>()
        var failure: String? = null
        for (h in hits) {
            if (out.size >= limit) break
            when (val t = http.get(h.url)) {
                is HttpAnswer.Ok -> {
                    val r = Ttml.parse(t.body) ?: continue
                    if (!r.doc.isEmpty) out += Candidate(id, r.doc, h.title, h.artist, h.durationMs ?: r.bodyDurationMs, note = h.album)
                }
                is HttpAnswer.Fail -> failure = t.reason
                is HttpAnswer.Miss -> {}
            }
        }
        if (out.isEmpty() && failure != null) return SourceAnswer.Unreachable(failure)
        return SourceAnswer.of(out)
    }

    internal data class Hit(val title: String, val artist: String?, val album: String?, val durationMs: Long?, val url: String)

    /** Usable hits of a results answer, closest length first. */
    internal fun hits(song: SongQuery, body: String): List<Hit> {
        val list = parseJson(body).obj("results").array()
        return list.mapNotNull { h ->
            val title = h.obj("track_name").string() ?: return@mapNotNull null
            val link = h.obj("lyricsUrl").string()?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            if (h.obj("timing_type").string() == "none") return@mapNotNull null
            val dur = h.obj("duration").double()?.let { (it * 1000).toLong() }
            Hit(title, h.obj("artist_name").string(), h.obj("album_name").string(), dur, link)
        }.filter { h ->
            Titles.compare(song, h.title, h.artist).verdict == Titles.Verdict.SAME && !song.tooFar(h.durationMs, maxGapMs)
        }.sortedBy { song.gapTo(it.durationMs) }
    }
}

/**
 * lrc.red: search.json?q="title artist", then lrc.red/s/<ISRC>.ttml. A hit must have the same title and version, a
 * shared artist, a length within 4 s and a valid ISRC. When "title artist" finds nothing usable the title alone is
 * tried (lrc.red keeps some artist names in another script, e.g. "トゥルス" for Tulus).
 */
class LrcRedSource(private val http: LyricsHttp) : LyricsSource {
    override val id = SourceId.LRC_RED

    override suspend fun fetch(song: SongQuery): SourceAnswer = run(song, 1)

    override suspend fun search(song: SongQuery): SourceAnswer = run(song, 3)

    private suspend fun run(song: SongQuery, limit: Int): SourceAnswer {
        val title = Titles.versionKept(song.title)
        val queries = listOf("$title ${song.primaryArtist}".trim(), title).distinct()
        var failure: String? = null
        for (q in queries) {
            val a = http.get(url("https://lrc.red/search.json", "q" to q))
            if (a is HttpAnswer.Fail) {
                failure = a.reason
                continue
            }
            if (a !is HttpAnswer.Ok) continue
            val hits = hits(song, a.body)
            if (hits.isEmpty()) continue
            val out = ArrayList<Candidate>()
            for (h in hits) {
                if (out.size >= limit) break
                when (val t = http.get("https://lrc.red/s/${h.isrc}.ttml")) {
                    is HttpAnswer.Ok -> Ttml.parse(t.body)?.let { r -> if (!r.doc.isEmpty) out += Candidate(id, r.doc, h.title, h.artist, h.durationMs, note = h.album) }
                    is HttpAnswer.Fail -> failure = t.reason
                    is HttpAnswer.Miss -> {}
                }
            }
            if (out.isNotEmpty()) return SourceAnswer.Found(out)
        }
        return if (failure != null) SourceAnswer.Unreachable(failure) else SourceAnswer.Nothing
    }

    internal data class Hit(val isrc: String, val title: String, val artist: String?, val album: String?, val durationMs: Long?)

    internal fun hits(song: SongQuery, body: String): List<Hit> =
        parseJson(body).obj("hits").array().mapNotNull { h ->
            val isrc = h.obj("isrc").string()?.takeIf(::isIsrc) ?: return@mapNotNull null
            val title = h.obj("title").string() ?: return@mapNotNull null
            Hit(isrc, title, h.obj("artist").string(), h.obj("album").string(), h.obj("duration").double()?.let { (it * 1000).toLong() })
        }.filter { h ->
            Titles.compare(song, h.title, h.artist).verdict == Titles.Verdict.SAME && !song.tooFar(h.durationMs, 4_000)
        }.sortedBy { song.gapTo(it.durationMs) }
}

/**
 * Unison (unison.boidu.dev/lyrics with song, artist, album, duration): the answer states its format (TTML, LRC or
 * plain) and the song and artist it holds; both must agree (the race checks them).
 */
class UnisonSource(private val http: LyricsHttp) : LyricsSource {
    override val id = SourceId.UNISON

    override suspend fun fetch(song: SongQuery): SourceAnswer {
        val u =
            url(
                "https://unison.boidu.dev/lyrics",
                "song" to Titles.versionKept(song.title),
                "artist" to song.artist,
                "album" to song.album?.ifBlank { null },
                "duration" to song.durationSec?.takeIf { it > 0 }?.toString(),
            )
        val a = http.get(u)
        if (a !is HttpAnswer.Ok) return a.asMissOrFail()
        return parse(a.body)?.let { SourceAnswer.of(listOf(it)) } ?: SourceAnswer.Nothing
    }

    internal fun parse(body: String): Candidate? {
        val root = parseJson(body) ?: return null
        if (root.obj("success").bool() == false) return null
        val data: JsonElement = root.obj("data") ?: return null
        val text = data.obj("lyrics").string()?.takeIf { it.isNotBlank() } ?: return null
        val format = data.obj("format").string()?.lowercase().orEmpty()
        var duration: Long? = data.obj("duration").double()?.let { if (it > 10_000) it.toLong() else (it * 1000).toLong() }
        val doc: LyricsDoc =
            when {
                format == "ttml" || text.trimStart().startsWith("<") -> {
                    val r = Ttml.parse(text) ?: return null
                    if (duration == null) duration = r.bodyDurationMs
                    r.doc
                }
                format == "plain" -> plainDoc(text)
                else -> LrcFormat.parse(text)
            }
        if (doc.isEmpty) return null
        return Candidate(id, doc, data.obj("song").string(), data.obj("artist").string(), duration, note = data.obj("album").string())
    }
}
