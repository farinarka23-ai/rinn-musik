package com.auvalys.music.core.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/*
 * One DAO per area. Each feature owns its DAO and may add queries to it freely; the database class below never needs
 * to change for that.
 */

@Dao
interface SongDao {
    @Query("SELECT * FROM song WHERE id = :id")
    suspend fun get(id: String): SongEntity?

    @Query("SELECT * FROM song WHERE id = :id")
    fun observe(id: String): Flow<SongEntity?>

    @Upsert
    suspend fun upsert(song: SongEntity)

    @Upsert
    suspend fun upsertAll(songs: List<SongEntity>)

    @Query("UPDATE song SET likedAt = :likedAt WHERE id = :id")
    suspend fun setLiked(id: String, likedAt: Long?)

    @Query("UPDATE song SET addedAt = :addedAt WHERE id = :id")
    suspend fun setAdded(id: String, addedAt: Long?)

    @Query("UPDATE song SET playCount = playCount + 1, totalPlayMs = totalPlayMs + :ms, lastPlayedAt = :at WHERE id = :id")
    suspend fun addPlay(id: String, ms: Long, at: Long)

    @Query("SELECT * FROM song WHERE likedAt IS NOT NULL AND blocked = 0 ORDER BY likedAt DESC")
    fun liked(): Flow<List<SongEntity>>

    @Query("SELECT * FROM song WHERE addedAt IS NOT NULL AND blocked = 0 ORDER BY addedAt DESC")
    fun library(): Flow<List<SongEntity>>

    // --- library, playlists, phone music, downloads (engineer "library") ---

    @Query("SELECT * FROM song WHERE id IN (:ids)")
    suspend fun getMany(ids: List<String>): List<SongEntity>

    @Query("SELECT * FROM song WHERE id IN (:ids)")
    fun observeMany(ids: List<String>): Flow<List<SongEntity>>

    @Query("SELECT * FROM song WHERE uploaded = 1 AND blocked = 0")
    fun uploaded(): Flow<List<SongEntity>>

    @Query("SELECT song.* FROM song JOIN download ON download.songId = song.id WHERE download.state = 'DONE' AND song.blocked = 0")
    fun downloaded(): Flow<List<SongEntity>>

    @Query("SELECT song.* FROM song JOIN cached_song ON cached_song.songId = song.id WHERE song.blocked = 0")
    fun cached(): Flow<List<SongEntity>>

    @Query("SELECT * FROM song WHERE albumId = :albumId AND blocked = 0")
    fun byAlbum(albumId: String): Flow<List<SongEntity>>

    @Query("SELECT * FROM song WHERE albumId = :albumId")
    suspend fun byAlbumNow(albumId: String): List<SongEntity>

    /** Songs whose artist id list contains [artistId]. */
    @Query("SELECT * FROM song WHERE (',' || artistIds || ',') LIKE ('%,' || :artistId || ',%') AND blocked = 0")
    fun byArtist(artistId: String): Flow<List<SongEntity>>

    @Query("SELECT * FROM song WHERE (',' || artistIds || ',') LIKE ('%,' || :artistId || ',%')")
    suspend fun byArtistNow(artistId: String): List<SongEntity>

    /** Phone songs that were found in the last scan. */
    @Query(
        "SELECT song.* FROM song JOIN local_file ON local_file.songId = song.id " +
            "WHERE local_file.missingSince IS NULL AND song.blocked = 0",
    )
    fun onDevice(): Flow<List<SongEntity>>

    @Query("SELECT * FROM song WHERE id LIKE 'local:%'")
    suspend fun allLocal(): List<SongEntity>

    @Query("UPDATE song SET likedAt = :likedAt WHERE id IN (:ids)")
    suspend fun setLikedMany(ids: List<String>, likedAt: Long?)

    @Query("UPDATE song SET addedAt = :addedAt WHERE id IN (:ids) AND addedAt IS NULL")
    suspend fun addToLibraryMany(ids: List<String>, addedAt: Long)

    @Query("UPDATE song SET addedAt = NULL, likedAt = NULL WHERE id IN (:ids)")
    suspend fun removeFromLibraryMany(ids: List<String>)

