package com.auvalys.music.feature.canvas

import android.content.Context
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import java.io.File

/**
 * One silent looping clip player per screen that shows animated covers ("player", "ambient": a second screen showing
 * the same clip gets its own player). Main thread only. A short hide only pauses; the decoder is released 8 s after
 * the cover is hidden; the player itself is kept 90 s so reopening continues where it was.
 */
internal class ClipPlayer(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    var player: ExoPlayer? = null
        private set
    var file: File? = null
        private set
    private var lastPos = 0L
    private var view: TextureView? = null

    /** Views that already carry the crop listener. */
    private val cropped = java.util.WeakHashMap<TextureView, Boolean>()
    private var size: VideoSize = VideoSize.UNKNOWN

    /** Called when the first frame of the current clip was drawn; [resumed] = the same clip shown again. */
    var onFirstFrame: ((resumed: Boolean) -> Unit)? = null
    var onError: (() -> Unit)? = null
    private var shownBefore = false

    private val stopDecoder = Runnable {
        player?.let {
            lastPos = it.currentPosition
            it.stop()
        }
    }
    private val releaseAll = Runnable { release() }

    private val listener =
        object : Player.Listener {
            override fun onRenderedFirstFrame() {
                onFirstFrame?.invoke(shownBefore)
                shownBefore = true
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                size = videoSize
                view?.let(::crop)
            }

            override fun onPlayerError(error: PlaybackException) {
                onError?.invoke()
            }
        }

    /** Shows [clip] on [tv]; reuses the player and continues the clip if it is the same file. */
    fun show(clip: File, tv: TextureView) {
        main.removeCallbacks(stopDecoder)
        main.removeCallbacks(releaseAll)
        val p = player ?: create().also { player = it }
        if (file != clip) {
            file = clip
            shownBefore = false
            lastPos = 0L
            size = VideoSize.UNKNOWN
            p.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(clip)))
            p.prepare()
        } else if (p.playbackState == Player.STATE_IDLE) {
            p.prepare()
            p.seekTo(lastPos)
        }
        if (view !== tv) {
            view?.let { p.clearVideoTextureView(it) }
            view = tv
            p.setVideoTextureView(tv)
            // one crop listener per view (a view can be shown again after its player was dropped)
            if (cropped.put(tv, true) == null) tv.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> crop(v as TextureView) }
        }
        crop(tv)
    }

    fun setActive(active: Boolean) {
        player?.playWhenReady = active
    }

    /**
     * The cover is hidden but its view stays (the full player hidden under the mini player): pause now, stop the
     * decoder 8 s later and drop the player 90 s later, without taking the surface from the view now (that waits for
     * the decoder and blocks the main thread).
     */
    fun park() {
        val p = player ?: return
        p.playWhenReady = false
        main.removeCallbacks(stopDecoder)
        main.removeCallbacks(releaseAll)
        main.postDelayed(stopDecoder, 8_000)
        main.postDelayed(releaseAll, 90_000)
    }

    /** The cover left the screen. */
    fun hide(tv: TextureView) {
        val p = player ?: return
        p.playWhenReady = false
        if (view === tv) {
            p.clearVideoTextureView(tv)
            view = null
        }
        main.removeCallbacks(stopDecoder)
        main.removeCallbacks(releaseAll)
        main.postDelayed(stopDecoder, 8_000)
        main.postDelayed(releaseAll, 90_000)
    }

    fun release() {
        main.removeCallbacks(stopDecoder)
        main.removeCallbacks(releaseAll)
        player?.let {
            it.removeListener(listener)
            runCatching { it.release() }
        }
        player = null
        file = null
        view = null
        shownBefore = false
    }

    private fun create(): ExoPlayer {
        // small buffers: the clips are local files of a few MB
        val load = DefaultLoadControl.Builder().setBufferDurationsMs(1_000, 4_000, 250, 500).build()
        return ExoPlayer.Builder(context.applicationContext)
            .setLoadControl(load)
            .build()
            .apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
                addListener(listener)
            }
    }

    /** Centre-crop: the video fills the square view, the overflow is cut. */
    private fun crop(tv: TextureView) {
        val w = tv.width.toFloat()
        val h = tv.height.toFloat()
        val vw = size.width * size.pixelWidthHeightRatio
        val vh = size.height.toFloat()
        if (w <= 0 || h <= 0 || vw <= 0 || vh <= 0) return
        val scale = maxOf(w / vw, h / vh)
        val m = Matrix()
        m.setScale(vw * scale / w, vh * scale / h, w / 2, h / 2)
        tv.setTransform(m)
    }
}

internal object ClipPlayers {
    private val players = HashMap<String, ClipPlayer>()

    fun get(context: Context, owner: String): ClipPlayer = players.getOrPut(owner) { ClipPlayer(context.applicationContext) }
}
