package com.auvalys.music.feature.account

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.ArtistExtraEntity
import com.auvalys.music.core.db.PlayEventEntity
import com.auvalys.music.core.db.PlayRemovalEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistRemoteEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.db.SongRemoteEntity
import kotlinx.coroutines.flow.Flow

/** Everything the YouTube account sync, the history merge, play reports and log-out read and write. */
@Dao
interface AccountDao {
    // ---- songs -------------------------------------------------------------------------------------------------

    @Query("SELECT * FROM song WHERE id = :id")
    suspend fun song(id: String): SongEntity?

    @Query("SELECT * FROM song WHERE id IN (:ids)")
    suspend fun songs(ids: List<String>): List<SongEntity>

    @Query("SELECT id FROM song WHERE likedAt IS NOT NULL")
    suspend fun likedIds(): List<String>

    @Query("SELECT id FROM song WHERE addedAt IS NOT NULL")
    suspend fun libraryIds(): List<String>

    @Query("UPDATE song SET likedAt = :at WHERE id = :id")
    suspend fun setLikedAt(id: String, at: Long?)

    @Query("UPDATE song SET addedAt = :at WHERE id = :id")
    suspend fun setAddedAt(id: String, at: Long?)

    @Query("UPDATE song SET likedAt = NULL WHERE id IN (:ids)")
    suspend fun unlike(ids: List<String>)

    @Query("UPDATE song SET addedAt = NULL WHERE id IN (:ids)")
    suspend fun removeFromLibrary(ids: List<String>)

    /** A play merged from the account: total time and count grow, the last-played time never moves back. */
    @Query(
        "UPDATE song SET totalPlayMs = totalPlayMs + :ms, playCount = playCount + :count, " +
            "lastPlayedAt = MAX(COALESCE(lastPlayedAt, 0), :at) WHERE id = :id",
    )
    suspend fun addMergedPlays(id: String, ms: Long, count: Int, at: Long)

    // ---- song_remote -------------------------------------------------------------------------------------------

    @Query("SELECT * FROM song_remote WHERE songId = :id")
    suspend fun remote(id: String): SongRemoteEntity?

    @Upsert
    suspend fun upsertRemote(remote: SongRemoteEntity)

    @Query("SELECT * FROM song_remote WHERE uploadedAt IS NOT NULL")
    suspend fun uploads(): List<SongRemoteEntity>

    @Query("SELECT * FROM song_remote WHERE laterAt IS NOT NULL")
    suspend fun savedEpisodes(): List<SongRemoteEntity>

    @Query("SELECT * FROM song_remote WHERE uploadEntityId = :entityId LIMIT 1")
    suspend fun remoteByUpload(entityId: String): SongRemoteEntity?

    // ---- albums ------------------------------------------------------------------------------------------------

    @Query("SELECT * FROM album WHERE id = :id")
    suspend fun album(id: String): AlbumEntity?

    @Query("SELECT * FROM album WHERE playlistId = :playlistId LIMIT 1")
    suspend fun albumByPlaylist(playlistId: String): AlbumEntity?

    @Query("SELECT * FROM album WHERE savedAt IS NOT NULL")
    suspend fun savedAlbums(): List<AlbumEntity>

    @Query("SELECT id FROM album WHERE id LIKE 'FEmusic_library_privately_owned_release%'")
    suspend fun uploadedAlbumIds(): List<String>

    @Upsert
    suspend fun upsertAlbum(album: AlbumEntity)

    @Query("UPDATE album SET savedAt = :at WHERE id = :id")
    suspend fun setAlbumSaved(id: String, at: Long?)

    @Query("DELETE FROM album WHERE id = :id")
    suspend fun deleteAlbum(id: String)

    @Query("DELETE FROM album_song WHERE albumId = :id")
    suspend fun deleteAlbumSongs(id: String)

    @Query("SELECT COUNT(*) FROM album_song WHERE albumId = :id")
    suspend fun albumSongCount(id: String): Int

    // ---- artists -----------------------------------------------------------------------------------------------

    @Query("SELECT * FROM artist WHERE id = :id")
    suspend fun artist(id: String): ArtistEntity?

    @Query("SELECT * FROM artist WHERE followedAt IS NOT NULL")
    suspend fun followedArtists(): List<ArtistEntity>

