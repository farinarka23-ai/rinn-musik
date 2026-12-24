package com.auvalys.engine.lyrics.sources

import com.auvalys.engine.lyrics.Agent
import com.auvalys.engine.lyrics.Candidate
import com.auvalys.engine.lyrics.HttpAnswer
import com.auvalys.engine.lyrics.LrcFormat
import com.auvalys.engine.lyrics.LyricLine
import com.auvalys.engine.lyrics.LyricsDoc
import com.auvalys.engine.lyrics.LyricsHttp
import com.auvalys.engine.lyrics.LyricsSource
import com.auvalys.engine.lyrics.Piece
import com.auvalys.engine.lyrics.SongQuery
import com.auvalys.engine.lyrics.SourceAnswer
import com.auvalys.engine.lyrics.SourceId
import com.auvalys.engine.lyrics.SyncKind
import com.auvalys.engine.lyrics.Titles
import com.auvalys.engine.lyrics.Ttml
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Paxsenix (Apple Music lyrics, 16.1 row 8): the Apple Music web token is read from the main script of
 * beta.music.apple.com (cached; read again after HTTP 401), the song is found with the Apple Music catalogue search
 * (25 songs), and the lyrics come from lyrics.paxsenix.org/apple-music/lyrics?id=<apple id>. Uses TTML, then
 * multi-person enhanced LRC, then enhanced LRC, then plain, then the raw syllable array. Known to be slow.
 */
class PaxsenixSource(private val http: LyricsHttp) : LyricsSource {
    override val id = SourceId.PAXSENIX

    private val tokenLock = Mutex()

    @Volatile private var token: String? = null

    private val appleHeaders: Map<String, String>
        get() = mapOf("User-Agent" to LyricsHttp.DESKTOP_BROWSER_UA, "Origin" to "https://music.apple.com", "Referer" to "https://music.apple.com/")

    override suspend fun fetch(song: SongQuery): SourceAnswer = run(song, 1)

    override suspend fun search(song: SongQuery): SourceAnswer = run(song, 5)

    private suspend fun run(song: SongQuery, limit: Int): SourceAnswer {
        val hits =
            when (val h = appleHits(song)) {
                is AppleHits.Failed -> return SourceAnswer.Unreachable(h.reason)
                is AppleHits.Found -> h.list
            }
        if (hits.isEmpty()) return SourceAnswer.Nothing
        val out = ArrayList<Candidate>()
        var failure: String? = null
        for (h in hits.take(if (limit == 1) 3 else limit)) {
            if (out.size >= limit) break
            when (val a = http.get(url("https://lyrics.paxsenix.org/apple-music/lyrics", "id" to h.id), headers = mapOf("User-Agent" to LyricsHttp.DESKTOP_BROWSER_UA), callTimeoutMs = 7_000)) {
                is HttpAnswer.Ok -> parseLyrics(a.body)?.let { out += Candidate(id, it, h.title, h.artist, h.durationMs, note = h.album) }
                is HttpAnswer.Fail -> failure = a.reason
                is HttpAnswer.Miss -> {}
            }
        }
        if (out.isEmpty() && failure != null) return SourceAnswer.Unreachable(failure)
        return SourceAnswer.of(out)
    }

    internal data class Hit(val id: String, val title: String, val artist: String?, val album: String?, val durationMs: Long?)

    private sealed interface AppleHits {
        data class Found(val list: List<Hit>) : AppleHits

        data class Failed(val reason: String) : AppleHits
    }

    /** "cleaned title + primary artist", then the title alone; same recording within 8 s, closest length first, 3 at most. */
    private suspend fun appleHits(song: SongQuery): AppleHits {
        val title = Titles.versionKept(song.title)
        val terms = listOf("$title ${song.primaryArtist}".trim(), title).distinct()
        var failure: String? = null
        for (term in terms) {
            val body =
                when (val a = appleSearch(term)) {
                    is HttpAnswer.Ok -> a.body
                    is HttpAnswer.Fail -> { failure = a.reason; continue }
                    is HttpAnswer.Miss -> continue
                }
            val hits = hits(song, body)
            if (hits.isNotEmpty()) return AppleHits.Found(hits.take(3))
        }
        return if (failure != null) AppleHits.Failed(failure) else AppleHits.Found(emptyList())
    }