    @Query("UPDATE song SET title = :title, artistNames = :artistNames, artistIds = :artistIds WHERE id = :id")
    suspend fun setTitleAndArtists(id: String, title: String, artistNames: String, artistIds: String)

    @Query("UPDATE song SET localUri = :uri WHERE id = :id")
    suspend fun setLocalUri(id: String, uri: String?)

    @Query("UPDATE song SET thumbnailUrl = :url WHERE id = :id")
    suspend fun setThumbnail(id: String, url: String?)

    @Query("DELETE FROM song WHERE id IN (:ids)")
    suspend fun deleteMany(ids: List<String>)

    /** Songs ranked by listening time since [from] (ms), videos left out first when [withVideos] is false. */
    @Query(
        "SELECT song.*, SUM(play_event.playedMs) AS periodMs FROM play_event JOIN song ON song.id = play_event.songId " +
            "WHERE play_event.startedAt >= :from AND song.blocked = 0 AND (:withVideos OR song.isVideo = 0) " +
            "GROUP BY play_event.songId ORDER BY periodMs DESC LIMIT :limit",
    )
    fun topSince(from: Long, limit: Int, withVideos: Boolean): Flow<List<RankedSong>>

    @Query(
        "SELECT song.*, song.totalPlayMs AS periodMs FROM song WHERE song.totalPlayMs > 0 AND song.blocked = 0 " +
            "AND (:withVideos OR song.isVideo = 0) ORDER BY song.totalPlayMs DESC LIMIT :limit",
    )
    fun topAllTime(limit: Int, withVideos: Boolean): Flow<List<RankedSong>>

    /** Songs that sit in any playlist (library search). */
    @Query("SELECT * FROM song WHERE blocked = 0 AND id IN (SELECT songId FROM playlist_song)")
    fun inPlaylists(): Flow<List<SongEntity>>

    /** Per-album numbers from the stored songs (Albums tab). */
    @Query(
        "SELECT song.albumId AS albumId, MAX(song.albumTitle) AS title, MAX(song.artistNames) AS artistNames, " +
            "MAX(song.artistIds) AS artistIds, MAX(song.thumbnailUrl) AS thumbnailUrl, COUNT(*) AS count, " +
            "COALESCE(SUM(song.durationSec), 0) AS totalSec, COALESCE(SUM(song.totalPlayMs), 0) AS playMs, " +
            "MAX(song.explicit) AS explicit, MAX(song.addedAt) AS lastAdded, " +
            "SUM(CASE WHEN song.addedAt IS NOT NULL THEN 1 ELSE 0 END) AS libraryCount, " +
            "SUM(CASE WHEN download.state = 'DONE' THEN 1 ELSE 0 END) AS doneCount, " +
            "SUM(CASE WHEN download.state IN ('QUEUED', 'RUNNING') THEN 1 ELSE 0 END) AS workingCount " +
            "FROM song LEFT JOIN download ON download.songId = song.id " +
            "WHERE song.albumId IS NOT NULL AND song.blocked = 0 GROUP BY song.albumId",
    )
    fun albumStats(): Flow<List<AlbumStats>>

    /** Did the user do anything with this song (liked, played, put in a playlist)? Then a vanished phone file is kept. */
    @Query(
        "SELECT id FROM song WHERE id IN (:ids) AND (likedAt IS NOT NULL OR totalPlayMs > 0 OR playCount > 0 " +
            "OR id IN (SELECT songId FROM playlist_song) OR id IN (SELECT songId FROM play_event))",
    )
    suspend fun touched(ids: List<String>): List<String>

    /** Ids and like times of the liked songs (auto-download on like). */
    @Query("SELECT id, likedAt FROM song WHERE likedAt IS NOT NULL")
    fun likedIds(): Flow<List<LikedId>>

    /** Podcast episodes saved for later (library episodes). */
    @Query("SELECT * FROM song WHERE episode = 1 AND addedAt IS NOT NULL AND blocked = 0")
    fun episodesForLater(): Flow<List<SongEntity>>

    @Query("SELECT * FROM song WHERE episode = 1 AND addedAt IS NOT NULL AND blocked = 0")
    suspend fun episodesForLaterNow(): List<SongEntity>
}

