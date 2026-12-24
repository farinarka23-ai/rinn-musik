package com.auvalys.engine.model

import kotlinx.serialization.Serializable

@Serializable
data class Thumbnail(val url: String, val width: Int = 0, val height: Int = 0)

/** Picks the smallest thumbnail at least [minSize] px wide, else the biggest one. */
fun List<Thumbnail>.pick(minSize: Int): Thumbnail? =
    filter { it.width >= minSize }.minByOrNull { it.width } ?: maxByOrNull { it.width }

/**
 * A Google image URL at a chosen size. YouTube Music artwork URLs end in "=w120-h120-..." and can be asked for at any
 * size; other URLs are returned unchanged.
 */
fun Thumbnail.sized(px: Int): String {
    val i = url.lastIndexOf("=w")
    if (i < 0 || !(url.contains("googleusercontent.com") || url.contains("ggpht.com"))) return url
    return url.substring(0, i) + "=w$px-h$px-l90-rj"
}

@Serializable
data class ArtistRef(val name: String, val id: String? = null)

@Serializable
data class AlbumRef(val title: String, val id: String? = null)

/** Anything that can appear in a list or shelf. */
@Serializable
sealed interface MusicItem {
    val title: String
    val thumbnails: List<Thumbnail>
}

@Serializable
data class Track(
    val videoId: String,
    override val title: String,
    val artists: List<ArtistRef> = emptyList(),
    /** The album; for a podcast episode this is the show (an "MPSP..." id). */
    val album: AlbumRef? = null,
    val durationSec: Int? = null,
    override val thumbnails: List<Thumbnail> = emptyList(),
    val explicit: Boolean = false,
    /** A music video or an uploaded video rather than an audio track. */
    val isVideo: Boolean = false,
    /** Position id inside a playlist, needed to edit or reorder it. */
    val setVideoId: String? = null,
    /** "332 jt pemutaran" and similar, as YouTube wrote it. */
    val plays: String? = null,
    /** A podcast episode. */
    val isEpisode: Boolean = false,
    /** When an episode came out, as YouTube wrote it ("14 Nov"). */
    val published: String? = null,
    /** Episode description (podcast pages only). */
    val description: String? = null,
    /** Signed in only: token that adds the song to the account's library, and the one that removes it. */
    val libraryAddToken: String? = null,
    val libraryRemoveToken: String? = null,
    /** Signed in only: token that removes this entry from the account's listening history. */
    val historyRemoveToken: String? = null,
    /** The user's own upload: the id needed to delete it. */
    val uploadEntityId: String? = null,
) : MusicItem {
    val artistNames: String get() = artists.joinToString(", ") { it.name }

    /** In the account's library (as far as the answer says), or null when it did not say. */
    val inLibrary: Boolean? get() = when {
        libraryRemoveToken != null && libraryAddToken == null -> true
        libraryAddToken != null && libraryRemoveToken == null -> false
        else -> null
    }
}

@Serializable
data class Album(
    val browseId: String,
    override val title: String,
    val artists: List<ArtistRef> = emptyList(),
    val year: Int? = null,
    override val thumbnails: List<Thumbnail> = emptyList(),
    val explicit: Boolean = false,
    /** "Album", "Single", "EP" in the answer's language. */
    val kind: String? = null,
    /** Id to play the album as a queue (OLAK5uy_...), when the card offered one. */
    val playlistId: String? = null,
) : MusicItem

@Serializable
data class Artist(
    val browseId: String,
    override val title: String,
    override val thumbnails: List<Thumbnail> = emptyList(),
    /** "53,7 jt audiens bulanan", "2,39 jt subscriber" and similar. */
    val subtitle: String? = null,
    /** An uploader's channel rather than an artist page. */
    val isChannel: Boolean = false,
) : MusicItem

