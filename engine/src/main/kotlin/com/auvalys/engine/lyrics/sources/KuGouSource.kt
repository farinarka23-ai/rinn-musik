package com.auvalys.engine.lyrics.sources

import com.auvalys.engine.lyrics.Candidate
import com.auvalys.engine.lyrics.HttpAnswer
import com.auvalys.engine.lyrics.LrcFormat
import com.auvalys.engine.lyrics.LyricsHttp
import com.auvalys.engine.lyrics.LyricsSource
import com.auvalys.engine.lyrics.SongQuery
import com.auvalys.engine.lyrics.SourceAnswer
import com.auvalys.engine.lyrics.SourceId
import com.auvalys.engine.lyrics.Titles
import java.util.Base64

/**
 * KuGou (16.1 row 7): a song search on mobileservice.kugou.com, then a lyrics search by the song's hash (or keyword +
 * length) on lyrics.kugou.com, then the LRC download (base64, UTF-8). Hits within 8 s with the same title (version
 * words kept), a shared artist and no conflicting guest; closest length first. The text is cleaned of credits, the
 * "Song - Artist" title line and singer labels.
 */
class KuGouSource(private val http: LyricsHttp) : LyricsSource {
    override val id = SourceId.KUGOU

    override suspend fun fetch(song: SongQuery): SourceAnswer = run(song, maxLyrics = 1)

    /** Manual search: every lyrics option of the best hits. */
    override suspend fun search(song: SongQuery): SourceAnswer = run(song, maxLyrics = 8)

    private suspend fun run(song: SongQuery, maxLyrics: Int): SourceAnswer {
        val search = http.get(searchUrl(song))
        if (search !is HttpAnswer.Ok) return if (search is HttpAnswer.Fail) SourceAnswer.Unreachable(search.reason) else SourceAnswer.Nothing
        val hits = hits(song, search.body)
        if (hits.isEmpty()) return SourceAnswer.Nothing
        val out = ArrayList<Candidate>()
        var failure: String? = null
        for (h in hits.take(3)) {
            if (out.size >= maxLyrics) break
            val options =
                when (val a = http.get(lyricSearchUrl(h.hash, "", h.durationMs))) {
                    is HttpAnswer.Ok -> lyricOptions(a.body)
                    is HttpAnswer.Fail -> { failure = a.reason; emptyList() }
                    is HttpAnswer.Miss -> emptyList()
                }.ifEmpty {
                    when (val a = http.get(lyricSearchUrl("", "${h.title} - ${h.artist}", h.durationMs))) {
                        is HttpAnswer.Ok -> lyricOptions(a.body)
                        else -> emptyList()
                    }
                }
            for (o in options) {
                if (out.size >= maxLyrics) break
                val dl = http.get(url("https://lyrics.kugou.com/download", "ver" to "1", "client" to "pc", "id" to o.id, "accesskey" to o.accessKey, "fmt" to "lrc", "charset" to "utf8"))
                when (dl) {
                    is HttpAnswer.Ok -> {
                        val lrc = decodeDownload(dl.body) ?: continue
                        val cleaned = clean(lrc, h.title) ?: continue
                        val doc = LrcFormat.parse(cleaned)
                        if (doc.isEmpty) continue
                        out += Candidate(id, doc, h.title, h.artist, o.durationMs ?: h.durationMs, note = h.album)
                    }
                    is HttpAnswer.Fail -> failure = dl.reason
                    is HttpAnswer.Miss -> {}
                }
            }
        }
        if (out.isEmpty() && failure != null) return SourceAnswer.Unreachable(failure)
        return SourceAnswer.of(out)
    }

    internal data class Hit(val hash: String, val title: String, val artist: String, val album: String?, val durationMs: Long?)

    internal data class Option(val id: String, val accessKey: String, val durationMs: Long?)

    internal fun searchUrl(song: SongQuery): String {
        val title = stripBracketKinds(song.title, KUGOU_BRACKETS).ifBlank { song.title }
        val artist = song.artists.joinToString("、") { it.removeSuffix(" - Topic").trim() }
        val keyword = buildString {
            append(title)
            if (artist.isNotBlank()) append(" - ").append(artist)
        }
        return url(
            "https://mobileservice.kugou.com/api/v3/search/song",
            "version" to "9108", "plat" to "0", "pagesize" to "8", "showtype" to "0", "keyword" to keyword,
        )
    }

    private fun lyricSearchUrl(hash: String, keyword: String, durationMs: Long?): String =
        url(
            "https://lyrics.kugou.com/search",
            "ver" to "1", "man" to "yes", "client" to "mobi", "keyword" to keyword,
            "duration" to (durationMs?.toString() ?: ""), "hash" to hash,
        )

