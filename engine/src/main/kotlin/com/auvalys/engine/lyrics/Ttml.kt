package com.auvalys.engine.lyrics

/** A small, forgiving XML tree: enough for the TTML documents lyrics services send. */
internal sealed interface XNode

internal class XText(val text: String) : XNode

internal class XElement(val name: String, val attrs: Map<String, String>, val children: MutableList<XNode> = ArrayList()) : XNode {
    /** Name without its namespace prefix. */
    val local: String get() = name.substringAfter(':')

    fun attr(localName: String): String? = attrs[localName] ?: attrs.entries.firstOrNull { it.key.substringAfter(':') == localName }?.value

    fun elements(): List<XElement> = children.filterIsInstance<XElement>()

    fun descendants(localName: String): List<XElement> {
        val out = ArrayList<XElement>()
        fun visit(e: XElement) {
            for (c in e.children) if (c is XElement) {
                if (c.local == localName) out += c
                visit(c)
            }
        }
        visit(this)
        return out
    }

    fun firstDescendant(localName: String): XElement? = descendants(localName).firstOrNull()

    fun textContent(): String =
        buildString {
            fun visit(n: XNode) {
                when (n) {
                    is XText -> append(n.text)
                    is XElement -> n.children.forEach(::visit)
                }
            }
            visit(this@XElement)
        }
}

internal object MiniXml {
    /** Parses [xml]; returns the root element or null when there is none. Never throws. */
    fun parse(xml: String): XElement? =
        try {
            parseOrThrow(xml)
        } catch (_: RuntimeException) {
            null
        }

    private fun parseOrThrow(s: String): XElement? {
        val root = XElement("#root", emptyMap())
        val stack = ArrayList<XElement>()
        stack += root
        var i = 0
        val n = s.length
        val text = StringBuilder()
        fun flushText() {
            if (text.isNotEmpty()) {
                stack.last().children += XText(LrcFormat.decodeEntities(text.toString()))
                text.setLength(0)
            }
        }
        while (i < n) {
            val c = s[i]
            if (c != '<') {
                text.append(c)
                i++
                continue
            }
            when {
                s.startsWith("<!--", i) -> {
                    val end = s.indexOf("-->", i + 4)
                    i = if (end < 0) n else end + 3
                }
                s.startsWith("<![CDATA[", i) -> {
                    val end = s.indexOf("]]>", i + 9)
                    val stop = if (end < 0) n else end
                    text.append(s, i + 9, stop)
                    i = if (end < 0) n else end + 3
                }
                s.startsWith("<?", i) || s.startsWith("<!", i) -> {
                    val end = s.indexOf('>', i)
                    i = if (end < 0) n else end + 1
                }
                s.startsWith("</", i) -> {
                    flushText()
                    val end = s.indexOf('>', i)
                    val name = s.substring(i + 2, if (end < 0) n else end).trim()
                    // close up to the matching element (forgiving about unclosed tags)
                    val at = stack.indexOfLast { it.name == name }
                    if (at > 0) while (stack.size > at) stack.removeAt(stack.lastIndex)
                    i = if (end < 0) n else end + 1
                }
                else -> {
                    flushText()
                    val end = findTagEnd(s, i)
                    val inner = s.substring(i + 1, end)
                    val selfClosing = inner.endsWith("/")
                    val body = if (selfClosing) inner.dropLast(1) else inner
                    val el = element(body)
                    stack.last().children += el
                    if (!selfClosing) stack += el
                    i = end + 1
                }
            }
        }
        flushText()
        return root.elements().firstOrNull()
    }

    /** Index of the '>' that ends the tag starting at [start], skipping quoted attribute values. */
    private fun findTagEnd(s: String, start: Int): Int {
        var quote: Char? = null
        var i = start + 1
        while (i < s.length) {
            val c = s[i]
            if (quote != null) {
                if (c == quote) quote = null
            } else if (c == '"' || c == '\'') {
                quote = c
            } else if (c == '>') {
                return i
            }
            i++
        }
        return s.length - 1
    }

    private fun element(body: String): XElement {
        var i = 0
        while (i < body.length && !body[i].isWhitespace()) i++
        val name = body.substring(0, i)
        val attrs = LinkedHashMap<String, String>()
        while (i < body.length) {
            while (i < body.length && body[i].isWhitespace()) i++
            val keyStart = i
            while (i < body.length && body[i] != '=' && !body[i].isWhitespace()) i++
            val key = body.substring(keyStart, i)
            while (i < body.length && body[i].isWhitespace()) i++
            if (i < body.length && body[i] == '=') {
                i++
                while (i < body.length && body[i].isWhitespace()) i++
                if (i < body.length && (body[i] == '"' || body[i] == '\'')) {
                    val q = body[i]
                    val end = body.indexOf(q, i + 1).let { if (it < 0) body.length else it }
                    if (key.isNotEmpty()) attrs[key] = LrcFormat.decodeEntities(body.substring(i + 1, end))
                    i = end + 1
                } else {
                    val vs = i
                    while (i < body.length && !body[i].isWhitespace()) i++
                    if (key.isNotEmpty()) attrs[key] = body.substring(vs, i)
                }
            } else if (key.isNotEmpty()) {
                attrs[key] = ""
            }
        }
        return XElement(name, attrs)
    }
}

