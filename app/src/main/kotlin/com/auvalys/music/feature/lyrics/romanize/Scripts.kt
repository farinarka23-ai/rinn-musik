package com.auvalys.music.feature.lyrics.romanize

import android.util.Log
import com.auvalys.music.feature.lyrics.RomanLang

/**
 * Japanese: a dictionary-based morphological analysis (Kuromoji with IPADIC, Apache-2.0) gives katakana readings,
 * which become romaji (words separated by spaces; small tsu doubles the next consonant; the long mark is dropped).
 * The dictionary is loaded only when Japanese lyrics are romanized; without it, kana are still romanized.
 */
internal object Japanese {
    @Volatile private var tokenizer: com.atilika.kuromoji.ipadic.Tokenizer? = null
    @Volatile private var failed = false

    private fun tokenizer(): com.atilika.kuromoji.ipadic.Tokenizer? {
        if (failed) return null
        tokenizer?.let { return it }
        return synchronized(this) {
            tokenizer ?: try {
                com.atilika.kuromoji.ipadic.Tokenizer().also { tokenizer = it }
            } catch (e: Throwable) {
                // also an OutOfMemoryError on small phones: stay with kana only
                Log.w("AuvalysRoman", "Japanese dictionary not available", e)
                failed = true
                null
            }
        }
    }

    fun romanize(line: String): String {
        val t = tokenizer() ?: return kanaLine(line)
        val out = StringBuilder()
        for (token in t.tokenize(line)) {
            val surface = token.surface
            if (surface.isBlank()) continue
            val reading = token.reading?.takeIf { it != "*" }
            val particle = token.partOfSpeechLevel1 == "助詞"
            val roman =
                when {
                    particle && surface == "は" -> "wa"
                    particle && surface == "へ" -> "e"
                    particle && surface == "を" -> "o"
                    reading != null -> kana(reading)
                    else -> kana(surface)
                }
            if (roman.isEmpty()) continue
            val punct = roman.all { !it.isLetterOrDigit() }
            if (out.isNotEmpty() && !punct) out.append(' ')
            out.append(roman)
        }
        return out.toString().trim()
    }

    private fun kanaLine(line: String): String = kana(line).trim()

    private val MAP: Map<Char, String> =
        run {
            val s =
                "アa イi ウu エe オo カka キki クku ケke コko ガga ギgi グgu ゲge ゴgo サsa シshi スsu セse ソso ザza ジji ズzu ゼze ゾzo " +
                    "タta チchi ツtsu テte トto ダda ヂji ヅzu デde ドdo ナna ニni ヌnu ネne ノno ハha ヒhi フfu ヘhe ホho バba ビbi ブbu ベbe ボbo " +
                    "パpa ピpi プpu ペpe ポpo マma ミmi ムmu メme モmo ヤya ユyu ヨyo ラra リri ルru レre ロro ワwa ヰwi ヱwe ヲo ンn ヴvu " +
                    "ァa ィi ゥu ェe ォo ャya ュyu ョyo ヮwa ヵka ヶke"
            s.split(' ').associate { it[0] to it.substring(1) }
        }

    private val PUNCT = mapOf('、' to ",", '。' to ".", '！' to "!", '？' to "?", '「' to "\"", '」' to "\"", '『' to "\"", '』' to "\"", '・' to " ", '～' to "~", '　' to " ")

    /** Katakana or hiragana to romaji. */
    fun kana(text: String): String {
        val k = StringBuilder(text.length)
        for (c in text) k.append(if (c in 'ぁ'..'ゖ') (c + 0x60) else c)
        val s = k.toString()
        val out = StringBuilder()
        var i = 0
        var doubleNext = false
        while (i < s.length) {
            val c = s[i]
            when {
                c == 'ッ' -> doubleNext = true
                c == 'ー' -> {}
                c in PUNCT -> out.append(PUNCT.getValue(c))
                MAP.containsKey(c) -> {
                    var r = MAP.getValue(c)
                    val next = s.getOrNull(i + 1)
                    if (next == 'ャ' || next == 'ュ' || next == 'ョ') {
                        val small = MAP.getValue(next)
                        r =
                            when {
                                r == "shi" || r == "chi" || r == "ji" -> r.dropLast(1) + small.drop(1)
                                r.endsWith("i") -> r.dropLast(1) + small
                                else -> r + small
                            }
                        i++
                    } else if (next != null && next in "ァィゥェォ" && c !in "ァィゥェォャュョ") {
                        val v = MAP.getValue(next)
                        r =
                            when (c) {
                                'ウ' -> "w$v"
                                'ヴ' -> "v$v"
                                'テ', 'デ', 'ト', 'ド' -> r.dropLast(1) + v
                                else -> r.dropLast(1) + v
                            }
                        i++
                    }
                    if (doubleNext) {
                        out.append(if (r.startsWith("ch")) "t" else r.take(1))
                        doubleNext = false
                    }
                    out.append(r)
                }
                else -> {
                    doubleNext = false
                    out.append(c)
                }
            }
            i++
        }
        return out.toString()
    }
}

