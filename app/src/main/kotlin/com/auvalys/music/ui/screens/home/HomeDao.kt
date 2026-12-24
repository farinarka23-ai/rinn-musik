package com.auvalys.music.ui.screens.home

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.RelatedSongEntity
import com.auvalys.music.core.db.SongEntity
import kotlinx.coroutines.flow.Flow

/** Listening time of one song inside a time window. */
data class SongTime(val songId: String, val ms: Long)

/** Listening time of one album inside a time window. */
data class AlbumTime(val albumId: String, val ms: Long)

/** Listening time of a song in the last 30 days ([recentMs]) and before ([oldMs]). */
data class SongShift(val songId: String, val recentMs: Long, val oldMs: Long)

/** How many of the asked related lists point to [relatedId]. */
data class RelatedCount(val relatedId: String, val n: Int)

/** One entry of a stored related list (shuffle's artist map learns from them). */
data class RelatedPair(val songId: String, val relatedId: String)

/** When a song was last played. */
data class PlayedAt(val id: String, val lastPlayedAt: Long)

/** Home: speed-dial pins, related songs (the seeds of "Picked for you" and "Fresh today") and the local sections. */
@Dao
interface HomeDao {





    @Query("SELECT EXISTS(SELECT 1 FROM related_song WHERE songId = :songId)")
    suspend fun hasRelated(songId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRelated(rows: List<RelatedSongEntity>)

    @Query("SELECT relatedId FROM related_song WHERE songId = :songId ORDER BY position")
    suspend fun relatedIds(songId: String): List<String>

    /** Every stored related list, list by list (shuffle's first look at the user's history). */
    @Query("SELECT songId, relatedId FROM related_song ORDER BY songId, position")
    suspend fun allRelatedPairs(): List<RelatedPair>

    /** Songs played since [since] (ms) with their last play. */
    @Query("SELECT id, lastPlayedAt FROM song WHERE lastPlayedAt >= :since")
    suspend fun playedSince(since: Long): List<PlayedAt>

    // ---- history -----------------------------------------------------------------------------------------------

    /** Changes whenever a play is stored. */
    @Query("SELECT MAX(id) FROM play_event")
    fun newestPlayId(): Flow<Long?>

    /** The latest distinct played songs, newest first. */
    @Query("SELECT songId FROM play_event GROUP BY songId ORDER BY MAX(startedAt) DESC LIMIT :limit")
    suspend fun recentSongIds(limit: Int): List<String>

    /** "Play again": the latest distinct played songs, newest first (live). */
    @Query(
        "SELECT * FROM song WHERE blocked = 0 AND id IN " +
            "(SELECT songId FROM play_event GROUP BY songId ORDER BY MAX(startedAt) DESC LIMIT :limit) " +
            "ORDER BY (SELECT MAX(startedAt) FROM play_event WHERE play_event.songId = song.id) DESC",
    )
    fun playAgain(limit: Int): Flow<List<SongEntity>>

    /** Songs ranked by listening time since [from]. */
    @Query("SELECT songId, SUM(playedMs) AS ms FROM play_event WHERE startedAt >= :from GROUP BY songId ORDER BY ms DESC LIMIT :limit")
    suspend fun songTimes(from: Long, limit: Int): List<SongTime>

    /** Albums ranked by listening time since [from] (podcast shows left out). */
    @Query(
        "SELECT song.albumId AS albumId, SUM(play_event.playedMs) AS ms FROM play_event JOIN song ON song.id = play_event.songId " +
            "WHERE play_event.startedAt >= :from AND song.albumId IS NOT NULL AND song.albumId NOT LIKE 'MPSP%' " +
            "GROUP BY song.albumId ORDER BY ms DESC LIMIT :limit",
    )
    suspend fun albumTimes(from: Long, limit: Int): List<AlbumTime>

    /** Songs played both before and after [since] whose time after it is under 20 % of the time before. */
    @Query(
        "SELECT songId, SUM(CASE WHEN startedAt >= :since THEN playedMs ELSE 0 END) AS recentMs, " +
            "SUM(CASE WHEN startedAt < :since THEN playedMs ELSE 0 END) AS oldMs FROM play_event GROUP BY songId " +
            "HAVING recentMs > 0 AND oldMs > 0 AND recentMs * 5 < oldMs ORDER BY oldMs DESC LIMIT :limit",
    )
    suspend fun forgotten(since: Long, limit: Int): List<SongShift>

    /** YouTube songs with the most listening time ever. */
    @Query("SELECT id FROM song WHERE totalPlayMs > 0 AND blocked = 0 AND id NOT LIKE 'local:%' ORDER BY totalPlayMs DESC LIMIT :limit")
    suspend fun topSongIds(limit: Int): List<String>

    @Query("SELECT relatedId, COUNT(*) AS n FROM related_song WHERE songId IN (:seeds) GROUP BY relatedId ORDER BY n DESC LIMIT :limit")
    suspend fun relatedCounts(seeds: List<String>, limit: Int): List<RelatedCount>

    // ---- rows ----------------------------------------------------------------------------------------------------

    @Query("SELECT * FROM song WHERE id IN (:ids)")
    suspend fun songsByIds(ids: List<String>): List<SongEntity>

    @Query("SELECT * FROM song WHERE albumId = :albumId LIMIT 1")
    suspend fun anySongOfAlbum(albumId: String): SongEntity?

    @Query("SELECT * FROM song WHERE likedAt IS NOT NULL AND blocked = 0 AND id NOT LIKE 'local:%' ORDER BY RANDOM() LIMIT :limit")
    suspend fun randomLiked(limit: Int): List<SongEntity>

    @Query("SELECT * FROM album WHERE id IN (:ids)")
    suspend fun albumsByIds(ids: List<String>): List<AlbumEntity>

    @Query("SELECT * FROM artist WHERE id IN (:ids)")
    suspend fun artistsByIds(ids: List<String>): List<ArtistEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertArtistIfAbsent(artist: ArtistEntity)

    /** Gives an artist its picture when it has none yet. */
    @Query("UPDATE artist SET thumbnailUrl = :url WHERE id = :id AND (thumbnailUrl IS NULL OR thumbnailUrl = '')")
    suspend fun fillArtistPicture(id: String, url: String)

    // ---- badges (live) -------------------------------------------------------------------------------------------

    @Query("SELECT id FROM song WHERE likedAt IS NOT NULL")
    fun likedIds(): Flow<List<String>>

    @Query("SELECT id FROM song WHERE addedAt IS NOT NULL")
    fun libraryIds(): Flow<List<String>>

    @Query("SELECT songId FROM download WHERE state = 'DONE'")
    fun downloadedIds(): Flow<List<String>>

    // ---- podcasts chip -------------------------------------------------------------------------------------------

    @Query("SELECT * FROM podcast WHERE savedAt IS NOT NULL ORDER BY savedAt DESC LIMIT :limit")
    suspend fun savedPodcasts(limit: Int): List<PodcastEntity>

    @Query(
        "SELECT song.* FROM song JOIN song_remote ON song_remote.songId = song.id " +
            "WHERE song_remote.laterAt IS NOT NULL ORDER BY song_remote.laterAt DESC LIMIT :limit",
    )
    suspend fun laterEpisodes(limit: Int): List<SongEntity>
}
