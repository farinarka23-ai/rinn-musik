package com.auvalys.music.playback

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.metadata.MetadataOutput
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.video.VideoRendererEventListener
import com.auvalys.music.feature.sound.SoundChain
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/** Settings read on the player's own threads, kept current by the service. */
internal object PlaybackFlags {
    /** Data saver applies on every network (no whole-song buffering even on Wi-Fi). */
    @Volatile var dataSaverEverywhere = false
    /** After a decoder failure, software decoders are preferred for the rest of the session. */
    @Volatile var preferSoftwareDecoders = false

    /**
     * Chord mode is open and data saver is off: the song loads in full also on a metered network, so the chords can be
     * read from the cache without loading anything twice (feature/chord).
     */
    @Volatile var wholeSongOnMetered = false
}

/** Which song each playlist window of one player is (the renderer needs it to start a song's loudness gain). */
internal class StreamTags {
    private val map = ConcurrentHashMap<Long, String>()

    fun put(windowSequence: Long, mediaId: String) {
        map[windowSequence] = mediaId
        if (map.size > 128) map.keys.sorted().take(map.size - 96).forEach { map.remove(it) }
    }

    fun get(windowSequence: Long): String? = map[windowSequence]
}

/** Wraps every song's source so its periods are tagged with the song id. */
@OptIn(UnstableApi::class)
internal class TaggingMediaSourceFactory(private val delegate: MediaSource.Factory, private val tags: StreamTags) : MediaSource.Factory {
    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
        delegate.setDrmSessionManagerProvider(drmSessionManagerProvider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
        delegate.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        return this
    }

    override fun getSupportedTypes(): IntArray = delegate.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource = Tagged(delegate.createMediaSource(mediaItem), mediaItem.mediaId, tags)

    private class Tagged(child: MediaSource, private val id: String, private val tags: StreamTags) : WrappingMediaSource(child) {
        override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod {
            tags.put(id.windowSequenceNumber, this.id)
            return super.createPeriod(id, allocator, startPositionUs)
        }
    }
}

/**
 * Load errors: an address that the server refused (HTTP 401/403/404/410) is forgotten and tried once more with a fresh
 * one right away; other network errors are retried once after 1 s. After that the error goes to the player, where the
 * recovery rules take over (FEATURES 14.14).
 */
@OptIn(UnstableApi::class)
internal class SongLoadErrorPolicy(private val streams: StreamUrlCache) : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        if (info.errorCount > 1) return C.TIME_UNSET
        val e = info.exception
        val code = (e as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        if (code != null && code in REFUSED) {
            info.loadEventInfo.dataSpec.uri.lastPathSegment?.let { streams.forget(it, excludeClient = true) }
            return 800
        }
        if (e is RangedDataSource.BadRangeException) return C.TIME_UNSET
        if (e is NoStreamException || e is PhoneFileException || e is SlowStreamException) return C.TIME_UNSET
        if (e is HttpDataSource.HttpDataSourceException) return 1000
        return super.getRetryDelayMsFor(info).let { if (it == C.TIME_UNSET) it else 1000 }
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int = 1

    companion object {
        val REFUSED = setOf(401, 403, 404, 410)
    }
}

/**
 * Buffering (FEATURES 14.15): playback starts after 0.75 s (2 s after a rebuffer). On an unmetered network without
 * "data saver for every network" the whole song may load (up to 15 min of audio, 8 MiB); otherwise 60-90 s are kept
 * ahead, at most 2 MiB, and loading never stops below 15 s.
 */
@OptIn(UnstableApi::class)
internal class SongLoadControl : LoadControl {
    private val allocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
    @Volatile private var loading = false

    override fun getAllocator(playerId: PlayerId): Allocator = allocator

    override fun onPrepared(playerId: PlayerId) = reset(false)

    override fun onStopped(playerId: PlayerId) = reset(true)

    override fun onReleased(playerId: PlayerId) = reset(true)

