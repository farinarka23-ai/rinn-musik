package com.auvalys.engine.lyrics.sources

import com.auvalys.engine.lyrics.Candidate
import com.auvalys.engine.lyrics.HttpAnswer
import com.auvalys.engine.lyrics.LrcFormat
import com.auvalys.engine.lyrics.LyricLine
import com.auvalys.engine.lyrics.LyricsDoc
import com.auvalys.engine.lyrics.LyricsHttp
import com.auvalys.engine.lyrics.LyricsSource
import com.auvalys.engine.lyrics.SongQuery
import com.auvalys.engine.lyrics.SourceAnswer
import com.auvalys.engine.lyrics.SourceId
import com.auvalys.engine.lyrics.asMissOrFail
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Zemer (Jewish music, 16.1 row 10): search.zemer.io/lyrics/resolve?videoId=<id> gives pointers (404 = nothing).
 * Synced pointers first, then by kind: jkaraoke; lrclib, jyrics, shironet, zingmusic, tab4u, zemirotdb;
 * booklet/manual; canonical/community. Each pointer is fetched until one gives a body of at least 4 non-blank lines.
 *
 * The service sits behind a bot check that refuses this honest client (HTTP 403 page), so the answer shape could not
 * be observed; pointer fields are matched loosely and pages are read as plain text.
 */
class ZemerSource(private val http: LyricsHttp) : LyricsSource {
    override val id = SourceId.ZEMER

    override suspend fun fetch(song: SongQuery): SourceAnswer {
        val vid = song.videoId?.takeIf { song.hasYouTubeId } ?: return SourceAnswer.Nothing
        val a = http.get(url("https://search.zemer.io/lyrics/resolve", "videoId" to vid))
        if (a !is HttpAnswer.Ok) return a.asMissOrFail()
        val pointers = pointers(a.body)
        if (pointers.isEmpty()) return SourceAnswer.Nothing
        var failure: String? = null
        for (p in pointers.take(6)) {
            val doc =
                try {
                    read(song, p)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e.javaClass.simpleName
                    null
                }
            if (doc != null) return SourceAnswer.Found(listOf(Candidate(id, doc, p.title, p.artist, null, reportsMatch = true, note = p.kind)))
        }
        return if (failure != null) SourceAnswer.Unreachable(failure) else SourceAnswer.Nothing
    }

    internal data class Pointer(
        val kind: String,
        val synced: Boolean,
        val rank: Double,
        val url: String?,
        val ref: String?,
        val inline: String?,
        val title: String?,
        val artist: String?,
    )

    private suspend fun read(song: SongQuery, p: Pointer): LyricsDoc? {
        p.inline?.let { body -> return accept(song, textDoc(body)) }
        val kind = p.kind
        when {
            kind.contains("lrclib") -> {
                val id = p.ref ?: p.url?.substringAfterLast('/') ?: return null
                val a = http.get("https://lrclib.net/api/get/$id")
                if (a !is HttpAnswer.Ok) return null
                val hit = parseJson(a.body) ?: return null
                if (hit.obj("instrumental").bool() == true) return null
                val synced = hit.obj("syncedLyrics").string()?.let { LrcFormat.parse(it) }?.takeIf { it.synced }
                return accept(song, synced ?: hit.obj("plainLyrics").string()?.let(::plainDoc))
            }
            kind.contains("jkaraoke") -> {
                val u = p.url ?: return null
                val a = http.get(u)
                if (a !is HttpAnswer.Ok) return null
                return accept(song, karaokeFeed(a.body))
            }
            else -> {
                val u = p.url?.takeIf { it.startsWith("https://") } ?: return null
                val a = http.get(u)
                if (a !is HttpAnswer.Ok) return null
                val body = a.body
                val doc = if (body.trimStart().startsWith("<")) plainDoc(htmlToText(body)) else textDoc(body)
                return accept(song, doc)
            }
        }
    }

