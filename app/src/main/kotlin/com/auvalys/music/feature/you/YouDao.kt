package com.auvalys.music.feature.you

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.PlayEventEntity
import com.auvalys.music.core.db.PlayRemovalEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.SongEntity
import kotlinx.coroutines.flow.Flow

/** One stored play with its song (history list). */
data class HistoryEntry(
    val eventId: Long,
    val startedAt: Long,
    val playedMs: Long,
    @Embedded val song: SongEntity,
)

/** How much a song was listened to in a period. */
data class SongStat(
    @Embedded val song: SongEntity,
    val plays: Int,
    val ms: Long,
)

/** Listening data for the You tab: history, stats, streak and recap (read from play_event and song). */
@Dao
interface YouDao {
    // ---- streak -----------------------------------------------------------------------------------------------------

    /** Local days (epoch day, by [offsetMs] = the time zone offset) that have at least one play, newest first. */
    @Query("SELECT DISTINCT (startedAt + :offsetMs) / 86400000 AS day FROM play_event ORDER BY day DESC")
    fun playDays(offsetMs: Long): Flow<List<Long>>

    @Query("SELECT DISTINCT (startedAt + :offsetMs) / 86400000 AS day FROM play_event ORDER BY day DESC")
    suspend fun playDaysNow(offsetMs: Long): List<Long>

    /** Changes whenever plays are added or removed (the streak re-checks on it). */
    @Query("SELECT COUNT(*) FROM play_event")
    fun playCount(): Flow<Int>

    @Query("SELECT IFNULL(SUM(playedMs), 0) FROM play_event WHERE startedAt >= :from")
    suspend fun playedMsSince(from: Long): Long

    @Query("SELECT MIN(startedAt) FROM play_event")
    suspend fun firstPlayAt(): Long?

    /** Years (local time) that have plays, newest first. */
    @Query(
        "SELECT DISTINCT CAST(strftime('%Y', startedAt / 1000, 'unixepoch', 'localtime') AS INTEGER) AS y " +
            "FROM play_event ORDER BY y DESC",
    )
    suspend fun playYears(): List<Int>

    // ---- history ----------------------------------------------------------------------------------------------------

    @Query(
        "SELECT play_event.id AS eventId, play_event.startedAt AS startedAt, play_event.playedMs AS playedMs, song.* " +
            "FROM play_event JOIN song ON song.id = play_event.songId " +
            "ORDER BY play_event.startedAt DESC LIMIT :limit",
    )
    fun history(limit: Int): Flow<List<HistoryEntry>>

    @Query("SELECT * FROM play_event WHERE id = :id")
    suspend fun event(id: Long): PlayEventEntity?

    @Query("DELETE FROM play_event WHERE id = :id")
    suspend fun deleteEvent(id: Long)

    @Query("UPDATE song SET totalPlayMs = MAX(0, totalPlayMs - :ms), playCount = MAX(0, playCount - 1) WHERE id = :songId")
    suspend fun subtractPlay(songId: String, ms: Long)

    @Insert
    suspend fun insertRemoval(removal: PlayRemovalEntity)

    // ---- stats and recap --------------------------------------------------------------------------------------------

    /** Every song played in [from, to), most listened first. */
    @Query(
        "SELECT song.*, COUNT(play_event.id) AS plays, SUM(play_event.playedMs) AS ms " +
            "FROM play_event JOIN song ON song.id = play_event.songId " +
            "WHERE play_event.startedAt >= :from AND play_event.startedAt < :to " +
            "GROUP BY play_event.songId ORDER BY ms DESC",
    )
    suspend fun songStats(from: Long, to: Long): List<SongStat>

    @Query("SELECT * FROM artist WHERE id IN (:ids)")
    suspend fun artists(ids: List<String>): List<ArtistEntity>

    @Query("SELECT * FROM album WHERE id IN (:ids)")
    suspend fun albums(ids: List<String>): List<AlbumEntity>

    @Query("SELECT * FROM playlist WHERE id IN ('auto:weekly_most', 'auto:monthly_most')")
    fun statsPlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT COUNT(*) FROM playlist WHERE id IN ('auto:weekly_most', 'auto:monthly_most')")
    suspend fun statsPlaylistCount(): Int

    /** Saved YouTube playlists that look like YouTube's own recaps. */
    @Query("SELECT * FROM playlist WHERE remoteId IS NOT NULL AND title LIKE '%recap%' ORDER BY updatedAt DESC")
    fun recapPlaylists(): Flow<List<PlaylistEntity>>

    // ---- background clean-up of Stats -------------------------------------------------------------------------------

    @Query("UPDATE artist SET thumbnailUrl = :url, updatedAt = :at WHERE id = :id")
    suspend fun setArtistPicture(id: String, url: String?, at: Long)

    /** YouTube albums without any stored track, oldest refresh first. */
    @Query(
        "SELECT * FROM album WHERE id LIKE 'MPREb%' AND updatedAt < :before " +
            "AND NOT EXISTS (SELECT 1 FROM album_song WHERE album_song.albumId = album.id) ORDER BY updatedAt LIMIT :limit",
    )
    suspend fun emptyAlbums(before: Long, limit: Int): List<AlbumEntity>

    @Query("UPDATE album SET updatedAt = :at WHERE id = :id")
    suspend fun touchAlbum(id: String, at: Long)

    @Query("DELETE FROM album WHERE id = :id")
    suspend fun deleteAlbum(id: String)

    // ---- time transfer ----------------------------------------------------------------------------------------------

    @Query(
        "SELECT * FROM song WHERE totalPlayMs > 0 AND (title LIKE '%' || :q || '%' OR artistNames LIKE '%' || :q || '%') " +
            "ORDER BY totalPlayMs DESC LIMIT :limit",
    )
    suspend fun playedSongs(q: String, limit: Int): List<SongEntity>

    @Query(
        "SELECT * FROM song WHERE title LIKE '%' || :q || '%' OR artistNames LIKE '%' || :q || '%' " +
            "ORDER BY totalPlayMs DESC, (likedAt IS NULL), title LIMIT :limit",
    )
    suspend fun anySongs(q: String, limit: Int): List<SongEntity>

    @Query("SELECT * FROM song WHERE id = :id")
    suspend fun song(id: String): SongEntity?

    @Query("UPDATE play_event SET songId = :target WHERE songId = :source")
    suspend fun moveEvents(source: String, target: String)

    @Query(
        "UPDATE song SET totalPlayMs = totalPlayMs + :ms, playCount = playCount + :count, " +
            "lastPlayedAt = MAX(IFNULL(lastPlayedAt, 0), :lastAt) WHERE id = :id",
    )
    suspend fun addTotals(id: String, ms: Long, count: Int, lastAt: Long)

    @Query("UPDATE song SET totalPlayMs = 0, playCount = 0 WHERE id = :id")
    suspend fun resetTotals(id: String)

    // ---- privacy ----------------------------------------------------------------------------------------------------

    @Query("DELETE FROM play_event")
    suspend fun clearPlays()

    @Query(
        "UPDATE song SET totalPlayMs = 0, playCount = 0, lastPlayedAt = NULL " +
            "WHERE totalPlayMs != 0 OR playCount != 0 OR lastPlayedAt IS NOT NULL",
    )
    suspend fun resetAllTotals()
}