    /*
     * Must be implemented: Media3's default chain of onTracksSelected overloads ends in one that throws
     * "onTracksSelected not implemented", which failed every song (ERROR_CODE_FAILED_RUNTIME_CHECK). The limits above do
     * not depend on the chosen tracks (audio only), so there is nothing to do here.
     */
    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: androidx.media3.exoplayer.source.TrackGroupArray,
        trackSelections: Array<out androidx.media3.exoplayer.trackselection.ExoTrackSelection?>,
    ) = Unit

    override fun getBackBufferDurationUs(playerId: PlayerId): Long = 0

    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean = false

    private fun reset(resetAllocator: Boolean) {
        loading = false
        if (resetAllocator) allocator.reset()
    }

    private fun playoutUs(bufferedUs: Long, speed: Float): Long = if (speed > 0f) (bufferedUs / speed).toLong() else bufferedUs

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        val buffered = playoutUs(parameters.bufferedDurationUs, parameters.playbackSpeed)
        val bytes = allocator.totalBytesAllocated
        val whole = (!NetworkWatch.metered || PlaybackFlags.wholeSongOnMetered) && !PlaybackFlags.dataSaverEverywhere
        loading =
            when {
                buffered < MIN_US -> bytes < HARD_CAP
                whole -> buffered < WHOLE_US && bytes < WHOLE_BYTES
                bytes >= SAVER_BYTES -> false
                loading -> buffered < MAX_US
                else -> buffered < LOW_US
            }
        return loading
    }

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        val buffered = playoutUs(parameters.bufferedDurationUs, parameters.playbackSpeed)
        val need = if (parameters.rebuffering) 2_000_000L else 750_000L
        return buffered >= need || (!loading && buffered > 0)
    }

    private companion object {
        const val MIN_US = 15_000_000L
        const val LOW_US = 60_000_000L
        const val MAX_US = 90_000_000L
        const val WHOLE_US = 900_000_000L
        const val WHOLE_BYTES = 8 * 1024 * 1024
        const val SAVER_BYTES = 2 * 1024 * 1024
        const val HARD_CAP = 16 * 1024 * 1024
    }
}

/** Decoders: software first once a decoder failed in this session; the next decoder is always allowed as fallback. */
@OptIn(UnstableApi::class)
internal val SongCodecSelector =
    MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
        val list = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
        if (PlaybackFlags.preferSoftwareDecoders) list.sortedBy { if (it.softwareOnly) 0 else 1 } else list
    }

/**
 * Decoders with float output: as [SongCodecSelector], and for FLAC Android's own decoder first, since a phone maker's
 * FLAC decoder is known to give broken timestamps when it is asked for float (seen on Samsung).
 */
@OptIn(UnstableApi::class)
internal val FloatCodecSelector =
    MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
        val list = SongCodecSelector.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
        if (mimeType == androidx.media3.common.MimeTypes.AUDIO_FLAC) {
            list.sortedBy { if (it.name.startsWith("c2.android.") || it.name.startsWith("OMX.google.")) 0 else 1 }
        } else {
            list
        }
    }

/**
 * Builds a player's renderers: audio only, through the app's [SoundChain] (followed by the plugins' processors, the
 * player's silence skipping and the speed/pitch stretcher). [hardwareSpeed] = speed and pitch go to the system audio
 * track instead of the software stretcher.
 */
