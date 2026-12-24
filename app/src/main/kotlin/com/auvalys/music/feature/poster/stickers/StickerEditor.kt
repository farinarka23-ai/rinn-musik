package com.auvalys.music.feature.poster.stickers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.R
import com.auvalys.music.feature.poster.PFlow
import com.auvalys.music.feature.poster.PLabel
import com.auvalys.music.feature.poster.PPill
import com.auvalys.music.feature.poster.PSliderRow
import com.auvalys.music.feature.poster.PosterDialog
import com.auvalys.music.feature.poster.PosterIcons
import com.auvalys.music.feature.poster.PosterSession
import com.auvalys.music.feature.poster.PosterUi
import com.auvalys.music.feature.poster.cutout.CutoutProblem
import com.auvalys.music.feature.poster.cutout.PersonCutout
import com.auvalys.music.feature.share.Gfx
import com.auvalys.music.ui.components.Chip
import com.auvalys.music.ui.components.PillButton
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What the sticker editor works on (FEATURES.md 22.8): a queue of pictures picked by the user (each opens in turn) or an
 * existing sticker of My stickers. Everything lives in the poster session's "sticker" folder, so the editor survives
 * the app being killed.
 */
class StickerEditorState private constructor(
    private val context: Context,
    private val dir: File,
    /** Picked pictures not yet copied into the folder (copied when the editor opens). */
    private val pendingUris: List<Uri>,
    /** Copied pictures waiting their turn. */
    val queue: List<String>,
    /** The My stickers id being edited again, or null for a new sticker. */
    val replaceId: String?,
    /** True when this picture was opened fresh (background removal starts by itself). */
    val fresh: Boolean,
) {
    val currentFile: File get() = File(dir, "current.png")
    val maskFile: File get() = File(dir, "current.mask")

    /** Copies picked pictures into the folder (off the main thread). */
    fun materialize(): StickerEditorState {
        if (pendingUris.isEmpty()) return this
        val names = ArrayList<String>()
        pendingUris.forEachIndexed { i, uri ->
            val b = loadPicture(context, uri) ?: return@forEachIndexed
            val name = "queue_${System.currentTimeMillis()}_$i.png"
            runCatching { FileOutputStream(File(dir, name)).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }.onSuccess { names += name }
            b.recycle()
        }
        val all = names + queue
        if (all.isEmpty()) return StickerEditorState(context, dir, emptyList(), emptyList(), null, false)
        File(dir, all.first()).renameTo(currentFile)
        maskFile.delete()
        val st = StickerEditorState(context, dir, emptyList(), all.drop(1), null, true)
        st.writeMeta()
        return st
    }

    /** The next queued picture, or null when the queue is done (the folder is then cleared). */
    fun next(): StickerEditorState? {
        currentFile.delete()
        maskFile.delete()
        if (queue.isEmpty()) {
            File(dir, META).delete()
            return null
        }
        File(dir, queue.first()).renameTo(currentFile)
        val st = StickerEditorState(context, dir, emptyList(), queue.drop(1), null, true)
        st.writeMeta()
        return st
    }

    fun writeMeta() {
        runCatching {
            val o = JSONObject().put("queue", JSONArray(queue)).put("replace", replaceId ?: JSONObject.NULL).put("fresh", fresh)
            File(dir, META).writeText(o.toString())
        }
    }

    val isEmpty: Boolean get() = pendingUris.isEmpty() && !currentFile.isFile

    companion object {
        private const val META = "meta.json"

        fun forNew(context: Context, session: PosterSession, uris: List<Uri>): StickerEditorState =
            StickerEditorState(context.applicationContext, session.stickerDraftDir, uris.take(10), emptyList(), null, true)

        /** Opens a sticker of My stickers again (its original and last mask). */
        fun forExisting(context: Context, session: PosterSession, id: String): StickerEditorState? {
            val dir = session.stickerDraftDir
            val original = StickerLibrary.original(context, id) ?: return null
            runCatching { FileOutputStream(File(dir, "current.png")).use { original.compress(Bitmap.CompressFormat.PNG, 100, it) } }.getOrNull() ?: return null
            StickerLibrary.mask(context, id)?.let { StickerLibrary.writeMask(File(dir, "current.mask"), it) }
            val st = StickerEditorState(context.applicationContext, dir, emptyList(), emptyList(), id, false)
            st.writeMeta()
            return st
        }

        /** An editor that was open when the app was killed. */
        fun restore(context: Context, session: PosterSession): StickerEditorState? {
            val dir = session.stickerDraftDir
            val meta = runCatching { JSONObject(File(dir, META).readText()) }.getOrNull() ?: return null
            if (!File(dir, "current.png").isFile) return null
            val q = meta.optJSONArray("queue")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
            val replace = if (meta.isNull("replace")) null else meta.optString("replace")
            return StickerEditorState(context.applicationContext, dir, emptyList(), q, replace, false)
        }

        /** A picked picture at most 1024 px on its long side, keeping its transparency. */
        fun loadPicture(context: Context, uri: Uri): Bitmap? =
            runCatching {
                val cr = context.contentResolver
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outWidth.toLong() * bounds.outHeight > 400_000_000L) return null
                var s = 1
                while (max(bounds.outWidth, bounds.outHeight) / (s * 2) >= StickerLibrary.MAX_SIDE) s *= 2
                val b = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.ARGB_8888 }) } ?: return null
                Gfx.fit(b, StickerLibrary.MAX_SIDE)
            }.getOrNull()
    }
}

