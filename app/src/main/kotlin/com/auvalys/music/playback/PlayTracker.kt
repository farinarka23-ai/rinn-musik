package com.auvalys.music.playback

import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.PlayEventEntity
import com.auvalys.music.feature.playback.PlaybackPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** A listen counts as a play from 30 seconds on (the default of the removed "Durasi riwayat" setting). */
private const val MIN_PLAY_MS = 30_000L

/**
 * Counts how long each song really played and writes it to the database (FEATURES 11.2): when the player is done with
 * a queue item and it played at least 30 s, one play event is stored (history, stats, streak and recap read these)
 * and the time is added to the song's total. Nothing is stored while "Pause listen
 * history" is on. There is no percentage rule.
 */
class PlayTracker(private val player: Player, private val graph: AppGraph, private val scope: CoroutineScope) {
    private var item: MediaItem? = null
    private var startedAt = 0L
    private var playedMs = 0L
    private var runningSince = -1L

    private val listener =
        object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                flush()
                begin(mediaItem)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    if (runningSince < 0) runningSince = SystemClock.elapsedRealtime()
                } else {
                    pause()
                }
            }
        }

    init {
        player.addListener(listener)
        begin(player.currentMediaItem)
    }

    /** How long the current song has really played so far. */
    fun playedMs(): Long = playedMs + if (runningSince >= 0) SystemClock.elapsedRealtime() - runningSince else 0L

    private fun begin(mediaItem: MediaItem?) {
        item = mediaItem
        startedAt = System.currentTimeMillis()
        playedMs = 0L
        runningSince = if (player.isPlaying) SystemClock.elapsedRealtime() else -1L
        mediaItem?.let(::remember)
    }

    private fun pause() {
        if (runningSince >= 0) {
            playedMs += SystemClock.elapsedRealtime() - runningSince
            runningSince = -1L
        }
    }

    /** Writes the current listen (if long enough) and starts counting from zero. */
    fun flush() {
        pause()
        val done = item ?: return
        val ms = playedMs
        val at = startedAt
        playedMs = 0L
        if (player.isPlaying) runningSince = SystemClock.elapsedRealtime()
        if (ms < MIN_PLAY_MS || graph.prefs.now(PlaybackPrefs.PauseListenHistory)) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                graph.db.history().insert(PlayEventEntity(songId = done.mediaId, startedAt = at, playedMs = ms))
                graph.db.songs().addPlay(done.mediaId, ms, at)
            }
        }
    }

    /** Keeps the song's details in the database so history and statistics can show it. */
    private fun remember(mediaItem: MediaItem) {
        val fresh = mediaItem.toSongEntity()
        scope.launch(Dispatchers.IO) {
            runCatching {
                val dao = graph.db.songs()
                val old = dao.get(mediaItem.mediaId)
                dao.upsert(
                    old?.copy(
                        title = fresh.title.ifEmpty { old.title },
                        artistNames = fresh.artistNames.ifEmpty { old.artistNames },
                        artistIds = fresh.artistIds.ifEmpty { old.artistIds },
                        albumId = fresh.albumId ?: old.albumId,
                        albumTitle = fresh.albumTitle ?: old.albumTitle,
                        durationSec = fresh.durationSec ?: old.durationSec,
                        thumbnailUrl = fresh.thumbnailUrl ?: old.thumbnailUrl,
                    ) ?: fresh,
                )
            }
        }
    }
}
