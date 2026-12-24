package com.auvalys.music.feature.account.auvalys

import android.database.Cursor
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.LyricsEntity
import com.auvalys.music.core.db.LyricsPickEntity
import com.auvalys.music.core.db.PinEntity
import com.auvalys.music.core.db.PlayRemovalEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.feature.backup.MigrateTarget
import com.auvalys.music.feature.backup.RoomMigrateTarget
import com.auvalys.music.feature.backup.SettingsJson
import com.auvalys.music.feature.sound.eq.EqData
import com.auvalys.music.feature.sound.eq.EqStore
import com.auvalys.music.feature.you.YouPrefs
import com.auvalys.music.playback.AtomicFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The account backup's queries over the existing tables (reads, inserts that skip existing rows, change marks). No
 * table, column or version changes: the database stays schema 1.
 */
@Dao
interface CloudDao {
    @Query("SELECT COUNT(*) FROM play_event WHERE songId = :songId AND startedAt >= :from AND startedAt < :to")
    suspend fun countPlays(songId: String, from: Long, to: Long): Int

    @Insert
    suspend fun insertRemovals(rows: List<PlayRemovalEntity>)

    @Query("SELECT * FROM lyrics_pick WHERE songId IN (:ids)")
    suspend fun picks(ids: List<String>): List<LyricsPickEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPicks(rows: List<LyricsPickEntity>)

    @Query("SELECT id FROM speed_dial_pin")
    suspend fun pinIds(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPins(rows: List<PinEntity>)

    /** How full the phone is (the restore offer). */
    @Query(
        "SELECT (SELECT COUNT(*) FROM song WHERE likedAt IS NOT NULL) AS liked, " +
            "(SELECT COUNT(*) FROM song WHERE addedAt IS NOT NULL) AS library, " +
            "(SELECT COUNT(*) FROM playlist WHERE remoteId IS NULL AND id NOT LIKE 'auto:%' AND id NOT LIKE 'stats:%') AS ownPlaylists, " +
            "(SELECT COUNT(*) FROM play_event) AS plays",
    )
    suspend fun localCounts(): LocalCounts

    // ---- marks of a change worth a backup (each runs again when one of its tables changes)

    /** Likes, the library and blocked songs (runs after every play too, so it reads only indexed columns and counts). */
    @Query(
        "SELECT (SELECT COUNT(*) || '.' || COALESCE(SUM(likedAt), 0) FROM song WHERE likedAt IS NOT NULL) || '|' || " +
            "(SELECT COUNT(*) || '.' || COALESCE(SUM(addedAt), 0) FROM song WHERE addedAt IS NOT NULL) || '|' || " +
            "(SELECT COUNT(*) FROM song WHERE blocked = 1)",
    )
    fun libraryMark(): Flow<String>

    @Query(
        "SELECT (SELECT COUNT(*) || '.' || COALESCE(SUM(updatedAt), 0) || '.' || COALESCE(SUM(LENGTH(title)), 0) || '.' || COALESCE(SUM(pinned), 0) FROM playlist) || '|' || " +
            "(SELECT COUNT(*) || '.' || COALESCE(SUM(position * 7 + LENGTH(songId)), 0) FROM playlist_song)",
    )
    fun playlistMark(): Flow<String>

    @Query(
        "SELECT (SELECT COUNT(*) || '.' || COALESCE(SUM(savedAt), 0) FROM album WHERE savedAt IS NOT NULL) || '|' || " +
            "(SELECT COUNT(*) || '.' || COALESCE(SUM(followedAt), 0) FROM artist WHERE followedAt IS NOT NULL) || '|' || " +
            "(SELECT COUNT(*) || '.' || COALESCE(SUM(savedAt), 0) FROM podcast WHERE savedAt IS NOT NULL) || '|' || " +
            "(SELECT COUNT(*) || '.' || COALESCE(SUM(pickedAt), 0) FROM lyrics_pick) || '|' || " +
            "(SELECT COUNT(*) FROM speed_dial_pin)",
    )
    fun savedMark(): Flow<String>

    @Query("SELECT COUNT(*) FROM play_event")
    fun playCount(): Flow<Long>
}

/** The plain-SQL cursor reads of a backup (the songs of a big library never sit in memory as a list). */
private fun AppGraph.each(sql: String, row: (Cursor) -> Unit) {
    db.openHelper.readableDatabase.query(sql).use { c -> while (c.moveToNext()) row(c) }
}

private fun Cursor.str(name: String): String? = getColumnIndex(name).takeIf { it >= 0 && !isNull(it) }?.let { getString(it) }

private fun Cursor.lng(name: String): Long? = getColumnIndex(name).takeIf { it >= 0 && !isNull(it) }?.let { getLong(it) }

private fun Cursor.flag(name: String): Boolean = (lng(name) ?: 0L) != 0L

/** The app's data as the source of an account backup (cursors, the settings store, the equalizer file). */
internal class RoomCloudSource(private val graph: AppGraph) : CloudSource {
    override suspend fun summary(): CloudCounts =
        withContext(Dispatchers.IO) {
            var out = CloudCounts()
            graph.each(
                "SELECT (SELECT COUNT(*) FROM song WHERE $SONGS) AS songs, " +
                    "(SELECT COUNT(*) FROM playlist WHERE id NOT LIKE 'auto:%' AND id NOT LIKE 'stats:%') AS playlists, " +
                    "(SELECT COUNT(*) FROM song WHERE likedAt IS NOT NULL) AS liked, " +
                    "(SELECT COUNT(*) FROM song WHERE addedAt IS NOT NULL) AS library, " +
                    "(SELECT COUNT(*) FROM play_event) AS plays, " +
                    "(SELECT COUNT(*) FROM album WHERE savedAt IS NOT NULL) AS albums, " +
                    "(SELECT COUNT(*) FROM artist WHERE followedAt IS NOT NULL) AS artists, " +
                    "(SELECT COUNT(*) FROM podcast WHERE savedAt IS NOT NULL) AS podcasts, " +
                    "(SELECT COUNT(*) FROM lyrics_pick) AS lyrics",
            ) { c ->
                fun n(k: String) = (c.lng(k) ?: 0L).toInt()
                out = CloudCounts(n("songs"), n("playlists"), n("liked"), n("library"), n("plays"), n("albums"), n("artists"), n("podcasts"), n("lyrics"))
            }
            out
        }

