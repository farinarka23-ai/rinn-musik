package com.auvalys.music.feature.lyrics.share

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.auvalys.music.R
import com.auvalys.music.feature.lyrics.PlayerHub
import com.auvalys.music.feature.share.ImageSaver
import com.auvalys.music.graph
import com.auvalys.music.playback.durationSec
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuvalysTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * "Bagikan sebagai video": a video of the selected lyric lines (or the player card) with the song playing under them,
 * for WhatsApp Status and stories, in 1:1, 4:5, 9:16 (the default) or 16:9. Its own window, like the poster maker, so
 * it opens from the lyrics share dialog and from the player's menu alike. The preview plays the same drawing with the clip's sound; the export runs in the
 * background with progress and cancel; then the quick targets (Status WA, Instagram Story, Lainnya, Simpan ke galeri).
 */
class ShareVideoActivity : ComponentActivity() {
    private val vm: ShareVideoModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        vm.start(intent)
        setContent { AuvalysTheme { ShareVideoStudio(vm, onClose = ::finish) } }
    }

    override fun onStop() {
        super.onStop()
        vm.pausePreview()
    }

    companion object {
        private const val EXTRA_SONG = "song"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_ARTIST = "artist"
        private const val EXTRA_ART = "art"
        private const val EXTRA_LENGTH = "length_ms"
        private const val EXTRA_LINES = "lines"
        private const val EXTRA_STYLE = "style"

        /** Opens the video studio for [item] with the selected [lines] (empty: the player card of the current spot). */
        fun intent(context: Context, item: MediaItem, lines: List<String>, style: VideoStyle): Intent =
            Intent(context, ShareVideoActivity::class.java)
                .putExtra(EXTRA_SONG, item.mediaId)
                .putExtra(EXTRA_TITLE, item.mediaMetadata.title?.toString().orEmpty())
                .putExtra(EXTRA_ARTIST, item.mediaMetadata.artist?.toString().orEmpty())
                .putExtra(EXTRA_ART, item.mediaMetadata.artworkUri?.toString())
                .putExtra(EXTRA_LENGTH, (item.durationSec ?: 0) * 1000L)
                .putStringArrayListExtra(EXTRA_LINES, ArrayList(lines))
                .putExtra(EXTRA_STYLE, style.name)
                .apply { if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

        internal fun read(intent: Intent?): Input =
            Input(
                songId = intent?.getStringExtra(EXTRA_SONG).orEmpty(),
                title = intent?.getStringExtra(EXTRA_TITLE).orEmpty(),
                artist = intent?.getStringExtra(EXTRA_ARTIST).orEmpty(),
                art = intent?.getStringExtra(EXTRA_ART),
                lengthMs = intent?.getLongExtra(EXTRA_LENGTH, 0L) ?: 0L,
                lines = intent?.getStringArrayListExtra(EXTRA_LINES).orEmpty(),
                style = runCatching { VideoStyle.valueOf(intent?.getStringExtra(EXTRA_STYLE).orEmpty()) }.getOrDefault(VideoStyle.LYRICS),
            )
    }

    internal data class Input(val songId: String, val title: String, val artist: String, val art: String?, val lengthMs: Long, val lines: List<String>, val style: VideoStyle)
}

/** Where the studio is: choosing, making the file, or the file is ready to share. */
internal enum class StudioPhase { EDIT, EXPORTING, DONE }

