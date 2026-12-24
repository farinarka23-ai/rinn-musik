package com.auvalys.music.ui.player

import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import coil3.compose.AsyncImage
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.canvas.CanvasHooks
import com.auvalys.music.feature.playback.PlaybackPrefs
import com.auvalys.music.graph
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.playback.RangedDataSource
import com.auvalys.music.playback.VideoFinder
import com.auvalys.music.playback.VideoLookup
import com.auvalys.music.playback.VideoTarget
import com.auvalys.music.playback.isVideoSong
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.GlassKind
import com.auvalys.music.ui.theme.glass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Video mode (FEATURES 14.9, spec 7B.5.6): the "Audio | Video" pill chooses whether the cover area shows the song's
 * music video. The audio always plays from the queue entry; the video (the song itself when it is a video, else its
 * music video found by [VideoFinder]) plays muted beside it in its own small player, kept in step with the audio
 * (the audio is master). One decoder at a time: animated covers step aside meanwhile.
 */
object VideoMode {
    private const val KEEP = 64
    private const val ONCE_FOR_MS = 5 * 60_000L

    /** The pill's choice per song (the last 64), true = Video. */
    private val choices = mutableStateMapOf<String, Boolean>()
    private val order = ArrayDeque<String>()

    /** "Play video automatically from Video results": songs to open in video once, with the time the request ends. */
    private val once = HashMap<String, Long>()

    /** Looking up or preparing the video of the current song. */
    var busy by mutableStateOf(false)

    /** Video wanted for [mediaId]: the song's own choice, a pending Video-result request, else [default]. */
    fun isVideo(mediaId: String, default: Boolean): Boolean {
        choices[mediaId]?.let { return it }
        val until = synchronized(once) { once[mediaId] }
        if (until != null && until > System.currentTimeMillis()) return true
        return default
    }

    /** Video was asked for this song itself (a tap or a Video result), not only by the stored default. */
    fun askedFor(mediaId: String): Boolean = choices[mediaId] == true

    /** The song became current: a pending Video-result request turns into its choice (once). */
    fun consumeRequest(mediaId: String) {
        val until = synchronized(once) { once.remove(mediaId) } ?: return
        if (until > System.currentTimeMillis() && choices[mediaId] == null) remember(mediaId, true)
    }

    /** A tap on the pill: the choice for this song, and the default for later songs. */
    fun choose(graph: AppGraph, mediaId: String, video: Boolean) {
        remember(mediaId, video)
        graph.prefs.put(PlaybackPrefs.VideoDefault, video)
    }

    /** The song is not played as video (no usable video, or it failed); the stored default stays. */
    fun audioFor(mediaId: String) = remember(mediaId, false)

    /** A Videos-filter search result was tapped: open it in video once if it starts within 5 minutes. */
    fun requestOnce(mediaId: String) {
        synchronized(once) {
            val now = System.currentTimeMillis()
            once.entries.removeAll { it.value < now }
            once[mediaId] = now + ONCE_FOR_MS
        }
    }

    private fun remember(mediaId: String, video: Boolean) {
        choices[mediaId] = video
        order.remove(mediaId)
        order.addLast(mediaId)
        while (order.size > KEEP) choices.remove(order.removeFirst())
    }
}

/**
 * The "Audio | Video" pill (7B.5.6): a 168 x 48 dp touch box with 6 dp bottom padding around a 168 x 36 dp capsule with
 * 3 dp inner padding and a sliding half-width puck (spring 0.72 / 1500). Over the full-bleed cover the track is control
 * glass and the puck white 14 % with a 0.8 dp white 12 % border (dark) or surface-1 with a 3 dp shadow (light); over a
 * card the track is black 38 % with a 0.8 dp white 22 % border and the puck white 26 %. Shown for YouTube songs that
 * are videos or whose music video was found; while the search runs (it starts only here, so only while the player is
 * open) the Video side shows a small spinner, and the pill disappears when nothing is found.
 */
