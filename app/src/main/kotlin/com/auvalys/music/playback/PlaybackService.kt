package com.auvalys.music.playback

import com.auvalys.music.core.SafeIntent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionCommands
import androidx.media3.session.SessionResult
import com.auvalys.music.MainActivity
import com.auvalys.music.R
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.Account
import com.auvalys.music.core.feature.Features
import com.auvalys.music.feature.downloads.SongCache
import com.auvalys.music.feature.playback.PlaybackPrefs
import com.auvalys.music.feature.sound.SoundChain
import com.auvalys.music.feature.sound.SoundEngine
import com.auvalys.music.feature.sound.SoundPrefs
import com.auvalys.music.feature.sound.SoundStyle
import com.auvalys.music.feature.sound.eq.EqStore
import com.auvalys.music.graph
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.pow

/** Builds a radio from the given song (args: [ARG_VIDEO_ID]); keeps it playing when it is the current song. */
const val CMD_START_RADIO = "auvalys.START_RADIO"
const val ARG_VIDEO_ID = "video_id"

/** Commands the screens send through the media controller (see [PlayerConnection]). */
internal object Cmd {
    const val SET_QUEUE = "auvalys.SET_QUEUE"
    const val ENQUEUE = "auvalys.ENQUEUE"
    const val REMOVE = "auvalys.REMOVE"
    const val REMOVE_MANY = "auvalys.REMOVE_MANY"
    const val UNDO_REMOVE = "auvalys.UNDO_REMOVE"
    const val MOVE = "auvalys.MOVE_PLAY_ORDER"
    const val PLAY_NEXT_FROM_QUEUE = "auvalys.PLAY_NEXT_FROM_QUEUE"
    const val REMOVE_PLAYED = "auvalys.REMOVE_PLAYED"
    const val CLEAR_QUEUE = "auvalys.CLEAR_QUEUE"
    const val STOP_CLEAR = "auvalys.STOP_CLEAR"
    const val RADIO_ITEM = "auvalys.RADIO_ITEM"
    const val ACCEPT_SUGGESTION = "auvalys.ACCEPT_SUGGESTION"
    const val SLEEP_START = "auvalys.SLEEP_START"
    const val SLEEP_END_OF_SONG = "auvalys.SLEEP_END_OF_SONG"
    const val SLEEP_CANCEL = "auvalys.SLEEP_CANCEL"
    const val APP_VOLUME = "auvalys.APP_VOLUME"
    const val SYSTEM_VOLUME = "auvalys.SYSTEM_VOLUME"
    const val RETRY = "auvalys.RETRY"
    const val SKIP = "auvalys.SKIP"
    const val TOGGLE_SHUFFLE = "auvalys.TOGGLE_SHUFFLE"
    const val TOGGLE_LIKE = "auvalys.TOGGLE_LIKE"
    const val CYCLE_REPEAT = "auvalys.CYCLE_REPEAT"
    const val RADIO_CURRENT = "auvalys.RADIO_CURRENT"
    const val TOGGLE_LIBRARY = "auvalys.TOGGLE_LIBRARY"
    const val RELOAD = "auvalys.RELOAD"

    val ALL =
        listOf(
            CMD_START_RADIO, SET_QUEUE, ENQUEUE, REMOVE, REMOVE_MANY, UNDO_REMOVE, MOVE, PLAY_NEXT_FROM_QUEUE, REMOVE_PLAYED, CLEAR_QUEUE, STOP_CLEAR,
            RADIO_ITEM, ACCEPT_SUGGESTION, SLEEP_START, SLEEP_END_OF_SONG, SLEEP_CANCEL, APP_VOLUME, SYSTEM_VOLUME, RETRY, SKIP,
            TOGGLE_SHUFFLE, TOGGLE_LIKE, CYCLE_REPEAT, RADIO_CURRENT, TOGGLE_LIBRARY, RELOAD,
        )
}

internal object Arg {
    const val TICKET = "ticket"
    const val NEXT = "next"
    const val INDEX = "index"
    const val FROM = "from"
    const val TO = "to"
    const val MINUTES = "minutes"
    const val VALUE = "value"
    const val COUNT = "count"
}

