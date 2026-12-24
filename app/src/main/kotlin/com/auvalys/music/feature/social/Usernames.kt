package com.auvalys.music.feature.social

import java.text.Normalizer
import java.util.Locale

/**
 * Usernames (DENGAR-BERSAMA.md section 1): 3 to 20 characters of `a-z 0-9 _ .`, starting with a letter or a digit, no
 * `..`, not ending with `.`, stored and compared in lower case, unique; some names are reserved. Pure, tested.
 */
object Usernames {
    const val MIN = 3
    const val MAX = 20

    val RESERVED =
        setOf(
            "admin", "administrator", "auvalys", "auralys", "zaneva", "dapz", "dapzdev", "support", "help", "moderator",
            "mod", "official", "system", "server", "root", "null", "undefined", "everyone", "here", "staff", "team",
        )

    /** Why a username cannot be used (checked on the phone before the server is asked). */
    enum class Problem { SHORT, LONG, CHARS, START, DOTS, END, RESERVED }

    /** What the user typed as the username: without the "@" and spaces around it, in lower case. */
    fun normalize(raw: String?): String = raw.orEmpty().trim().removePrefix("@").trim().lowercase(Locale.ROOT)

    /** The first rule [name] breaks, or null when it is a valid username ([name] as [normalize] gives it). */
    fun problem(name: String): Problem? {
        if (name.length < MIN) return Problem.SHORT
        if (name.length > MAX) return Problem.LONG
        if (name.any { !(it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '.') }) return Problem.CHARS
        if (!(name[0] in 'a'..'z' || name[0] in '0'..'9')) return Problem.START
        if (name.contains("..")) return Problem.DOTS
        if (name.endsWith('.')) return Problem.END
        if (name in RESERVED || name.startsWith("auvalys")) return Problem.RESERVED
        return null
    }

    /** Only the characters a username may hold, as the user types ("Rizal P" -> "rizalp"; at most [MAX]). */
    fun typed(raw: String): String = normalize(raw).filter { it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '.' }.take(MAX)

    /** A first proposal from a display name: "Rizal Dapz" -> "rizal.dapz", an accented name loses its marks; may still be too short or reserved. */
    fun suggest(displayName: String?): String {
        val plain = Normalizer.normalize(displayName.orEmpty().trim(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)
        val sb = StringBuilder()
        for (ch in plain) {
            when {
                ch in 'a'..'z' || ch in '0'..'9' || ch == '_' -> sb.append(ch)
                ch == '.' || ch == '-' || ch.isWhitespace() -> if (sb.isNotEmpty() && sb.last() != '.') sb.append('.')
            }
        }
        return sb.toString().trimStart('.', '_').take(MAX).trimEnd('.')
    }

    /**
     * [raw] cleaned to the rules (SATU-AKUN.md 3.1): lower case, accents folded ("José" -> "jose"), every character
     * outside `a-z 0-9 _ .` dropped, ".." made one ".", dots (and a leading "_") taken off both ends, at most [MAX]. The
     * result may still be too short or reserved.
     */
    fun clean(raw: String?): String {
        val plain = Normalizer.normalize(raw.orEmpty(), Normalizer.Form.NFD).replace(MARKS, "").lowercase(Locale.ROOT)
        val sb = StringBuilder()
        for (ch in plain) {
            if (!(ch in 'a'..'z' || ch in '0'..'9' || ch == '_' || ch == '.')) continue
            if (ch == '.' && sb.isNotEmpty() && sb.last() == '.') continue
            sb.append(ch)
        }
        return trimEnds(trimEnds(sb.toString()).take(MAX))
    }

    private val MARKS = Regex("\\p{M}+")

    private fun trimEnds(s: String): String = s.trimStart('.', '_').trimEnd('.')

    /**
     * The username the field starts with after a Google sign-in: the e-mail's local part cleaned ([clean]); shorter
     * than [MIN] (or reserved) -> the Google name the same way; still nothing usable -> the e-mail's form when it has
     * [MIN] characters (the check then says why it cannot be used), else empty.
     */
    fun seed(email: String?, googleName: String?): String {
        val fromMail = clean(email?.substringBefore('@'))
        val fromName = clean(googleName)
        val usable = listOf(fromMail, fromName).firstOrNull { it.length >= MIN && problem(it) == null }
        return usable ?: listOf(fromMail, fromName).firstOrNull { it.length >= MIN }.orEmpty()
    }
}