    override suspend fun settingsJson(): String? {
        val prefs = withTimeoutOrNull(5_000) { graph.prefs.snapshot.filterNotNull().first() } ?: return null
        return SettingsJson.write(prefs).toString()
    }

    override suspend fun aliases(): Map<String, String> = runCatching { com.auvalys.music.ui.screens.pages.ArtistAliases.read(graph.prefs) }.getOrDefault(emptyMap()).toSortedMap()

    override suspend fun equalizerJson(): String? = withContext(Dispatchers.IO) { AtomicFiles.read(File(graph.app.filesDir, "eq/eq.json")) }

    override suspend fun streakRecoveries(): Set<String> = graph.prefs.now(YouPrefs.StreakRecoveries)

    override suspend fun artists(each: (ArtistEntity) -> Unit) =
        withContext(Dispatchers.IO) {
            graph.each("SELECT * FROM artist WHERE followedAt IS NOT NULL ORDER BY id") { c ->
                each(ArtistEntity(c.str("id").orEmpty(), c.str("name").orEmpty(), c.str("thumbnailUrl"), c.flag("isChannel"), c.lng("followedAt"), 0L, c.flag("podcastChannel")))
            }
        }

    override suspend fun albums(each: (AlbumEntity) -> Unit) =
        withContext(Dispatchers.IO) {
            graph.each("SELECT * FROM album WHERE savedAt IS NOT NULL ORDER BY id") { c ->
                each(
                    AlbumEntity(
                        id = c.str("id").orEmpty(),
                        title = c.str("title").orEmpty(),
                        artistNames = c.str("artistNames").orEmpty(),
                        artistIds = c.str("artistIds").orEmpty(),
                        year = c.lng("year")?.toInt(),
                        thumbnailUrl = c.str("thumbnailUrl"),
                        playlistId = c.str("playlistId"),
                        songCount = c.lng("songCount")?.toInt(),
                        savedAt = c.lng("savedAt"),
                        uploaded = c.flag("uploaded"),
                    ),
                )
            }
        }

