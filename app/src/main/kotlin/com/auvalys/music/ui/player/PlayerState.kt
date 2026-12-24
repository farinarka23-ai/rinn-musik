package com.auvalys.music.ui.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.Account
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.engine.model.AlbumRef
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.Thumbnail
import com.auvalys.engine.model.Track
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow

/** Extras the playback code puts on media items (kept in sync with playback/MediaItems.kt). */
internal object ItemExtras {
    const val DURATION = "duration_sec"
    const val ARTIST_ID = "artist_id"
    const val ALBUM_ID = "album_id"
}

/** Phone files use ids starting with "local:"; YouTube-only actions are hidden for them. */
internal val MediaItem.isLocal: Boolean get() = mediaId.startsWith("local:")

internal val MediaItem.titleText: String get() = mediaMetadata.title?.toString().orEmpty()

internal val MediaItem.artistText: String get() = mediaMetadata.artist?.toString().orEmpty()

internal fun MediaItem.watchLink(): String = "https://music.youtube.com/watch?v=$mediaId"

/** The media item as an engine track (for item menus and sharing). */
internal fun MediaItem.toTrack(): Track {
    val m = mediaMetadata
    val artistId = m.extras?.getString(ItemExtras.ARTIST_ID)
    val names = m.artist?.toString().orEmpty().split(", ").filter { it.isNotBlank() }
    val artists = names.mapIndexed { i, n -> ArtistRef(n, if (i == 0) artistId else null) }
    val album = m.albumTitle?.toString()?.let { AlbumRef(it, m.extras?.getString(ItemExtras.ALBUM_ID)) }
    return Track(
        videoId = mediaId,
        title = m.title?.toString().orEmpty(),
        artists = artists,
        album = album,
        durationSec = m.extras?.getInt(ItemExtras.DURATION)?.takeIf { it > 0 },
        thumbnails = listOfNotNull(m.artworkUri?.toString()?.let { Thumbnail(it, 720, 720) }),
    )
}

/** Position of the current song, refreshed every 100 ms while playing. Read `.value` in draw code or small texts only. */
@Composable
internal fun rememberPositionState(player: PlayerConnection, periodMs: Long = 100L, paused: State<Boolean>? = null): State<Long> {
    val pos = remember { mutableLongStateOf(player.positionMs()) }
    LaunchedEffect(player.current?.mediaId, player.isPlaying, player.controller, paused) {
        pos.longValue = player.positionMs()
        while (player.isPlaying) {
            delay(periodMs)
            // [paused] (the hidden full player): no ticks until it shows again, then at once
            if (paused != null && paused.value) snapshotFlow { paused.value }.first { !it }
            pos.longValue = player.positionMs()
        }
    }
    return pos
}

/** The player's current error (null while it plays fine), followed live. */
@Composable
internal fun rememberPlayerError(player: PlayerConnection): PlaybackException? {
    val controller = player.controller
    var error by remember(controller) { mutableStateOf(controller?.playerError) }
    DisposableEffect(controller) {
        val l =
            object : Player.Listener {
                override fun onPlayerErrorChanged(e: PlaybackException?) {
                    error = e
                }
            }
        controller?.addListener(l)
        onDispose { controller?.removeListener(l) }
    }
    return error
}

/** True when the queue ended (the play button shows Replay). */
internal fun PlayerConnection.endedNow(): Boolean = playbackState == Player.STATE_ENDED

internal fun PlayerConnection.hasNextNow(): Boolean = hasNext

internal fun PlayerConnection.hasPreviousNow(): Boolean = hasPrevious

/** Swipe on the mini player: the neighbour queue item, never a restart. */
internal fun PlayerConnection.toNextItem() {
    controller?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() }
}

internal fun PlayerConnection.toPreviousItem() {
    controller?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() }
}

/** Big play button: Replay restarts from the first song of the queue. */
internal fun PlayerConnection.playPauseOrReplay() {
    val c = controller ?: return
    if (c.playbackState == Player.STATE_ENDED) {
        val first = c.currentTimeline.takeIf { !it.isEmpty }?.getFirstWindowIndex(c.shuffleModeEnabled) ?: 0
        c.seekTo(first, 0L)
        c.play()
    } else {
        toggle()
    }
}

internal fun copyText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    runCatching { cm.setPrimaryClip(ClipData.newPlainText(label, text)) }
}

/** Like state of a song: read live from the database; [toggleLike] stores it and mirrors it to YouTube when signed in. */
@Composable
internal fun rememberLiked(graph: AppGraph, item: MediaItem?): Boolean {
    val id = item?.mediaId
    val flow = remember(id) { if (id == null) flowOf(null) else graph.db.songs().observe(id) }
    val song by flow.collectAsState(initial = null)
    return song?.likedAt != null
}

internal fun toggleLike(graph: AppGraph, item: MediaItem, liked: Boolean) {
    val id = item.mediaId
    graph.scope.launch {
        runCatching {
            val dao = graph.db.songs()
            val now = if (liked) System.currentTimeMillis() else null
            val existing = dao.get(id)
            if (existing == null) {
                val m = item.mediaMetadata
                dao.upsert(
                    SongEntity(
                        id = id,
                        title = m.title?.toString().orEmpty(),
                        artistNames = m.artist?.toString().orEmpty(),
                        artistIds = m.extras?.getString(ItemExtras.ARTIST_ID).orEmpty(),
                        albumId = m.extras?.getString(ItemExtras.ALBUM_ID),
                        albumTitle = m.albumTitle?.toString(),
                        durationSec = m.extras?.getInt(ItemExtras.DURATION)?.takeIf { it > 0 },
                        thumbnailUrl = m.artworkUri?.toString(),
                        likedAt = now,
                    ),
                )
            } else {
                dao.setLiked(id, now)
            }
            if (!item.isLocal) Account.active?.setLiked(id, liked)
        }
    }
}