/**
 * The playback service (FEATURES 14, 15, 31): one main player in a media library session (notification, media
 * buttons, lock screen, playback resumption), the app's sound processing, queue rules, recovery, crossfade, sleep
 * timer, audio focus and volume. It always has a working player as soon as it exists; refused foreground starts never stop music.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var exo: ExoPlayer
    private lateinit var sessionPlayer: SessionPlayer
    private var session: MediaLibrarySession? = null
    private lateinit var chain: SoundChain
    private var hardwareSpeed = true
    private val plugins = Features.playerPlugins()
    private var tracker: PlayTracker? = null
    private var sources: DataSource.Factory? = null

    /** "Presisi keluaran" the main player was built with, its renderers, and the AudioTrack it opened last (b67). */
    private var builtPrecision = OutputPrecision.PCM16
    private var mainFactory: SongRenderersFactory? = null
    private var lastTrack: Pair<Int, Int>? = null
    private val outputListener =
        object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioTrackInitialized(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                audioTrackConfig: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig,
            ) {
                lastTrack = audioTrackConfig.encoding to audioTrackConfig.sampleRate
                outputs.refreshRoute()
            }
        }

    /** What the main player really opened and where it goes (the quality sheet and the settings show it). */
    private fun publishOutput() {
        val (encoding, rate) = lastTrack ?: return
        PlaybackHub.outputState.value =
            OutputNow(
                encoding = encoding,
                sampleRate = rate,
                route = OutputRoute.kind,
                deviceName = OutputRoute.name,
                precision = builtPrecision,
                fallback = if (builtPrecision == OutputPrecision.FLOAT) mainFactory?.floatSink?.fallback else null,
            )
    }

    private lateinit var mixer: VolumeMixer
    private lateinit var queue: QueueController
    private lateinit var guard: PlaybackGuard
    private lateinit var focus: FocusHandler
    private lateinit var systemVolume: SystemVolume
    private lateinit var outputs: OutputWatch
    private lateinit var sleep: SleepController
    private lateinit var crossfader: Crossfader
    private lateinit var episodes: EpisodePositions
    private lateinit var quality: QualityWatch
    private var liked = false
    private var likeJob: Job? = null
    private var buttonJob: Job? = null
    private var volumeSave: Job? = null
    private var endedWithRepeatOne = false
    private var fallbackShown = false
    private var crossfaderReady = false

    override fun onCreate() {
        super.onCreate()
        val g = graph
        NetworkWatch.start(this)
        EqStore.init(this, g)
        SoundEngine.start(g)
        MoodBook.init(this)
        MixBook.init(this, g)
        setListener(
            object : MediaSessionService.Listener {
                override fun onForegroundServiceStartNotAllowedException() {
                    // Android refused the promotion (app in the background): keep playing, try again on the next update
                    Log.w(TAG, "foreground start refused; continuing")
                }
            },
        )
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId(CHANNEL)
                .setChannelName(R.string.playback_channel_name)
                .build()
                .also { it.setSmallIcon(R.drawable.ic_notification) },
        )
        episodes = EpisodePositions(this)
        mixer = VolumeMixer { if (crossfaderReady) crossfader.applyGains() else runCatching { exo.volume = mixer.base } }
        // The app has no own volume control since beta 54 (the player's volume row moves the phone volume), so every
        // session starts at full app volume: a value lowered earlier with the old control panel can never get stuck.
        mixer.app = 1f
        PlaybackHub.appVolumeState.value = mixer.app

        hardwareSpeed = wantHardwareSpeed()
        exo = buildPlayer(main = true)
        queue = QueueController(this, g, scope) { exo }
        guard = PlaybackGuard(this, g, scope, { exo }, queue)
        focus = FocusHandler(this, g.prefs, scope, { exo }, mixer)
        systemVolume = SystemVolume(this, g.prefs, { exo }, mixer)
        outputs = OutputWatch(this, g.prefs, { exo }) { publishOutput() }
        sleep = SleepController(g.prefs, scope, { exo }, mixer)
        crossfader = Crossfader(g.prefs, scope, { exo }, { buildPlayer(main = false) }, mixer) { sleep.endOfSong || PlaybackHub.sleepState.value is SleepState.EndOfSong }
        crossfaderReady = true
        quality = QualityWatch(this, g, scope)
        attach(exo)

        sessionPlayer = SessionPlayer(exo)
        val openApp =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        session =
            MediaLibrarySession.Builder(this, sessionPlayer, callback)
                .setSessionActivity(openApp)
                // artwork through the app's image loader (phone covers too), pre-scaled to at most 512 px
                .setBitmapLoader(CacheBitmapLoader(CoilBitmapLoader(this)))
                .setMediaButtonPreferences(buttons())
                .build()
        PlaybackHub.serviceReady.value = true
        PlaybackHub.service =
            object : ServiceAccess {
                override val player: ExoPlayer get() = exo

                override fun setQueue(request: QueueRequest) {
                    guard.onUserAction()
                    crossfader.cancel()
                    queue.setQueue(request)
                    // the tapped song's title goes to the address cache now, not only at the item transition the
                    // player reports a moment later (b68: Hi-Fi asks the Auvalys server for it right away)
                    describeAround()
                }

                override fun arrange(edit: (ExoPlayer) -> Unit) {
                    queue.arrange(edit)
                    describeAround()
                }
            }

        observeSettings()
        queue.restore()
        systemVolume.start()
        outputs.start()
        crossfader.start()
        startTickers()
    }

    // ---------------------------------------------------------------- player

    /** Speed and pitch use the platform's processing unless a sound style needs the app's own stretcher. */
    private fun wantHardwareSpeed(): Boolean = graph.prefs.now(SoundPrefs.Style) == SoundStyle.NORMAL

    private fun sourceFactory(): DataSource.Factory =
        sources ?: run {
            var f: DataSource.Factory = SongSources.factory(this, graph)
            for (p in plugins) f = runCatching { p.wrapDataSource(this, graph, f) }.getOrDefault(f)
            f.also { sources = it }
        }

    private fun buildPlayer(main: Boolean): ExoPlayer {
        val c = SoundChain()
        val tags = StreamTags()
        val extra = if (main) plugins.flatMap { runCatching { it.audioProcessors(this, graph) }.getOrDefault(emptyList()) } else emptyList()
        val mediaSources =
            TaggingMediaSourceFactory(
                DefaultMediaSourceFactory(sourceFactory()).setLoadErrorHandlingPolicy(SongLoadErrorPolicy(graph.streams)),
                tags,
            )
        val precision = graph.prefs.now(PlaybackPrefs.OutputPrecision)
        val factory = SongRenderersFactory(this, c, extra, tags, hardwareSpeed, precision)
        val p =
            ExoPlayer.Builder(this, factory)
                .setMediaSourceFactory(mediaSources)
                .setLoadControl(SongLoadControl())
                .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
                .setHandleAudioBecomingNoisy(main)
                .setWakeMode(if (main) C.WAKE_MODE_NETWORK else C.WAKE_MODE_NONE)
                .setSeekBackIncrementMs(5_000)
                .setSeekForwardIncrementMs(5_000)
                .setUsePlatformDiagnostics(false)
                .build()
        p.setShuffleOrder(QueueShuffle(0))
        p.playbackParameters = wantedParameters()
        // "Utamakan DAC USB": a new player (the crossfade partner too) goes where the main one goes
        OutputRoute.preferred?.let { d -> runCatching { p.setPreferredAudioDevice(d) } }
        if (main) {
            builtPrecision = precision
            mainFactory = factory
            lastTrack = null
            chain = c
            p.skipSilenceEnabled = graph.prefs.now(SoundPrefs.SkipSilence)
            p.volume = mixer.base
        }
        return p
    }

    private fun attach(p: ExoPlayer) {
        p.addListener(listener)
        p.addAnalyticsListener(outputListener)
        tracker = PlayTracker(p, graph, scope)
        for (pl in plugins) runCatching { pl.onPlayerCreated(this, graph, p) }
        PlaybackHub.audioSessionState.value = p.audioSessionId
    }

    /**
     * Rebuilds the main player (hardware/software speed changed) keeping queue, position, shuffle order, repeat,
     * speed, volume and play/pause state.
     */
    private fun rebuild() {
        val old = exo
        val items = List(old.mediaItemCount) { old.getMediaItemAt(it) }
        val index = old.currentMediaItemIndex
        val position = old.currentPosition
        val play = old.playWhenReady
        val repeat = old.repeatMode
        val shuffle = old.shuffleModeEnabled
        val order = queue.playOrder()
        val meta = old.playlistMetadata
        crossfader.cancel()
        tracker?.flush()
        for (pl in plugins) runCatching { pl.onPlayerReleased() }
        old.removeListener(listener)
        old.removeAnalyticsListener(outputListener)
        hardwareSpeed = wantHardwareSpeed()
        val fresh = buildPlayer(main = true)
        exo = fresh
        if (items.isNotEmpty()) {
            fresh.setMediaItems(items, index.coerceAtLeast(0), position.coerceAtLeast(0))
            fresh.playlistMetadata = meta
            fresh.repeatMode = repeat
            fresh.shuffleModeEnabled = shuffle
            if (order.size == items.size) fresh.setShuffleOrder(QueueShuffle.fromPlayOrder(order))
            fresh.prepare()
        }
        attach(fresh)
        sessionPlayer = SessionPlayer(fresh)
        session?.player = sessionPlayer
        fresh.playWhenReady = play && items.isNotEmpty()
        old.release()
    }

    private fun wantedParameters(): PlaybackParameters {
        val prefs = graph.prefs
        val style = prefs.now(SoundPrefs.Style)
        if (style != SoundStyle.NORMAL) return PlaybackParameters(style.speed, style.pitch)
        val speed = prefs.now(SoundPrefs.Tempo).coerceIn(0.25f, 2f)
        val pitch = 2.0.pow(prefs.now(SoundPrefs.PitchSemitones).coerceIn(-12, 12) / 12.0).toFloat()
        return PlaybackParameters(speed, pitch)
    }

    private fun observeSettings() {
        val prefs = graph.prefs
        // speed and pitch, and whether they need the software stretcher (a sound style always does)
        scope.launch {
            combine(
                listOf<Flow<Any?>>(
                    prefs.flow(SoundPrefs.Style),
                    prefs.flow(SoundPrefs.Tempo),
                    prefs.flow(SoundPrefs.PitchSemitones),
                ),
            ) { it.toList() }
                .drop(1)
                .collect {
                    if (wantHardwareSpeed() != hardwareSpeed) rebuild()
                    exo.playbackParameters = wantedParameters()
                }
        }
        scope.launch {
            prefs.flow(SoundPrefs.SkipSilence).collect { exo.skipSilenceEnabled = it }
        }
        // "Presisi keluaran" is fixed when a player's sink is built: a change rebuilds the main player in place
        scope.launch {
            prefs.flow(PlaybackPrefs.OutputPrecision).drop(1).collect { if (it != builtPrecision) rebuild() }
        }
        scope.launch {
            prefs.flow(PlaybackPrefs.PreferUsbDac).drop(1).collect { outputs.refreshRoute() }
        }
        scope.launch {
            combine(prefs.flow(PlaybackPrefs.DataSaver), prefs.flow(PlaybackPrefs.DataSaverMobileOnly)) { saver, mobileOnly -> saver && !mobileOnly }
                .collect { PlaybackFlags.dataSaverEverywhere = it }
        }
        // a changed quality for the current network reloads the stream at the same position
        var lastQuality = graph.streams.effectiveQuality()
        scope.launch {
            combine(
                prefs.flow(PlaybackPrefs.QualityWifi),
                prefs.flow(PlaybackPrefs.QualityMobile),
                prefs.flow(PlaybackPrefs.DataSaver),
                prefs.flow(PlaybackPrefs.DataSaverMobileOnly),
            ) { a, b, c, d -> listOf(a, b, c, d) }
                .drop(1)
                .collect {
                    val now = graph.streams.effectiveQuality()
                    if (now == lastQuality) return@collect
                    lastQuality = now
                    graph.streams.forgetAll()
                    val id = exo.currentMediaItem?.mediaId ?: return@collect
                    if (!exo.currentMediaItem!!.isLocal && SongCache.fullyCached(id) == null && exo.playbackState != Player.STATE_IDLE) guard.reloadFresh(id)
                }
        }
        // HiFi quality changes also flush the cache
        scope.launch {
            combine(
                prefs.flow(PlaybackPrefs.HifiEnabled),
                prefs.flow(PlaybackPrefs.HifiQualityWifi),
                prefs.flow(PlaybackPrefs.HifiQualityMobile),
            ) { a, b, c -> Triple(a, b, c) }
                .drop(1)
                .collect {
                    graph.streams.forgetAll()
                    val id = exo.currentMediaItem?.mediaId ?: return@collect
                    // the bytes of the tier now wanted, not the ones of the tier played a moment ago
                    val wanted = if (prefs.now(PlaybackPrefs.HifiEnabled)) graph.streams.effectiveHifiQuality().cacheVariant else null
                    if (!exo.currentMediaItem!!.isLocal && SongCache.fullyCached(id, wanted) == null && exo.playbackState != Player.STATE_IDLE) guard.reloadFresh(id)
                }
        }
        // Wi-Fi <-> mobile data with different choices: the next songs use the other quality; the one playing goes on
        scope.launch {
            NetworkWatch.flow.map { it.metered }.distinctUntilChanged().drop(1).collect {
                val now = graph.streams.effectiveQuality()
                if (now == lastQuality) return@collect
                lastQuality = now
                graph.streams.forgetAll(keep = exo.currentMediaItem?.mediaId)
            }
        }
        scope.launch { NetworkWatch.flow.drop(1).collect { guard.onNetwork(it) } }
    }

    private fun startTickers() {
        scope.launch {
            var n = 0
            var lastSavedPos = -1L
            while (isActive) {
                delay(1_000)
                n++
                runCatching { guard.tick() }
                if (n % 15 == 0) {
                    // player state every 15 s while it changes; episode positions while playing
                    val pos = exo.currentPosition
                    if (pos != lastSavedPos && exo.mediaItemCount > 0) {
                        lastSavedPos = pos
                        queue.saveState()
                    }
                    if (exo.isPlaying) episodes.save(exo.currentMediaItem, pos, tracker?.playedMs() ?: 0)
                }
                if (n % 60 == 0) queue.saveNow()
            }
        }
    }

    private val listener =
        object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (endedWithRepeatOne) {
                    endedWithRepeatOne = false
                    if (exo.repeatMode == Player.REPEAT_MODE_ONE) exo.repeatMode = Player.REPEAT_MODE_ALL
                }
                sleep.onTransition()
                quality.onTransition(mediaItem)
                guard.onTransition(mediaItem, reason)
                queue.onTransition(mediaItem, reason)
                episodes.restoreInto(exo)
                describeAround()
                refreshButtonsSoon(likeChanged = true)
            }

            override fun onPlayerError(error: PlaybackException) {
                crossfader.cancel()
                guard.onError(error)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    endedWithRepeatOne = exo.repeatMode == Player.REPEAT_MODE_ONE
                    guard.onEnded()
                    sleep.onPausedAtEnd()
                    queue.onEnded()
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) {
                    if (!focus.requestFor(true)) {
                        exo.playWhenReady = false
                        return
                    }
                    sleep.onStartedPlaying()
                } else {
                    if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) sleep.onPausedAtEnd()
                    episodes.save(exo.currentMediaItem, exo.currentPosition, tracker?.playedMs() ?: 0)
                    queue.saveState()
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                queue.onShuffleChanged(shuffleModeEnabled)
                refreshButtonsSoon()
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                queue.scheduleSave()
                refreshButtonsSoon()
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                queue.onTimelineChanged()
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                    queue.maybeExtend()
                    queue.scheduleSave()
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                PlaybackHub.audioSessionState.value = audioSessionId
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                quality.onTracks(exo, tracks)
            }
        }

    /** Tells the address cache about the current and next songs; lookups for other songs are cancelled. */
    private fun describeAround() {
        val ids = HashSet<String>()
        for (i in listOf(exo.currentMediaItemIndex, exo.nextMediaItemIndex)) {
            if (i == C.INDEX_UNSET || i !in 0 until exo.mediaItemCount) continue
            val it = exo.getMediaItemAt(i)
            ids += it.mediaId
            val m = it.mediaMetadata
            val names = m.extras?.getString(EXTRA_ARTIST_NAMES)?.split('\u001F') ?: m.artist?.toString()?.split(", ").orEmpty()
            graph.streams.describe(it.mediaId, m.title?.toString().orEmpty(), names.filter { n -> n.isNotBlank() }, it.durationSec)
        }
        graph.streams.retainOnly(ids)
    }

    private fun setAppVolume(v: Float) {
        mixer.app = v
        PlaybackHub.appVolumeState.value = mixer.app
        volumeSave?.cancel()
        volumeSave =
            scope.launch {
                delay(1_000)
                graph.prefs.put(PlaybackPrefs.AppVolume, mixer.app)
            }
    }

    // ---------------------------------------------------------------- session player

    /** What controllers (the app, notification, car, watch) talk to: user commands are noticed here. */
    private inner class SessionPlayer(p: ExoPlayer) : ForwardingPlayer(p) {
        private fun user() {
            guard.onUserAction()
            crossfader.cancel()
        }

        private fun userSeek() {
            user()
            guard.onUserSeek()
        }

        override fun play() {
            PlaybackHub.user(UserCommand.PLAY)
            user()
            if (exo.playbackState == Player.STATE_ENDED) exo.seekTo(queue.firstInPlayOrder(), 0)
            if (exo.playbackState == Player.STATE_IDLE && exo.mediaItemCount > 0) exo.prepare()
            super.play()
        }

        override fun pause() {
            PlaybackHub.user(UserCommand.PAUSE)
            user()
            focus.onUserPause()
            super.pause()
        }

        override fun setPlayWhenReady(playWhenReady: Boolean) = if (playWhenReady) play() else pause()

        override fun seekTo(positionMs: Long) {
            PlaybackHub.user(UserCommand.SEEK)
            userSeek()
            super.seekTo(positionMs)
        }

        override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
            PlaybackHub.user(UserCommand.SKIP)
            userSeek()
            queue.onUserPickedSong()
            super.seekTo(mediaItemIndex, positionMs)
        }

        override fun seekToDefaultPosition(mediaItemIndex: Int) {
            PlaybackHub.user(UserCommand.SKIP)
            userSeek()
            super.seekToDefaultPosition(mediaItemIndex)
        }

        override fun seekBack() {
            PlaybackHub.user(UserCommand.SEEK)
            userSeek()
            super.seekBack()
        }

        override fun seekForward() {
            PlaybackHub.user(UserCommand.SEEK)
            userSeek()
            super.seekForward()
        }

        override fun seekToPrevious() {
            PlaybackHub.user(UserCommand.SKIP)
            userSeek()
            super.seekToPrevious()
        }

        override fun seekToPreviousMediaItem() {
            PlaybackHub.user(UserCommand.SKIP)
            userSeek()
            super.seekToPreviousMediaItem()
        }

        /** Next also starts playback when the player is idle or ended. */
        override fun seekToNext() {
            PlaybackHub.user(UserCommand.SKIP)
            userSeek()
            val start = exo.playbackState == Player.STATE_IDLE || exo.playbackState == Player.STATE_ENDED
            super.seekToNext()
            if (start) {
                exo.prepare()
                exo.play()
            }
        }

        override fun seekToNextMediaItem() {
            PlaybackHub.user(UserCommand.SKIP)
            userSeek()
            val start = exo.playbackState == Player.STATE_IDLE || exo.playbackState == Player.STATE_ENDED
            super.seekToNextMediaItem()
            if (start) {
                exo.prepare()
                exo.play()
            }
        }

        override fun setMediaItems(mediaItems: MutableList<MediaItem>, resetPosition: Boolean) {
            PlaybackHub.user(UserCommand.NEW_QUEUE)
            queue.onUserPickedSong()
            user()
            super.setMediaItems(mediaItems, resetPosition)
        }

        override fun setMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long) {
            PlaybackHub.user(UserCommand.NEW_QUEUE)
            queue.onUserPickedSong()
            user()
            super.setMediaItems(mediaItems, startIndex, startPositionMs)
        }

        /** Controllers see and set the app's own volume, not the mixed one. */
        override fun getVolume(): Float = mixer.app

        override fun setVolume(volume: Float) = setAppVolume(volume)
    }

    // ---------------------------------------------------------------- session callback

    /** What a controller is: this app (same user id), the app's media notification, the car, or anything else ([ControllerPolicy]). */
    private fun roleOf(session: MediaSession, controller: MediaSession.ControllerInfo): ControllerPolicy.Role =
        ControllerPolicy.roleOf(
            sameUid = controller.uid == android.os.Process.myUid(),
            mediaNotification = session.isMediaNotificationController(controller),
            automotive = session.isAutomotiveController(controller),
            autoCompanion = session.isAutoCompanionController(controller),
        )

    private val callback =
        object : MediaLibrarySession.Callback {
            /**
             * Every controller connects (Bluetooth headsets, car stereos and other apps' media controls keep playing, pausing,
             * skipping and reading the song with the default player commands), but the custom commands (like on the user's
             * YouTube account, library, system volume, queue, sleep timer, radio) and the custom buttons go only to this
             * app, its own media notification and the car (Android Auto, Android Automotive). Security audit SEC-02.
             */
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                if (!ControllerPolicy.allowsCustomCommands(roleOf(session, controller))) {
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS)
                        .build()
                }
                val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                for (c in Cmd.ALL) commands.add(SessionCommand(c, Bundle.EMPTY))
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(commands.build())
                    .setMediaButtonPreferences(buttons())
                    .build()
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle,
            ): ListenableFuture<SessionResult> {
                // media3 already refuses a command that was not given at connect; this is the second lock (SEC-02)
                if (!ControllerPolicy.allowsCustomCommands(roleOf(session, controller))) {
                    Log.w(TAG, "custom command ${customCommand.customAction} refused for a controller that is not the app, its notification or the car")
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_PERMISSION_DENIED))
                }
                val extras = runCatching { handle(customCommand.customAction, args) }.onFailure { Log.w(TAG, "command ${customCommand.customAction} failed", it) }.getOrNull()
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, extras ?: Bundle.EMPTY))
            }

            override fun onAddMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: List<MediaItem>,
            ): ListenableFuture<List<MediaItem>> {
                val items = mediaItems.filter { it.mediaId.isNotEmpty() }
                if (items.isEmpty() && mediaItems.isNotEmpty()) return Futures.immediateFailedFuture(UnsupportedOperationException(NOTHING_PLAYABLE))
                return Futures.immediateFuture(items.map { it.playable() })
            }

            /** A request without song ids (a spoken search) is refused, so it never empties the queue. */
            override fun onSetMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: List<MediaItem>,
                startIndex: Int,
                startPositionMs: Long,
            ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                val items = mediaItems.filter { it.mediaId.isNotEmpty() }
                if (items.isEmpty() && mediaItems.isNotEmpty()) return Futures.immediateFailedFuture(UnsupportedOperationException(NOTHING_PLAYABLE))
                queue.onUserPickedSong()
                val all = items.size == mediaItems.size
                return Futures.immediateFuture(
                    MediaSession.MediaItemsWithStartPosition(items.map { it.playable() }, if (all) startIndex else 0, if (all) startPositionMs else C.TIME_UNSET),
                )
            }

            override fun onPlaybackResumption(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                isForPlayback: Boolean,
            ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                val f = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
                scope.launch {
                    val saved = runCatching { queue.savedForResumption() }.getOrNull()
                    if (saved == null) {
                        f.setException(UnsupportedOperationException("nothing to resume"))
                    } else {
                        f.set(MediaSession.MediaItemsWithStartPosition(saved.first, saved.second, saved.third))
                    }
                }
                return f
            }

            /**
             * An empty library: nothing is browsable (there is no car or assistant tree). Media3 answers the system
             * media controls' "recent" request itself (playback resumption); other browsers can still connect.
             */
            override fun onGetLibraryRoot(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                params: LibraryParams?,
            ): ListenableFuture<LibraryResult<MediaItem>> =
                Futures.immediateFuture(
                    LibraryResult.ofItem(
                        MediaItem.Builder()
                            .setMediaId(EMPTY_ROOT)
                            .setMediaMetadata(MediaMetadata.Builder().setIsBrowsable(true).setIsPlayable(false).build())
                            .build(),
                        params,
                    ),
                )

            override fun onGetChildren(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                parentId: String,
                page: Int,
                pageSize: Int,
                params: LibraryParams?,
            ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.of(), params))
        }

    // ---------------------------------------------------------------- commands

    private fun handle(action: String, args: Bundle): Bundle? {
        val ticket = args.getLong(Arg.TICKET, 0L)
        when (action) {
            Cmd.SET_QUEUE -> PlaybackHub.collect<QueueRequest>(ticket)?.let {
                PlaybackHub.user(UserCommand.NEW_QUEUE)
                guard.onUserAction()
                crossfader.cancel()
                queue.setQueue(it)
            }
            Cmd.ENQUEUE -> PlaybackHub.collect<List<MediaItem>>(ticket)?.let { queue.enqueue(it, args.getBoolean(Arg.NEXT)) }
            Cmd.REMOVE -> {
                val i = args.getInt(Arg.INDEX, -1)
                if (i == exo.currentMediaItemIndex) crossfader.cancel()
                return Bundle().apply { putBoolean(Arg.VALUE, queue.removeAt(i)) }
            }
            Cmd.REMOVE_MANY -> {
                val n = queue.removeMany(args.getIntArray(Arg.INDEX)?.toList().orEmpty())
                return Bundle().apply { putInt(Arg.COUNT, n) }
            }
            Cmd.UNDO_REMOVE -> queue.undoRemove()
            Cmd.MOVE -> queue.movePlayOrder(args.getInt(Arg.FROM), args.getInt(Arg.TO))
            Cmd.PLAY_NEXT_FROM_QUEUE -> queue.playNextFromQueue(args.getInt(Arg.INDEX, -1))
            Cmd.REMOVE_PLAYED -> return Bundle().apply { putInt(Arg.COUNT, queue.removePlayed()) }
            Cmd.CLEAR_QUEUE -> queue.clearQueue()
            Cmd.STOP_CLEAR -> {
                crossfader.cancel()
                queue.stopAndClear()
            }
            Cmd.RADIO_ITEM -> PlaybackHub.collect<MediaItem>(ticket)?.let {
                PlaybackHub.user(UserCommand.NEW_QUEUE)
                queue.startRadio(it)
            }
            CMD_START_RADIO -> args.getString(ARG_VIDEO_ID)?.let { id ->
                val cur = exo.currentMediaItem
                if (cur?.mediaId == id) queue.startRadio(cur) else queue.radioAfterCurrent(id)
            }
            Cmd.ACCEPT_SUGGESTION -> queue.acceptSuggestion(args.getInt(Arg.INDEX, -1), args.getBoolean(Arg.NEXT))
            Cmd.SLEEP_START -> sleep.start(args.getInt(Arg.MINUTES, graph.prefs.now(PlaybackPrefs.SleepDefaultMinutes)))
            Cmd.SLEEP_END_OF_SONG -> sleep.startEndOfSong()
            Cmd.SLEEP_CANCEL -> sleep.cancel()
            Cmd.APP_VOLUME -> setAppVolume(args.getFloat(Arg.VALUE, mixer.app))
            Cmd.SYSTEM_VOLUME -> systemVolume.setFraction(args.getFloat(Arg.VALUE, 0f))
            Cmd.RETRY -> guard.retryByUser()
            Cmd.SKIP -> {
                PlaybackHub.user(UserCommand.SKIP)
                guard.onUserAction()
                if (exo.hasNextMediaItem()) {
                    exo.seekToNextMediaItem()
                    exo.prepare()
                    exo.play()
                }
            }
            Cmd.TOGGLE_SHUFFLE -> exo.shuffleModeEnabled = !exo.shuffleModeEnabled
            Cmd.CYCLE_REPEAT ->
                exo.repeatMode =
                    when (exo.repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
            Cmd.TOGGLE_LIKE -> exo.currentMediaItem?.let { toggleLike(it) }
            Cmd.TOGGLE_LIBRARY -> exo.currentMediaItem?.let { toggleLibrary(it) }
            Cmd.RADIO_CURRENT -> exo.currentMediaItem?.let {
                PlaybackHub.user(UserCommand.NEW_QUEUE)
                queue.startRadio(it)
            }
            Cmd.RELOAD -> exo.currentMediaItem?.let { guard.reloadFresh(it.mediaId) }
        }
        return null
    }

    private fun toggleLike(item: MediaItem) {
        scope.launch {
            val now = System.currentTimeMillis()
            val nowLiked =
                withContext(Dispatchers.IO) {
                    val dao = graph.db.songs()
                    val s = dao.get(item.mediaId)
                    val like = s?.likedAt == null
                    if (s == null) dao.upsert(item.toSongEntity().copy(likedAt = now)) else dao.setLiked(item.mediaId, if (like) now else null)
                    like
                }
            liked = nowLiked
            refreshButtonsSoon(immediate = true)
            if (!item.isLocal) runCatching { Account.active?.setLiked(item.mediaId, nowLiked) }
        }
    }

    private fun toggleLibrary(item: MediaItem) {
        scope.launch(Dispatchers.IO) {
            val dao = graph.db.songs()
            val s = dao.get(item.mediaId)
            val now = System.currentTimeMillis()
            if (s == null) dao.upsert(item.toSongEntity().copy(addedAt = now)) else dao.setAdded(item.mediaId, if (s.addedAt == null) now else null)
        }
    }

    // ---------------------------------------------------------------- notification buttons

    /**
     * Four custom buttons after previous / play-pause / next (FEATURES 31): shuffle, like, repeat, start radio.
     * They refresh on song change (1 s debounce), shuffle, repeat and like changes.
     */
    private fun buttons(): List<CommandButton> {
        val has = runCatching { exo.currentMediaItem != null }.getOrDefault(false)
        val shuffle = runCatching { exo.shuffleModeEnabled }.getOrDefault(false)
        val repeat = runCatching { exo.repeatMode }.getOrDefault(Player.REPEAT_MODE_OFF)
        fun button(icon: Int, res: Int, name: Int, cmd: String, enabled: Boolean = true) =
            CommandButton.Builder(icon)
                .setCustomIconResId(res)
                .setDisplayName(getString(name))
                .setSessionCommand(SessionCommand(cmd, Bundle.EMPTY))
                .setEnabled(enabled)
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build()
        return listOf(
            button(
                if (shuffle) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF,
                if (shuffle) R.drawable.playback_ic_shuffle_on else R.drawable.playback_ic_shuffle,
                if (shuffle) R.string.playback_button_shuffle_off else R.string.playback_button_shuffle_on,
                Cmd.TOGGLE_SHUFFLE,
            ),
            button(
                if (liked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED,
                if (liked) R.drawable.playback_ic_heart_filled else R.drawable.playback_ic_heart,
                if (liked) R.string.playback_button_unlike else R.string.playback_button_like,
                Cmd.TOGGLE_LIKE,
                enabled = has,
            ),
            button(
                when (repeat) {
                    Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE
                    Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL
                    else -> CommandButton.ICON_REPEAT_OFF
                },
                when (repeat) {
                    Player.REPEAT_MODE_ONE -> R.drawable.playback_ic_repeat_one
                    Player.REPEAT_MODE_ALL -> R.drawable.playback_ic_repeat
                    else -> R.drawable.playback_ic_repeat_off
                },
                when (repeat) {
                    Player.REPEAT_MODE_ONE -> R.string.playback_button_repeat_one
                    Player.REPEAT_MODE_ALL -> R.string.playback_button_repeat_all
                    else -> R.string.playback_button_repeat_off
                },
                Cmd.CYCLE_REPEAT,
            ),
            button(CommandButton.ICON_RADIO, R.drawable.playback_ic_radio, R.string.playback_button_radio, Cmd.RADIO_CURRENT, enabled = has),
        )
    }

    private fun refreshButtonsSoon(likeChanged: Boolean = false, immediate: Boolean = false) {
        if (likeChanged) watchLike()
        buttonJob?.cancel()
        buttonJob =
            scope.launch {
                if (!immediate) delay(if (likeChanged) 1_000 else 150)
                session?.setMediaButtonPreferences(buttons())
            }
    }

    private fun watchLike() {
        likeJob?.cancel()
        val id = exo.currentMediaItem?.mediaId ?: return
        likeJob =
            scope.launch {
                graph.db.songs().observe(id).map { it?.likedAt != null }.distinctUntilChanged().collect { l ->
                    if (l != liked) {
                        liked = l
                        refreshButtonsSoon(immediate = true)
                    }
                }
            }
    }

    // ---------------------------------------------------------------- service lifecycle

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_ALARM) {
            showFallbackForeground()
            // the service is exported (media apps bind it): the extras are read without ever throwing on a hostile Bundle (SEC-12)
            val playlist = SafeIntent.string(intent, EXTRA_PLAYLIST)
            if (playlist != null) playAlarm(playlist, SafeIntent.bool(intent, EXTRA_RANDOM))
            return START_NOT_STICKY
        }
        return try {
            super.onStartCommand(intent, flags, startId)
        } catch (e: Exception) {
            // a command reached a service that is not ready: stop quietly instead of crashing
            Log.w(TAG, "start command failed", e)
            if (exo.mediaItemCount == 0) stopSelf()
            START_NOT_STICKY
        }
    }

    /** The music alarm: current playback stops, the playlist plays (titled with its name) from the first song. */
    private fun playAlarm(playlistId: String, random: Boolean) {
        scope.launch {
            val loaded =
                runCatching {
                    withContext(Dispatchers.IO) {
                        val pl = graph.db.playlists().get(playlistId)
                        val songs = graph.db.playlists().songs(playlistId).first()
                        pl to songs
                    }
                }.getOrNull()
            val songs = loaded?.second.orEmpty()
            if (songs.isEmpty()) {
                hideFallback()
                if (exo.mediaItemCount == 0) stopSelf()
                return@launch
            }
            val items = songs.map { it.toMediaItem() }
            val ordered =
                if (random) {
                    val r = items.indices.random()
                    listOf(items[r]) + items.filterIndexed { i, _ -> i != r }
                } else {
                    items
                }
            exo.stop()
            guard.onUserAction()
            queue.setQueue(QueueRequest(ordered, 0, title = loaded?.first?.title, shuffle = false))
            delay(3_000)
            hideFallback()
        }
    }

    private fun showFallbackForeground() {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.playback_channel_name), NotificationManager.IMPORTANCE_LOW))
            }
            val n =
                NotificationCompat.Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(getString(R.string.app_name))
                    .setContentText(getString(R.string.playback_alarm_starting))
                    .setOngoing(true)
                    .setSilent(true)
                    .build()
            if (Build.VERSION.SDK_INT >= 29) startForeground(FALLBACK_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(FALLBACK_ID, n)
            fallbackShown = true
        }.onFailure { Log.w(TAG, "fallback foreground refused", it) }
    }

    private fun hideFallback() {
        if (!fallbackShown) return
        fallbackShown = false
        runCatching { getSystemService(NotificationManager::class.java).cancel(FALLBACK_ID) }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (graph.prefs.now(PlaybackPrefs.StopOnTaskClear)) {
            queue.saveNow(sync = true)
            pauseAllPlayersAndStopSelf()
            return
        }
        if (!exo.playWhenReady || exo.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        runCatching { queue.saveNow(sync = true) }
        runCatching { episodes.save(exo.currentMediaItem, exo.currentPosition, tracker?.playedMs() ?: 0) }
        tracker?.flush()
        for (p in plugins) runCatching { p.onPlayerReleased() }
        PlaybackHub.service = null
        runCatching { crossfader.stop() }
        runCatching { systemVolume.stop() }
        runCatching { outputs.stop() }
        runCatching { focus.abandon() }
        PlaybackHub.serviceReady.value = false
        runCatching { quality.clear() }
        scope.cancel()
        session?.release()
        session = null
        exo.release()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AuvalysPlayback"
        const val CHANNEL = "playback"
        private const val FALLBACK_ID = 4711
        private const val ACTION_ALARM = "com.auvalys.music.action.PLAY_ALARM"
        private const val EXTRA_PLAYLIST = "playlist_id"
        private const val EXTRA_RANDOM = "random"
        private const val EXTRA_ALARM = "alarm_id"
        private const val EMPTY_ROOT = "root"
        private const val NOTHING_PLAYABLE = "no song id"

        /** Starts a music alarm: the playlist replaces the queue and plays. Safe to call from a receiver. */
        fun startAlarm(context: Context, playlistId: String, random: Boolean, alarmId: String) {
            val i =
                Intent(context, PlaybackService::class.java)
                    .setAction(ACTION_ALARM)
                    .putExtra(EXTRA_PLAYLIST, playlistId)
                    .putExtra(EXTRA_RANDOM, random)
                    .putExtra(EXTRA_ALARM, alarmId)
            runCatching { ContextCompat.startForegroundService(context, i) }.onFailure { Log.w(TAG, "alarm start refused", it) }
        }
    }
}
