package com.auvalys.engine.lyrics

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** What an HTTP request to a lyrics service gave. */
sealed interface HttpAnswer {
    data class Ok(val code: Int, val body: String, val headers: Map<String, String>) : HttpAnswer

    /** The service answered and has nothing (HTTP 4xx except 429, or an empty or oversized body). */
    data class Miss(val code: Int, val body: String = "") : HttpAnswer

    /** Not reached: offline, DNS, TLS, timeout, HTTP 5xx or 429. */
    data class Fail(val reason: String) : HttpAnswer
}

/** Turns an [HttpAnswer] that is not [HttpAnswer.Ok] into the matching [SourceAnswer]. */
fun HttpAnswer.asMissOrFail(): SourceAnswer =
    when (this) {
        is HttpAnswer.Fail -> SourceAnswer.Unreachable(reason)
        else -> SourceAnswer.Nothing
    }

/**
 * Shared HTTP rules for lyrics services (16.1): an honest Auvalys user agent, short timeouts, capped bodies, and a
 * clear split between "the source has nothing" and "the source could not be reached". Requests are cancelled when the
 * calling coroutine is.
 */
class LyricsHttp(
    private val base: OkHttpClient,
    /** "Auvalys (Android)" on phones, "Auvalys (Windows)" on the PC app. */
    val userAgent: String = ANDROID_UA,
) {
    private val clients = ConcurrentHashMap<String, OkHttpClient>()

    private fun client(callMs: Long, connectMs: Long, readMs: Long, redirects: Boolean): OkHttpClient =
        clients.getOrPut("$callMs/$connectMs/$readMs/$redirects") {
            base.newBuilder()
                .callTimeout(callMs, TimeUnit.MILLISECONDS)
                .connectTimeout(connectMs, TimeUnit.MILLISECONDS)
                .readTimeout(readMs, TimeUnit.MILLISECONDS)
                .writeTimeout(readMs, TimeUnit.MILLISECONDS)
                .followRedirects(redirects)
                .followSslRedirects(redirects)
                .build()
        }

    suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        callTimeoutMs: Long = 6_000,
        connectTimeoutMs: Long = 3_000,
        readTimeoutMs: Long = callTimeoutMs,
        maxBytes: Long = MAX_BODY,
        followRedirects: Boolean = true,
    ): HttpAnswer {
        val req = request(url, headers) ?: return HttpAnswer.Miss(0)
        return execute(client(callTimeoutMs, connectTimeoutMs, readTimeoutMs, followRedirects), req.get().build(), maxBytes)
    }

    suspend fun post(
        url: String,
        body: String,
        contentType: String = "application/json",
        headers: Map<String, String> = emptyMap(),
        callTimeoutMs: Long = 6_000,
        connectTimeoutMs: Long = 3_000,
        readTimeoutMs: Long = callTimeoutMs,
        maxBytes: Long = MAX_BODY,
    ): HttpAnswer {
        val req = request(url, headers) ?: return HttpAnswer.Miss(0)
        return execute(
            client(callTimeoutMs, connectTimeoutMs, readTimeoutMs, false),
            req.post(body.toRequestBody(contentType.toMediaType())).build(),
            maxBytes,
        )
    }

    private fun request(url: String, headers: Map<String, String>): Request.Builder? {
        val b =
            try {
                Request.Builder().url(url)
            } catch (_: IllegalArgumentException) {
                return null
            }
        b.header("User-Agent", userAgent)
        for ((k, v) in headers) b.header(k, v)
        return b
    }

    private suspend fun execute(client: OkHttpClient, request: Request, maxBytes: Long): HttpAnswer =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) cont.resume(HttpAnswer.Fail(e.javaClass.simpleName + ": " + (e.message ?: "")))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val answer =
                            try {
                                response.use { read(it, maxBytes) }
                            } catch (e: IOException) {
                                HttpAnswer.Fail(e.javaClass.simpleName + ": " + (e.message ?: ""))
                            }
                        if (cont.isActive) cont.resume(answer)
                    }
                },
            )
        }

    private fun read(response: Response, maxBytes: Long): HttpAnswer {
        val code = response.code
        if (code == 429 || code >= 500) return HttpAnswer.Fail("HTTP $code")
        val body = response.body ?: return HttpAnswer.Miss(code)
        val declared = body.contentLength()
        if (declared > maxBytes) return HttpAnswer.Miss(code)
        val source = body.source()
        source.request(maxBytes + 1)
        if (source.buffer.size > maxBytes) return HttpAnswer.Miss(code)
        val text = source.buffer.readString(Charsets.UTF_8)
        if (code !in 200..299) return HttpAnswer.Miss(code, text.take(2000))
        if (text.isBlank()) return HttpAnswer.Miss(code)
        val headers = HashMap<String, String>()
        for (name in response.headers.names()) headers[name.lowercase()] = response.headers[name].orEmpty()
        return HttpAnswer.Ok(code, text, headers)
    }

    companion object {
        const val ANDROID_UA = "Auvalys (Android)"
        const val WINDOWS_UA = "Auvalys (Windows)"

        /** Bodies over 2 MB are refused. */
        const val MAX_BODY = 2L * 1024 * 1024

        /**
         * A desktop browser identity for services that refuse unknown clients (BetterLyrics, 16.1); it still ends with
         * "Auvalys" so the app never hides who it is.
         */
        val DESKTOP_BROWSER_UA: String get() = com.auvalys.engine.net.BrowserAgents.chrome140 + " Auvalys"
    }
}
