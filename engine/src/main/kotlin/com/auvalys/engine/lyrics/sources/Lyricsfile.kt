package com.auvalys.engine.lyrics.sources

import com.auvalys.engine.lyrics.LyricLine
import com.auvalys.engine.lyrics.LyricsDoc
import com.auvalys.engine.lyrics.Piece

/**
 * Reads LrcLib's "Lyricsfile" (a YAML document with word timings, see lrclib.net/docs):
 * ```
 * lines:
 * - text: Perjalanan membawamu
 *   start_ms: 13280
 *   end_ms: 16634
 *   words:
 *   - text: 'Perjalanan '
 *     start_ms: 13280
 * ```
 * Only the block style these files use is understood (mappings, sequences, plain and quoted scalars).
 */
internal object Lyricsfile {
    fun parse(yaml: String): LyricsDoc? {
        val root = MiniYaml.parse(yaml) as? Map<*, *> ?: return null
        val lines = root["lines"] as? List<*> ?: return null
        val out = ArrayList<LyricLine>()
        for (item in lines) {
            val m = item as? Map<*, *> ?: continue
            val start = (m["start_ms"] as? String)?.toLongOrNull() ?: continue
            val end = (m["end_ms"] as? String)?.toLongOrNull()
            val words = (m["words"] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
            if (words.isEmpty()) {
                val text = (m["text"] as? String)?.trim().orEmpty()
                out += LyricLine(text, start)
                continue
            }
            val sb = StringBuilder()
            val pieces = ArrayList<Piece>()
            val starts = words.map { (it["start_ms"] as? String)?.toLongOrNull() }
            for ((i, w) in words.withIndex()) {
                val raw = w["text"] as? String ?: continue
                val ws = starts[i] ?: continue
                if (raw.isBlank()) {
                    if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
                    continue
                }
                if (raw.first().isWhitespace() && sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
                val cs = sb.length
                sb.append(raw.trim())
                val next = starts.drop(i + 1).firstOrNull { it != null }
                val own = (w["end_ms"] as? String)?.toLongOrNull()
                val we = own ?: next ?: end ?: (ws + 500)
                pieces += Piece(cs, sb.length, ws, maxOf(we, ws + 1))
                if (raw.last().isWhitespace()) sb.append(' ')
            }
            val text = sb.toString().trimEnd()
            val fixed = pieces.filter { it.charEnd <= text.length }
            out += LyricLine(text, start, fixed.lastOrNull()?.endMs ?: -1, fixed)
        }
        if (out.isEmpty()) return null
        return LyricsDoc(com.auvalys.engine.lyrics.LrcFormat.removeCredits(out.sortedBy { it.startMs }))
    }

    /** "title", "artist" and "duration_ms" from the metadata block. */
    fun metadata(yaml: String): Map<String, String> {
        val root = MiniYaml.parse(yaml) as? Map<*, *> ?: return emptyMap()
        val meta = root["metadata"] as? Map<*, *> ?: return emptyMap()
        return meta.entries.mapNotNull { (k, v) -> if (k is String && v is String) k to v else null }.toMap()
    }
}

/** A minimal block-style YAML reader: maps become Map<String, Any?>, sequences List<Any?>, scalars String. */
internal object MiniYaml {
    private class Line(val indent: Int, val text: String)

    fun parse(text: String): Any? {
        val lines = ArrayList<Line>()
        for (raw in text.replace("\r\n", "\n").split('\n')) {
            if (raw.isBlank()) continue
            val trimmed = raw.trimStart(' ')
            if (trimmed.startsWith("#") || trimmed == "---") continue
            lines += Line(raw.length - trimmed.length, trimmed.trimEnd())
        }
        if (lines.isEmpty()) return null
        return try {
            Parser(lines).node(0, lines[0].indent).first
        } catch (_: RuntimeException) {
            null
        }
    }

    private class Parser(val lines: List<Line>) {
        /** Parses the node starting at line [i] with indentation [indent]; returns it and the next line index. */
        fun node(i: Int, indent: Int): Pair<Any?, Int> {
            if (i >= lines.size) return null to i
            val l = lines[i]
            return if (l.text == "-" || l.text.startsWith("- ")) sequence(i, l.indent) else mapping(i, indent, null)
        }

        private fun sequence(start: Int, indent: Int): Pair<List<Any?>, Int> {
            val out = ArrayList<Any?>()
            var i = start
            while (i < lines.size && lines[i].indent == indent && (lines[i].text == "-" || lines[i].text.startsWith("- "))) {
                val rest = if (lines[i].text == "-") "" else lines[i].text.substring(2).trimStart()
                if (rest.isEmpty()) {
                    val next = i + 1
                    if (next < lines.size && lines[next].indent > indent) {
                        val (v, n) = node(next, lines[next].indent)
                        out += v
                        i = n
                    } else {
                        out += null
                        i = next
                    }
                } else if (keyOf(rest) != null) {
                    // "- key: value" starts a mapping whose keys sit at the column after "- "
                    val col = indent + (lines[i].text.length - rest.length)
                    val (v, n) = mapping(i, col, rest)
                    out += v
                    i = n
                } else {
                    out += scalar(rest)
                    i++
                }
            }
            return out to i
        }

        private fun mapping(start: Int, indent: Int, firstLine: String?): Pair<Map<String, Any?>, Int> {
            val out = LinkedHashMap<String, Any?>()
            var i = start
            var first = firstLine
            while (i < lines.size) {
                val l = lines[i]
                val text: String
                if (first != null) {
                    text = first
                    first = null
                } else {
                    if (l.indent != indent || l.text.startsWith("- ") || l.text == "-") break
                    text = l.text
                }
                val key = keyOf(text) ?: break
                val rest = text.substring(text.indexOf(':', key.second) + 1).trim()
                i++
                when {
                    rest == "|" || rest == ">" || rest.startsWith("|") || rest.startsWith(">") -> {
                        val sb = StringBuilder()
                        val folded = rest.startsWith(">")
                        while (i < lines.size && lines[i].indent > indent) {
                            if (sb.isNotEmpty()) sb.append(if (folded) ' ' else '\n')
                            sb.append(lines[i].text)
                            i++
                        }
                        out[key.first] = sb.toString()
                    }
                    rest.isEmpty() -> {
                        if (i < lines.size && (lines[i].indent > indent || (lines[i].indent == indent && lines[i].text.startsWith("- ")))) {
                            val (v, n) = node(i, lines[i].indent)
                            out[key.first] = v
                            i = n
                        } else {
                            out[key.first] = null
                        }
                    }
                    else -> out[key.first] = scalar(rest)
                }
            }
            return out to i
        }

        /** The key of "key: value" (and where it ends), or null when the line is not a mapping entry. */
        private fun keyOf(text: String): Pair<String, Int>? {
            if (text.startsWith("'") || text.startsWith("\"")) return null
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c == ':' && (i == text.length - 1 || text[i + 1] == ' ')) return text.substring(0, i).trim() to i
                if (c == ' ' && i + 1 < text.length && text[i + 1] == '#') return null
                i++
            }
            return null
        }

        private fun scalar(raw: String): String {
            val t = raw.trim()
            if (t.length >= 2 && t.startsWith("'") && t.endsWith("'")) return t.substring(1, t.length - 1).replace("''", "'")
            if (t.length >= 2 && t.startsWith("\"") && t.endsWith("\"")) return unescape(t.substring(1, t.length - 1))
            val hash = t.indexOf(" #")
            return if (hash >= 0) t.substring(0, hash).trim() else t
        }

        private fun unescape(s: String): String {
            val sb = StringBuilder()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (val n = s[i + 1]) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        'u' ->
                            if (i + 5 < s.length) {
                                s.substring(i + 2, i + 6).toIntOrNull(16)?.let { sb.append(it.toChar()) }
                                i += 6
                                continue
                            }
                        else -> sb.append(n)
                    }
                    i += 2
                    continue
                }
                sb.append(c)
                i++
            }
            return sb.toString()
        }
    }
}
