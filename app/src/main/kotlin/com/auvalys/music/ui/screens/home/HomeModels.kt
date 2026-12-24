package com.auvalys.music.ui.screens.home

import androidx.compose.runtime.Immutable
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.Chip
import com.auvalys.engine.model.Mood
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Shelf
import com.auvalys.engine.model.Track
import kotlinx.coroutines.CancellationException

/** One "Fresh today" card: a song related to [seed] (a liked song), the reason line to show and its play count. */
@Immutable
data class FreshPick(val track: Track, val seed: Track, val reason: Int, val plays: Int)

/** One "Picks from listeners" card: a community playlist and its first songs. */
@Immutable
data class CommunityPick(val playlist: Playlist, val tracks: List<Track>)

/** One "More like ..." row; [seed] is the artist, song or album it grew from. */
@Immutable
data class MoreLikeRow(val key: String, val seed: MusicItem, val items: List<MusicItem>)

/** A YouTube home section with a key that stays unique while pages are appended; [paged] = came from infinite scroll. */
@Immutable
data class YtShelf(val key: String, val shelf: Shelf, val index: Int, val paged: Boolean)

/** Everything normal Home shows (no chip selected). */
@Immutable
data class HomeContent(
    val quick: List<Track> = emptyList(),
    val forgotten: List<Track> = emptyList(),
    val keepGoing: List<MusicItem> = emptyList(),
    val fresh: List<FreshPick> = emptyList(),
    val community: List<CommunityPick> = emptyList(),
    val mixes: List<Playlist> = emptyList(),
    val moreLike: List<MoreLikeRow> = emptyList(),
    val youtube: List<YtShelf> = emptyList(),
    val moods: List<Mood> = emptyList(),
    val continuation: String? = null,
)

/** Extra sections of the Podcasts chip (3.5). */
@Immutable
data class PodcastExtras(val shows: List<Playlist>, val later: List<Track>, val channels: List<Playlist>)

/** The feed of a selected chip. */
@Immutable
data class ChipFeed(
    val chip: Chip,
    val loading: Boolean,
    val error: Throwable? = null,
    val shelves: List<YtShelf> = emptyList(),
    val continuation: String? = null,
    val podcast: PodcastExtras? = null,
)

/** Song ids with a like, in the library, or downloaded (read live from the database). */
@Immutable
data class Badges(val liked: Set<String>, val library: Set<String>, val downloaded: Set<String>) {
    fun of(id: String): Int = (if (id in liked) LIKED else 0) or (if (id in library) LIBRARY else 0) or (if (id in downloaded) DOWNLOADED else 0)

    companion object {
        const val LIKED = 1
        const val LIBRARY = 2
        const val DOWNLOADED = 4
        val NONE = Badges(emptySet(), emptySet(), emptySet())
    }
}

/** One tile of "Your go-tos"; [localPlaylistId] is set for a pinned local playlist. */
@Immutable
data class DialItem(val key: String, val item: MusicItem, val pinned: Boolean, val localPlaylistId: String?)

enum class SecKind { DIAL, QUICK, COMMUNITY, FRESH, KEEP, MIXES, FORGOTTEN, MORE_LIKE, YT_SONGS, YT_CARDS, MOODS, SHOWS, LATER, CHANNELS }

/** One section as the page draws it (already filtered and ordered). */
@Immutable
data class Sec(
    val key: String,
    val kind: SecKind,
    val items: List<MusicItem> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val dial: List<DialItem> = emptyList(),
    val fresh: List<FreshPick> = emptyList(),
    val community: List<CommunityPick> = emptyList(),
    val moods: List<Mood> = emptyList(),
    val shelf: Shelf? = null,
    /** The featured big-card row ("Lanjutkan" with 3 or more items); every other card row uses standard tiles. */
    val bigCards: Boolean = false,
    /** A card row of music videos only: 16:9 cards instead of square tiles. */
    val wide: Boolean = false,
    val seed: MusicItem? = null,
)

/** A stable id of an item for list keys and duplicate checks. */
fun itemId(item: MusicItem): String =
    when (item) {
        is Track -> "t:" + item.videoId
        is Album -> "a:" + item.browseId
        is Artist -> "r:" + item.browseId
        is Playlist -> "p:" + item.playlistId.removePrefix("VL")
    }

/** Runs [block]; failures become null (cancellation still cancels). */
internal suspend inline fun <T> attempt(block: () -> T): T? =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("Auvalys", "home: ${e.javaClass.simpleName}: ${e.message}")
        null
    }

/** Runs [block] and keeps its failure. */
internal suspend inline fun <T> attemptResult(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
