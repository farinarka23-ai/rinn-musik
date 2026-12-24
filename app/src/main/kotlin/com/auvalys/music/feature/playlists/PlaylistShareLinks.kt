package com.auvalys.music.feature.playlists

import com.auvalys.music.core.seal.Sealed
import com.auvalys.music.feature.temu.TemuCodes
import com.auvalys.music.ui.nav.Route
import java.util.concurrent.ConcurrentHashMap

/**
 * Links of shared playlists (contract b56 3.3): `<server>/p/<CODE>`, the code 8 characters of the invite alphabet
 * ([TemuCodes]), read without case, the `http://` and bare forms accepted, a trailing slash, a query or a fragment
 * ignored. The server's address and the `/p/` part are sealed strings (docs/spec/SEAL.md): with a closed vault no link
 * is read or written (a copy that is not recognised cannot reach the server anyway). Pure, tested.
 */
object PlaylistCodes {
    private val patterns = ConcurrentHashMap<String, Regex>()

    /** The forms a link can start with: the server's link, its `http://` form and its bare form. */
    private fun prefixes(): List<String> {
        val server = Sealed.playlistLinkPrefix() ?: return emptyList()
        val bare = server.substringAfter("://")
        return listOf(server, "http://$bare", bare)
    }

    /** The link of [code]; null when the vault is closed. */
    fun link(code: String): String? = Sealed.playlistLinkPrefix()?.let { it + code }

    /** The code of a shared playlist link, or null when [raw] is not one. */
    fun fromLink(raw: String?): String? {
        val text = raw?.trim() ?: return null
        if (text.length > 512) return null
        val prefix = prefixes().firstOrNull { text.regionMatches(0, it, 0, it.length, ignoreCase = true) } ?: return null
        val rest = text.substring(prefix.length)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' || it.isWhitespace() }
        return TemuCodes.normalize(if (end >= 0) rest.substring(0, end) else rest)
    }

    /** The code of the first shared playlist link inside shared text ("Dengar playlist Pagi di Auvalys: https://..."). */
    fun findIn(text: String?): String? {
        if (text.isNullOrBlank() || text.length > 4096) return null
        val host = Sealed.serverHost() ?: return null
        val route = Sealed.playlistRoute() ?: return null
        val pattern = "(?:https?://)?" + Regex.escape(host + route) + "[A-Za-z0-9-]+"
        val regex = patterns.getOrPut(pattern) { Regex(pattern, RegexOption.IGNORE_CASE) }
        return regex.findAll(text).firstNotNullOfOrNull { fromLink(it.value) }
    }
}

/**
 * Shared playlist links coming into the app (StartHost): `https://srv.auvalys.id/p/<CODE>` or text that holds one. The
 * page opens without Akun Auvalys.
 */
object PlaylistLinks {
    fun routeFor(uri: String?): Route? = PlaylistCodes.fromLink(uri)?.let { PlaylistScreens.sharedRoute(it) }

    fun routeForText(text: String?): Route? = PlaylistCodes.findIn(text)?.let { PlaylistScreens.sharedRoute(it) }
}
