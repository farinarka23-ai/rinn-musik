package com.auvalys.engine.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Which address a music upload may be sent to (security audit SEC-18). YouTube answers the first request of an upload with
 * the address of the second one in a header (`X-Goog-Upload-URL`); the second request carries the account's cookie and
 * `SAPISIDHASH`, so it only goes to a Google address over https. Anything else (a broken or forged answer) is refused.
 */
object UploadUrls {
    private val GOOGLE = listOf("youtube.com", "googleapis.com", "google.com")

    /** [raw] as a clean https address when it names a host of YouTube or Google (the host itself or any subdomain), else null. */
    fun trusted(raw: String?): String? {
        val url = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 4096 }?.toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" || url.port != 443) return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        val host = url.host.lowercase()
        if (GOOGLE.none { host == it || host.endsWith(".$it") }) return null
        return url.toString()
    }
}