@Serializable
data class Playlist(
    /**
     * Playlist id without the "VL" browse prefix. Podcast shows keep their "MPSP" browse prefix here (see [isPodcast]);
     * [realPlaylistId] gives the plain list id.
     */
    val playlistId: String,
    override val title: String,
    val author: ArtistRef? = null,
    override val thumbnails: List<Thumbnail> = emptyList(),
    val subtitle: String? = null,
    /** A podcast show. */
    val isPodcast: Boolean = false,
    /** Number of songs or episodes, when the answer said it. */
    val count: Int? = null,
) : MusicItem {
    val browseId: String get() = if (playlistId.startsWith("MPSP")) playlistId else "VL$playlistId"

    /** The YouTube list id (for podcasts: without "MPSP"). */
    val realPlaylistId: String get() = playlistId.removePrefix("MPSP")
}

/** A "Play all" or "See all" link of a shelf. */
@Serializable
data class Link(
    val browseId: String? = null,
    val params: String? = null,
    val playlistId: String? = null,
    val videoId: String? = null,
    /** YouTube's page type ("MUSIC_PAGE_TYPE_ALBUM", ...), when it said. */
    val pageType: String? = null,
)

@Serializable
data class Shelf(
    val title: String?,
    val items: List<MusicItem>,
    val more: Link? = null,
    /** Token for the next page of this shelf (search results). */
    val continuation: String? = null,
    /** Small line above the title ("Lebih banyak dari", "Mix untuk Anda"...). */
    val label: String? = null,
    /** Picture next to the title (artist shelves on Home), when YouTube sent one. */
    val thumbnails: List<Thumbnail> = emptyList(),
)

@Serializable
data class Chip(val title: String, val link: Link)

data class SearchPage(
    val top: MusicItem?,
    val shelves: List<Shelf>,
)

data class HomePage(
    val shelves: List<Shelf>,
    val chips: List<Chip>,
    val continuation: String?,
)

data class AlbumPage(
    val album: Album,
    /** Id to play the whole album as a queue (OLAK5uy_...). */
    val playlistId: String?,
    val tracks: List<Track>,
    val description: String?,
    /** "10 lagu • 38 menit". */
    val summary: String?,
    val shelves: List<Shelf>,
    /** Other editions of this album ("Versi lain"). */
    val otherVersions: List<Album> = emptyList(),
)

data class ArtistPage(
    val artist: Artist,
    val description: String?,
    val shelves: List<Shelf>,
    val shuffle: Link?,
    val radio: Link?,
    /** The channel id to subscribe to (usually the artist id). */
    val channelId: String? = null,
    /** Whether the signed-in account follows this artist (false when signed out). */
    val subscribed: Boolean = false,
    /** "2,39 jt" subscribers, as YouTube wrote it. */
    val subscribers: String? = null,
    /** "53,7 jt pendengar bulanan" and similar. */
    val monthlyListeners: String? = null,
)

data class PlaylistPage(
    val playlist: Playlist,
    val description: String?,
    val summary: String?,
    val tracks: List<Track>,
    val continuation: String?,
    /** The signed-in user owns the list and can edit it. */
    val editable: Boolean = false,
    /** Song count YouTube states in the header, when it did. */
    val count: Int? = null,
)

data class Queue(
    val tracks: List<Track>,
    /** Index of the song that was asked for. */
    val current: Int,
    val playlistId: String?,
    val continuation: String?,
    val lyricsBrowseId: String?,
    val relatedBrowseId: String?,
    /**
     * YouTube Music's own audio/video pairs in this queue, by the queue entry's video id (signed-in answers wrap such
     * entries in a `playlistPanelVideoWrapperRenderer`): the music video of an audio track, or the other way round.
     */
    val counterparts: Map<String, Counterpart> = emptyMap(),
)

/**
 * The other version of a song: the music video of an audio track (or the audio track of a video), and how their times
 * line up. A song time t inside a segment plays at `counterpartStartMs + (t - primaryStartMs)` in the other version.
 */