    override suspend fun podcasts(each: (PodcastEntity) -> Unit) =
        withContext(Dispatchers.IO) {
            graph.each("SELECT * FROM podcast WHERE savedAt IS NOT NULL ORDER BY id") { c ->
                each(PodcastEntity(c.str("id").orEmpty(), c.str("title").orEmpty(), c.str("author"), c.str("thumbnailUrl"), c.str("channelId"), c.lng("savedAt"), 0L, c.lng("episodeCount")?.toInt()))
            }
        }

    override suspend fun songs(each: (SongEntity) -> Unit) =
        withContext(Dispatchers.IO) {
            graph.each(
                "SELECT id, title, artistNames, artistIds, albumId, albumTitle, durationSec, thumbnailUrl, explicit, isVideo, likedAt, addedAt, blocked, uploaded, episode " +
                    "FROM song WHERE $SONGS ORDER BY id",
            ) { c ->
                each(
                    SongEntity(
                        id = c.str("id").orEmpty(),
                        title = c.str("title").orEmpty(),
                        artistNames = c.str("artistNames").orEmpty(),
                        artistIds = c.str("artistIds").orEmpty(),
                        albumId = c.str("albumId"),
                        albumTitle = c.str("albumTitle"),
                        durationSec = c.lng("durationSec")?.toInt(),
                        thumbnailUrl = c.str("thumbnailUrl"),
                        explicit = c.flag("explicit"),
                        isVideo = c.flag("isVideo"),
                        likedAt = c.lng("likedAt"),
                        addedAt = c.lng("addedAt"),
                        blocked = c.flag("blocked"),
                        uploaded = c.flag("uploaded"),
                        episode = c.flag("episode"),
                    ),
                )
            }
        }

    override suspend fun playlists(each: (PlaylistEntity, List<String>) -> Unit) =
        withContext(Dispatchers.IO) {
            val lists = ArrayList<PlaylistEntity>()
            graph.each("SELECT * FROM playlist WHERE id NOT LIKE 'auto:%' AND id NOT LIKE 'stats:%' ORDER BY id") { c ->
                lists +=
                    PlaylistEntity(
                        id = c.str("id").orEmpty(),
                        title = c.str("title").orEmpty(),
                        author = c.str("author"),
                        thumbnailUrl = c.str("thumbnailUrl"),
                        remoteId = c.str("remoteId"),
                        editable = c.flag("editable"),
                        pinned = c.flag("pinned"),
                        createdAt = c.lng("createdAt") ?: 0L,
                        updatedAt = c.lng("updatedAt") ?: 0L,
                        importedFrom = c.str("importedFrom"),
                        remoteSongCount = c.lng("remoteSongCount")?.toInt(),
                    )
            }
            val dao = graph.db.migrate()
            for (p in lists) each(p, dao.playlistSongIds(p.id))
        }

    override suspend fun plays(each: (String, Long, Long) -> Unit) =
        withContext(Dispatchers.IO) {
            graph.db.openHelper.readableDatabase.query("SELECT songId, startedAt, playedMs FROM play_event ORDER BY songId, startedAt, id").use { c ->
                while (c.moveToNext()) {
                    if (c.isNull(0)) continue
                    each(c.getString(0), c.getLong(1), c.getLong(2))
                }
            }
        }

    override suspend fun removals(each: (PlayRemovalEntity) -> Unit) =
        withContext(Dispatchers.IO) {
            graph.each("SELECT songId, day, at FROM play_removal ORDER BY songId, day, at") { c -> each(PlayRemovalEntity(songId = c.str("songId").orEmpty(), day = c.lng("day") ?: 0L, at = c.lng("at") ?: 0L)) }
        }

