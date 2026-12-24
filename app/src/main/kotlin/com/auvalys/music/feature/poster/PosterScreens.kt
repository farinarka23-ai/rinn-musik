package com.auvalys.music.feature.poster

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil3.compose.AsyncImage
import com.auvalys.music.R
import com.auvalys.music.feature.poster.render.CardPainter
import com.auvalys.music.feature.poster.render.Decorations
import com.auvalys.music.feature.poster.stickers.StickerEditorHost
import com.auvalys.music.feature.poster.stickers.StickerEditorState
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

@Composable
fun PosterRoot(vm: PosterViewModel, onFinish: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(vm) { vm.messages.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() } }
    val stickerEditor = remember { mutableStateOf<StickerEditorState?>(null) }
    LaunchedEffect(vm.session) {
        val s = vm.session ?: return@LaunchedEffect
        if (stickerEditor.value == null) StickerEditorState.restore(context, s)?.let { stickerEditor.value = it }
    }
    Box(Modifier.fillMaxSize().background(PosterUi.Page)) {
        when (vm.stage) {
            PosterStage.LOADING -> Centered { CircularProgressIndicator(color = PosterUi.Text, strokeWidth = 2.5.dp, modifier = Modifier.size(32.dp)) }
            PosterStage.EMPTY -> {
                BackHandler(onBack = onFinish)
                Centered { Text(stringResource(R.string.poster_empty), style = Au.type.body, color = PosterUi.Muted) }
                Box(Modifier.statusBarsPadding()) { TitleBar("", onFinish) }
            }
            PosterStage.PICKER -> Picker(vm, onBack = onFinish)
            PosterStage.EDITOR -> Editor(vm, onFinish, openStickerEditor = { stickerEditor.value = it })
        }
        stickerEditor.value?.let { st ->
            StickerEditorHost(st, onClose = { savedId, place, next ->
                stickerEditor.value = next
                if (savedId != null) vm.stickerSaved(savedId, place)
            })
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }

/** Back chevron and a bold title, as at the top of the old poster screens; [actions] sit on the right. */
@Composable
private fun TitleBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(AuIcons.Back, null, tint = PosterUi.Text, modifier = Modifier.size(24.dp)) }
        Text(title, style = Au.type.title.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 22.sp), color = PosterUi.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 4.dp))
        actions()
    }
}

// ---- song picker ------------------------------------------------------------------------------------------------

/** Rows with cover, bold title, artist and a round check mark; at 5 picked the others dim to 45 % and cannot be tapped. */
@Composable
fun SongChecklist(vm: PosterViewModel, selected: Set<String>, onToggle: (String) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 8.dp)) {
        items(vm.sources, key = { it.id }) { song ->
            val on = song.id in selected
            val full = selected.size >= MAX_SONGS && !on
            Row(
                Modifier.fillMaxWidth().alpha(if (full) 0.45f else 1f).clickable(enabled = !full) { onToggle(song.id) }.padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(7.dp)).background(PosterUi.Pill)) {
                    if (song.coverUrl != null) AsyncImage(model = com.auvalys.music.feature.share.Gfx.sized(song.coverUrl, 144), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.title, style = Au.type.item.copy(fontWeight = FontWeight.Bold, fontSize = 17.sp), color = PosterUi.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(song.artist, style = Au.type.small.copy(fontWeight = FontWeight.Bold, fontSize = 13.sp), color = PosterUi.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(12.dp))
                RoundCheck(on, Modifier.size(26.dp))
            }
        }
    }
}

@Composable
private fun Picker(vm: PosterViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        TitleBar(stringResource(R.string.poster_pick_title), onBack)
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 8.dp).height(37.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.poster_pick_count, vm.picked.size), style = Au.type.item.copy(fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 20.sp), color = PosterUi.Text, modifier = Modifier.weight(1f))
            PPill(stringResource(R.string.poster_pick_first_five)) { vm.pickFirstFive() }
        }
        SongChecklist(vm, vm.picked, vm::togglePick, Modifier.weight(1f))
        // a full-width "Next": white once a song is picked, grey before
        val ready = vm.picked.isNotEmpty()
        val bg by animateColorAsState(if (ready) Color.White else PosterUi.Disabled, label = "next")
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).height(37.dp).clip(RoundedCornerShape(50))
                .background(bg)
                .clickable(enabled = ready) { vm.openEditor() },
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.poster_next), style = Au.type.button.copy(fontWeight = FontWeight.Bold, fontSize = 15.sp), color = if (ready) PosterUi.Ink else PosterUi.Muted)
        }
    }
}

