package com.auvalys.music.feature.sync

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.PlayEventEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistSongEntity
import com.auvalys.music.core.db.SearchQueryEntity
import com.auvalys.music.core.db.SongEntity

/** Queries for the PC sync: reading the phone's data and merging the PC's (additive only, nothing is deleted). */
@Dao
interface SyncDao {
    // ---- reading the phone's data (phone files, "local:" ids, never leave the phone)

    @Query(
        "SELECT * FROM song WHERE id NOT LIKE 'local:%' AND (likedAt IS NOT NULL " +
            "OR id IN (SELECT songId FROM playlist_song) OR id IN (SELECT songId FROM play_event))",
    )
    suspend fun referencedSongs(): List<SongEntity>

    @Query("SELECT * FROM song WHERE likedAt IS NOT NULL AND id NOT LIKE 'local:%'")
    suspend fun likedSongs(): List<SongEntity>

    @Query("SELECT * FROM playlist")
    suspend fun playlists(): List<PlaylistEntity>

    @Query("SELECT * FROM playlist_song WHERE playlistId = :playlistId ORDER BY position")
    suspend fun entries(playlistId: String): List<PlaylistSongEntity>

    @Query("SELECT * FROM album WHERE savedAt IS NOT NULL")
    suspend fun savedAlbums(): List<AlbumEntity>

    // YouTube channels only: podcast channels stay on the phone
    @Query("SELECT * FROM artist WHERE followedAt IS NOT NULL AND podcastChannel = 0")
    suspend fun followedArtists(): List<ArtistEntity>

    @Query("SELECT * FROM play_event WHERE songId NOT LIKE 'local:%' ORDER BY startedAt")
    suspend fun plays(): List<PlayEventEntity>

    @Query("SELECT * FROM search_query ORDER BY usedAt DESC LIMIT :limit")
    suspend fun recentSearches(limit: Int): List<SearchQueryEntity>

    // ---- merging

    @Query("SELECT id FROM song")
    suspend fun songIds(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSongs(songs: List<SongEntity>): List<Long>

    @Query("SELECT id, likedAt FROM song WHERE likedAt IS NOT NULL")
    suspend fun likedTimes(): List<LikedTime>

    /** Likes a song; a liked song belongs to the library. */
    @Query("UPDATE song SET likedAt = :likedAt, addedAt = COALESCE(addedAt, :likedAt) WHERE id = :id")
    suspend fun like(id: String, likedAt: Long)

    @Query("UPDATE song SET likedAt = :likedAt WHERE id = :id")
    suspend fun setLikedAt(id: String, likedAt: Long)

    @Query("SELECT songId FROM playlist_song WHERE playlistId = :playlistId")
    suspend fun playlistSongIds(playlistId: String): List<String>

    @Query("SELECT MAX(position) FROM playlist_song WHERE playlistId = :playlistId")
    suspend fun maxPosition(playlistId: String): Int?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntries(entries: List<PlaylistSongEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Query("UPDATE playlist SET updatedAt = :at WHERE id = :id")
    suspend fun touchPlaylist(id: String, at: Long)

    @Query("SELECT * FROM album WHERE id = :id")
    suspend fun album(id: String): AlbumEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAlbum(album: AlbumEntity): Long

    @Query("UPDATE album SET savedAt = :at WHERE id = :id")
    suspend fun saveAlbum(id: String, at: Long)

    @Query("SELECT * FROM artist WHERE id = :id")
    suspend fun artist(id: String): ArtistEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertArtist(artist: ArtistEntity): Long

    @Query("UPDATE artist SET followedAt = :at WHERE id = :id")
    suspend fun followArtist(id: String, at: Long)

    @Query("SELECT songId, startedAt FROM play_event")
    suspend fun playKeys(): List<PlayKey>

    @Insert
    suspend fun insertPlay(event: PlayEventEntity): Long

    @Query(
        "UPDATE song SET playCount = playCount + 1, totalPlayMs = totalPlayMs + :ms, " +
            "lastPlayedAt = MAX(COALESCE(lastPlayedAt, 0), :at) WHERE id = :id",
    )
    suspend fun addPlay(id: String, ms: Long, at: Long)

    @Query("SELECT `query` FROM search_query")
    suspend fun searchQueries(): List<String>

    @Query("SELECT MIN(usedAt) FROM search_query")
    suspend fun oldestSearch(): Long?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSearch(search: SearchQueryEntity): Long
}

/** A liked song's id and like time. */
data class LikedTime(val id: String, val likedAt: Long)

/** Identifies one play: a song and its exact start time. */
data class PlayKey(val songId: String, val startedAt: Long)
