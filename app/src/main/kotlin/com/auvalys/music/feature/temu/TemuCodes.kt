package com.auvalys.music.feature.temu

import com.auvalys.music.core.seal.Sealed
import java.util.Locale

/**
 * Invite codes and links (TITIK-TEMU.md sections 3 and 6): 8 characters from [ALPHABET], matched without case, spaces
 * and dashes ignored; the link `<server>/t/<CODE>` (also in the QR) and the app link `auvalys://temu/<CODE>`. The
 * server's address and the `/t/` part are sealed strings (docs/spec/SEAL.md): when they cannot be opened (a copy of the
 * app that is not recognised) only the app link is read and written. Pure, so it is tested on the JVM.
 */
object TemuCodes {
    const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    const val LENGTH = 8
    private const val APP_PREFIX = "auvalys://temu/"

    /** The forms an invite link can start with, the app link last. */
    internal fun prefixes(): List<String> = InviteLinks.prefixes(Sealed.temuLinkPrefix(), APP_PREFIX)

    /** Finds the invite links in text: the server's (`[https://]<host><route><CODE>`) and the app link. */
    private fun linkInText(): Regex = InviteLinks.regex(Sealed.serverHost(), Sealed.temuRoute(), "auvalys://temu/")

    /** The code in [raw] as the server writes it ("k7p2-qx9m " -> "K7P2QX9M"); null when it is not 8 code characters. */
    fun normalize(raw: String?): String? {
        if (raw == null || raw.length > 64) return null
        val sb = StringBuilder(LENGTH)
        for (ch in raw) {
            if (ch.isWhitespace() || ch == '-' || ch == '‐' || ch == '‑' || ch == '–' || ch == '—') continue
            val up = ch.toString().uppercase(Locale.ROOT)
            if (up.length != 1 || up[0] !in ALPHABET) return null
            sb.append(up[0])
            if (sb.length > LENGTH) return null
        }
        return sb.toString().takeIf { it.length == LENGTH }
    }

    /** The invite link of [code]. */
    fun link(code: String): String = (Sealed.temuLinkPrefix() ?: APP_PREFIX) + code

    /** The code of an invite link (https or auvalys://temu), or null when [raw] is not one. */
    fun fromLink(raw: String?): String? {
        val text = raw?.trim() ?: return null
        if (text.length > 512) return null
        val prefix = prefixes().firstOrNull { text.regionMatches(0, it, 0, it.length, ignoreCase = true) } ?: return null
        val rest = text.substring(prefix.length)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' || it.isWhitespace() }
        return normalize(if (end >= 0) rest.substring(0, end) else rest)
    }

    /** A code typed, pasted or scanned: an invite link or the bare code. */
    fun parse(raw: String?): String? = fromLink(raw) ?: normalize(raw)

    /** The code of the first invite link inside shared text ("Gabung ke Titik Temu aku di Auvalys: https://..."). */
    fun findIn(text: String?): String? {
        if (text.isNullOrBlank() || text.length > 4096) return null
        return linkInText().findAll(text).firstNotNullOfOrNull { fromLink(it.value) }
    }

    /** The code as it is shown in big letters: "K7P2 QX9M". */
    fun pretty(code: String): String = if (code.length == LENGTH) code.substring(0, 4) + " " + code.substring(4) else code
}
