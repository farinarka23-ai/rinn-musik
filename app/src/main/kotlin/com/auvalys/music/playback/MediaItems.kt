package com.auvalys.music.playback

import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.auvalys.music.core.db.SongEntity
import com.auvalys.engine.model.AlbumRef
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.Thumbnail
import com.auvalys.engine.model.Track
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import kotlinx.serialization.Serializable

/** Songs are played from "auvalys://song/<videoId>" ([SongUris]); the service turns that into a real URL when the bytes are needed. */
internal fun songUri(videoId: String) = SongUris.song(videoId).toUri()

internal const val EXTRA_DURATION = "duration_sec"
internal const val EXTRA_ARTIST_ID = "artist_id"
internal const val EXTRA_ALBUM_ID = "album_id"

/** Extras every queue item may carry (read them with the helpers below). */
const val EXTRA_ARTIST_IDS = "artist_ids"
const val EXTRA_ARTIST_NAMES = "artist_names"
const val EXTRA_EXPLICIT = "explicit"
const val EXTRA_IS_VIDEO = "is_video"
/** A podcast episode: its position is remembered and restored. */
const val EXTRA_EPISODE = "episode"
/** File path or content URI of a song on the phone or a finished download (read by the local/download source). */
const val EXTRA_LOCAL_URI = "local_uri"
/** "list" = part of the list the queue was started from, "added" = added later (shuffle "list first"). */
internal const val EXTRA_ORIGIN = "queue_origin"

/** Ids of songs on the phone start with this. */
const val LOCAL_PREFIX = "local:"

val MediaItem.isLocal: Boolean get() = mediaId.startsWith(LOCAL_PREFIX)

val MediaItem.durationSec: Int? get() = mediaMetadata.extras?.getInt(EXTRA_DURATION)?.takeIf { it > 0 }

val MediaItem.isExplicit: Boolean get() = mediaMetadata.extras?.getBoolean(EXTRA_EXPLICIT) == true

val MediaItem.isVideoSong: Boolean get() = mediaMetadata.extras?.getBoolean(EXTRA_IS_VIDEO) == true

val MediaItem.isEpisode: Boolean get() = mediaMetadata.extras?.getBoolean(EXTRA_EPISODE) == true

/** First artist name as YouTube shows it ("Name - Topic" channels without the suffix). */
val MediaItem.firstArtist: String
    get() =
        (mediaMetadata.extras?.getString(EXTRA_ARTIST_NAMES)?.split('\u001F')?.firstOrNull() ?: mediaMetadata.artist?.toString()?.substringBefore(", "))
            .orEmpty()
            .removeSuffix(" - Topic")

fun Track.toMediaItem(): MediaItem {
    val extras =
        Bundle().apply {
            durationSec?.let { putInt(EXTRA_DURATION, it) }
            artists.firstOrNull()?.id?.let { putString(EXTRA_ARTIST_ID, it) }
            putString(EXTRA_ARTIST_IDS, artists.joinToString(",") { it.id.orEmpty() })
            putString(EXTRA_ARTIST_NAMES, artists.joinToString("\u001F") { it.name })
            album?.id?.let { putString(EXTRA_ALBUM_ID, it) }
            if (explicit) putBoolean(EXTRA_EXPLICIT, true)
            if (isVideo) putBoolean(EXTRA_IS_VIDEO, true)
            if (isEpisode) putBoolean(EXTRA_EPISODE, true)
        }
    return MediaItem.Builder()
        .setMediaId(videoId)
        .setUri(songUri(videoId))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artistNames)
                .setAlbumTitle(album?.title)
                .setArtworkUri(thumbnails.pick(300)?.sized(720)?.toUri())
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .setExtras(extras)
                .build(),
        )
        .build()
}

/** A stored song as a queue item (songs on the phone and downloads keep their file in [EXTRA_LOCAL_URI]). */
fun SongEntity.toMediaItem(): MediaItem {
    val extras =
        Bundle().apply {
            durationSec?.let { putInt(EXTRA_DURATION, it) }
            artistIds.split(',').firstOrNull()?.takeIf { it.isNotBlank() }?.let { putString(EXTRA_ARTIST_ID, it) }
            putString(EXTRA_ARTIST_IDS, artistIds)
            putString(EXTRA_ARTIST_NAMES, artistNames.split(", ").joinToString("\u001F"))
            albumId?.let { putString(EXTRA_ALBUM_ID, it) }
            if (explicit) putBoolean(EXTRA_EXPLICIT, true)
            if (isVideo) putBoolean(EXTRA_IS_VIDEO, true)
            localUri?.let { putString(EXTRA_LOCAL_URI, it) }
        }
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(songUri(id))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artistNames)
                .setAlbumTitle(albumTitle)
                .setArtworkUri(thumbnailUrl?.toUri())
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .setExtras(extras)
                .build(),
        )
        .build()
}

