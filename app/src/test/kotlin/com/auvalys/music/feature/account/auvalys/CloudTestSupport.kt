package com.auvalys.music.feature.account.auvalys

import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.LyricsEntity
import com.auvalys.music.core.db.LyricsPickEntity
import com.auvalys.music.core.db.PinEntity
import com.auvalys.music.core.db.PlayEventEntity
import com.auvalys.music.core.db.PlayRemovalEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.feature.backup.FakeTarget
import com.auvalys.music.feature.backup.MigrateTarget
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream

/** A phone's data as plain lists, the source of a backup in the tests. */
internal class FakeSource : CloudSource {
    var settings: String? = null
    var aliasMap: Map<String, String> = emptyMap()
    var eq: String? = null
    var streak: Set<String> = emptySet()
    val artists = ArrayList<ArtistEntity>()
    val albums = ArrayList<AlbumEntity>()
    val podcasts = ArrayList<PodcastEntity>()
    val songs = ArrayList<SongEntity>()
    val playlists = ArrayList<Pair<PlaylistEntity, List<String>>>()
    val plays = ArrayList<PlayEventEntity>()
    val removals = ArrayList<PlayRemovalEntity>()
    val lyrics = ArrayList<LyricsEntity>()
    val picks = ArrayList<LyricsPickEntity>()
    val pins = ArrayList<PinEntity>()

    override suspend fun summary() =
        CloudCounts(
            songs = songs.size,
            playlists = playlists.size,
            liked = songs.count { it.likedAt != null },
            library = songs.count { it.addedAt != null },
            plays = plays.size,
            albums = albums.count { it.savedAt != null },
            artists = artists.count { it.followedAt != null },
            podcasts = podcasts.count { it.savedAt != null },
            lyrics = picks.size,
        )

    override suspend fun settingsJson() = settings

    override suspend fun aliases() = aliasMap

    override suspend fun equalizerJson() = eq

    override suspend fun streakRecoveries() = streak

    override suspend fun artists(each: (ArtistEntity) -> Unit) = artists.sortedBy { it.id }.forEach(each)

    override suspend fun albums(each: (AlbumEntity) -> Unit) = albums.sortedBy { it.id }.forEach(each)

    override suspend fun podcasts(each: (PodcastEntity) -> Unit) = podcasts.sortedBy { it.id }.forEach(each)

    override suspend fun songs(each: (SongEntity) -> Unit) = songs.sortedBy { it.id }.forEach(each)

    override suspend fun playlists(each: (PlaylistEntity, List<String>) -> Unit) = playlists.sortedBy { it.first.id }.forEach { each(it.first, it.second) }

    override suspend fun plays(each: (String, Long, Long) -> Unit) =
        plays.sortedWith(compareBy<PlayEventEntity> { it.songId }.thenBy { it.startedAt }).forEach { each(it.songId, it.startedAt, it.playedMs) }

    override suspend fun removals(each: (PlayRemovalEntity) -> Unit) = removals.forEach(each)

    override suspend fun lyrics(each: (LyricsEntity) -> Unit) = lyrics.sortedBy { it.songId }.forEach(each)

    override suspend fun picks(each: (LyricsPickEntity) -> Unit) = picks.sortedBy { it.songId }.forEach(each)

    override suspend fun pins(each: (PinEntity) -> Unit) = pins.sortedBy { it.id }.forEach(each)
}

/** The app as plain maps: the move's fake plus what only an Auvalys backup has. */
internal class FakeCloudTarget(val base: FakeTarget = FakeTarget()) : CloudTarget, MigrateTarget by base {
    val removals = ArrayList<PlayRemovalEntity>()
    val picks = LinkedHashMap<String, LyricsPickEntity>()
    val pins = LinkedHashMap<String, PinEntity>()
    val settingsWritten = ArrayList<String>()
    val eqMerges = ArrayList<Pair<String, Boolean>>()
    var streak: Set<String> = emptySet()
    var cleared = -1L

    override suspend fun countPlays(songId: String, from: Long, to: Long) = base.plays.count { it.songId == songId && it.startedAt >= from && it.startedAt < to }

    override suspend fun insertRemovals(rows: List<PlayRemovalEntity>) {
        removals += rows
        for (r in rows) base.removed += r.songId + "@" + r.day
    }

    override suspend fun picks(songIds: List<String>) = songIds.mapNotNull { picks[it] }

    override suspend fun insertPicks(rows: List<LyricsPickEntity>) {
        for (r in rows) picks.putIfAbsent(r.songId, r)
    }

    override suspend fun pinIds() = pins.keys.toSet()

    override suspend fun insertPins(rows: List<PinEntity>) {
        for (r in rows) pins.putIfAbsent(r.id, r)
    }

    override suspend fun applySettings(prefsArray: String): Int {
        settingsWritten += prefsArray
        return prefsArray.split("\"k\"").size - 1
    }

    override suspend fun mergeEqualizer(eqJson: String, curve: Boolean) {
        eqMerges += eqJson to curve
    }

    override suspend fun streakRecoveries() = streak

    override suspend fun saveStreakRecoveries(recoveries: Set<String>) {
        streak = recoveries
    }

    override suspend fun clearedUpToDay() = cleared
}

internal object CloudFixtures {
    /** 2026-11-29 12:00 UTC. */
    const val NOW = 1_795_953_600_000L
    const val DAY = 86_400_000L

    fun env(now: Long = NOW, months: Int = CloudFormat.DETAIL_MONTHS) = CloudBuildEnv(now, "5.0.0-test", "device-A", months)

    var ids = 0

    fun restoreEnv(now: Long = NOW) = CloudRestoreEnv(now, { Math.floorDiv(it, DAY) }, { "local:new-" + ids++ }, "Tanpa nama")