/** The studio's state; survives rotation, and its preview player and export job end with it. */
class ShareVideoModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.graph
    private var started = false
    internal var input = ShareVideoActivity.read(null)
        private set

    var loaded by mutableStateOf(false)
        private set
    var cover by mutableStateOf<Bitmap?>(null)
        private set
    var palette by mutableStateOf<List<Int>>(emptyList())
        private set

    /** The selected lines in song time (no times for plain lyrics or when they could not be found). */
    var lines by mutableStateOf<List<VideoLine>>(emptyList())
        private set
    var songMs by mutableLongStateOf(0L)
        private set

    var style by mutableStateOf(VideoStyle.LYRICS)
    var options by mutableStateOf(ShareCardOptions(ratio = ShareRatio.STORY))

    /** The font of the app's lyrics view (the font choice's default, listed first). */
    var appFont: String? = null
        private set

    /** "Fokus": the song's lines around the selected ones (song time). */
    private var before: List<VideoLine> = emptyList()
    private var after: List<VideoLine> = emptyList()
    var nudgeMs by mutableLongStateOf(0L)
    var freeStartMs by mutableLongStateOf(0L)
    var freeLengthMs by mutableLongStateOf(VideoClip.FREE_DEFAULT_MS)

    internal var phase by mutableStateOf(StudioPhase.EDIT)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var file by mutableStateOf<File?>(null)
        private set

    /** True when [file] is a still picture (PNG) instead of the video. */
    var still by mutableStateOf(false)
        private set

    /** The time of the frame the preview shows (the picture share takes this frame). */
    var shownMs = 0f

    /** Bumped when an export failed (the screen shows the message). */
    var failures by mutableIntStateOf(0)
        private set

    var previewPlaying by mutableStateOf(false)
        private set
    private var preview: ExoPlayer? = null
    private var previewClip: ClipRange? = null
    private var pausedMain = false
    private var job: VideoExport.Job? = null

    val synced: Boolean get() = VideoClip.synced(lines)

    val clip: ClipRange get() = if (synced) VideoClip.forLines(lines, songMs, nudgeMs) else VideoClip.forFree(freeStartMs, freeLengthMs, songMs)

    fun scene(): VideoScene {
        val c = clip
        return VideoScene(
            style, options, input.title, input.artist, cover, palette, VideoClip.relative(lines, c), c.startMs, c.lengthMs, songMs,
            before = VideoClip.relative(before, c), after = VideoClip.relative(after, c),
        )
    }

    /** The looks these lines can have: "Fokus" needs times, the lyric looks need lines. */
    fun styles(): List<VideoStyle> =
        buildList {
            if (synced) add(VideoStyle.FOCUS)
            if (lines.isNotEmpty()) add(VideoStyle.LYRICS)
            add(VideoStyle.CARD)
        }

    /** The video's frame: the chosen ratio at the performance mode's quality (short side 1080, or 720). */
    private fun frameSize(): Pair<Int, Int> = VideoRenderer.sizeFor(VideoExport.size(getApplication()).first < 1080, options.ratio)

    fun start(intent: Intent?) {
        if (started) return
        started = true
        input = ShareVideoActivity.read(intent)
        style = if (input.lines.isEmpty()) VideoStyle.CARD else if (input.style == VideoStyle.FOCUS) VideoStyle.LYRICS else input.style
        lines = input.lines.map { VideoLine(it) }
        val app0 = getApplication<Application>()
        appFont = ShareFonts.appDefault(app0)
        options = options.copy(font = appFont)
        // the main player knows the exact length and the playing position of the song it plays
        val main = PlayerHub.player?.takeIf { it.currentMediaItem?.mediaId == input.songId }
        songMs = main?.duration?.takeIf { it > 0 } ?: input.lengthMs
        val position = main?.currentPosition ?: 0L
        freeStartMs = VideoClip.forFree(position, freeLengthMs, songMs).startMs
        val app = getApplication<Application>()
        viewModelScope.launch {
            val b =
                runCatching {
                    val req = ImageRequest.Builder(app).data(input.art).size(720).allowHardware(false).build()
                    (SingletonImageLoader.get(app).execute(req) as? SuccessResult)?.image?.toBitmap()
                }.getOrNull()
            cover = b
            palette = b?.let { withContext(Dispatchers.Default) { ShareCardRenderer.coverColors(it) } }.orEmpty()
            if (input.lines.isNotEmpty()) {
                val found = runCatching { ShareLines.load(graph, input.songId, input.lines, position) }.getOrElse { ShareLines.plain(input.lines) }
                lines = found.selected
                before = found.before
                after = found.after
                // the lyrics share asks for "Fokus": it plays when the lines have times (else the lyric card)
                if (input.style == VideoStyle.FOCUS && found.synced) style = VideoStyle.FOCUS
            }
            loaded = true
        }
    }

    /** The frame the paused preview shows first: the first line lit, or a second in. */
    fun stillMs(): Float {
        val c = clip
        val first = lines.firstOrNull()?.startMs ?: -1
        return if (synced && first >= 0) (first - c.startMs + 900f).coerceIn(0f, c.lengthMs.toFloat()) else 1_000f
    }

    // ---- preview ----------------------------------------------------------------------------------------------------

    fun togglePreview() {
        if (previewPlaying) pausePreview() else playPreview()
    }

    private fun playPreview() {
        val app = getApplication<Application>()
        val p =
            preview ?: ExoPlayer.Builder(app)
                .setMediaSourceFactory(VideoExport.mediaSources(app, graph))
                .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
                .build()
                .also {
                    it.repeatMode = Player.REPEAT_MODE_ONE
                    it.addListener(
                        object : Player.Listener {
                            override fun onPlayerError(error: PlaybackException) {
                                Log.w("AuvalysVideo", "preview failed", error)
                                previewPlaying = false
                                failures++
                            }
                        },
                    )
                    preview = it
                }
        syncPreviewClip()
        // the song itself pauses while the preview sounds; it goes on when the studio closes
        PlayerHub.player?.let {
            if (it.isPlaying) {
                it.pause()
                pausedMain = true
            }
        }
        p.volume = 0f
        p.play()
        previewPlaying = true
    }

    /** Puts the current clip into the preview player when it changed (start moved, length changed). */
    fun syncPreviewClip() {
        val p = preview ?: return
        val c = clip
        if (c == previewClip) return
        previewClip = c
        p.setMediaItem(VideoExport.songItem(input.songId, c))
        p.prepare()
    }

    fun pausePreview() {
        preview?.pause()
        previewPlaying = false
    }

    /** The preview's time in the clip (ms); also sets its fade. */
    fun previewTick(): Float {
        val p = preview ?: return 0f
        val t = p.currentPosition.toFloat()
        p.volume = VideoClip.gain(t.toDouble(), clip.lengthMs.toDouble()).toFloat()
        return t
    }

    // ---- export -----------------------------------------------------------------------------------------------------

    fun export() {
        if (phase == StudioPhase.EXPORTING) return
        pausePreview()
        val app = getApplication<Application>()
        val c = clip
        val out = File(shareDir(app), "auvalys_video_${System.currentTimeMillis()}.mp4")
        val j =
            VideoExport.Job(
                app, graph, scene(), input.songId, c, out,
                frameSize = frameSize(),
                onDone = { f, _ ->
                    file = f
                    still = false
                    progress = 1f
                    phase = StudioPhase.DONE
                },
                onError = {
                    phase = StudioPhase.EDIT
                    failures++
                },
            )
        job = j
        progress = 0f
        phase = StudioPhase.EXPORTING
        try {
            j.start()
        } catch (e: RuntimeException) {
            Log.w("AuvalysVideo", "export could not start", e)
            phase = StudioPhase.EDIT
            failures++
            return
        }
        viewModelScope.launch {
            while (phase == StudioPhase.EXPORTING && job === j) {
                progress = j.progress
                delay(120)
            }
        }
    }

    /** A picture of the frame the preview shows (PNG, the ratio with a short side of 1080), then the same quick targets. */
    fun exportStill() {
        if (phase == StudioPhase.EXPORTING) return
        pausePreview()
        val app = getApplication<Application>()
        val sc = scene()
        val t = shownMs
        phase = StudioPhase.EXPORTING
        progress = 0f
        viewModelScope.launch {
            val f =
                withContext(Dispatchers.Default) {
                    runCatching {
                        val (w, h) = VideoRenderer.sizeFor(false, sc.options.ratio)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        val r = VideoRenderer(app, sc, w, h)
                        r.draw(android.graphics.Canvas(bmp), t)
                        r.release()
                        File(shareDir(app), "auvalys_card_" + System.currentTimeMillis() + ".png").also { out ->
                            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                            bmp.recycle()
                        }
                    }.onFailure { Log.w("AuvalysVideo", "picture failed", it) }.getOrNull()
                }
            if (f != null) {
                file = f
                still = true
                phase = StudioPhase.DONE
            } else {
                phase = StudioPhase.EDIT
                failures++
            }
        }
    }

    fun cancelExport() {
        job?.cancel()
        job = null
        phase = StudioPhase.EDIT
    }

    /** Back from the finished file to the choices (to make another one). */
    fun edit() {
        phase = StudioPhase.EDIT
    }

    override fun onCleared() {
        job?.cancel()
        job = null
        preview?.release()
        preview = null
        if (pausedMain) PlayerHub.player?.play()
    }
}

