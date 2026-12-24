package com.auvalys.music.feature.temu

import java.util.concurrent.ConcurrentHashMap

/**
 * What the invite links of Titik Temu (`<server>/t/<CODE>`) and Dengar Bersama (`<server>/r/<CODE>`) share: the forms a
 * link starts with and the pattern that finds one inside shared text. The server's address and the `/t/`, `/r/` routes
 * are sealed strings (docs/spec/SEAL.md), so none of this is a constant: callers pass what the vault gave, and with
 * null (a closed vault) only the app link (`auvalys://temu/`, `auvalys://room/`) counts. Pure.
 */
internal object InviteLinks {
    private val patterns = ConcurrentHashMap<String, Regex>()

    /** The forms a link can start with: the server's link, its `http://` and bare forms, then the app link. */
    fun prefixes(serverPrefix: String?, appPrefix: String): List<String> {
        if (serverPrefix == null) return listOf(appPrefix)
        val bare = serverPrefix.substringAfter("://")
        return listOf(serverPrefix, "http://$bare", bare, appPrefix)
    }

    /** Finds `[https://]<host><route><CODE>` and `<appPrefix><CODE>` in text; without [host] or [route] only the second. */
    fun regex(host: String?, route: String?, appPrefix: String): Regex {
        val app = Regex.escape(appPrefix) + "[A-Za-z0-9-]+"
        val pattern = if (host == null || route == null) app else "(?:https?://)?" + Regex.escape(host + route) + "[A-Za-z0-9-]+|" + app
        return patterns.getOrPut(pattern) { Regex(pattern, RegexOption.IGNORE_CASE) }
    }
}