    private suspend fun appleSearch(term: String): HttpAnswer {
        val u = url("https://amp-api.music.apple.com/v1/catalog/us/search", "term" to term, "types" to "songs", "limit" to "25")
        for (attempt in 0..1) {
            val t = token(forceNew = attempt > 0) ?: return HttpAnswer.Fail("no Apple Music token")
            val a = http.get(u, headers = appleHeaders + ("Authorization" to "Bearer $t"))
            if (a is HttpAnswer.Miss && a.code == 401) {
                token = null
                continue
            }
            return a
        }
        return HttpAnswer.Miss(401)
    }

    /** The web token: the page's main script holds it; every JWT-looking string in it is tried until one is accepted. */
    private suspend fun token(forceNew: Boolean): String? =
        tokenLock.withLock {
            if (!forceNew) token?.let { return@withLock it }
            val page = http.get("https://beta.music.apple.com/", headers = mapOf("User-Agent" to LyricsHttp.DESKTOP_BROWSER_UA), callTimeoutMs = 8_000)
            if (page !is HttpAnswer.Ok) return@withLock null
            val script = mainScript(page.body) ?: return@withLock null
            val js =
                http.get(
                    "https://beta.music.apple.com$script",
                    headers = mapOf("User-Agent" to LyricsHttp.DESKTOP_BROWSER_UA),
                    callTimeoutMs = 20_000,
                    readTimeoutMs = 15_000,
                    maxBytes = 12L * 1024 * 1024,
                )
            if (js !is HttpAnswer.Ok) return@withLock null
            val all = jwts(js.body)
            // tokens limited to one origin are refused outside the Apple site: try the others first
            val candidates = all.filter { !it.substringAfter('|').contains("\"origin\"") } + all.filter { it.substringAfter('|').contains("\"origin\"") }
            for (c in candidates) {
                val probe = http.get(
                    url("https://amp-api.music.apple.com/v1/catalog/us/search", "term" to "a", "types" to "songs", "limit" to "1"),
                    headers = appleHeaders + ("Authorization" to "Bearer ${c.substringBefore('|')}"),
                )
                if (probe is HttpAnswer.Ok) {
                    token = c.substringBefore('|')
                    return@withLock token
                }
            }
            null
        }