/** Korean: syllables split into jamo, with the usual sound changes between syllables (Revised Romanization). */
internal object Korean {
    private val INITIAL = arrayOf("g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h")
    private val VOWEL = arrayOf("a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i")
    private val FINAL = arrayOf("", "k", "k", "k", "n", "n", "n", "t", "l", "k", "m", "l", "l", "l", "p", "l", "m", "p", "p", "t", "t", "ng", "t", "t", "k", "t", "p", "t")

    /** Before a silent ㅇ a simple final moves into the next syllable with this sound. */
    private val CARRY = arrayOf("", "g", "kk", "", "n", "", "n", "d", "r", "", "", "", "", "", "", "r", "m", "b", "", "s", "ss", "", "j", "ch", "k", "t", "p", "")

    /** Double finals before a silent ㅇ: the first part stays, the second moves on. */
    private val SPLIT = mapOf(3 to ("k" to "s"), 5 to ("n" to "j"), 9 to ("l" to "g"), 10 to ("l" to "m"), 11 to ("l" to "b"), 12 to ("l" to "s"), 13 to ("l" to "t"), 14 to ("l" to "p"), 18 to ("p" to "s"))

    private fun isSyllable(c: Char?) = c != null && c in '가'..'힣'

    fun romanize(line: String): String {
        val sb = StringBuilder()
        var carried: String? = null
        for (i in line.indices) {
            val c = line[i]
            if (!isSyllable(c)) {
                carried = null
                sb.append(c)
                continue
            }
            val code = c - '가'
            val ini = code / 588
            val vow = (code % 588) / 28
            val fin = code % 28
            val initial = carried ?: INITIAL[ini]
            carried = null
            var finalText = FINAL[fin]
            val next = line.getOrNull(i + 1)
            if (fin != 0 && isSyllable(next)) {
                val nextIni = (next!! - '가') / 588
                when {
                    // liaison: the final moves into a following syllable that starts silent
                    nextIni == 11 && fin != 21 -> {
                        val split = SPLIT[fin]
                        if (split != null) {
                            finalText = split.first
                            carried = split.second
                        } else {
                            finalText = ""
                            carried = CARRY[fin]
                        }
                    }
                    // a final ㅎ makes the next consonant aspirated
                    fin == 27 && (nextIni == 0 || nextIni == 3 || nextIni == 12) -> {
                        finalText = ""
                        carried = if (nextIni == 0) "k" else if (nextIni == 3) "t" else "ch"
                    }
                    // nasalisation: k, t, p before n or m
                    (nextIni == 2 || nextIni == 6) && finalText in setOf("k", "t", "p") -> finalText = if (finalText == "k") "ng" else if (finalText == "t") "n" else "m"
                    // l + n and n + l become ll
                    nextIni == 2 && finalText == "l" -> carried = "l"
                    nextIni == 5 && finalText == "n" -> {
                        finalText = "l"
                        carried = "l"
                    }
                    nextIni == 5 && finalText == "l" -> carried = "l"
                    // ng, m, k, p before r: r reads n (and k, p become nasal)
                    nextIni == 5 && (finalText == "ng" || finalText == "m") -> carried = "n"
                    nextIni == 5 && finalText == "k" -> {
                        finalText = "ng"
                        carried = "n"
                    }
                    nextIni == 5 && finalText == "p" -> {
                        finalText = "m"
                        carried = "n"
                    }
                }
            }
            sb.append(initial).append(VOWEL[vow]).append(finalText)
        }
        return sb.toString()
    }
}

/** Hindi (Devanagari) and Punjabi (Gurmukhi) by character maps with the inherent vowel. */
internal object Indic {
    private class Script(
        val vowels: Map<Char, String>,
        val signs: Map<Char, String>,
        val consonants: Map<Char, String>,
        val virama: Char,
        val nukta: Char,
        val nuktaForms: Map<Char, String>,
        val nasal: Set<Char>,
        val visarga: Char,
        val addak: Char?,
    )

    private fun m(s: String): Map<Char, String> = s.split(' ').filter { it.isNotEmpty() }.associate { it[0] to it.substring(1) }