    /** Song hits within 8 s, same recording, closest length first. */
    internal fun hits(song: SongQuery, body: String): List<Hit> =
        parseJson(body).obj("data").obj("info").array().mapNotNull { h ->
            val hash = h.obj("hash").string()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = h.obj("songname").string() ?: return@mapNotNull null
            val artist = h.obj("singername").string().orEmpty()
            Hit(hash, title, artist, h.obj("album_name").string(), h.obj("duration").double()?.let { (it * 1000).toLong() })
        }.filter { h ->
            !song.tooFar(h.durationMs, 8_000) && Titles.compare(song, h.title, h.artist.replace('、', ',')).verdict == Titles.Verdict.SAME
        }.sortedBy { song.gapTo(it.durationMs) }

    internal fun lyricOptions(body: String): List<Option> =
        parseJson(body).obj("candidates").array().mapNotNull { c ->
            val id = c.obj("id").string() ?: c.obj("id").double()?.toLong()?.toString() ?: return@mapNotNull null
            val key = c.obj("accesskey").string() ?: return@mapNotNull null
            Option(id, key, c.obj("duration").double()?.toLong())
        }

    internal fun decodeDownload(body: String): String? {
        val content = parseJson(body).obj("content").string() ?: return null
        return try {
            String(Base64.getDecoder().decode(content.trim()), Charsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    companion object {
        private val KUGOU_BRACKETS =
            mapOf('(' to ')', '（' to '）', '「' to '」', '『' to '』', '<' to '>', '《' to '》', '〈' to '〉', '＜' to '＞')

        /**
         * KuGou clean-up: only timestamped lines; credit lines ("x: y") near the head (first 30 lines) and the tail; a
         * "Song - Artist" title line in the first 3 lines; short singer labels ending in ":" (2-30 characters). The
         * Chinese "instrumental, please enjoy" notice with 3 lines or fewer means there are no lyrics (null).
         */
        internal fun clean(lrc: String, title: String? = null): String? {
            val timed = ArrayList<Pair<String, String>>()
            for (raw in lrc.replace("\r\n", "\n").split('\n')) {
                val line = raw.trim()
                if (!line.startsWith("[")) continue
                var i = 0
                var stamped = false
                while (i < line.length && line[i] == '[') {
                    val close = line.indexOf(']', i)
                    if (close < 0) break
                    if (LrcFormat.parseStamp(line.substring(i + 1, close)) == null) break
                    stamped = true
                    i = close + 1
                }
                if (!stamped) continue
                timed += line.substring(0, i) to line.substring(i).trim()
            }
            if (timed.isEmpty()) return null
            if (timed.size <= 3 && timed.any { "纯音乐" in it.second }) return null
            val keep = BooleanArray(timed.size) { true }
            for ((n, t) in timed.withIndex()) {
                val text = t.second
                val nearHead = n < 30
                val nearTail = n >= timed.size - 10
                if ((nearHead || nearTail) && isCredit(text)) keep[n] = false
                if (n < 3 && isTitleLine(text, title)) keep[n] = false
                if (isSingerLabel(text)) keep[n] = false
            }
            val out = timed.filterIndexed { i, _ -> keep[i] }
            if (out.none { it.second.isNotBlank() }) return null
            return out.joinToString("\n") { it.first + it.second }
        }

        private fun colonAt(text: String): Int {
            val a = text.indexOf(':')
            val b = text.indexOf('：')
            return listOf(a, b).filter { it >= 0 }.minOrNull() ?: -1
        }

        private val CREDIT_WORDS =
            listOf(
                "by", "lyric", "lyrics", "lyricist", "composer", "composed", "composition", "producer", "produced", "production",
                "arranger", "arranged", "arrangement", "writer", "written", "mixed", "mixing", "mastered", "mastering", "recorded",
                "recording", "vocal", "vocals", "guitar", "bass", "drums", "piano", "keyboard", "programming", "engineer",
                "publisher", "published", "label", "studio", "op", "sp", "isrc", "copyright", "strings", "chorus",
            )

        /** "Lyrics by：X", "作词：X", "Composed by: X" (a credit word, or a short Chinese label, before the colon). */
        private fun isCredit(text: String): Boolean {
            val c = colonAt(text)
            if (c <= 0 || c == text.length - 1) return false
            val left = text.substring(0, c).trim()
            if (left.isEmpty() || left.length > 24) return false
            val words = left.lowercase().split(' ', '/', '&').filter { it.isNotEmpty() }
            if (words.any { it in CREDIT_WORDS }) return true
            return left.length <= 10 && left.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
        }

        /** "Song - Artist (中文名)" as one of the first lines. */
        private fun isTitleLine(text: String, title: String?): Boolean {
            if (!text.contains(" - ") || colonAt(text) >= 0) return false
            if (title == null) return true
            val core = Titles.normalize(Titles.bracketless(title))
            return core.isNotEmpty() && Titles.normalize(text).contains(core)
        }

        /** "Ed Sheeran：" alone on a line. */
        private fun isSingerLabel(text: String): Boolean =
            text.length in 2..30 && (text.endsWith(":") || text.endsWith("："))
    }
}
