package com.auvalys.engine.lyrics.sources

import com.auvalys.engine.lyrics.Agent
import com.auvalys.engine.lyrics.Candidate
import com.auvalys.engine.lyrics.HttpAnswer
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * LyricsPlus (16.1 row 9; off by default): first lyrics-api.binimum.org (TTML, within 10 s); when that is not word
 * timed, the LyricsPlus mirrors in order, the last working mirror first. Keeps agents, backing vocals and word
 * timing; the binimum line result is used unless LyricsPlus has word timing. 15 s per request, 10 s to connect.
 */
class LyricsPlusSource(private val http: LyricsHttp) : LyricsSource {
    override val id = SourceId.LYRICS_PLUS

    private val binimum = BiniLyricsSource(http, maxGapMs = 10_000, id = SourceId.LYRICS_PLUS)

    @Volatile private var lastWorking: String? = null

    override suspend fun fetch(song: SongQuery): SourceAnswer {
        val first = binimum.fetch(song)
        val firstBest = (first as? SourceAnswer.Found)?.candidates?.firstOrNull()
        if (firstBest != null && firstBest.doc.kind == SyncKind.WORD) return first
        val mirror = mirrors(song)
        val word = (mirror as? SourceAnswer.Found)?.candidates?.firstOrNull()?.takeIf { it.doc.kind == SyncKind.WORD }
        return when {
            word != null -> mirror
            firstBest != null -> first
            mirror is SourceAnswer.Found -> mirror
            first is SourceAnswer.Unreachable && mirror is SourceAnswer.Unreachable -> mirror
            else -> SourceAnswer.Nothing
        }
    }

    private suspend fun mirrors(song: SongQuery): SourceAnswer {
        val order = MIRRORS.sortedBy { if (it == lastWorking) 0 else 1 }
        var failure: String? = null
        for (host in order) {
            val u =
                url(
                    "https://$host/v2/lyrics/get",
                    "title" to Titles.versionKept(song.title),
                    "artist" to song.artist,
                    "duration" to song.durationSec?.takeIf { it > 0 }?.toString(),
                    "album" to song.album?.ifBlank { null },
                )
            when (val a = http.get(u, callTimeoutMs = 15_000, connectTimeoutMs = 10_000)) {
                is HttpAnswer.Ok -> {
                    lastWorking = host
                    val c = parse(a.body) ?: return SourceAnswer.Nothing
                    return SourceAnswer.of(listOf(c))
                }
                is HttpAnswer.Miss -> {
                    // the mirror works and has nothing
                    lastWorking = host
                    return SourceAnswer.Nothing
                }
                is HttpAnswer.Fail -> failure = a.reason
            }
        }
        return SourceAnswer.Unreachable(failure ?: "no mirror")
    }

    internal fun parse(body: String): Candidate? {
        val root = parseJson(body) as? JsonObject ?: return null
        val doc = doc(root) ?: return null
        val title = root.obj("metadata").obj("title").string()
        return Candidate(id, doc, title, null, null, reportsMatch = title != null)
    }

    companion object {
        val MIRRORS = listOf("lyricsplus.binimum.org", "lyricsplus.atomix.one", "lyricsplus.prjktla.my.id")

        /** Builds the document from a LyricsPlus answer (lines with syllables, agents and background syllables). */
        internal fun doc(root: JsonElement): LyricsDoc? {
            val agents = agentMap(root.obj("metadata").obj("agents"))
            val out = ArrayList<LyricLine>()
            for (l in root.obj("lyrics").array()) {
                val start = l.obj("time").double()?.toLong() ?: continue
                val dur = l.obj("duration").double()?.toLong()
                val agent = agents(l.obj("element").obj("singer").string())
                val sylls = l.obj("syllabus").array()
                if (sylls.isEmpty()) {
                    val text = l.obj("text").string()?.trim().orEmpty()
                    if (text.isNotEmpty()) out += LyricLine(text, start, agent = agent)
                    continue
                }
                val main = build(sylls.filter { it.obj("isBackground").bool() != true }, agent, false)
                val bg = build(sylls.filter { it.obj("isBackground").bool() == true }, agent, true)
                if (main != null) out += main else if (bg == null) l.obj("text").string()?.let { out += LyricLine(it.trim(), start, if (dur != null) start + dur else -1, agent = agent) }
                if (bg != null) out += bg
            }
            if (out.isEmpty()) return null
            return LyricsDoc(com.auvalys.engine.lyrics.LrcFormat.removeCredits(out))
        }

        private fun build(sylls: List<JsonElement>, agent: Agent?, background: Boolean): LyricLine? {
            if (sylls.isEmpty()) return null
            val sb = StringBuilder()
            val pieces = ArrayList<Piece>()
            for (s in sylls) {
                val raw = s.obj("text").string() ?: continue
                val st = s.obj("time").double()?.toLong() ?: continue
                val d = s.obj("duration").double()?.toLong() ?: 0
                if (raw.isBlank()) {
                    if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
                    continue
                }
                if (raw.first().isWhitespace() && sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
                val cs = sb.length
                sb.append(raw.trim())
                pieces += Piece(cs, sb.length, st, st + maxOf(d, 1))
                if (raw.last().isWhitespace()) sb.append(' ')
            }
            var text = sb.toString().trimEnd()
            var ps: List<Piece> = pieces.filter { it.charEnd <= text.length }
            if (text.isEmpty() || ps.isEmpty()) return null
            if (background) {
                val (inner, shift) = com.auvalys.engine.lyrics.Ttml.stripBrackets(text)
                val len = inner.length
                ps = ps.mapNotNull { p ->
                    val s = (p.charStart - shift).coerceIn(0, len)
                    val e = (p.charEnd - shift).coerceIn(0, len)
                    if (e > s) p.copy(charStart = s, charEnd = e) else null
                }
                text = inner
                if (text.isEmpty() || ps.isEmpty()) return null
            }
            return LyricLine(text, ps.first().startMs, ps.last().endMs, ps, agent, background)
        }

        /** Agent keys of the answer mapped to v1 / v2 / group: their alias when it is one, else the free v1/v2 slots. */
        private fun agentMap(agents: JsonElement?): (String?) -> Agent? {
            val obj = agents as? JsonObject ?: return { k -> k?.let(Agent::ofTag) }
            val map = HashMap<String, Agent>()
            val used = HashSet<Agent>()
            for ((k, v) in obj) {
                val a = Agent.ofTag(v.obj("alias").string() ?: "") ?: Agent.ofTag(k) ?: if (v.obj("type").string() == "group") Agent.GROUP else null
                if (a != null) {
                    map[k] = a
                    used += a
                }
            }
            for (k in obj.keys) {
                if (k in map) continue
                val slot = listOf(Agent.V1, Agent.V2).firstOrNull { it !in used } ?: Agent.V1
                map[k] = slot
                used += slot
            }
            return { k -> k?.let { map[it] ?: Agent.ofTag(it) } }
        }
    }
}
