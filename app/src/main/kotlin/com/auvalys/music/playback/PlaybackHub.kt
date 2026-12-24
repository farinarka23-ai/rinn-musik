package com.auvalys.music.playback

import androidx.media3.common.MediaItem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** State of the sleep timer. */
sealed interface SleepState {
    data object Off : SleepState

    /** Counting down to [endsAtElapsedMs] (SystemClock.elapsedRealtime). [fade] = volume falls over the last minute. */
    data class Countdown(val endsAtElapsedMs: Long, val fade: Boolean, val stopAtEndOfSong: Boolean) : SleepState

    /** Pauses at the next song change or at the end of playback. */
    data object EndOfSong : SleepState
}

/** What went wrong with the current song, for the player's error view. */
data class PlaybackIssue(
    val mediaId: String,
    val kind: ErrorKind,
    /** Name and number of the player's error code, e.g. "ERROR_CODE_IO_BAD_HTTP_STATUS (2004)". */
    val code: String,
    /** The error's own messages, outermost first. */
    val messages: List<String>,
    /** Class names of the cause chain, outermost first. */
    val causes: List<String>,
    val stackTrace: String,
    /** Client that gave the stream ("VISIONOS", ...), when known. */
    val client: String?,
    val offline: Boolean,
    val atMs: Long = System.currentTimeMillis(),
)

/** Error kinds the recovery logic tells apart (FEATURES 14.14). */
enum class ErrorKind { NO_NETWORK, CONNECTION, SLOW_NETWORK, STREAM_REFUSED, CACHE_MISMATCH, UNAVAILABLE, AGE_RESTRICTED, DECODER, AUDIO_OUTPUT, PHONE_FILE, UNKNOWN }

/** What the player knows about the stream it plays (Details sheet, error report). */
data class StreamInfo(
    val itag: Int,
    val mimeType: String,
    val bitrate: Int,
    val sampleRate: Int?,
    val contentLength: Long?,
    val client: String,
    /** YouTube's loudness value (dB), when it gave one. */
    val loudnessDb: Double?,
    /** Played from another official upload of the same song (its video id). */
    val alternativeOf: String? = null,
    /** The streaming setting in force when this stream was chosen (the quality sheet). */
    val setting: QualitySetting? = null,
    /** This stream is what Tinggi takes for the song (the best the client offered). */
    val best: Boolean? = null,
)

/**
 * Process-wide playback state that does not fit Media3's player model. The playback service writes it; screens read
 * it (through [PlayerConnection]) and send commands through the media controller, so every command stays in order.
 */
object PlaybackHub {
    internal val sleepState = MutableStateFlow<SleepState>(SleepState.Off)
    val sleep: StateFlow<SleepState> = sleepState.asStateFlow()

    internal val issueState = MutableStateFlow<PlaybackIssue?>(null)
    val issue: StateFlow<PlaybackIssue?> = issueState.asStateFlow()

    internal val messageFlow = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** Short messages for the user ("this song can't be played, going to the next one"). */
    val messages: SharedFlow<String> = messageFlow.asSharedFlow()

    internal val suggestionState = MutableStateFlow<List<MediaItem>>(emptyList())
    /** "Similar content" rows shown under the queue. */
    val suggestions: StateFlow<List<MediaItem>> = suggestionState.asStateFlow()

    internal val appVolumeState = MutableStateFlow(1f)
    /** The app's own player volume 0..1 (player menu), not the system volume. */
    val appVolume: StateFlow<Float> = appVolumeState.asStateFlow()

    internal val systemVolumeState = MutableStateFlow(SystemVolumeState(0f, 15, false))
    /** The system music volume as the full player's volume row shows it. */
    val systemVolume: StateFlow<SystemVolumeState> = systemVolumeState.asStateFlow()

    internal val streamInfoMap = ConcurrentHashMap<String, StreamInfo>()
    internal val streamInfoVersion = MutableStateFlow(0L)

    /** What the player knows about [mediaId]'s stream; observe [streamInfoVersion] for changes. */
    fun streamInfo(mediaId: String): StreamInfo? = streamInfoMap[mediaId]

    internal val nowQualityState = MutableStateFlow<NowQuality?>(null)

    /** What the main player's AudioTrack really opened and where it goes (b67); null until the first song plays. */
    internal val outputState = MutableStateFlow<OutputNow?>(null)

    /**
     * The real quality of the song the main player plays (the full player's label), set when its audio track is known
     * and cleared at each song change; null = not known. Changes only with the song or its stream, never per frame.
     */
    val nowQuality: StateFlow<NowQuality?> = nowQualityState.asStateFlow()

    internal val audioSessionState = MutableStateFlow(0)
    /** Audio session of the main player (for the system equalizer panel); 0 = unknown. */
    val audioSessionId: StateFlow<Int> = audioSessionState.asStateFlow()

    internal val crossfadingState = MutableStateFlow(false)
    val crossfading: StateFlow<Boolean> = crossfadingState.asStateFlow()

    /** Whether the playback service is alive with a player. */
    internal val serviceReady = MutableStateFlow(false)

    // Lists handed from the screens to the service. A custom command carries only the ticket, so large queues never
    // hit the binder size limit while still arriving in order with the controller's other commands.
    private val parcels = ConcurrentHashMap<Long, Any>()
    private val tickets = AtomicLong(1)

    internal fun deposit(value: Any): Long {
        val t = tickets.getAndIncrement()
        parcels[t] = value
        if (parcels.size > 64) parcels.keys.sorted().take(parcels.size - 64).forEach { parcels.remove(it) }
        return t
    }

    internal fun <T> collect(ticket: Long): T? {
        @Suppress("UNCHECKED_CAST")
        return parcels.remove(ticket) as? T
    }

    internal fun message(text: String) {
        messageFlow.tryEmit(text)
    }

    internal val userCommandFlow = MutableSharedFlow<UserCommand>(extraBufferCapacity = 16)

    /**
     * Commands a person gave the player through any controller (the app, the notification, a headset), not the
     * service's own changes. Dengar Bersama: a listener who pauses or seeks on their own leaves the room's sync.
     */
    val userCommands: SharedFlow<UserCommand> = userCommandFlow.asSharedFlow()

    internal fun user(cmd: UserCommand) {
        userCommandFlow.tryEmit(cmd)
    }

    /** The running service's player and queue rules (null while no service runs); main thread only. */
    @Volatile internal var service: ServiceAccess? = null
}

/** Kinds of [PlaybackHub.userCommands]. */
enum class UserCommand { PLAY, PAUSE, SEEK, SKIP, NEW_QUEUE }

/** For features that steer playback from inside the service (Dengar Bersama follows the host with the screen off). */
internal interface ServiceAccess {
    /** The main player; it can be rebuilt, so read it each time. */
    val player: androidx.media3.exoplayer.ExoPlayer

    /** Replaces the queue the way the app's Play button does (queue rules, title, shuffle, start position). */
    fun setQueue(request: QueueRequest)

    /**
     * Changes the queue in [edit] (main thread) as the user's own arrangement, like "Putar berikutnya" does: shuffle's
     * mix order leaves it alone until the next pass, and the queue is saved. Dengar Bersama's songs added in a room.
     */
    fun arrange(edit: (androidx.media3.exoplayer.ExoPlayer) -> Unit)
}

/** The system music volume: [fraction] 0..1 as the bar shows it (including the app's trim between steps). */
data class SystemVolumeState(val fraction: Float, val steps: Int, val muted: Boolean)