    @Upsert
    suspend fun upsertArtist(artist: ArtistEntity)

    @Query("UPDATE artist SET followedAt = :at WHERE id = :id")
    suspend fun setFollowed(id: String, at: Long?)

    @Query("SELECT * FROM artist_extra WHERE artistId = :id")
    suspend fun artistExtra(id: String): ArtistExtraEntity?

    @Query("SELECT * FROM artist_extra WHERE channelId = :channelId LIMIT 1")
    suspend fun artistExtraByChannel(channelId: String): ArtistExtraEntity?

    @Upsert
    suspend fun upsertArtistExtra(extra: ArtistExtraEntity)

    @Query("SELECT artistId FROM artist_extra WHERE podcastChannel = 1")
    suspend fun podcastChannelIds(): List<String>

    // ---- podcasts ----------------------------------------------------------------------------------------------

    @Query("SELECT * FROM podcast WHERE id = :id")
    suspend fun podcast(id: String): PodcastEntity?

    @Query("SELECT * FROM podcast WHERE savedAt IS NOT NULL")
    suspend fun savedPodcasts(): List<PodcastEntity>

    @Upsert
    suspend fun upsertPodcast(podcast: PodcastEntity)

    @Query("UPDATE podcast SET savedAt = :at WHERE id = :id")
    suspend fun setPodcastSaved(id: String, at: Long?)

    // ---- playlists ---------------------------------------------------------------------------------------------

    @Query("SELECT * FROM playlist WHERE id = :id")
    suspend fun playlist(id: String): PlaylistEntity?

    @Query("SELECT * FROM playlist WHERE remoteId IS NOT NULL")
    suspend fun linkedPlaylists(): List<PlaylistEntity>

    @Query("SELECT * FROM playlist WHERE remoteId = :remoteId")
    suspend fun playlistsByRemote(remoteId: String): List<PlaylistEntity>

    @Upsert
    suspend fun upsertPlaylist(playlist: PlaylistEntity)

    @Query("DELETE FROM playlist WHERE id = :id")
    suspend fun deletePlaylist(id: String)

    @Query("UPDATE playlist SET remoteId = NULL WHERE id = :id")
    suspend fun unlinkPlaylist(id: String)

    @Query("DELETE FROM playlist_song WHERE playlistId = :id")
    suspend fun deletePlaylistSongs(id: String)

    @Query("SELECT COUNT(*) FROM playlist_song WHERE playlistId = :id")
    suspend fun playlistSongCount(id: String): Int

    @Query("SELECT * FROM playlist_remote WHERE playlistId = :id")
    suspend fun playlistRemote(id: String): PlaylistRemoteEntity?

    @Upsert
    suspend fun upsertPlaylistRemote(remote: PlaylistRemoteEntity)

    @Query("DELETE FROM playlist_remote WHERE playlistId = :id")
    suspend fun deletePlaylistRemote(id: String)

    /** Sets the YouTube entry id of one entry (by its position). */
    @Query("UPDATE playlist_song SET setVideoId = :setVideoId WHERE playlistId = :playlistId AND position = :position")
    suspend fun setEntryId(playlistId: String, position: Int, setVideoId: String)

    // ---- listening history -------------------------------------------------------------------------------------

    @Query("SELECT MAX(id) FROM play_event")
    suspend fun maxPlayId(): Long?

    @Query("SELECT MAX(id) FROM play_event")
    fun observeMaxPlayId(): Flow<Long?>