    companion object {
        private val KIND_ORDER =
            listOf(
                listOf("jkaraoke"),
                listOf("lrclib", "jyrics", "shironet", "zingmusic", "tab4u", "zemirotdb"),
                listOf("booklet", "manual"),
                listOf("canonical", "community"),
            )

        private fun kindRank(kind: String): Int = KIND_ORDER.indexOfFirst { group -> group.any { kind.contains(it) } }.let { if (it < 0) KIND_ORDER.size else it }

        /** Pointers of a resolve answer, best first. */
        internal fun pointers(body: String): List<Pointer> {
            val root = parseJson(body) ?: return emptyList()
            val list =
                root.array().ifEmpty {
                    listOf("pointers", "results", "lyrics", "sources", "items", "data").firstNotNullOfOrNull { k -> root.obj(k).array().takeIf { it.isNotEmpty() } }.orEmpty()
                }
            return list.mapNotNull { e -> pointer(e) }
                .sortedWith(compareBy({ if (it.synced) 0 else 1 }, { kindRank(it.kind) }, { -it.rank }))
        }

        private fun pointer(e: JsonElement): Pointer? {
            if (e !is JsonObject) return null
            fun s(vararg keys: String) = keys.firstNotNullOfOrNull { e[it].string()?.takeIf { v -> v.isNotBlank() } }
            val kind = (s("type", "kind", "provider", "source", "origin") ?: "").lowercase()
            val synced = e["synced"].bool() ?: e["isSynced"].bool() ?: e["timed"].bool() ?: kind.contains("karaoke")
            val rank = e["rank"].double() ?: e["score"].double() ?: 0.0
            val ref = s("id", "ref", "lrclibId") ?: e["id"].double()?.toLong()?.toString()
            return Pointer(kind, synced, rank, s("url", "href", "link"), ref, s("text", "lyrics", "content", "body"), s("title", "song"), s("artist"))
        }

        /** A text body: LRC when it carries stamps, else plain lines. */
        internal fun textDoc(body: String): LyricsDoc {
            val lrc = LrcFormat.parse(body)
            return if (lrc.synced) lrc else plainDoc(body)
        }

        /** A karaoke feed: LRC text, or a JSON list of {time, text}. */
        internal fun karaokeFeed(body: String): LyricsDoc? {
            val json = parseJson(body)
            if (json == null) return LrcFormat.parse(body).takeIf { it.synced }
            val items = json.array().ifEmpty { json.obj("lines").array() }
            val lines =
                items.mapNotNull { i ->
                    val t = (i.obj("time").double() ?: i.obj("start").double() ?: i.obj("startTime").double()) ?: return@mapNotNull null
                    val text = (i.obj("text").string() ?: i.obj("line").string())?.trim() ?: return@mapNotNull null
                    LyricLine(text, if (t < 10_000 && t % 1.0 != 0.0) (t * 1000).toLong() else t.toLong())
                }
            return LyricsDoc(lines).takeIf { it.lines.isNotEmpty() }
        }

        /**
         * Feed checks for synced bodies (at least 4 lines, rising times, not past the song's length + 2 s) and the
         * 4-line minimum for every body.
         */
        internal fun accept(song: SongQuery, doc: LyricsDoc?): LyricsDoc? {
            if (doc == null) return null
            val lines = doc.lines.filter { it.text.isNotBlank() }
            if (lines.size < 4) return null
            if (doc.synced) {
                val times = lines.map { it.startMs }
                if (times.zipWithNext().any { (a, b) -> b < a }) return null
                val len = song.lengthMs
                if (len != null && times.last() > len + 2_000) return null
            }
            return doc
        }

        /** Visible text of an HTML page: tags dropped, line breaks kept, section labels and credits removed. */
        internal fun htmlToText(html: String): String {
            val sb = StringBuilder()
            var i = 0
            var skip: String? = null
            while (i < html.length) {
                val c = html[i]
                if (c == '<') {
                    val end = html.indexOf('>', i)
                    if (end < 0) break
                    val tag = html.substring(i + 1, end).trim().lowercase()
                    val name = tag.trimStart('/').takeWhile { it.isLetterOrDigit() }
                    if (skip != null) {
                        if (tag.startsWith("/") && name == skip) skip = null
                    } else if (name == "script" || name == "style" || name == "head") {
                        if (!tag.endsWith("/")) skip = name
                    } else if (name == "br" || name == "p" || name == "div" || name == "li" || name.startsWith("h")) {
                        sb.append('\n')
                    }
                    i = end + 1
                    continue
                }
                if (skip == null) sb.append(c)
                i++
            }
            val text = LrcFormat.decodeEntities(sb.toString())
            return text.split('\n').map { it.trim() }.filter { line ->
                val l = line.lowercase()
                !(line.startsWith("[") && line.endsWith("]")) && !l.startsWith("מילים:") && !l.startsWith("לחן:") && !l.startsWith("ביצוע:") &&
                    !l.startsWith("lyrics:") && !l.startsWith("music:") && !l.startsWith("composer:")
            }.joinToString("\n")
        }
    }
}