data class Counterpart(
    val track: Track,
    val segments: List<TimeSegment> = emptyList(),
) {
    /**
     * Time in the counterpart for [primaryMs] in the queue entry: inside a segment it follows that segment, before the
     * first one it keeps the first segment's offset, after the last one the last segment's offset.
     */
    fun counterpartTimeMs(primaryMs: Long): Long {
        if (segments.isEmpty()) return primaryMs
        val s =
            segments.firstOrNull { primaryMs >= it.primaryStartMs && primaryMs < it.primaryStartMs + it.durationMs }
                ?: if (primaryMs < segments.first().primaryStartMs) segments.first() else segments.last()
        return (s.counterpartStartMs + (primaryMs - s.primaryStartMs)).coerceAtLeast(0L)
    }

    /** The counterpart's lead at the start of the song (positive = the video runs ahead), in ms. */
    val startOffsetMs: Long get() = segments.firstOrNull()?.let { it.counterpartStartMs - it.primaryStartMs } ?: 0L
}

/** One piece of a [Counterpart]'s time map (all in ms). */
data class TimeSegment(val primaryStartMs: Long, val counterpartStartMs: Long, val durationMs: Long)

data class Suggestions(val queries: List<String>, val items: List<MusicItem>)

data class Lyrics(val text: String, val source: String?)

/** Search filters; the values are the ones YouTube Music's own filter chips send (read from its answers, Nov 2026). */
enum class SearchFilter(internal val params: String?) {
    ALL(null),
    SONGS("EgWKAQIIAWoSEAQQAxAFEAkQChAVEA4QEBAR"),
    VIDEOS("EgWKAQIQAWoSEAQQAxAFEAkQChAVEA4QEBAR"),
    ALBUMS("EgWKAQIYAWoSEAQQAxAFEAkQChAVEA4QEBAR"),
    ARTISTS("EgWKAQIgAWoSEAQQAxAFEAkQChAVEA4QEBAR"),
    COMMUNITY_PLAYLISTS("EgeKAQQoAEABahIQBBADEAUQCRAKEBUQDhAQEBE%3D"),
    FEATURED_PLAYLISTS("EgeKAQQoADgBahIQBBADEAUQCRAKEBUQDhAQEBE%3D"),
    PROFILES("EgWKAQJYAWoSEAQQAxAFEAkQChAVEA4QEBAR"),
    PODCASTS("EgWKAQJQAWoSEAQQAxAFEAkQChAVEA4QEBAR"),
    EPISODES("EgWKAQJIAWoSEAQQAxAFEAkQChAVEA4QEBAR"),
}

/** One audio stream of a song. */
@Serializable
data class AudioFormat(
    val itag: Int,
    val mimeType: String,
    val bitrate: Int,
    val url: String,
    val contentLength: Long?,
    val sampleRate: Int?,
    val channels: Int?,
    /** "AUDIO_QUALITY_MEDIUM" and similar. */
    val quality: String?,
) {
    val isOpus: Boolean get() = mimeType.contains("opus")
    val container: String get() = mimeType.substringBefore(';').substringAfter('/')
}

data class StreamSet(
    val videoId: String,
    val formats: List<AudioFormat>,
    /** Unix time (s) after which the URLs stop working. */
    val expiresAt: Long?,
    val loudnessDb: Double?,
    val durationSec: Int?,
    val title: String?,
    val author: String?,
    /** Client that gave these URLs; requests for the bytes must use its user agent. */
    val clientName: String,
    val userAgent: String,
    /** YouTube's perceptual loudness of the song in dB, when the answer gave it. */
    val perceptualLoudnessDb: Double? = null,
    /** The video-only streams of the same answer (H.264 in MP4), largest first; for the player's video mode. */
    val videos: List<VideoFormat> = emptyList(),
)

/** One video-only stream of a song (no sound; the player plays it muted beside the audio). */
@Serializable
data class VideoFormat(
    val itag: Int,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val url: String,
)

/** What the Details sheet shows about a song (10.14). */
data class SongDetails(
    val videoId: String,
    val title: String?,
    val author: String?,
    val channelId: String?,
    val durationSec: Int?,
    val views: Long?,
    val description: String?,
)

/** YouTube refused to play a song; [reason] is its own message. */
class Unplayable(val videoId: String, val reason: String) : Exception("$videoId: $reason")

