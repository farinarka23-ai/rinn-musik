package com.auvalys.engine.spotify

import java.net.URI

/** What a Spotify link points at. */
enum class SpotifyKind(val path: String) {
    PLAYLIST("playlist"),
    ALBUM("album"),
}

/** A Spotify playlist or album: its kind and 22-character id. */
data class SpotifyRef(val kind: SpotifyKind, val id: String) {
    val uri: String get() = "spotify:${kind.path}:$id"
    val webUrl: String get() = "https://open.spotify.com/${kind.path}/$id"
}

/*
 * Every regular expression here also runs on Android, whose engine is ICU: literal braces are escaped and no Unicode
 * script classes are used.
 */
private val LINK = Regex("""(https?://[^\s<>"']+|spotify:[A-Za-z]+(:[A-Za-z0-9._-]+)+)""", RegexOption.IGNORE_CASE)
private val ID22 = Regex("^[A-Za-z0-9]{22}$")
private val IN_PAGE = Regex("""open\.spotify\.com/(?:[a-z-]+/)*?(playlist|album)/([A-Za-z0-9]{22})""")

/**
 * The first http(s) link or spotify: URI in [text] (people paste whole share texts), with trailing punctuation
 * (. , ) " ') removed.
 */
fun firstLinkIn(text: String): String? {
    val m = LINK.find(text) ?: return null
    return m.value.trimEnd('.', ',', ')', '"', '\'').takeIf { it.isNotEmpty() }
}

object SpotifyLinks {
    /**
     * A playlist or album link of open.spotify.com / play.spotify.com (extra parts such as a locale segment are
     * allowed), or a spotify:playlist:/spotify:album: URI. Short links ([isShortLink]) need resolving first.
     */
    fun parse(link: String): SpotifyRef? {
        val s = link.trim()
        if (s.startsWith("spotify:", ignoreCase = true)) {
            val parts = s.split(':')
            for (i in 1 until parts.size - 1) {
                val kind = kindOf(parts[i]) ?: continue
                val id = parts[i + 1].substringBefore('?')
                if (ID22.matches(id)) return SpotifyRef(kind, id)
            }
            return null
        }
        val uri = runCatching { URI(s) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
        if (uri.rawUserInfo != null) return null
        val host = uri.host?.lowercase() ?: return null
        if (host != "open.spotify.com" && host != "play.spotify.com") return null
        val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        for (i in 0 until segments.size - 1) {
            val kind = kindOf(segments[i]) ?: continue
            if (ID22.matches(segments[i + 1])) return SpotifyRef(kind, segments[i + 1])
        }
        return null
    }

    /** spotify.link, spoti.fi and branch.io (*.app.link) short links, resolved by following them. */
    fun isShortLink(link: String): Boolean {
        val uri = runCatching { URI(link.trim()) }.getOrNull() ?: return false
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.rawUserInfo != null) return false
        val host = uri.host?.lowercase() ?: return false
        return host == "spotify.link" || host == "spoti.fi" || host.endsWith(".app.link")
    }

    /** The first open.spotify.com playlist or album link written in a page (short-link landing pages carry one). */
    fun findInPage(html: String): SpotifyRef? {
        val m = IN_PAGE.find(html) ?: return null
        return SpotifyRef(kindOf(m.groupValues[1]) ?: return null, m.groupValues[2])
    }

    private fun kindOf(s: String): SpotifyKind? =
        when (s.lowercase()) {
            "playlist" -> SpotifyKind.PLAYLIST
            "album" -> SpotifyKind.ALBUM
            else -> null
        }
}