// ---- editor -----------------------------------------------------------------------------------------------------

@Composable
private fun Editor(vm: PosterViewModel, onFinish: () -> Unit, openStickerEditor: (StickerEditorState) -> Unit) {
    var confirmLeave by remember { mutableStateOf(false) }
    BackHandler {
        if (vm.selection != Selection.None) vm.selection = Selection.None
        else if (vm.needsLeaveConfirmation) confirmLeave = true
        else onFinish()
    }
    if (confirmLeave) {
        PosterDialog(
            title = stringResource(R.string.poster_leave_title),
            text = stringResource(R.string.poster_leave_text),
            confirm = stringResource(R.string.poster_leave),
            dismiss = stringResource(R.string.poster_stay),
            onConfirm = {
                confirmLeave = false
                onFinish()
            },
            onDismiss = { confirmLeave = false },
        )
    }
    val screenH = LocalConfiguration.current.screenHeightDp
    val panelH = (screenH * 0.34f).coerceIn(200f, 330f).dp
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // top bar: back and title, undo, share, save
        TitleBar(stringResource(R.string.poster_editor_title), onBack = { if (vm.needsLeaveConfirmation) confirmLeave = true else onFinish() }) {
            IconButton(onClick = vm::undo, enabled = vm.canUndo) {
                Icon(PosterIcons.Undo, stringResource(R.string.poster_undo), tint = if (vm.canUndo) PosterUi.Text else PosterUi.Faint, modifier = Modifier.size(24.dp))
            }
            // Bagikan and Simpan both open the share sheet (video, moving photo or picture)
            IconButton(onClick = vm::openSheet, enabled = !vm.busy) {
                Icon(PosterIcons.Share, stringResource(R.string.poster_share), tint = if (vm.busy) PosterUi.Faint else PosterUi.Text, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(4.dp))
            val making = vm.export is PosterExport.Running
            val saveBg by animateColorAsState(if (vm.busy || making) Color(0xFF8D939D) else Color.White, label = "save")
            Box(
                Modifier.height(42.dp).clip(RoundedCornerShape(50)).background(saveBg)
                    .clickable(enabled = !vm.busy, onClick = vm::openSheet)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(if (making) R.string.poster_saving else R.string.poster_save), style = Au.type.button.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp), color = PosterUi.Ink)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
            PosterCanvas(vm)
            vm.cutoutProgress?.let { p -> CutoutPill(p, onCancel = vm::cancelCutout, modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp)) }
            // the HD enhance of a photo (FEATURES.md 22.13), under the cut-out's pill when both show
            vm.enhance.progress?.let { p -> ProgressPill(stringResource(R.string.poster_enhance_running, (p * 100).toInt()), p, onCancel = vm.enhance::cancel, modifier = Modifier.align(Alignment.TopCenter).padding(top = if (vm.cutoutProgress != null) 62.dp else 10.dp)) }
            // the sheet was closed while the video is being made: its progress stays in view
            (vm.export as? PosterExport.Running)?.takeIf { !vm.sheetOpen }?.let { r ->
                ProgressPill(
                    if (r.output == MotionOutput.PICTURE) stringResource(R.string.poster_making_picture) else stringResource(if (r.output == MotionOutput.VIDEO) R.string.poster_making_video else R.string.poster_making_motion_photo, (r.progress * 100).toInt()),
                    r.progress,
                    onCancel = vm::cancelExport,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp),
                )
            }
            if (vm.busy) Box(Modifier.align(Alignment.Center)) { CircularProgressIndicator(color = PosterUi.Text, strokeWidth = 2.5.dp, modifier = Modifier.size(36.dp)) }
        }
        ShapeRow(vm)
        TabRow(vm)
        // the panel colour runs under the navigation bar; its content keeps the full panel height above it
        Box(Modifier.fillMaxWidth().background(PosterUi.Panel).navigationBarsPadding().height(panelH)) {
            PosterPanel(vm, openStickerEditor)
        }
    }
    if (vm.sheetOpen) PosterShareSheet(vm)
}

