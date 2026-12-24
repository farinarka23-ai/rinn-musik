package com.auvalys.music.ui.screens.pages

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.AlbumSongEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.ArtistExtraEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistRemoteEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.db.SongRemoteEntity
import kotlinx.coroutines.flow.Flow

/** Album, artist and song details for the YouTube pages (album, artist, artist songs/albums) and the shared store. */
@Dao
interface PagesDao {
    @Query("SELECT * FROM album WHERE id = :id")
    suspend fun album(id: String): AlbumEntity?

    @Query("SELECT * FROM artist WHERE id = :id")
    suspend fun artist(id: String): ArtistEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertArtistIfAbsent(artist: ArtistEntity)

    @Query("SELECT * FROM song_remote WHERE songId = :id")
    suspend fun remote(id: String): SongRemoteEntity?

    @Upsert
    suspend fun upsertRemote(remote: SongRemoteEntity)

    @Query("DELETE FROM album_song WHERE albumId = :albumId")
    suspend fun clearAlbumSongs(albumId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlbumSongs(rows: List<AlbumSongEntity>)

    @Query(
        "SELECT song.* FROM album_song JOIN song ON song.id = album_song.songId " +
            "WHERE album_song.albumId = :albumId ORDER BY album_song.position",
    )
    fun albumSongs(albumId: String): Flow<List<SongEntity>>

    @Query("SELECT * FROM artist_extra WHERE artistId = :id")
    suspend fun artistExtra(id: String): ArtistExtraEntity?

    @Upsert
    suspend fun upsertArtistExtra(extra: ArtistExtraEntity)

    // ---- album page --------------------------------------------------------------------------------------------

    @Query("UPDATE album SET savedAt = :savedAt WHERE id = :id")
    suspend fun setAlbumSaved(id: String, savedAt: Long?)

    @Query("DELETE FROM album WHERE id = :id")
    suspend fun deleteAlbum(id: String)

    // ---- row marks (liked, in library, downloaded) --------------------------------------------------------------

    @Query("SELECT id FROM song WHERE likedAt IS NOT NULL")
    fun likedIds(): Flow<List<String>>

    @Query("SELECT id FROM song WHERE addedAt IS NOT NULL")
    fun libraryIds(): Flow<List<String>>

    @Query("SELECT songId FROM download WHERE state = 'DONE'")
    fun downloadedIds(): Flow<List<String>>

    // ---- artist page and its library sub-pages ------------------------------------------------------------------

    /** Library songs of an artist (phone songs count as library songs), newest added first. */
    @Query(
        "SELECT * FROM song WHERE blocked = 0 AND (addedAt IS NOT NULL OR id LIKE 'local:%') " +
            "AND instr(',' || artistIds || ',', ',' || :artistId || ',') > 0 ORDER BY addedAt DESC",
    )
    fun artistLibrarySongs(artistId: String): Flow<List<SongEntity>>

    /** Library albums of an artist, newest saved first. */
    @Query(
        "SELECT * FROM album WHERE (savedAt IS NOT NULL OR id LIKE 'local:%') " +
            "AND instr(',' || artistIds || ',', ',' || :artistId || ',') > 0 ORDER BY savedAt DESC",
    )
    fun artistLibraryAlbums(artistId: String): Flow<List<AlbumEntity>>

    // ---- online playlist page -----------------------------------------------------------------------------------

    /** The stored copy of a YouTube playlist: the row with that id, else a row linked to it. */
    @Query("SELECT * FROM playlist WHERE id = :id OR remoteId = :id ORDER BY (id = :id) DESC LIMIT 1")
    fun storedPlaylist(id: String): Flow<PlaylistEntity?>

    @Upsert
    suspend fun upsertPlaylistRemote(remote: PlaylistRemoteEntity)

    @Query("DELETE FROM playlist_remote WHERE playlistId = :id")
    suspend fun deletePlaylistRemote(id: String)

    // ---- device search (4.5): literal match (the caller escapes %, _ and ! with !), songs stored in the app ----

    @Query(
        "SELECT * FROM song WHERE blocked = 0 AND (title LIKE '%' || :q || '%' ESCAPE '!' OR albumTitle LIKE '%' || :q || '%' ESCAPE '!' " +
            "OR artistNames LIKE '%' || :q || '%' ESCAPE '!') AND (addedAt IS NOT NULL OR likedAt IS NOT NULL OR id LIKE 'local:%' " +
            "OR id IN (SELECT songId FROM download WHERE state = 'DONE')) ORDER BY totalPlayMs DESC, title LIMIT :limit",
    )
    suspend fun deviceSongs(q: String, limit: Int): List<SongEntity>

    @Query(
        "SELECT * FROM album WHERE title LIKE '%' || :q || '%' ESCAPE '!' " +
            "AND id IN (SELECT albumId FROM song WHERE addedAt IS NOT NULL AND albumId IS NOT NULL) ORDER BY title LIMIT :limit",
    )
    suspend fun deviceAlbums(q: String, limit: Int): List<AlbumEntity>

    @Query(
        "SELECT * FROM artist WHERE name LIKE '%' || :q || '%' ESCAPE '!' AND EXISTS (SELECT 1 FROM song " +
            "WHERE song.addedAt IS NOT NULL AND (',' || song.artistIds || ',') LIKE '%,' || artist.id || ',%') ORDER BY name LIMIT :limit",
    )
    suspend fun deviceArtists(q: String, limit: Int): List<ArtistEntity>

    @Query("SELECT * FROM playlist WHERE editable = 1 AND title LIKE '%' || :q || '%' ESCAPE '!' ORDER BY title LIMIT :limit")
    suspend fun devicePlaylists(q: String, limit: Int): List<PlaylistEntity>
}
