package com.auvalys.engine.lyrics

import java.text.Normalizer

/**
 * Title and artist handling for lyrics matching (spec 16.3): the three title forms, version words, guests and the
 * same-recording check. No regular expressions (they behave differently on Android).
 */
object Titles {
    private val OPEN_TO_CLOSE =
        mapOf(
            '(' to ')', '[' to ']', '{' to '}', '（' to '）', '【' to '】', '「' to '」', '『' to '』', '<' to '>', '《' to '》',
            '〈' to '〉', '＜' to '＞', '［' to '］', '〔' to '〕',
        )

    /** Words that only label a release ("Remastered 2011", "Official Video"); such brackets are dropped. */
    private val LABEL_WORDS =
        setOf(
            "remaster", "remastered", "remasterizado", "explicit", "clean", "deluxe", "edition", "bonus", "official", "audio",
            "video", "music", "lyric", "lyrics", "lirik", "letra", "letras", "paroles", "visualizer", "visualiser", "mv", "m/v", "hd",
            "hq", "4k", "8k", "uhd", "1080p", "720p", "mono", "stereo", "album", "single", "ep", "anniversary", "ost",
            "soundtrack", "track", "full", "the", "of", "and", "with", "from", "version", "ver", "color", "coded", "official",
            "subtitle", "subtitles", "sub", "subs", "romanized", "romanization", "eng", "english", "indo", "terjemahan", "video",
            "clip", "videoclip", "audio", "topic", "th", "st", "nd", "rd", "year", "years", "special", "expanded", "reissue",
        )

    private val LABEL_PHRASES = listOf("original mix", "original version", "album mix", "main mix", "album version", "original")

    private val LABEL_STARTS = listOf("from ", "prod", "taken from", "dari ")

    /** Version words: a hit must carry the same ones (16.3). Multi-word entries are matched as phrases. */
    private val VERSION_WORDS =
        setOf(
            "live", "remix", "rmx", "mix", "acoustic", "unplugged", "instrumental", "karaoke", "acapella", "a cappella",
            "acappella", "demo", "edit", "cover", "sped", "sped up", "slowed", "reverb", "nightcore", "lofi", "lo fi",
            "orchestral", "extended", "session", "sessions", "stripped", "piano", "alternate", "rework", "reprise", "chopped",
            "screwed", "mashup", "bootleg", "akustik", "8d", "boosted", "remake",
        )

    private val CJK_VERSION = listOf("伴奏", "现场", "現場", "翻唱", "伴唱")

    private val FEAT_WORDS = listOf("feat.", "feat", "ft.", "ft", "featuring", "with", "w/", "bersama")

    /** Lower case, accents removed, only letters and digits kept. */
    fun normalize(s: String): String {
        val d = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        val sb = StringBuilder(d.length)
        for (c in d) {
            if (Character.getType(c) == Character.NON_SPACING_MARK.toInt()) continue
            if (c.isLetterOrDigit()) sb.append(c)
        }
        return sb.toString()
    }

    /** Lower case, accents removed, every non-letter/digit run turned into one space. */
    fun words(s: String): String {
        val d = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        val sb = StringBuilder(d.length)
        var space = false
        for (c in d) {
            if (Character.getType(c) == Character.NON_SPACING_MARK.toInt()) continue
            if (c.isLetterOrDigit()) {
                if (space && sb.isNotEmpty()) sb.append(' ')
                space = false
                sb.append(c)
            } else {
                space = true
            }
        }
        return sb.toString()
    }

    /** One bracketed or " - " separated part of a title. */
    private data class Part(val text: String, val bracketed: Boolean, val dash: Boolean)

    /** Splits a title into the text outside brackets and its bracketed parts (in order). */
    private fun split(title: String): Pair<String, List<Part>> {
        val outside = StringBuilder()
        val parts = ArrayList<Part>()
        var i = 0
        while (i < title.length) {
            val c = title[i]
            val close = OPEN_TO_CLOSE[c]
            if (close != null) {
                var depth = 1
                var j = i + 1
                while (j < title.length && depth > 0) {
                    if (title[j] == c && c != close) depth++ else if (title[j] == close) depth--
                    j++
                }
                if (depth == 0) {
                    parts += Part(title.substring(i + 1, j - 1).trim(), bracketed = true, dash = false)
                    outside.append(' ')
                    i = j
                    continue
                }
            }
            outside.append(c)
            i++
        }
        // " - " suffixes ("Song - Remastered 2011", "Song - Live at X")
        val text = outside.toString()
        val segs = splitDash(text)
        val main = segs.first()
        for (s in segs.drop(1)) parts += Part(s.trim(), bracketed = false, dash = true)
        return main.trim() to parts
    }

