package com.auvalys.music.feature.social

import android.util.Log
import com.auvalys.music.AppGraph
import com.auvalys.music.BuildConfig
import com.auvalys.music.R
import com.auvalys.music.core.seal.Sealed
import com.auvalys.music.feature.account.Connectivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What went wrong with a call to the app's server, in the terms the screens need. */
enum class SocialProblem {
    /** The phone has no internet connection. */
    OFFLINE,

    /** The phone is online but the server could not be reached or did not answer in time. */
    UNREACHABLE,
    BAD_REQUEST,

    /** The server does not know this phone's identity (deleted, or cleaned up after 180 days). */
    UNAUTHORIZED,
    FORBIDDEN,
    NOT_FOUND,

    /** The Titik Temu already has 10 members. */
    FULL,

    /** The user is in 20 Titik Temu already. */
    TOO_MANY,

    /** The username is taken by someone else. */
    TAKEN,

    /** The username is reserved (admin, auvalys...). */
    RESERVED,

    /** The username was changed less than 30 days ago. */
    TOO_SOON,

    /**
     * The feature needs Akun Auvalys (`need_account`, server 0.4.0): the identity is not linked to Google. Nothing is
     * wiped; the app asks the user to sign in.
     */
    NEED_ACCOUNT,
    TOO_LARGE,
    RATE_LIMITED,
    SERVER,

    /** This copy of the app is not recognised (the sealed strings stay closed, docs/spec/SEAL.md): no call is sent. */
    UNKNOWN_COPY,
}

/** [code] = the `error` code of the server's answer when it named one (a feature may need a code [SocialErrors.of] does not map, e.g. `rejected`). */
class SocialException(val problem: SocialProblem, val status: Int = 0, val retryAfterSec: Long? = null, val code: String? = null) : Exception("server call failed: $problem ($status)")

/** Server answers and failures to [SocialProblem]s and short messages (pure, tested). */
object SocialErrors {
    private val json = Json { ignoreUnknownKeys = true }

