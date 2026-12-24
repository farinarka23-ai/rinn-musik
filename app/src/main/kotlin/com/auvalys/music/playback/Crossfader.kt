package com.auvalys.music.playback

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.auvalys.music.core.settings.Prefs
import com.auvalys.music.feature.playback.PlaybackPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Crossfade (FEATURES 14.12) with a second "tail" player: shortly before the fade the tail player is prepared with the
 * current song at the fade point (it reads from the cache); at song length minus the fade length the tail takes over
 * the end of the song while the main player moves on to the next song (or the same one with repeat-one) and rises
 * as 1-(1-p)^2 while the tail falls as (1-p)^2, over fade length / speed. The queue, the session and the notification
 * stay with the main player. The fade waits while paused; any user seek or skip ends it at once.
 *
 * Skipped when the song is shorter than the fade, when there is no next song (unless repeat-one), when an end-of-song
 * sleep timer is set, and with "Disable for gapless albums" when the next song has the same album title.
 */
@OptIn(UnstableApi::class)
internal class Crossfader(
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val main: () -> ExoPlayer,
    private val newTail: () -> ExoPlayer,
    private val mixer: VolumeMixer,
    private val blocked: () -> Boolean,
) {
    private enum class Phase { IDLE, ARMED, HANDOVER, FADING }

    private var phase = Phase.IDLE
    private var tail: ExoPlayer? = null
    private var job: Job? = null
    private var fadeMs = 5_000L
    private var progressMs = 0L
    private var lastTick = 0L
    private var armedFor: String? = null

    /** Gain of the main player during a fade (the new song rising). */
    var mainGain = 1f
        private set
    private var tailGain = 0f

    fun start() {
        job?.cancel()
        job =
            scope.launch {
                // the clock runs only while crossfade is switched on (it used to wake up four times a second for nothing)
                prefs.flow(PlaybackPrefs.Crossfade).collectLatest { on ->
                    if (!on) {
                        if (phase != Phase.IDLE) this@Crossfader.cancel()
                        return@collectLatest
                    }
                    while (isActive) {
                        delay(if (phase == Phase.IDLE) 250 else 50)
                        runCatching { step() }.onFailure { this@Crossfader.cancel() }
                    }
                }
            }
    }

    fun stop() {
        job?.cancel()
        cancel()
        tail?.release()
        tail = null
    }

    private fun step() {
        val m = main()
        if (!prefs.now(PlaybackPrefs.Crossfade)) {
            if (phase != Phase.IDLE) cancel()
            return
        }
        when (phase) {
            Phase.IDLE -> maybeArm(m)
            Phase.ARMED -> maybeBegin(m)
            Phase.HANDOVER -> {}
            Phase.FADING -> advance(m)
        }
    }

    private fun fadeLength(): Long = (prefs.now(PlaybackPrefs.CrossfadeSeconds).toInt().coerceIn(1, 15) * 1000L)

    private fun eligible(m: ExoPlayer): Boolean {
        if (!m.isPlaying || blocked()) return false
        val d = m.duration
        if (d == C.TIME_UNSET || d <= 0) return false
        fadeMs = fadeLength()
        if (d < fadeMs + 2_000) return false
        val cur = m.currentMediaItem ?: return false
        if (m.repeatMode == Player.REPEAT_MODE_ONE) return true
        if (!m.hasNextMediaItem()) return false
        val next = m.getMediaItemAt(m.nextMediaItemIndex)
        if (prefs.now(PlaybackPrefs.CrossfadeSkipGapless)) {
            val a = cur.mediaMetadata.albumTitle?.toString()
            if (!a.isNullOrBlank() && a == next.mediaMetadata.albumTitle?.toString()) return false
        }
        return true
    }

    private fun maybeArm(m: ExoPlayer) {
        if (!eligible(m)) return
        val speed = m.playbackParameters.speed.coerceAtLeast(0.25f)
        val left = m.duration - m.currentPosition
        // prepare the tail about 6 s (of playing time) before the fade
        if (left > fadeMs + (6_000 * speed).toLong()) return
        if (left <= fadeMs) return
        val item = m.currentMediaItem ?: return
        val t = tail ?: newTail().also { tail = it }
        t.setMediaItem(item, m.duration - fadeMs)
        t.playbackParameters = m.playbackParameters
        t.volume = 0f
        t.playWhenReady = false
        t.prepare()
        armedFor = item.mediaId
        phase = Phase.ARMED
    }

    private fun maybeBegin(m: ExoPlayer) {
        val t = tail ?: return cancel()
        if (m.currentMediaItem?.mediaId != armedFor || !m.isPlaying && m.playbackState != Player.STATE_READY) return cancel()
        if (!eligible(m)) return cancel()
        val left = m.duration - m.currentPosition
        if (left > fadeMs) return
        if (t.playbackState != Player.STATE_READY) {
            // the tail is not ready: no fade this time, the song ends gaplessly
            return cancel()
        }
        // the tail continues the song from where the main player is
        phase = Phase.HANDOVER
        t.seekTo(m.currentPosition + 60)
        t.volume = 0f
        t.playWhenReady = true
        scope.launch {
            // wait until the tail really plays, then swap over in 40 ms
            val until = SystemClock.elapsedRealtime() + 1_500
            while (!t.isPlaying && SystemClock.elapsedRealtime() < until) delay(10)
            if (phase != Phase.HANDOVER) return@launch
            if (!t.isPlaying) return@launch cancel()
            for (i in 1..4) {
                val x = i / 4f
                tailGain = x
                mainGain = 1f - x
                applyGains()
                delay(10)
            }
            val mm = main()
            mainGain = 0f
            applyGains()
            if (mm.repeatMode == Player.REPEAT_MODE_ONE) mm.seekTo(mm.currentMediaItemIndex, 0) else mm.seekToNextMediaItem()
            progressMs = 0
            lastTick = SystemClock.elapsedRealtime()
            phase = Phase.FADING
            PlaybackHub.crossfadingState.value = true
        }
    }

    private fun advance(m: ExoPlayer) {
        val t = tail ?: return cancel()
        val now = SystemClock.elapsedRealtime()
        val playing = m.playWhenReady
        if (!playing) {
            // the fade waits while paused
            if (t.playWhenReady) t.playWhenReady = false
            lastTick = now
            return
        }
        if (!t.playWhenReady) t.playWhenReady = true
        progressMs += now - lastTick
        lastTick = now
        val speed = m.playbackParameters.speed.coerceAtLeast(0.25f)
        val p = (progressMs / (fadeMs / speed)).coerceIn(0f, 1f)
        mainGain = 1f - (1f - p) * (1f - p)
        tailGain = (1f - p) * (1f - p)
        applyGains()
        if (p >= 1f || t.playbackState == Player.STATE_ENDED) finish()
    }

    private fun finish() {
        phase = Phase.IDLE
        tail?.let {
            it.stop()
            it.clearMediaItems()
        }
        mainGain = 1f
        tailGain = 0f
        applyGains()
        armedFor = null
        PlaybackHub.crossfadingState.value = false
    }

    /** Ends any fade at once (user seek, skip, new queue, setting off). */
    fun cancel() {
        if (phase == Phase.IDLE && mainGain == 1f) return
        finish()
    }

    /** Applies the mixer's volume (with the fade gains) to both players. */
    fun applyGains() {
        val base = mixer.base
        runCatching { main().volume = base * mainGain }
        tail?.let { runCatching { it.volume = base * tailGain } }
    }

    val active: Boolean get() = phase == Phase.FADING || phase == Phase.HANDOVER
}
