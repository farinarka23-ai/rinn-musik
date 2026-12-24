package com.auvalys.music.playback

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.downloads.SongCache
import com.auvalys.music.feature.playback.PlaybackPrefs
import com.auvalys.engine.model.Unplayable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.PrintWriter
import java.io.StringWriter
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.random.Random

/** The retry schedule of each error kind (FEATURES 14.14), as pure rules. */
internal object RecoveryRules {
    class Step(val delayMs: Long, val freshStream: Boolean, val clearCache: Boolean = false, val excludeClient: Boolean = false, val software: Boolean = false)

    /** The step for try number [attempt] (0-based), or null when the kind gives up. */
    fun step(kind: ErrorKind, attempt: Int, jitter: Double = 1.0): Step? =
        when (kind) {
            ErrorKind.NO_NETWORK -> {
                val d = longArrayOf(3_000, 6_000, 12_000, 24_000).getOrElse(attempt) { 30_000 }
                if (attempt >= 10) null else Step(d, freshStream = false)
            }
            ErrorKind.CONNECTION -> {
                val d = longArrayOf(1_000, 3_000, 8_000, 20_000, 45_000).getOrElse(attempt) { 90_000 }
                Step((d * jitter).toLong(), freshStream = attempt >= 1)
            }
            ErrorKind.SLOW_NETWORK -> {
                val d = longArrayOf(1_500, 4_000, 8_000, 15_000)
                if (attempt >= d.size) null else Step(d[attempt], freshStream = attempt >= 2)
            }
            ErrorKind.STREAM_REFUSED -> {
                val d = longArrayOf(800, 2_000, 4_000)
                if (attempt >= d.size) null else Step(d[attempt], freshStream = true, clearCache = attempt >= 1, excludeClient = true)
            }
            ErrorKind.CACHE_MISMATCH, ErrorKind.UNKNOWN -> {
                val d = longArrayOf(600, 2_000)
                if (attempt >= d.size) null else Step(d[attempt], freshStream = true, clearCache = true)
            }
            ErrorKind.DECODER -> if (attempt >= 1) null else Step(500, freshStream = false, software = true)
            ErrorKind.AUDIO_OUTPUT -> {
                val d = longArrayOf(1_500, 3_000)
                if (attempt >= d.size) null else Step(d[attempt], freshStream = false)
            }
            ErrorKind.UNAVAILABLE, ErrorKind.AGE_RESTRICTED, ErrorKind.PHONE_FILE -> null
        }

    /** Classifies an error from its whole cause chain. */
    @OptIn(UnstableApi::class)
    fun classify(e: PlaybackException, item: MediaItem?, online: Boolean): ErrorKind {
        val chain = generateSequence(e as Throwable) { it.cause }.take(16).toList()
        if (item?.isLocal == true || chain.any { it is PhoneFileException }) return ErrorKind.PHONE_FILE
        chain.firstNotNullOfOrNull { it as? NoStreamException }?.let { return if (it.ageRestricted) ErrorKind.AGE_RESTRICTED else ErrorKind.UNAVAILABLE }
        if (chain.any { it is Unplayable }) return ErrorKind.UNAVAILABLE
        if (chain.any { it is SlowStreamException }) return ErrorKind.SLOW_NETWORK
        if (!online) return ErrorKind.NO_NETWORK
        val code = chain.firstNotNullOfOrNull { (it as? HttpDataSource.InvalidResponseCodeException)?.responseCode }
        if (code != null && code in setOf(401, 403, 404, 410, 416)) return ErrorKind.STREAM_REFUSED
        if (chain.any { it is RangedDataSource.BadRangeException }) return ErrorKind.STREAM_REFUSED
        when (e.errorCode) {
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            -> return ErrorKind.DECODER
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED,
            -> return ErrorKind.AUDIO_OUTPUT
        }
        if (chain.any { it is SocketTimeoutException } || e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT) return ErrorKind.SLOW_NETWORK
        if (chain.any { it is UnknownHostException || it is ConnectException || it is NoRouteToHostException || it is SSLException } ||
            e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
        ) {
            return ErrorKind.CONNECTION
        }
        if (code != null) return ErrorKind.STREAM_REFUSED
        if (e.errorCode in 3001..3004 || e.errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ||
            chain.any { it is androidx.media3.common.ParserException }
        ) {
            return ErrorKind.CACHE_MISMATCH
        }
        return ErrorKind.UNKNOWN
    }
}

