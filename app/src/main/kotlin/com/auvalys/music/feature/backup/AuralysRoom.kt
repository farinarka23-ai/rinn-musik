package com.auvalys.music.feature.backup

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.withTransaction
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.LyricsEntity
import com.auvalys.music.core.db.PlayEventEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistSongEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.RecognitionEntity
import com.auvalys.music.core.db.SearchQueryEntity
import com.auvalys.music.core.db.SongEntity
import java.io.File

/**
 * Queries of "Pindahkan dari Auralys" over the existing tables (reads, inserts that skip existing rows, merges). The
 * schema is not touched: no table, column or version changes.
 */
@Dao
interface MigrateDao {
    @Query("SELECT * FROM song WHERE id IN (:ids)")
    suspend fun songs(ids: List<String>): List<SongEntity>

    @Upsert
    suspend fun upsertSongs(songs: List<SongEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSongs(songs: List<SongEntity>): List<Long>

    @Query("SELECT * FROM song WHERE id LIKE 'local:%'")
    suspend fun phoneSongs(): List<SongEntity>

    @Query("SELECT * FROM artist WHERE id IN (:ids)")
    suspend fun artists(ids: List<String>): List<ArtistEntity>

    @Upsert
    suspend fun upsertArtists(artists: List<ArtistEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertArtists(artists: List<ArtistEntity>): List<Long>

    @Query("SELECT * FROM album WHERE id IN (:ids)")
    suspend fun albums(ids: List<String>): List<AlbumEntity>

    @Upsert
    suspend fun upsertAlbums(albums: List<AlbumEntity>)

    @Query("SELECT * FROM podcast WHERE id IN (:ids)")
    suspend fun podcasts(ids: List<String>): List<PodcastEntity>

    @Upsert
    suspend fun upsertPodcasts(podcasts: List<PodcastEntity>)

    @Query("SELECT * FROM playlist")
    suspend fun playlists(): List<PlaylistEntity>

    @Query("SELECT songId FROM playlist_song WHERE playlistId = :id ORDER BY position")
    suspend fun playlistSongIds(id: String): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntries(entries: List<PlaylistSongEntity>)

    @Query("SELECT songId, startedAt FROM play_event WHERE startedAt IN (:times)")
    suspend fun playKeys(times: List<Long>): List<MigratePlayKey>

    @Query("SELECT songId, day FROM play_removal WHERE songId IN (:songIds)")
    suspend fun removals(songIds: List<String>): List<MigrateRemoval>

    @Insert
    suspend fun insertPlays(plays: List<PlayEventEntity>)

    @Query(
        "UPDATE song SET playCount = playCount + :count, totalPlayMs = totalPlayMs + :ms, " +
            "lastPlayedAt = MAX(COALESCE(lastPlayedAt, 0), :at) WHERE id = :id",
    )
    suspend fun addPlays(id: String, count: Int, ms: Long, at: Long)

    @Query("SELECT * FROM lyrics WHERE songId IN (:ids)")
    suspend fun lyrics(ids: List<String>): List<LyricsEntity>

    @Upsert
    suspend fun upsertLyrics(lyrics: List<LyricsEntity>)

    @Query("SELECT `query` FROM search_query")
    suspend fun searchQueries(): List<String>

    @Query("SELECT MIN(usedAt) FROM search_query")
    suspend fun oldestSearch(): Long?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSearches(searches: List<SearchQueryEntity>): List<Long>

    @Query("SELECT recognizedAt, title FROM recognition")
    suspend fun recognitionKeys(): List<MigrateRecognitionKey>

    @Insert
    suspend fun insertRecognitions(rows: List<RecognitionEntity>)

    @Query("SELECT songId, state FROM download WHERE songId IN (:ids)")
    suspend fun downloadStates(ids: List<String>): List<MigrateDownloadState>
}

data class MigratePlayKey(val songId: String, val startedAt: Long)

data class MigrateRemoval(val songId: String, val day: Long)

data class MigrateRecognitionKey(val recognizedAt: Long, val title: String)

data class MigrateDownloadState(val songId: String, val state: String)

/** The app's database as the target of a move. */
internal class RoomMigrateTarget(private val graph: AppGraph) : MigrateTarget {
    private val db = graph.db
    private val dao = db.migrate()

    override suspend fun <T> transaction(block: suspend () -> T): T = db.withTransaction { block() }

    override suspend fun songs(ids: List<String>): List<SongEntity> = if (ids.isEmpty()) emptyList() else dao.songs(ids)

    override suspend fun upsertSongs(songs: List<SongEntity>) = dao.upsertSongs(songs)

    override suspend fun insertSongsIfAbsent(songs: List<SongEntity>) {
        for (part in songs.chunked(500)) dao.insertSongs(part)
    }

    override suspend fun phoneSongs(): List<SongEntity> = dao.phoneSongs()

    override suspend fun artists(ids: List<String>): List<ArtistEntity> = if (ids.isEmpty()) emptyList() else dao.artists(ids)

    override suspend fun upsertArtists(artists: List<ArtistEntity>) = dao.upsertArtists(artists)

    override suspend fun insertArtistsIfAbsent(artists: List<ArtistEntity>) {
        dao.insertArtists(artists)
    }

    override suspend fun albums(ids: List<String>): List<AlbumEntity> = if (ids.isEmpty()) emptyList() else dao.albums(ids)

    override suspend fun upsertAlbums(albums: List<AlbumEntity>) = dao.upsertAlbums(albums)

    override suspend fun podcasts(ids: List<String>): List<PodcastEntity> = if (ids.isEmpty()) emptyList() else dao.podcasts(ids)

    override suspend fun upsertPodcasts(podcasts: List<PodcastEntity>) = dao.upsertPodcasts(podcasts)

    override suspend fun playlists(): List<PlaylistEntity> = dao.playlists()

    override suspend fun playlistSongIds(playlistId: String): List<String> = dao.playlistSongIds(playlistId)

    override suspend fun insertPlaylist(playlist: PlaylistEntity, entries: List<PlaylistSongEntity>) {
        if (dao.insertPlaylist(playlist) == -1L) return
        for (part in entries.chunked(500)) dao.insertEntries(part)
    }

    override suspend fun playKeys(startTimes: List<Long>): Set<String> =
        if (startTimes.isEmpty()) emptySet() else dao.playKeys(startTimes).mapTo(HashSet()) { it.songId + "@" + it.startedAt }

    override suspend fun removedPlays(songIds: List<String>): Set<String> =
        if (songIds.isEmpty()) emptySet() else dao.removals(songIds).mapTo(HashSet()) { it.songId + "@" + it.day }

    override suspend fun insertPlays(plays: List<PlayEventEntity>) = dao.insertPlays(plays)

    override suspend fun addPlays(songId: String, count: Int, ms: Long, lastAt: Long) = dao.addPlays(songId, count, ms, lastAt)

    override suspend fun lyrics(songIds: List<String>): List<LyricsEntity> = if (songIds.isEmpty()) emptyList() else dao.lyrics(songIds)

    override suspend fun upsertLyrics(lyrics: List<LyricsEntity>) = dao.upsertLyrics(lyrics)

    override suspend fun searchQueries(): List<String> = dao.searchQueries()

    override suspend fun oldestSearch(): Long? = dao.oldestSearch()

    override suspend fun insertSearches(searches: List<SearchQueryEntity>): Int =
        searches.chunked(500).sumOf { part -> dao.insertSearches(part).count { it != -1L } }

    override suspend fun recognitionKeys(): Set<String> = dao.recognitionKeys().mapTo(HashSet()) { MigrateRules.recognitionKey(it.recognizedAt, it.title) }

    override suspend fun insertRecognitions(rows: List<RecognitionEntity>) = dao.insertRecognitions(rows)

    override suspend fun downloadStates(songIds: List<String>): Map<String, String> =
        if (songIds.isEmpty()) emptyMap() else dao.downloadStates(songIds).associate { it.songId to it.state }

    override suspend fun aliases(): Map<String, String>? = com.auvalys.music.feature.sync.SyncHooks.aliases?.load()

    override suspend fun saveAliases(aliases: Map<String, String>) {
        com.auvalys.music.feature.sync.SyncHooks.aliases?.save(aliases)
    }
}

/** The staged copy of the old database, opened read-write so its write-ahead log is applied. */
internal class AndroidOldDb private constructor(private val db: SQLiteDatabase) : OldDb {
    override fun columns(table: String): Set<String>? =
        db.rawQuery("PRAGMA table_info(\"$table\")", null).use { c ->
            val i = c.getColumnIndex("name")
            if (i < 0) return null
            val out = HashSet<String>()
            while (c.moveToNext()) out += c.getString(i)
            out.takeIf { it.isNotEmpty() }
        }

    override fun rows(sql: String, args: List<String>): List<Map<String, Any?>> =
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            val names = c.columnNames
            val out = ArrayList<Map<String, Any?>>(c.count.coerceAtLeast(0))
            while (c.moveToNext()) {
                val row = HashMap<String, Any?>(names.size * 2)
                for (i in names.indices) {
                    row[names[i]] =
                        when (c.getType(i)) {
                            Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                            Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                            Cursor.FIELD_TYPE_STRING -> c.getString(i)
                            else -> null
                        }
                }
                out += row
            }
            out
        }

    override fun userVersion(): Int = db.version

    fun close() {
        runCatching { db.close() }
    }

    companion object {
        fun open(file: File): AndroidOldDb = AndroidOldDb(SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS))
    }
}
