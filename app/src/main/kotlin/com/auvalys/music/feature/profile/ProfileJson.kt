package com.auvalys.music.feature.profile

import androidx.compose.runtime.Immutable
import com.auvalys.music.feature.social.Avatars
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** A song of a profile's top list (the server's `Song`: id, title, up to three artists, an https cover, seconds). */
@Immutable
@Serializable
internal data class ProfileSong(val id: String = "", val title: String = "", val artists: List<String> = emptyList(), val thumb: String? = null, val dur: Int? = null)

/** An artist of a profile's top list. */
@Immutable
@Serializable
internal data class ProfileArtist(val name: String = "", val thumb: String? = null)

/**
 * The stats a user shares on the profile (DENGAR-BERSAMA-2.md 2.2): the streak and the best one (days), minutes in the
 * last 7 and 30 days and in total, the number of plays, the top 5 songs and artists of the last 30 days, and when the
 * phone made them ([at], client ms).
 */
@Immutable
@Serializable
internal data class ProfileStatsData(
    val streak: Int = 0,
    val best: Int = 0,
    val minutesWeek: Long = 0L,
    val minutesMonth: Long = 0L,
    val minutesTotal: Long = 0L,
    val plays: Long = 0L,
    val topSongs: List<ProfileSong> = emptyList(),
    val topArtists: List<ProfileArtist> = emptyList(),
    val at: Long = 0L,
)

/** The person of a public profile. */
@Immutable
@Serializable
internal data class ProfileUser(
    val id: String = "",
    val name: String = "",
    val username: String? = null,
    val avatar: String? = null,
    val role: String? = null,
    val createdAt: Long = 0L,
) {
    val admin: Boolean get() = role == "admin"
}

/** `GET /v1/users/<id>/profile`: the person, and their stats when they share them (else null). */
@Immutable
internal data class PublicProfile(val user: ProfileUser, val stats: ProfileStatsData?)

/** The profile answers of the server (pure, tested). Unknown fields are skipped, missing ones take their defaults. */
internal object ProfileJson {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    @Serializable
    private class Dto(val user: ProfileUser? = null, val stats: ProfileStatsData? = null)

    /** Ids go into a path: only the characters the server's ids are made of. */
    fun safeId(id: String): Boolean = id.isNotEmpty() && id.length <= 64 && id.all { (it.isLetterOrDigit() && it.code < 128) || it == '_' || it == '-' }

    /** The profile in [text]; null when it is not one. Photos and covers are cleaned (the app's server and https only). */
    fun profile(text: String?): PublicProfile? {
        if (text.isNullOrBlank() || text.length > 256_000) return null
        val e = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val dto = runCatching { json.decodeFromJsonElement(Dto.serializer(), e) }.getOrNull() ?: return null
        val user = dto.user?.takeIf { it.id.isNotBlank() } ?: return null
        val clean = user.copy(name = user.name.trim().take(60), username = user.username?.trim()?.takeIf { it.isNotEmpty() }?.take(40), avatar = Avatars.clean(user.avatar))
        return PublicProfile(clean, dto.stats?.let { cleanStats(it) })
    }

    /** Stats as they may be shown: numbers not below 0, at most 5 songs and artists, covers https only. */
    fun cleanStats(s: ProfileStatsData): ProfileStatsData =
        s.copy(
            streak = s.streak.coerceAtLeast(0),
            best = maxOf(s.best, s.streak).coerceAtLeast(0),
            minutesWeek = s.minutesWeek.coerceAtLeast(0),
            minutesMonth = s.minutesMonth.coerceAtLeast(0),
            minutesTotal = s.minutesTotal.coerceAtLeast(0),
            plays = s.plays.coerceAtLeast(0),
            topSongs = s.topSongs.filter { it.id.isNotBlank() }.take(5).map { it.copy(title = it.title.ifBlank { it.id }, thumb = httpsOnly(it.thumb)) },
            topArtists = s.topArtists.filter { it.name.isNotBlank() }.take(5).map { it.copy(thumb = httpsOnly(it.thumb)) },
        )

    fun httpsOnly(url: String?): String? = url?.trim()?.takeIf { it.startsWith("https://") && it.length <= 500 && it.none { c -> c.isWhitespace() } }
}