    private val DEVA =
        Script(
            vowels = m("अa आaa इi ईee उu ऊoo ऋri एe ऐai ओo औau ऑo"),
            signs = m("ाaa िi ीee ुu ूoo ृri ेe ैai ोo ौau ॅe ॉo"),
            consonants = m("कk खkh गg घgh ङng चch छchh जj झjh ञny टt ठth डd ढdh णn तt थth दd धdh नn पp फph बb भbh मm यy रr लl वv शsh षsh सs हh ळl"),
            virama = '्',
            nukta = '़',
            nuktaForms = m("कq खkh गgh जz डr ढrh फf"),
            nasal = setOf('ं', 'ँ'),
            visarga = 'ः',
            addak = null,
        )

    private val GURU =
        Script(
            vowels = m("ਅa ਆaa ਇi ਈee ਉu ਊoo ਏe ਐai ਓo ਔau"),
            signs = m("ਾaa ਿi ੀee ੁu ੂoo ੇe ੈai ੋo ੌau"),
            consonants = m("ਕk ਖkh ਗg ਘgh ਙng ਚch ਛchh ਜj ਝjh ਞny ਟt ਠth ਡd ਢdh ਣn ਤt ਥth ਦd ਧdh ਨn ਪp ਫph ਬb ਭbh ਮm ਯy ਰr ਲl ਵv ੜr ਸs ਹh ਸ਼sh ਖ਼kh ਗ਼gh ਜ਼z ਫ਼f ਲ਼l"),
            virama = '੍',
            nukta = '਼',
            nuktaForms = m("ਸsh ਖkh ਗgh ਜz ਫf ਲl"),
            nasal = setOf('ੰ', 'ਂ'),
            visarga = 'ਃ',
            addak = 'ੱ',
        )

    fun devanagari(line: String): String = run(line, DEVA)

    fun gurmukhi(line: String): String = run(line, GURU)

    private fun run(line: String, s: Script): String {
        val out = StringBuilder()
        var i = 0
        var doubleNext = false
        while (i < line.length) {
            val c = line[i]
            val cons = s.consonants[c]
            when {
                cons != null -> {
                    var r = cons
                    var j = i + 1
                    if (line.getOrNull(j) == s.nukta) {
                        r = s.nuktaForms[c] ?: r
                        j++
                    }
                    if (doubleNext) {
                        out.append(r.take(1))
                        doubleNext = false
                    }
                    out.append(r)
                    val next = line.getOrNull(j)
                    when {
                        next == s.virama -> j++
                        next != null && s.signs.containsKey(next) -> {
                            out.append(s.signs.getValue(next))
                            j++
                        }
                        else -> {
                            // the inherent vowel, dropped at the end of a word
                            val endOfWord = next == null || !(s.consonants.containsKey(next) || s.vowels.containsKey(next) || next in s.nasal)
                            if (!endOfWord || out.length <= r.length) out.append('a')
                        }
                    }
                    i = j
                    continue
                }
                s.vowels.containsKey(c) -> out.append(s.vowels.getValue(c))
                s.signs.containsKey(c) -> out.append(s.signs.getValue(c))
                c in s.nasal -> out.append('n')
                c == s.visarga -> out.append('h')
                c == s.addak -> doubleNext = true
                c == s.virama || c == s.nukta -> {}
                c == '।' -> out.append('.')
                else -> out.append(c)
            }
            i++
        }
        return out.toString()
    }
}

/** Cyrillic languages: each with its own letter map (16.14). */
internal object Cyrillic {
    val order = listOf(RomanLang.UKRAINIAN, RomanLang.RUSSIAN, RomanLang.SERBIAN, RomanLang.BULGARIAN, RomanLang.BELARUSIAN, RomanLang.KYRGYZ, RomanLang.MACEDONIAN)

    val alphabet: Map<RomanLang, Set<Char>> =
        mapOf(
            RomanLang.UKRAINIAN to "абвгґдеєжзиіїйклмнопрстуфхцчшщьюя".toSet(),
            RomanLang.RUSSIAN to "абвгдеёжзийклмнопрстуфхцчшщъыьэюя".toSet(),
            RomanLang.SERBIAN to "абвгдђежзијклљмнњопрстћуфхцчџш".toSet(),
            RomanLang.BULGARIAN to "абвгдежзийклмнопрстуфхцчшщъьюя".toSet(),
            RomanLang.BELARUSIAN to "абвгдеёжзійклмнопрстуўфхцчшыьэюя".toSet(),
            RomanLang.KYRGYZ to "абвгдеёжзийклмнңоөпрстуүфхцчшщъыьэюя".toSet(),
            RomanLang.MACEDONIAN to "абвгдѓежзѕијклљмнњопрстќуфхцчџш".toSet(),
        )

    private fun m(s: String): Map<Char, String> = s.split(' ').filter { it.isNotEmpty() }.associate { it[0] to it.substring(1).replace("_", "") }

