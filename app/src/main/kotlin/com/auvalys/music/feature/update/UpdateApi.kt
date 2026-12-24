package com.auvalys.music.feature.update

import com.auvalys.music.core.seal.Sealed
import okhttp3.Call
import okhttp3.Request
import java.io.IOException

/** The answer of `GET /v1/update/latest`. */
sealed interface CheckResult {
    /** `200`: the newest version, with the `ETag` to ask again cheaply. */
    class Available(val manifest: UpdateManifest, val etag: String?) : CheckResult

    /** `204`: nothing is published (or the package is unknown). */
    data object None : CheckResult

    /** `304`: the same as the version asked with `If-None-Match`. */
    data object NotModified : CheckResult

    /** Offline, a server error, or an answer that does not read as a manifest. */
    data object Failed : CheckResult

    /** This copy of the app is not recognised (the sealed route stays closed, docs/spec/SEAL.md): nothing was asked. */
    data object Unavailable : CheckResult
}

/**
 * The update check (UPDATE-CRASH.md 2.1 and 2.2): one `GET <base>/v1/update/latest?pkg=<own package>` with no cookie,
 * no account and no identifier. The HTTP client is injected so the answers can be faked in tests; every call blocks,
 * so callers run it on the IO dispatcher.
 */
class UpdateApi(private val client: Call.Factory, private val base: String, private val pkg: String, private val agent: String) {
    /**
     * The request address (the sealed route `/v1/update/latest?pkg=` after the base); the package id is validated first, so
     * no unchecked text goes into the address. Null for an invalid package id, or when the vault is closed.
     */
    fun latestUrl(): String? {
        val route = Sealed.updateLatestRoute() ?: return null
        return if (UpdateManifestParser.validPackage(pkg)) "${base.trimEnd('/')}$route$pkg" else null
    }

    fun check(etag: String? = null): CheckResult {
        if (Sealed.updateLatestRoute() == null) return CheckResult.Unavailable
        val url = latestUrl() ?: return CheckResult.Failed
        val request =
            Request.Builder().url(url).get()
                .header("Accept", "application/json")
                .header("User-Agent", agent)
                .apply { if (!etag.isNullOrBlank()) header("If-None-Match", etag) }
                .build()
        return try {
            client.newCall(request).execute().use { r ->
                when (r.code) {
                    204 -> CheckResult.None
                    304 -> CheckResult.NotModified
                    200 -> {
                        val src = r.body?.source() ?: return@use CheckResult.Failed
                        src.request(MAX_BODY + 1)
                        if (src.buffer.size > MAX_BODY) return@use CheckResult.Failed
                        val body = src.buffer.readUtf8()
                        val manifest = UpdateManifestParser.parse(body, base, pkg) ?: return@use CheckResult.Failed
                        CheckResult.Available(manifest, r.header("ETag"))
                    }
                    else -> CheckResult.Failed
                }
            }
        } catch (e: IOException) {
            CheckResult.Failed
        } catch (e: RuntimeException) {
            CheckResult.Failed
        }
    }

    companion object {
        /** A manifest is a few hundred bytes; anything above this is not one. */
        const val MAX_BODY = 64L * 1024
    }
}
