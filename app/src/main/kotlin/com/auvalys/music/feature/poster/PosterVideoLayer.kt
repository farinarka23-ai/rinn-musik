package com.auvalys.music.feature.poster

import android.graphics.Matrix
import android.net.Uri
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.auvalys.music.feature.poster.motion.MotionPreview
import com.auvalys.music.feature.poster.render.PosterRenderer

/**
 * The editor's video under the moving preview (FEATURES.md 22.12): the poster's part of the video plays silently in a
 * loop, placed like the photo (size, shift, turn, mirror) and breathing with the background of the frame on top. The
 * player lives only while the moving preview shows; the export reads the video itself.
 */
@OptIn(UnstableApi::class)
@Composable
fun PosterVideoLayer(vm: PosterViewModel, video: PosterVideo, frame: MotionPreview.Frame, viewScale: Float, modifier: Modifier) {
    val context = LocalContext.current
    val lengthMs = frame.lengthMs
    val enhance = vm.doc.photo.enhance
    val player =
        remember(video.uri, video.startMs, lengthMs, enhance) {
            ExoPlayer.Builder(context).build().apply {
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                // the enhance on the graphics chip (FEATURES.md 22.13); a phone that cannot plays the video plain
                com.auvalys.music.feature.poster.enhance.EnhanceGl.attach(this, enhance)
                setMediaItem(
                    MediaItem.Builder()
                        .setUri(Uri.parse(video.uri))
                        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(video.startMs).setEndPositionMs(video.startMs + lengthMs).build())
                        .build(),
                )
                prepare()
                playWhenReady = true
            }
        }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(player, lifecycle) {
        val watch = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) player.pause() else if (e == Lifecycle.Event.ON_START) player.play()
        }
        lifecycle.addObserver(watch)
        onDispose {
            lifecycle.removeObserver(watch)
            player.release()
        }
    }
    val doc = vm.doc
    val pose = frame.pose
    val placer = remember { PosterRenderer() }
    AndroidView(
        factory = { ctx -> TextureView(ctx) },
        update = { tv ->
            // the view outlives a player made for another part of the video: hand it to the current one
            if (tv.tag !== player) {
                tv.tag = player
                player.setVideoTextureView(tv)
            }
            if (tv.width > 0 && tv.height > 0) {
                // the view stretches the video over itself: undo that, then place it like the photo, with the drift
                val m = Matrix()
                m.setScale(video.width / tv.width.toFloat(), video.height / tv.height.toFloat())
                m.postConcat(placer.photoMatrix(doc, video.width, video.height, video.width, video.height))
                if (!pose.still) {
                    m.postTranslate(-pose.bgCx, -pose.bgCy)
                    m.postScale(pose.bgZoom, pose.bgZoom)
                    m.postTranslate(pose.bgCx + pose.bgDx, pose.bgCy + pose.bgDy)
                }
                m.postScale(viewScale, viewScale)
                tv.setTransform(m)
            }
        },
        modifier = modifier,
    )
}