private enum class Tool { MOVE, ERASE, RESTORE }

private enum class CutKind { PERSON, COLOUR }

/** The working picture of the editor: colours, mask, undo and the picture shown on screen. */
private class Work(val w: Int, val h: Int, val original: IntArray) {
    val px: IntArray = original.copyOf()
    var mask: ByteArray = ByteArray(w * h) { (original[it] ushr 24).toByte() }
    val originalAlpha: ByteArray = ByteArray(w * h) { (original[it] ushr 24).toByte() }
    val originalHasAlpha: Boolean = originalAlpha.any { (it.toInt() and 0xFF) < 250 }
    val view: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val image: ImageBitmap = view.asImageBitmap()
    val undo = ArrayDeque<ByteArray>()
    val redo = ArrayDeque<ByteArray>()
    private val maxSteps = max(4, min(60, (16 * 1024 * 1024) / max(1, w * h)))

    fun pushUndo(snapshot: ByteArray = mask.copyOf()) {
        undo.addLast(snapshot)
        while (undo.size > maxSteps) undo.removeFirst()
        redo.clear()
    }

    /** Redraws [l, t, r, b) of the on-screen picture; with [showRemoved] removed parts show at 25 %. */
    fun refresh(showRemoved: Boolean, l: Int = 0, t: Int = 0, r: Int = w, b: Int = h) {
        val x0 = l.coerceIn(0, w)
        val y0 = t.coerceIn(0, h)
        val x1 = r.coerceIn(0, w)
        val y1 = b.coerceIn(0, h)
        if (x1 <= x0 || y1 <= y0) return
        val rw = x1 - x0
        val row = IntArray(rw)
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                val i = y * w + x
                var a = mask[i].toInt() and 0xFF
                if (showRemoved) a = max(a, ((originalAlpha[i].toInt() and 0xFF) * 0.25f).toInt())
                row[x - x0] = (a shl 24) or (px[i] and 0x00FFFFFF)
            }
            view.setPixels(row, 0, rw, x0, y, rw, 1)
        }
    }
}

/**
 * The sticker editor screen. [onClose] gets the saved My stickers id (or null), whether to place it on the poster and
 * the next queued picture to edit (or null).
 */
