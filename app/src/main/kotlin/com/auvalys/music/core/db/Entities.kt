package com.auvalys.music.core.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * Auvalys's own database schema (version 1). Feature code may add columns or tables with a migration, but never rename
 * existing ones: users' libraries live here.
 */

/** A song the app knows about: played, liked, saved, downloaded or found on the phone. */
@Entity(tableName = "song", indices = [Index("likedAt"), Index("addedAt"), Index("lastPlayedAt"), Index("albumId")])
data class SongEntity(
    /** YouTube video id, or "local:<MediaStore id>" for music files on the phone. */
    @PrimaryKey val id: String,
    val title: String,
    /** Artist names joined with ", " as shown. */
    val artistNames: String,
    /** Artist browse ids joined with "," in the same order (may be shorter than the names). */
    val artistIds: String = "",
    val albumId: String? = null,
    val albumTitle: String? = null,
    val durationSec: Int? = null,
    val thumbnailUrl: String? = null,
    val explicit: Boolean = false,
    val isVideo: Boolean = false,
    /** When the user liked it (null = not liked). */
    val likedAt: Long? = null,
    /** When it was added to the library (null = not in the library). */
    val addedAt: Long? = null,
    val playCount: Int = 0,
    val totalPlayMs: Long = 0,
    val lastPlayedAt: Long? = null,
    /** File path or content URI for local songs and finished downloads. */
    val localUri: String? = null,
    /** Hidden from lists and never played by radio (the user blocked it). */
    val blocked: Boolean = false,
    /** One of the user's own uploads to YouTube Music. */
    val uploaded: Boolean = false,
    /** A podcast episode (library + episode = saved for later). */
    val episode: Boolean = false,
)

@Entity(tableName = "artist", indices = [Index("followedAt")])
data class ArtistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val thumbnailUrl: String? = null,
    val isChannel: Boolean = false,
    val followedAt: Long? = null,
    val updatedAt: Long = 0,
    /** A podcast channel (followed from a podcast page). */
    val podcastChannel: Boolean = false,
)

@Entity(tableName = "album", indices = [Index("savedAt")])
data class AlbumEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artistNames: String = "",
    val artistIds: String = "",
    val year: Int? = null,
    val thumbnailUrl: String? = null,
    /** OLAK5uy_ id used to play the album as a queue. */
    val playlistId: String? = null,
    val songCount: Int? = null,
    val savedAt: Long? = null,
    val updatedAt: Long = 0,
    /** Made from the user's own uploads. */
    val uploaded: Boolean = false,
)

@Entity(tableName = "playlist", indices = [Index("remoteId")])
data class PlaylistEntity(
    /** "local:<uuid>" for playlists made in the app, else the YouTube playlist id. */
    @PrimaryKey val id: String,
    val title: String,
    val author: String? = null,
    val thumbnailUrl: String? = null,
    /** YouTube playlist id when it is synced with the user's account or saved from YouTube. */
    val remoteId: String? = null,
    /** The user can edit it (own local or own YouTube playlist). */
    val editable: Boolean = true,
    val pinned: Boolean = false,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    /** Where it was imported from: "spotify", "apple_music", "file", or null. */
    val importedFrom: String? = null,
    /** Song count YouTube gives for it (shown while no songs are stored). */
    val remoteSongCount: Int? = null,
)

@Entity(tableName = "playlist_song", primaryKeys = ["playlistId", "position"], indices = [Index("songId")])
data class PlaylistSongEntity(
    val playlistId: String,
    val position: Int,
    val songId: String,
    /** YouTube's id of this entry inside a synced playlist (needed to move or remove it there). */
    val setVideoId: String? = null,
    val addedAt: Long = 0,
)

/** One listening session of a song; history, statistics, streak and recap are computed from these. */
@Entity(tableName = "play_event", indices = [Index("songId"), Index("startedAt")])
data class PlayEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: String,
    val startedAt: Long,
    val playedMs: Long,
)

@Entity(tableName = "search_query")
data class SearchQueryEntity(
    @PrimaryKey val query: String,
    val usedAt: Long,
)