    @Query("SELECT * FROM play_event WHERE id > :after ORDER BY id LIMIT :limit")
    suspend fun playsAfter(after: Long, limit: Int): List<PlayEventEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM play_event)")
    suspend fun hasPlays(): Boolean

    @Query("SELECT * FROM play_event WHERE startedAt >= :from AND startedAt < :to")
    suspend fun playsBetween(from: Long, to: Long): List<PlayEventEntity>

    @Insert
    suspend fun insertPlays(rows: List<PlayEventEntity>): List<Long>

    @Query("SELECT * FROM play_removal WHERE day >= :fromDay AND day <= :toDay")
    suspend fun removalsBetween(fromDay: Long, toDay: Long): List<PlayRemovalEntity>

    // ---- log out with "Clear" (12.4) ---------------------------------------------------------------------------

    @Query("DELETE FROM play_event")
    suspend fun wipePlays()

    @Query("DELETE FROM play_removal")
    suspend fun wipeRemovals()

    @Query("DELETE FROM search_query")
    suspend fun wipeSearches()

    @Query("DELETE FROM playlist_song")
    suspend fun wipePlaylistSongs()

    @Query("DELETE FROM playlist_remote")
    suspend fun wipePlaylistRemotes()

    @Query("DELETE FROM playlist")
    suspend fun wipePlaylists()

    @Query("DELETE FROM album_song")
    suspend fun wipeAlbumSongs()

    @Query("DELETE FROM album")
    suspend fun wipeAlbums()

    @Query("DELETE FROM lyrics")
    suspend fun wipeLyrics()

    @Query("DELETE FROM format")
    suspend fun wipeFormats()

    @Query("DELETE FROM related_song")
    suspend fun wipeRelated()

    @Query("DELETE FROM speed_dial_pin")
    suspend fun wipeSpeedDial()

    @Query("DELETE FROM podcast")
    suspend fun wipePodcasts()

    /** Every song except phone songs and songs with a download (finished or not). */
    @Query("DELETE FROM song WHERE id NOT LIKE 'local:%' AND localUri IS NULL AND id NOT IN (SELECT songId FROM download)")
    suspend fun wipeOnlineSongs()

    @Query("UPDATE song SET playCount = 0, totalPlayMs = 0, lastPlayedAt = NULL")
    suspend fun resetPlayCounts()

    @Query("UPDATE song SET likedAt = NULL, addedAt = NULL WHERE id NOT LIKE 'local:%'")
    suspend fun resetOnlineLibrary()

    @Query("DELETE FROM song_remote WHERE songId NOT IN (SELECT id FROM song)")
    suspend fun wipeOrphanRemotes()

    @Query(
        "UPDATE song_remote SET uploadEntityId = NULL, uploadedAt = NULL, libraryAddToken = NULL, " +
            "libraryRemoveToken = NULL, laterAt = NULL, laterSetVideoId = NULL",
    )
    suspend fun resetRemotes()

    @Query("UPDATE artist SET followedAt = NULL")
    suspend fun resetSubscriptions()

    @Query("DELETE FROM artist WHERE NOT EXISTS (SELECT 1 FROM song WHERE instr(',' || song.artistIds || ',', ',' || artist.id || ',') > 0)")
    suspend fun wipeArtistsWithoutSongs()

    @Query("DELETE FROM artist_extra WHERE artistId NOT IN (SELECT id FROM artist)")
    suspend fun wipeOrphanArtistExtras()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertArtistIfAbsent(artist: ArtistEntity)

    // ---- the library's columns (song.uploaded / episode, artist.podcastChannel, album.uploaded, playlist count) ----

    @Query("UPDATE song SET uploaded = 1 WHERE uploaded = 0 AND id IN (SELECT songId FROM song_remote WHERE uploadedAt IS NOT NULL)")
    suspend fun markUploaded()

    @Query("UPDATE song SET uploaded = 0 WHERE uploaded = 1 AND id NOT IN (SELECT songId FROM song_remote WHERE uploadedAt IS NOT NULL)")
    suspend fun unmarkUploaded()

    @Query("UPDATE song SET episode = 1 WHERE episode = 0 AND (albumId LIKE 'MPSP%' OR id IN (SELECT songId FROM song_remote WHERE episode = 1))")
    suspend fun markEpisodes()

    @Query("UPDATE artist SET podcastChannel = 1 WHERE podcastChannel = 0 AND id IN (SELECT artistId FROM artist_extra WHERE podcastChannel = 1)")
    suspend fun markPodcastChannels()

    @Query("UPDATE album SET uploaded = 1 WHERE uploaded = 0 AND id LIKE 'FEmusic_library_privately_owned_release%'")
    suspend fun markUploadedAlbums()

    @Query(
        "UPDATE playlist SET remoteSongCount = (SELECT remoteCount FROM playlist_remote WHERE playlist_remote.playlistId = playlist.id) " +
            "WHERE id IN (SELECT playlistId FROM playlist_remote WHERE remoteCount IS NOT NULL)",
    )
    suspend fun copyRemoteCounts()
}

