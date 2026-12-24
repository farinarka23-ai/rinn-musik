package com.auvalys.engine.spotify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers.Companion.toHeaders
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.time.Duration
import kotlin.coroutines.resumeWithException

/** Timeouts and answer caps of one kind of Spotify traffic. */
data class SpotifyLimits(
    val connect: Duration = Duration.ofSeconds(15),
    val read: Duration = Duration.ofSeconds(30),
    val call: Duration = Duration.ofSeconds(60),
    val maxGetBytes: Long = 16L * 1024 * 1024,
    val maxPostBytes: Long = 8L * 1024 * 1024,
) {
    companion object {
        /** Library screens and sign-in work. */
        val LIBRARY = SpotifyLimits()

        /** Canvas lookups: quick, small answers. */
        val CANVAS = SpotifyLimits(Duration.ofSeconds(4), Duration.ofSeconds(5), Duration.ofSeconds(5), 2L * 1024 * 1024, 2L * 1024 * 1024)
    }
}

/**
 * Spotify's web endpoints as Auvalys uses them, with the safety rules of FEATURES 19.5: credentials (Authorization,
 * Client-Token, Cookie) only over https to spotify.com and its subdomains; requests with credentials and every POST
 * never follow redirects; credential-free reads may also go to spotifycdn.com and scdn.co; oversized answers are
 * refused; tokens, cookies and bodies are never logged (nothing here logs at all).
 */
class SpotifyClient(base: OkHttpClient, private val limits: SpotifyLimits = SpotifyLimits.LIBRARY) {
    private val strict: OkHttpClient =
        base.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(limits.connect)
            .readTimeout(limits.read)
            .callTimeout(limits.call)
            .build()

    // credential-free reads may follow redirects, but every hop must stay on Spotify's hosts
    private val open: OkHttpClient =
        base.newBuilder()
            .followRedirects(true)
            .followSslRedirects(false)
            .connectTimeout(limits.connect)
            .readTimeout(limits.read)
            .callTimeout(limits.call)
            .addNetworkInterceptor(Interceptor { chain ->
                if (!isPublicHost(chain.request().url)) throw SpotifyException.Failed("refused address")
                chain.proceed(chain.request())
            })
            .build()

    /** A GET without credentials (pages, script bundles). */
    suspend fun getPublic(url: String, headers: Map<String, String> = emptyMap(), maxBytes: Long = limits.maxGetBytes, timeout: Duration? = null): String {
        val u = url.toHttpUrlOrNull()?.takeIf { isPublicHost(it) } ?: throw SpotifyException.Failed("refused address")
        val client = if (timeout != null) open.newBuilder().callTimeout(timeout).readTimeout(timeout).build() else open
        val req = Request.Builder().url(u).get().headers(headers.toHeaders()).header("User-Agent", headers["User-Agent"] ?: DESKTOP_UA).build()
        return execute(client, req, minOf(maxBytes, limits.maxGetBytes))
    }

    /** A GET or POST with credentials; only https to spotify.com and below, never redirected. */
    suspend fun send(url: String, headers: Map<String, String>, jsonBody: String? = null): String {
        val u = url.toHttpUrlOrNull()?.takeIf { isCredentialHost(it) } ?: throw SpotifyException.Failed("refused address")
        val b = Request.Builder().url(u).headers(headers.toHeaders())
        if (headers["User-Agent"] == null) b.header("User-Agent", DESKTOP_UA)
        if (jsonBody != null) b.post(jsonBody.toRequestBody(JSON)) else b.get()
        return execute(strict, b.build(), if (jsonBody != null) limits.maxPostBytes else limits.maxGetBytes)
    }