    companion object {
        /** The module script of the Apple Music web page ("/assets/index~xxxx.js"). */
        internal fun mainScript(html: String): String? {
            var i = 0
            while (true) {
                val s = html.indexOf("<script", i)
                if (s < 0) return null
                val e = html.indexOf('>', s)
                if (e < 0) return null
                val tag = html.substring(s, e)
                val src = tag.indexOf("src=\"")
                if (src >= 0) {
                    val end = tag.indexOf('"', src + 5)
                    val path = tag.substring(src + 5, if (end < 0) tag.length else end)
                    if (path.startsWith("/assets/") && path.endsWith(".js")) return path
                }
                i = e
            }
        }

        /**
         * JWT-looking strings ("eyJ...x.y.z") in [js]; each comes as "token|payload" so the caller can prefer tokens
         * without an origin restriction.
         */
        internal fun jwts(js: String): List<String> {
            val out = LinkedHashSet<String>()
            var i = 0
            while (true) {
                val s = js.indexOf("eyJ", i)
                if (s < 0) break
                var e = s
                var dots = 0
                while (e < js.length) {
                    val c = js[e]
                    if (c == '.') dots++ else if (!(c.isLetterOrDigit() || c == '-' || c == '_')) break
                    e++
                }
                val t = js.substring(s, e)
                if (dots == 2 && t.length > 100) {
                    val payload = runCatching {
                        val p = t.split('.')[1]
                        String(java.util.Base64.getUrlDecoder().decode(p + "=".repeat((4 - p.length % 4) % 4)), Charsets.UTF_8)
                    }.getOrNull()
                    if (payload != null && payload.contains("\"iss\"")) out += "$t|$payload"
                }
                i = maxOf(e, s + 3)
            }
            return out.toList()
        }

        internal fun hits(song: SongQuery, body: String): List<Hit> =
            parseJson(body).obj("results").obj("songs").obj("data").array().mapNotNull { s ->
                val id = s.obj("id").string() ?: return@mapNotNull null
                val at = s.obj("attributes")
                val name = at.obj("name").string() ?: return@mapNotNull null
                if (at.obj("hasLyrics").bool() == false) return@mapNotNull null
                Hit(id, name, at.obj("artistName").string(), at.obj("albumName").string(), at.obj("durationInMillis").double()?.toLong())
            }.filter { h ->
                !song.tooFar(h.durationMs, 8_000) && Titles.compare(song, h.title, h.artist).verdict == Titles.Verdict.SAME
            }.sortedBy { song.gapTo(it.durationMs) }

        /**
         * Reads a lyrics answer: TTML first, then multi-person enhanced LRC, enhanced LRC, plain text, then a raw
         * syllable array. The answer's exact shape could not be observed (the service was down while this was
         * written), so field names are matched loosely.
         */
        internal fun parseLyrics(body: String): LyricsDoc? {
            val trimmed = body.trimStart()
            if (trimmed.startsWith("<")) return Ttml.parse(trimmed)?.doc?.takeIf { !it.isEmpty }
            val root = parseJson(body) ?: return LrcFormat.parse(body).takeIf { !it.isEmpty }
            val strings = LinkedHashMap<String, String>()
            fun collect(e: JsonElement?, path: String) {
                when (e) {
                    is JsonObject -> for ((k, v) in e) collect(v, if (path.isEmpty()) k else "$path.$k")
                    is JsonPrimitive -> if (e.isString) strings[path.lowercase()] = e.content
                    else -> {}
                }
            }
            collect(root, "")
            strings.values.firstOrNull { it.trimStart().startsWith("<tt") }?.let { t -> Ttml.parse(t)?.doc?.takeIf { !it.isEmpty }?.let { return it } }
            val lrcs = strings.entries.filter { it.key.contains("lrc") || it.key.contains("lyrics") }
            val ordered = lrcs.sortedBy { e -> if (e.key.contains("multi")) 0 else if (e.key.contains("elrc") || e.key.contains("enhanced")) 1 else 2 }
            for (e in ordered) {
                val doc = LrcFormat.parse(e.value)
                if (doc.kind == SyncKind.WORD) return doc
            }
            for (e in ordered) {
                val doc = LrcFormat.parse(e.value)
                if (doc.synced) return doc
            }
            strings.entries.firstOrNull { it.key.contains("plain") }?.value?.let { p -> plainDoc(p).takeIf { !it.isEmpty }?.let { return it } }
            val array = (root as? JsonArray) ?: (root as? JsonObject)?.values?.firstOrNull { it is JsonArray } as? JsonArray
            syllableArray(array)?.let { return it }
            return ordered.firstNotNullOfOrNull { plainDoc(it.value).takeIf { d -> !d.isEmpty } }
        }

        private fun ms(e: JsonElement?): Long? = e.double()?.let { if (it < 10_000 && it % 1.0 != 0.0) (it * 1000).toLong() else it.toLong() }

        private fun firstTime(o: JsonElement?, vararg keys: String): Long? = keys.firstNotNullOfOrNull { ms(o.obj(it)) }

        /** Lines of syllables: [{timestamp, endtime, text: [{text, timestamp, endtime, part}], background, oppositeTurn}]. */
        private fun syllableArray(array: JsonArray?): LyricsDoc? {
            if (array == null || array.isEmpty()) return null
            val out = ArrayList<LyricLine>()
            for (line in array) {
                val o = line as? JsonObject ?: continue
                val start = firstTime(o, "timestamp", "startTime", "start", "begin", "time") ?: continue
                val agent = if (o["oppositeTurn"].bool() == true) Agent.V2 else Agent.V1
                val sylls = (o["text"] as? JsonArray) ?: (o["syllables"] as? JsonArray) ?: JsonArray(emptyList())
                fun build(list: List<JsonElement>, background: Boolean): LyricLine? {
                    val sb = StringBuilder()
                    val pieces = ArrayList<Piece>()
                    for (s in list) {
                        val t = s.obj("text").string() ?: continue
                        val ss = firstTime(s, "timestamp", "startTime", "start", "time") ?: continue
                        val se = firstTime(s, "endtime", "endTime", "end") ?: ss
                        if (t.isBlank()) continue
                        val cs = sb.length
                        sb.append(t.trim())
                        pieces += Piece(cs, sb.length, ss, maxOf(se, ss + 1))
                        if (s.obj("part").bool() != true) sb.append(' ')
                    }
                    val text = sb.toString().trimEnd()
                    if (text.isEmpty()) return null
                    return LyricLine(text, pieces.firstOrNull()?.startMs ?: start, pieces.lastOrNull()?.endMs ?: -1, pieces.filter { it.charEnd <= text.length }, agent, background)
                }
                if (sylls.isEmpty()) {
                    o["text"].string()?.let { out += LyricLine(it.trim(), start, agent = agent) }
                    continue
                }
                build(sylls, false)?.let(out::add)
                ((o["backgroundText"] as? JsonArray) ?: (o["background"] as? JsonArray))?.let { bg -> build(bg, true)?.let(out::add) }
            }
            if (out.isEmpty()) return null
            return LyricsDoc(LrcFormat.removeCredits(out))
        }
    }
}