/** What a TTML document holds besides the lines. */
data class TtmlResult(val doc: LyricsDoc, val bodyDurationMs: Long?)

/** Reads Apple-style TTML lyrics (word or line timing, agents, backing vocals). */
object Ttml {
    fun parse(xml: String): TtmlResult? {
        val root = MiniXml.parse(xml) ?: return null
        if (root.local != "tt") return null
        val body = root.firstDescendant("body") ?: return null
        val offset = lyricOffset(root)
        val agentMap = agentSlots(root)
        val out = ArrayList<LyricLine>()
        for (p in body.descendants("p")) {
            out += lines(p, offset, agentMap)
        }
        val withGaps = addLineEnds(out)
        val fixedAgents = groupInSecondSlot(withGaps)
        return TtmlResult(LyricsDoc(LrcFormat.removeCredits(fixedAgents)), body.attr("dur")?.let(::time))
    }

    /** "12.345", "12.345s", "1:02.345", "01:02:03.456", "1234ms". */
    fun time(s: String): Long? {
        val t = s.trim()
        if (t.isEmpty()) return null
        if (t.endsWith("ms")) return t.dropLast(2).toDoubleOrNull()?.toLong()
        if (t.endsWith("s") && ':' !in t) return t.dropLast(1).toDoubleOrNull()?.let { (it * 1000).toLong() }
        if (':' !in t) return t.toDoubleOrNull()?.let { (it * 1000 + 0.5).toLong() }
        val parts = t.split(':')
        var total = 0.0
        for (part in parts) {
            val v = part.toDoubleOrNull() ?: return null
            total = total * 60 + v
        }
        return (total * 1000 + 0.5).toLong()
    }

    private fun lyricOffset(root: XElement): Long {
        val head = root.firstDescendant("head") ?: return 0
        fun read(v: String): Long? {
            val t = v.trim()
            val d = t.removeSuffix("ms").removeSuffix("s").toDoubleOrNull() ?: return null
            return if (t.endsWith("ms") || ('.' !in t && !t.endsWith("s") && kotlin.math.abs(d) >= 20)) d.toLong() else (d * 1000).toLong()
        }
        fun visit(e: XElement): Long? {
            for ((k, v) in e.attrs) if (k.substringAfter(':').equals("lyricOffset", ignoreCase = true)) read(v)?.let { return it }
            if (e.local.equals("lyricOffset", ignoreCase = true)) read(e.textContent())?.let { return it }
            for (c in e.elements()) visit(c)?.let { return it }
            return null
        }
        return visit(head) ?: 0
    }

    /** Agent ids of the document mapped to v1 / v2 / group. */
    private fun agentSlots(root: XElement): (String?) -> Agent? {
        val known = HashMap<String, Agent>()
        val order = ArrayList<String>()
        for (a in root.descendants("agent")) {
            val id = a.attr("id") ?: continue
            if (id !in order) order += id
            if (a.attr("type") == "group") known[id] = Agent.GROUP
        }
        for (p in root.descendants("p")) p.attr("agent")?.let { if (it !in order) order += it }
        val used = HashSet<Agent>()
        for (id in order) {
            Agent.ofTag(id)?.let { known.putIfAbsent(id, it) }
            known[id]?.let { used += it }
        }
        for (id in order) {
            if (id in known) continue
            val slot = listOf(Agent.V1, Agent.V2).firstOrNull { it !in used } ?: if (order.indexOf(id) % 2 == 0) Agent.V1 else Agent.V2
            known[id] = slot
            used += slot
        }
        return { id -> id?.let { known[it] } }
    }

    private fun isAside(role: String?): Boolean = role != null && (role.contains("translation") || role.contains("roman"))

    private fun lines(p: XElement, offset: Long, agents: (String?) -> Agent?): List<LyricLine> {
        val agent = agents(p.attr("agent"))
        val main = Collector()
        val backing = Collector()
        fun visit(n: XNode, into: Collector, inBg: Boolean) {
            when (n) {
                is XText -> into.text(n.text)
                is XElement -> {
                    val role = n.attr("role")
                    if (isAside(role)) return
                    if (role == "x-bg" && !inBg) {
                        n.children.forEach { visit(it, backing, true) }
                        backing.space()
                        return
                    }
                    val begin = n.attr("begin")?.let(::time)
                    val end = n.attr("end")?.let(::time)
                    if (n.local == "span" && begin != null && n.elements().none { it.attr("begin") != null }) {
                        into.piece(n.textContent(), begin + offset, (end ?: begin) + offset)
                    } else {
                        n.children.forEach { visit(it, into, inBg) }
                    }
                }
            }
        }
        p.children.forEach { visit(it, main, false) }
        val pBegin = p.attr("begin")?.let(::time)?.plus(offset)
        val pEnd = p.attr("end")?.let(::time)?.plus(offset)
        val out = ArrayList<LyricLine>()
        main.line(pBegin, pEnd, agent, false)?.let(out::add)
        backing.line(null, null, agent, true)?.let { bg ->
            out += if (bg.startMs < 0 && out.isNotEmpty()) bg.copy(startMs = out.first().startMs) else bg
        }
        return out
    }