/** Lyrics found for a song, kept so they open instantly and work offline. */
@Entity(tableName = "lyrics", indices = [Index("pinned")])
data class LyricsEntity(
    @PrimaryKey val songId: String,
    /** Which source gave them ("lrclib", "kugou", "yt_music", "manual", ...; "none" = looked up, nothing found). */
    val source: String,
    /** Time-synced lyrics in Auvalys's LRC form (line or word timing), or null. */
    val synced: String? = null,
    val plain: String? = null,
    /** The user's timing correction in ms (+ = lyrics earlier). */
    val offsetMs: Int = 0,
    /** Hand-made (edited, taken from the search list, previous lyrics taken back): never replaced automatically. */
    val pinned: Boolean = false,
    val fetchedAt: Long = 0,
    /** Translation, one entry per lyric line joined with "\n" (empty entries for lines without one). */
    val translation: String? = null,
    val translationLang: String? = null,
    /** "translation" or "transcription". */
    val translationMode: String? = null,
    /** Per-song "Romanize current track" switch. */
    val romanize: Boolean = true,
)

/** The text a song had before other lyrics replaced it ("Previous lyrics" in the source picker). */
@Entity(tableName = "lyrics_previous", indices = [Index("savedAt")])
data class LyricsPreviousEntity(
    @PrimaryKey val songId: String,
    val text: String,
    val source: String,
    val savedAt: Long,
    /** The replaced text was hand-made (a later hand-made text may overwrite this one). */
    val handMade: Boolean = false,
)

/** The lyrics source the user chose for a song in the source picker. */
@Entity(tableName = "lyrics_pick", indices = [Index("pickedAt")])
data class LyricsPickEntity(
    @PrimaryKey val songId: String,
    val source: String,
    val pickedAt: Long,
)

@Entity(tableName = "download")
data class DownloadEntity(
    @PrimaryKey val songId: String,
    /** QUEUED, RUNNING, DONE, FAILED. */
    val state: String,
    val bytes: Long = 0,
    val totalBytes: Long = 0,
    val itag: Int? = null,
    val createdAt: Long = 0,
    val error: String? = null,
    /** When it finished (DONE). */
    val doneAt: Long? = null,
    /** The finished file, or the partial file while it runs. */
    val filePath: String? = null,
    val mimeType: String? = null,
)

/** A music file on the phone, as last read from the system media index (song id "local:<mediaId>"). */
@Entity(tableName = "local_file", indices = [Index("mediaId")])
data class LocalFileEntity(
    @PrimaryKey val songId: String,
    val mediaId: Long,
    val uri: String,
    /** Folder path relative to its volume, e.g. "Music/Band/". */
    val folder: String,
    val fileName: String,
    val volume: String,
    val dateModified: Long,
    val durationSec: Int,
    val sizeBytes: Long,
    /** Not found in the last scan but kept (the user liked it, played it, or put it in a playlist). */
    val missingSince: Long? = null,
)

/** A song whose whole audio sits in the player cache (not downloaded). */
@Entity(tableName = "cached_song")
data class CachedSongEntity(
    @PrimaryKey val songId: String,
    val cachedAt: Long,
    val bytes: Long = 0,
)

/** An item pinned to the speed dial on Home. Id = "<type>:<targetId>". */
@Entity(tableName = "speed_dial_pin")
data class PinEntity(
    @PrimaryKey val id: String,
    /** "song", "album", "artist", "playlist" (online) or "local_playlist". */
    val type: String,
    val targetId: String,
    val title: String,
    val subtitle: String? = null,
    val thumbnailUrl: String? = null,
    val explicit: Boolean = false,
    val createdAt: Long = 0,
)

/** A podcast show saved to the library. */
@Entity(tableName = "podcast", indices = [Index("savedAt")])
data class PodcastEntity(
    /** YouTube browse id ("MPSP..."). */
    @PrimaryKey val id: String,
    val title: String,
    val author: String? = null,
    val thumbnailUrl: String? = null,
    val channelId: String? = null,
    val savedAt: Long? = null,
    val updatedAt: Long = 0,
    /** Number of episodes YouTube states for the show. */
    val episodeCount: Int? = null,
)

