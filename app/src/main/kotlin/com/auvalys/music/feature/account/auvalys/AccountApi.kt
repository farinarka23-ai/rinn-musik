package com.auvalys.music.feature.account.auvalys

import android.util.Log
import com.auvalys.music.AppGraph
import com.auvalys.music.BuildConfig
import com.auvalys.music.core.seal.Sealed
import com.auvalys.music.feature.account.Connectivity
import com.auvalys.music.feature.social.SocialIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * The account calls of the app's server (AKUN-AUVALYS.md section 2): the browser sign-in's handoff, sign-out, the
 * devices, deleting the account and the backups. JSON in and out like the identity's calls (SocialClient), with this
 * device's session token as `Authorization: Bearer`; backups go up and come down as gzip bytes. A 401 on a call with
 * the token means the server no longer knows it: the identity is wiped (and with it the account on this phone).
 * Request and answer bodies and the token are never logged.
 */
internal object AccountApi {
    private const val TAG = "AuvalysAccount"
    private val JSON_TYPE = "application/json".toMediaType()
    private val GZIP_TYPE = "application/gzip".toMediaType()

    /** A downloaded backup larger than this is refused (the server keeps them under 4 MB). */
    private const val MAX_DOWNLOAD = 8L * 1024 * 1024

    @Volatile private var client: OkHttpClient? = null

    /** No call goes out before this time after a 429 (the server's Retry-After). */
    @Volatile var quietUntil = 0L
        private set

    private fun http(graph: AppGraph): OkHttpClient =
        client ?: synchronized(this) {
            client ?: graph.http.newBuilder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .build()
                .also { client = it }
        }

    private class Answer(val status: Int, val body: String)

    /** Ids of sessions and backups go into a path: only the characters the server's ids are made of. */
    private fun safeId(id: String): String {
        if (id.isEmpty() || id.length > 64 || !id.all { it.isLetterOrDigit() && it.code < 128 || it == '_' || it == '-' }) throw AccountException(AccountProblem.BAD_REQUEST)
        return id
    }

    private suspend fun token(graph: AppGraph): String = SocialIdentity.current(graph.app)?.token ?: throw AccountException(AccountProblem.UNAUTHORIZED)

    /** The request to the server's [path]; the address and the user agent are sealed strings (a closed vault sends nothing). */
    private fun base(path: String): Request.Builder {
        val server = Sealed.serverBase()
        val agent = Sealed.appAgent(BuildConfig.VERSION_NAME)
        if (server == null || agent == null) throw AccountException(AccountProblem.UNKNOWN_COPY)
        return Request.Builder().url(server + path).header("User-Agent", agent)
    }

    /** A closed vault is the first answer of every call: before the identity is read, and nothing is wiped for it. */
    private fun requireVault() {
        if (Sealed.serverBase() == null || Sealed.appAgent(BuildConfig.VERSION_NAME) == null) throw AccountException(AccountProblem.UNKNOWN_COPY)
    }

    /** Sends a request; [auth] adds the token. Throws [AccountException]. */
    private suspend fun send(graph: AppGraph, method: String, path: String, body: RequestBody?, auth: Boolean, headers: Map<String, String> = emptyMap(), accept: String = "application/json"): Answer {
        requireVault()
        val bearer = if (auth) token(graph) else null
        if (System.currentTimeMillis() < quietUntil) throw AccountException(AccountProblem.RATE_LIMITED, 429)
        val answer =
            withContext(Dispatchers.IO) {
                val b = base(path).header("Accept", accept)
                b.method(method, body ?: if (method == "POST" || method == "PUT") ByteArray(0).toRequestBody(JSON_TYPE) else null)
                if (bearer != null) b.header("Authorization", "Bearer $bearer")
                for ((k, v) in headers) b.header(k, v)
                try {
                    http(graph).newCall(b.build()).execute().use { r ->
                        val text = r.body?.string().orEmpty()
                        if (r.isSuccessful) return@use Answer(r.code, text)
                        val wait = AccountJson.retryAfter(r.header("Retry-After"))
                        val p = AccountJson.problem(r.code, text)
                        if (p == AccountProblem.RATE_LIMITED) quietUntil = System.currentTimeMillis() + (wait ?: 30L).coerceIn(1L, 3600L) * 1000L
                        throw AccountException(p, r.code, wait)
                    }
                } catch (e: IOException) {
                    Log.w(TAG, "$method ${path.substringBefore('?').take(40)} failed: ${e.javaClass.simpleName}")
                    throw AccountException(if (Connectivity.online.value) AccountProblem.UNREACHABLE else AccountProblem.OFFLINE)
                }
            }
        return answer
    }

    /** [send], and a 401 on a call with the token wipes the identity (the server has forgotten this device). */
    private suspend fun call(graph: AppGraph, method: String, path: String, body: RequestBody? = null, auth: Boolean = true, headers: Map<String, String> = emptyMap()): Answer =
        try {
            send(graph, method, path, body, auth, headers)
        } catch (e: AccountException) {
            if (auth && e.problem == AccountProblem.UNAUTHORIZED && e.status == 401) SocialIdentity.wipe(graph.app)
            throw e
        }

