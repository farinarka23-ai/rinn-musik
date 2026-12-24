package com.auvalys.music.feature.profile

import com.auvalys.music.AppGraph
import com.auvalys.music.feature.social.SocialAccount
import com.auvalys.music.feature.social.SocialClient
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.feature.social.SocialProblem
import com.auvalys.music.feature.social.SocialUser

/**
 * The profile calls of the app's server 0.5.0 (DENGAR-BERSAMA-2.md 2.1, 2.2): the profile photo, the shared stats and
 * someone's public profile. Errors are [SocialException]s; an older server answers 404 on these routes, which marks
 * profiles as missing ([SocialAccount.profiles]) so the screens hide them quietly.
 */
internal object ProfileApi {
    private const val CACHE_MS = 120_000L
    private const val CACHE_SIZE = 40

    private class Cached(val profile: PublicProfile, val at: Long)

    private val cache = object : LinkedHashMap<String, Cached>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached>?): Boolean = size > CACHE_SIZE
    }

    /** A profile read in the last two minutes (the sheet opens at once when it is tapped again). */
    fun cached(userId: String): PublicProfile? =
        synchronized(cache) { cache[userId]?.takeIf { System.currentTimeMillis() - it.at < CACHE_MS }?.profile }

    private fun remember(p: PublicProfile) {
        synchronized(cache) { cache[p.user.id] = Cached(p, System.currentTimeMillis()) }
    }

    /** Forgets a cached profile (its photo was removed by an admin, or the user changed their own). */
    fun forget(userId: String) {
        synchronized(cache) { cache.remove(userId) }
    }

    /** `GET /v1/users/<id>/profile`. Throws [SocialException] (NOT_FOUND for a user who is gone, or an older server). */
    suspend fun profile(graph: AppGraph, userId: String): PublicProfile {
        if (!ProfileJson.safeId(userId)) throw SocialException(SocialProblem.NOT_FOUND)
        val answer = SocialClient.call(graph, "GET", "/v1/users/$userId/profile")
        val p = ProfileJson.profile(answer.body) ?: throw SocialException(SocialProblem.SERVER, answer.status)
        SocialAccount.markProfiles(true)
        remember(p)
        return p
    }

    /** The phone's own identity with the photo of a `User` answer (the answer of the photo routes). */
    private suspend fun applyUser(graph: AppGraph, body: String, fallbackAvatar: String?, clearOnFailure: Boolean): SocialUser? {
        val info = SocialAccount.parseUser(body)
        val me = SocialIdentity.current(graph.app) ?: return null
        val next =
            if (info != null && info.id == me.id) {
                SocialAccount.apply(graph, info, avatarKnown = true)
            } else if (clearOnFailure || fallbackAvatar != null) {
                me.with(avatar = fallbackAvatar).also { SocialIdentity.save(graph.app, it) }
            } else {
                me
            }
        forget(me.id)
        return next
    }

    /** `PUT /v1/users/me/avatar` with a JPEG made by [AvatarPhoto]; the new link is stored with the identity at once. */
    suspend fun uploadAvatar(graph: AppGraph, jpeg: ByteArray): SocialUser? =
        try {
            val answer = SocialClient.callBytes(graph, "PUT", "/v1/users/me/avatar", jpeg, "image/jpeg")
            SocialAccount.markProfiles(true)
            applyUser(graph, answer.body, fallbackAvatar = null, clearOnFailure = false).also {
                // an answer without the link: read the user again so the new photo shows
                if (it?.avatar == null) runCatching { SocialAccount.refreshMe(graph) }
            }
        } catch (e: SocialException) {
            if (e.problem == SocialProblem.NOT_FOUND) SocialAccount.markProfiles(false)
            throw e
        }

    /** `DELETE /v1/users/me/avatar`. */
    suspend fun deleteAvatar(graph: AppGraph): SocialUser? {
        val answer = SocialClient.call(graph, "DELETE", "/v1/users/me/avatar")
        SocialAccount.markProfiles(true)
        return applyUser(graph, answer.body, fallbackAvatar = null, clearOnFailure = true)
    }

    /** `PUT /v1/users/me/stats` with a body of [ProfileStatsBuilder.body]. */
    suspend fun putStats(graph: AppGraph, body: String) {
        try {
            SocialClient.call(graph, "PUT", "/v1/users/me/stats", body)
            SocialAccount.markProfiles(true)
        } catch (e: SocialException) {
            if (e.problem == SocialProblem.NOT_FOUND) SocialAccount.markProfiles(false)
            throw e
        }
    }
}