/**
 * Keeps playback going (FEATURES 14.14 and 35): retries per error kind, skips failed songs, waits for the network,
 * watches for stalls, songs that end early, and runs of false "song ended" events. Runs on the main thread.
 */
@OptIn(UnstableApi::class)
internal class PlaybackGuard(
    private val context: Context,
    private val graph: AppGraph,
    private val scope: CoroutineScope,
    private val player: () -> ExoPlayer,
    private val queue: QueueController,
) {
    private val prefs = graph.prefs
    private var retryJob: Job? = null
    private var kind: ErrorKind? = null
    private var attempt = 0
    private var errorSongId: String? = null
    private var connectionSince = 0L
    private var failedInRow = 0
    private var lastSkipMessageAt = 0L

    /** Paused after 10 offline tries: resume when a network is back. */
    private var waitingForNetwork = false
    /** Stopped after 5 minutes of connection errors: resume on a validated network unless the user touched playback. */
    private var resumeOnNetwork = false
    private var userTouched = false

    // per-song watch
    private var songId: String? = null
    private var songIndex = C.INDEX_UNSET
    private var playingMs = 0L
    private var heardMs = 0L
    private var userSeeked = false
    private var everPlayed = false
    private var lastPositionMs = 0L
    private var lastDurationMs = 0L
    private var stallMs = 0L
    private var stallStage = 0
    private val endedEarlyTries = HashMap<String, Int>()
    private var shortRuns = 0

    // ---------------------------------------------------------------- errors

    fun onError(e: PlaybackException) {
        val p = player()
        val item = p.currentMediaItem
        val id = item?.mediaId
        val k = RecoveryRules.classify(e, item, NetworkWatch.online)
        publishIssue(e, item, k)
        if (id != errorSongId || k != kind) {
            // a new problem: counting starts over (connection errors keep their 5-minute clock)
            if (id != errorSongId) connectionSince = 0
            attempt = 0
        }
        errorSongId = id
        kind = k
        if (k == ErrorKind.CONNECTION && connectionSince == 0L) connectionSince = SystemClock.elapsedRealtime()
        if (k == ErrorKind.DECODER) PlaybackFlags.preferSoftwareDecoders = true

        if (k == ErrorKind.CONNECTION && SystemClock.elapsedRealtime() - connectionSince > 5 * 60_000) {
            stopWithMessage(R.string.playback_msg_connection_lost)
            resumeOnNetwork = true
            userTouched = false
            return
        }
        val step = RecoveryRules.step(k, attempt, jitter = 0.8 + Random.nextDouble() * 0.4)
        if (step == null) {
            when (k) {
                ErrorKind.NO_NETWORK -> {
                    // never skip while offline: pause and continue when the connection returns
                    waitingForNetwork = true
                    p.playWhenReady = false
                }
                ErrorKind.SLOW_NETWORK -> stopWithMessage(R.string.playback_msg_too_slow)
                ErrorKind.AUDIO_OUTPUT -> stopWithMessage(R.string.playback_msg_audio_output)
                else -> failed(k)
            }
            return
        }
        attempt++
        retryJob?.cancel()
        retryJob =
            scope.launch {
                delay(step.delayMs)
                retryNow(step)
            }
    }

    private fun retryNow(step: RecoveryRules.Step?) {
        val p = player()
        val id = p.currentMediaItem?.mediaId ?: return
        if (step?.freshStream == true) graph.streams.forget(id, excludeClient = step.excludeClient)
        if (step?.clearCache == true) SongCache.removeSong(context, id)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
    }

    private fun failed(k: ErrorKind) {
        val p = player()
        failedInRow++
        if (failedInRow >= 3) {
            failedInRow = 0
            stopWithMessage(R.string.playback_msg_many_failed)
            return
        }
        val alwaysSkip = k == ErrorKind.UNAVAILABLE || k == ErrorKind.AGE_RESTRICTED
        val skip = p.hasNextMediaItem() && (alwaysSkip || prefs.now(PlaybackPrefs.Autoplay) || prefs.now(PlaybackPrefs.AutoSkipOnError))
        if (skip) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastSkipMessageAt > 30_000) {
                lastSkipMessageAt = now
                PlaybackHub.message(context.getString(R.string.playback_msg_skipping))
            }
            attempt = 0
            kind = null
            p.seekToNextMediaItem()
            p.prepare()
            p.playWhenReady = true
        } else {
            PlaybackHub.message(context.getString(R.string.playback_msg_cannot_play_now))
        }
    }

    private fun stopWithMessage(text: Int) {
        retryJob?.cancel()
        val p = player()
        p.playWhenReady = false
        PlaybackHub.message(context.getString(text))
    }

    /** "Retry" in the error view: fresh tries. */
    fun retryByUser() {
        resetCounters()
        val p = player()
        p.currentMediaItem?.mediaId?.let { graph.streams.forget(it) }
        p.prepare()
        p.playWhenReady = true
    }

    /** Play pressed, a song picked, seek, skip: fresh tries; the network auto-resume no longer applies. */
    fun onUserAction() {
        userTouched = true
        resumeOnNetwork = false
        waitingForNetwork = false
        resetCounters()
    }

    private fun resetCounters() {
        retryJob?.cancel()
        attempt = 0
        kind = null
        connectionSince = 0
        failedInRow = 0
    }

    fun onNetwork(state: NetState) {
        if (!state.validated) return
        val p = player()
        val k = kind
        when {
            waitingForNetwork -> {
                waitingForNetwork = false
                resetCounters()
                p.prepare()
                p.playWhenReady = true
            }
            resumeOnNetwork && !userTouched -> {
                resumeOnNetwork = false
                resetCounters()
                p.prepare()
                p.playWhenReady = true
            }
            // a validated network appeared while retrying a network error: try at once
            (k == ErrorKind.CONNECTION || k == ErrorKind.NO_NETWORK) && p.playbackState == Player.STATE_IDLE && retryJob?.isActive == true -> {
                retryJob?.cancel()
                retryNow(RecoveryRules.Step(0, freshStream = k == ErrorKind.CONNECTION))
            }
        }
    }

    private fun publishIssue(e: PlaybackException, item: MediaItem?, k: ErrorKind) {
        val chain = generateSequence(e as Throwable) { it.cause }.take(16).toList()
        val sw = StringWriter()
        runCatching { e.printStackTrace(PrintWriter(sw)) }
        PlaybackHub.issueState.value =
            PlaybackIssue(
                mediaId = item?.mediaId.orEmpty(),
                kind = k,
                code = "${e.errorCodeName} (${e.errorCode})",
                messages = chain.mapNotNull { it.message?.takeIf { m -> m.isNotBlank() } }.distinct(),
                causes = chain.map { it.javaClass.simpleName },
                stackTrace = sw.toString().take(8_000),
                client = item?.mediaId?.let { PlaybackHub.streamInfo(it)?.client },
                offline = !NetworkWatch.online,
            )
    }

    // ---------------------------------------------------------------- song watch

    fun onTransition(item: MediaItem?, reason: Int) {
        val p = player()
        val prevId = songId
        val prevIndex = songIndex
        val prevPos = lastPositionMs
        val prevDur = lastDurationMs
        val prevHeard = heardMs
        val prevSeeked = userSeeked
        val natural = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
        beginSong(item, p.currentMediaItemIndex)
        if (!natural || prevId == null) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK || reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) shortRuns = 0
            return
        }
        if (endedEarly(prevId, prevIndex, prevPos, prevDur)) return
        // run-through guard: 3 songs of 60 s+ that "ended" after less than a quarter was heard
        if (prevDur >= 60_000 && !prevSeeked && prevHeard < prevDur / 4) {
            shortRuns++
            if (shortRuns >= 3) {
                shortRuns = 0
                stopWithMessage(R.string.playback_msg_run_through)
            }
        } else {
            shortRuns = 0
        }
    }

    /** The queue ended: also check the last song for an early end. */
    fun onEnded() {
        val p = player()
        val id = songId ?: return
        endedEarly(id, songIndex, lastPositionMs, lastDurationMs, atEnd = true)
    }

    /**
     * A song of at least 30 s that ended more than 15 s and more than 8 % before its length resumes where it stopped
     * with a fresh stream (cache dropped), at most twice per song.
     */
    private fun endedEarly(id: String, index: Int, posMs: Long, durMs: Long, atEnd: Boolean = false): Boolean {
        if (durMs < 30_000 || id.startsWith(LOCAL_PREFIX)) return false
        val missing = durMs - posMs
        if (missing <= 15_000 || missing <= durMs * 0.08) return false
        val tries = endedEarlyTries[id] ?: 0
        if (tries >= 2) return false
        val p = player()
        if (index !in 0 until p.mediaItemCount || p.getMediaItemAt(index).mediaId != id) return false
        endedEarlyTries[id] = tries + 1
        graph.streams.forget(id)
        SongCache.removeSong(context, id)
        p.seekTo(index, posMs)
        if (atEnd) p.prepare()
        p.playWhenReady = true
        return true
    }

    private fun beginSong(item: MediaItem?, index: Int) {
        if (item?.mediaId != songId) {
            PlaybackHub.issueState.value = null
            if (item?.mediaId != errorSongId) {
                attempt = 0
                kind = null
            }
        }
        songId = item?.mediaId
        songIndex = index
        playingMs = 0
        heardMs = 0
        userSeeked = false
        everPlayed = false
        lastPositionMs = 0
        lastDurationMs = item?.durationSec?.let { it * 1000L } ?: 0L
        stallMs = 0
        stallStage = 0
        if (endedEarlyTries.size > 64) endedEarlyTries.clear()
    }

    fun onUserSeek() {
        userSeeked = true
    }

    /** Every second while the service runs. */
    fun tick() {
        val p = player()
        val item = p.currentMediaItem ?: return
        if (item.mediaId != songId) beginSong(item, p.currentMediaItemIndex)
        songIndex = p.currentMediaItemIndex
        val pos = p.currentPosition
        if (pos > 0) lastPositionMs = pos
        val d = p.duration
        if (d > 0 && d != C.TIME_UNSET) lastDurationMs = maxOf(d, item.durationSec?.let { it * 1000L } ?: 0L)

        if (p.isPlaying) {
            playingMs += 1000
            heardMs += 1000
            everPlayed = true
            if (playingMs >= 3_000) {
                stallMs = 0
                stallStage = 0
            }
            // a song that really plays 5 s resets its counters
            if (playingMs >= 5_000 && (attempt > 0 || failedInRow > 0)) resetCounters()
            if (playingMs >= 2_000) PlaybackHub.issueState.value = null
            return
        }
        playingMs = 0
        if (!p.playWhenReady || p.playbackState != Player.STATE_BUFFERING) {
            stallMs = 0
            return
        }
        // stall watchdog: not while offline, waiting for an address, or for phone files
        if (!NetworkWatch.online || graph.streams.isResolving(item.mediaId) || item.isLocal) return
        stallMs += 1000
        val nearStart = pos < 5_000 && !everPlayed
        val thresholds = if (nearStart) longArrayOf(12_000, 20_000, 30_000) else longArrayOf(20_000, 30_000, 45_000)
        if (stallStage < thresholds.size && stallMs >= thresholds[stallStage]) {
            stallStage++
            reloadFresh(item.mediaId)
        } else if (stallStage >= thresholds.size && stallMs >= thresholds.last() + 15_000) {
            stallMs = 0
            stallStage = 0
            if (!everPlayed && pos < 5_000) failed(ErrorKind.SLOW_NETWORK) else stopWithMessage(R.string.playback_msg_too_slow)
        }
    }

    /** Fresh address and a new prepare at the current position (a stalled read is really dropped). */
    fun reloadFresh(id: String) {
        val p = player()
        graph.streams.forget(id)
        val idx = p.currentMediaItemIndex
        val pos = p.currentPosition
        val play = p.playWhenReady
        p.stop()
        p.seekTo(idx, pos)
        p.prepare()
        p.playWhenReady = play
    }
}
