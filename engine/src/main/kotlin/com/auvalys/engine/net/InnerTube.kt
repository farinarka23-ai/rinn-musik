package com.auvalys.engine.net

import com.auvalys.engine.json.at
import com.auvalys.engine.json.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.security.MessageDigest

/** Language and country that YouTube should answer in. */
data class YtLocale(val hl: String = "id", val gl: String = "ID")

/** Remembers the anonymous visitor id YouTube hands out, so requests look like one returning visitor. */
interface VisitorStore {
    fun load(): String?

    fun save(visitorData: String)
}

class MemoryVisitorStore : VisitorStore {
    @Volatile private var value: String? = null

    override fun load(): String? = value

    override fun save(visitorData: String) {
        value = visitorData
    }
}

/** A failed call: [status] is the HTTP status (0 when the network failed). */
class YtException(val status: Int, message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * The proxy every client made by [InnerTube.defaultHttpClient] goes through. It can change while the app runs; null
 * means a direct connection.
 */
object NetProxy {
    data class Config(val type: Proxy.Type, val host: String, val port: Int, val user: String? = null, val password: String? = null)

    @Volatile var config: Config? = null

    /** "host:port" (an optional scheme is ignored); null when it cannot be read. */
    fun parseAddress(text: String): Pair<String, Int>? {
        val t = text.trim().substringAfter("://").trimEnd('/')
        val i = t.lastIndexOf(':')
        if (i <= 0) return null
        val host = t.substring(0, i).trim()
        val port = t.substring(i + 1).trim().toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        return host to port
    }

    internal val selector =
        object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> {
                val c = config ?: return listOf(Proxy.NO_PROXY)
                return listOf(Proxy(c.type, InetSocketAddress.createUnresolved(c.host, c.port)))
            }

            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {}
        }

    internal val authenticator =
        okhttp3.Authenticator { _, response ->
            val c = config
            if (c == null || c.type != Proxy.Type.HTTP || c.user.isNullOrEmpty() || response.request.header("Proxy-Authorization") != null) {
                null
            } else {
                response.request.newBuilder().header("Proxy-Authorization", Credentials.basic(c.user, c.password.orEmpty())).build()
            }
        }
}

/**
 * Talks to YouTube's InnerTube API (`/youtubei/v1/...`). Thread safe; one instance per app.
 *
 * [cookie] is the signed-in user's YouTube cookie header, or null when signed out.
 */