@Composable
internal fun VideoPill(player: PlayerConnection, overCover: Boolean, modifier: Modifier = Modifier) {
    val item = player.current ?: return
    if (!VideoFinder.eligible(item)) return
    val graph = LocalContext.current.graph
    // "Mode video" (Pemutar dan audio, default on)
    val enabled by graph.prefs.state(PlaybackPrefs.VideoMode)
    if (!enabled) return
    val default by graph.prefs.state(PlaybackPrefs.VideoDefault)
    LaunchedEffect(item.mediaId) {
        VideoMode.consumeRequest(item.mediaId)
        if (!item.isVideoSong) VideoFinder.find(graph, item)
    }
    val lookup = if (item.isVideoSong) VideoLookup.FOUND else VideoFinder.lookups[item.mediaId]
    if (lookup == VideoLookup.NONE || lookup == null) return
    val searching = lookup == VideoLookup.SEARCHING
    val c = Au.colors
    val glass = Au.look.glass
    val video = VideoMode.isVideo(item.mediaId, default)
    val puck = remember { Animatable(if (video) 1f else 0f) }
    LaunchedEffect(video) { puck.animateTo(if (video) 1f else 0f, spring(dampingRatio = 0.72f, stiffness = 1500f)) }
    val density = LocalDensity.current
    Box(modifier.size(168.dp, 48.dp).padding(bottom = 6.dp), contentAlignment = Alignment.BottomCenter) {
        val track = RoundedCornerShape(50)
        Box(
            Modifier
                .size(168.dp, 36.dp)
                .then(
                    if (overCover) Modifier.clip(track).background(Color.Black.copy(alpha = 0.38f)).border(0.8.dp, Color.White.copy(alpha = 0.22f), track)
                    else if (glass) Modifier.glass(track, GlassKind.CONTROL)
                    else Modifier.clip(track).background(c.surfaceHigh),
                )
                .padding(3.dp),
        ) {
            // the puck
            Box(
                Modifier
                    .offset { IntOffset((with(density) { 81.dp.toPx() } * puck.value).roundToInt(), 0) }
                    .width(81.dp)
                    .fillMaxHeight()
                    .then(
                        when {
                            overCover -> Modifier.clip(track).background(Color.White.copy(alpha = 0.26f)).border(0.8.dp, Color.White.copy(alpha = 0.30f), track)
                            c.dark -> Modifier.clip(track).background(Color.White.copy(alpha = 0.14f)).border(0.8.dp, Color.White.copy(alpha = 0.12f), track)
                            else -> Modifier.shadow(3.dp, track, ambientColor = Color.Black.copy(alpha = 0.08f), spotColor = Color.Black.copy(alpha = 0.14f)).clip(track).background(c.surface)
                        },
                    ),
            )
            Row(Modifier.fillMaxSize()) {
                PillLabel(stringResource(R.string.core_audio), selected = !video, overCover = overCover, busy = false) { VideoMode.choose(graph, item.mediaId, false) }
                PillLabel(stringResource(R.string.core_video), selected = video, overCover = overCover, busy = searching || (video && VideoMode.busy)) {
                    VideoMode.choose(graph, item.mediaId, true)
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.PillLabel(text: String, selected: Boolean, overCover: Boolean, busy: Boolean, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    val color =
        if (overCover) (if (selected) Color.White else Color.White.copy(alpha = 0.72f))
        else (if (selected) c.text else c.muted)
    Box(
        Modifier.weight(1f).fillMaxHeight().clickable(interactions, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // press feedback: a 30 dp capsule, not the whole touch box
        Box(Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape(50)).indication(interactions, ripple()))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                CircularProgressIndicator(color = color, strokeWidth = 1.5.dp, modifier = Modifier.size(11.dp))
                Spacer(Modifier.width(5.dp))
            }
            Text(text, style = Au.type.chip.copy(fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium), color = color, maxLines = 1)
        }
    }
}

/** A resolved video stream: its address, the user agent its bytes need, and how song time maps to it. */
private class VideoStream(val url: String, val userAgent: String, val target: VideoTarget)

/**
 * The video over the current cover while video mode is on: the blurred cover (scale 1.3) on black under a black 22 %
 * veil, and the whole picture letterboxed (16:9 until known) between (status bar + 72 dp) and 56 dp above the bottom;
 * it fades in 300 ms after the first frame. The video player exists only while this is on screen and the app is in
 * front; in the background it pauses and is released after 3 s, and it is rebuilt at the audio position on return.
 * A song without a usable video turns back to Audio with a short message.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoLayer(player: PlayerConnection, item: MediaItem?, modifier: Modifier) {
    val context = LocalContext.current
    val graph = context.graph
    val enabled by graph.prefs.state(PlaybackPrefs.VideoMode)
    val default by graph.prefs.state(PlaybackPrefs.VideoDefault)
    val wanted = item != null && enabled && VideoFinder.eligible(item) && VideoMode.isVideo(item.mediaId, default)
    if (item == null || !wanted) {
        LaunchedEffect(Unit) {
            CanvasHooks.videoModeActive.value = false
            VideoMode.busy = false
        }
        return
    }
    val scope = rememberCoroutineScope()
    val alpha = remember(item.mediaId) { Animatable(0f) }
    var stream by remember(item.mediaId) { mutableStateOf<VideoStream?>(null) }
    var attempt by remember(item.mediaId) { mutableIntStateOf(0) }
    var view by remember { mutableStateOf<TextureView?>(null) }
    var size by remember { mutableStateOf(VideoSize.UNKNOWN) }

    // in front (started) or not; the video player is dropped 3 s after the app left the screen
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var front by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    var alive by remember { mutableStateOf(front) }
    DisposableEffect(lifecycle) {
        val obs =
            LifecycleEventObserver { _, e ->
                when (e) {
                    Lifecycle.Event.ON_START -> {
                        front = true
                        alive = true
                    }
                    Lifecycle.Event.ON_STOP -> front = false
                    else -> {}
                }
            }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(front) {
        if (!front) {
            delay(3_000)
            alive = false
        }
    }

    fun giveUp(missing: Boolean) {
        // "no video" is only worth a message when video was asked for this song (not just the stored default)
        val asked = VideoMode.askedFor(item.mediaId)
        VideoFinder.markUnusable(item.mediaId)
        VideoMode.audioFor(item.mediaId)
        if (!missing || asked) Toasts.show(context.getString(if (missing) R.string.core_video_missing else R.string.core_video_failed))
    }

    LaunchedEffect(item.mediaId, attempt) {
        VideoMode.busy = true
        CanvasHooks.videoModeActive.value = true
        try {
            val target = VideoFinder.find(graph, item)
            if (target == null) {
                giveUp(missing = true)
                return@LaunchedEffect
            }
            val found = graph.youtube.videoStream(target.videoId, VideoFinder.maxHeight(context, graph))
            if (found == null) {
                giveUp(missing = true)
            } else {
                stream = VideoStream(found.first.url, found.second, target)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            android.util.Log.w("AuvalysVideo", "video stream of ${item.mediaId} failed", e)
            if (attempt < 2) {
                delay(if (attempt == 0) 1_000 else 3_000)
                attempt++
            } else {
                giveUp(missing = false)
            }
        } finally {
            if (stream == null) VideoMode.busy = false
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            CanvasHooks.videoModeActive.value = false
            VideoMode.busy = false
        }
    }

    val s = stream
    if (s == null || !alive) return
    val exo =
        remember(s) {
            val http = OkHttpDataSource.Factory(graph.http).setUserAgent(s.userAgent)
            // video buffer 6-14 s, start after 0.8 s (1.5 s after a stall), at most 8 MB
            val load =
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(6_000, 14_000, 800, 1_500)
                    .setTargetBufferBytes(8 * 1024 * 1024)
                    .setPrioritizeTimeOverSizeThresholds(false)
                    .build()
            ExoPlayer.Builder(context.applicationContext)
                .setMediaSourceFactory(DefaultMediaSourceFactory(RangedDataSource.Factory(http)))
                .setLoadControl(load)
                .build()
                .apply {
                    volume = 0f
                    trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                    setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
                    setMediaItem(MediaItem.fromUri(s.url), s.target.videoMs(player.positionMs()))
                    prepare()
                }
        }
    DisposableEffect(exo) {
        val l =
            object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    VideoMode.busy = false
                    scope.launch { alpha.animateTo(1f, tween(300)) }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    size = videoSize
                }

                override fun onPlayerError(error: PlaybackException) {
                    android.util.Log.w("AuvalysVideo", "video player of ${item.mediaId} failed: ${error.errorCodeName}", error)
                    // a fresh address once or twice (they expire or get refused), then back to audio
                    if (attempt < 2) {
                        stream = null
                        scope.launch {
                            delay(if (attempt == 0) 1_000 else 3_000)
                            attempt++
                        }
                    } else {
                        giveUp(missing = false)
                    }
                }
            }
        exo.addListener(l)
        onDispose {
            exo.removeListener(l)
            exo.release()
        }
    }
    // keep the picture in step with the sound (the audio is master): every 250 ms while playing, 1 s while paused
    LaunchedEffect(exo, player) {
        var lastJump = 0L
        var waitingSince = 0L
        while (isActive) {
            val playing = player.isPlaying
            if (front) {
                val want = s.target.videoMs(player.positionMs())
                val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 }
                val now = System.currentTimeMillis()
                val ready = exo.playbackState == Player.STATE_READY
                val base = player.speed.coerceIn(0.25f, 2f)
                // hold the last frame near the video's end
                val atEnd = dur != null && want >= dur - 200
                exo.playWhenReady = playing && !atEnd
                if (dur != null && atEnd) {
                    if (exo.currentPosition < dur - 400) exo.seekTo(dur - 200)
                } else {
                    val err = exo.currentPosition - want
                    when {
                        !playing -> {
                            if (abs(err) > 250) exo.seekTo(want)
                            if (exo.playbackParameters.speed != base) exo.playbackParameters = PlaybackParameters(base)
                        }
                        abs(err) > 350 -> {
                            if (now - lastJump > (if (ready) 1_500 else 4_000)) {
                                // land a little ahead while it buffers, so it catches up with the audio
                                exo.seekTo(want + if (ready) 0 else 300)
                                lastJump = now
                            }
                            if (exo.playbackParameters.speed != base) exo.playbackParameters = PlaybackParameters(base)
                        }
                        abs(err) > 100 -> {
                            // 5-10 % faster or slower until it lines up
                            val k = 0.05f + 0.05f * ((abs(err) - 100) / 250f)
                            exo.playbackParameters = PlaybackParameters(base * if (err < 0) 1f + k else 1f - k)
                        }
                        exo.playbackParameters.speed != base -> exo.playbackParameters = PlaybackParameters(base)
                    }
                    // a video that stays unready for 20 s while the audio plays counts as stalled
                    if (playing && !ready) {
                        if (waitingSince == 0L) waitingSince = now
                        if (now - waitingSince > 20_000) {
                            android.util.Log.w("AuvalysVideo", "video of ${item.mediaId} stalled")
                            giveUp(missing = false)
                            break
                        }
                    } else {
                        waitingSince = 0L
                    }
                }
            } else {
                exo.playWhenReady = false
            }
            delay(if (playing) 250 else 1_000)
        }
    }

    Box(modifier.graphicsLayer { this.alpha = alpha.value }) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        AsyncImage(item.mediaMetadata.artworkUri, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = 1.3f; scaleY = 1.3f }.blur(40.dp))
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.22f)))
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // inside the square cover card: the whole card; over the full-screen cover: between the header and the pill
            val fullScreen = abs((maxHeight - maxWidth).value) > 4f
            val top = if (fullScreen) with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() } + 72.dp else 0.dp
            val room = (maxHeight - top - if (fullScreen) 56.dp else 0.dp).coerceAtLeast(0.dp)
            val ratio = if (size.width > 0 && size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 16f / 9f
            val w = minOf(maxWidth, room * ratio)
            val h = w / ratio
            Box(Modifier.fillMaxWidth().padding(top = top).height(room), contentAlignment = Alignment.Center) {
                AndroidView(
                    factory = { ctx -> TextureView(ctx).also { view = it } },
                    modifier = Modifier.size(w, h),
                )
            }
        }
    }
    val tv = view
    if (tv != null) {
        DisposableEffect(tv, exo) {
            exo.setVideoTextureView(tv)
            onDispose { exo.clearVideoTextureView(tv) }
        }
    }
}
