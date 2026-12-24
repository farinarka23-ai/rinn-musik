package com.auvalys.music.feature.profile

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest

/**
 * The stats a profile shares (DENGAR-BERSAMA-2.md 2.2, 3.1), built from the app's own listening data: the summary, the
 * body of `PUT /v1/users/me/stats` and its hash. Pure (no Android, no database), tested on the JVM.
 *
 * Rules: songs that are files on the phone (ids that are not YouTube ids) never leave it, and neither do the artists
 * only those files have; at most 5 songs and 5 artists; strings capped like the server's `Song` (title 200, three
 * artists of 100, https covers of at most 500 characters, a length of 1 s to 24 h); minutes rounded down; numbers
 * kept in sane ranges; the body stays under the server's 8 KB. Not shared ("Tampilkan statistik di profil" off):
 * only the flag goes, every number 0 and the lists empty.
 */
internal object ProfileStatsBuilder {
    const val MAX_ITEMS = 5
    const val MAX_BYTES = 8_000
    private const val MINUTE = 60_000L
    private const val MAX_DAYS = 100_000
    private const val MAX_MINUTES = 60L * 24 * 365 * 100
    private const val MAX_PLAYS = 100_000_000L
    private val SONG_ID = Regex("^[A-Za-z0-9_-]{1,64}$")

    /** One song listened to in the last 30 days: its listening [ms] and its artists as (key, name). */
    class SongPlay(
        val id: String,
        val title: String,
        val artists: List<Pair<String, String>>,
        val thumb: String?,
        val durSec: Int?,
        val ms: Long,
    )

    /** An artist's best name and picture, by its key (the Kamu tab's artist keys). */
    class ArtistInfo(val key: String, val name: String, val thumb: String?)

    /** What the summary is made of. */
    class Input(
        val streak: Int,
        val best: Int,
        val msWeek: Long,
        val msMonth: Long,
        val msTotal: Long,
        val plays: Long,
        val songs: List<SongPlay>,
        val artists: List<ArtistInfo>,
    )

    /** A song id the server takes (YouTube ids; never "local:..." files of the phone). */
    fun shareable(id: String): Boolean = SONG_ID.matches(id)

    private fun minutes(ms: Long): Long = (ms.coerceAtLeast(0L) / MINUTE).coerceAtMost(MAX_MINUTES)

    private fun cover(url: String?): String? = ProfileJson.httpsOnly(url)

    private fun song(p: SongPlay): ProfileSong =
        ProfileSong(
            id = p.id,
            title = p.title.trim().ifEmpty { p.id }.take(200),
            artists = p.artists.map { it.second.trim().removeSuffix(" - Topic").take(100) }.filter { it.isNotEmpty() }.take(3),
            thumb = cover(p.thumb),
            dur = p.durSec?.takeIf { it in 1..86_400 },
        )

    /** The summary of [input] (its time is set when it is sent). */
    fun summary(input: Input): ProfileStatsData {
        val shared = input.songs.filter { shareable(it.id) && it.ms > 0 }.distinctBy { it.id }.sortedByDescending { it.ms }
        val songs = shared.take(MAX_ITEMS).map { song(it) }
        // artists: the listening of their shared songs only (an artist only phone files have stays on the phone)
        val sums = LinkedHashMap<String, Long>()
        val names = HashMap<String, String>()
        for (p in shared) {
            for ((key, name) in p.artists.distinctBy { it.first }) {
                sums[key] = (sums[key] ?: 0L) + p.ms
                names.putIfAbsent(key, name)
            }
        }
        val info = input.artists.associateBy { it.key }
        val artists =
            sums.entries.sortedByDescending { it.value }
                .mapNotNull { (key, _) ->
                    val i = info[key]
                    val name = (i?.name?.takeIf { it.isNotBlank() } ?: names[key]).orEmpty().trim().removeSuffix(" - Topic").take(100)
                    if (name.isEmpty()) null else ProfileArtist(name, cover(i?.thumb))
                }
                .distinctBy { it.name.lowercase() }
                .take(MAX_ITEMS)
        val streak = input.streak.coerceIn(0, MAX_DAYS)
        return ProfileStatsData(
            streak = streak,
            best = maxOf(input.best.coerceIn(0, MAX_DAYS), streak),
            minutesWeek = minutes(input.msWeek),
            minutesMonth = minutes(input.msMonth),
            minutesTotal = minutes(input.msTotal),
            plays = input.plays.coerceIn(0L, MAX_PLAYS),
            topSongs = songs,
            topArtists = artists,
        )
    }

    /** What goes when the stats are not shared: nothing but the flag. */
    val HIDDEN = ProfileStatsData()

    private fun songJson(s: ProfileSong): JsonObject =
        buildJsonObject {
            put("id", s.id)
            put("title", s.title)
            put("artists", buildJsonArray { s.artists.forEach { add(JsonPrimitive(it)) } })
            put("thumb", s.thumb?.let { JsonPrimitive(it) } ?: JsonNull)
            put("dur", s.dur?.let { JsonPrimitive(it) } ?: JsonNull)
        }

    private fun artistJson(a: ProfileArtist): JsonObject =
        buildJsonObject {
            put("name", a.name)
            if (a.thumb != null) put("thumb", a.thumb)
        }

    private fun bodyOf(s: ProfileStatsData, public: Boolean, at: Long?): String =
        buildJsonObject {
            put("public", public)
            put("streak", s.streak)
            put("best", s.best)
            put("minutesWeek", s.minutesWeek)
            put("minutesMonth", s.minutesMonth)
            put("minutesTotal", s.minutesTotal)
            put("plays", s.plays)
            put("topSongs", JsonArray(s.topSongs.map { songJson(it) }))
            put("topArtists", JsonArray(s.topArtists.map { artistJson(it) }))
            if (at != null) put("at", at)
        }.toString()

    /** [stats] as far as they may go out: all of them when [public], else [HIDDEN]; made to fit [MAX_BYTES]. */
    fun outgoing(stats: ProfileStatsData, public: Boolean): ProfileStatsData {
        if (!public) return HIDDEN
        var s = stats
        fun size() = bodyOf(s, true, Long.MAX_VALUE).toByteArray(Charsets.UTF_8).size
        if (size() > MAX_BYTES) s = s.copy(topArtists = s.topArtists.map { it.copy(thumb = null) })
        if (size() > MAX_BYTES) s = s.copy(topSongs = s.topSongs.map { it.copy(thumb = null) })
        while (size() > MAX_BYTES && (s.topSongs.isNotEmpty() || s.topArtists.isNotEmpty())) {
            s = if (s.topSongs.size >= s.topArtists.size) s.copy(topSongs = s.topSongs.dropLast(1)) else s.copy(topArtists = s.topArtists.dropLast(1))
        }
        return s
    }

    /** The body of `PUT /v1/users/me/stats` at [at] (client ms). */
    fun body(stats: ProfileStatsData, public: Boolean, at: Long): String = bodyOf(outgoing(stats, public), public, at)

    /** The hash of what would be sent, without its time: equal hashes need no new upload. */
    fun hash(stats: ProfileStatsData, public: Boolean): String {
        val md = MessageDigest.getInstance("SHA-256").digest(bodyOf(outgoing(stats, public), public, null).toByteArray(Charsets.UTF_8))
        return md.joinToString("") { "%02x".format(it) }
    }
}