/** A song identified by music recognition (newest first in the recognition history). */
@Entity(tableName = "recognition", indices = [Index("recognizedAt")])
data class RecognitionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val recognizedAt: Long,
    val title: String,
    val artist: String,
    val album: String? = null,
    val matchedVideoId: String? = null,
    val artworkUrl: String? = null,
    val artworkLargeUrl: String? = null,
    val recordLabel: String? = null,
    val released: String? = null,
    val genreName: String? = null,
    val isrcCode: String? = null,
    val appleLink: String? = null,
    val spotifyLink: String? = null,
    val shazamLink: String? = null,
)

/** The audio format a song last played in (for the format label and loudness normalization). */
@Entity(tableName = "format")
data class FormatEntity(
    @PrimaryKey val songId: String,
    val itag: Int,
    val mimeType: String,
    val bitrate: Int,
    val sampleRate: Int? = null,
    val contentLength: Long? = null,
    val loudnessDb: Double? = null,
)

// ---- YouTube account sync, Home, album/artist pages and podcasts (owner: feature "youtube") ----------------------------

/** YouTube-side facts about a song that the account sync, uploads and podcasts need. One row per song that has any. */
@Entity(tableName = "song_remote", indices = [Index("uploadEntityId"), Index("laterAt")])
data class SongRemoteEntity(
    @PrimaryKey val songId: String,
    /** Set for the user's own uploads: the id YouTube needs to delete it. */
    val uploadEntityId: String? = null,
    /** When it was seen in the account's uploads (null = not an upload). */
    val uploadedAt: Long? = null,
    /** Tokens that add the song to / remove it from the account's library. */
    val libraryAddToken: String? = null,
    val libraryRemoveToken: String? = null,
    /** A podcast episode. */
    val episode: Boolean = false,
    /** Saved in "Episodes for later" (local first, then the account). */
    val laterAt: Long? = null,
    /** Entry id of the episode in the account's "Episodes for later" list. */
    val laterSetVideoId: String? = null,
    /** Where to resume an episode, in ms (0 = from the start). */
    val positionMs: Long = 0,
)

/** More about an artist: its channel for subscribing, the podcast-channel mark and a stored copy of its page. */
@Entity(tableName = "artist_extra")
data class ArtistExtraEntity(
    @PrimaryKey val artistId: String,
    val channelId: String? = null,
    val podcastChannel: Boolean = false,
    /** The last artist page as JSON (shown instantly, then refreshed). */
    val pageJson: String? = null,
    val pageAt: Long = 0,
)

/** Track order of a stored album. */
@Entity(tableName = "album_song", primaryKeys = ["albumId", "position"], indices = [Index("songId")])
data class AlbumSongEntity(
    val albumId: String,
    val position: Int,
    val songId: String,
)

/** Songs YouTube lists as related to a song (stored the first time the song is played; Home picks from them). */
@Entity(tableName = "related_song", primaryKeys = ["songId", "relatedId"], indices = [Index("relatedId")])
data class RelatedSongEntity(
    val songId: String,
    val relatedId: String,
    val position: Int,
)

/** A play the user removed from history; the account history merge never brings it back. */
@Entity(tableName = "play_removal", indices = [Index("songId", "day")])
data class PlayRemovalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: String,
    /** Local epoch day of the removed play. */
    val day: Long,
    val at: Long,
)

/** Sync details of a playlist linked to YouTube ([playlistId] is the local playlist row id). */
@Entity(tableName = "playlist_remote")
data class PlaylistRemoteEntity(
    @PrimaryKey val playlistId: String,
    /** Song count YouTube states for the list. */
    val remoteCount: Int? = null,
    val syncedAt: Long = 0,
    /** Edits are being pushed until this time; the list's sync waits. */
    val editingUntil: Long = 0,
)