    /** The gzip bytes of a backup of [src]. */
    fun build(src: CloudSource, env: CloudBuildEnv = env()): Pair<ByteArray, CloudBuilt> {
        val out = ByteArrayOutputStream()
        val built = runBlocking { CloudBuilder(src, env).build(out) }
        return out.toByteArray() to built
    }

    fun json(gzip: ByteArray): String = GZIPInputStream(ByteArrayInputStream(gzip)).use { it.readBytes().decodeToString() }

    fun records(gzip: ByteArray): List<JsonObject> = GZIPInputStream(ByteArrayInputStream(gzip)).use { CloudReader.records(it).toList() }

    fun restore(gzip: ByteArray, target: FakeCloudTarget, settings: Boolean = false, now: Long = NOW): CloudRestoreResult =
        runBlocking { GZIPInputStream(ByteArrayInputStream(gzip)).use { CloudRestorer(target, restoreEnv(now), settings).run(CloudReader.records(it)) } }

    fun song(id: String, title: String = "Lagu $id", liked: Long? = null, added: Long? = null, duration: Int? = 200, thumb: String? = "https://lh3.googleusercontent.com/$id=w544-h544") =
        SongEntity(id = id, title = title, artistNames = "Artis $id", artistIds = "UC$id", albumTitle = "Album", durationSec = duration, thumbnailUrl = thumb, likedAt = liked, addedAt = added)

    /** A small library with a bit of everything. */
    fun smallLibrary(): FakeSource =
        FakeSource().apply {
            settings =
                """{"prefs":[
                    {"k":"theme_mode","t":"string","v":"dark"},
                    {"k":"crossfade_seconds","t":"int","v":4},
                    {"k":"perf_level","t":"string","v":"HIGH"},
                    {"k":"island_x","t":"float","v":0.4},
                    {"k":"local_last_scan_at","t":"long","v":123},
                    {"k":"youtube_cookie","t":"string","v":"SAPISID=very-secret-cookie"},
                    {"k":"spotify_sp_dc","t":"string","v":"spdc-secret-value"},
                    {"k":"account_name","t":"string","v":"secret-account"},
                    {"k":"lastfm_session_key","t":"string","v":"session-secret"},
                    {"k":"openrouter_api_key","t":"string","v":"key-secret"},
                    {"k":"artist_aliases","t":"string","v":"{}"},
                    {"k":"you_streak_recoveries","t":"set","v":["1:2"]}
                ]}"""
            aliasMap = mapOf("UCaaa" to "Nama Lain")
            eq = """{"sliderGains":[1.0,0,0,0,0,0,0,0,0,2.5],"userPresets":[{"name":"Bas","gains":[3,0,0,0,0,0,0,0,0,0],"createdAt":5}]}"""
            streak = setOf("20400:20399")
            artists += ArtistEntity("UCfollowed", "Artis Diikuti", "https://yt3.ggpht.com/a", isChannel = true, followedAt = NOW - 50 * DAY)
            artists += ArtistEntity("UCnot", "Tidak Diikuti")
            albums += AlbumEntity("MPREb_saved", "Album Tersimpan", artistNames = "Artis A", artistIds = "UCa", year = 2024, savedAt = NOW - 40 * DAY)
            podcasts += PodcastEntity("MPSPshow", "Podcast Kita", author = "Penyiar", savedAt = NOW - 30 * DAY)
            songs += song("song00001aa", liked = NOW - 10 * DAY, added = NOW - 11 * DAY)
            songs += song("song00002bb", added = NOW - 9 * DAY)
            songs += song("song00003cc", thumb = "file:///data/user/0/com.auvalys.music/files/covers_offline/x.jpg")
            songs += song("local:4711", title = "Rekaman Rumah", liked = NOW - 8 * DAY, duration = 96)
            songs += song("song00005ee").copy(blocked = true)
            playlists += PlaylistEntity("local:pl-1", "Santai", createdAt = NOW - 20 * DAY, updatedAt = NOW - 2 * DAY, thumbnailUrl = "file:///data/cover.jpg") to listOf("song00002bb", "song00001aa", "local:4711", "gone0000000")
            playlists += PlaylistEntity("PLremote123", "Playlist YouTube", remoteId = "PLremote123", editable = false, remoteSongCount = 42) to listOf("song00003cc")
            playlists += PlaylistEntity("auto:weekly", "Mingguan") to listOf("song00001aa")
            // recent plays, kept one by one
            for (i in 0 until 30) plays += PlayEventEntity(songId = "song00001aa", startedAt = NOW - i * DAY - 3_600_000L, playedMs = 180_000)
            plays += PlayEventEntity(songId = "local:4711", startedAt = NOW - 2 * DAY, playedMs = 90_000)
            // three years ago: condensed per song and month
            for (i in 0 until 5) plays += PlayEventEntity(songId = "song00002bb", startedAt = NOW - 1100 * DAY + i * DAY, playedMs = 200_000)
            removals += PlayRemovalEntity(songId = "song00001aa", day = (NOW - 400 * DAY) / DAY, at = NOW - 300 * DAY)
            lyrics += LyricsEntity("song00001aa", "lrclib", synced = "[00:01.00]Baris satu", offsetMs = 0, pinned = true, fetchedAt = 1)
            lyrics += LyricsEntity("song00002bb", "kugou", offsetMs = 750)
            lyrics += LyricsEntity("song00003cc", "lrclib", synced = "[00:01.00]bukan buatan sendiri", offsetMs = 0, romanize = false)
            picks += LyricsPickEntity("song00002bb", "kugou", NOW - 5 * DAY)
            pins += PinEntity("song:song00001aa", "song", "song00001aa", "Lagu 1", createdAt = NOW - DAY)
        }
}
