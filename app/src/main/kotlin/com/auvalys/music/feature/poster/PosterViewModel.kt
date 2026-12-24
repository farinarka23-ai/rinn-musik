package com.auvalys.music.feature.poster

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.auvalys.music.R
import com.auvalys.music.feature.poster.cutout.CutQuality
import com.auvalys.music.feature.poster.cutout.CutoutProblem
import com.auvalys.music.feature.poster.cutout.PersonCutout
import com.auvalys.music.feature.poster.cutout.VideoCutout
import com.auvalys.music.feature.poster.cutout.VideoMatte
import com.auvalys.music.feature.poster.render.CardFonts
import com.auvalys.music.feature.poster.render.CoverColors
import com.auvalys.music.feature.poster.render.Decorations
import com.auvalys.music.feature.poster.render.Highlight
import com.auvalys.music.feature.poster.render.PhotoLayer
import com.auvalys.music.feature.poster.render.PosterRenderer
import com.auvalys.music.feature.poster.render.RenderInput
import com.auvalys.music.feature.poster.stickers.StickerLibrary
import com.auvalys.music.feature.poster.stickers.StickerMask
import com.auvalys.music.feature.poster.export.MotionPhoto
import com.auvalys.music.feature.poster.export.PosterClip
import com.auvalys.music.feature.poster.export.PosterVideoJob
import com.auvalys.music.feature.poster.export.VideoQuality
import com.auvalys.music.feature.poster.export.VideoSource
import com.auvalys.music.feature.poster.motion.MotionPreview
import com.auvalys.music.feature.poster.render.SceneMode
import com.auvalys.music.feature.share.Gfx
import com.auvalys.music.feature.share.ImageSaver
import com.auvalys.music.feature.share.ShareTarget
import com.auvalys.music.feature.share.ShareTargets
import com.auvalys.music.feature.share.video.VideoMaker
import com.auvalys.music.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

enum class PosterStage { LOADING, EMPTY, PICKER, EDITOR }

/** The share sheet's export: nothing yet, being made, or ready to share or save (FEATURES.md 22.12). */
sealed interface PosterExport {
    data object Idle : PosterExport

    data class Running(val output: MotionOutput, val progress: Float) : PosterExport

    data class Done(val output: MotionOutput, val file: java.io.File, val mime: String, val kind: VideoMaker.SaveKind) : PosterExport
}

enum class PosterTab { PHOTO, CARD, STYLE, BACKGROUND, EFFECTS, TEXT, STICKERS, SONGS, EXPORT }

sealed interface Selection {
    data object None : Selection

    data class Card(val index: Int) : Selection

    data class Sticker(val uid: String) : Selection

    data class Text(val uid: String) : Selection
}

