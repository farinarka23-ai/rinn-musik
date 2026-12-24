package com.auvalys.music.feature.canvas

import android.view.TextureView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
import coil3.request.crossfade
import com.auvalys.music.core.feature.LocalPlayerSheet
import com.auvalys.music.feature.spotify.SpotifyFeature
import com.auvalys.music.graph
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.io.File

/**
 * The full player's cover with the animated cover over it (FEATURES 20): looked up only once the cover has been on
 * screen for 600 ms; the clip fades in after its first frame (700 ms, 160 ms on resume), is centre-cropped, muted and
 * loops; it plays only while music plays and the app is in front; a clip that fails is deleted and the cover stays.
 * In the full player it shows only while the sheet rests open: while the sheet moves (and the flying cover travels)
 * the still cover is drawn and the clip is paused.
 */
@Composable
fun AnimatedArtwork(
    item: MediaItem?,
    modifier: Modifier,
    owner: String = OWNER_PLAYER,
    // the player clips it itself (square full-bleed cover, 32 dp card); no fill while loading
    shape: Shape = androidx.compose.ui.graphics.RectangleShape,
) {
    val context = LocalContext.current
    val request = remember(item?.mediaMetadata?.artworkUri) { coil3.request.ImageRequest.Builder(context).data(item?.mediaMetadata?.artworkUri).crossfade(180).build() }
    Box(modifier.clip(shape).then(if (shape == androidx.compose.ui.graphics.RectangleShape) Modifier else Modifier.background(Au.colors.surfaceHigh))) {
        AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        if (item != null) MotionLayer(item, owner)
    }
}

const val OWNER_PLAYER = "player"
const val OWNER_AMBIENT = "ambient"

@Composable
private fun MotionLayer(item: MediaItem, owner: String) {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val enabled = com.auvalys.music.feature.performance.PerfMode.current.animatedCovers
    val spotifyOn by prefs.state(CanvasPrefs.Spotify)
    val video by CanvasHooks.videoModeActive.collectAsState()
    if (!enabled || video) return
    if (AnimatedCovers.songOf(item) == null) return // podcast episodes, phone files

    val connected by SpotifyFeature.connected.collectAsState()
    // inside the full player the clip shows and plays only while the sheet rests open; while it moves the still cover
    // shows, nothing is looked up, created or decoded (elsewhere, e.g. ambient mode, it is always "at rest"); while the
    // player is hidden the clip is parked: paused, its decoder stopped 8 s later and its player dropped 90 s later, but
    // the view keeps its surface (taking the surface away blocks the main thread right after a close)
    val sheet = LocalPlayerSheet.current
    val hidden = sheet?.hidden?.value == true
    val atRest = sheet?.atRest?.value ?: true
    var clip by remember(item.mediaId) { mutableStateOf<File?>(null) }
    LaunchedEffect(item.mediaId) {
        // the cover is really on screen: the sheet rests open, then 600 ms
        if (sheet != null) snapshotFlow { sheet.atRest.value }.first { it }
        delay(600)
        clip = CanvasFeature.covers.clipFor(item, allowSpotify = spotifyOn && connected)
    }
    val file = clip ?: return
    // the decoder and its view are first made while the sheet rests (not when a close has just started)
    val made = remember(file) { booleanArrayOf(false) }
    if (atRest) made[0] = true
    if (!made[0]) return

    val playing by CanvasFeature.musicPlaying.collectAsState()
    val ambient by CanvasHooks.ambientVisible.collectAsState()
    var inFront by remember { mutableStateOf(true) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        inFront = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        val obs = LifecycleEventObserver { _, _ -> inFront = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    // while ambient mode is visible the full player's clip pauses behind it; it also pauses while the sheet moves
    val active = playing && inFront && !(owner == OWNER_PLAYER && ambient) && atRest

    val alpha = remember(file) { Animatable(0f) }
    val clipPlayer = remember(owner) { ClipPlayers.get(context, owner) }
    var view by remember { mutableStateOf<TextureView?>(null) }
    // the first frame of this clip is on the view (resumed = a kept decoder showed it again)
    var firstFrame by remember(file) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(firstFrame, atRest) {
        val resumed = firstFrame ?: return@LaunchedEffect
        if (atRest) {
            alpha.animateTo(1f, tween(if (resumed) 160 else 700))
        } else if (sheet != null) {
            // the sheet left: the clip fades with the first tenth of the travel (below), then waits hidden for the
            // next arrival, which fades it in again
            snapshotFlow { sheet.progress() < 0.9f }.first { it }
            alpha.snapTo(0f)
            // the next arrival shows a frame that was decoded already: the short fade
            firstFrame = true
        }
    }

    AndroidView(
        modifier =
            Modifier.fillMaxSize().graphicsLayer {
                // on the way out the still cover takes over within the first tenth of the travel
                val leave = if (sheet == null) 1f else ((sheet.progress() - 0.9f) / 0.1f).coerceIn(0f, 1f)
                this.alpha = alpha.value * leave
            },
        factory = { ctx -> TextureView(ctx).also { view = it } },
    )
    val tv = view
    if (tv != null) {
        DisposableEffect(tv, file) {
            clipPlayer.onFirstFrame = { resumed -> firstFrame = resumed }
            clipPlayer.onError = {
                CanvasFeature.covers.forget(item, file)
                clip = null
            }
            onDispose {
                clipPlayer.onFirstFrame = null
                clipPlayer.onError = null
                clipPlayer.hide(tv)
            }
        }
        LaunchedEffect(tv, file, hidden, atRest, active) {
            when {
                hidden -> clipPlayer.park()
                // at rest: (re)attached and resumed; cheap when it is the same view and player
                atRest -> {
                    clipPlayer.show(file, tv)
                    clipPlayer.setActive(active)
                }
                else -> clipPlayer.setActive(false)
            }
        }
    }
}