data class LikedId(val id: String, val likedAt: Long)

data class AlbumStats(
    val albumId: String,
    val title: String?,
    val artistNames: String?,
    val artistIds: String?,
    val thumbnailUrl: String?,
    val count: Int,
    val totalSec: Long,
    val playMs: Long,
    val explicit: Boolean,
    val lastAdded: Long?,
    val libraryCount: Int,
    val doneCount: Int,
    val workingCount: Int,
)

/** A song with the listening time of a period (My Top). */
data class RankedSong(
    @androidx.room.Embedded val song: SongEntity,
    val periodMs: Long,
)

/** One entry of a playlist together with its song. */
data class PlaylistItem(
    @androidx.room.Embedded val song: SongEntity,
    val position: Int,
    val setVideoId: String?,
    val entryAddedAt: Long,
)

data class PlaylistStats(
    val playlistId: String,
    val count: Int,
    val totalSec: Long,
)

@Dao
interface LocalFileDao {
    @Query("SELECT * FROM local_file")
    suspend fun all(): List<LocalFileEntity>

    @Query("SELECT * FROM local_file WHERE songId = :songId")
    suspend fun get(songId: String): LocalFileEntity?

    @Upsert
    suspend fun upsertAll(files: List<LocalFileEntity>)

    @Query("DELETE FROM local_file WHERE songId IN (:ids)")
    suspend fun deleteMany(ids: List<String>)

    @Query("UPDATE local_file SET missingSince = :at WHERE songId IN (:ids)")
    suspend fun setMissing(ids: List<String>, at: Long?)

    @Query("SELECT COUNT(*) FROM local_file WHERE missingSince IS NULL")
    fun count(): Flow<Int>

    /** Phone songs kept but hidden because their file is gone. */
    @Query("SELECT songId FROM local_file WHERE missingSince IS NOT NULL")
    fun hiddenIds(): Flow<List<String>>
}

@Dao
interface PinDao {
    @Query("SELECT * FROM speed_dial_pin ORDER BY createdAt DESC")
    fun all(): Flow<List<PinEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM speed_dial_pin WHERE id = :id)")
    fun isPinned(id: String): Flow<Boolean>

    @Upsert
    suspend fun upsert(pin: PinEntity)

    @Query("DELETE FROM speed_dial_pin WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface PodcastDao {
    @Query("SELECT * FROM podcast WHERE savedAt IS NOT NULL ORDER BY savedAt DESC")
    fun saved(): Flow<List<PodcastEntity>>

    @Query("SELECT * FROM podcast WHERE id = :id")
    fun observe(id: String): Flow<PodcastEntity?>

    @Upsert
    suspend fun upsert(podcast: PodcastEntity)

    @Query("UPDATE podcast SET savedAt = :savedAt WHERE id = :id")
    suspend fun setSaved(id: String, savedAt: Long?)
}

@Dao
interface ArtistDao {
    @Upsert
    suspend fun upsert(artist: ArtistEntity)

    @Query("SELECT * FROM artist WHERE id = :id")
    fun observe(id: String): Flow<ArtistEntity?>

    @Query("SELECT * FROM artist WHERE followedAt IS NOT NULL ORDER BY followedAt DESC")
    fun followed(): Flow<List<ArtistEntity>>

    @Query("SELECT * FROM artist WHERE id = :id")
    suspend fun get(id: String): ArtistEntity?

    @Query("SELECT * FROM artist")
    fun all(): Flow<List<ArtistEntity>>

    @Query("SELECT * FROM artist WHERE name = :name COLLATE NOCASE LIMIT 1")
    suspend fun byName(name: String): ArtistEntity?

    @Query("SELECT * FROM artist WHERE id LIKE 'local:%'")
    suspend fun allLocal(): List<ArtistEntity>

    @Upsert
    suspend fun upsertAll(artists: List<ArtistEntity>)

    @Query("UPDATE artist SET followedAt = :at WHERE id = :id")
    suspend fun setFollowed(id: String, at: Long?)

    @Query("DELETE FROM artist WHERE id IN (:ids)")
    suspend fun deleteMany(ids: List<String>)