// ---- explore ----------------------------------------------------------------------------------------------------------

/** One tile of the moods and genres page. [color] is YouTube's stripe colour (ARGB), when it sent one. */
@Serializable
data class Mood(val title: String, val link: Link, val color: Long? = null)

@Serializable
data class MoodGroup(val title: String, val moods: List<Mood>)

/** A page of shelves with its own title (a mood, a genre, charts, new releases...). */
data class BrowsePage(val title: String?, val shelves: List<Shelf>, val continuation: String? = null)

/** A flat list of items with a next-page token ("more" pages of an artist, library lists). */
data class ItemsPage(val title: String?, val items: List<MusicItem>, val continuation: String?)

// ---- podcasts ---------------------------------------------------------------------------------------------------------

data class PodcastPage(
    /** The show ([Playlist.isPodcast] is true; its id keeps the "MPSP" prefix). */
    val podcast: Playlist,
    val description: String?,
    val episodes: List<Track>,
    val continuation: String?,
    /** Whether the show is saved in the signed-in account's library, when the answer said. */
    val saved: Boolean? = null,
)

// ---- account ----------------------------------------------------------------------------------------------------------

/** The signed-in account. */
data class AccountInfo(val name: String, val email: String?, val handle: String?, val thumbnails: List<Thumbnail>)

/** One channel (personal or brand account) of the signed-in Google account. */
data class AccountChannel(
    val name: String,
    val handle: String?,
    val byline: String?,
    val thumbnails: List<Thumbnail>,
    val selected: Boolean,
    val hasChannel: Boolean,
    /** Brand page id, null for the personal channel. */
    val pageId: String?,
    /** Data-sync id of this channel, when the answer gave it. */
    val dataSyncId: String?,
    /** Web address that switches the browser session to this channel. */
    val signInUrl: String?,
)

/** Lists of the account's library. [browseId] is what YouTube Music's own library tabs ask for. */
enum class LibraryKind(val browseId: String) {
    /** Songs in the library (not only liked ones). */
    SONGS("FEmusic_liked_videos"),
    ALBUMS("FEmusic_liked_albums"),
    PLAYLISTS("FEmusic_liked_playlists"),
    /** Artist subscriptions. */
    SUBSCRIPTIONS("FEmusic_library_corpus_artists"),
    /** Artists of library songs. */
    ARTISTS("FEmusic_library_corpus_track_artists"),
    UPLOADED_SONGS("FEmusic_library_privately_owned_tracks"),
    UPLOADED_ALBUMS("FEmusic_library_privately_owned_releases"),
    UPLOADED_ARTISTS("FEmusic_library_privately_owned_artists"),
    /** Saved podcast shows. */
    PODCASTS("FEmusic_library_non_music_audio_list"),
    /** Subscribed podcast channels. */
    PODCAST_CHANNELS("FEmusic_library_non_music_audio_channels_list"),
}

/** One day group of the account's listening history ("Hari ini", "Yesterday", "Senin", "12 Nov"...). */
data class HistorySection(val title: String, val tracks: List<Track>)

data class HistoryPage(val sections: List<HistorySection>, val continuation: String?)

/** One change to a YouTube playlist. */
sealed interface PlaylistEdit {
    data class Add(val videoId: String) : PlaylistEdit

    data class Remove(val videoId: String, val setVideoId: String) : PlaylistEdit

    /** Moves [setVideoId] in front of [beforeSetVideoId] (null = to the end). */
    data class Move(val setVideoId: String, val beforeSetVideoId: String?) : PlaylistEdit

    data class Rename(val title: String) : PlaylistEdit

    data class Describe(val description: String) : PlaylistEdit

    /** "PUBLIC", "UNLISTED" or "PRIVATE". */
    data class Privacy(val status: String) : PlaylistEdit
}

/** What YouTube answered to a playlist edit; [added] pairs each added video id with its new entry id. */
data class EditResult(val ok: Boolean, val added: List<Pair<String, String>> = emptyList())