    /** Builds one line from text and timed spans. */
    private class Collector {
        val sb = StringBuilder()
        val pieces = ArrayList<Piece>()
        private var pendingSpace = false

        fun space() {
            if (sb.isNotEmpty()) pendingSpace = true
        }

        fun text(t: String) {
            if (t.isEmpty()) return
            if (t.isBlank()) {
                space()
                return
            }
            if (t.first().isWhitespace()) space()
            appendWords(t.trim())
            if (t.last().isWhitespace()) space()
        }

        private fun appendWords(t: String) {
            if (pendingSpace && sb.isNotEmpty()) sb.append(' ')
            pendingSpace = false
            sb.append(t.replace('\n', ' ').replace('\t', ' '))
        }

        fun piece(raw: String, start: Long, end: Long) {
            val t = raw.replace('\n', ' ')
            if (t.isBlank()) {
                space()
                return
            }
            if (t.first().isWhitespace()) space()
            if (pendingSpace && sb.isNotEmpty()) sb.append(' ')
            pendingSpace = false
            val cs = sb.length
            sb.append(t.trim())
            pieces += Piece(cs, sb.length, start, maxOf(end, start))
            if (t.last().isWhitespace()) space()
        }

        fun line(begin: Long?, end: Long?, agent: Agent?, background: Boolean): LyricLine? {
            var text = sb.toString()
            if (text.isBlank()) return null
            var ps: List<Piece> = pieces.sortedBy { it.charStart }
            if (background) {
                // "(ooh)" -> "ooh": brackets around backing vocals are drawn by the style instead
                val trimmed = Ttml.stripBrackets(text)
                if (trimmed.second > 0 || trimmed.first.length != text.length) {
                    val shift = trimmed.second
                    val len = trimmed.first.length
                    ps = ps.mapNotNull { p ->
                        val s = (p.charStart - shift).coerceIn(0, len)
                        val e = (p.charEnd - shift).coerceIn(0, len)
                        if (e > s) p.copy(charStart = s, charEnd = e) else null
                    }
                    text = trimmed.first
                }
            }
            val start = begin ?: ps.minOfOrNull { it.startMs } ?: -1
            val stop = ps.maxOfOrNull { it.endMs } ?: end ?: -1
            return LyricLine(text, start, if (ps.isEmpty()) (end ?: -1) else stop, ps, agent, background)
        }
    }

    /** Removes one pair of brackets around the whole text; returns the text and how many characters were cut at the front. */
    fun stripBrackets(text: String): Pair<String, Int> {
        val start = text.indexOfFirst { !it.isWhitespace() }
        if (start < 0) return "" to 0
        val last = text.indexOfLast { !it.isWhitespace() }
        val close = BRACKETS[text[start]]
        if (close != null && text[last] == close && last - start >= 2) {
            var s = start + 1
            var e = last
            while (s < e && text[s].isWhitespace()) s++
            while (e > s && text[e - 1].isWhitespace()) e--
            return text.substring(s, e) to s
        }
        return text.substring(start, last + 1) to start
    }

    private val BRACKETS = mapOf('(' to ')', '[' to ']', '（' to '）')

    /** Line-timed TTML knows when each line ends; an empty stamped line keeps that end (LRC has no end times). */
    private fun addLineEnds(lines: List<LyricLine>): List<LyricLine> {
        if (lines.any { it.hasPieces }) return lines
        val out = ArrayList<LyricLine>()
        val main = lines.filter { !it.background }
        for ((i, l) in lines.withIndex()) {
            out += l.copy(endMs = -1)
            if (l.background || l.endMs < 0) continue
            val nextStart = main.firstOrNull { it.startMs > l.startMs }?.startMs
            val isLastOfGroup = lines.getOrNull(i + 1)?.background != true
            if (isLastOfGroup && (nextStart == null || nextStart - l.endMs > 1000)) out += LyricLine("", l.endMs)
        }
        return out
    }

    private fun groupInSecondSlot(lines: List<LyricLine>): List<LyricLine> {
        val agents = lines.mapNotNull { it.agent }.toSet()
        if (Agent.GROUP !in agents || Agent.V1 !in agents || Agent.V2 in agents) return lines
        return lines.map { if (it.agent == Agent.GROUP) it.copy(agent = Agent.V2) else it }
    }
}