@Composable
internal fun ShareVideoStudio(vm: ShareVideoModel, onClose: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(vm.failures) {
        if (vm.failures > 0) Toast.makeText(context, R.string.lyrics_video_failed, Toast.LENGTH_SHORT).show()
    }
    // the preview keeps its ratio in the room above the choices (never wider than the screen); the choices scroll in at
    // most 44 % of the height; the bottom row keeps every label on one line
    BoxWithConstraints(Modifier.fillMaxSize().background(Au.colors.background).systemBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
        val panelMax = maxHeight * 0.44f
        Column(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (vm.loaded) {
                    val (w, h) = ShareFit.fit(maxWidth.value, maxHeight.value, vm.options.ratio.aspect)
                    VideoPreview(vm, Modifier.size(w.dp, h.dp).clip(RoundedCornerShape(14.dp)))
                } else {
                    CircularProgressIndicator(color = Au.colors.accent)
                }
            }
            when (vm.phase) {
                StudioPhase.EDIT -> {
                    if (vm.loaded) Choices(vm, panelMax)
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onClose) { Text(stringResource(R.string.lyrics_cancel), color = Au.colors.muted, maxLines = 1, softWrap = false) }
                        Spacer(Modifier.weight(1f))
                        IconButton(enabled = vm.loaded, onClick = vm::exportStill) {
                            Icon(AuIcons.Image, stringResource(R.string.lyrics_video_image), tint = Au.colors.text, modifier = Modifier.size(22.dp))
                        }
                        IconButton(enabled = vm.loaded, onClick = vm::togglePreview) {
                            Icon(if (vm.previewPlaying) AuIcons.Pause else AuIcons.Play, stringResource(R.string.lyrics_video_preview), tint = Au.colors.text, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        StudioAction(stringResource(R.string.lyrics_video_make), enabled = vm.loaded, onClick = vm::export)
                    }
                }
                StudioPhase.EXPORTING -> {
                    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                        Text(stringResource(R.string.lyrics_video_progress, (vm.progress * 100).toInt()), style = Au.type.item, color = Au.colors.text)
                        LinearProgressIndicator(progress = { vm.progress }, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), color = Au.colors.accent, trackColor = Au.colors.surfaceHigh)
                        Row(Modifier.fillMaxWidth()) {
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = vm::cancelExport) { Text(stringResource(R.string.lyrics_cancel), color = Au.colors.muted) }
                        }
                    }
                }
                StudioPhase.DONE -> Targets(vm, onClose)
            }
        }
    }
}

