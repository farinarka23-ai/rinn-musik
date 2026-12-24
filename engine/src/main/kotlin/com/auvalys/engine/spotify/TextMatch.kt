package com.auvalys.engine.spotify

import java.text.Normalizer

/**
 * Text helpers for matching one service's songs to another's (Spotify or Apple Music to YouTube Music and back).
 * Written for Auvalys from its own rules; everything is plain string work so it behaves the same on Android (ICU
 * regex) and on the desktop JVM.
 */
object TextMatch {
    // ---------------------------------------------------------------- folding

    private const val BRACKETS_OPEN = "([{（［｛【「『〈《〔〖〘〚"
    private const val BRACKETS_CLOSE = ")]}）］｝】」』〉》〕〗〙〛"

    /**
     * Lower case, compatibility forms unified (full-width letters, ligatures), Latin accents removed, CJK and other
     * brackets read as round ones, "&" read as "and".
     */
    fun fold(s: String): String {
        var t = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase()
        // strip combining accents from Latin letters only (keeps Japanese voiced marks and Korean intact)
        val d = Normalizer.normalize(t, Normalizer.Form.NFD)
        val sb = StringBuilder(d.length)
        var prevLatin = false
        for (ch in d) {
            val type = Character.getType(ch)
            if (type == Character.NON_SPACING_MARK.toInt() && prevLatin) continue
            sb.append(ch)
            prevLatin = ch in 'a'..'z' || ch == 'ø' || ch == 'æ' || ch == 'ß'
        }
        t = Normalizer.normalize(sb.toString(), Normalizer.Form.NFC)
        val out = StringBuilder(t.length)
        for (ch in t) {
            val o = BRACKETS_OPEN.indexOf(ch)
            val c = BRACKETS_CLOSE.indexOf(ch)
            when {
                // quotes are not brackets: drop them
                ch == '‘' || ch == '’' || ch == '“' || ch == '”' -> out.append('\'')
                o >= 0 -> out.append('(')
                c >= 0 -> out.append(')')
                ch == '&' || ch == '＆' -> out.append(" and ")
                ch == 'ø' -> out.append('o')
                ch == 'æ' -> out.append("ae")
                ch == 'ß' -> out.append("ss")
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    /** [fold], then every run of characters that are not letters or digits becomes one space. */
    fun normalize(s: String): String = words(fold(s)).joinToString(" ")

    /** Letter-or-digit words of an already folded text. */
    fun words(folded: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (ch in folded) {
            if (Character.isLetterOrDigit(ch)) {
                cur.append(ch)
            } else if (ch == '\'' && cur.isNotEmpty()) {
                // "taylor's" stays one word; the apostrophe itself is dropped
            } else if (cur.isNotEmpty()) {
                out += cur.toString()
                cur.setLength(0)
            }
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    // ---------------------------------------------------------------- titles: core, take markers, extras

    /** A title split into what it is called ([core]), which take it is ([markers]) and other remarks ([extras]). */
    data class TitleParts(val core: String, val markers: Set<String>, val extras: Set<String>)

    /** Words that mark a different recording; compared in both directions. */
    private val MARKER_WORDS =
        mapOf(
            "remix" to "remix", "remixed" to "remix", "rmx" to "remix",
            "live" to "live",
            "acoustic" to "acoustic", "unplugged" to "acoustic",
            "instrumental" to "instrumental", "inst" to "instrumental", "offvocal" to "instrumental",
            "karaoke" to "karaoke",
            "cover" to "cover",
            "demo" to "demo",
            "extended" to "extended",
            "edit" to "edit",
            "version" to "version", "ver" to "version",
            "mix" to "mix",
            "sped" to "sped", "speed" to "sped", "nightcore" to "nightcore",
            "slowed" to "slowed", "reverb" to "reverb",
            "lofi" to "lofi",
            "orchestral" to "orchestral", "orchestra" to "orchestral",
            "part" to "part", "pt" to "part",
        )

    /** Japanese, Chinese and Korean marker spellings (looked for inside a remark, no spaces needed). */
    private val CJK_MARKERS =
        listOf(
            "リミックス" to "remix", "混音" to "remix", "리믹스" to "remix",
            "ライブ" to "live", "现场" to "live", "現場" to "live", "라이브" to "live",
            "アコースティック" to "acoustic", "어쿠스틱" to "acoustic",
            "インストゥルメンタル" to "instrumental", "インスト" to "instrumental", "伴奏" to "instrumental",
            "纯音乐" to "instrumental", "純音樂" to "instrumental", "반주" to "instrumental",
            "カラオケ" to "karaoke", "卡拉ok" to "karaoke",
            "カバー" to "cover", "翻唱" to "cover", "커버" to "cover",
            "デモ" to "demo",
        )

    /** Words that only package the same recording (remasters, video labels, edition names, years). */
    private val PACKAGING_WORDS =
        setOf(
            "remaster", "remastered", "remasterizado", "remasterisé", "remasterizada", "digitally", "digital",
            "official", "video", "audio", "music", "lyric", "lyrics", "visualizer", "visualiser", "mv", "m", "v", "hd",
            "hq", "4k", "uhd", "deluxe", "edition", "expanded", "anniversary", "bonus", "track", "explicit", "clean",
            "single", "album", "original", "stereo", "mono", "radio", "dirty", "uncensored", "censored", "color", "coded",
            "full", "lirik", "remastering", "performance", "spatial", "dolby", "atmos", "mixed", "theme",
        )

    private val CREDIT_STARTS = listOf("feat", "ft", "featuring", "with", "prod", "produced", "from", "starring", "duet")

    /**
     * Splits [title] for the strict canvas match. [artists] lets a leading "Artist - " be removed. Remarks in brackets
     * and after " - " are sorted into packaging (dropped), take markers and extras.
     */
    fun parts(title: String, artists: List<String> = emptyList()): TitleParts {
        var t = fold(title).trim()
        // "Artist - Title" (video titles)
        val dash = t.indexOf(" - ")
        if (dash > 0 && artists.isNotEmpty()) {
            val prefix = artistKey(t.substring(0, dash))
            if (prefix.isNotEmpty() && artists.any { a -> creditKeys(a).contains(prefix) }) t = t.substring(dash + 3).trim()
        }
        val remarks = ArrayList<String>()
        val core = StringBuilder()
        var depth = 0
        val cur = StringBuilder()
        for (ch in t) {
            when {
                ch == '(' -> {
                    if (depth == 0) cur.setLength(0) else cur.append(ch)
                    depth++
                }
                ch == ')' && depth > 0 -> {
                    depth--
                    if (depth == 0) remarks += cur.toString() else cur.append(ch)
                }
                depth > 0 -> cur.append(ch)
                else -> core.append(ch)
            }
        }
        if (depth > 0 && cur.isNotEmpty()) remarks += cur.toString()
        var coreText = core.toString()
        // "Title - Remastered 2011", "Title - Live at X": the part after the first " - " is a remark
        val d2 = coreText.indexOf(" - ")
        if (d2 > 0) {
            remarks += coreText.substring(d2 + 3)
            coreText = coreText.substring(0, d2)
        }
        // "Title feat. X" without brackets
        coreText = cutCredit(coreText)

        val markers = HashSet<String>()
        val extras = HashSet<String>()
        for (r in remarks) {
            val found = HashSet<String>()
            var rest = r
            for ((spelling, marker) in CJK_MARKERS) {
                if (rest.contains(spelling)) {
                    found += marker
                    rest = rest.replace(spelling, " ")
                }
            }
            // credits ("feat. X", "from X", "with X") end the remark
            val all = words(rest)
            val cut = all.indexOfFirst { it in CREDIT_STARTS }
            val ws = if (cut >= 0) all.subList(0, cut) else all
            if (ws.isEmpty() && found.isEmpty()) continue
            var i = 0
            val other = ArrayList<String>()
            while (i < ws.size) {
                val w = ws[i]
                val m = MARKER_WORDS[w]
                when {
                    m == "part" -> {
                        // the part number belongs to the marker: "part 2"
                        val n = ws.getOrNull(i + 1)?.takeIf { it.all(Char::isDigit) }
                        found += if (n != null) "part$n" else "part"
                        if (n != null) i++
                    }
                    m != null -> found += m
                    w in PACKAGING_WORDS -> {}
                    isYear(w) -> {}
                    w == "up" && "sped" in found -> {}
                    w == "fi" && ws.getOrNull(i - 1) == "lo" -> found += "lofi"
                    w == "lo" && ws.getOrNull(i + 1) == "fi" -> {}
                    else -> other += w
                }
                i++
            }
            // "Radio Edit", "Original Mix", "Remastered Version": generic words in a remark that is otherwise
            // packaging do not make a new take
            val generic = setOf("edit", "version", "mix")
            val specific = found - generic
            if (specific.isNotEmpty()) {
                markers += specific
            } else if (found.isNotEmpty()) {
                val packagingOnly = other.isEmpty() && ws.any { it in PACKAGING_WORDS }
                if (!packagingOnly) markers += found
            }
            extras += other
        }
        return TitleParts(words(coreText).joinToString(" "), markers, extras)
    }

    private fun isYear(w: String): Boolean = w.length == 4 && w.all(Char::isDigit) && (w.startsWith("19") || w.startsWith("20"))

    private fun cutCredit(s: String): String {
        val ws = s.split(' ')
        for (i in 1 until ws.size) {
            val w = ws[i].trimEnd('.')
            if (w == "feat" || w == "ft" || w == "featuring" || w == "prod") return ws.subList(0, i).joinToString(" ")
        }
        return s
    }

    // ---------------------------------------------------------------- import cleaning (FEATURES 30.3)

    private val DECORATION =
        setOf(
            "feat", "ft", "featuring", "with", "prod", "remaster", "remastered", "version", "edit", "explicit", "clean",
            "deluxe", "bonus", "mono", "stereo", "from", "anniversary", "live", "demo", "single", "radio", "original",
            "soundtrack", "ost", "theme",
        )

    /**
     * The title as a search query: "(feat. X)", "[Remastered 2011]", "- 2004 Remaster", " feat. X" and bracket or dash
     * suffixes containing decoration words are removed; "(Remix)" and other remarks are kept.
     */
    fun cleanTitle(title: String): String {
        var t = title.trim()
        // bracketed remarks with decoration words
        val sb = StringBuilder()
        var i = 0
        while (i < t.length) {
            val ch = t[i]
            val close = when (ch) { '(' -> ')'; '[' -> ']'; '（' -> '）'; '【' -> '】'; else -> null }
            if (close != null) {
                val end = t.indexOf(close, i + 1)
                if (end > i) {
                    val inner = t.substring(i + 1, end)
                    if (words(fold(inner)).any { it in DECORATION }) {
                        i = end + 1
                        continue
                    }
                }
            }
            sb.append(ch)
            i++
        }
        t = sb.toString()
        // dash suffixes: "Song - 2004 Remaster", "Song - Live at Wembley"
        for (sep in listOf(" - ", " – ", " — ")) {
            val d = t.indexOf(sep)
            if (d > 0 && words(fold(t.substring(d + sep.length))).any { it in DECORATION }) t = t.substring(0, d)
        }
        // " feat. X" without brackets
        val lower = t.lowercase()
        for (k in listOf(" feat. ", " feat ", " ft. ", " ft ", " featuring ")) {
            val p = lower.indexOf(k)
            if (p > 0) {
                t = t.substring(0, p)
                break
            }
        }
        return t.replace(Regex("\\s+"), " ").trim().ifEmpty { title.trim() }
    }

    // ---------------------------------------------------------------- similarity

    /** Share of words in common (Dice over word sets) of two normalised texts. */
    fun wordOverlap(a: String, b: String): Double {
        val x = a.split(' ').filter { it.isNotEmpty() }.toSet()
        val y = b.split(' ').filter { it.isNotEmpty() }.toSet()
        if (x.isEmpty() || y.isEmpty()) return 0.0
        return 2.0 * x.intersect(y).size / (x.size + y.size)
    }

    /** Dice coefficient over letter pairs (spaces ignored) of two normalised texts. */
    fun letterPairs(a: String, b: String): Double {
        val x = pairs(a.replace(" ", ""))
        val y = pairs(b.replace(" ", ""))
        if (x.isEmpty() || y.isEmpty()) return if (a.replace(" ", "") == b.replace(" ", "") && a.isNotBlank()) 1.0 else 0.0
        val counts = HashMap<String, Int>()
        for (p in x) counts[p] = (counts[p] ?: 0) + 1
        var common = 0
        for (p in y) {
            val c = counts[p] ?: 0
            if (c > 0) {
                common++
                counts[p] = c - 1
            }
        }
        return 2.0 * common / (x.size + y.size)
    }

    private fun pairs(s: String): List<String> = if (s.length < 2) emptyList() else (0 until s.length - 1).map { s.substring(it, it + 2) }

    /** One normalised text is the other followed by more whole words, and the shorter one has at least 4 characters. */
    fun isWordPrefix(a: String, b: String): Boolean {
        val (short, long) = if (a.length <= b.length) a to b else b to a
        if (short.length < 4 || short == long) return false
        return long.startsWith("$short ")
    }

    /** Whole-word containment of normalised [needle] in normalised [hay]. */
    fun containsWords(hay: String, needle: String): Boolean {
        if (needle.isEmpty()) return false
        return " $hay ".contains(" $needle ")
    }

    // ---------------------------------------------------------------- artists

    /** An artist name reduced to letters and digits, without "the", " - Topic" and "VEVO". */
    fun artistKey(name: String): String {
        var n = fold(name).trim()
        n = n.removeSuffix(" - topic").removeSuffix("- topic").trim()
        if (n.endsWith("vevo") && n.length > 4) n = n.removeSuffix("vevo")
        n = n.trim()
        if (n.startsWith("the ")) n = n.substring(4)
        return n.filter { Character.isLetterOrDigit(it) }
    }

    /** Keys of a credit: the whole credit as one act plus each name in it. */
    fun creditKeys(credit: String): Set<String> {
        val out = HashSet<String>()
        artistKey(credit).takeIf { it.isNotEmpty() }?.let(out::add)
        for (p in splitCredit(credit)) artistKey(p).takeIf { it.isNotEmpty() }?.let(out::add)
        return out
    }

    /** "A, B & C feat. D" -> [A, B, C, D]. */
    fun splitCredit(credit: String): List<String> {
        var s = " " + fold(credit) + " "
        for (sep in listOf(",", ";", "/", " and ", " x ", " feat. ", " feat ", " ft. ", " ft ", " featuring ", " with ", " vs. ", " vs ", "、")) {
            s = s.replace(sep, "\u0000")
        }
        return s.split('\u0000').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** At least one credited act of [a] is the same whole name as one of [b] ("Drake" is not "Drake Bell"). */
    fun sameArtist(a: List<String>, b: List<String>): Boolean {
        val x = a.flatMap { creditKeys(it) }.toSet()
        if (x.isEmpty()) return false
        return b.any { credit -> creditKeys(credit).any { it in x } }
    }

    /** The first name of a credit ("A & B" -> "A"); used to build search queries. */
    fun primaryArtist(credit: String): String = credit.split(", ", " & ", " feat. ", " ft. ", " x ", " X ").first().trim()
}
