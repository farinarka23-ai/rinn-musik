package com.auvalys.music.feature.social

import com.auvalys.music.AppGraph
import com.auvalys.music.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Display name and username of the identity on the server (TITIK-TEMU.md section 3, DENGAR-BERSAMA.md section 1):
 * `GET /v1/users/me`, `PATCH /v1/users/me`, `GET /v1/usernames/{name}`, `PUT /v1/users/me/username`. The identity
 * itself comes from Akun Auvalys (the Google sign-in, SATU-AKUN.md): the app no longer registers anonymous users. The
 * name is a display name (1 to 30 characters after trimming, no control characters; the Google name by default); the
 * username ([Usernames]) is unique and needed for Dengar Bersama and Obrolan umum only.
 */
object SocialAccount {
    const val NAME_MAX = 30

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Serializable
    private class UserDto(
        val id: String = "",
        val name: String = "",
        val createdAt: Long = 0L,
        val username: String? = null,
        val role: String? = null,
    )

    /**
     * A `User` object of the server (REST answers, the live socket's welcome): what the phone keeps of it. [avatar] is
     * the profile photo's link (server 0.5.0; null = none, or an older server).
     */
    @Serializable
    data class UserInfo(val id: String = "", val name: String = "", val username: String? = null, val role: String? = null, val createdAt: Long = 0L, val avatar: String? = null)

    private val _profiles = MutableStateFlow<Boolean?>(null)

    /**
     * Whether the server has profiles (photos and shared stats, server 0.5.0): known from the last `User` it sent
     * (0.5.0 always names "avatar", null or a link); null = not known yet. Older servers hide those parts quietly.
     */
    val profiles: StateFlow<Boolean?> = _profiles

    /** The server answered a profile call (true) or said it has no such route (false). */
    fun markProfiles(has: Boolean) {
        _profiles.value = has
    }

    @Serializable
    private class Availability(val name: String = "", val available: Boolean = false, val reason: String? = null, val suggestions: List<String>? = null)

    /** The server's answer on a username. */
    enum class NameCheck { AVAILABLE, TAKEN, RESERVED, INVALID }

    /** Reads a `User` object; null when it is not one. */
    fun parseUser(text: String?): UserInfo? =
        text?.let { runCatching { json.decodeFromString(UserInfo.serializer(), it) }.getOrNull() }?.takeIf { it.id.isNotBlank() }

    /** Whether a `User` object names "avatar" at all (server 0.5.0 does, null or a link; older servers do not). */
    fun namesAvatar(text: String?): Boolean =
        text != null && text.length < 64_000 && (runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()?.containsKey("avatar") == true)

    /**
     * `GET /v1/users/me`: the name, username, role and photo as the server has them (stored here too). Throws
     * [SocialException].
     */
    suspend fun refreshMe(graph: AppGraph): SocialUser? {
        val answer = SocialClient.call(graph, "GET", "/v1/users/me")
        val info = parseUser(answer.body) ?: return null
        val known = namesAvatar(answer.body)
        if (info.id == SocialIdentity.current(graph.app)?.id) markProfiles(known)
        return apply(graph, info, avatarKnown = known)
    }

    /**
     * The stored identity with what the server says now (name, username, role, photo) when it is the same user. The
     * photo changes only when the answer is known to carry it ([avatarKnown]; by default when it names a link), so a
     * `User` of an older server or a short one never takes a photo away.
     */
    suspend fun apply(graph: AppGraph, info: UserInfo, avatarKnown: Boolean = info.avatar != null): SocialUser? {
        val current = SocialIdentity.current(graph.app) ?: return null
        if (info.id != current.id) return current
        val next =
            current.with(
                name = info.name.ifBlank { current.name },
                username = info.username?.takeIf { it.isNotBlank() },
                role = info.role?.takeIf { it.isNotBlank() } ?: current.role,
                avatar = if (avatarKnown) Avatars.clean(info.avatar) else current.avatar,
            )
        if (next.name != current.name || next.username != current.username || next.role != current.role || next.avatar != current.avatar) SocialIdentity.save(graph.app, next)
        return next
    }

    /** Direction marks and overrides (the server refuses names with them). */
    private fun isBidi(cp: Int): Boolean = cp == 0x061C || cp == 0x200E || cp == 0x200F || cp in 0x202A..0x202E || cp in 0x2066..0x2069