/** "Memotong latar... 45%  Batal" over the top of the preview while the cut-out runs. */
@Composable
private fun CutoutPill(progress: Float, onCancel: () -> Unit, modifier: Modifier) = ProgressPill(stringResource(R.string.poster_cutout_running, (progress * 100).toInt()), progress, onCancel, modifier)

/** A dark pill with a progress ring, [text] and Batal, over the top of the preview. */
@Composable
private fun ProgressPill(text: String, progress: Float, onCancel: () -> Unit, modifier: Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(50)).background(Color(0xE61A1C21)).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(progress = { progress }, color = Color.White, trackColor = Color.White.copy(alpha = 0.22f), strokeWidth = 2.dp, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = Au.type.small.copy(fontWeight = FontWeight.Bold, fontSize = 15.sp), color = PosterUi.Text)
        Text(
            stringResource(R.string.poster_cancel),
            style = Au.type.small.copy(fontWeight = FontWeight.Bold, fontSize = 15.sp),
            color = PosterUi.Text,
            modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onCancel).padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

/** The letterboxed live preview with every gesture of 22.2. */
@Composable
private fun PosterCanvas(vm: PosterViewModel) {
    val doc = vm.doc
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val scale = min(boxW / doc.w, boxH / doc.h)
        val vw = doc.w * scale
        val vh = doc.h * scale
        val left = (boxW - vw) / 2f
        val top = (boxH - vh) / 2f
        val slop = LocalViewConfiguration.current.touchSlop
        val density = androidx.compose.ui.platform.LocalDensity.current
        Box(
            Modifier.fillMaxSize().pointerInput(doc.w, doc.h, scale) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    vm.touching = true
                    fun toPoster(o: Offset) = Offset((o.x - left) / scale, (o.y - top) / scale)
                    val start = toPoster(down.position)
                    val hit = PosterHits.hit(vm, start)
                    var moved = false
                    var multi = false
                    var last = mapOf(down.id to down.position)
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        val now = pressed.associate { it.id to it.position }
                        if (pressed.size >= 2) multi = true
                        val common = now.keys.intersect(last.keys)
                        if (common.isNotEmpty()) {
                            val travelled = hypot(down.position.x - (now[down.id]?.x ?: down.position.x), down.position.y - (now[down.id]?.y ?: down.position.y))
                            if (!moved && (travelled > slop || multi)) moved = true
                            if (moved) {
                                PosterHits.apply(vm, hit, common.map { toPoster(last.getValue(it)) }, common.map { toPoster(now.getValue(it)) }, start)
                                event.changes.forEach(PointerInputChange::consume)
                            }
                        }
                        last = now
                    }
                    if (moved) vm.endLive() else PosterHits.tap(vm, hit)
                    vm.touching = false
                }
            },
        ) {
            val place = Modifier.offset(x = with(density) { left.toDp() }, y = with(density) { top.toDp() }).size(with(density) { vw.toDp() }, with(density) { vh.toDp() }).clip(RoundedCornerShape(10.dp))
            // the moving preview (over a video: the video plays under it, unless the preview draws it itself with the
            // cut-out person, so the person stays on its frame); the still while editing
            val frame = vm.motionFrame
            val video = doc.video
            if (frame != null && frame.videoUnder && video != null && doc.background == Background.ORIGINAL) {
                PosterVideoLayer(vm, video, frame, scale, place)
            }
            val img = frame?.image ?: vm.preview
            if (img != null) Image(img, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = place)
            if (com.auvalys.music.feature.performance.PerfMode.current.smoothMotion && doc.cards.isNotEmpty()) {
                Box(
                    Modifier.offset(x = with(density) { (left + vw).toDp() } - 44.dp, y = with(density) { top.toDp() } + 8.dp).size(36.dp).clip(RoundedCornerShape(50)).background(Color(0x66000000)).clickable(onClick = vm::toggleMotion),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (vm.motionPaused) AuIcons.Play else AuIcons.Pause, stringResource(if (vm.motionPaused) R.string.poster_motion_play else R.string.poster_motion_pause), tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
            // selection outline and corner handle
            Canvas(Modifier.fillMaxSize()) {
                val sel = vm.selection
                val outline = PosterHits.selectionBox(vm, sel) ?: return@Canvas
                val (cx, cy, size) = outline.first
                val turn = outline.second
                val c = Offset(left + cx * scale, top + cy * scale)
                val s = Size(size.width * scale, size.height * scale)
                rotate(turn, pivot = c) {
                    drawRect(Color.White.copy(alpha = 0.9f), topLeft = Offset(c.x - s.width / 2f, c.y - s.height / 2f), size = s, style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
                    if (sel !is Selection.Card) {
                        drawCircle(Color.White, radius = 9.dp.toPx(), center = Offset(c.x + s.width / 2f, c.y + s.height / 2f))
                        drawCircle(Color(0xFF2F8FE0), radius = 6.dp.toPx(), center = Offset(c.x + s.width / 2f, c.y + s.height / 2f))
                    }
                }
            }
        }
    }
}

/** Hit tests and gesture effects in poster pixels. */
object PosterHits {
    sealed interface Hit {
        data class Handle(val sel: Selection) : Hit

        data class Text(val uid: String) : Hit

        data class Sticker(val uid: String) : Hit

        data class Card(val index: Int) : Hit

        data object Photo : Hit

        data object Nothing : Hit
    }

    private const val HANDLE_RADIUS = 64f

    private fun rotatedContains(cx: Float, cy: Float, w: Float, h: Float, turn: Float, p: Offset): Boolean {
        val a = Math.toRadians(-turn.toDouble())
        val dx = p.x - cx
        val dy = p.y - cy
        val lx = (dx * cos(a) - dy * sin(a)).toFloat()
        val ly = (dx * sin(a) + dy * cos(a)).toFloat()
        return kotlin.math.abs(lx) <= w / 2f && kotlin.math.abs(ly) <= h / 2f
    }

    private fun corner(cx: Float, cy: Float, w: Float, h: Float, turn: Float): Offset {
        val a = Math.toRadians(turn.toDouble())
        val x = w / 2f
        val y = h / 2f
        return Offset(cx + (x * cos(a) - y * sin(a)).toFloat(), cy + (x * sin(a) + y * cos(a)).toFloat())
    }

    fun textBox(vm: PosterViewModel, t: TextItem): Size {
        val l = Decorations.look(t, vm.coverMainColors)
        return Size(l.width, l.height)
    }

    fun stickerBox(vm: PosterViewModel, s: StickerItem): Size {
        val (w, h) = Decorations.stickerSize(s, if (s.kind == StickerKind.USER) vm.userSticker(s.userId) else null)
        return Size(w, h)
    }

    /** ((cx, cy, size), turn) of the selected item. */
    fun selectionBox(vm: PosterViewModel, sel: Selection): Pair<Triple<Float, Float, Size>, Float>? =
        when (sel) {
            is Selection.Text -> vm.doc.texts.firstOrNull { it.uid == sel.uid }?.let { Triple(it.x, it.y, textBox(vm, it)) to it.turn }
            is Selection.Sticker -> vm.doc.stickers.firstOrNull { it.uid == sel.uid }?.let { Triple(it.x, it.y, stickerBox(vm, it)) to it.turn }
            is Selection.Card -> vm.doc.cards.getOrNull(sel.index)?.let { Triple(it.x, it.y, Size(CARD_W * it.scale, CARD_H * it.scale)) to it.turn }
            Selection.None -> null
        }

    /** Priority: text handle, sticker handle, texts, stickers, cards (front-most), photo. */
    fun hit(vm: PosterViewModel, p: Offset): Hit {
        val d = vm.doc
        when (val sel = vm.selection) {
            is Selection.Text -> d.texts.firstOrNull { it.uid == sel.uid }?.let { t ->
                val b = textBox(vm, t)
                val c = corner(t.x, t.y, b.width, b.height, t.turn)
                if (hypot(p.x - c.x, p.y - c.y) <= HANDLE_RADIUS) return Hit.Handle(sel)
            }
            is Selection.Sticker -> d.stickers.firstOrNull { it.uid == sel.uid }?.let { s ->
                val b = stickerBox(vm, s)
                val c = corner(s.x, s.y, b.width, b.height, s.turn)
                if (hypot(p.x - c.x, p.y - c.y) <= HANDLE_RADIUS) return Hit.Handle(sel)
            }
            else -> {}
        }
        d.texts.asReversed().firstOrNull { t -> textBox(vm, t).let { rotatedContains(t.x, t.y, it.width, it.height, t.turn, p) } }?.let { return Hit.Text(it.uid) }
        d.stickers.asReversed().firstOrNull { s -> stickerBox(vm, s).let { rotatedContains(s.x, s.y, it.width, it.height, s.turn, p) } }?.let { return Hit.Sticker(it.uid) }
        for (i in d.cards.indices.reversed()) {
            val inv = android.graphics.Matrix()
            if (!CardPainter.matrix(d.cards[i], d.glass, CARD_W.toInt(), CARD_H.toInt()).invert(inv)) continue
            val pt = floatArrayOf(p.x, p.y)
            inv.mapPoints(pt)
            if (pt[0] in 0f..CARD_W && pt[1] in 0f..CARD_H) return Hit.Card(i)
        }
        return if (vm.hasPhoto && d.background == Background.ORIGINAL) Hit.Photo else Hit.Nothing
    }

    /** Tap: select and open the matching tab; tapping the selected item again or empty space deselects. */
    fun tap(vm: PosterViewModel, hit: Hit) {
        val newSel =
            when (hit) {
                is Hit.Card -> Selection.Card(hit.index)
                is Hit.Sticker -> Selection.Sticker(hit.uid)
                is Hit.Text -> Selection.Text(hit.uid)
                is Hit.Handle -> hit.sel
                else -> Selection.None
            }
        if (newSel == vm.selection || newSel == Selection.None) {
            vm.selection = Selection.None
            return
        }
        vm.selection = newSel
        vm.tab =
            when (newSel) {
                is Selection.Card -> PosterTab.CARD
                is Selection.Sticker -> PosterTab.STICKERS
                is Selection.Text -> PosterTab.TEXT
                Selection.None -> vm.tab
            }
    }

    /** One step of a drag (one finger) or a pinch (two fingers): [from] and [to] are the same pointers' positions. */
    fun apply(vm: PosterViewModel, hit: Hit, from: List<Offset>, to: List<Offset>, start: Offset) {
        if (from.isEmpty()) return
        val dx = to.map { it.x }.average().toFloat() - from.map { it.x }.average().toFloat()
        val dy = to.map { it.y }.average().toFloat() - from.map { it.y }.average().toFloat()
        var zoom = 1f
        var rot = 0f
        if (from.size >= 2 && to.size >= 2) {
            val d0 = hypot(from[1].x - from[0].x, from[1].y - from[0].y)
            val d1 = hypot(to[1].x - to[0].x, to[1].y - to[0].y)
            if (d0 > 1f) zoom = d1 / d0
            val a0 = atan2(from[1].y - from[0].y, from[1].x - from[0].x)
            val a1 = atan2(to[1].y - to[0].y, to[1].x - to[0].x)
            rot = Math.toDegrees((a1 - a0).toDouble()).toFloat()
        }
        when (hit) {
            is Hit.Handle -> {
                val p0 = from[0]
                val p1 = to[0]
                when (val sel = hit.sel) {
                    is Selection.Text -> vm.updateText(sel.uid, true) { t -> handleStep(t.x, t.y, p0, p1).let { (k, r) -> t.copy(size = t.size * k, turn = t.turn + r) } }
                    is Selection.Sticker -> vm.updateSticker(sel.uid, true) { s -> handleStep(s.x, s.y, p0, p1).let { (k, r) -> s.copy(size = s.size * k, turn = s.turn + r) } }
                    else -> {}
                }
            }
            is Hit.Text -> {
                vm.selection = Selection.Text(hit.uid)
                vm.updateText(hit.uid, true) { it.copy(x = it.x + dx, y = it.y + dy, size = it.size * zoom, turn = it.turn + rot) }
            }
            is Hit.Sticker -> {
                vm.selection = Selection.Sticker(hit.uid)
                vm.updateSticker(hit.uid, true) { it.copy(x = it.x + dx, y = it.y + dy, size = it.size * zoom, turn = it.turn + rot) }
            }
            is Hit.Card -> {
                if (vm.selection != Selection.Card(hit.index)) vm.selection = Selection.Card(hit.index)
                vm.updateCard(hit.index, true) { it.copy(x = it.x + dx, y = it.y + dy, scale = it.scale * zoom, turn = it.turn + rot) }
            }
            Hit.Photo -> vm.updatePhoto(true) { it.copy(panX = it.panX + dx, panY = it.panY + dy, zoom = it.zoom * zoom) }
            Hit.Nothing -> {}
        }
        @Suppress("UNUSED_VARIABLE") val unused = start
    }

    private fun handleStep(cx: Float, cy: Float, p0: Offset, p1: Offset): Pair<Float, Float> {
        val d0 = hypot(p0.x - cx, p0.y - cy)
        val d1 = hypot(p1.x - cx, p1.y - cy)
        val k = if (d0 > 1f) d1 / d0 else 1f
        val a0 = atan2(p0.y - cy, p0.x - cx)
        val a1 = atan2(p1.y - cy, p1.x - cx)
        return k to Math.toDegrees((a1 - a0).toDouble()).toFloat()
    }
}

// ---- shape chips and tabs ----------------------------------------------------------------------------------------

/** The label of a shape chip, as in the old editor: "9:16 TikTok", "16:9 YouTube", "4:5 Instagram". */
@Composable
fun shapeLabel(shape: PosterShape): String =
    stringResource(
        when (shape) {
            PosterShape.R9x16 -> R.string.poster_shape_tiktok
            PosterShape.R16x9 -> R.string.poster_shape_youtube
            PosterShape.R4x5 -> R.string.poster_shape_instagram
            PosterShape.R1x1 -> R.string.poster_shape_square
            PosterShape.R3x4 -> R.string.poster_shape_portrait
            PosterShape.R4x3 -> R.string.poster_shape_screen
            PosterShape.R2x3 -> R.string.poster_shape_pinterest
            PosterShape.R3x2 -> R.string.poster_shape_photo
        },
    )

/** The shape: the iOS pop-up button (a pull-down menu of the eight shapes with a check mark); "Acak desain" on the right. */
@Composable
private fun ShapeRow(vm: PosterViewModel) {
    val current = vm.doc.shape
    fun iconOf(shape: PosterShape) =
        when {
            shape.w < shape.h -> PosterIcons.Portrait
            shape.w > shape.h -> PosterIcons.Landscape
            else -> PosterIcons.SquareShape
        }
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 6.dp).height(42.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        com.auvalys.music.ui.components.AuMenuButton(
            PosterShape.entries,
            current,
            { vm.setShape(it) },
            label = { "${it.ratio} ${shapeLabel(it)}" },
            icon = { iconOf(it) },
            dark = true,
        )
        Spacer(Modifier.weight(1f))
        PPill(stringResource(R.string.poster_shuffle_design), PosterIcons.Shuffle) { vm.shuffleDesign() }
    }
}