    private val RU = m("аa бb вv гg дd еe ёyo жzh зz иi йy кk лl мm нn оo пp рr сs тt уu фf хkh цts чch шsh щshch ъ_ ыy ь_ эe юyu яya")
    private val UK = m("аa бb вv гh ґg дd еe єie жzh зz иy іi їi йi кk лl мm нn оo пp рr сs тt уu фf хkh цts чch шsh щshch ь_ юiu яia")
    private val SR = m("аa бb вv гg дd ђđ еe жž зz иi јj кk лl љlj мm нn њnj оo пp рr сs тt ћć уu фf хh цc чč џdž шš")
    private val BG = m("аa бb вv гg дd еe жzh зz иi йy кk лl мm нn оo пp рr сs тt уu фf хh цts чch шsh щsht ъa ьy юyu яya")
    private val BE = m("аa бb вv гh дd еie ёio жzh зz іi йy кk лl мm нn оo пp рr сs тt уu ўw фf хkh цts чch шsh ыy ь_ эe юiu яia")
    private val KY = m("аa бb вv гg дd еe ёyo жj зz иi йy кk лl мm нn ңng оo өö пp рr сs тt уu үü фf хkh цts чch шsh щshch ъ_ ыy ь_ эe юyu яya")
    private val MK = m("аa бb вv гg дd ѓgj еe жzh зz ѕdz иi јj кk лl љlj мm нn њnj оo пp рr сs тt ќkj уu фf хh цc чch џdzh шsh")

    private const val VOWELS = "аеёиіїоуыэюяєөү"

    fun romanize(line: String, lang: RomanLang): String {
        val map =
            when (lang) {
                RomanLang.UKRAINIAN -> UK
                RomanLang.SERBIAN -> SR
                RomanLang.BULGARIAN -> BG
                RomanLang.BELARUSIAN -> BE
                RomanLang.KYRGYZ -> KY
                RomanLang.MACEDONIAN -> MK
                else -> RU
            }
        val text = if (lang == RomanLang.RUSSIAN) genitive(line) else line
        val out = StringBuilder()
        for ((i, raw) in text.withIndex()) {
            val c = raw.lowercaseChar()
            var r = map[c]
            if (r == null) {
                out.append(raw)
                continue
            }
            val prev = text.getOrNull(i - 1)?.lowercaseChar()
            val wordStart = prev == null || !prev.isLetter()
            val afterVowelOrSign = prev != null && (prev in VOWELS || prev == 'ь' || prev == 'ъ' || prev == '\'' || prev == 'ʼ')
            when (lang) {
                RomanLang.RUSSIAN, RomanLang.KYRGYZ -> if (c == 'е' && (wordStart || afterVowelOrSign)) r = "ye"
                RomanLang.UKRAINIAN ->
                    when (c) {
                        'є' -> if (wordStart || afterVowelOrSign) r = "ye"
                        'ї' -> if (wordStart || afterVowelOrSign) r = "yi"
                        'й' -> if (wordStart) r = "y"
                        'ю' -> if (wordStart || afterVowelOrSign) r = "yu"
                        'я' -> if (wordStart || afterVowelOrSign) r = "ya"
                    }
                RomanLang.BELARUSIAN ->
                    when (c) {
                        'е' -> if (wordStart || afterVowelOrSign) r = "ye"
                        'ё' -> if (wordStart || afterVowelOrSign) r = "yo"
                        'ю' -> if (wordStart || afterVowelOrSign) r = "yu"
                        'я' -> if (wordStart || afterVowelOrSign) r = "ya"
                    }
                else -> {}
            }
            if (raw.isUpperCase() && r.isNotEmpty()) {
                val nextUpper = text.getOrNull(i + 1)?.isUpperCase() == true
                r = if (nextUpper) r.uppercase() else r.replaceFirstChar { it.uppercaseChar() }
            }
            out.append(r)
        }
        return out.toString()
    }

    /** Russian "-ого" / "-его" at the end of a word read "-ovo" / "-evo". */
    private fun genitive(line: String): String {
        val sb = StringBuilder(line)
        var i = 0
        while (i + 2 < sb.length) {
            val a = sb[i].lowercaseChar()
            if ((a == 'о' || a == 'е') && sb[i + 1].lowercaseChar() == 'г' && sb[i + 2].lowercaseChar() == 'о') {
                val end = i + 3 >= sb.length || !sb[i + 3].isLetter()
                if (end && i > 0 && sb[i - 1].isLetter()) sb.setCharAt(i + 1, if (sb[i + 1].isUpperCase()) 'В' else 'в')
            }
            i++
        }
        return sb.toString()
    }
}