    override suspend fun lyrics(each: (LyricsEntity) -> Unit) =
        withContext(Dispatchers.IO) {
            graph.each("SELECT songId, source, synced, plain, offsetMs, pinned, romanize FROM lyrics WHERE pinned = 1 OR offsetMs != 0 OR romanize = 0 ORDER BY songId") { c ->
                val pinned = c.flag("pinned")
                each(
                    LyricsEntity(
                        songId = c.str("songId").orEmpty(),
                        source = c.str("source").orEmpty(),
                        synced = if (pinned) c.str("synced") else null,
                        plain = if (pinned) c.str("plain") else null,
                        offsetMs = (c.lng("offsetMs") ?: 0L).toInt(),
                        pinned = pinned,
                        romanize = (c.lng("romanize") ?: 1L) != 0L,
                    ),
                )
            }
        }

    override suspend fun picks(each: (LyricsPickEntity) -> Unit) =
        withContext(Dispatchers.IO) {
            graph.each("SELECT songId, source, pickedAt FROM lyrics_pick ORDER BY songId") { c -> each(LyricsPickEntity(c.str("songId").orEmpty(), c.str("source").orEmpty(), c.lng("pickedAt") ?: 0L)) }
        }

    override suspend fun pins(each: (PinEntity) -> Unit) =
        withContext(Dispatchers.IO) {
            graph.each("SELECT * FROM speed_dial_pin ORDER BY id") { c ->
                each(PinEntity(c.str("id").orEmpty(), c.str("type").orEmpty(), c.str("targetId").orEmpty(), c.str("title").orEmpty(), c.str("subtitle"), c.str("thumbnailUrl"), c.flag("explicit"), c.lng("createdAt") ?: 0L))
            }
        }

    private companion object {
        /** The songs a backup keeps. */
        const val SONGS =
            "likedAt IS NOT NULL OR addedAt IS NOT NULL OR blocked = 1 " +
                "OR id IN (SELECT songId FROM play_event) " +
                "OR id IN (SELECT songId FROM playlist_song WHERE playlistId NOT LIKE 'auto:%' AND playlistId NOT LIKE 'stats:%') " +
                "OR id IN (SELECT songId FROM lyrics_pick) " +
                "OR id IN (SELECT songId FROM lyrics WHERE pinned = 1 OR offsetMs != 0 OR romanize = 0) " +
                "OR id IN (SELECT songId FROM play_removal)"
    }
}

/** The app as the target of a restore: the move's Room target plus what only an Auvalys backup has. */
internal class RoomCloudTarget(private val graph: AppGraph, private val base: MigrateTarget = RoomMigrateTarget(graph)) : CloudTarget, MigrateTarget by base {
    private val dao = graph.db.cloud()
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun countPlays(songId: String, from: Long, to: Long): Int = dao.countPlays(songId, from, to)

    override suspend fun insertRemovals(rows: List<PlayRemovalEntity>) {
        for (part in rows.chunked(500)) dao.insertRemovals(part)
    }

    override suspend fun picks(songIds: List<String>): List<LyricsPickEntity> = if (songIds.isEmpty()) emptyList() else songIds.chunked(500).flatMap { dao.picks(it) }

    override suspend fun insertPicks(rows: List<LyricsPickEntity>) {
        for (part in rows.chunked(500)) dao.insertPicks(part)
    }

    override suspend fun pinIds(): Set<String> = dao.pinIds().toHashSet()

    override suspend fun insertPins(rows: List<PinEntity>) = dao.insertPins(rows)

    override suspend fun applySettings(prefsArray: String): Int = SettingsJson.restore(graph, JSONObject().put("prefs", JSONArray(prefsArray)))

    override suspend fun mergeEqualizer(eqJson: String, curve: Boolean) {
        val data = runCatching { json.decodeFromString(EqData.serializer(), eqJson) }.getOrNull() ?: return
        EqStore.mergeFrom(data, curve)
    }

    override suspend fun streakRecoveries(): Set<String> = graph.prefs.now(YouPrefs.StreakRecoveries)

    override suspend fun saveStreakRecoveries(recoveries: Set<String>) = graph.prefs.set(YouPrefs.StreakRecoveries, recoveries)

    override suspend fun clearedUpToDay(): Long = graph.prefs.now(YouPrefs.ClearedUpToDay)
}
