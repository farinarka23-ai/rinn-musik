package com.auvalys.music.feature.lyrics.romanize

import android.content.Context
import android.os.Build
import android.util.Log
import com.auvalys.music.R
import com.auvalys.music.core.feature.SettingsGroup
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.music.core.settings.Prefs
import com.auvalys.music.feature.lyrics.LyricsIcons
import com.auvalys.music.feature.lyrics.LyricsPrefs
import com.auvalys.music.feature.lyrics.RomanLang
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lyrics romanization (16.14). Every method is pure text work; nothing goes over the network. */
object Romanizer {
    private const val TAG = "AuvalysRoman"

    /**
     * Romanized form of each line, or null where a line is not romanized (language off or not detected). By default
     * the language is detected once for the whole song; with "Detect language line-by-line" per line. Runs off the
     * main thread; never throws.
     */
    suspend fun romanize(context: Context, prefs: Prefs, lines: List<String>): List<String?> =
        withContext(Dispatchers.Default) {
            try {
                val enabled = prefs.now(LyricsPrefs.RomanLanguages).mapNotNull { k -> RomanLang.entries.firstOrNull { it.key == k } }.toSet()
                if (enabled.isEmpty()) return@withContext lines.map { null }
                val perLine = prefs.now(LyricsPrefs.RomanPerLine)
                val songLang = if (perLine) null else detect(lines.joinToString("\n"))
                lines.map { line ->
                    if (line.isBlank()) return@map null
                    val lang = if (perLine) detect(line) else songLang
                    if (lang == null || lang !in enabled) return@map null
                    val r = runCatching { romanizeLine(line, lang) }.getOrNull()
                    r?.takeIf { it.isNotBlank() && it != line }
                }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "romanization failed", e)
                lines.map { null }
            }
        }

    // ---- detection (16.14 order) -------------------------------------------------------------------------------------

    private fun isKana(c: Char) = c in '぀'..'ヿ' || c in 'ㇰ'..'ㇿ'

    private fun isHan(c: Char) = c in '一'..'鿿' || c in '㐀'..'䶿' || c in '豈'..'﫿'

    private fun isHangul(c: Char) = c in '가'..'힣' || c in 'ᄀ'..'ᇿ' || c in '㄰'..'㆏'

    private fun isDevanagari(c: Char) = c in 'ऀ'..'ॿ'

    private fun isGurmukhi(c: Char) = c in '਀'..'੿'

    private fun isCyrillic(c: Char) = c in 'Ѐ'..'ӿ'

    fun detect(text: String): RomanLang? {
        var kana = 0
        var han = 0
        var hangul = 0
        var deva = 0
        var guru = 0
        val cyr = HashSet<Char>()
        var cyrCount = 0
        for (c in text) {
            when {
                isKana(c) -> kana++
                isHan(c) -> han++
                isHangul(c) -> hangul++
                isDevanagari(c) -> deva++
                isGurmukhi(c) -> guru++
                isCyrillic(c) && c.isLetter() -> {
                    cyr += c.lowercaseChar()
                    cyrCount++
                }
            }
        }
        val cjk = kana + han
        // Chinese = CJK with kana under 10 % of the characters; Japanese = kana or CJK otherwise
        if (cjk > 0) {
            val chinese = han > 0 && kana < (cjk * 0.1f)
            if (!chinese) return RomanLang.JAPANESE
        }
        if (hangul > 0) return RomanLang.KOREAN
        if (cjk > 0) return RomanLang.CHINESE
        if (deva > 0) return RomanLang.HINDI
        if (guru > 0) return RomanLang.PUNJABI
        if (cyrCount > 0) {
            // a single "е" alone (a Latin look-alike) is not romanized
            if (cyrCount == 1 && cyr.single() == 'е') return null
            for (lang in Cyrillic.order) if (cyr.all { it in Cyrillic.alphabet.getValue(lang) }) return lang
            return RomanLang.RUSSIAN
        }
        return null
    }

    fun romanizeLine(line: String, lang: RomanLang): String? =
        when (lang) {
            RomanLang.JAPANESE -> Japanese.romanize(line)
            RomanLang.KOREAN -> Korean.romanize(line)
            RomanLang.CHINESE -> Chinese.romanize(line)
            RomanLang.HINDI -> Indic.devanagari(line)
            RomanLang.PUNJABI -> Indic.gurmukhi(line)
            else -> Cyrillic.romanize(line, lang)
        }

    const val PAGE_ID = "lyrics_romanization"

    /** The "Romanisasi lirik" settings page (opened from the lyrics settings). */
    fun settingsPage(): SettingsPage =
        SettingsPage(
            id = PAGE_ID,
            group = SettingsGroup.LYRICS,
            title = R.string.lyrics_roman_title,
            icon = LyricsIcons.Roman,
            order = 30,
            entries =
                com.auvalys.music.core.feature.settingsEntries {
                    group(R.string.lyrics_roman_options) {
                        row(R.string.lyrics_roman_as_main)
                        row(R.string.lyrics_roman_per_line)
                    }
                    group(R.string.lyrics_roman_languages) { row(R.string.lyrics_roman_all) }
                },
        ) { scope -> RomanizationSettings(scope) }
}

/** Chinese: toneless lower-case pinyin, a space after each character, none before punctuation (Android 10+). */
internal object Chinese {
    private val translit: android.icu.text.Transliterator? by lazy {
        if (Build.VERSION.SDK_INT < 29) null else runCatching { android.icu.text.Transliterator.getInstance("Han-Latin; Latin-ASCII; Lower") }.getOrNull()
    }

    fun romanize(line: String): String? {
        val t = translit ?: return null
        val sb = StringBuilder()
        for (ch in line) {
            if (ch in '一'..'鿿' || ch in '㐀'..'䶿') {
                val p = t.transliterate(ch.toString()).trim()
                if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
                sb.append(p).append(' ')
            } else if (ch.isWhitespace()) {
                if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
            } else if (ch.isLetterOrDigit()) {
                sb.append(ch)
            } else {
                // punctuation sits right after the syllable
                if (sb.isNotEmpty() && sb.last() == ' ') sb.setLength(sb.length - 1)
                sb.append(asciiPunct(ch)).append(' ')
            }
        }
        return sb.toString().replace("  ", " ").trim()
    }

    private fun asciiPunct(c: Char): Char =
        when (c) {
            '，', '、' -> ','
            '。' -> '.'
            '！' -> '!'
            '？' -> '?'
            '：' -> ':'
            '；' -> ';'
            '（' -> '('
            '）' -> ')'
            '「', '」', '『', '』' -> '"'
            else -> c
        }
}
