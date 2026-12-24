package com.auvalys.music.playback

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.auvalys.music.BuildConfig
import com.auvalys.music.R
import com.auvalys.music.feature.playback.PlaybackPrefs
import com.auvalys.music.feature.sound.SoundPrefs
import com.auvalys.music.feature.sound.SoundStyle
import com.auvalys.music.graph
import com.auvalys.engine.model.Track
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The UI's side of playback: Compose state mirrored from the service, plus every command the screens need. All
 * commands go through the media controller, so they arrive in order; a command sent while the player is still
 * starting waits for it (up to 8 s for menu actions, 4 s for play/pause) and then says so instead of being dropped.
 */
class PlayerConnection(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val future: ListenableFuture<MediaController> =
        MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()

    var controller: MediaController? by mutableStateOf(null)
        private set
    var current: MediaItem? by mutableStateOf(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var isBuffering by mutableStateOf(false)
        private set
    var playWhenReady by mutableStateOf(false)
        private set
    var playbackState by mutableIntStateOf(Player.STATE_IDLE)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var queue: List<MediaItem> by mutableStateOf(emptyList())
        private set
    var index by mutableIntStateOf(0)
        private set
    var shuffle by mutableStateOf(false)
        private set
    var repeatMode by mutableIntStateOf(Player.REPEAT_MODE_OFF)
        private set

    /** Indices of [queue] in play order (shuffled when shuffle is on): what the queue list shows. */
    var playOrder: List<Int> by mutableStateOf(emptyList())
        private set

    /** Title of the queue ("playing from"), e.g. the playlist or radio name. */
    var queueTitle: String? by mutableStateOf(null)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var pitch by mutableFloatStateOf(1f)
        private set
    var hasNext by mutableStateOf(false)
        private set
    var hasPrevious by mutableStateOf(false)
        private set

    /** Sleep timer state (countdown end time or end-of-song). */
    val sleep: StateFlow<SleepState> get() = PlaybackHub.sleep

    /** The current song's playback problem, for the error view; null while it plays fine. */
    val issue: StateFlow<PlaybackIssue?> get() = PlaybackHub.issue

    /** Short messages to show (snackbar). */
    val messages: SharedFlow<String> get() = PlaybackHub.messages

    /** "Similar content" rows under the queue. */
    val suggestions: StateFlow<List<MediaItem>> get() = PlaybackHub.suggestions

    /** The app's own player volume 0..1 (player menu). */
    val appVolume: StateFlow<Float> get() = PlaybackHub.appVolume

    /** The system music volume as the full player's volume row shows it. */
    val systemVolume: StateFlow<SystemVolumeState> get() = PlaybackHub.systemVolume

    val crossfading: StateFlow<Boolean> get() = PlaybackHub.crossfading

    /** What the player knows about [mediaId]'s stream (Details sheet); changes are signalled by [streamInfoVersion]. */
    fun streamInfo(mediaId: String): StreamInfo? = PlaybackHub.streamInfo(mediaId)

    val streamInfoVersion: StateFlow<Long> get() = PlaybackHub.streamInfoVersion

    /** The real quality of the playing song (the full player's label); null while not known. */
    val nowQuality: StateFlow<NowQuality?> get() = PlaybackHub.nowQuality

    init {
        future.addListener(
            {
                val c = runCatching { future.get() }.getOrNull() ?: return@addListener
                controller = c
                c.addListener(listener)
                refresh(c)
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    private val listener =
        object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                refresh(player)
            }
        }

    private fun refresh(p: Player) {
        current = p.currentMediaItem
        isPlaying = p.isPlaying
        playbackState = p.playbackState
        playWhenReady = p.playWhenReady
        isBuffering = p.playbackState == Player.STATE_BUFFERING
        durationMs = p.duration.takeIf { it > 0 } ?: ((p.currentMediaItem?.mediaMetadata?.extras?.getInt(EXTRA_DURATION) ?: 0) * 1000L)
        index = p.currentMediaItemIndex
        shuffle = p.shuffleModeEnabled
        repeatMode = p.repeatMode
        speed = p.playbackParameters.speed
        pitch = p.playbackParameters.pitch
        hasNext = p.hasNextMediaItem()
        hasPrevious = p.hasPreviousMediaItem()
        queueTitle = p.playlistMetadata.title?.toString()
        val timeline: Timeline = p.currentTimeline
        if (queue.size != p.mediaItemCount || queue.indices.any { queue[it].mediaId != p.getMediaItemAt(it).mediaId }) {
            queue = List(p.mediaItemCount) { p.getMediaItemAt(it) }
        }
        if (timeline.isEmpty) queue = emptyList()
        playOrder = orderOf(timeline, p.shuffleModeEnabled)
    }

    private fun orderOf(t: Timeline, shuffled: Boolean): List<Int> {
        if (t.isEmpty) return emptyList()
        val out = ArrayList<Int>(t.windowCount)
        var i = t.getFirstWindowIndex(shuffled)
        while (i != C.INDEX_UNSET && out.size < t.windowCount) {
            out += i
            i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, shuffled)
        }
        return out
    }

    fun positionMs(): Long = controller?.currentPosition ?: 0L

    fun bufferedMs(): Long = controller?.bufferedPosition ?: 0L

    // ---------------------------------------------------------------- sending

    /** Runs [block] with the controller; waits up to [waitMs] for it, else shows "not ready". */
    private fun withController(waitMs: Long = 8_000, block: (MediaController) -> Unit) {
        controller?.let {
            runCatching { block(it) }
            return
        }
        scope.launch {
            val until = System.currentTimeMillis() + waitMs
            while (controller == null && System.currentTimeMillis() < until) delay(100)
            val c = controller
            if (c == null) {
                PlaybackHub.message(app.getString(if (waitMs <= 4_000) R.string.playback_msg_still_starting else R.string.playback_msg_not_ready))
            } else {
                runCatching { block(c) }
            }
        }
    }

    private fun send(action: String, args: Bundle = Bundle.EMPTY, onResult: ((Bundle) -> Unit)? = null) {
        withController { c ->
            val f = c.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), args)
            if (onResult != null) {
                f.addListener({ runCatching { f.get() }.getOrNull()?.takeIf { it.resultCode == SessionResult.RESULT_SUCCESS }?.let { onResult(it.extras) } }, ContextCompat.getMainExecutor(app))
            }
        }
    }

    private fun ticket(value: Any): Bundle = Bundle().apply { putLong(Arg.TICKET, PlaybackHub.deposit(value)) }

    // ---------------------------------------------------------------- starting playback

    /**
     * A single song was tapped (Home, search, discovery): with "Auto radio queue" its endless radio follows; otherwise
     * only that song plays.
     */
    fun playWithRadio(track: Track) {
        val radio = app.graph.prefs.now(PlaybackPrefs.AutoRadio) && !track.videoId.startsWith(LOCAL_PREFIX)
        playQueue(QueueRequest(listOf(track.toMediaItem()), 0, shuffle = false, radioFrom = if (radio) track.videoId else null))
    }

    /** Plays a list from [start]: the Play button ([shuffled] false) or the Shuffle button ([shuffled] true). */
    fun playList(tracks: List<Track>, start: Int = 0, shuffled: Boolean = false) {
        if (tracks.isEmpty()) return
        val first = if (shuffled) tracks.indices.random() else start
        playQueue(QueueRequest(tracks.map { it.toMediaItem() }, first, shuffle = shuffled))
    }

    /**
     * A song tapped inside a list: the list becomes the queue from that song; shuffle stays as it is with "Persistent
     * shuffle", else it turns off. [source] lets the player continue the list (playlist pages, album similar content).
     */
    fun playFrom(tracks: List<Track>, start: Int, title: String? = null, source: QueueSource? = null) {
        if (tracks.isEmpty()) return
        playQueue(QueueRequest(tracks.map { it.toMediaItem() }, start.coerceIn(0, tracks.size - 1), title = title, shuffle = null, source = source))
    }

    /** Stored songs (library, history, phone music) as a queue. [shuffle] as in [QueueRequest]. */
    fun playItems(items: List<MediaItem>, start: Int = 0, title: String? = null, shuffle: Boolean? = null, source: QueueSource? = null) {
        if (items.isEmpty()) return
        playQueue(QueueRequest(items, start.coerceIn(0, items.size - 1), title = title, shuffle = shuffle, source = source))
    }

    fun playQueue(request: QueueRequest) {
        if (request.items.isEmpty()) return
        send(Cmd.SET_QUEUE, ticket(request))
    }

    fun playNext(track: Track) = playNextItems(listOf(track.toMediaItem()))

    fun playNext(tracks: List<Track>) = playNextItems(tracks.map { it.toMediaItem() })

    fun addToQueue(track: Track) = addToQueueItems(listOf(track.toMediaItem()))

    fun addToQueue(tracks: List<Track>) = addToQueueItems(tracks.map { it.toMediaItem() })

    /** Play next: right after the playing song (plays at once when nothing is loaded). */
    fun playNextItems(items: List<MediaItem>) {
        if (items.isEmpty()) return
        send(Cmd.ENQUEUE, ticket(items).apply { putBoolean(Arg.NEXT, true) })
    }

    /** Add to queue: the end of the play order (plays at once when nothing is loaded). */
    fun addToQueueItems(items: List<MediaItem>) {
        if (items.isEmpty()) return
        send(Cmd.ENQUEUE, ticket(items).apply { putBoolean(Arg.NEXT, false) })
    }

    /** Start radio: seamless for the playing song (keeps it, replaces what follows), else a new radio queue. */
    fun startRadio(track: Track) = startRadio(track.toMediaItem())

    fun startRadio(item: MediaItem) {
        if (item.isLocal) return
        send(Cmd.RADIO_ITEM, ticket(item))
    }

    // ---------------------------------------------------------------- transport

    fun toggle() {
        withController(waitMs = 4_000) { c ->
            if (c.playWhenReady) c.pause() else c.play()
        }
    }

    fun play() = withController(4_000) { it.play() }

    fun pause() = withController(4_000) { it.pause() }

    /** Next (also starts playback when idle or ended). */
    fun next() = withController(4_000) { it.seekToNext() }

    /** Previous: restarts the song when more than 3 s in or there is no previous song, else the previous song. */
    fun previous() = withController(4_000) { it.seekToPrevious() }

    fun seekTo(ms: Long) = withController(4_000) { it.seekTo(ms) }

    /** Jumps to queue entry [i] and plays it. */
    fun skipTo(i: Int) =
        withController(4_000) { c ->
            if (i == c.currentMediaItemIndex) {
                if (c.playWhenReady) c.pause() else c.play()
            } else {
                c.seekTo(i, 0L)
                c.play()
            }
        }

    fun toggleShuffle() = withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }

    fun setShuffleMode(on: Boolean) = withController { it.shuffleModeEnabled = on }

    fun cycleRepeat() =
        withController { c ->
            c.repeatMode =
                when (c.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
        }

    // ---------------------------------------------------------------- queue editing

    /** Removes queue entry [i] (by queue index). Removing the playing song skips to the next one. */
    fun removeAt(i: Int) = send(Cmd.REMOVE, Bundle().apply { putInt(Arg.INDEX, i) })

    /** Removes the selected queue entries (multi-select delete); the playing one stays. [done] gets how many. */
    fun removeEntries(indices: List<Int>, done: (Int) -> Unit = {}) =
        send(Cmd.REMOVE_MANY, Bundle().apply { putIntArray(Arg.INDEX, indices.toIntArray()) }) { done(it.getInt(Arg.COUNT)) }

    /** Restores the last removed entry between its old neighbours. */
    fun undoRemove() = send(Cmd.UNDO_REMOVE)

    /** Moves an entry by queue index (shuffled play positions stay as they are). */
    fun moveItem(from: Int, to: Int) = withController { it.moveMediaItem(from, to) }

    /** Moves an entry within the play order (what the queue list shows; also while shuffled). */
    fun movePlayOrder(fromPosition: Int, toPosition: Int) = send(Cmd.MOVE, Bundle().apply {
        putInt(Arg.FROM, fromPosition)
        putInt(Arg.TO, toPosition)
    })

    /** Moves queue entry [i] right after the playing song (swipe right in the queue). */
    fun playNextFromQueue(i: Int) = send(Cmd.PLAY_NEXT_FROM_QUEUE, Bundle().apply { putInt(Arg.INDEX, i) })

    /** Removes every song before the playing one in play order; [done] gets how many. */
    fun removePlayed(done: (Int) -> Unit = {}) = send(Cmd.REMOVE_PLAYED) { done(it.getInt(Arg.COUNT)) }

    /** Keeps only the playing song. */
    fun clearQueue() = send(Cmd.CLEAR_QUEUE)

    /** Mini player dismissed: stops playback, empties the queue and the similar-content suggestions. */
    fun dismiss() = send(Cmd.STOP_CLEAR)

    /** A "similar content" row: Play next ([next]) or Add to queue; it leaves the suggestions. */
    fun acceptSuggestion(index: Int, next: Boolean) = send(Cmd.ACCEPT_SUGGESTION, Bundle().apply {
        putInt(Arg.INDEX, index)
        putBoolean(Arg.NEXT, next)
    })

    // ---------------------------------------------------------------- volume, timer, errors

    fun setAppVolume(v: Float) = send(Cmd.APP_VOLUME, Bundle().apply { putFloat(Arg.VALUE, v.coerceIn(0f, 1f)) })

    /** Sets the system music volume to [fraction]; between system steps the app trims its own output. */
    fun setSystemVolume(fraction: Float) = send(Cmd.SYSTEM_VOLUME, Bundle().apply { putFloat(Arg.VALUE, fraction.coerceIn(0f, 1f)) })

    fun startSleepTimer(minutes: Int) = send(Cmd.SLEEP_START, Bundle().apply { putInt(Arg.MINUTES, minutes) })

    fun sleepAtEndOfSong() = send(Cmd.SLEEP_END_OF_SONG)

    fun cancelSleepTimer() = send(Cmd.SLEEP_CANCEL)

    /** Error view "Retry": prepares the song again with a fresh set of tries. */
    fun retry() = send(Cmd.RETRY)

    /** Error view "Skip". */
    fun skipFailed() = send(Cmd.SKIP)

    /** Like or unlike the playing song (also on YouTube when signed in). */
    fun toggleLike() = send(Cmd.TOGGLE_LIKE)

    /** Reloads the playing song from a fresh address at the same position. */
    fun reload() = send(Cmd.RELOAD)

    /** A sound style: applies at once and is remembered. */
    fun setSoundStyle(style: SoundStyle) = app.graph.prefs.put(SoundPrefs.Style, style)

    /** "Tempo and pitch" (pitch ignored with varispeed, where it follows the speed). */
    fun setTempo(tempo: Float, pitchSemitones: Int) {
        val prefs = app.graph.prefs
        prefs.put(SoundPrefs.Tempo, tempo.coerceIn(0.25f, 2f))
        prefs.put(SoundPrefs.PitchSemitones, pitchSemitones.coerceIn(-12, 12))
    }

    /** Android's own effect panel for the app's audio session; false when there is none. */
    fun openSystemEqualizer(context: Context): Boolean {
        val session = PlaybackHub.audioSessionId.value
        if (session == 0) return false
        val i =
            Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
                .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session)
                .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        if (i.resolveActivity(context.packageManager) == null) return false
        return try {
            context.startActivity(i)
            true
        } catch (e: ActivityNotFoundException) {
            false
        } catch (e: SecurityException) {
            false
        }
    }

    /** Headline of the error view. */
    fun issueHeadline(issue: PlaybackIssue): String =
        app.getString(if (issue.offline) R.string.playback_error_offline_title else R.string.playback_error_title)

    /** Message of the error view: a guidance sentence plus the error's own messages. */
    fun issueMessage(issue: PlaybackIssue): String {
        if (issue.offline || issue.kind == ErrorKind.NO_NETWORK) return app.getString(R.string.playback_error_offline)
        val text = issue.messages.joinToString(" ").lowercase()
        val guidance =
            when {
                issue.kind == ErrorKind.AGE_RESTRICTED -> app.getString(R.string.playback_error_age)
                issue.kind == ErrorKind.UNAVAILABLE -> app.getString(R.string.playback_error_no_audio)
                "403" in text || "sign in" in text || "login" in text || "age" in text -> app.getString(R.string.playback_error_login)
                "job" in text && "cancel" in text -> app.getString(R.string.playback_error_cancelled)
                else -> null
            }
        val own = issue.messages.take(3).joinToString("\n")
        return listOfNotNull(guidance, own.ifBlank { null }).joinToString("\n").ifBlank { app.getString(R.string.playback_error_unknown) }
    }

    /** The text "Copy" puts on the clipboard. */
    fun errorReport(issue: PlaybackIssue): String {
        val item = queue.firstOrNull { it.mediaId == issue.mediaId } ?: current
        val m = item?.mediaMetadata
        val link = if (item?.isLocal == true) app.getString(R.string.playback_device_file) else "https://music.youtube.com/watch?v=${issue.mediaId}"
        return buildString {
            appendLine("Auvalys playback report")
            appendLine("Time: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(issue.atMs)))
            appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("CPU: ${Build.SUPPORTED_ABIS.joinToString()}")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Song: ${m?.title} - ${m?.artist} [${issue.mediaId}]")
            appendLine("Link: $link")
            appendLine("Client: ${issue.client ?: "-"}")
            appendLine("Kind: ${issue.kind}")
            appendLine("Error: ${issue.code}")
            appendLine("Causes: ${issue.causes.joinToString(" > ")}")
            appendLine()
            append(issue.stackTrace)
        }
    }

    fun release() {
        controller?.removeListener(listener)
        MediaController.releaseFuture(future)
        controller = null
        scope.cancel()
    }
}
