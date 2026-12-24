package com.auvalys.engine.lyrics

/**
 * The text form Auvalys stores lyrics in, close to "enhanced LRC":
 *
 * ```
 * [00:12.340]v1:<00:12.340>Hel<00:12.600>lo <00:12.900>world<00:13.500>
 * [00:13.000]bg:<00:13.000>(ooh)<00:13.800>
 * ```
 * - one or more line stamps `[mm:ss.xx]` / `[mm:ss.xxx]` (several stamps repeat the line);
 * - an optional agent tag after the stamps: `v1:`, `v2:`, `v1000:` (group), and `bg:` for backing vocals;
 * - optional inline piece stamps `<mm:ss.xx>`; a stamp followed only by a space (or by nothing) ends the piece before it;
 * - a following "word block" line `{word:start:end|word:start:end}` (seconds) gives pieces for the line above;
 * - tag lines such as `[ar:...]` and `[offset:...]` are ignored.
 *
 * Written without regular expressions on purpose (Android's regex engine differs from the JVM's).
 */
object LrcFormat {
    fun parse(input: String): LyricsDoc {
        val text = expandEscapes(decodeEntities(input))
        val rawLines = text.split('\n').map { it.trimEnd('\r') }
        val units = ArrayList<Entry>()
        var sawStampLikeText = false
        var current: Entry? = null
        for (raw in rawLines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("{") && line.endsWith("}") && current != null) {
                val pieces = parseWordBlock(line, current)
                if (pieces != null) {
                    current.apply(pieces)
                    continue
                }
            }
            val parsed = parseLine(line) ?: continue
            if (parsed.looksStamped) sawStampLikeText = true
            if (parsed.stamps.isEmpty()) {
                units += Entry(parsed, -1)
                continue
            }
            for ((n, stamp) in parsed.stamps.withIndex()) {
                val u = Entry(parsed, stamp, shift = stamp - parsed.stamps.first(), repeat = n > 0)
                units += u
                if (n == 0) current = u
            }
        }
        val timed = units.filter { it.stamp >= 0 }
        if (timed.isEmpty()) {
            // nothing readable as timed text: show it as plain lines, without anything that looks like a tag
            val plain =
                rawLines.asSequence()
                    .map { if (sawStampLikeText) stripTags(it) else it.trim() }
                    .filter { it.isNotEmpty() && !isTagLine(it) }
                    .map { LyricLine(cleanAgentPrefix(it)) }
                    .toList()
            return LyricsDoc(removeCredits(plain))
        }
        return LyricsDoc(removeCredits(buildTimed(timed)))
    }

    /** Writes [doc] in the stored form. Unsynced lyrics become plain lines. */
    fun write(doc: LyricsDoc): String {
        if (doc.kind == SyncKind.NONE) return doc.lines.joinToString("\n") { it.text }
        val main = doc.lines.filter { !it.background }
        val agents = main.mapNotNull { it.agent }.toSet()
        val writeAgents = agents.size > 1 || (agents.size == 1 && agents.first() != Agent.V1) || doc.lines.any { it.background }
        val sb = StringBuilder()
        for (line in doc.lines) {
            if (line.startMs < 0) continue
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append('[').append(stamp(line.startMs)).append(']')
            if (line.background) sb.append("bg:")
            if (writeAgents && line.agent != null) sb.append(line.agent.tag).append(':')
            if (line.pieces.isEmpty()) {
                sb.append(line.text)
                continue
            }
            var cursor = 0
            var prev: Piece? = null
            for (p in line.pieces) {
                val between = line.text.substring(cursor.coerceAtMost(p.charStart), p.charStart)
                if (prev != null && prev.endMs < p.startMs - 10) sb.append('<').append(stamp(prev.endMs)).append('>')
                sb.append(between)
                sb.append('<').append(stamp(p.startMs)).append('>').append(line.text, p.charStart, p.charEnd)
                cursor = p.charEnd
                prev = p
            }
            sb.append('<').append(stamp(line.pieces.last().endMs)).append('>')
            if (cursor < line.text.length) sb.append(line.text.substring(cursor).trimEnd())
        }
        return sb.toString()
    }

    /** "mm:ss.xxx". */
    fun stamp(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        val m = t / 60000
        val s = (t / 1000) % 60
        val f = t % 1000
        return buildString {
            if (m < 10) append('0')
            append(m).append(':')
            if (s < 10) append('0')
            append(s).append('.')
            if (f < 100) append('0')
            if (f < 10) append('0')
            append(f)
        }
    }

    /** Reads "mm:ss", "mm:ss.xx", "mm:ss.xxx", "mm:ss:xx" or "hh:mm:ss.xx"; null when it is not a time. */
    fun parseStamp(s: String): Long? {
        val t = s.trim()
        if (t.isEmpty() || ':' !in t) return null
        for (c in t) if (!(c.isAsciiDigit() || c == ':' || c == '.')) return null
        val parts = t.split(':')
        if (parts.any { it.isEmpty() }) return null
        return when (parts.size) {
            2 -> {
                val m = parts[0].toLongOrNull() ?: return null
                val sec = seconds(parts[1]) ?: return null
                m * 60000 + sec
            }
            3 ->
                if ('.' !in parts[2] && parts[2].length <= 3 && '.' !in parts[1]) {
                    // mm:ss:cc
                    val m = parts[0].toLongOrNull() ?: return null
                    val sec = parts[1].toLongOrNull() ?: return null
                    m * 60000 + sec * 1000 + fraction(parts[2])
                } else {
                    val h = parts[0].toLongOrNull() ?: return null
                    val m = parts[1].toLongOrNull() ?: return null
                    val sec = seconds(parts[2]) ?: return null
                    h * 3600000 + m * 60000 + sec
                }
            else -> null
        }
    }

    // ---- internals -------------------------------------------------------------------------------------------------

    private fun Char.isAsciiDigit() = this in '0'..'9'

    private fun seconds(s: String): Long? {
        val dot = s.indexOf('.')
        if (dot < 0) return s.toLongOrNull()?.times(1000)
        val whole = s.substring(0, dot).toLongOrNull() ?: return null
        val frac = s.substring(dot + 1)
        if (frac.any { !it.isAsciiDigit() }) return null
        return whole * 1000 + fraction(frac)
    }

    private fun fraction(digits: String): Long {
        if (digits.isEmpty()) return 0
        val d = (digits + "00").take(3)
        return d.toLongOrNull() ?: 0
    }

    private class ParsedLine(
        val stamps: List<Long>,
        val agent: Agent?,
        val background: Boolean,
        /** Inline segments: time (or -1 for text before the first stamp) and text. */
        val segments: List<Pair<Long, String>>,
        val looksStamped: Boolean,
    )

    /** One output line before sorting. */
    private class Entry(val parsed: ParsedLine, val stamp: Long, val shift: Long = 0, val repeat: Boolean = false) {
        var blockPieces: List<Triple<String, Long, Long>>? = null

        fun apply(pieces: List<Triple<String, Long, Long>>) {
            blockPieces = pieces
        }
    }

    private fun isTagLine(line: String): Boolean {
        if (!line.startsWith("[") || !line.endsWith("]")) return false
        val inside = line.substring(1, line.length - 1)
        val colon = inside.indexOf(':')
        return colon > 0 && inside.substring(0, colon).all { it.isLetter() }
    }

    private fun parseLine(line: String): ParsedLine? {
        var i = 0
        val stamps = ArrayList<Long>()
        var background = false
        var looksStamped = false
        while (i < line.length && line[i] == '[') {
            val close = line.indexOf(']', i)
            if (close < 0) break
            val inside = line.substring(i + 1, close)
            val t = parseStamp(inside)
            if (t != null) {
                stamps += t
                looksStamped = true
                i = close + 1
                continue
            }
            if (inside.equals("bg", ignoreCase = true)) {
                background = true
                i = close + 1
                continue
            }
            val colon = inside.indexOf(':')
            if (colon > 0 && inside.substring(0, colon).all { it.isLetter() }) {
                // a tag line ([ar:...], [offset:...]) or a tag in front of text: skip the tag
                if (stamps.isEmpty() && close == line.length - 1) return null
                if (inside.substring(0, colon).equals("bg", ignoreCase = true)) background = true
                i = close + 1
                continue
            }
            if (inside.any { it.isDigit() } && inside.all { it.isDigit() || it == ':' || it == '.' || it == ',' }) looksStamped = true
            break
        }
        var rest = line.substring(i)
        var agent: Agent? = null
        // agent and background prefixes, in any order: "v2:", "bg:", "v1000:"
        loop@ while (true) {
            val trimmed = rest.trimStart()
            val colon = trimmed.indexOf(':')
            if (colon <= 0 || colon > 5) break
            val word = trimmed.substring(0, colon)
            when {
                word.equals("bg", ignoreCase = true) -> background = true
                Agent.ofTag(word) != null -> agent = Agent.ofTag(word)
                else -> break@loop
            }
            rest = trimmed.substring(colon + 1)
        }
        val segments = ArrayList<Pair<Long, String>>()
        var time = -1L
        val buf = StringBuilder()
        var j = 0
        while (j < rest.length) {
            val c = rest[j]
            if (c == '<') {
                val close = rest.indexOf('>', j)
                if (close > j) {
                    val t = parseStamp(rest.substring(j + 1, close))
                    if (t != null) {
                        if (time >= 0 || buf.isNotEmpty()) segments += time to buf.toString()
                        buf.setLength(0)
                        time = t
                        looksStamped = true
                        j = close + 1
                        continue
                    }
                }
            }
            buf.append(c)
            j++
        }
        if (time >= 0 || buf.isNotEmpty()) segments += time to buf.toString()
        // a line like "[00:12.00]" alone still counts (it ends the line before it)
        return ParsedLine(stamps, agent, background, segments, looksStamped)
    }

    /** "{word:12.34:12.80|world:12.80:13.5}" for the line above. */
    private fun parseWordBlock(line: String, target: Entry): List<Triple<String, Long, Long>>? {
        val inside = line.substring(1, line.length - 1)
        val out = ArrayList<Triple<String, Long, Long>>()
        for (part in inside.split('|')) {
            val p = part.trim()
            if (p.isEmpty()) continue
            val b = p.lastIndexOf(':')
            val a = if (b > 0) p.lastIndexOf(':', b - 1) else -1
            if (a <= 0) return null
            val start = p.substring(a + 1, b).toDoubleOrNull() ?: return null
            val end = p.substring(b + 1).toDoubleOrNull() ?: return null
            out += Triple(p.substring(0, a), (start * 1000).toLong(), (end * 1000).toLong())
        }
        if (target.stamp < 0) return null
        return out.takeIf { it.isNotEmpty() }
    }

    private class Building(val line: LyricLine, val unknownEnd: Boolean, val tailWords: Int)

    private fun buildTimed(units: List<Entry>): List<LyricLine> {
        // keep backing lines attached to the main line they followed, then order by time
        val groups = ArrayList<MutableList<Entry>>()
        for (u in units) {
            if (u.parsed.background && groups.isNotEmpty() && !u.repeat) groups.last() += u else groups += mutableListOf(u)
        }
        val sorted = groups.withIndex().sortedWith(compareBy({ it.value.first().stamp }, { it.index })).flatMap { it.value }
        val built = sorted.map { build(it) }
        // second pass: pieces whose end is unknown end at the next main line (at most 3 s per word)
        val out = ArrayList<LyricLine>(built.size)
        for ((idx, b) in built.withIndex()) {
            if (!b.unknownEnd || b.line.pieces.isEmpty()) {
                out += b.line
                continue
            }
            val next = built.subList(idx + 1, built.size).firstOrNull { !it.line.background && it.line.startMs > b.line.startMs }?.line?.startMs
            val pieces = b.line.pieces.toMutableList()
            val tail = b.tailWords.coerceIn(1, pieces.size)
            val segStart = pieces[pieces.size - tail].startMs
            val limit = segStart + 3000L * tail
            val segEnd = (next ?: (segStart + 500L * tail)).coerceAtMost(limit).coerceAtLeast(segStart + 100L * tail)
            val step = (segEnd - segStart) / tail
            for (k in 0 until tail) {
                val pi = pieces.size - tail + k
                pieces[pi] = pieces[pi].copy(startMs = segStart + step * k, endMs = segStart + step * (k + 1))
            }
            out += b.line.copy(pieces = pieces, endMs = pieces.last().endMs)
        }
        return out
    }

    private fun build(u: Entry): Building {
        val p = u.parsed
        val block = u.blockPieces
        if (block != null) {
            val sb = StringBuilder()
            val pieces = ArrayList<Piece>()
            for ((w, s, e) in block) {
                if (sb.isNotEmpty()) sb.append(' ')
                val start = sb.length
                sb.append(w.trim())
                pieces += Piece(start, sb.length, s + u.shift, e + u.shift)
            }
            return Building(LyricLine(sb.toString(), u.stamp, pieces.last().endMs, pieces, p.agent, p.background), false, 0)
        }
        val timedSegments = p.segments.filter { it.first >= 0 }
        if (timedSegments.isEmpty()) {
            val text = cleanAgentPrefix(p.segments.joinToString("") { it.second }.trim())
            return Building(LyricLine(text, u.stamp, -1, emptyList(), p.agent, p.background), false, 0)
        }
        val sb = StringBuilder()
        val pieces = ArrayList<Piece>()
        // text before the first inline stamp belongs to the first piece's time
        val lead = p.segments.firstOrNull()?.takeIf { it.first < 0 }?.second?.trim().orEmpty()
        if (lead.isNotEmpty()) sb.append(lead).append(' ')
        var unknownEnd = false
        var tailWords = 0
        for ((k, seg) in timedSegments.withIndex()) {
            val (t, s) = seg
            val segEnd = timedSegments.getOrNull(k + 1)?.first ?: -1L
            if (s.isBlank()) {
                if (s.isNotEmpty() && sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
                continue
            }
            if (s.first().isWhitespace() && sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
            val words = s.trim().split(' ', '\t').filter { it.isNotEmpty() }
            val start = t + u.shift
            val end = if (segEnd >= 0) segEnd + u.shift else -1L
            val n = words.size
            for ((wi, w) in words.withIndex()) {
                val cs = sb.length
                sb.append(w)
                val ws = if (end >= 0) start + (end - start) * wi / n else start
                val we = if (end >= 0) start + (end - start) * (wi + 1) / n else start + 500
                pieces += Piece(cs, sb.length, ws, maxOf(we, ws))
                if (wi < n - 1) sb.append(' ')
            }
            if (s.last().isWhitespace()) sb.append(' ')
            if (end < 0) {
                unknownEnd = true
                tailWords = n
            }
        }
        val text = sb.toString().trimEnd()
        val fixed = pieces.filter { it.charEnd <= text.length && it.charStart < it.charEnd }
        val line = LyricLine(text, u.stamp, fixed.lastOrNull()?.endMs ?: -1, fixed, p.agent, p.background)
        return Building(line, unknownEnd, tailWords)
    }

    private fun cleanAgentPrefix(s: String): String {
        val colon = s.indexOf(':')
        if (colon in 1..5 && Agent.ofTag(s.substring(0, colon)) != null) return s.substring(colon + 1).trim()
        return s
    }

    /** Removes every [..] and <..> part that looks like a time or a tag. */
    private fun stripTags(line: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < line.length) {
            val c = line[i]
            val close = if (c == '[') line.indexOf(']', i) else if (c == '<') line.indexOf('>', i) else -1
            if (close > i) {
                val inside = line.substring(i + 1, close)
                val tagLike = inside.isNotEmpty() && (inside.all { it.isDigit() || it == ':' || it == '.' || it == ',' } || (inside.indexOf(':') > 0 && inside.substring(0, inside.indexOf(':')).all { it.isLetter() }))
                if (tagLike) {
                    i = close + 1
                    continue
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString().trim()
    }

    private val CREDIT_STARTS = listOf("synced by", "lyrics by", "music by", "arranged by")

    /** Drops credit lines ("synced by ...", "lyrics by ...") that some sources put into the text. */
    fun removeCredits(lines: List<LyricLine>): List<LyricLine> =
        lines.filter { l ->
            val t = l.text.trim().lowercase()
            if (CREDIT_STARTS.any { t.startsWith(it) }) return@filter false
            val bracketed = t.length <= 60 && ((t.startsWith("(") && t.endsWith(")")) || (t.startsWith("[") && t.endsWith("]")))
            !(bracketed && "synced by" in t)
        }

    /** Decodes the HTML entities lyrics services leave in their text. */
    fun decodeEntities(s: String): String {
        if ('&' !in s) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '&') {
                val semi = s.indexOf(';', i)
                if (semi in (i + 2)..(i + 10)) {
                    val name = s.substring(i + 1, semi)
                    val decoded: String? =
                        when {
                            name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(16)?.let(::codePoint)
                            name.startsWith("#") -> name.substring(1).toIntOrNull()?.let(::codePoint)
                            else -> NAMED[name]
                        }
                    if (decoded != null) {
                        sb.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    private fun codePoint(cp: Int): String? = if (cp in 1..0x10FFFF) String(Character.toChars(cp)) else null

    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "#39" to "'")

    /** Turns literal "\n" and "\t" (backslash sequences some services send) into real line breaks and tabs. */
    fun expandEscapes(s: String): String {
        if ('\\' !in s) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2; continue }
                    'r' -> { i += 2; continue }
                    't' -> { sb.append('\t'); i += 2; continue }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }
}