/** The animated preview: the export's drawing at the preview's size, driven by the preview player's clock. */
@Composable
private fun VideoPreview(vm: ShareVideoModel, modifier: Modifier) {
    val context = LocalContext.current
    val scene by remember { derivedStateOf { vm.scene() } }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val renderer = remember(scene, size) { if (size.width > 0 && size.height > 0) VideoRenderer(context, scene, size.width, size.height) else null }
    var t by remember { mutableFloatStateOf(vm.stillMs().also { vm.shownMs = it }) }
    LaunchedEffect(vm.previewPlaying, scene) {
        if (vm.previewPlaying) {
            vm.syncPreviewClip()
            while (true) {
                withFrameNanos { }
                t = vm.previewTick()
                vm.shownMs = t
            }
        }
    }
    Box(
        modifier
            .onSizeChanged { size = it }
            .drawBehind { renderer?.let { r -> drawIntoCanvas { r.draw(it.nativeCanvas, t) } } }
            .clickable(onClick = vm::togglePreview),
        contentAlignment = Alignment.Center,
    ) {
        if (!vm.previewPlaying && vm.phase != StudioPhase.EXPORTING) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(Color(0x66000000)), contentAlignment = Alignment.Center) {
                Icon(AuIcons.Play, stringResource(R.string.lyrics_video_preview), tint = Color.White, modifier = Modifier.size(32.dp))
            }
        }
    }
}