    private fun splitDash(text: String): List<String> {
        val out = ArrayList<String>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val isDash = (c == '-' || c == '–' || c == '—' || c == '|') && i > 0 && i < text.length - 1 && text[i - 1] == ' ' && text[i + 1] == ' '
            if (isDash) {
                out += text.substring(start, i)
                start = i + 1
            }
            i++
        }
        out += text.substring(start)
        return out.filter { it.isNotBlank() }.ifEmpty { listOf(text) }
    }

    private fun isFeat(part: String): Boolean {
        val w = part.trim().lowercase()
        return FEAT_WORDS.any { f -> w.startsWith("$f ") }
    }

    private fun isLabel(part: String): Boolean {
        val w = words(part)
        if (w.isEmpty()) return true
        if (LABEL_PHRASES.any { it == w }) return true
        if (LABEL_STARTS.any { w.startsWith(it) }) return true
        if (hasVersionWord(part)) return false
        return w.split(' ').all { it in LABEL_WORDS || it.all(Char::isDigit) || it.dropLast(2).all(Char::isDigit) && it.length > 2 }
    }

    private fun hasVersionWord(part: String): Boolean {
        if (CJK_VERSION.any { it in part }) return true
        val w = " " + words(part) + " "
        if (VERSION_WORDS.any { w.contains(" $it ") }) return true
        // "<name> version" / "<name> ver" counts, "original version" does not
        val ws = w.trim().split(' ')
        val vi = ws.indexOfFirst { it == "version" || it == "ver" || it == "versi" }
        if (vi > 0 && ws[vi - 1] != "original" && ws[vi - 1] != "album") return true
        if (vi == 0 && ws.size > 1) return true
        return false
    }

    /** Removes "feat. X" written without brackets: up to the next bracket or " - ". */
    private fun removeLooseFeat(text: String, guests: MutableList<String>?): String {
        val lower = text.lowercase()
        for (f in listOf(" feat. ", " feat ", " ft. ", " ft ", " featuring ")) {
            val at = lower.indexOf(f)
            if (at < 0) continue
            var end = text.length
            for (stop in listOf(" - ", " – ", "(", "[", "（")) {
                val s = text.indexOf(stop, at + f.length)
                if (s in 0 until end) end = s
            }
            guests?.addAll(splitNames(text.substring(at + f.length, end)))
            return (text.substring(0, at) + " " + text.substring(end)).trim()
        }
        return text
    }

    /**
     * Rebuilds [raw] in its own order, keeping only the bracketed parts [keepBracket] accepts and the " - " parts
     * [keepDash] accepts.
     */
    private fun rebuild(raw: String, keepBracket: (String) -> Boolean, keepDash: (String) -> Boolean): String {
        val t = removeLooseFeat(raw, null)
        val sb = StringBuilder()
        var i = 0
        while (i < t.length) {
            val c = t[i]
            val close = OPEN_TO_CLOSE[c]
            if (close != null) {
                var depth = 1
                var j = i + 1
                while (j < t.length && depth > 0) {
                    if (t[j] == c && c != close) depth++ else if (t[j] == close) depth--
                    j++
                }
                if (depth == 0) {
                    if (keepBracket(t.substring(i + 1, j - 1).trim())) sb.append(t, i, j) else sb.append(' ')
                    i = j
                    continue
                }
            }
            sb.append(c)
            i++
        }
        val segs = splitDash(sb.toString())
        val kept = listOf(segs.first()) + segs.drop(1).filter { keepDash(it.trim()) }
        return collapseSpaces(kept.joinToString(" - ") { it.trim() })
    }

    private fun collapseSpaces(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) if (!(c == ' ' && (sb.isEmpty() || sb.last() == ' '))) sb.append(c)
        return sb.toString().trim()
    }

    /** The title with credits and pure labels removed, version words kept ("Song (Live) [Remastered]" -> "Song (Live)"). */
    fun versionKept(raw: String): String =
        rebuild(raw, { !isFeat(it) && !isLabel(it) }, { !isLabel(it) }).ifEmpty { raw.trim() }

    /** The title with every bracket removed and label or version " - " parts dropped ("Song (Live)" -> "Song"). */
    fun bracketless(raw: String): String =
        rebuild(raw, { false }, { !isLabel(it) && !hasVersionWord(it) }).ifEmpty { raw.trim() }

    /** The comparable core of a title: text outside brackets, lower case, letters and digits. */
    fun core(raw: String): String = normalize(bracketless(raw))

    /** Version markers of a title (whole phrases, so "DNMO Remix" is not "Remix"). */
    fun versions(raw: String): Set<String> {
        val (main, parts) = split(removeLooseFeat(raw, null))
        val out = HashSet<String>()
        for (p in parts) {
            if (isFeat(p.text) || isLabel(p.text)) continue
            if (hasVersionWord(p.text)) out += words(p.text)
        }
        // version words outside brackets count one by one ("Song Live")
        val w = " " + words(main) + " "
        for (v in VERSION_WORDS) if (v.length > 2 && w.contains(" $v ")) out += v
        for (v in CJK_VERSION) if (v in main) out += v
        return out
    }

    fun hasVersion(raw: String): Boolean = versions(raw).isNotEmpty()

    /** Guests named in the title ("feat. X", "(with X)"). */
    fun guests(raw: String): List<String> {
        val out = ArrayList<String>()
        val noLoose = removeLooseFeat(raw, out)
        val (_, parts) = split(noLoose)
        for (p in parts) {
            if (!isFeat(p.text)) continue
            val t = p.text.trim()
            val rest = t.substring(t.indexOf(' ') + 1)
            out += splitNames(rest)
        }
        return out.map { normalize(it) }.filter { it.isNotEmpty() }
    }

    /** "A, B & C x D" -> [A, B, C, D]. */
    fun splitNames(s: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        val lower = s.lowercase()
        var i = 0
        fun cut() {
            val t = sb.toString().trim()
            if (t.isNotEmpty()) out += t
            sb.setLength(0)
        }
        while (i < s.length) {
            val c = s[i]
            if (c == ',' || c == '&' || c == '、' || c == '/' || c == ';' || c == '+' || c == '×') {
                cut()
                i++
                continue
            }
            val sep = listOf(" x ", " and ", " dan ", " feat. ", " ft. ", " with ", " vs ", " vs. ").firstOrNull { lower.startsWith(it, i) }
            if (sep != null) {
                cut()
                i += sep.length
                continue
            }
            sb.append(c)
            i++
        }
        cut()
        return out
    }

    /** The readings of a title for comparison: whole, and for "Artist - Song" also "Song" and "Artist". */
    private fun readings(raw: String): Set<String> {
        val noFeat = removeLooseFeat(raw, null)
        val outside = StringBuilder()
        var i = 0
        while (i < noFeat.length) {
            val close = OPEN_TO_CLOSE[noFeat[i]]
            if (close != null) {
                val j = noFeat.indexOf(close, i + 1)
                if (j > i) {
                    outside.append(' ')
                    i = j + 1
                    continue
                }
            }
            outside.append(noFeat[i])
            i++
        }
        val segs = splitDash(outside.toString())
        val out = HashSet<String>()
        out += normalize(segs.first())
        if (segs.size >= 2) {
            out += normalize(segs.joinToString(" "))
            for (s in segs) out += normalize(s)
        }
        return out.filter { it.isNotEmpty() }.toSet()
    }

    enum class Script { LATIN, CJK, HANGUL, CYRILLIC, ARABIC, HEBREW, INDIC, THAI, GREEK, OTHER, NONE }

    /** The script most letters of [s] are written in. */
    fun script(s: String): Script {
        val counts = IntArray(Script.entries.size)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            if (!Character.isLetter(cp)) continue
            val sc =
                when (Character.UnicodeScript.of(cp)) {
                    Character.UnicodeScript.LATIN -> Script.LATIN
                    Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> Script.CJK
                    Character.UnicodeScript.HANGUL -> Script.HANGUL
                    Character.UnicodeScript.CYRILLIC -> Script.CYRILLIC
                    Character.UnicodeScript.ARABIC -> Script.ARABIC
                    Character.UnicodeScript.HEBREW -> Script.HEBREW
                    Character.UnicodeScript.DEVANAGARI, Character.UnicodeScript.BENGALI, Character.UnicodeScript.GURMUKHI,
                    Character.UnicodeScript.GUJARATI, Character.UnicodeScript.ORIYA, Character.UnicodeScript.TAMIL,
                    Character.UnicodeScript.TELUGU, Character.UnicodeScript.KANNADA, Character.UnicodeScript.MALAYALAM,
                    Character.UnicodeScript.SINHALA,
                    -> Script.INDIC
                    Character.UnicodeScript.THAI -> Script.THAI
                    Character.UnicodeScript.GREEK -> Script.GREEK
                    else -> Script.OTHER
                }
            counts[sc.ordinal]++
        }
        val best = counts.indices.maxByOrNull { counts[it] } ?: return Script.NONE
        return if (counts[best] == 0) Script.NONE else Script.entries[best]
    }

    /** Latin letter runs of at least 3 letters ("YOASOBI" in "YOASOBI (ヨアソビ)"). */
    private fun latinParts(s: String): Set<String> =
        words(s).split(' ').filter { w -> w.length >= 3 && w.all { it in 'a'..'z' || it in '0'..'9' } && w.any { it in 'a'..'z' } }.toSet()

    /** At least one artist name contained in the other; different scripts pass; a shared Latin part passes. */
    fun artistsMatch(songArtists: List<String>, hitArtist: String): Boolean {
        val hit = normalize(hitArtist)
        if (hit.isEmpty()) return true
        val songAll = songArtists.joinToString(", ")
        if (normalize(songAll).isEmpty()) return true
        val hitNames = splitNames(hitArtist).map(::normalize).filter { it.isNotEmpty() } + hit
        val songNames = songArtists.flatMap { splitNames(it.removeSuffix(" - Topic")) }.map(::normalize).filter { it.isNotEmpty() } + normalize(songAll)
        for (a in songNames) for (b in hitNames) {
            if (a.length >= 2 && b.length >= 2 && (a.contains(b) || b.contains(a))) return true
        }
        val sa = script(songAll)
        val sb = script(hitArtist)
        if (sa != sb && sa != Script.NONE && sb != Script.NONE) return true
        if (latinParts(songAll).intersect(latinParts(hitArtist)).isNotEmpty()) return true
        return false
    }

    enum class Verdict { SAME, OTHER_SONG, OTHER_VERSION }

    /** Result of comparing the playing song with what a source says it found. */
    data class Comparison(val verdict: Verdict, val songHasUnmatchedGuest: Boolean)

    /** The same-recording check of 16.3. [hitArtist] may be null when the source does not say. */
    fun compare(song: SongQuery, hitTitle: String, hitArtist: String?): Comparison {
        val songScript = script(bracketless(song.title))
        val hitScript = script(bracketless(hitTitle))
        if (songScript == hitScript || songScript == Script.NONE || hitScript == Script.NONE) {
            val a = readings(song.title)
            val b = readings(hitTitle)
            if (a.isNotEmpty() && b.isNotEmpty() && a.intersect(b).isEmpty()) return Comparison(Verdict.OTHER_SONG, false)
        }
        if (versions(song.title) != versions(hitTitle)) return Comparison(Verdict.OTHER_VERSION, false)
        if (hitArtist != null && !artistsMatch(song.artists, hitArtist)) return Comparison(Verdict.OTHER_SONG, false)
        // guests: a hit naming a guest the song does not have is another recording
        val songText = normalize(song.artists.joinToString(" ") + " " + song.title)
        val sameArtistScript = hitArtist != null && script(hitArtist) == script(song.artists.joinToString(" "))
        val hitArtistGuests = if (sameArtistScript) splitNames(hitArtist.orEmpty()).map(::normalize).filter { it.isNotEmpty() }.drop(1) else emptyList()
        val hitGuests = guests(hitTitle) + hitArtistGuests
        if (hitGuests.any { g -> g.length >= 2 && !songText.contains(g) }) return Comparison(Verdict.OTHER_VERSION, false)
        val songGuests = guests(song.title) + song.artists.drop(1).map(::normalize)
        val hitText = normalize(hitTitle + " " + hitArtist.orEmpty())
        val unmatched = hitArtist != null && songGuests.any { g -> g.length >= 2 && !hitText.contains(g) }
        return Comparison(Verdict.SAME, unmatched)
    }
}