    /** Raw bytes of a credential-free download (canvas clips), capped at [maxBytes]. */
    suspend fun download(url: String, maxBytes: Long, sink: java.io.OutputStream, timeout: Duration) {
        val u = url.toHttpUrlOrNull()?.takeIf { isPublicHost(it) } ?: throw SpotifyException.Failed("refused address")
        val client = open.newBuilder().callTimeout(timeout).readTimeout(Duration.ofSeconds(15)).build()
        val req = Request.Builder().url(u).get().header("User-Agent", DESKTOP_UA).build()
        val resp = await(client.newCall(req))
        resp.use { r ->
            if (!r.isSuccessful) throw SpotifyException.Failed("HTTP ${r.code}")
            val body = r.body ?: throw SpotifyException.Failed("empty")
            val len = body.contentLength()
            if (len > maxBytes) throw SpotifyException.Failed("too large")
            withContext(Dispatchers.IO) {
                val src = body.byteStream()
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = src.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw SpotifyException.Failed("too large")
                    sink.write(buf, 0, n)
                }
            }
        }
    }

    // ---------------------------------------------------------------- Pathfinder

    /**
     * One persisted GraphQL query. [clientToken] is sent when known. Throws [SpotifyException.Unauthorized] on 401,
     * [SpotifyException.Busy] on 429 and [SpotifyException.Changed] when the identifier is retired.
     */
    suspend fun query(
        token: SpotifyToken,
        clientToken: String?,
        clientVersion: String?,
        operation: String,
        hash: String,
        variables: JsonObject,
    ): JsonElement {
        val body =
            buildJsonObject {
                put("variables", variables)
                put("operationName", operation)
                putJsonObject("extensions") {
                    putJsonObject("persistedQuery") {
                        put("version", 1)
                        put("sha256Hash", hash)
                    }
                }
            }.toString()
        val headers =
            buildMap {
                put("Authorization", "Bearer ${token.accessToken}")
                if (clientToken != null) put("Client-Token", clientToken)
                put("Accept", "application/json")
                put("Accept-Language", "en")
                put("App-Platform", "WebPlayer")
                if (clientVersion != null) put("Spotify-App-Version", clientVersion)
                put("Origin", "https://open.spotify.com")
                put("Referer", "https://open.spotify.com/")
                put("User-Agent", DESKTOP_UA)
            }
        val text = send(PATHFINDER, headers, body)
        val root = runCatching { SpotifyParsers.parse(text) }.getOrElse { throw SpotifyException.Changed("unreadable answer") }
        if (isRetiredQuery(text) && (root as? JsonObject)?.get("data") == null) throw SpotifyException.Changed("retired query")
        return root
    }

    /** A client token for [clientId]; null when Spotify refuses. Returns (token, lifetime in seconds). */
    suspend fun clientToken(clientVersion: String, clientId: String, deviceId: String, osVersion: String): Pair<String, Long>? {
        val body =
            buildJsonObject {
                putJsonObject("client_data") {
                    put("client_version", clientVersion)
                    put("client_id", clientId)
                    putJsonObject("js_sdk_data") {
                        put("device_brand", "unknown")
                        put("device_model", "unknown")
                        put("os", "android")
                        put("os_version", osVersion)
                        put("device_id", deviceId)
                        put("device_type", "smartphone")
                    }
                }
            }.toString()
        val u = CLIENT_TOKEN.toHttpUrlOrNull() ?: return null
        val req =
            Request.Builder().url(u)
                .post(body.toByteArray(Charsets.UTF_8).toRequestBody(JSON_EXACT))
                .header("Accept", "application/json")
                .header("User-Agent", DESKTOP_UA)
                .build()
        val text = execute(strict, req, limits.maxPostBytes)
        val o = runCatching { SpotifyParsers.parse(text) as? JsonObject }.getOrNull() ?: return null
        val granted = o["granted_token"] as? JsonObject ?: return null
        val tok = (granted["token"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return null
        fun n(k: String) = (granted[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()
        val life = n("refresh_after_seconds") ?: n("expires_after_seconds") ?: 3600L
        return tok to life.coerceIn(60L, 14L * 24 * 3600)
    }

    // ---------------------------------------------------------------- plumbing

    private suspend fun execute(client: OkHttpClient, req: Request, maxBytes: Long): String {
        val resp = await(client.newCall(req))
        return resp.use { r ->
            when {
                r.code == 401 -> throw SpotifyException.Unauthorized()
                r.code == 429 -> throw SpotifyException.Busy()
                r.isRedirect -> throw SpotifyException.Failed("redirected")
                !r.isSuccessful -> {
                    val peek = runCatching { r.peekBody(4096).string() }.getOrDefault("")
                    if (isRetiredQuery(peek)) throw SpotifyException.Changed("retired query")
                    throw SpotifyException.Failed("HTTP ${r.code}")
                }
            }
            withContext(Dispatchers.IO) { readCapped(r, maxBytes) }
        }
    }

    private fun readCapped(r: Response, maxBytes: Long): String {
        val body = r.body ?: return ""
        if (body.contentLength() > maxBytes) throw SpotifyException.Failed("too large")
        val src = body.source()
        if (!src.request(maxBytes + 1)) {
            return src.buffer.readUtf8()
        }
        throw SpotifyException.Failed("too large")
    }

    private suspend fun await(call: Call): Response =
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        val mapped =
                            when (e) {
                                is SpotifyException -> e
                                is UnknownHostException, is ConnectException, is NoRouteToHostException -> SpotifyException.Offline(e)
                                else -> SpotifyException.Failed("network: ${e.javaClass.simpleName}", e)
                            }
                        cont.resumeWithException(mapped)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (cont.isActive) cont.resumeWith(Result.success(response)) else response.close()
                    }
                },
            )
        }

    companion object {
        const val PATHFINDER = "https://api-partner.spotify.com/pathfinder/v2/query"
        const val CLIENT_TOKEN = "https://clienttoken.spotify.com/v1/clienttoken"

        /** Desktop Chrome on Windows, as the web player expects (the string is sealed in the app, see [com.auvalys.engine.net.BrowserAgents]). */
        val DESKTOP_UA: String get() = com.auvalys.engine.net.BrowserAgents.chrome142

        private val JSON = "application/json;charset=UTF-8".toMediaType()

        // the client-token endpoint wants exactly "application/json"
        private val JSON_EXACT = "application/json".toMediaType()

        private fun under(host: String, domain: String) = host == domain || host.endsWith(".$domain")

        fun isCredentialHost(url: HttpUrl): Boolean = url.isHttps && under(url.host.lowercase(), "spotify.com")

        fun isPublicHost(url: HttpUrl): Boolean {
            if (!url.isHttps) return false
            val h = url.host.lowercase()
            return under(h, "spotify.com") || under(h, "spotifycdn.com") || under(h, "scdn.co")
        }
    }
}