/** The poster maker's state: stages, the document with undo, the photo and its cut-out, preview and export. */
class PosterViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context get() = getApplication()
    var session: PosterSession? = null
        private set

    var stage by mutableStateOf(PosterStage.LOADING)
        private set
    var sources by mutableStateOf<List<PosterSong>>(emptyList())
        private set
    var picked by mutableStateOf<Set<String>>(emptySet())
    var doc by mutableStateOf(PosterDoc())
        private set
    private var selected by mutableStateOf<Selection>(Selection.None)
    var selection: Selection
        get() = selected
        set(v) {
            if (v == selected) return
            selected = v
            scheduleMotion()
        }
    var tab by mutableStateOf(PosterTab.PHOTO)
    var preview by mutableStateOf<ImageBitmap?>(null)
        private set
    var dirty by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var hasPhoto by mutableStateOf(false)
        private set
    var hasCutout by mutableStateOf(false)
        private set
    /** 0..1 while the cut-out runs, else null. */
    var cutoutProgress by mutableStateOf<Float?>(null)
        private set

    /** "Kualitas potong" of a video's cut-out (FEATURES.md 22.12): Cepat (default) or Bagus. */
    var cutQuality by mutableStateOf(CutQuality.FAST)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var myStickers by mutableStateOf<List<StickerLibrary.Entry>>(emptyList())
        private set
    val thumbs = mutableStateMapOf<String, ImageBitmap>()
    var lite by mutableStateOf(false)
        private set
    var renderMs by mutableFloatStateOf(0f)
        private set

    /** The poster's background is a video (the photo layer holds its frame at the part's start). */
    var hasVideo by mutableStateOf(false)
        private set

    /** The moving preview's newest frame, or null when the still shows. */
    var motionFrame by mutableStateOf<MotionPreview.Frame?>(null)
        private set

    /** The user stopped the motion in the editor. */
    var motionPaused by mutableStateOf(false)
        private set

    /** A finger is on the preview (the motion rests meanwhile). */
    var touching: Boolean = false
        set(v) {
            if (field == v) return
            field = v
            scheduleMotion()
        }
    private var foreground = true

    /** The share sheet is open, and what it made. */
    var sheetOpen by mutableStateOf(false)
    var export by mutableStateOf<PosterExport>(PosterExport.Idle)
        private set
    private var videoJob: PosterVideoJob? = null
    private var exportJob: Job? = null

    private val _messages = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    val messages: SharedFlow<Int> = _messages

    private var initialSongIds: List<String> = emptyList()
    private val undo = ArrayDeque<PosterDoc>()
    private var liveSnapshot: PosterDoc? = null

    // assets
    private var covers: List<Bitmap?> = emptyList()
    private var coverColors = CoverColors(emptyList(), null, 0f)
    private var fullPhoto: Bitmap? = null
    private var previewPhoto: Bitmap? = null
    private var fullMask: Bitmap? = null
    private var previewMask: Bitmap? = null
    private var previewPerson: Bitmap? = null
    private var highlights: List<Highlight> = emptyList()
    private var personBox: RectF? = null
    private val userBitmaps = HashMap<String, Bitmap>()
    private val userAlpha = HashMap<String, Bitmap>()
    private val fonts: CardFonts by lazy {
        CardFonts(Gfx.jakarta(ctx, 700), Gfx.jakarta(ctx, 500), Gfx.jakarta(ctx, 600), Gfx.jakarta(ctx, 800))
    }

    private val renderer = PosterRenderer()
    private val motionPreview = MotionPreview(renderer) { f -> motionFrame = f }
    private var motionJob: Job? = null
    private val renderDispatcher = Executors.newSingleThreadExecutor { r -> Thread(r, "poster-preview").apply { priority = Thread.NORM_PRIORITY - 1 } }.asCoroutineDispatcher()
    private val renderSignal = Channel<Unit>(Channel.CONFLATED)
    private var slowRenders = 0
    private var cutoutCancel: PersonCutout.Cancel? = null
    private var cutoutJob: Job? = null

    /** A video's finished cut-out (its mattes and preview frames on the disk), or null. */
    private var videoMatte: VideoMatte? = null

    /** The enhanced still of the photo or video (FEATURES.md 22.13); its pill shows [StillEnhance.progress]. */
    val enhance = com.auvalys.music.feature.poster.enhance.StillEnhance(app, viewModelScope, { session?.dir }, { cutoutProgress != null }) { viewModelScope.launch { showEnhanced() } }

    /** The user asked for the video's cut-out: a new part of the video gets one again by itself. */
    private var videoCutWanted = false

    /** The part a running video cut-out works on. */
    private var cutting: Triple<String, Long, Long>? = null
    private var saveJob: Job? = null

    val lowEnd: Boolean by lazy {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        (am?.isLowRamDevice == true) || (am?.memoryClass ?: 256) < 192 || Runtime.getRuntime().availableProcessors() < 6 || !com.auvalys.music.feature.performance.PerfMode.current.fullImages
    }

    init {
        lite = lowEnd
        // the share sheet asks which video sizes the encoder makes; the list is read once, off the main thread
        viewModelScope.launch(Dispatchers.Default) { VideoQuality.Encoders.heights(PosterShape.R9x16) }
        viewModelScope.launch(renderDispatcher) {
            for (u in renderSignal) {
                if (stage != PosterStage.EDITOR) continue
                val d = doc
                val input = previewInput()
                val longSide = if (lite) 760f else 1080f
                val scale = min(1f, longSide / max(d.w, d.h))
                val t0 = SystemClock.uptimeMillis()
                val bmp =
                    try {
                        renderer.render(d, input, scale, full = false, lite = lite)
                    } catch (e: OutOfMemoryError) {
                        renderer.clear()
                        System.gc()
                        lite = true
                        null
                    } catch (t: Throwable) {
                        Log.w("AuvalysPoster", "preview failed", t)
                        null
                    }
                val ms = SystemClock.uptimeMillis() - t0
                renderMs = ms.toFloat()
                if (ms > 250) slowRenders++
                if (slowRenders >= 3) lite = true
                if (bmp != null) withContext(Dispatchers.Main) { preview = bmp.asImageBitmap() }
            }
        }
    }

    // ---- start and restore ------------------------------------------------------------------------------------------

    /** Opens a new poster for [ids], or restores [sessionId] after the app was killed. */
    private var started = false

    fun start(sessionId: String?, ids: List<String>?) {
        if (started) return
        started = true
        viewModelScope.launch {
            val s =
                withContext(Dispatchers.IO) {
                    PosterSession.cleanup(ctx, keep = sessionId)
                    sessionId?.let { PosterSession.open(ctx, it) } ?: PosterSession.create(ctx, ids.orEmpty())
                }
            session = s
            val sourceIds = withContext(Dispatchers.IO) { s.loadSources() }
            // a selection can hold the same song twice (a playlist with a repeat): the picker list keys by song id
            val songs = loadSongs(sourceIds).distinctBy { it.id }
            sources = songs
            refreshStickers()
            if (songs.isEmpty()) {
                stage = PosterStage.EMPTY
                return@launch
            }
            val saved = withContext(Dispatchers.IO) { s.loadDoc() }
            if (saved != null && saved.songs.isNotEmpty()) {
                initialSongIds = saved.songs.map { it.id }
                picked = saved.songs.map { it.id }.toSet()
                doc = saved
                loadCovers(saved.songs)
                if (saved.video != null) restoreVideo(saved.video) else restorePhoto(s)
                loadUserStickers(saved)
                stage = PosterStage.EDITOR
                requestRender()
            } else {
                picked = if (songs.size <= MAX_SONGS) songs.map { it.id }.toSet() else emptySet()
                stage = PosterStage.PICKER
            }
        }
    }

    /** Song details from the database (the menus store them first; a short wait covers a late write). */
    private suspend fun loadSongs(ids: List<String>): List<PosterSong> =
        withContext(Dispatchers.IO) {
            val dao = ctx.graph.db.songs()
            var tries = 0
            var found: Map<String, PosterSong>
            while (true) {
                found =
                    ids.mapNotNull { id ->
                        runCatching { dao.get(id) }.getOrNull()?.let { PosterSong(it.id, it.title, it.artistNames, it.thumbnailUrl, it.durationSec) }
                    }.associateBy { it.id }
                if (found.size == ids.size || tries++ >= 6) break
                delay(500)
            }
            ids.mapNotNull { found[it] }.distinctBy { it.id }
        }

    fun pickFirstFive() {
        picked = sources.take(MAX_SONGS).map { it.id }.toSet()
    }

    fun togglePick(id: String) {
        picked = if (id in picked) picked - id else if (picked.size < MAX_SONGS) picked + id else picked
    }

    /** "Next" in the picker: opens the editor with the chosen songs in source order. */
    fun openEditor() {
        val songs = sources.filter { it.id in picked }.take(MAX_SONGS)
        if (songs.isEmpty()) return
        initialSongIds = songs.map { it.id }
        doc = PosterDoc(songs = songs, cards = PosterLayouts.arrange(Arrangement.ORBIT, songs.size, PosterShape.R9x16))
        stage = PosterStage.EDITOR
        viewModelScope.launch { loadCovers(songs) }
        persist()
        requestRender()
    }

    private suspend fun loadCovers(songs: List<PosterSong>) {
        val loaded =
            withContext(Dispatchers.IO) {
                songs.map { s -> async { s.coverUrl?.let { Gfx.loadBitmap(ctx, Gfx.sized(it, 544), 544) } } }.awaitAll()
            }
        covers = loaded
        coverColors = withContext(Dispatchers.Default) { CoverColors.of(loaded) }
        renderer.clear()
        requestRender()
    }

    // ---- document changes and undo ----------------------------------------------------------------------------------

    fun requestRender() {
        enhance.update(fullPhoto, doc, hasVideo || doc.video != null)
        renderSignal.trySend(Unit)
        scheduleMotion()
    }

    /** The enhanced still is ready (or gone): the preview's photo and its person follow it. */
    private suspend fun showEnhanced() {
        val photo = fullPhoto ?: return
        val shown = enhance.resultFor(photo) ?: photo
        val pp = withContext(Dispatchers.Default) { Gfx.fit(shown.copy(Bitmap.Config.ARGB_8888, false), if (lowEnd) 900 else 1200) }
        if (fullPhoto !== photo) return
        previewPhoto = pp
        fullMask?.let { applyMask(it) }
        renderer.clear()
        requestRender()
    }

    // ---- the moving preview ---------------------------------------------------------------------------------------

    /** Moves in the editor when the phone may (Gerakan halus), nothing is selected or touched and the user let it. */
    private val canMove: Boolean
        get() =
            com.auvalys.music.feature.performance.PerfMode.current.smoothMotion && !motionPaused && foreground &&
                stage == PosterStage.EDITOR && selected == Selection.None && !touching && export !is PosterExport.Running && doc.cards.isNotEmpty() &&
                !(doc.video != null && cutoutProgress != null)

    /** The loop length now (seconds), within what a video allows. */
    val loopSec: Int get() = PosterClip.length(doc.motion.lengthSec, doc.video?.durationMs)

    /** Stops the motion at once (the still shows) and starts it again after 0.8 s without changes. */
    fun scheduleMotion() {
        motionJob?.cancel()
        motionPreview.show(null)
        if (!canMove) return
        motionJob =
            viewModelScope.launch {
                delay(800)
                if (!canMove) return@launch
                val d = doc
                val longSide = if (lite) 540f else 720f
                val k = min(1f, longSide / max(d.w, d.h))
                val w = max(2, (d.w * k).toInt())
                val h = max(2, (d.h * k).toInt())
                // a video with its cut-out: the preview draws the cut-out's own frames, so the person stays on its frame;
                // without one the video plays under the preview
                val v = d.video
                val matte = liveMatte
                val mode =
                    when {
                        v != null && matte != null -> if (d.background == Background.ORIGINAL) SceneMode.VIDEO_EXPORT else SceneMode.MOTION
                        v != null && d.background == Background.ORIGINAL -> SceneMode.VIDEO_PREVIEW
                        else -> SceneMode.MOTION
                    }
                val frames = if (v != null && matte != null) com.auvalys.music.feature.poster.enhance.FrameEnhancer.forPreview(d, w, matte.previewSource(loopSec * 1000L, PosterClip.loopFadeMs(v.startMs))) else null
                motionPreview.show(MotionPreview.Request(d, previewInput(), w, h, lite, mode, loopSec * 1000L, frames))
            }
    }

    fun toggleMotion() {
        motionPaused = !motionPaused
        scheduleMotion()
    }

    /** The editor window is shown or hidden. */
    fun setVisible(visible: Boolean) {
        foreground = visible
        scheduleMotion()
    }

    /** One finished change (a chip, a button): undoable. */
    fun change(update: (PosterDoc) -> PosterDoc) {
        val old = doc
        val new = update(old)
        if (new == old) return
        pushUndo(liveSnapshot ?: old)
        liveSnapshot = null
        doc = new
        afterChange()
    }

    /** A continuous change (dragging, a slider): the undo step is taken once when it starts. */
    fun live(update: (PosterDoc) -> PosterDoc) {
        val old = doc
        val new = update(old)
        if (new == old) return
        if (liveSnapshot == null) liveSnapshot = old
        doc = new
        dirty = true
        requestRender()
    }

    /** Ends a continuous change. */
    fun endLive() {
        val snap = liveSnapshot ?: return
        liveSnapshot = null
        if (snap != doc) {
            pushUndo(snap)
            afterChange()
        }
    }

    private fun pushUndo(d: PosterDoc) {
        undo.addLast(d)
        while (undo.size > 40) undo.removeFirst()
        canUndo = true
    }

    private fun afterChange() {
        dirty = true
        persist()
        requestRender()
    }

    fun undo() {
        val prev = undo.removeLastOrNull() ?: return
        canUndo = undo.isNotEmpty()
        // the photo pixels and the export format are not part of undo
        doc = prev.copy(format = doc.format, jpegQuality = doc.jpegQuality, video = doc.video, motion = doc.motion)
        if (selection is Selection.Card && (selection as Selection.Card).index >= doc.cards.size) selection = Selection.None
        if (selection is Selection.Sticker && doc.stickers.none { it.uid == (selection as Selection.Sticker).uid }) selection = Selection.None
        if (selection is Selection.Text && doc.texts.none { it.uid == (selection as Selection.Text).uid }) selection = Selection.None
        if (doc.songs.size != covers.size || doc.songs.map { it.id } != coverIds) viewModelScope.launch { loadCovers(doc.songs) }
        loadUserStickers(doc)
        dirty = true
        persist()
        requestRender()
    }

    private val coverIds: List<String> get() = doc.songs.map { it.id }.take(covers.size)

    private fun persist() {
        val s = session ?: return
        saveJob?.cancel()
        saveJob =
            viewModelScope.launch(Dispatchers.IO) {
                delay(300)
                s.saveDoc(doc)
            }
    }

    /** Back asks for confirmation only with unsaved changes and either a photo or changed songs. */
    val needsLeaveConfirmation: Boolean
        get() = stage == PosterStage.EDITOR && dirty && (hasPhoto || doc.songs.map { it.id } != initialSongIds)

    // ---- cards and layout -------------------------------------------------------------------------------------------

    fun setShape(shape: PosterShape) = change { PosterLayouts.changeShape(it, shape) }

    fun setArrangement(a: Arrangement) = change { d -> d.copy(arrangement = a, cards = relayout(d, a, all = false)) }

    fun rearrange() = change { d -> d.copy(cards = relayout(d, d.arrangement, all = true)) }

    private fun relayout(d: PosterDoc, a: Arrangement, all: Boolean): List<CardState> {
        val fresh = PosterLayouts.arrange(a, d.cards.size, d.shape)
        return d.cards.mapIndexed { i, c -> if (all || !c.moved) fresh[i].copy(lift = c.lift) else c }
    }

    fun updateCard(i: Int, live: Boolean, f: (CardState) -> CardState) {
        val update: (PosterDoc) -> PosterDoc = { d -> d.copy(cards = d.cards.mapIndexed { j, c -> if (j == i) clampCard(f(c), d).copy(moved = true) else c }) }
        if (live) live(update) else change(update)
    }

    fun clampCard(c: CardState, d: PosterDoc): CardState =
        c.copy(
            x = c.x.coerceIn(-120f, d.w + 120f),
            y = c.y.coerceIn(-120f, d.h + 120f),
            scale = c.scale.coerceIn(0.3f, 1.8f),
            turn = c.turn.coerceIn(-45f, 45f),
            tiltSide = c.tiltSide.coerceIn(-60f, 60f),
            tiltForward = c.tiltForward.coerceIn(-45f, 45f),
            lift = c.lift.coerceIn(0f, 1f),
        )

    fun resetCard(i: Int) =
        change { d ->
            val fresh = PosterLayouts.arrange(d.arrangement, d.cards.size, d.shape)
            d.copy(cards = d.cards.mapIndexed { j, c -> if (j == i) fresh[j] else c })
        }

    fun resetCardStyle() = change { it.copy(glass = GlassStyle(shadowDirection = it.glass.shadowDirection, directionTouched = it.glass.directionTouched)) }

    fun applyGlassPreset(p: GlassPreset) = change { it.copy(glass = it.glass.copy(frost = p.frost, opacity = p.opacity, reflection = p.reflection)) }

    /** "Shuffle design": a new arrangement, glass and look; songs, photo, stickers, texts and shape stay. */
    fun shuffleDesign() =
        change { d ->
            val r = Random(SystemClock.uptimeMillis())
            val arrangement = Arrangement.entries.filter { it != d.arrangement }.random(r)
            val preset = GlassPreset.entries.random(r)
            val look = LookPreset.entries.random(r).look
            val keepOriginal = hasPhoto && !hasCutout
            val bg = if (keepOriginal) Background.ORIGINAL else Background.entries.random(r)
            d.copy(
                arrangement = arrangement,
                cards = PosterLayouts.arrange(arrangement, d.cards.size, d.shape),
                glass = d.glass.copy(frost = preset.frost, opacity = preset.opacity, reflection = preset.reflection, perspective = 0.3f + 0.45f * r.nextFloat(), corners = 0.2f + 0.7f * r.nextFloat(), shadowTone = ShadowTone.entries.random(r)),
                look = look,
                background = bg,
                vignette = 0.35f + 0.4f * r.nextFloat(),
                photo = d.photo.copy(cardLight = 0.2f + 0.4f * r.nextFloat()),
            )
        }

    /** The Songs tab: the poster shows these songs (1-5, source order). */
    fun setSongs(ids: Set<String>) {
        val songs = sources.filter { it.id in ids }.take(MAX_SONGS)
        if (songs.isEmpty()) return
        change { d ->
            val fresh = PosterLayouts.arrange(d.arrangement, songs.size, d.shape)
            val old = d.songs.mapIndexed { i, s -> s.id to d.cards.getOrNull(i) }.toMap()
            val cards = songs.mapIndexed { i, s -> old[s.id]?.takeIf { it.moved && songs.size == d.songs.size } ?: fresh[i] }
            d.copy(songs = songs, cards = cards)
        }
        selection = Selection.None
        viewModelScope.launch { loadCovers(songs) }
    }

    // ---- photo ------------------------------------------------------------------------------------------------------

    fun choosePhoto(uri: Uri) {
        val s = session ?: return
        viewModelScope.launch {
            busy = true
            val maxSide = if (lowEnd) 1600 else 2048
            val res = withContext(Dispatchers.IO) { PhotoLoader.load(ctx, uri, maxSide) }
            busy = false
            when (res) {
                is PhotoLoader.Result.Ok -> {
                    cancelCutout()
                    dropVideoCut()
                    withContext(Dispatchers.IO) {
                        s.clearPhoto()
                        PhotoLoader.cache(res.bitmap, s.photoFile)
                    }
                    setPhoto(res.bitmap)
                    hasVideo = false
                    change { it.copy(video = null, photo = it.photo.copy(zoom = 1f, panX = 0f, panY = 0f, rotation = 0, mirror = false)) }
                    runCutout()
                }
                PhotoLoader.Result.OutOfMemory -> _messages.tryEmit(R.string.poster_msg_out_of_memory)
                PhotoLoader.Result.TooLarge -> _messages.tryEmit(R.string.poster_msg_photo_too_large)
                PhotoLoader.Result.Unreadable -> _messages.tryEmit(R.string.poster_msg_photo_unreadable)
            }
        }
    }

    private suspend fun setPhoto(bmp: Bitmap, video: Boolean = false) {
        fullPhoto = bmp
        previewPhoto = withContext(Dispatchers.Default) { Gfx.fit(bmp.copy(Bitmap.Config.ARGB_8888, false), if (lowEnd) 900 else 1200) }
        // a video moves under the glints: only the cards' edges sparkle
        highlights = if (video) emptyList() else withContext(Dispatchers.Default) { PhotoLoader.highlights(bmp) }
        fullMask = null
        previewMask = null
        previewPerson = null
        personBox = null
        hasCutout = false
        hasPhoto = true
        renderer.clear()
        // a new picture with the same placement leaves the document unchanged: draw it anyway
        dirty = true
        requestRender()
    }

    private suspend fun restorePhoto(s: PosterSession) {
        val bmp = withContext(Dispatchers.IO) { if (s.photoFile.isFile) PhotoLoader.readCached(s.photoFile) else null } ?: return
        setPhoto(bmp)
        val mask = withContext(Dispatchers.IO) { StickerLibrary.readMask(s.maskFile) }
        if (mask != null && mask.w == bmp.width && mask.h == bmp.height) {
            val m = Bitmap.createBitmap(mask.w, mask.h, Bitmap.Config.ALPHA_8)
            if (m.rowBytes == mask.w) {
                m.copyPixelsFromBuffer(ByteBuffer.wrap(mask.alpha))
                applyMask(m)
            }
        }
    }

    // ---- video ------------------------------------------------------------------------------------------------------

    /** A video from the gallery replaces the photo (FEATURES.md 22.12). */
    fun chooseVideo(uri: Uri) {
        val s = session ?: return
        viewModelScope.launch {
            busy = true
            val info = withContext(Dispatchers.IO) { VideoSource.read(ctx, uri) }
            if (info == null || info.durationMs < PosterClip.MIN_VIDEO_MS) {
                busy = false
                _messages.tryEmit(if (info == null) R.string.poster_msg_video_unreadable else R.string.poster_msg_video_short)
                return@launch
            }
            VideoSource.keepAccess(ctx, uri)
            val lengthSec = PosterClip.length(doc.motion.lengthSec, info.durationMs)
            val start = PosterClip.defaultVideoStart(lengthSec * 1000L, info.durationMs)
            val frame = withContext(Dispatchers.IO) { VideoSource.frame(ctx, uri, start, if (lowEnd) 1600 else 2048, info) }
            busy = false
            if (frame == null) {
                _messages.tryEmit(R.string.poster_msg_video_unreadable)
                return@launch
            }
            cancelCutout()
            dropVideoCut()
            withContext(Dispatchers.IO) { s.clearPhoto() }
            setPhoto(frame, video = true)
            hasVideo = true
            val v = PosterVideo(uri.toString(), info.durationMs, info.width, info.height, info.hasAudio, start)
            change { d ->
                d.copy(
                    video = v,
                    photo = d.photo.copy(zoom = 1f, panX = 0f, panY = 0f, rotation = 0, mirror = false),
                    motion = d.motion.copy(lengthSec = lengthSec, sound = PosterClip.sound(d.motion.sound, true, info.hasAudio)),
                )
            }
        }
    }

    private var frameJob: Job? = null

    /** Moves the video part's start; the poster's still frame follows when the slider stops. */
    fun setVideoStart(ms: Long, done: Boolean) {
        val v = doc.video ?: return
        val start = PosterClip.videoStart(ms, loopSec * 1000L, v.durationMs)
        if (start != v.startMs) {
            doc = doc.copy(video = v.copy(startMs = start))
            dirty = true
        }
        if (!done) return
        persist()
        frameJob?.cancel()
        frameJob = viewModelScope.launch { if (refreshVideoFrame()) videoPartChanged() else dropVideoCutout() }
    }

    /** The loop length (the share sheet and the video panel). */
    fun setLoopLength(sec: Int) {
        val v = doc.video
        val len = PosterClip.length(sec, v?.durationMs)
        doc = doc.copy(motion = doc.motion.copy(lengthSec = len), video = v?.copy(startMs = PosterClip.videoStart(v.startMs, len * 1000L, v.durationMs)))
        dirty = true
        persist()
        if (v != null && doc.video?.startMs != v.startMs) {
            frameJob = viewModelScope.launch { if (refreshVideoFrame()) videoPartChanged() else dropVideoCutout() }
        } else if (v != null) {
            videoPartChanged()
        } else {
            scheduleMotion()
        }
    }

    /** The other share choices (sound, song, song start, output); not part of undo. */
    fun setMotion(f: (MotionChoice) -> MotionChoice) {
        val m = f(doc.motion)
        if (m == doc.motion) return
        doc = doc.copy(motion = m)
        persist()
    }

    /** Reads the still frame of the part's new start; false when it could not be read. */
    private suspend fun refreshVideoFrame(): Boolean {
        val v = doc.video ?: return false
        val uri = Uri.parse(v.uri)
        val info = VideoSource.Info(v.durationMs, v.width, v.height, 0, v.hasAudio)
        val frame = withContext(Dispatchers.IO) { VideoSource.frame(ctx, uri, v.startMs, if (lowEnd) 1600 else 2048, info) } ?: return false
        if (doc.video?.uri != v.uri) return false
        setPhoto(frame, video = true)
        requestRender()
        return true
    }

    private suspend fun restoreVideo(v: PosterVideo) {
        val uri = Uri.parse(v.uri)
        val info = VideoSource.Info(v.durationMs, v.width, v.height, 0, v.hasAudio)
        val frame = withContext(Dispatchers.IO) { VideoSource.frame(ctx, uri, v.startMs, if (lowEnd) 1600 else 2048, info) }
        if (frame == null) {
            doc = doc.copy(video = null)
            persist()
            _messages.tryEmit(R.string.poster_msg_video_gone)
            return
        }
        setPhoto(frame, video = true)
        hasVideo = true
        // its cut-out, when it still fits the part
        val s = session ?: return
        val matte = withContext(Dispatchers.IO) { VideoCutout.find(s.videoCutDir, v.uri, v.startMs, loopSec * 1000L) } ?: return
        videoMatte = matte
        videoCutWanted = true
        cutQuality = matte.meta.quality
        val mask = withContext(Dispatchers.IO) { StickerLibrary.readMask(s.maskFile) }
        if (mask != null && mask.w == frame.width && mask.h == frame.height) {
            val m = Bitmap.createBitmap(mask.w, mask.h, Bitmap.Config.ALPHA_8)
            if (m.rowBytes == mask.w) {
                m.copyPixelsFromBuffer(ByteBuffer.wrap(mask.alpha))
                applyMask(m)
            }
        }
        hasCutout = true
        renderer.clear()
        requestRender()
    }

    fun removePhoto() {
        cancelCutout()
        dropVideoCut()
        hasVideo = false
        session?.let { s -> viewModelScope.launch(Dispatchers.IO) { s.clearPhoto() } }
        fullPhoto = null
        previewPhoto = null
        fullMask = null
        previewMask = null
        previewPerson = null
        highlights = emptyList()
        personBox = null
        hasPhoto = false
        hasCutout = false
        renderer.clear()
        change { it.copy(video = null, photo = PhotoState(dim = it.photo.dim, blur = it.photo.blur, cardLight = it.photo.cardLight, lightColor = it.photo.lightColor)) }
    }

    /** The photo's drawn size at zoom 1 and how far it may be shifted (the overhang). */
    fun photoOverhang(d: PosterDoc = doc): Pair<Float, Float> {
        val p = fullPhoto ?: return 0f to 0f
        val rot = ((d.photo.rotation % 360) + 360) % 360
        val rw = if (rot % 180 == 0) p.width else p.height
        val rh = if (rot % 180 == 0) p.height else p.width
        val base = max(d.w / rw.toFloat(), d.h / rh.toFloat()) * d.photo.zoom
        return abs(rw * base - d.w) / 2f to abs(rh * base - d.h) / 2f
    }

    fun clampPhoto(p: PhotoState, d: PosterDoc): PhotoState {
        val z = p.copy(zoom = p.zoom.coerceIn(0.3f, 3f))
        val (ox, oy) = photoOverhang(d.copy(photo = z))
        return z.copy(panX = z.panX.coerceIn(-ox, ox), panY = z.panY.coerceIn(-oy, oy))
    }

    fun updatePhoto(live: Boolean, f: (PhotoState) -> PhotoState) {
        val update: (PosterDoc) -> PosterDoc = { d -> d.copy(photo = clampPhoto(f(d.photo), d)) }
        if (live) live(update) else change(update)
    }

    /** "Fill screen" (cover) and "Fit whole" (the whole photo visible). */
    fun fitPhoto(whole: Boolean) {
        val p = fullPhoto ?: return
        updatePhoto(false) { ph ->
            val rot = ((ph.rotation % 360) + 360) % 360
            val rw = if (rot % 180 == 0) p.width else p.height
            val rh = if (rot % 180 == 0) p.height else p.width
            val cover = max(doc.w / rw.toFloat(), doc.h / rh.toFloat())
            val contain = min(doc.w / rw.toFloat(), doc.h / rh.toFloat())
            ph.copy(zoom = if (whole) contain / cover else 1f, panX = 0f, panY = 0f)
        }
    }

    // ---- cut-out ----------------------------------------------------------------------------------------------------

    fun runCutout() {
        if (doc.video != null) {
            runVideoCutout()
            return
        }
        val photo = fullPhoto ?: return
        if (cutoutProgress != null) return
        val cancel = PersonCutout.Cancel()
        cutoutCancel = cancel
        cutoutProgress = 0f
        cutoutJob =
            viewModelScope.launch {
                val started = SystemClock.uptimeMillis()
                // the network gives no progress: a smooth estimate while it runs
                val ticker = launch {
                    while (true) {
                        delay(120)
                        val p = cutoutProgress ?: break
                        if (p in 0.2f..0.88f) cutoutProgress = (p + (0.9f - p) * 0.045f).coerceAtMost(0.89f)
                    }
                }
                val result =
                    try {
                        withContext(Dispatchers.Default) { PersonCutout.run(ctx, photo, cancel) { p -> cutoutProgress = max(cutoutProgress ?: 0f, p) } }
                    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                        null
                    } catch (t: Throwable) {
                        Log.w("AuvalysPoster", "cut-out failed", t)
                        null
                    }
                ticker.cancel()
                cutoutProgress = null
                cutoutCancel = null
                if (cancel.cancelled) return@launch
                val mask = result?.mask
                if (mask == null) {
                    _messages.tryEmit(cutoutMessage(result?.problem, video = false))
                    return@launch
                }
                if (fullPhoto !== photo) return@launch
                Log.i("AuvalysPoster", "cut-out took ${SystemClock.uptimeMillis() - started} ms")
                session?.let { s ->
                    withContext(Dispatchers.IO) {
                        val buf = ByteBuffer.allocate(mask.rowBytes * mask.height)
                        mask.copyPixelsToBuffer(buf)
                        val bytes = if (mask.rowBytes == mask.width) buf.array() else ByteArray(mask.width * mask.height).also { out -> for (y in 0 until mask.height) System.arraycopy(buf.array(), y * mask.rowBytes, out, y * mask.width, mask.width) }
                        StickerLibrary.writeMask(s.maskFile, StickerMask(mask.width, mask.height, bytes))
                    }
                }
                applyMask(mask)
                // the light side of the person sets the shadow direction, unless the user chose one
                if (!doc.glass.directionTouched) {
                    val side = withContext(Dispatchers.Default) { PersonCutout.lightSide(photo, mask) }
                    val c = (side / 0.15f).coerceIn(-1f, 1f)
                    val dir = 90f - 50f * c
                    doc = doc.copy(glass = doc.glass.copy(shadowDirection = dir))
                    persist()
                }
                dirty = true
                requestRender()
            }
    }

    private suspend fun applyMask(mask: Bitmap) {
        val photo = fullPhoto ?: return
        val prevPhoto = previewPhoto ?: return
        fullMask = mask
        val pm = withContext(Dispatchers.Default) { Bitmap.createScaledBitmap(mask, prevPhoto.width, prevPhoto.height, true) }
        previewMask = pm
        previewPerson = withContext(Dispatchers.Default) { PersonCutout.personLayer(prevPhoto, pm) }
        personBox = withContext(Dispatchers.Default) { PersonCutout.bounds(mask) }
        hasCutout = true
        renderer.clear()
        @Suppress("UNUSED_VARIABLE") val unused = photo
    }

    /** Batal on the progress pill (and any new photo or video): the cut-out stops and is not made again by itself. */
    fun cancelCutout() {
        val wasRunning = cutoutProgress != null
        stopCutout()
        videoCutWanted = false
        if (wasRunning) scheduleMotion()
    }

    private fun stopCutout() {
        cutoutCancel?.cancel()
        cutoutJob?.cancel()
        cutoutProgress = null
        cutoutCancel = null
        cutting = null
    }

    /** The messages of a cut-out that gave no person (the same for a photo and a video, worded for each). */
    private fun cutoutMessage(problem: CutoutProblem?, video: Boolean): Int =
        when (problem) {
            CutoutProblem.NO_PERSON -> if (video) R.string.poster_msg_no_person_video else R.string.poster_msg_no_person
            CutoutProblem.OUT_OF_MEMORY -> R.string.poster_msg_out_of_memory
            else -> if (video) R.string.poster_msg_cutout_failed_video else R.string.poster_msg_cutout_failed
        }

    /** "Kembalikan latar": the person goes back into the photo or video (the cut-out is deleted). */
    fun removeCutout() {
        cancelCutout()
        dropVideoCut()
        clearStillCutout()
        session?.let { s -> viewModelScope.launch(Dispatchers.IO) { s.maskFile.delete() } }
        dirty = true
        requestRender()
    }

    /** Forgets the still's person (the photo, or the video's first frame). */
    private fun clearStillCutout() {
        fullMask = null
        previewMask = null
        previewPerson = null
        personBox = null
        hasCutout = false
        renderer.clear()
    }

    /** Closes and deletes the video's cut-out (its folder in the session). */
    private fun dropVideoCut() {
        videoMatte?.close()
        videoMatte = null
        session?.let { s -> VideoCutout.delete(s.videoCutDir) }
    }

    /** The video's part could not be read again: its cut-out cannot fit any more. */
    private fun dropVideoCutout() {
        if (videoMatte == null && cutoutProgress == null) return
        stopCutout()
        dropVideoCut()
        clearStillCutout()
        requestRender()
    }

    /** The video's cut-out when it fits the poster's part now (one that does not fit is never shown). */
    private val liveMatte: VideoMatte?
        get() {
            val v = doc.video ?: return null
            return videoMatte?.takeIf { it.covers(v.uri, v.startMs, loopSec * 1000L) }
        }

    /**
     * Mulai or the loop length changed (FEATURES.md 22.12): a cut-out that still covers the part stays (a shorter loop
     * from the same start); otherwise it is deleted at once and, when the user had asked for one, made again for the new
     * part (with the progress pill and Batal). A running one goes on only when it will cover the new part.
     */
    private fun videoPartChanged() {
        val v = doc.video ?: return
        val lengthMs = loopSec * 1000L
        val running = cutting
        if (cutoutProgress != null && running != null && running.first == v.uri && running.second == v.startMs && lengthMs <= running.third) return
        if (cutoutProgress == null && liveMatte != null) {
            scheduleMotion()
            return
        }
        val again = videoCutWanted
        stopCutout()
        dropVideoCut()
        clearStillCutout()
        requestRender()
        if (again) runVideoCutout()
    }

    /**
     * "Kualitas potong" (FEATURES.md 22.12): a cut-out made (or being made) at the other quality is made again at this
     * one, as after another Mulai.
     */
    fun chooseCutQuality(q: CutQuality) {
        if (q == cutQuality) return
        cutQuality = q
        if (doc.video == null || !(videoCutWanted || cutoutProgress != null)) return
        stopCutout()
        dropVideoCut()
        clearStillCutout()
        requestRender()
        runVideoCutout()
    }

    /**
     * The cut-out of a video (FEATURES.md 22.12): first the part's first frame at full quality as for a photo (the
     * editor's still and the picture export, 0-10 %), then every frame of the part and of the 0.4 s before it
     * ([VideoCutout], 10-100 %). The person shows only when both are done; the motion rests meanwhile.
     */
    private fun runVideoCutout() {
        val v = doc.video ?: return
        val still = fullPhoto ?: return
        val s = session ?: return
        if (cutoutProgress != null) return
        videoCutWanted = true
        val lengthMs = loopSec * 1000L
        val start = v.startMs
        val quality = cutQuality
        val cancel = PersonCutout.Cancel()
        cutoutCancel = cancel
        cutoutProgress = 0f
        cutting = Triple(v.uri, start, lengthMs)
        scheduleMotion()
        val report: (Float) -> Unit = { p -> if (cutoutCancel === cancel && !cancel.cancelled) cutoutProgress = max(cutoutProgress ?: 0f, p) }
        cutoutJob =
            viewModelScope.launch {
                val started = SystemClock.uptimeMillis()
                var stillMask: Bitmap? = null
                var matte: VideoMatte? = null
                var problem: CutoutProblem? = null
                try {
                    val res = withContext(Dispatchers.Default) { PersonCutout.run(ctx, still, cancel) { p -> report(0.1f * p) } }
                    stillMask = res.mask
                    // no person on the first frame is not the end: the person may come later in the part
                    if (res.problem != null && res.problem != CutoutProblem.NO_PERSON) {
                        problem = res.problem
                    } else {
                        val dir = java.io.File(s.videoCutDir, "c" + System.currentTimeMillis().toString(36))
                        val out =
                            withContext(Dispatchers.Default) {
                                // the video's matte starts from the still's photo-quality cut-out
                                VideoCutout.run(ctx, Uri.parse(v.uri), v.width, v.height, start, lengthMs, PosterClip.loopFadeMs(start), still, stillMask, dir, lowEnd, quality, cancel) { p -> report(0.1f + 0.9f * p) }
                            }
                        matte = out.matte
                        problem = out.problem
                    }
                } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                    matte?.close()
                    return@launch
                } catch (t: Throwable) {
                    Log.w("AuvalysCutout", "video cut-out failed", t)
                    problem = if (t is OutOfMemoryError) CutoutProblem.OUT_OF_MEMORY else CutoutProblem.FAILED
                }
                if (cutoutCancel !== cancel || cancel.cancelled) {
                    matte?.close()
                    return@launch
                }
                cutoutProgress = null
                cutoutCancel = null
                cutting = null
                val now = doc.video
                if (matte == null || now == null || fullPhoto !== still || !matte.covers(now.uri, now.startMs, loopSec * 1000L)) {
                    matte?.close()
                    if (matte == null) {
                        videoCutWanted = false
                        _messages.tryEmit(cutoutMessage(problem, video = true))
                    }
                    scheduleMotion()
                    return@launch
                }
                Log.i("AuvalysCutout", "video cut-out with its still took ${SystemClock.uptimeMillis() - started} ms")
                // only the newest cut-out stays on the disk
                s.videoCutDir.listFiles()?.forEach { if (it != matte.dir) it.deleteRecursively() }
                videoMatte = matte
                if (stillMask != null) {
                    val m = stillMask
                    withContext(Dispatchers.IO) {
                        val buf = ByteBuffer.allocate(m.rowBytes * m.height)
                        m.copyPixelsToBuffer(buf)
                        val bytes = if (m.rowBytes == m.width) buf.array() else ByteArray(m.width * m.height).also { o -> for (y in 0 until m.height) System.arraycopy(buf.array(), y * m.rowBytes, o, y * m.width, m.width) }
                        StickerLibrary.writeMask(s.maskFile, StickerMask(m.width, m.height, bytes))
                    }
                    applyMask(m)
                    if (!doc.glass.directionTouched) {
                        val side = withContext(Dispatchers.Default) { PersonCutout.lightSide(still, m) }
                        val c = (side / 0.15f).coerceIn(-1f, 1f)
                        doc = doc.copy(glass = doc.glass.copy(shadowDirection = 90f - 50f * c))
                        persist()
                    }
                }
                hasCutout = true
                renderer.clear()
                dirty = true
                requestRender()
            }
    }

    // ---- stickers and texts -----------------------------------------------------------------------------------------

    fun refreshStickers() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { StickerLibrary.list(ctx) }
            myStickers = list
            for (e in list) {
                if (thumbs.containsKey(e.id)) continue
                withContext(Dispatchers.IO) { StickerLibrary.thumbnail(ctx, e.id) }?.let { thumbs[e.id] = it.asImageBitmap() }
            }
        }
    }

    private fun loadUserStickers(d: PosterDoc) {
        val need = d.stickers.mapNotNull { it.userId }.filter { it !in userBitmaps }
        if (need.isEmpty()) return
        viewModelScope.launch {
            for (id in need) {
                val b = withContext(Dispatchers.IO) { StickerLibrary.load(ctx, id) } ?: continue
                userBitmaps[id] = b
                userAlpha[id] = b.extractAlpha()
            }
            requestRender()
        }
    }

    fun addBuiltIn(kind: StickerKind) {
        if (doc.stickers.size >= MAX_STICKERS) {
            _messages.tryEmit(R.string.poster_msg_sticker_limit)
            return
        }
        val uid = UUID.randomUUID().toString().take(10)
        val r = Random(uid.hashCode())
        change { d -> d.copy(stickers = d.stickers + StickerItem(uid, kind, null, d.w / 2f + (r.nextFloat() - 0.5f) * 240f, d.h * 0.3f + r.nextFloat() * d.h * 0.25f)) }
        selection = Selection.Sticker(uid)
    }

    /** Places a sticker from My stickers on the poster. */
    fun placeUserSticker(id: String) {
        if (doc.stickers.size >= MAX_STICKERS) {
            _messages.tryEmit(R.string.poster_msg_sticker_limit)
            return
        }
        viewModelScope.launch {
            val b = userBitmaps[id] ?: withContext(Dispatchers.IO) { StickerLibrary.load(ctx, id) }?.also { userBitmaps[id] = it; userAlpha[id] = it.extractAlpha() }
            if (b == null) {
                _messages.tryEmit(R.string.poster_msg_sticker_unreadable)
                return@launch
            }
            val uid = UUID.randomUUID().toString().take(10)
            change { d -> d.copy(stickers = d.stickers + StickerItem(uid, StickerKind.USER, id, d.w / 2f, d.h * 0.42f)) }
            selection = Selection.Sticker(uid)
        }
    }

    /** A sticker was saved in the sticker editor: refresh the library and the poster's copies of it. */
    fun stickerSaved(id: String, place: Boolean) {
        userBitmaps.remove(id)
        userAlpha.remove(id)
        thumbs.remove(id)
        refreshStickers()
        if (place) placeUserSticker(id) else {
            loadUserStickers(doc)
            requestRender()
        }
    }

    /** Removing from My stickers also removes its copies from the poster (undo brings them back). */
    fun removeFromLibrary(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { StickerLibrary.remove(ctx, id) }
            thumbs.remove(id)
            refreshStickers()
            if (doc.stickers.any { it.userId == id }) change { d -> d.copy(stickers = d.stickers.filter { it.userId != id }) }
        }
    }

    fun updateSticker(uid: String, live: Boolean, f: (StickerItem) -> StickerItem) {
        val update: (PosterDoc) -> PosterDoc = { d ->
            d.copy(stickers = d.stickers.map { if (it.uid == uid) f(it).let { s -> s.copy(x = s.x.coerceIn(0f, d.w.toFloat()), y = s.y.coerceIn(0f, d.h.toFloat()), size = s.size.coerceIn(0.25f, 4f), turn = wrap180(s.turn)) } else it })
        }
        if (live) live(update) else change(update)
    }

    fun duplicateSticker(uid: String) {
        val s = doc.stickers.firstOrNull { it.uid == uid } ?: return
        if (doc.stickers.size >= MAX_STICKERS) {
            _messages.tryEmit(R.string.poster_msg_sticker_limit)
            return
        }
        val copy = s.copy(uid = UUID.randomUUID().toString().take(10), x = min(doc.w.toFloat(), s.x + 56f), y = min(doc.h.toFloat(), s.y + 56f))
        change { d -> d.copy(stickers = d.stickers + copy) }
        selection = Selection.Sticker(copy.uid)
    }

    fun deleteSticker(uid: String) {
        change { d -> d.copy(stickers = d.stickers.filter { it.uid != uid }) }
        selection = Selection.None
    }

    fun addText(text: String) {
        val t = cleanText(text) ?: return
        if (doc.texts.size >= MAX_TEXTS) {
            _messages.tryEmit(R.string.poster_msg_text_limit)
            return
        }
        val uid = UUID.randomUUID().toString().take(10)
        var item = TextItem(uid, t, x = doc.w / 2f, y = doc.h * 0.42f)
        // long text starts smaller so it fits 84 % of the width
        val width = Decorations.look(item, coverColors.main).width
        if (width > doc.w * 0.84f) item = item.copy(size = (doc.w * 0.84f / width).coerceIn(0.3f, 1f))
        change { d -> d.copy(texts = d.texts + item) }
        selection = Selection.Text(uid)
    }

    fun editText(uid: String, text: String) {
        val t = cleanText(text) ?: return
        updateText(uid, false) { it.copy(text = t) }
    }

    /** At most 80 characters and 3 lines; empty text is refused. */
    fun cleanText(text: String): String? {
        val lines = text.replace("\r", "").split('\n').take(3).joinToString("\n").take(80).trimEnd()
        return lines.takeIf { it.isNotBlank() }
    }

    fun updateText(uid: String, live: Boolean, f: (TextItem) -> TextItem) {
        val update: (PosterDoc) -> PosterDoc = { d ->
            d.copy(texts = d.texts.map { if (it.uid == uid) f(it).let { t -> t.copy(x = t.x.coerceIn(0f, d.w.toFloat()), y = t.y.coerceIn(0f, d.h.toFloat()), size = t.size.coerceIn(0.3f, 4f), turn = wrap180(t.turn)) } else it })
        }
        if (live) live(update) else change(update)
    }

    fun duplicateText(uid: String) {
        val t = doc.texts.firstOrNull { it.uid == uid } ?: return
        if (doc.texts.size >= MAX_TEXTS) {
            _messages.tryEmit(R.string.poster_msg_text_limit)
            return
        }
        val copy = t.copy(uid = UUID.randomUUID().toString().take(10), x = min(doc.w.toFloat(), t.x + 56f), y = min(doc.h.toFloat(), t.y + 56f))
        change { d -> d.copy(texts = d.texts + copy) }
        selection = Selection.Text(copy.uid)
    }

    fun deleteText(uid: String) {
        change { d -> d.copy(texts = d.texts.filter { it.uid != uid }) }
        selection = Selection.None
    }

    val coverMainColors: List<Int> get() = coverColors.main

    /** A user sticker's picture once loaded (for its true outline in hit tests). */
    fun userSticker(id: String?): Bitmap? = id?.let { userBitmaps[it] }

    // ---- preview / export inputs ------------------------------------------------------------------------------------

    private fun previewInput(): RenderInput {
        val pp = previewPhoto
        val layer = if (pp != null && fullPhoto != null) PhotoLayer(pp, fullPhoto!!.width, fullPhoto!!.height, previewPerson, previewMask) else null
        return RenderInput(covers, coverColors, layer, highlights, HashMap(userBitmaps), HashMap(userAlpha), fonts, personBox, videoPerson = liveMatte != null)
    }

    /** The render input for hit tests in the editor (same geometry as the preview). */
    fun hitInput(): RenderInput = previewInput()

    private suspend fun renderFull(): Bitmap? =
        withContext(Dispatchers.Default) {
            val exportRenderer = PosterRenderer()
            try {
                val photo = fullPhoto
                val mask = fullMask
                val shown = photo?.let { enhance.resultFor(it) ?: it }
                val person = if (shown != null && mask != null) PersonCutout.personLayer(shown, mask) else null
                val layer = if (photo != null) PhotoLayer(shown!!, photo.width, photo.height, person, mask) else null
                val input = RenderInput(covers, coverColors, layer, highlights, HashMap(userBitmaps), HashMap(userAlpha), fonts, personBox)
                val out = exportRenderer.render(doc, input, 1f, full = true)
                person?.recycle()
                out
            } catch (e: OutOfMemoryError) {
                System.gc()
                null
            } catch (t: Throwable) {
                Log.w("AuvalysPoster", "export failed", t)
                null
            } finally {
                exportRenderer.clear()
            }
        }

    // ---- the share sheet (FEATURES.md 22.12) ----------------------------------------------------------------------

    private fun shareDir(): java.io.File {
        val dir = java.io.File(ctx.cacheDir, "shared/poster").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 60 * 60 * 1000L
        dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
        return dir
    }

    /** Opens the share sheet (Bagikan and Simpan). */
    fun openSheet() {
        if (export is PosterExport.Done) export = PosterExport.Idle
        // the song's part is fixed when the sheet opens (where it plays now, or 30 % in), so it does not drift
        val m = doc.motion
        val song = doc.songs.getOrNull(m.songIndex)
        if (song != null && m.songStartMs < 0) {
            val start = PosterClip.songStart(-1, playingMs(song.id), loopSec * 1000L, (song.durationSec ?: 0) * 1000L)
            setMotion { it.copy(songStartMs = start) }
        }
        sheetOpen = true
    }

    /** Picks what the sheet makes (a finished file of another kind is let go). */
    fun chooseOutput(o: MotionOutput) {
        setMotion { it.copy(output = o) }
        resetExport()
    }

    /** A choice changed after the file was made: the sheet offers to make it again. */
    fun resetExport() {
        if (export is PosterExport.Done) export = PosterExport.Idle
    }

    /** Where [songId] plays now when the player plays it (ms), else -1. */
    fun playingMs(songId: String): Long = com.auvalys.music.feature.lyrics.PlayerHub.player?.takeIf { it.currentMediaItem?.mediaId == songId }?.currentPosition ?: -1L

    // ---- the video's quality and frame rate (FEATURES.md 22.12), remembered across posters ----

    /** The size class the user chose last (0 = never: the performance mode's "Kualitas video bagikan"). */
    var videoHeightChoice by mutableIntStateOf(runCatching { ctx.graph.prefs.now(VideoQuality.Height) }.getOrDefault(0))
        private set
    var videoFpsChoice by mutableIntStateOf(runCatching { ctx.graph.prefs.now(VideoQuality.Fps) }.getOrDefault(VideoQuality.DEFAULT_FPS))
        private set

    /** Test builds: the files "sharevid-720p" / "sharevid-1080p" force the size class (16.12). */
    private val forcedHeight: Int? by lazy { com.auvalys.music.feature.lyrics.share.VideoExport.forcedHeight(ctx) }

    /** The size classes offered for the poster's shape (what the phone's encoder makes; no 2K on a weak phone). */
    fun videoHeights(): List<Int> = forcedHeight?.let { listOf(it) } ?: VideoQuality.Encoders.heights(doc.shape).filter { it < 1440 || !lowEnd }

    /** The size class used: the user's last choice, at first the performance mode's 720p or 1080p. */
    fun videoHeight(): Int = forcedHeight ?: VideoQuality.height(videoHeightChoice, if (com.auvalys.music.feature.performance.PerfMode.current.video1080) 1080 else 720, videoHeights())

    fun videoFpsOptions(): List<Int> = VideoQuality.Encoders.fps(doc.shape, videoHeight())

    fun videoFps(): Int = VideoQuality.fps(videoFpsChoice, videoFpsOptions())

    fun chooseVideoHeight(h: Int) {
        videoHeightChoice = h
        ctx.graph.prefs.put(VideoQuality.Height, h)
        resetExport()
    }

    fun chooseVideoFps(f: Int) {
        videoFpsChoice = f
        ctx.graph.prefs.put(VideoQuality.Fps, f)
        resetExport()
    }

    /** The video size of the export. */
    fun videoSize(): Pair<Int, Int> = VideoQuality.size(doc.shape, videoHeight())

    /** Makes what the sheet's choice says: the MP4, the motion photo or the picture. */
    fun makeExport() {
        if (export is PosterExport.Running) return
        val output = doc.motion.output
        export = PosterExport.Running(output, 0f)
        scheduleMotion()
        if (output == MotionOutput.PICTURE) {
            exportJob =
                viewModelScope.launch {
                    val bmp = renderFull()
                    val format = if (doc.format == ExportFormat.PNG) ImageSaver.Format.PNG else ImageSaver.Format.JPEG
                    val file = java.io.File(shareDir(), ImageSaver.timestampName("Rinn-Music-Poster") + "." + format.ext)
                    val ok = bmp != null && withContext(Dispatchers.IO) { runCatching { file.outputStream().use { o -> writeStill(bmp, format, o) } }.getOrDefault(false) }
                    bmp?.recycle()
                    finishExport(if (ok) PosterExport.Done(output, file, format.mime, if (format == ImageSaver.Format.PNG) VideoMaker.SaveKind.PNG else VideoMaker.SaveKind.JPEG) else null)
                }
            return
        }
        val d = doc
        val base = ImageSaver.timestampName("Rinn-Music-Poster")
        val mp4 = java.io.File(shareDir(), "$base.mp4")
        exportJob =
            viewModelScope.launch {
                // the video's cut-out person, when it fits the part
                val matte = liveMatte
                val input = withContext(Dispatchers.Default) { exportInput(videoPerson = matte != null) }
                val song = d.songs.getOrNull(d.motion.songIndex) ?: d.songs.firstOrNull()
                val playing = song?.let { playingMs(it.id) } ?: -1L
                val job = PosterVideoJob(ctx, ctx.graph, d, input, videoHeight(), videoFps(), playing, mp4, matte, VideoQuality.forcedBitrate(ctx))
                videoJob = job
                try {
                    job.prepare()
                } catch (e: OutOfMemoryError) {
                    finishExport(null)
                    return@launch
                } catch (t: Throwable) {
                    Log.w("AuvalysPoster", "video export could not start", t)
                    finishExport(null)
                    return@launch
                }
                if (videoJob !== job) return@launch
                job.start(
                    onDone = { file, took ->
                        Log.i("AuvalysPoster", "poster video ${job.size.first}x${job.size.second} ${job.lengthMs} ms made in $took ms")
                        if (output == MotionOutput.VIDEO) {
                            finishExport(PosterExport.Done(output, file, "video/mp4", VideoMaker.SaveKind.VIDEO))
                        } else {
                            viewModelScope.launch { finishExport(motionPhoto(file, base)) }
                        }
                    },
                    onError = { finishExport(null) },
                )
                while (export is PosterExport.Running && videoJob === job) {
                    export = PosterExport.Running(output, job.progress * (if (output == MotionOutput.MOTION_PHOTO) 0.92f else 1f))
                    delay(120)
                }
            }
    }

    /** The JPEG still with [mp4] inside it ("...MP.jpg"); the MP4 itself is removed. */
    private suspend fun motionPhoto(mp4: java.io.File, base: String): PosterExport? {
        val bmp = renderFull() ?: return null
        val target = java.io.File(shareDir(), MotionPhoto.fileName(base))
        val ok =
            withContext(Dispatchers.IO) {
                runCatching {
                    val jpeg = java.io.ByteArrayOutputStream().also { writeStill(bmp, ImageSaver.Format.JPEG, it) }.toByteArray()
                    MotionPhoto.write(jpeg, mp4, target, presentationTimestampUs = 0)
                    true
                }.onFailure { Log.w("AuvalysPoster", "motion photo failed", it) }.getOrDefault(false)
            }
        bmp.recycle()
        mp4.delete()
        return if (ok) PosterExport.Done(MotionOutput.MOTION_PHOTO, target, "image/jpeg", VideoMaker.SaveKind.MOTION_PHOTO) else null
    }

    private fun writeStill(bmp: Bitmap, format: ImageSaver.Format, out: java.io.OutputStream): Boolean {
        val q = if (format == ImageSaver.Format.PNG) 100 else doc.jpegQuality.coerceIn(1, 100)
        val src =
            if (format == ImageSaver.Format.JPEG && bmp.hasAlpha()) {
                Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888).also { android.graphics.Canvas(it).apply { drawColor(android.graphics.Color.BLACK); drawBitmap(bmp, 0f, 0f, null) } }
            } else {
                bmp
            }
        val ok = src.compress(format.compress, q, out)
        if (src !== bmp) src.recycle()
        return ok
    }

    private fun finishExport(result: PosterExport?) {
        videoJob = null
        export = result ?: PosterExport.Idle
        if (result == null) _messages.tryEmit(R.string.poster_msg_export_failed)
        else if (!sheetOpen) sheetOpen = true
        scheduleMotion()
    }

    fun cancelExport() {
        exportJob?.cancel()
        videoJob?.cancel()
        videoJob = null
        export = PosterExport.Idle
        scheduleMotion()
    }

    /** Sends the finished file to [target]; false when the app was missing (the share sheet opened instead). */
    fun sendTo(context: Context, target: ShareTarget): Boolean {
        val done = export as? PosterExport.Done ?: return true
        val uri = runCatching { androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", done.file) }.getOrNull() ?: return true
        return ShareTargets.send(context, target, uri, done.mime)
    }

    /** Saves the finished file into the gallery. */
    fun saveExport() {
        val done = export as? PosterExport.Done ?: return
        viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) { VideoMaker.saveToGallery(ctx, done.file, ImageSaver.timestampName("Rinn-Music-Poster"), done.kind) }
            if (uri != null) dirty = false
            _messages.tryEmit(
                when {
                    uri == null -> R.string.poster_msg_save_failed
                    done.output == MotionOutput.VIDEO -> R.string.poster_msg_video_saved
                    else -> R.string.poster_msg_saved
                },
            )
        }
    }

    /**
     * The export's render input: the full photo, person and matte (a video: its frame, no glints of its own; with its
     * cut-out [videoPerson], the person comes with every frame).
     */
    private fun exportInput(videoPerson: Boolean = false): RenderInput {
        val photo = fullPhoto
        val mask = fullMask
        val shown = photo?.let { enhance.resultFor(it) ?: it }
        val person = if (shown != null && mask != null && doc.video == null) PersonCutout.personLayer(shown, mask) else null
        val layer = if (photo != null) PhotoLayer(shown!!, photo.width, photo.height, person, if (doc.video == null) mask else null) else null
        return RenderInput(covers, coverColors, layer, highlights, HashMap(userBitmaps), HashMap(userAlpha), fonts, personBox, videoPerson = videoPerson)
    }

    fun message(res: Int) {
        _messages.tryEmit(res)
    }

    /** Leaving the poster deletes its working folder. */
    fun leave() {
        stopCutout()
        videoMatte?.close()
        videoMatte = null
        session?.delete()
        session = null
    }

    override fun onCleared() {
        enhance.release()
        stopCutout()
        videoMatte?.close()
        videoMatte = null
        motionJob?.cancel()
        motionPreview.release()
        videoJob?.cancel()
        renderSignal.close()
        renderer.clear()
        renderDispatcher.close()
        PersonCutout.release()
    }

    companion object {
        fun wrap180(a: Float): Float {
            var x = a % 360f
            if (x > 180f) x -= 360f
            if (x < -180f) x += 360f
            return x
        }
    }
}