    /**
     * The name as the server accepts it: trimmed, 1..30 characters, no control characters, no direction marks, and at
     * least one visible character; null when it is not valid.
     */
    fun cleanName(raw: String?): String? {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty()) return null
        if (t.codePointCount(0, t.length) > NAME_MAX) return null
        var visible = false
        var i = 0
        while (i < t.length) {
            val cp = t.codePointAt(i)
            val type = Character.getType(cp)
            if (type == Character.CONTROL.toInt() || isBidi(cp)) return null
            if (type != Character.FORMAT.toInt() && !Character.isWhitespace(cp) && !Character.isSpaceChar(cp)) visible = true
            i += Character.charCount(cp)
        }
        return t.takeIf { visible }
    }

    /** A suggested name (the YouTube account name) cut to what the name field allows. */
    fun suggest(raw: String?): String {
        val t = raw?.trim().orEmpty().filterNot { Character.getType(it) == Character.CONTROL.toInt() }
        if (t.codePointCount(0, t.length) <= NAME_MAX) return t
        return t.substring(0, t.offsetByCodePoints(0, NAME_MAX)).trim()
    }

    /** Changes the display name on the server and here. */
    suspend fun rename(graph: AppGraph, name: String): SocialUser {
        val clean = cleanName(name) ?: throw SocialException(SocialProblem.BAD_REQUEST)
        val current = SocialIdentity.current(graph.app) ?: throw SocialException(SocialProblem.UNAUTHORIZED)
        val body = buildJsonObject { put("name", clean) }.toString()
        val answer = SocialClient.call(graph, "PATCH", "/v1/users/me", body)
        val dto = runCatching { json.decodeFromString(UserDto.serializer(), answer.body) }.getOrNull()
        val user = current.with(name = dto?.name?.takeIf { it.isNotBlank() } ?: clean)
        SocialIdentity.save(graph.app, user)
        return user
    }

    /** The server's answer on a username: whether it can be taken, and (server 0.4.0) up to 3 free names like it. */
    class NameAnswer(val check: NameCheck, val suggestions: List<String> = emptyList())

    /**
     * Reads `GET /v1/usernames/{name}` (`{"name","available","reason","suggestions"?}`); null when it is not such an
     * answer. Suggestions that break the rules here, repeat or equal [asked] are left out (server 0.3.2 sends none).
     */
    fun parseAvailability(text: String?, asked: String): NameAnswer? {
        val a = text?.let { runCatching { json.decodeFromString(Availability.serializer(), it) }.getOrNull() } ?: return null
        val check =
            when {
                a.available -> NameCheck.AVAILABLE
                a.reason == "taken" -> NameCheck.TAKEN
                a.reason == "reserved" -> NameCheck.RESERVED
                else -> NameCheck.INVALID
            }
        val list =
            if (check == NameCheck.AVAILABLE) emptyList()
            else a.suggestions.orEmpty().map { Usernames.normalize(it) }.filter { it != asked && Usernames.problem(it) == null }.distinct().take(3)
        return NameAnswer(check, list)
    }

    /**
     * Whether [name] (already as [Usernames.normalize] gives it) can be taken, with the server's suggestions. A
     * reserved name is asked too (the server suggests free names like it). Throws [SocialException].
     */
    suspend fun checkUsername(graph: AppGraph, name: String): NameAnswer {
        val p = Usernames.problem(name)
        if (p != null && p != Usernames.Problem.RESERVED) return NameAnswer(NameCheck.INVALID)
        val answer = SocialClient.call(graph, "GET", "/v1/usernames/" + name)
        return parseAvailability(answer.body, name) ?: throw SocialException(SocialProblem.SERVER, answer.status)
    }

    /** Sets the username (the server allows a change once in 30 days) and stores it. Throws [SocialException]. */
    suspend fun setUsername(graph: AppGraph, name: String): SocialUser {
        val clean = Usernames.normalize(name)
        if (Usernames.problem(clean) != null) throw SocialException(SocialProblem.BAD_REQUEST)
        val current = SocialIdentity.current(graph.app) ?: throw SocialException(SocialProblem.UNAUTHORIZED)
        val body = buildJsonObject { put("username", clean) }.toString()
        val answer = SocialClient.call(graph, "PUT", "/v1/users/me/username", body)
        val info = parseUser(answer.body)
        val next = current.with(username = info?.username?.takeIf { it.isNotBlank() } ?: clean, role = info?.role?.takeIf { it.isNotBlank() } ?: current.role)
        SocialIdentity.save(graph.app, next)
        return next
    }

    /** The message for a failed username change. */
    fun usernameMessage(p: SocialProblem): Int =
        when (p) {
            SocialProblem.TAKEN -> R.string.social_err_username_taken
            SocialProblem.RESERVED -> R.string.social_err_username_reserved
            SocialProblem.TOO_SOON -> R.string.social_err_username_too_soon
            SocialProblem.BAD_REQUEST -> R.string.social_err_username_invalid
            else -> SocialErrors.message(p)
        }

    /** The message for a failed name change. */
    fun nameMessage(p: SocialProblem): Int = if (p == SocialProblem.BAD_REQUEST) R.string.social_err_name else SocialErrors.message(p)
}