@Composable
fun StickerEditorHost(state: StickerEditorState, onClose: (savedId: String?, place: Boolean, next: StickerEditorState?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var st by remember(state) { mutableStateOf(state) }
    var work by remember(state) { mutableStateOf<Work?>(null) }
    var version by remember { mutableIntStateOf(0) }
    var tool by remember { mutableStateOf(Tool.ERASE) }
    var cut by remember { mutableStateOf(CutKind.PERSON) }
    var tolerance by remember { mutableFloatStateOf(0.35f) }
    var smooth by remember { mutableFloatStateOf(0.25f) }
    var brush by remember { mutableFloatStateOf(0.35f) }
    var softness by remember { mutableFloatStateOf(0.35f) }
    var busy by remember { mutableStateOf<Float?>(null) }
    var dirty by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var ring by remember { mutableStateOf<Offset?>(null) }
    val cancel = remember { mutableStateOf<PersonCutout.Cancel?>(null) }
    var saveJob by remember { mutableStateOf<Job?>(null) }
    fun toast(res: Int) = Toast.makeText(context, res, Toast.LENGTH_SHORT).show()

    fun changed() {
        dirty = true
        version++
        // the mask is kept 500 ms after the last change so the editor survives the app being killed
        saveJob?.cancel()
        val w = work ?: return
        saveJob = scope.launch(Dispatchers.IO) {
            delay(500)
            StickerLibrary.writeMask(st.maskFile, StickerMask(w.w, w.h, w.mask.copyOf()))
        }
    }

    suspend fun removeBackground(kind: CutKind?, auto: Boolean) {
        val w = work ?: return
        busy = 0f
        val method =
            when {
                auto -> withContext(Dispatchers.Default) { StickerCut.autoMethod(w.original, w.w, w.h) }
                kind == CutKind.COLOUR -> StickerCut.Method.COLOUR
                else -> StickerCut.Method.PERSON
            }
        if (method == StickerCut.Method.KEEP) {
            busy = null
            toast(R.string.poster_se_kept)
            return
        }
        val snapshot = w.mask.copyOf()
        var result: ByteArray? = null
        if (method == StickerCut.Method.PERSON) {
            cut = CutKind.PERSON
            val c = PersonCutout.Cancel()
            cancel.value = c
            val opaque = withContext(Dispatchers.Default) {
                Bitmap.createBitmap(w.w, w.h, Bitmap.Config.ARGB_8888).also { b ->
                    Canvas(b).apply { drawColor(android.graphics.Color.BLACK); drawBitmap(Bitmap.createBitmap(w.original, w.w, w.h, Bitmap.Config.ARGB_8888), 0f, 0f, Paint()) }
                }
            }
            val res = runCatching { withContext(Dispatchers.Default) { PersonCutout.run(context, opaque, c) { p -> busy = p } } }.getOrNull()
            cancel.value = null
            if (c.cancelled) {
                busy = null
                return
            }
            val m = res?.mask
            if (m != null) {
                val buf = ByteBuffer.allocate(m.rowBytes * m.height)
                m.copyPixelsToBuffer(buf)
                val a = buf.array()
                result = ByteArray(w.w * w.h) { i -> min(a[(i / w.w) * m.rowBytes + i % w.w].toInt() and 0xFF, w.originalAlpha[i].toInt() and 0xFF).toByte() }
            } else if (res?.problem == CutoutProblem.NO_PERSON || auto) {
                toast(R.string.poster_se_no_person_colour)
                cut = CutKind.COLOUR
            } else {
                busy = null
                toast(R.string.poster_se_failed)
                return
            }
        }
        if (result == null) {
            cut = CutKind.COLOUR
            busy = 0.5f
            result = withContext(Dispatchers.Default) {
                System.arraycopy(w.original, 0, w.px, 0, w.px.size)
                StickerCut.byColour(w.px, w.w, w.h, tolerance, smooth)
            }
        }
        w.pushUndo(snapshot)
        w.mask = result
        withContext(Dispatchers.Default) { w.refresh(tool == Tool.RESTORE) }
        busy = null
        changed()
    }

    LaunchedEffect(state) {
        val ready = withContext(Dispatchers.IO) { state.materialize() }
        if (ready.isEmpty) {
            onClose(null, false, st.next())
            return@LaunchedEffect
        }
        st = ready
        val bmp = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(ready.currentFile.absolutePath) }
        if (bmp == null) {
            toast(R.string.poster_msg_sticker_unreadable)
            onClose(null, false, st.next())
            return@LaunchedEffect
        }
        val w = withContext(Dispatchers.Default) {
            val px = IntArray(bmp.width * bmp.height)
            bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            Work(bmp.width, bmp.height, px).also { wk ->
                StickerLibrary.readMask(ready.maskFile)?.takeIf { it.w == wk.w && it.h == wk.h }?.let { wk.mask = it.alpha }
                wk.refresh(false)
            }
        }
        work = w
        version++
        if (ready.fresh && !ready.maskFile.isFile) removeBackground(null, auto = true)
    }

    BackHandler {
        if (busy != null) cancel.value?.cancel() else if (dirty) confirmDiscard = true else onClose(null, false, st.next())
    }
    if (confirmDiscard) {
        PosterDialog(
            title = stringResource(R.string.poster_se_discard_title),
            text = null,
            confirm = stringResource(R.string.poster_se_discard),
            dismiss = stringResource(R.string.poster_cancel),
            onConfirm = {
                confirmDiscard = false
                onClose(null, false, st.next())
            },
            onDismiss = { confirmDiscard = false },
        )
    }

    Column(Modifier.fillMaxSize().background(PosterUi.Page).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(58.dp).padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (dirty) confirmDiscard = true else onClose(null, false, st.next()) }) { Icon(AuIcons.Back, null, tint = PosterUi.Text, modifier = Modifier.size(26.dp)) }
            Text(stringResource(R.string.poster_sticker_editor), style = Au.type.title.copy(fontWeight = FontWeight.Bold, fontSize = 19.sp), color = PosterUi.Text, modifier = Modifier.weight(1f).padding(start = 4.dp), maxLines = 1)
            val w = work
            IconButton(onClick = {
                if (w != null && w.undo.isNotEmpty()) {
                    w.redo.addLast(w.mask.copyOf())
                    w.mask = w.undo.removeLast()
                    w.refresh(tool == Tool.RESTORE)
                    changed()
                }
            }) { Icon(PosterIcons.Undo, stringResource(R.string.poster_undo), tint = PosterUi.Text, modifier = Modifier.size(24.dp)) }
            IconButton(onClick = {
                if (w != null && w.redo.isNotEmpty()) {
                    w.undo.addLast(w.mask.copyOf())
                    w.mask = w.redo.removeLast()
                    w.refresh(tool == Tool.RESTORE)
                    changed()
                }
            }) { Icon(PosterIcons.Redo, stringResource(R.string.poster_redo), tint = PosterUi.Text, modifier = Modifier.size(24.dp)) }
            Spacer(Modifier.width(4.dp))
            DoneButton {
                val wk = work ?: return@DoneButton
                if (busy != null) return@DoneButton
                scope.launch {
                    busy = 0.9f
                    val id = withContext(Dispatchers.Default) {
                        val sticker = StickerCut.compose(wk.px, wk.mask, wk.w, wk.h) ?: return@withContext ""
                        val original = Bitmap.createBitmap(wk.original, wk.w, wk.h, Bitmap.Config.ARGB_8888)
                        StickerLibrary.save(context, sticker, original, StickerMask(wk.w, wk.h, wk.mask.copyOf()), wk.originalHasAlpha, st.replaceId)
                    }
                    busy = null
                    when (id) {
                        "" -> toast(R.string.poster_se_empty)
                        null -> toast(R.string.poster_msg_save_failed)
                        else -> onClose(id, st.replaceId == null, st.next())
                    }
                }
            }
        }
        // canvas: checkerboard, the picture, a brush ring under the finger
        val density = LocalDensity.current
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(0.dp))) {
            val w = work
            if (w != null) {
                Canvas(
                    Modifier.fillMaxSize().pointerInput(w, tool, brush, softness) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val fit = min(size.width / w.w.toFloat(), size.height / w.h.toFloat())
                            fun toImage(p: Offset): Offset {
                                val s = fit * zoom
                                val ox = (size.width - w.w * s) / 2f + pan.x
                                val oy = (size.height - w.h * s) / 2f + pan.y
                                return Offset((p.x - ox) / s, (p.y - oy) / s)
                            }
                            val drawing = tool != Tool.MOVE && busy == null
                            var base: ByteArray? = null
                            var cover: ByteArray? = null
                            var lastImg = toImage(down.position)
                            var lastPositions = mapOf(down.id to down.position)
                            var pinching = false
                            val radiusPx = with(density) { (6f + 64f * brush).dp.toPx() } / (fit * zoom)
                            fun dab(c: Offset) {
                                val b = base ?: return
                                val cv = cover ?: return
                                val r = radiusPx
                                val hard = r * (1f - softness)
                                val x0 = max(0, (c.x - r).toInt())
                                val x1 = min(w.w - 1, (c.x + r).toInt() + 1)
                                val y0 = max(0, (c.y - r).toInt())
                                val y1 = min(w.h - 1, (c.y + r).toInt() + 1)
                                for (y in y0..y1) for (x in x0..x1) {
                                    val d = hypot(x - c.x, y - c.y)
                                    if (d >= r) continue
                                    val v = if (d <= hard) 1f else (r - d) / max(0.5f, r - hard)
                                    val i = y * w.w + x
                                    val nv = (v * 255f).roundToInt()
                                    if (nv <= (cv[i].toInt() and 0xFF)) continue
                                    cv[i] = nv.toByte()
                                    val bi = b[i].toInt() and 0xFF
                                    w.mask[i] =
                                        if (tool == Tool.ERASE) (bi * (1f - nv / 255f)).roundToInt().toByte()
                                        else (bi + ((w.originalAlpha[i].toInt() and 0xFF) - bi) * (nv / 255f)).roundToInt().toByte()
                                }
                                w.refresh(tool == Tool.RESTORE, x0, y0, x1 + 1, y1 + 1)
                            }
                            if (drawing) {
                                base = w.mask.copyOf()
                                cover = ByteArray(w.w * w.h)
                                ring = down.position
                                dab(lastImg)
                                version++
                            }
                            while (true) {
                                val ev = awaitPointerEvent()
                                val pressed = ev.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                val now = pressed.associate { it.id to it.position }
                                if (pressed.size >= 2) {
                                    if (!pinching && base != null) {
                                        // a second finger turns the stroke into a pinch: the stroke is taken back
                                        w.mask = base!!
                                        w.refresh(tool == Tool.RESTORE)
                                        base = null
                                        cover = null
                                        ring = null
                                    }
                                    pinching = true
                                    val ids = now.keys.intersect(lastPositions.keys).take(2)
                                    if (ids.size == 2) {
                                        val a0 = lastPositions.getValue(ids[0])
                                        val b0 = lastPositions.getValue(ids[1])
                                        val a1 = now.getValue(ids[0])
                                        val b1 = now.getValue(ids[1])
                                        val d0 = (a0 - b0).getDistance()
                                        val d1 = (a1 - b1).getDistance()
                                        if (d0 > 1f) zoom = (zoom * d1 / d0).coerceIn(1f, 10f)
                                        pan += ((a1 + b1) / 2f) - ((a0 + b0) / 2f)
                                    }
                                    version++
                                } else if (!pinching) {
                                    val p = pressed.first().position
                                    if (drawing && base != null) {
                                        val img = toImage(p)
                                        val step = max(0.5f, radiusPx / 4f)
                                        val dist = (img - lastImg).getDistance()
                                        var t = step
                                        while (t <= dist) {
                                            dab(lastImg + (img - lastImg) * (t / dist))
                                            t += step
                                        }
                                        if (dist >= step) lastImg = img
                                        ring = p
                                    } else if (tool == Tool.MOVE) {
                                        val prev = lastPositions[pressed.first().id]
                                        if (prev != null) pan += p - prev
                                    }
                                    version++
                                }
                                ev.changes.forEach { it.consume() }
                                lastPositions = now
                            }
                            ring = null
                            val b = base
                            if (b != null && !b.contentEquals(w.mask)) {
                                w.pushUndo(b)
                                changed()
                            }
                            version++
                        }
                    },
                ) {
                    @Suppress("UNUSED_EXPRESSION") version
                    val sq = 8.dp.toPx()
                    val fit = min(size.width / w.w, size.height / w.h)
                    val s = fit * zoom
                    val iw = w.w * s
                    val ih = w.h * s
                    val ox = (size.width - iw) / 2f + pan.x
                    val oy = (size.height - ih) / 2f + pan.y
                    clipRect(ox, oy, ox + iw, oy + ih) {
                        var y = (oy / sq).toInt() * sq
                        var row = 0
                        while (y < oy + ih) {
                            var x = (ox / sq).toInt() * sq
                            var col = row
                            while (x < ox + iw) {
                                drawRect(if (col % 2 == 0) Color(0xFFF1F2F4) else Color(0xFFD8DBE0), Offset(x, y), androidx.compose.ui.geometry.Size(sq, sq))
                                x += sq
                                col++
                            }
                            y += sq
                            row++
                        }
                    }
                    drawImage(
                        w.image,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(w.w, w.h),
                        dstOffset = IntOffset(ox.roundToInt(), oy.roundToInt()),
                        dstSize = IntSize(iw.roundToInt(), ih.roundToInt()),
                        filterQuality = if (zoom >= 3f) FilterQuality.None else FilterQuality.Low,
                    )
                    ring?.let { c ->
                        val r = (6f + 64f * brush).dp.toPx()
                        drawCircle(Color.White, r, c, style = Stroke(2.dp.toPx()))
                        drawCircle(Color.Black.copy(alpha = 0.5f), r + 1.5f, c, style = Stroke(1.dp.toPx()))
                    }
                }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = PosterUi.Text) }
            }
            busy?.let { p ->
                Row(
                    Modifier.align(Alignment.TopCenter).padding(top = 10.dp).clip(RoundedCornerShape(50)).background(Color(0xE61A1C21)).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(progress = { p }, color = Color.White, trackColor = Color.White.copy(alpha = 0.22f), strokeWidth = 2.dp, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.poster_se_working, (p * 100).toInt()), style = Au.type.small.copy(fontWeight = FontWeight.Bold, fontSize = 15.sp), color = PosterUi.Text)
                    Text(
                        stringResource(R.string.poster_cancel),
                        style = Au.type.small.copy(fontWeight = FontWeight.Bold, fontSize = 15.sp),
                        color = PosterUi.Text,
                        modifier = Modifier.clip(RoundedCornerShape(50)).clickable { cancel.value?.cancel() }.padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
        }
        // tools
        Column(Modifier.fillMaxWidth().height(260.dp).background(PosterUi.Panel).verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 12.dp)) {
            PLabel(stringResource(R.string.poster_se_background))
            PFlow {
                PPill(stringResource(R.string.poster_se_remove_bg), PosterIcons.Wand, enabled = busy == null) { scope.launch { removeBackground(cut, auto = false) } }
            }
            // what the cut looks for: the iOS segmented control
            com.auvalys.music.ui.components.AuSegmented(
                listOf(CutKind.PERSON, CutKind.COLOUR),
                cut,
                { cut = it },
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                dark = true,
            ) { stringResource(if (it == CutKind.PERSON) R.string.poster_se_person else R.string.poster_se_colour) }
            if (cut == CutKind.COLOUR) {
                ToolSlider(R.string.poster_se_tolerance, tolerance, { tolerance = it }) { if (busy == null) scope.launch { removeBackground(CutKind.COLOUR, auto = false) } }
                ToolSlider(R.string.poster_se_smooth, smooth, { smooth = it }) { if (busy == null) scope.launch { removeBackground(CutKind.COLOUR, auto = false) } }
            }
            PLabel(stringResource(R.string.poster_se_brush))
            // the brush tool: the iOS segmented control
            com.auvalys.music.ui.components.AuSegmented(
                listOf(Tool.MOVE, Tool.ERASE, Tool.RESTORE),
                tool,
                { t ->
                    tool = t
                    work?.refresh(t == Tool.RESTORE)
                    version++
                },
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                dark = true,
            ) { t -> stringResource(when (t) { Tool.MOVE -> R.string.poster_se_move; Tool.ERASE -> R.string.poster_se_erase; else -> R.string.poster_se_restore }) }
            ToolSlider(R.string.poster_se_brush_size, brush, { brush = it }) {}
            ToolSlider(R.string.poster_se_softness, softness, { softness = it }) {}
            PFlow {
                PPill(stringResource(R.string.poster_se_restore_original)) {
                    val wk = work ?: return@PPill
                    wk.pushUndo()
                    System.arraycopy(wk.original, 0, wk.px, 0, wk.px.size)
                    wk.mask = wk.originalAlpha.copyOf()
                    wk.refresh(tool == Tool.RESTORE)
                    changed()
                }
            }
        }
    }
}

/** The white "Done" pill of the editors' top bars. */
@Composable
private fun DoneButton(onClick: () -> Unit) {
    Box(
        Modifier.height(42.dp).clip(RoundedCornerShape(50)).background(Color.White).clickable(onClick = onClick).padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.poster_done), style = Au.type.button.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp), color = PosterUi.Ink)
    }
}

@Composable
private fun ToolSlider(title: Int, value: Float, onChange: (Float) -> Unit, onDone: () -> Unit) {
    PSliderRow(stringResource(title), "${(value * 100).roundToInt()}%", value, true, onChange, onDone)
}

@Suppress("unused")
private fun Modifier.tap(onClick: () -> Unit) = this.clickable(onClick = onClick)
