package com.auvalys.music.feature.account.auvalys

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A `User` of the server as the account needs it (TITIK-TEMU.md section 3; `google` from AKUN-AUVALYS.md section 2). */
@Serializable
internal class ServerUser(
    val id: String = "",
    val name: String = "",
    val createdAt: Long = 0L,
    val google: Boolean = false,
    val username: String? = null,
    /** "user" or "admin" (DENGAR-BERSAMA.md section 1). */
    val role: String? = null,
    /** The profile photo's link (server 0.5.0, DENGAR-BERSAMA-2.md 2.1); null = none. */
    val avatar: String? = null,
)

/**
 * The answer of `POST /v1/auth/google` and `POST /v1/auth/handoff`: the user, this device's session token, whether a
 * new user was made and whether the phone's anonymous identity was merged into the account. [email] (or the e-mail
 * claim of [idToken]) is only shown on the phone; the server does not keep it.
 */
internal class AuthAnswer(val user: ServerUser, val token: String, val created: Boolean, val merged: Boolean, val email: String?, val picture: String? = null)

/** One signed-in device of the account (`GET /v1/sessions`). */
@Serializable
internal class SessionInfo(val id: String = "", val label: String = "", val createdAt: Long = 0L, val lastSeen: Long = 0L, val current: Boolean = false)

/** One backup on the server (`GET /v1/backup`, and the answer of `PUT /v1/backup`). */
@Serializable
internal class BackupInfo(val id: String = "", val at: Long = 0L, val size: Long = 0L, val sha256: String? = null)

/** What went wrong with an account call, in the terms the screens and the schedule need. */
internal enum class AccountProblem {
    OFFLINE,
    UNREACHABLE,
    BAD_REQUEST,

    /** The server no longer knows this device's token (the identity is wiped). */
    UNAUTHORIZED,

    /** Backups need a Google account (`need_account`). */
    NEED_ACCOUNT,
    FORBIDDEN,
    NOT_FOUND,
    TOO_LARGE,
    RATE_LIMITED,

    /** The server's disk is nearly full (`storage_full`, 507). */
    STORAGE_FULL,

    /** The server has no Google sign-in set up yet (`not_configured`, 503). */
    NOT_CONFIGURED,
    SERVER,

    /** The answer could not be read, or a downloaded backup is broken. */
    BROKEN,

    /** This copy of the app is not recognised (the sealed strings stay closed, docs/spec/SEAL.md): no call is sent. */
    UNKNOWN_COPY,
}

internal class AccountException(val problem: AccountProblem, val status: Int = 0, val retryAfterSec: Long? = null) : Exception("account call failed: $problem ($status)")

/** The server's JSON answers of the account (pure, tested). */
internal object AccountJson {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; isLenient = false }

    @Serializable
    private class AuthDto(
        val user: ServerUser? = null,
        val token: String? = null,
        val created: Boolean = false,
        val merged: Boolean = false,
        val email: String? = null,
        val idToken: String? = null,
        /** The Google profile picture (server 0.3.2; passed through, not stored there). */
        val picture: String? = null,
    )

    private fun element(text: String?): JsonElement? = if (text.isNullOrBlank() || text.length > 2_000_000) null else runCatching { json.parseToJsonElement(text) }.getOrNull()

    /** The sign-in answer; null when it has no user id or no token. */
    fun auth(text: String?): AuthAnswer? {
        val e = element(text) as? JsonObject ?: return null
        val dto = runCatching { json.decodeFromJsonElement(AuthDto.serializer(), e) }.getOrNull() ?: return null
        val user = dto.user?.takeIf { it.id.isNotBlank() } ?: return null
        val token = dto.token?.trim()?.takeIf { it.isNotEmpty() && it.length <= 512 && it.none { c -> c.isWhitespace() || c.isISOControl() } } ?: return null
        val email = AuthCodes.cleanEmail(dto.email) ?: AuthCodes.emailFromIdToken(dto.idToken)
        return AuthAnswer(user, token, dto.created, dto.merged, email, AuthCodes.cleanPicture(dto.picture))
    }

    /** A `User` object (`GET /v1/users/me`); null when it is not one. */
    fun user(text: String?): ServerUser? {
        val e = element(text) as? JsonObject ?: return null
        return runCatching { json.decodeFromJsonElement(ServerUser.serializer(), e) }.getOrNull()?.takeIf { it.id.isNotBlank() }
    }

    /** The sessions list: a bare array (the contract) or `{"sessions":[...]}`; entries without an id are left out. */
    fun sessions(text: String?): List<SessionInfo>? {
        val e = element(text) ?: return null
        val arr = (e as? JsonArray) ?: ((e as? JsonObject)?.get("sessions") as? JsonArray) ?: return null
        val list = runCatching { json.decodeFromJsonElement(ListSerializer(SessionInfo.serializer()), arr) }.getOrNull() ?: return null
        // this device first, then the most recently seen
        return list.filter { it.id.isNotBlank() }.sortedWith(compareByDescending<SessionInfo> { it.current }.thenByDescending { it.lastSeen })
    }

    /** `{"backups":[...]}`, newest first; entries without an id are left out. */
    fun backups(text: String?): List<BackupInfo>? {
        val e = element(text) as? JsonObject ?: return null
        val arr = e["backups"] as? JsonArray ?: return null
        val list = runCatching { json.decodeFromJsonElement(ListSerializer(BackupInfo.serializer()), arr) }.getOrNull() ?: return null
        return list.filter { it.id.isNotBlank() }.sortedByDescending { it.at }
    }

    /** The answer of `PUT /v1/backup` (`{"id","at","size"}`). */
    fun stored(text: String?): BackupInfo? {
        val e = element(text) as? JsonObject ?: return null
        return runCatching { json.decodeFromJsonElement(BackupInfo.serializer(), e) }.getOrNull()?.takeIf { it.id.isNotBlank() }
    }

    /** The `error` code of an error body. */
    fun errorCode(body: String?): String? {
        if (body.isNullOrBlank() || body.length > 4096) return null
        val o = element(body) as? JsonObject ?: return null
        return (o["error"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** The problem of a failed answer: the body's code when it names one, else the HTTP status. */
    fun problem(status: Int, body: String?): AccountProblem {
        // nginx answers its own 413 and 429 with an HTML page
        if (status == 429) return AccountProblem.RATE_LIMITED
        return when (errorCode(body)) {
            "need_account" -> AccountProblem.NEED_ACCOUNT
            "storage_full" -> AccountProblem.STORAGE_FULL
            "not_configured" -> AccountProblem.NOT_CONFIGURED
            "bad_request" -> AccountProblem.BAD_REQUEST
            "unauthorized" -> AccountProblem.UNAUTHORIZED
            "forbidden" -> AccountProblem.FORBIDDEN
            "not_found" -> AccountProblem.NOT_FOUND
            "too_large" -> AccountProblem.TOO_LARGE
            "rate_limited" -> AccountProblem.RATE_LIMITED
            "server" -> AccountProblem.SERVER
            else ->
                when (status) {
                    400, 422 -> AccountProblem.BAD_REQUEST
                    401 -> AccountProblem.UNAUTHORIZED
                    403 -> AccountProblem.FORBIDDEN
                    404, 410 -> AccountProblem.NOT_FOUND
                    413 -> AccountProblem.TOO_LARGE
                    507 -> AccountProblem.STORAGE_FULL
                    else -> AccountProblem.SERVER
                }
        }
    }

    /** Seconds of a `Retry-After` header (the seconds form only). */
    fun retryAfter(header: String?): Long? = header?.trim()?.toLongOrNull()?.takeIf { it in 0..86_400 }
}