/** A queue item as a song row of the database (for likes and history). */
fun MediaItem.toSongEntity(): SongEntity {
    val m = mediaMetadata
    val e = m.extras
    return SongEntity(
        id = mediaId,
        title = m.title?.toString().orEmpty(),
        artistNames = m.artist?.toString().orEmpty(),
        artistIds = e?.getString(EXTRA_ARTIST_IDS) ?: e?.getString(EXTRA_ARTIST_ID).orEmpty(),
        albumId = e?.getString(EXTRA_ALBUM_ID),
        albumTitle = m.albumTitle?.toString(),
        durationSec = durationSec,
        thumbnailUrl = m.artworkUri?.toString(),
        explicit = isExplicit,
        isVideo = isVideoSong,
        localUri = e?.getString(EXTRA_LOCAL_URI),
    )
}

/** The engine's form of a queue item (for radio seeds and matching). */
fun MediaItem.toTrack(): Track {
    val e = mediaMetadata.extras
    val names = e?.getString(EXTRA_ARTIST_NAMES)?.split('\u001F') ?: mediaMetadata.artist?.toString()?.split(", ").orEmpty()
    val ids = e?.getString(EXTRA_ARTIST_IDS)?.split(',').orEmpty()
    return Track(
        videoId = mediaId,
        title = mediaMetadata.title?.toString().orEmpty(),
        artists = names.filter { it.isNotBlank() }.mapIndexed { i, n -> ArtistRef(n, ids.getOrNull(i)?.takeIf { it.isNotBlank() }) },
        album = mediaMetadata.albumTitle?.toString()?.let { AlbumRef(it, e?.getString(EXTRA_ALBUM_ID)) },
        durationSec = durationSec,
        thumbnails = listOfNotNull(mediaMetadata.artworkUri?.toString()?.let { Thumbnail(it, 720, 720) }),
        explicit = isExplicit,
        isVideo = isVideoSong,
    )
}

/** Items that crossed from a controller lose their URI; give it back. */
internal fun MediaItem.playable(): MediaItem = if (SongUris.isSongScheme(localConfiguration?.uri?.scheme)) this else buildUpon().setUri(songUri(mediaId)).build()

/** A queue item as stored in the saved queue file. */
@Serializable
internal data class SavedItem(
    val id: String,
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val artwork: String? = null,
    val durationSec: Int = 0,
    val artistIds: String? = null,
    val artistNames: String? = null,
    val albumId: String? = null,
    val explicit: Boolean = false,
    val video: Boolean = false,
    val episode: Boolean = false,
    val localUri: String? = null,
    val origin: String? = null,
)

internal fun MediaItem.toSaved(): SavedItem {
    val m = mediaMetadata
    val e = m.extras
    return SavedItem(
        id = mediaId,
        title = m.title?.toString().orEmpty(),
        artist = m.artist?.toString(),
        album = m.albumTitle?.toString(),
        artwork = m.artworkUri?.toString(),
        durationSec = e?.getInt(EXTRA_DURATION) ?: 0,
        artistIds = e?.getString(EXTRA_ARTIST_IDS),
        artistNames = e?.getString(EXTRA_ARTIST_NAMES),
        albumId = e?.getString(EXTRA_ALBUM_ID),
        explicit = e?.getBoolean(EXTRA_EXPLICIT) == true,
        video = e?.getBoolean(EXTRA_IS_VIDEO) == true,
        episode = e?.getBoolean(EXTRA_EPISODE) == true,
        localUri = e?.getString(EXTRA_LOCAL_URI),
        origin = e?.getString(EXTRA_ORIGIN),
    )
}

internal fun SavedItem.toMediaItem(): MediaItem {
    val extras =
        Bundle().apply {
            if (durationSec > 0) putInt(EXTRA_DURATION, durationSec)
            artistIds?.let {
                putString(EXTRA_ARTIST_IDS, it)
                it.split(',').firstOrNull()?.takeIf { s -> s.isNotBlank() }?.let { s -> putString(EXTRA_ARTIST_ID, s) }
            }
            artistNames?.let { putString(EXTRA_ARTIST_NAMES, it) }
            albumId?.let { putString(EXTRA_ALBUM_ID, it) }
            if (explicit) putBoolean(EXTRA_EXPLICIT, true)
            if (video) putBoolean(EXTRA_IS_VIDEO, true)
            if (episode) putBoolean(EXTRA_EPISODE, true)
            localUri?.let { putString(EXTRA_LOCAL_URI, it) }
            origin?.let { putString(EXTRA_ORIGIN, it) }
        }
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(songUri(id))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setArtworkUri(artwork?.toUri())
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .setExtras(extras)
                .build(),
        )
        .build()
}

/** A copy of the item with one extra changed. */
internal fun MediaItem.withExtra(key: String, value: String): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle()).apply { putString(key, value) }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
}