@OptIn(UnstableApi::class)
internal class SongRenderersFactory(
    context: Context,
    private val chain: SoundChain,
    private val extra: List<AudioProcessor>,
    private val tags: StreamTags,
    private val hardwareSpeed: Boolean,
    private val precision: OutputPrecision = OutputPrecision.PCM16,
) : DefaultRenderersFactory(context) {
    init {
        setEnableDecoderFallback(true)
        setMediaCodecSelector(if (precision == OutputPrecision.FLOAT) FloatCodecSelector else SongCodecSelector)
    }

    /** The float sink of the player built last (the status reads which way the current song leaves). */
    @Volatile var floatSink: EffectsFirstSink? = null
        private set

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink {
        if (precision == OutputPrecision.FLOAT) {
            // the effects run in EffectsFirstSink (Media3 skips its processors on float); the inner sink keeps only the
            // silence skipping and stretcher for when 16-bit leaves (the phone's speaker), and speed and pitch go to the
            // platform since the stretcher cannot take float
            val inner =
                DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(true)
                    .setEnableAudioTrackPlaybackParams(true)
                    .setAudioProcessorChain(
                        DefaultAudioSink.DefaultAudioProcessorChain(
                            emptyArray(),
                            SilenceSkippingAudioProcessor(2_000_000L, 20_000L, 256.toShort()),
                            SonicAudioProcessor(),
                        ),
                    )
                    .build()
            return EffectsFirstSink(inner, listOf<AudioProcessor>(chain) + extra).also { floatSink = it }
        }
        return DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(false)
            .setEnableAudioTrackPlaybackParams(hardwareSpeed)
            .setAudioProcessorChain(
                DefaultAudioSink.DefaultAudioProcessorChain(
                    (listOf<AudioProcessor>(chain) + extra).toTypedArray(),
                    // the player's own silence skipping: minimum silence 2 s, 20 ms padding kept, threshold 256
                    SilenceSkippingAudioProcessor(2_000_000L, 20_000L, 256.toShort()),
                    SonicAudioProcessor(),
                ),
            )
            .build()
    }

    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>,
    ) {
        out.add(SongAudioRenderer(context, codecAdapterFactory, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, audioSink, chain, tags))
    }

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {}

    override fun buildTextRenderers(context: Context, output: TextOutput, outputLooper: android.os.Looper, extensionRendererMode: Int, out: ArrayList<Renderer>) {}

    override fun buildMetadataRenderers(context: Context, output: MetadataOutput, outputLooper: android.os.Looper, extensionRendererMode: Int, out: ArrayList<Renderer>) {}

    override fun buildCameraMotionRenderers(context: Context, extensionRendererMode: Int, out: ArrayList<Renderer>) {}
}

/**
 * The audio renderer, which tells the [SoundChain] exactly when a new song's audio begins: each stream's offset is
 * mapped to its song when the stream is set, and the first output buffer under a new offset starts that song.
 */
@OptIn(UnstableApi::class)
private class SongAudioRenderer(
    context: Context,
    codecAdapterFactory: MediaCodecAdapter.Factory,
    selector: MediaCodecSelector,
    fallback: Boolean,
    handler: Handler,
    listener: AudioRendererEventListener,
    sink: AudioSink,
    private val chain: SoundChain,
    private val tags: StreamTags,
) : MediaCodecAudioRenderer(context, codecAdapterFactory, selector, fallback, handler, listener, sink) {
    private val idByOffset = LinkedHashMap<Long, String?>()
    private var lastOffset = Long.MIN_VALUE

    override fun onStreamChanged(formats: Array<Format>, startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaSource.MediaPeriodId) {
        super.onStreamChanged(formats, startPositionUs, offsetUs, mediaPeriodId)
        idByOffset[offsetUs] = tags.get(mediaPeriodId.windowSequenceNumber)
        while (idByOffset.size > 16) idByOffset.remove(idByOffset.keys.first())
    }

    override fun onEnabled(joining: Boolean, mayRenderStartOfStream: Boolean) {
        super.onEnabled(joining, mayRenderStartOfStream)
        lastOffset = Long.MIN_VALUE
    }

    override fun processOutputBuffer(
        positionUs: Long,
        elapsedRealtimeUs: Long,
        codec: MediaCodecAdapter?,
        buffer: ByteBuffer?,
        bufferIndex: Int,
        bufferFlags: Int,
        sampleCount: Int,
        bufferPresentationTimeUs: Long,
        isDecodeOnlyBuffer: Boolean,
        isLastBuffer: Boolean,
        format: Format,
    ): Boolean {
        val offset = outputStreamOffsetUs
        if (offset != lastOffset) {
            lastOffset = offset
            chain.onStreamStart(idByOffset[offset])
        }
        return super.processOutputBuffer(positionUs, elapsedRealtimeUs, codec, buffer, bufferIndex, bufferFlags, sampleCount, bufferPresentationTimeUs, isDecodeOnlyBuffer, isLastBuffer, format)
    }
}