    @Query("SELECT * FROM artist WHERE followedAt IS NOT NULL AND podcastChannel = 1")
    fun podcastChannels(): Flow<List<ArtistEntity>>
}

@Dao
interface AlbumDao {
    @Upsert
    suspend fun upsert(album: AlbumEntity)

    @Query("SELECT * FROM album WHERE id = :id")
    fun observe(id: String): Flow<AlbumEntity?>

    @Query("SELECT * FROM album WHERE savedAt IS NOT NULL ORDER BY savedAt DESC")
    fun saved(): Flow<List<AlbumEntity>>

    @Query("SELECT * FROM album WHERE id = :id")
    suspend fun get(id: String): AlbumEntity?

    @Query("SELECT * FROM album")
    fun all(): Flow<List<AlbumEntity>>

    @Query("SELECT * FROM album WHERE uploaded = 1")
    fun uploaded(): Flow<List<AlbumEntity>>

    @Query("SELECT * FROM album WHERE id LIKE 'local:%'")
    suspend fun allLocal(): List<AlbumEntity>

    @Upsert
    suspend fun upsertAll(albums: List<AlbumEntity>)

    @Query("UPDATE album SET savedAt = :at WHERE id = :id")
    suspend fun setSaved(id: String, at: Long?)

    @Query("DELETE FROM album WHERE id IN (:ids)")
    suspend fun deleteMany(ids: List<String>)
}

@Dao
interface PlaylistDao {
    @Upsert
    suspend fun upsert(playlist: PlaylistEntity)

    @Query("SELECT * FROM playlist WHERE id = :id")
    suspend fun get(id: String): PlaylistEntity?

    @Query("SELECT * FROM playlist ORDER BY pinned DESC, updatedAt DESC")
    fun all(): Flow<List<PlaylistEntity>>

    @Query("DELETE FROM playlist WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM playlist_song WHERE playlistId = :id ORDER BY position")
    suspend fun entries(id: String): List<PlaylistSongEntity>

    @Query(
        "SELECT song.* FROM playlist_song JOIN song ON song.id = playlist_song.songId " +
            "WHERE playlist_song.playlistId = :id ORDER BY playlist_song.position",
    )
    fun songs(id: String): Flow<List<SongEntity>>

