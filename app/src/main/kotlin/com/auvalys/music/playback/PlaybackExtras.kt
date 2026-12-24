package com.auvalys.music.playback

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.auvalys.music.core.settings.Prefs
import com.auvalys.music.feature.playback.PlaybackPrefs
import com.auvalys.music.feature.playback.sleep.SleepSchedule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDateTime

/**
 * The sleep timer (FEATURES 14.7): countdown with optional fade over the last minute, end-of-song mode, and the
 * automatic timer that starts when playback goes from paused to playing inside the schedule's window.
 */
@OptIn(UnstableApi::class)
internal class SleepController(
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val player: () -> ExoPlayer,
    private val mixer: VolumeMixer,
) {
    private var ticker: Job? = null

    val endOfSong: Boolean get() = PlaybackHub.sleepState.value is SleepState.EndOfSong

    fun start(minutes: Int) {
        val m = minutes.coerceIn(1, 24 * 60)
        PlaybackHub.sleepState.value =
            SleepState.Countdown(SystemClock.elapsedRealtime() + m * 60_000L, prefs.now(PlaybackPrefs.SleepFade), prefs.now(PlaybackPrefs.SleepStopAtEnd))
        runTicker()
    }

    /** "End of song": starts at once, ignores fade-out. */
    fun startEndOfSong(fade: Boolean = false) {
        PlaybackHub.sleepState.value = SleepState.EndOfSong
        fadeAtEnd = fade
        player().pauseAtEndOfMediaItems = true
        runTicker()
    }

    private var fadeAtEnd = false

    fun cancel() {
        ticker?.cancel()
        PlaybackHub.sleepState.value = SleepState.Off
        fadeAtEnd = false
        mixer.sleepFade = 1f
        runCatching { player().pauseAtEndOfMediaItems = false }
    }

    private fun runTicker() {
        ticker?.cancel()
        ticker =
            scope.launch {
                while (isActive) {
                    check()
                    delay(1_000)
                }
            }
    }

    private fun check() {
        val p = player()
        when (val s = PlaybackHub.sleepState.value) {
            is SleepState.Countdown -> {
                val left = s.endsAtElapsedMs - SystemClock.elapsedRealtime()
                if (s.fade) mixer.sleepFade = (left / 60_000f).coerceIn(0f, 1f)
                if (left <= 0) {
                    if (s.stopAtEndOfSong) {
                        // continue until the end of the current song, fading over its last minute when asked
                        startEndOfSong(fade = s.fade)
                        mixer.sleepFade = 1f
                    } else {
                        p.playWhenReady = false
                        finish()
                    }
                }
            }
            SleepState.EndOfSong -> {
                if (fadeAtEnd) {
                    val d = p.duration
                    if (d != C.TIME_UNSET && d > 0) mixer.sleepFade = ((d - p.currentPosition) / 60_000f).coerceIn(0f, 1f)
                }
            }
            SleepState.Off -> ticker?.cancel()
        }
    }

    private fun finish() {
        ticker?.cancel()
        PlaybackHub.sleepState.value = SleepState.Off
        fadeAtEnd = false
        mixer.sleepFade = 1f
        runCatching { player().pauseAtEndOfMediaItems = false }
    }

    /** Any song change pauses in end-of-song mode (also a manual skip or a repeat-one loop). */
    fun onTransition() {
        if (!endOfSong) return
        player().playWhenReady = false
        finish()
    }

    /** Paused at the end of the song (pause at end of media items) or the queue ended. */
    fun onPausedAtEnd() {
        if (endOfSong) finish()
    }

    /** Playback went from paused to playing: the automatic sleep timer may start. */
    fun onStartedPlaying() {
        if (PlaybackHub.sleepState.value != SleepState.Off) return
        if (!prefs.now(PlaybackPrefs.SleepAuto)) return
        val schedule = SleepSchedule.parse(prefs.now(PlaybackPrefs.SleepSchedule))
        if (!schedule.isActive(LocalDateTime.now())) return
        start(prefs.now(PlaybackPrefs.SleepDefaultMinutes))
    }
}

/** Podcast episodes: positions saved while playing, on pause, on song change and at shutdown; restored later. */
internal class EpisodePositions(context: Context) {
    private val sp = context.getSharedPreferences("episode_positions", Context.MODE_PRIVATE)

    fun save(item: MediaItem?, positionMs: Long, playedMs: Long) {
        if (item == null || !item.isEpisode || playedMs < 3_000) return
        sp.edit().putLong(item.mediaId, positionMs).apply()
        if (sp.all.size > 300) sp.edit().remove(sp.all.keys.first()).apply()
    }

    fun restoreInto(p: Player) {
        val item = p.currentMediaItem ?: return
        if (!item.isEpisode) return
        val pos = sp.getLong(item.mediaId, 0)
        val d = item.durationSec?.let { it * 1000L } ?: Long.MAX_VALUE
        if (pos > 3_000 && pos < d - 10_000 && p.currentPosition < 2_000) p.seekTo(pos)
    }
}
