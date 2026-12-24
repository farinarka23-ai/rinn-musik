package com.auvalys.music.feature.podcasts

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.auvalys.music.core.db.ArtistExtraEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.db.SongRemoteEntity
import kotlinx.coroutines.flow.Flow

/** Podcast shows and saved episodes. */
@Dao
interface PodcastDao {
    @Query("SELECT * FROM podcast WHERE id = :id")
    suspend fun get(id: String): PodcastEntity?

    @Query("SELECT * FROM podcast WHERE id = :id")
    fun observe(id: String): Flow<PodcastEntity?>

    @Upsert
    suspend fun upsert(podcast: PodcastEntity)

    @Query("SELECT * FROM podcast WHERE savedAt IS NOT NULL ORDER BY savedAt DESC")
    fun saved(): Flow<List<PodcastEntity>>

    @Query("UPDATE podcast SET savedAt = :savedAt WHERE id = :id")
    suspend fun setSaved(id: String, savedAt: Long?)

    // ---- saved episodes ("Episodes for later") -------------------------------------------------------------------

    /** Episodes saved for later on this phone, newest first. */
    @Query(
        "SELECT song.* FROM song JOIN song_remote ON song_remote.songId = song.id " +
            "WHERE song_remote.laterAt IS NOT NULL ORDER BY song_remote.laterAt DESC",
    )
    suspend fun laterEpisodes(): List<SongEntity>

    // ---- resume positions -----------------------------------------------------------------------------------------

    @Query("SELECT COUNT(*) FROM song_remote WHERE songId = :id AND episode = 1")
    suspend fun episodeMarks(id: String): Int

    @Query("SELECT albumId FROM song WHERE id = :id")
    suspend fun albumIdOf(id: String): String?

    @Query("SELECT positionMs FROM song_remote WHERE songId = :id")
    suspend fun position(id: String): Long?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRemoteIfAbsent(remote: SongRemoteEntity)

    @Query("UPDATE song_remote SET positionMs = :ms, episode = 1 WHERE songId = :id")
    suspend fun setPosition(id: String, ms: Long)

    // ---- podcast channels -----------------------------------------------------------------------------------------

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertArtistExtraIfAbsent(extra: ArtistExtraEntity)

    @Query("UPDATE artist_extra SET podcastChannel = 1 WHERE artistId = :id")
    suspend fun markPodcastChannel(id: String)
}