    @Query("DELETE FROM playlist_song WHERE playlistId = :id")
    suspend fun clearEntries(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntries(entries: List<PlaylistSongEntity>)

    @Query("SELECT * FROM playlist WHERE id = :id")
    fun observe(id: String): Flow<PlaylistEntity?>

    @Query("SELECT * FROM playlist WHERE remoteId = :remoteId LIMIT 1")
    suspend fun byRemoteId(remoteId: String): PlaylistEntity?

    @Query("SELECT * FROM playlist")
    suspend fun allNow(): List<PlaylistEntity>

    @Query(
        "SELECT song.*, playlist_song.position AS position, playlist_song.setVideoId AS setVideoId, " +
            "playlist_song.addedAt AS entryAddedAt FROM playlist_song JOIN song ON song.id = playlist_song.songId " +
            "WHERE playlist_song.playlistId = :id ORDER BY playlist_song.position",
    )
    fun items(id: String): Flow<List<PlaylistItem>>

    @Query(
        "SELECT playlist_song.playlistId AS playlistId, COUNT(*) AS count, COALESCE(SUM(song.durationSec), 0) AS totalSec " +
            "FROM playlist_song LEFT JOIN song ON song.id = playlist_song.songId GROUP BY playlist_song.playlistId",
    )
    fun stats(): Flow<List<PlaylistStats>>

    /** The first covers of a playlist, for its 2 x 2 mosaic. */
    @Query(
        "SELECT song.thumbnailUrl FROM playlist_song JOIN song ON song.id = playlist_song.songId " +
            "WHERE playlist_song.playlistId = :id AND song.thumbnailUrl IS NOT NULL ORDER BY playlist_song.position LIMIT 4",
    )
    fun covers(id: String): Flow<List<String>>

    /** Playlists that hold any of [songIds]. */
    @Query("SELECT DISTINCT playlistId FROM playlist_song WHERE songId IN (:songIds)")
    suspend fun containingAny(songIds: List<String>): List<String>

    @Query("SELECT DISTINCT songId FROM playlist_song WHERE playlistId = :id AND songId IN (:songIds)")
    suspend fun presentIn(id: String, songIds: List<String>): List<String>

    @Query("UPDATE playlist SET title = :title, updatedAt = :at WHERE id = :id")
    suspend fun rename(id: String, title: String, at: Long)

    @Query("UPDATE playlist SET thumbnailUrl = :url, updatedAt = :at WHERE id = :id")
    suspend fun setThumbnail(id: String, url: String?, at: Long)

    @Query("UPDATE playlist SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean)

    @Query("UPDATE playlist SET updatedAt = :at WHERE id = :id")
    suspend fun touch(id: String, at: Long)

    @Query("UPDATE playlist_song SET setVideoId = :setVideoId WHERE playlistId = :id AND position = :position")
    suspend fun setEntryId(id: String, position: Int, setVideoId: String?)

    /** The stored copy of a YouTube playlist (own synced list or a saved one). */
    @Query("SELECT * FROM playlist WHERE remoteId = :remoteId OR id = :remoteId LIMIT 1")
    fun observeByRemoteId(remoteId: String): Flow<PlaylistEntity?>
}

@Dao
interface HistoryDao {
    @Insert
    suspend fun insert(event: PlayEventEntity): Long

    @Query("SELECT * FROM play_event ORDER BY startedAt DESC LIMIT :limit")
    fun recent(limit: Int = 500): Flow<List<PlayEventEntity>>

    @Query("SELECT * FROM play_event WHERE startedAt >= :from AND startedAt < :to ORDER BY startedAt")
    suspend fun between(from: Long, to: Long): List<PlayEventEntity>

    @Query("DELETE FROM play_event")
    suspend fun clear()

    @Query("DELETE FROM play_event WHERE id = :id")
    suspend fun deleteEvent(id: Long)
}

@Dao
interface SearchDao {
    @Upsert
    suspend fun remember(q: SearchQueryEntity)

    @Query("SELECT * FROM search_query WHERE `query` LIKE :prefix || '%' ORDER BY usedAt DESC LIMIT :limit")
    fun recent(prefix: String = "", limit: Int = 20): Flow<List<SearchQueryEntity>>

    @Query("DELETE FROM search_query WHERE `query` = :q")
    suspend fun forget(q: String)

    @Query("DELETE FROM search_query")
    suspend fun clear()
}

@Dao
interface LyricsDao {
    @Query("SELECT * FROM lyrics WHERE songId = :id")
    suspend fun get(id: String): LyricsEntity?

    @Query("SELECT * FROM lyrics WHERE songId = :id")
    fun observe(id: String): Flow<LyricsEntity?>

    @Upsert
    suspend fun upsert(lyrics: LyricsEntity)

    @Query("DELETE FROM lyrics WHERE songId = :id")
    suspend fun delete(id: String)

    @Query("UPDATE lyrics SET offsetMs = :ms WHERE songId = :id")
    suspend fun setOffset(id: String, ms: Int)

    @Query("UPDATE lyrics SET romanize = :on WHERE songId = :id")
    suspend fun setRomanize(id: String, on: Boolean)

    @Query("UPDATE lyrics SET translation = :text, translationLang = :lang, translationMode = :mode WHERE songId = :id")
    suspend fun setTranslation(id: String, text: String?, lang: String?, mode: String?)

    @Query("SELECT COUNT(*) FROM lyrics WHERE pinned = 1")
    suspend fun handMadeCount(): Int

    /** Forgets the hand-made mark of the oldest songs beyond [keep]. */
    @Query("UPDATE lyrics SET pinned = 0 WHERE songId IN (SELECT songId FROM lyrics WHERE pinned = 1 ORDER BY fetchedAt DESC LIMIT -1 OFFSET :keep)")
    suspend fun trimHandMade(keep: Int)

    @Query("SELECT * FROM lyrics_previous WHERE songId = :id")
    suspend fun previous(id: String): LyricsPreviousEntity?

    @Query("SELECT * FROM lyrics_previous WHERE songId = :id")
    fun observePrevious(id: String): Flow<LyricsPreviousEntity?>

    @Upsert
    suspend fun upsertPrevious(p: LyricsPreviousEntity)

    @Query("DELETE FROM lyrics_previous WHERE songId = :id")
    suspend fun deletePrevious(id: String)

    @Query("SELECT COUNT(*) FROM lyrics_previous")
    suspend fun previousCount(): Int

    @Query("SELECT COALESCE(SUM(LENGTH(text)), 0) FROM lyrics_previous")
    suspend fun previousChars(): Long

    @Query("DELETE FROM lyrics_previous WHERE songId IN (SELECT songId FROM lyrics_previous ORDER BY savedAt ASC LIMIT :n)")
    suspend fun deleteOldestPrevious(n: Int)

    @Query("SELECT * FROM lyrics_pick WHERE songId = :id")
    suspend fun pick(id: String): LyricsPickEntity?

    @Query("SELECT * FROM lyrics_pick WHERE songId = :id")
    fun observePick(id: String): Flow<LyricsPickEntity?>

    @Upsert
    suspend fun upsertPick(p: LyricsPickEntity)

    @Query("DELETE FROM lyrics_pick WHERE songId = :id")
    suspend fun deletePick(id: String)

    @Query("DELETE FROM lyrics_pick WHERE songId IN (SELECT songId FROM lyrics_pick ORDER BY pickedAt DESC LIMIT -1 OFFSET :keep)")
    suspend fun trimPicks(keep: Int)
}

@Dao
interface DownloadDao {
    @Upsert
    suspend fun upsert(d: DownloadEntity)

    @Query("SELECT * FROM download WHERE songId = :id")
    fun observe(id: String): Flow<DownloadEntity?>

    @Query("SELECT * FROM download ORDER BY createdAt DESC")
    fun all(): Flow<List<DownloadEntity>>

    @Query("DELETE FROM download WHERE songId = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM download WHERE songId = :id")
    suspend fun get(id: String): DownloadEntity?

    @Query("SELECT * FROM download")
    suspend fun allNow(): List<DownloadEntity>

    @Query("SELECT * FROM download WHERE state IN ('QUEUED', 'RUNNING') ORDER BY createdAt")
    suspend fun pending(): List<DownloadEntity>

    @Query("SELECT * FROM download WHERE songId IN (:ids)")
    fun observeMany(ids: List<String>): Flow<List<DownloadEntity>>

    @Query("DELETE FROM download WHERE songId IN (:ids)")
    suspend fun deleteMany(ids: List<String>)

    @Query("UPDATE download SET bytes = :bytes, totalBytes = :total WHERE songId = :id")
    suspend fun setProgress(id: String, bytes: Long, total: Long)

    @Query("SELECT COALESCE(SUM(totalBytes), 0) FROM download WHERE state = 'DONE'")
    fun doneBytes(): Flow<Long>

    // the player cache's record of fully cached songs

    @Upsert
    suspend fun markCached(c: CachedSongEntity)

    @Query("SELECT * FROM cached_song")
    suspend fun cachedNow(): List<CachedSongEntity>

    @Query("SELECT * FROM cached_song")
    fun cachedFlow(): Flow<List<CachedSongEntity>>

    @Query("DELETE FROM cached_song WHERE songId IN (:ids)")
    suspend fun unmarkCached(ids: List<String>)

    @Query("DELETE FROM cached_song")
    suspend fun clearCached()
}

@Dao
interface RecognitionDao {
    @Insert
    suspend fun insert(r: RecognitionEntity): Long

    @Query("SELECT * FROM recognition ORDER BY recognizedAt DESC")
    fun all(): Flow<List<RecognitionEntity>>

    @Query("SELECT * FROM recognition WHERE id = :id")
    suspend fun get(id: Long): RecognitionEntity?

    @Query("DELETE FROM recognition WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM recognition")
    suspend fun clear()
}

@Dao
interface FormatDao {
    @Upsert
    suspend fun upsert(f: FormatEntity)

    @Query("SELECT * FROM format WHERE songId = :id")
    suspend fun get(id: String): FormatEntity?
}
