package com.auvalys.music.ui.screens.common

import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.AlbumRef
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Thumbnail
import com.auvalys.engine.model.Track
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import kotlinx.serialization.json.Json

/*
 * Conversions between what the engine reads from YouTube and what the database stores. Stored rows keep the user's
 * own fields (likes, library dates, play time) when YouTube's details are written over them.
 */

/** JSON for engine items stored in the database (speed dial, cached pages). */
val YtJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

fun MusicItem.toJson(): String = YtJson.encodeToString(MusicItem.serializer(), this)

fun musicItemOf(json: String?): MusicItem? = json?.let { runCatching { YtJson.decodeFromString(MusicItem.serializer(), it) }.getOrNull() }

/** A stored picture address as a thumbnail list for [com.auvalys.music.ui.components.Artwork]. */
fun thumbsOf(url: String?): List<Thumbnail> = if (url.isNullOrEmpty()) emptyList() else listOf(Thumbnail(url, 544, 544))

/** The picture address to store: square artwork asked for at [px]. */
fun List<Thumbnail>.bestUrl(px: Int = 544): String? = pick(px / 2)?.sized(px)

/** Phone files are stored with this id prefix; YouTube never sees them. */
fun isPhoneSong(id: String) = id.startsWith("local:")

fun Track.toSongEntity(old: SongEntity? = null): SongEntity {
    val base = old ?: SongEntity(id = videoId, title = title, artistNames = artistNames)
    return base.copy(
        title = title.ifEmpty { base.title },
        artistNames = artistNames.ifEmpty { base.artistNames },
        artistIds = if (artists.any { it.id != null }) artists.joinToString(",") { it.id.orEmpty() } else base.artistIds,
        albumId = album?.id ?: base.albumId,
        albumTitle = album?.title ?: base.albumTitle,
        durationSec = durationSec ?: base.durationSec,
        thumbnailUrl = thumbnails.bestUrl() ?: base.thumbnailUrl,
        explicit = explicit || base.explicit,
        isVideo = isVideo,
        episode = base.episode || isEpisode,
        uploaded = base.uploaded || uploadEntityId != null,
    )
}

fun SongEntity.artistRefs(): List<ArtistRef> {
    val names = artistNames.split(", ").filter { it.isNotBlank() }
    val ids = artistIds.split(",")
    return names.mapIndexed { i, n -> ArtistRef(n, ids.getOrNull(i)?.takeIf { it.isNotEmpty() }) }
}

fun SongEntity.toTrack(): Track =
    Track(
        videoId = id,
        title = title,
        artists = artistRefs(),
        album = if (albumId != null || albumTitle != null) AlbumRef(albumTitle.orEmpty(), albumId) else null,
        durationSec = durationSec,
        thumbnails = thumbsOf(thumbnailUrl),
        explicit = explicit,
        isVideo = isVideo,
        isEpisode = albumId?.startsWith("MPSP") == true,
    )

fun Album.toAlbumEntity(old: AlbumEntity? = null): AlbumEntity {
    val base = old ?: AlbumEntity(id = browseId, title = title)
    return base.copy(
        title = title.ifEmpty { base.title },
        artistNames = artists.joinToString(", ") { it.name }.ifEmpty { base.artistNames },
        artistIds = if (artists.any { it.id != null }) artists.joinToString(",") { it.id.orEmpty() } else base.artistIds,
        year = year ?: base.year,
        thumbnailUrl = thumbnails.bestUrl() ?: base.thumbnailUrl,
        playlistId = playlistId ?: base.playlistId,
    )
}

fun AlbumEntity.toAlbum(): Album =
    Album(
        browseId = id,
        title = title,
        artists = artistNames.split(", ").filter { it.isNotBlank() }.let { names ->
            val ids = artistIds.split(",")
            names.mapIndexed { i, n -> ArtistRef(n, ids.getOrNull(i)?.takeIf { it.isNotEmpty() }) }
        },
        year = year,
        thumbnails = thumbsOf(thumbnailUrl),
        playlistId = playlistId,
    )

fun Artist.toArtistEntity(old: ArtistEntity? = null): ArtistEntity {
    val base = old ?: ArtistEntity(id = browseId, name = title)
    return base.copy(
        name = title.ifEmpty { base.name },
        thumbnailUrl = thumbnails.bestUrl() ?: base.thumbnailUrl,
        isChannel = isChannel || base.isChannel,
    )
}

fun ArtistEntity.toArtist(): Artist = Artist(browseId = id, title = name, thumbnails = thumbsOf(thumbnailUrl), isChannel = isChannel)

fun PlaylistEntity.toPlaylist(): Playlist =
    Playlist(playlistId = remoteId ?: id, title = title, author = author?.let { ArtistRef(it) }, thumbnails = thumbsOf(thumbnailUrl))

fun PodcastEntity.toPlaylist(): Playlist =
    Playlist(playlistId = id, title = title, author = author?.let { ArtistRef(it, channelId) }, thumbnails = thumbsOf(thumbnailUrl), isPodcast = true, count = episodeCount)

fun Playlist.toPodcastEntity(old: PodcastEntity? = null): PodcastEntity {
    val base = old ?: PodcastEntity(id = playlistId, title = title)
    return base.copy(
        title = title.ifEmpty { base.title },
        author = author?.name ?: base.author,
        channelId = author?.id ?: base.channelId,
        thumbnailUrl = thumbnails.bestUrl() ?: base.thumbnailUrl,
        episodeCount = count ?: base.episodeCount,
        updatedAt = System.currentTimeMillis(),
    )
}

/** A share link on music.youtube.com for an item (10.1). */
fun shareLink(item: MusicItem): String? =
    when (item) {
        is Track -> "https://music.youtube.com/watch?v=${item.videoId}"
        is Album -> item.playlistId?.let { "https://music.youtube.com/playlist?list=$it" } ?: "https://music.youtube.com/browse/${item.browseId}"
        is Playlist -> "https://music.youtube.com/playlist?list=${item.realPlaylistId}"
        is Artist -> "https://music.youtube.com/channel/${item.browseId}"
    }