@Composable
private fun TabRow(vm: PosterViewModel) {
    val labels =
        mapOf(
            PosterTab.PHOTO to R.string.poster_tab_photo,
            PosterTab.CARD to R.string.poster_tab_card,
            PosterTab.STYLE to R.string.poster_tab_style,
            PosterTab.BACKGROUND to R.string.poster_tab_background,
            PosterTab.EFFECTS to R.string.poster_tab_effects,
            PosterTab.TEXT to R.string.poster_tab_text,
            PosterTab.STICKERS to R.string.poster_tab_stickers,
            PosterTab.SONGS to R.string.poster_tab_songs,
            PosterTab.EXPORT to R.string.poster_tab_export,
        )
    val list = rememberLazyListState()
    // tapping a card or sticker opens its tab: bring that pill into view
    LaunchedEffect(vm.tab) { if (list.layoutInfo.visibleItemsInfo.none { it.index == vm.tab.ordinal && it.offset >= 0 && it.offset + it.size <= list.layoutInfo.viewportEndOffset }) list.animateScrollToItem(vm.tab.ordinal) }
    LazyRow(
        Modifier.fillMaxWidth().padding(bottom = 10.dp),
        state = list,
        contentPadding = PaddingValues(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(PosterTab.entries) { t -> PPill(stringResource(labels.getValue(t)), selected = vm.tab == t) { vm.tab = t } }
    }
}

/** Opens the photo picker for a video, with no permission. */
@Composable
fun rememberVideoPicker(onPick: (android.net.Uri) -> Unit) =
    rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) onPick(uri) }.let { launcher ->
        { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }
    }

/** Opens the photo picker with no permission (system photo picker, falls back to the document picker). */
@Composable
fun rememberPhotoPicker(onPick: (android.net.Uri) -> Unit) =
    rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) onPick(uri) }.let { launcher ->
        { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }

@Suppress("unused")
private fun granted(context: android.content.Context, p: String) = ContextCompat.checkSelfPermission(context, p) == android.content.pm.PackageManager.PERMISSION_GRANTED