/** Style, ratio, start, length and the picture share's look choices (the shared option controls of ShareOptions.kt). */
@Composable
private fun Choices(vm: ShareVideoModel, maxHeight: androidx.compose.ui.unit.Dp) {
    Column(Modifier.heightIn(max = maxHeight).verticalScroll(rememberScrollState()).padding(top = 10.dp)) {
        StyleChoice(vm.styles(), vm.style) { vm.style = it }
        RatioChoice(vm.options.ratio) { vm.options = vm.options.copy(ratio = it) }
        // start: a nudge around the lines' own start, or anywhere in the song for a free clip
        val clip = vm.clip
        if (vm.synced) {
            StartNudge(
                VideoRenderer.clock(clip.startMs) + "  ·  " + stringResource(R.string.lyrics_video_seconds, (clip.lengthMs / 1000).toInt()),
                onEarlier = { vm.nudgeMs = (vm.nudgeMs - 500).coerceAtLeast(-VideoClip.NUDGE_LIMIT_MS) },
                onLater = { vm.nudgeMs = (vm.nudgeMs + 500).coerceAtMost(VideoClip.NUDGE_LIMIT_MS) },
            )
        } else {
            StartSlider(vm.freeStartMs, vm.songMs - VideoClip.MIN_MS, vm.songMs > VideoClip.MIN_MS) { vm.freeStartMs = it }
            val lengths = listOf(15_000L, 30_000L)
            SegmentChoice(stringResource(R.string.lyrics_video_length), lengths.map { stringResource(R.string.lyrics_video_seconds, (it / 1000).toInt()) }, lengths.indexOf(vm.freeLengthMs)) {
                vm.freeLengthMs = lengths[it]
            }
        }
        LookChoices(vm.options, vm.palette, vm.appFont) { vm.options = it }
    }
}

/** The finished video: quick targets and the gallery. */
@Composable
private fun Targets(vm: ShareVideoModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val targets = remember { ShareTargets.plan(context, withSave = true) }
    val file = vm.file ?: return
    val still = vm.still
    fun save() {
        val uri = VideoExport.saveToGallery(context, file, ImageSaver.timestampName("Rinn-Music"), still)
        Toast.makeText(context, if (uri == null) R.string.lyrics_video_save_failed else if (still) R.string.lyrics_video_image_saved else R.string.lyrics_video_saved, Toast.LENGTH_SHORT).show()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) save() else Toast.makeText(context, R.string.lyrics_video_save_failed, Toast.LENGTH_SHORT).show() }
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Text(stringResource(if (still) R.string.lyrics_video_image_done else R.string.lyrics_video_done), style = Au.type.item, color = Au.colors.text)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (target in targets) {
                Text(
                    stringResource(target.kind.label),
                    style = Au.type.item,
                    color = if (target.kind == ShareTargetKind.WHATSAPP_STATUS) Au.colors.onAccent else Au.colors.text,
                    modifier =
                        Modifier.clip(RoundedCornerShape(14.dp))
                            .background(if (target.kind == ShareTargetKind.WHATSAPP_STATUS) Au.colors.accent else Au.colors.surfaceHigh)
                            .clickable {
                                when (target.kind) {
                                    ShareTargetKind.SAVE -> if (ImageSaver.needsPermission(context)) permission.launch(ImageSaver.STORAGE_PERMISSION) else save()
                                    else -> {
                                        val ok = ShareTargets.send(context, target, shareUri(context, file), if (still) "image/png" else "video/mp4")
                                        if (!ok) Toast.makeText(context, R.string.lyrics_share_no_whatsapp, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            TextButton(onClick = vm::edit) { Text(stringResource(R.string.lyrics_video_again), color = Au.colors.muted) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClose) { Text(stringResource(R.string.lyrics_video_close), color = Au.colors.accent) }
        }
    }
}
