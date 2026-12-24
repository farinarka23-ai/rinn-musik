package com.auvalys.music.ui.player

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.media3.common.MediaItem
import com.auvalys.music.feature.playback.PlaybackDialogs
import com.auvalys.music.playback.PlaybackIssue
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.engine.model.Track

/*
 * Every call the player UI makes into playback behaviour (engineer `sound`'s PlayerConnection API) in one place, so the
 * player screens never touch the controller's queue directly.
 */

/** A song tapped in a list: that list becomes the queue from the tapped song. */
internal fun PlayerConnection.uiPlayFrom(tracks: List<Track>, start: Int) {
    if (tracks.isEmpty()) return
    playFrom(tracks, start.coerceIn(0, tracks.lastIndex))
}

/** Queue indices in play order (the shuffled order while shuffle is on). */
internal fun PlayerConnection.uiPlayOrder(): List<Int> = playOrder

/** Moves a song within the play order (positions in [uiPlayOrder], not queue indices). */
internal fun PlayerConnection.uiMovePlayOrder(fromPosition: Int, toPosition: Int) {
    if (fromPosition != toPosition) movePlayOrder(fromPosition, toPosition)
}

/** Swipe right / "Play next": the song moves right after the playing one. Returns an undo, or null. */
internal fun PlayerConnection.uiPlayNextFromQueue(index: Int): (() -> Unit)? {
    val order = playOrder
    val from = order.indexOf(index)
    val cur = order.indexOf(this.index)
    playNextFromQueue(index)
    if (from < 0 || cur < 0) return null
    // undo: back to where it was; it now sits right after the playing song (which moved up one if it came from before)
    val now = if (from < cur) cur else cur + 1
    return { if (from != now) movePlayOrder(now, from) }
}

/** Removes a queue entry (never the playing one). Returns an undo, or null. */
internal fun PlayerConnection.uiRemove(index: Int, @Suppress("UNUSED_PARAMETER") item: MediaItem): (() -> Unit)? {
    if (index == this.index) return null
    removeAt(index)
    return { undoRemove() }
}

/**
 * Removes the playing song (7C.8: a left swipe removes any row): playback moves to the next song first (the previous one
 * at the end of the queue), then the old entry is removed. Returns an undo, or null when it is the only song.
 */
internal fun PlayerConnection.uiRemovePlaying(): (() -> Unit)? {
    val i = this.index
    val c = controller ?: return null
    when {
        c.hasNextMediaItem() -> c.seekToNextMediaItem()
        c.hasPreviousMediaItem() -> c.seekToPreviousMediaItem()
        else -> return null
    }
    removeAt(i)
    return { undoRemove() }
}

/** Removes every song before the playing one in play order; [done] gets the count. */
internal fun PlayerConnection.uiRemovePlayed(done: (Int) -> Unit) = removePlayed(done)

/** Keeps only the playing song. */
internal fun PlayerConnection.uiClearQueue() = clearQueue()

/** Mini player dismissed: stops playback, empties the queue and the similar-content suggestions. */
internal fun PlayerConnection.uiDismiss() = dismiss()

/** Keeps [item] playing (when it is the current song) and replaces what follows with its radio. */
internal fun PlayerConnection.uiStartRadio(item: MediaItem) = startRadio(item)

/** The app's own player volume 0..1. */
internal fun PlayerConnection.uiAppVolume(): Float = appVolume.value

internal fun PlayerConnection.uiSetAppVolume(v: Float) = setAppVolume(v)

/** The phone's music volume (the full player's volume row); between system steps the service trims its output. */
internal fun PlayerConnection.uiSetSystemVolume(@Suppress("UNUSED_PARAMETER") context: Context, fraction: Float) = setSystemVolume(fraction)

/** What the error view shows. */
internal class UiIssue(val offline: Boolean, val headline: String, val message: String, val detail: String, val report: String)

/** The current playback problem as the error view shows it, or null while the song plays fine. */
@Composable
internal fun rememberIssue(player: PlayerConnection): UiIssue? {
    val issue: PlaybackIssue? by player.issue.collectAsState()
    val now = issue ?: return null
    // an issue of another song (the queue moved on) is not shown over this cover
    if (player.current?.mediaId != null && now.mediaId != player.current?.mediaId) return null
    return remember(now) {
        UiIssue(
            offline = now.offline,
            headline = player.issueHeadline(now),
            message = player.issueMessage(now),
            detail = now.code + if (now.causes.isNotEmpty()) "\n" + now.causes.joinToString(" < ") else "",
            report = player.errorReport(now),
        )
    }
}

internal fun PlayerConnection.uiRetry() = retry()

internal fun PlayerConnection.uiSkipFailed() = skipFailed()

/** The dialogs the player's buttons open (sleep timer, tempo, sound style). */
@Composable
internal fun PlaybackDialogsHost(player: PlayerConnection) {
    PlaybackDialogs.Host(player)
}
