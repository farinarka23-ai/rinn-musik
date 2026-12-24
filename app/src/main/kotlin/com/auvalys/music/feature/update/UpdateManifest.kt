package com.auvalys.music.feature.update

import com.auvalys.music.core.seal.Sealed
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * The newest version the server offers (UPDATE-CRASH.md 2.1, `GET /v1/update/latest`). [code] is the version code,
 * [min] the lowest installed code that may still skip this update, [url] the address of the APK.
 */
class UpdateManifest(
    val code: Long,
    val name: String,
    val size: Long,
    val sha256: String,
    val notes: String,
    val min: Long,
    val at: Long,
    val url: String,
) {
    override fun toString(): String = "UpdateManifest(code=$code, name=$name, size=$size)"
}

/** Reads and checks the manifest of the server. Pure: nothing here touches Android. */
object UpdateManifestParser {
    const val MAX_NOTES = 600
    const val MAX_NAME = 40
    const val MAX_CODE = 10_000_000L

    /** Far above any real APK; a bigger number is a broken manifest, not a download to attempt. */
    const val MAX_SIZE = 1L shl 30

    private val SHA256 = Regex("^[0-9a-fA-F]{64}$")
    private val PKG = Regex("^[a-z][a-z0-9_.]{2,80}$")
    private val json = Json { ignoreUnknownKeys = true }

    /** The `pkg` query value must match this before it is put into an address. */
    fun validPackage(pkg: String): Boolean = PKG.matches(pkg)

    /** The APK address the server documents: `<base>` + the sealed `/v1/update/apk/` + `<pkg>/<code>`; null when the vault is closed. */
    fun apkUrl(base: String, pkg: String, code: Long): String? = Sealed.updateApkRoute()?.let { "${base.trimEnd('/')}$it$pkg/$code" }

    /**
     * The manifest in [body], or null when anything required is missing or out of range. [base] and [pkg] decide which
     * address is trusted: the manifest's own `url` is used only when it is the server's own APK address for this
     * package and code, otherwise the documented address is built.
     */
    fun parse(body: String, base: String, pkg: String): UpdateManifest? {
        if (!validPackage(pkg)) return null
        val o = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val code = o.long("code") ?: return null
        if (code !in 1..MAX_CODE) return null
        val name = clean(o.text("name") ?: return null).trim()
        if (name.isEmpty() || name.length > MAX_NAME) return null
        val size = o.long("size") ?: return null
        if (size !in 1..MAX_SIZE) return null
        val sha = o.text("sha256")?.takeIf { SHA256.matches(it) }?.lowercase() ?: return null
        val min = o.long("min") ?: 0L
        if (min < 0) return null
        val at = o.long("at")?.takeIf { it >= 0 } ?: 0L
        val documented = apkUrl(base, pkg, code) ?: return null
        val url = o.text("url")?.takeIf { it == documented } ?: documented
        return UpdateManifest(code, name, size, sha, notes(o.text("notes").orEmpty()), min, at, url)
    }

    /** Plain text of at most [MAX_NOTES] characters: no carriage returns or control characters, lines kept. */
    fun notes(raw: String): String {
        val text = raw.replace("\r\n", "\n").replace('\r', '\n').filter { it == '\n' || !it.isISOControl() }.trim()
        if (text.length <= MAX_NOTES) return text
        var cut = MAX_NOTES - 1
        // never end on the first half of a surrogate pair
        if (Character.isHighSurrogate(text[cut - 1])) cut--
        return text.substring(0, cut).trimEnd() + "…"
    }

    private fun clean(s: String): String = s.filter { !it.isISOControl() }

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
}