    private fun json(text: String): RequestBody = text.toByteArray(Charsets.UTF_8).toRequestBody(JSON_TYPE)

    /**
     * `POST /v1/auth/handoff`: the code from the browser and the PKCE verifier, with the phone's current (anonymous)
     * identity when it has one, so its name, Titik Temu and chat stay (a new account is named after Google by the
     * server). A refused identity (401) is forgotten and the code is tried once more without it.
     */
    suspend fun handoff(graph: AppGraph, code: String, verifier: String, label: String): AuthAnswer {
        val body = buildJsonObject {
            put("code", code)
            put("verifier", verifier)
            put("label", label)
        }.toString()
        val hasIdentity = SocialIdentity.current(graph.app) != null
        val answer =
            try {
                call(graph, "POST", "/v1/auth/handoff", json(body), auth = hasIdentity)
            } catch (e: AccountException) {
                if (!(hasIdentity && e.problem == AccountProblem.UNAUTHORIZED)) throw e
                call(graph, "POST", "/v1/auth/handoff", json(body), auth = false)
            }
        return AccountJson.auth(answer.body) ?: throw AccountException(AccountProblem.BROKEN, answer.status)
    }

    /** `GET /v1/users/me`. */
    suspend fun me(graph: AppGraph): ServerUser = call(graph, "GET", "/v1/users/me").let { AccountJson.user(it.body) ?: throw AccountException(AccountProblem.BROKEN, it.status) }

    /** `POST /v1/auth/logout`: ends this device's session. */
    suspend fun logout(graph: AppGraph) {
        call(graph, "POST", "/v1/auth/logout", json("{}"))
    }

    suspend fun sessions(graph: AppGraph): List<SessionInfo> = call(graph, "GET", "/v1/sessions").let { AccountJson.sessions(it.body) ?: throw AccountException(AccountProblem.BROKEN, it.status) }

    suspend fun endSession(graph: AppGraph, id: String) {
        call(graph, "DELETE", "/v1/sessions/" + safeId(id))
    }

    /** `DELETE /v1/users/me`: the user, the sessions, the backups and every membership on the server. */
    suspend fun deleteAccount(graph: AppGraph) {
        call(graph, "DELETE", "/v1/users/me")
    }

    suspend fun backups(graph: AppGraph): List<BackupInfo> = call(graph, "GET", "/v1/backup").let { AccountJson.backups(it.body) ?: throw AccountException(AccountProblem.BROKEN, it.status) }

    /** `PUT /v1/backup` with the gzip [file] and its SHA-256 ([sha256], hex). */
    suspend fun upload(graph: AppGraph, file: File, sha256: String): BackupInfo {
        val headers = mapOf("X-Backup-Format" to CloudFormat.VERSION.toString(), "X-Backup-Sha256" to sha256)
        val a = call(graph, "PUT", "/v1/backup", file.asRequestBody(GZIP_TYPE), headers = headers)
        return AccountJson.stored(a.body) ?: BackupInfo(id = "", at = System.currentTimeMillis(), size = file.length(), sha256 = sha256)
    }

    /** `GET /v1/backup/{id}` into [into]; the bytes are checked against [sha256] when the list named one. */
    suspend fun download(graph: AppGraph, info: BackupInfo, into: File) {
        requireVault()
        val bearer = token(graph)
        if (System.currentTimeMillis() < quietUntil) throw AccountException(AccountProblem.RATE_LIMITED, 429)
        val path = "/v1/backup/" + safeId(info.id)
        try {
            withContext(Dispatchers.IO) {
                val req = base(path).header("Accept", "application/gzip").header("Authorization", "Bearer $bearer").get().build()
                try {
                    http(graph).newCall(req).execute().use { r ->
                        if (!r.isSuccessful) {
                            val text = r.body?.string().orEmpty().take(4096)
                            throw AccountException(AccountJson.problem(r.code, text), r.code, AccountJson.retryAfter(r.header("Retry-After")))
                        }
                        val body = r.body ?: throw AccountException(AccountProblem.BROKEN, r.code)
                        val md = MessageDigest.getInstance("SHA-256")
                        var total = 0L
                        into.parentFile?.mkdirs()
                        into.outputStream().buffered().use { out ->
                            body.byteStream().use { input ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    total += n
                                    if (total > MAX_DOWNLOAD) throw AccountException(AccountProblem.TOO_LARGE, r.code)
                                    md.update(buf, 0, n)
                                    out.write(buf, 0, n)
                                }
                            }
                        }
                        val want = info.sha256?.trim()?.lowercase()?.takeIf { it.length == 64 }
                        val got = md.digest().joinToString("") { "%02x".format(it) }
                        if (want != null && want != got) throw AccountException(AccountProblem.BROKEN, r.code)
                    }
                } catch (e: IOException) {
                    Log.w(TAG, "backup download failed: ${e.javaClass.simpleName}")
                    throw AccountException(if (Connectivity.online.value) AccountProblem.UNREACHABLE else AccountProblem.OFFLINE)
                }
            }
        } catch (e: AccountException) {
            into.delete()
            if (e.problem == AccountProblem.UNAUTHORIZED && e.status == 401) SocialIdentity.wipe(graph.app)
            throw e
        }
    }
}
