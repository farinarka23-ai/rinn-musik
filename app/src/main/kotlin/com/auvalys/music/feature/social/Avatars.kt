package com.auvalys.music.feature.social

import com.auvalys.music.core.seal.Sealed

/**
 * Profile photo links of the app's server (DENGAR-BERSAMA-2.md 2.1): `<server>/v1/avatars/<id>.jpg?v=<n>`. Only links to
 * the app's own server are ever loaded, so a link that arrives inside a chat message or a profile can never make the
 * phone fetch a picture from somewhere else. The server's address is a sealed string (docs/spec/SEAL.md): when it cannot
 * be opened (a copy of the app that is not recognised) no link is a photo of ours and every one is null. Pure, tested.
 */
object Avatars {
    private const val PATH = "/v1/avatars/"
    private const val MAX = 300

    /** [raw] as a link the app may load: the server's https link (a bare path gets the server in front), else null. */
    fun clean(raw: String?): String? {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty() || t.length > MAX) return null
        if (t.any { it.isWhitespace() || it.isISOControl() || it == '\\' || it == '@' || it == '#' }) return null
        val base = Sealed.serverBase() ?: return null
        val url = if (t.startsWith(PATH)) base + t else t
        if (!url.startsWith(base + PATH)) return null
        // "<server>/v1/avatars/<id>.jpg" with an optional query
        val rest = url.substring(base.length + PATH.length).substringBefore('?')
        if (rest.isEmpty() || rest.contains('/') || rest.contains("..")) return null
        return url
    }
}