    /** The `error` code of an error body `{"error":"full","message":"..."}`, or null. */
    fun errorCode(body: String?): String? {
        if (body.isNullOrBlank() || body.length > 4096) return null
        val o = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        return (o["error"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * The problem of a failed answer: the body's error code when it names one, else the HTTP status. Any 429 is
     * RATE_LIMITED without reading the body (nginx's flood guard answers 429 with an HTML page).
     */
    fun of(status: Int, body: String?): SocialProblem =
        if (status == 429) {
            // the one 429 with a meaning of its own: a username changed too soon (a JSON body from the app's server)
            if (body != null && body.length < 512 && body.trimStart().startsWith("{") && errorCode(body) == "too_soon") SocialProblem.TOO_SOON else SocialProblem.RATE_LIMITED
        } else when (errorCode(body)) {
            "bad_request" -> SocialProblem.BAD_REQUEST
            "unauthorized" -> SocialProblem.UNAUTHORIZED
            "forbidden" -> SocialProblem.FORBIDDEN
            "not_found" -> SocialProblem.NOT_FOUND
            "full" -> SocialProblem.FULL
            "too_many" -> SocialProblem.TOO_MANY
            "taken" -> SocialProblem.TAKEN
            "reserved" -> SocialProblem.RESERVED
            "too_large" -> SocialProblem.TOO_LARGE
            "rate_limited" -> SocialProblem.RATE_LIMITED
            "need_account" -> SocialProblem.NEED_ACCOUNT
            "server" -> SocialProblem.SERVER
            else ->
                when (status) {
                    400, 422 -> SocialProblem.BAD_REQUEST
                    401 -> SocialProblem.UNAUTHORIZED
                    403 -> SocialProblem.FORBIDDEN
                    404, 410 -> SocialProblem.NOT_FOUND
                    413 -> SocialProblem.TOO_LARGE
                    429 -> SocialProblem.RATE_LIMITED
                    // a 409 without a known code: the server's two 409 codes both mean "no room"
                    409 -> SocialProblem.FULL
                    else -> SocialProblem.SERVER
                }
        }

    /** A network failure: no connection at all, or a server that could not be reached. */
    fun ofIo(online: Boolean): SocialProblem = if (online) SocialProblem.UNREACHABLE else SocialProblem.OFFLINE

    /** Seconds of a `Retry-After` header (only the seconds form), or null. */
    fun retryAfter(header: String?): Long? = header?.trim()?.toLongOrNull()?.takeIf { it in 0..86_400 }

    /**
     * The wait of a failed answer: a username changed too soon names up to 30 days ([TOO_SOON_MAX_SEC]); every other
     * wait at most a day ([retryAfter]).
     */
    fun waitOf(problem: SocialProblem, header: String?): Long? =
        if (problem == SocialProblem.TOO_SOON) header?.trim()?.toLongOrNull()?.takeIf { it in 0..TOO_SOON_MAX_SEC } else retryAfter(header)

    /** The longest wait a "too soon" answer may name: a little over the server's 30 days. */
    const val TOO_SOON_MAX_SEC = 32L * 24 * 3600

    /** Wait after a 429 when the server names no time. */
    const val DEFAULT_QUIET_SEC = 30L

    /** Until when no call is sent after a 429 at [now]: its `Retry-After` (at most an hour), else 30 s. */
    fun quietUntil(now: Long, retryAfterSec: Long?): Long = now + (retryAfterSec ?: DEFAULT_QUIET_SEC).coerceIn(1L, 3600L) * 1000L

    /** The general short message of [p]; features may say something more precise (TemuMessages). */
    fun message(p: SocialProblem): Int =
        when (p) {
            SocialProblem.OFFLINE -> R.string.social_err_offline
            SocialProblem.UNAUTHORIZED -> R.string.social_err_identity
            SocialProblem.NEED_ACCOUNT -> R.string.social_err_need_account
            SocialProblem.UNKNOWN_COPY -> R.string.seal_short
            else -> R.string.social_err_later
        }
}

/** One answer of the server: 2xx, or 304 when the caller asked with an ETag. */
class SocialAnswer(val status: Int, val body: String, val etag: String?)

/**
 * The HTTP base of the app's server (TITIK-TEMU.md section 3), JSON in and out, the identity's `Authorization: Bearer`
 * header, 15 s timeouts, errors as [SocialException]. The server's address and the user agent are sealed strings
 * ([Sealed], docs/spec/SEAL.md): when they cannot be opened (a copy of the app that is not recognised) no call is sent
 * and every call fails with [SocialProblem.UNKNOWN_COPY]. Runs on the IO dispatcher, so
 * callers may call it from anywhere. A 401 means the server no longer knows this identity: it is wiped here, so the
 * next action asks to sign in again. Request and answer bodies and the token are never logged.
 */
object SocialClient {
    private const val TAG = "AuvalysSocial"
    // exactly "application/json" (a String body would get "; charset=utf-8" added); the text is sent as UTF-8
    private val JSON_TYPE = "application/json".toMediaType()

    /** No call goes out before this time after a 429 (the server's Retry-After). */
    @Volatile private var quietUntil = 0L

    /** Until when calls are held back after a 429 (the live connection waits for it too). */
    val quietUntilMs: Long get() = quietUntil

    /** The OkHttp client of the server calls (the live socket builds on it). */
    internal fun httpFor(graph: AppGraph): OkHttpClient = http(graph)

    @Volatile private var client: OkHttpClient? = null

    private fun http(graph: AppGraph): OkHttpClient =
        client ?: synchronized(this) {
            client ?: graph.http.newBuilder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .build()
                .also { client = it }
        }

    /**
     * Sends [method] [path] (with [body] as JSON). [auth] adds the identity's token (no identity: UNAUTHORIZED);
     * [ifNoneMatch] asks with an ETag and accepts a 304.
     */
    suspend fun send(graph: AppGraph, method: String, path: String, body: String? = null, auth: Boolean = true, ifNoneMatch: String? = null): SocialAnswer {
        val payload = (body ?: if (method == "POST" || method == "PUT" || method == "PATCH") "{}" else null)?.toByteArray(Charsets.UTF_8)?.toRequestBody(JSON_TYPE)
        return sendBody(graph, method, path, payload, auth, ifNoneMatch)
    }

    private suspend fun sendBody(graph: AppGraph, method: String, path: String, payload: RequestBody?, auth: Boolean, ifNoneMatch: String?): SocialAnswer {
        // the sealed address and agent first: a closed vault is not an identity problem, and nothing is wiped for it
        val base = Sealed.serverBase()
        val agent = Sealed.appAgent(BuildConfig.VERSION_NAME)
        if (base == null || agent == null) throw SocialException(SocialProblem.UNKNOWN_COPY)
        val user = if (auth) SocialIdentity.current(graph.app) ?: throw SocialException(SocialProblem.UNAUTHORIZED) else null
        if (System.currentTimeMillis() < quietUntil) throw SocialException(SocialProblem.RATE_LIMITED, 429)
        val answer =
            withContext(Dispatchers.IO) {
                val b =
                    Request.Builder()
                        .url(base + path)
                        .header("Accept", "application/json")
                        .header("User-Agent", agent)
                b.method(method, payload)
                if (user != null) b.header("Authorization", "Bearer " + user.token)
                if (ifNoneMatch != null) b.header("If-None-Match", ifNoneMatch)
                try {
                    http(graph).newCall(b.build()).execute().use { r ->
                        val text = r.body?.string().orEmpty()
                        when {
                            r.isSuccessful -> SocialAnswer(r.code, text, r.header("ETag"))
                            r.code == 304 && ifNoneMatch != null -> SocialAnswer(304, "", r.header("ETag") ?: ifNoneMatch)
                            else -> {
                                val problem = SocialErrors.of(r.code, text)
                                val wait = SocialErrors.waitOf(problem, r.header("Retry-After"))
                                // a call with its own daily limit (a photo, the stats) does not hold back every other call
                                if (problem == SocialProblem.RATE_LIMITED && !ownLimit(path)) quietUntil = SocialErrors.quietUntil(System.currentTimeMillis(), wait)
                                throw SocialException(problem, r.code, wait, if (problem == SocialProblem.RATE_LIMITED) null else SocialErrors.errorCode(text))
                            }
                        }
                    }
                } catch (e: IOException) {
                    Log.w(TAG, "$method ${path.substringBefore('?').take(40)} failed: ${e.javaClass.simpleName}")
                    throw SocialException(SocialErrors.ofIo(Connectivity.online.value))
                }
            }
        return answer
    }

    private val _needAccount = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * A call was refused with `need_account` (server 0.4.0: Dengar Bersama and Titik Temu need Akun Auvalys): the
     * account's gate opens ([com.auvalys.music.feature.account.auvalys.AccountGate]). Nothing is wiped.
     */
    val needAccount: SharedFlow<Unit> = _needAccount

    /** Tells the gate that the server asked for Akun Auvalys (also the live socket's refusal). */
    fun reportNeedAccount() {
        _needAccount.tryEmit(Unit)
    }

    /**
     * [send], and a 401 on an identified call wipes the identity first (the server has forgotten it); a
     * `need_account` refusal opens the account's gate.
     */
    suspend fun call(graph: AppGraph, method: String, path: String, body: String? = null, auth: Boolean = true, ifNoneMatch: String? = null): SocialAnswer =
        guarded(graph, auth) { send(graph, method, path, body, auth, ifNoneMatch) }

    /**
     * [call] with raw bytes of [contentType] as the body (the profile photo, DENGAR-BERSAMA-2.md 2.1), always with the
     * identity's token. The bytes are never logged.
     */
    suspend fun callBytes(graph: AppGraph, method: String, path: String, bytes: ByteArray, contentType: String): SocialAnswer =
        guarded(graph, true) { sendBody(graph, method, path, bytes.toRequestBody(contentType.toMediaType()), auth = true, ifNoneMatch = null) }

    private suspend fun guarded(graph: AppGraph, auth: Boolean, block: suspend () -> SocialAnswer): SocialAnswer =
        try {
            block()
        } catch (e: SocialException) {
            if (auth && e.problem == SocialProblem.UNAUTHORIZED && e.status == 401) SocialIdentity.wipe(graph.app)
            if (e.problem == SocialProblem.NEED_ACCOUNT) reportNeedAccount()
            throw e
        }

    /**
     * Routes with a limit of their own (10 photos, 30 stats a day; 30 shared playlist uploads an hour, the public read of
     * a shared playlist per address): their 429 waits only for themselves.
     */
    private fun ownLimit(path: String): Boolean =
        path.startsWith("/v1/users/me/avatar") || path.startsWith("/v1/users/me/stats") || path.startsWith("/v1/playlists") || path.startsWith("/v1/users/me/playlists")
}