class InnerTube(
    val http: OkHttpClient = defaultHttpClient(),
    @Volatile var locale: YtLocale = YtLocale(),
    private val visitors: VisitorStore = MemoryVisitorStore(),
    @Volatile var cookie: String? = null,
) {
    private val visitorLock = Mutex()

    internal val json = Json { ignoreUnknownKeys = true }

    /** Google's session index of the signed-in account in the cookie ("X-Goog-AuthUser"). */
    @Volatile var authUser: Int = 0

    /**
     * The data-sync id the YouTube Music page reported ("<channel>||<user>"). For a brand channel the part before "||"
     * is the channel requests are made for.
     */
    @Volatile var dataSyncId: String? = null

    /** Send the session with browse requests too (personal Home, moods...). Library and edits always send it. */
    @Volatile var browseWithLogin: Boolean = true

    val signedIn: Boolean get() = cookie?.contains("SAPISID") == true

    /** The brand channel id to act for, or null for the account's own channel. */
    private val onBehalfOf: String?
        get() {
            val d = dataSyncId ?: return null
            val parts = d.split("||")
            return if (parts.size == 2 && parts[0].isNotEmpty() && parts[1].isNotEmpty()) parts[0] else null
        }

    /** POSTs [endpoint] with the client context plus [body]; [query] adds URL parameters (continuations). */
    suspend fun call(
        profile: ClientProfile,
        endpoint: String,
        query: Map<String, String> = emptyMap(),
        withLogin: Boolean = true,
        language: YtLocale? = null,
        body: JsonObjectBuilder.() -> Unit = {},
    ): JsonObject {
        val visitor = visitorData()
        val loc = language ?: locale
        val login = withLogin && profile.acceptsLogin && signedIn
        val payload =
            buildJsonObject {
                putJsonObject("context") {
                    putJsonObject("client") {
                        put("clientName", profile.clientName)
                        put("clientVersion", profile.clientVersion)
                        put("hl", loc.hl)
                        put("gl", loc.gl)
                        if (visitor != null) put("visitorData", visitor)
                        for ((k, v) in profile.fields) {
                            when (v) {
                                is Number -> put(k, v)
                                is Boolean -> put(k, v)
                                else -> put(k, v.toString())
                            }
                        }
                    }
                    putJsonObject("user") {
                        put("lockedSafetyMode", false)
                        if (login) onBehalfOf?.let { put("onBehalfOfUser", it) }
                    }
                }
                body()
            }
        val url =
            "https://${profile.host}/youtubei/v1/$endpoint".toHttpUrl().newBuilder().apply {
                addQueryParameter("prettyPrint", "false")
                for ((k, v) in query) addQueryParameter(k, v)
            }.build()
        val request =
            Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody(JSON_TYPE))
                .header("User-Agent", profile.userAgent)
                .header("X-YouTube-Client-Name", profile.clientId.toString())
                .header("X-YouTube-Client-Version", profile.clientVersion)
                .header("Origin", profile.origin)
                .header("Referer", profile.origin + "/")
                .apply {
                    if (visitor != null) header("X-Goog-Visitor-Id", visitor)
                    if (login) signIn(this, profile.origin)
                }
                .build()
        val text = execute(request, endpoint)
        val root = json.parseToJsonElement(text) as? JsonObject ?: throw YtException(200, "$endpoint answered no object")
        if (visitor == null) root.at("responseContext", "visitorData").str()?.let(visitors::save)
        return root
    }

    private fun signIn(b: Request.Builder, origin: String) {
        val c = cookie ?: return
        b.header("Cookie", c)
        authorization(c, origin)?.let { b.header("Authorization", it) }
        b.header("X-Goog-AuthUser", authUser.toString())
        b.header("X-Origin", origin)
    }

    private suspend fun execute(request: Request, what: String): String =
        withContext(Dispatchers.IO) {
            try {
                http.newCall(request).execute().use { resp ->
                    val bodyText = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) throw YtException(resp.code, "$what answered HTTP ${resp.code}: ${bodyText.take(300)}")
                    bodyText
                }
            } catch (e: YtException) {
                throw e
            } catch (e: IOException) {
                throw YtException(0, "$what failed: ${e.message}", e)
            }
        }

    /** A signed-in GET of a YouTube address (play reports); true when it answered 2xx. */
    suspend fun ping(url: String, origin: String = Clients.WEB_MUSIC.origin, userAgent: String = Clients.WEB_MUSIC.userAgent): Boolean =
        withContext(Dispatchers.IO) {
            val b = Request.Builder().url(url).get().header("User-Agent", userAgent)
            if (signedIn) signIn(b, origin)
            runCatching { http.newCall(b.build()).execute().use { it.isSuccessful } }.getOrDefault(false)
        }

    /**
     * Uploads a music file to the account's YouTube Music uploads. [open] gives the file's bytes (it may be called
     * once); [onProgress] gets 0..1. Returns true when YouTube accepted the file.
     */
    suspend fun uploadMusic(fileName: String, size: Long, open: () -> InputStream, onProgress: (Float) -> Unit = {}): Boolean {
        if (!signedIn) throw YtException(401, "not signed in")
        val origin = Clients.WEB_MUSIC.origin
        val start =
            Request.Builder()
                .url("https://upload.youtube.com/upload/usermusic/http?authuser=$authUser")
                .post("filename=$fileName".toRequestBody(FORM_TYPE))
                .header("User-Agent", Clients.WEB_MUSIC.userAgent)
                .header("X-Goog-Upload-Command", "start")
                .header("X-Goog-Upload-Header-Content-Length", size.toString())
                .header("X-Goog-Upload-Protocol", "resumable")
                .apply { signIn(this, origin) }
                .build()
        // Both requests carry the account's Cookie, which the client sets by hand: a redirect would send it on to wherever
        // the answer points (OkHttp drops Authorization on another host, not a Cookie header), so neither follows one
        val direct = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
        val uploadUrl =
            withContext(Dispatchers.IO) {
                try {
                    direct.newCall(start).execute().use { resp ->
                        if (!resp.isSuccessful) throw YtException(resp.code, "upload start answered HTTP ${resp.code}")
                        val given = resp.header("X-Goog-Upload-URL") ?: throw YtException(resp.code, "upload start gave no address")
                        // the second request goes to a YouTube or Google address over https only (SEC-18)
                        UploadUrls.trusted(given) ?: throw YtException(resp.code, "upload start gave an address that is not Google's")
                    }
                } catch (e: YtException) {
                    throw e
                } catch (e: IOException) {
                    throw YtException(0, "upload start failed: ${e.message}", e)
                }
            }
        val body =
            object : RequestBody() {
                override fun contentType(): MediaType? = FORM_TYPE

                override fun contentLength(): Long = size

                override fun writeTo(sink: BufferedSink) {
                    open().use { input ->
                        val buf = ByteArray(64 * 1024)
                        var sent = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            sink.write(buf, 0, n)
                            sent += n
                            onProgress(if (size > 0) (sent.toFloat() / size).coerceIn(0f, 1f) else 0f)
                        }
                    }
                }
            }
        val finish =
            Request.Builder()
                .url(uploadUrl)
                .post(body)
                .header("User-Agent", Clients.WEB_MUSIC.userAgent)
                .header("X-Goog-Upload-Command", "upload, finalize")
                .header("X-Goog-Upload-Offset", "0")
                .apply { signIn(this, origin) }
                .build()
        return withContext(Dispatchers.IO) {
            try {
                direct.newCall(finish).execute().use { it.isSuccessful }
            } catch (e: IOException) {
                throw YtException(0, "upload failed: ${e.message}", e)
            }
        }
    }

    /** The stored visitor id; asks YouTube for one the first time. */
    suspend fun visitorData(): String? {
        visitors.load()?.let { return it }
        return visitorLock.withLock {
            visitors.load()?.let { return@withLock it }
            val fresh =
                runCatching {
                    val p = Clients.WEB_MUSIC
                    val payload =
                        buildJsonObject {
                            putJsonObject("context") {
                                putJsonObject("client") {
                                    put("clientName", p.clientName)
                                    put("clientVersion", p.clientVersion)
                                    put("hl", locale.hl)
                                    put("gl", locale.gl)
                                }
                            }
                        }
                    val req =
                        Request.Builder()
                            .url("https://${p.host}/youtubei/v1/visitor_id?prettyPrint=false")
                            .post(payload.toString().toRequestBody(JSON_TYPE))
                            .header("User-Agent", p.userAgent)
                            .header("X-YouTube-Client-Name", p.clientId.toString())
                            .header("X-YouTube-Client-Version", p.clientVersion)
                            .header("Origin", p.origin)
                            .build()
                    withContext(Dispatchers.IO) {
                        http.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use null
                            val obj = json.parseToJsonElement(resp.body?.string().orEmpty())
                            obj.at("responseContext", "visitorData").str()
                        }
                    }
                }.getOrNull()
            fresh?.also(visitors::save)
        }
    }

    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private val FORM_TYPE = "application/x-www-form-urlencoded;charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(java.time.Duration.ofSeconds(15))
                .readTimeout(java.time.Duration.ofSeconds(20))
                .proxySelector(NetProxy.selector)
                .proxyAuthenticator(NetProxy.authenticator)
                .build()

        /**
         * The `Authorization` value web clients send when signed in: for each SAPISID-style cookie,
         * "<NAME> <time>_<sha1(time + ' ' + cookie + ' ' + origin)>".
         */
        internal fun authorization(cookie: String, origin: String, nowSeconds: Long = System.currentTimeMillis() / 1000): String? {
            val jar = cookieMap(cookie)
            val parts =
                listOf(
                    "SAPISIDHASH" to (jar["SAPISID"] ?: jar["__Secure-3PAPISID"]),
                    "SAPISID1PHASH" to jar["__Secure-1PAPISID"],
                    "SAPISID3PHASH" to jar["__Secure-3PAPISID"],
                ).mapNotNull { (name, value) -> value?.let { "$name ${nowSeconds}_${sha1("$nowSeconds $it $origin")}" } }
            return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
        }

        /** A cookie header as name -> value. */
        fun cookieMap(cookie: String): Map<String, String> =
            cookie.split(';').mapNotNull { part ->
                val i = part.indexOf('=')
                if (i <= 0) null else part.substring(0, i).trim() to part.substring(i + 1).trim()
            }.toMap()

        private fun sha1(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/** Puts any JSON value; small bridge for builders that receive prebuilt elements. */
internal fun JsonObjectBuilder.putElement(key: String, value: JsonElement) {
    put(key, value)
}

internal fun JsonObjectBuilder.putString(key: String, value: String?) {
    if (value != null) put(key, JsonPrimitive(value))
}
