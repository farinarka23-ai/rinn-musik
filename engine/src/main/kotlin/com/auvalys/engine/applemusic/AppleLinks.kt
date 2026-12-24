package com.auvalys.engine.applemusic

import java.net.URI

enum class AppleKind(val path: String) {
    PLAYLIST("playlist"),
    ALBUM("album"),
}

/** An Apple Music playlist (pl....) or album (digits) in a storefront ("us", "id", ...). */
data class AppleRef(val kind: AppleKind, val id: String, val storefront: String = "us") {
    /** The public page (no sign-in needed). */
    val pageUrl: String get() = "https://music.apple.com/$storefront/${kind.path}/$id"
}

object AppleLinks {
    private val HOSTS = setOf("music.apple.com", "embed.music.apple.com", "geo.music.apple.com")
    private val PLAYLIST_ID = Regex("^pl\\.[A-Za-z0-9._-]+$")
    private val ALBUM_ID = Regex("^[0-9]+$")
    private val STOREFRONT = Regex("^[A-Za-z]{2}$")

    /**
     * music.apple.com, embed.music.apple.com or geo.music.apple.com with /<storefront>/playlist/[name/]pl.<id> or
     * /<storefront>/album/[name/]<digits>; the storefront defaults to "us"; links with user info are refused.
     */
    fun parse(link: String): AppleRef? {
        val uri = runCatching { URI(link.trim()) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
        if (uri.rawUserInfo != null) return null
        val host = uri.host?.lowercase() ?: return null
        if (host !in HOSTS) return null
        val segs = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }.toMutableList()
        var storefront = "us"
        if (segs.isNotEmpty() && STOREFRONT.matches(segs[0])) storefront = segs.removeAt(0).lowercase()
        val kindIndex = segs.indexOfFirst { it.equals("playlist", true) || it.equals("album", true) }
        if (kindIndex < 0) return null
        val kind = if (segs[kindIndex].equals("playlist", true)) AppleKind.PLAYLIST else AppleKind.ALBUM
        val rest = segs.subList(kindIndex + 1, segs.size)
        val id =
            when (kind) {
                AppleKind.PLAYLIST -> rest.lastOrNull { PLAYLIST_ID.matches(it) }
                AppleKind.ALBUM -> rest.lastOrNull { ALBUM_ID.matches(it) }
            } ?: return null
        return AppleRef(kind, id, storefront)
    }
}
