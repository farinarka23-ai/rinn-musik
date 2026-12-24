package com.auvalys.music.feature.chord

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.engine.chord.ChordSegment
import com.auvalys.engine.chord.LyricChords
import com.auvalys.music.feature.lyrics.LineMarks
import com.auvalys.music.feature.lyrics.LyricsBodyModel
import com.auvalys.music.feature.lyrics.GapKind
import com.auvalys.music.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Hands the chord labels of [model]'s song to the lyrics view and opens the chord picker on a long press. The labels
 * are made again when the chords, the user's settings or the lyrics timing offset change.
 */
@Composable
internal fun ChordLineMarks(model: LyricsBodyModel, offsetMs: Long) {
    val context = LocalContext.current
    val songId = model.lyrics.songId
    val song = remember(songId) { ChordEngine.song(context, songId) }
    val analysis by song.analysis.collectAsState()
    val user by song.user.collectAsState()
    val color = chordColor(model.look.ink)
    val density = LocalDensity.current
    var editing by remember(songId) { mutableStateOf<ChordSegment?>(null) }
    val labels = arrayOf(
        stringResource(R.string.chord_interlude),
        stringResource(R.string.chord_intro),
        stringResource(R.string.chord_outro),
        stringResource(R.string.chord_music),
        stringResource(R.string.chord_reff),
    )
    // made off the main thread (placing the chords over every line takes a few frames on a slow phone, and the quick
    // look is followed by the whole song): the labels shown stay until the new ones are ready, no frame waits for them
    val made = remember(songId) { mutableStateOf<Pair<LyricsBodyModel, ChordMarks>?>(null) }
    LaunchedEffect(model, analysis, user, offsetMs, color, density) {
        val a = analysis
        made.value =
            if (a == null) {
                null
            } else {
                withContext(Dispatchers.Default) {
                    model to
                        ChordMarks(
                            model = model,
                            view = ChordView(a, user),
                            offsetMs = offsetMs,
                            color = color,
                            density = density,
                            gapLabels = labels,
                            onLongPress = { editing = it },
                        )
                }
            }
    }
    val marks = made.value?.takeIf { it.first === model }?.second
    SideEffect { model.marks = marks }
    val e = editing
    val a = analysis
    if (e != null && a != null) ChordPicker(song, ChordView(a, user), e) { editing = null }
}

/**
 * The chord names over the words of each synced line, in the chord colour, a little bolder than half the lyrics size.
 * Positions follow [LyricChords.place]; names that would touch move right. In the line being sung the chord that
 * sounds now is full colour and the others a little lighter.
 */
internal class ChordMarks(
    private val model: LyricsBodyModel,
    private val view: ChordView,
    private val offsetMs: Long,
    private val color: Color,
    density: Density,
    /** Labels: interlude ("Int."), intro, outro (by [GapKind]), then "Musik" and "Reff". */
    private val gapLabels: Array<String>,
    private val onLongPress: (ChordSegment) -> Unit,
) : LineMarks {
    /** Instrumental rows after a line (interludes, the outro): a line's chords stop where they begin. */
    private val cuts: LongArray = model.rows.filter { it.gap && it.kind != GapKind.INTRO }.map { it.gapFrom }.toLongArray()
    private val marks: List<List<LyricChords.Mark>> = LyricChords.place(model.lyrics.doc, model.timeline, view.segments, offsetMs, cuts)
    private val names: Array<String> = view.labelNames
    private val style = TextStyle(fontFamily = model.look.fontFamily, fontSize = 17.sp, fontWeight = FontWeight.Bold, lineHeight = 20.sp)
    private val gapPx = with(density) { 16.dp.toPx() }
    private val trailPx = with(density) { 12.dp.toPx() }
    private val liftPx = with(density) { 1.dp.toPx() }
    private val hitPx = with(density) { 10.dp.toPx() }
    private val texts = HashMap<String, TextLayoutResult>()

    /** Where the labels of a line sit for one text layout. */
    private class Placed(val layout: TextLayoutResult, val x: FloatArray, val y: FloatArray, val text: Array<TextLayoutResult>)

    private val placed = HashMap<Int, Placed>()

    private fun textOf(name: String): TextLayoutResult = texts.getOrPut(name) { model.measurer.measure(name, style) }

    private fun place(line: Int, layout: TextLayoutResult): Placed? {
        val list = marks.getOrNull(line) ?: return null
        if (list.isEmpty()) return null
        placed[line]?.let { if (it.layout === layout) return it }
        val n = list.size
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        val ts = Array(n) { textOf(names[list[it].segment]) }
        val rtl = layout.layoutInput.text.isNotEmpty() && layout.getParagraphDirection(0) == ResolvedTextDirection.Rtl
        val lastLine = layout.lineCount - 1
        // the text shown can be the romanized line (another length): positions stay inside it
        val len = layout.layoutInput.text.length
        var prevLine = -1
        var prevEnd = 0f
        for (k in 0 until n) {
            val m = list[k]
            val ch = m.char.coerceIn(0, len)
            val vl = if (m.trailing || ch >= len) lastLine else layout.getLineForOffset(ch)
            var x =
                if (m.trailing) {
                    if (rtl) layout.getLineLeft(vl) - trailPx - ts[k].size.width else layout.getLineRight(vl) + trailPx
                } else {
                    layout.getHorizontalPosition(ch, usePrimaryDirection = true) - if (rtl) ts[k].size.width.toFloat() else 0f
                }
            // never on top of the label before it on the same visual line
            if (!rtl && vl == prevLine && x < prevEnd + gapPx) x = prevEnd + gapPx
            x = x.coerceAtLeast(0f)
            xs[k] = x
            ys[k] = layout.getLineTop(vl) + liftPx
            prevLine = vl
            prevEnd = x + ts[k].size.width
        }
        return Placed(layout, xs, ys, ts).also { placed[line] = it }
    }

    /** First lines of the repeats of the chorus. */
    private val reff: Set<Int> = LyricChords.reffLines(model.lyrics.doc)
    private val reffText: TextLayoutResult by lazy { model.measurer.measure(gapLabels[4], labelStyle) }

    override fun DrawScope.drawMarks(line: Int, layout: TextLayoutResult, active: Boolean) {
        if (line in reff) {
            // "Reff" in a small capsule at the end of the chord room of the line's first visual line
            val t = reffText
            val w = t.size.width + 2 * chipPadX
            val h = t.size.height + 2 * chipPadY
            val x = (layout.size.width - w).coerceAtLeast(0f)
            drawRoundRect(model.look.ink.copy(alpha = model.look.ink.alpha * 0.12f), topLeft = Offset(x, liftPx), size = Size(w, h), cornerRadius = CornerRadius(h / 2))
            drawText(t, color = model.look.ink.copy(alpha = model.look.ink.alpha * 0.7f), topLeft = Offset(x + chipPadX, liftPx + chipPadY))
        }
        val p = place(line, layout) ?: return
        val list = marks[line]
        // only the line being sung reads the clock (the others are not redrawn every frame)
        val t = if (active) model.ticker.time - offsetMs else 0L
        val now = if (active) view.indexAt(t) else -2
        for (k in list.indices) {
            val playing = active && list[k].segment == now
            val text = p.text[k]
            if (playing) {
                // the chord being played sits on an accent glass chip that pops in with a damped spring when it starts
                val since = (t - view.segments[now].startMs).coerceAtLeast(0L).toFloat()
                val pop = if (model.look.animations && since < 700f) 1f + 0.16f * kotlin.math.exp(-since / 120f) * kotlin.math.cos(since / 38f) else 1f
                val cx = p.x[k] + text.size.width / 2f
                val cy = p.y[k] + text.size.height / 2f
                scale(pop, pop, Offset(cx, cy)) {
                    val w = text.size.width + 2 * chipPadX
                    val h = text.size.height + 2 * chipPadY
                    val tl = Offset(cx - w / 2, cy - h / 2)
                    drawRoundRect(color.copy(alpha = 0.20f), topLeft = tl, size = Size(w, h), cornerRadius = CornerRadius(h / 2))
                    drawRoundRect(color.copy(alpha = 0.50f), topLeft = tl, size = Size(w, h), cornerRadius = CornerRadius(h / 2), style = Stroke(rimPx))
                    drawText(text, color = color, topLeft = Offset(p.x[k], p.y[k]))
                }
            } else {
                drawText(text, color = if (active) color.copy(alpha = 0.72f) else color, topLeft = Offset(p.x[k], p.y[k]))
            }
        }
    }

    // ---- instrumental rows (Intro / Interlude / Outro) ---------------------------------------------------------------

    private val labelStyle = TextStyle(fontFamily = model.look.fontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, lineHeight = 16.sp)
    private val lineGapPx = with(density) { 8.dp.toPx() }
    private val labelGapPx = with(density) { 6.dp.toPx() }

    /** An instrumental row laid out for one width: its label, its chords (segment indices) and where they sit. */
    private class GapLayout(val label: TextLayoutResult?, val labelX: Float, val segs: IntArray, val x: FloatArray, val y: FloatArray, val text: Array<TextLayoutResult>, val height: Int)

    private val gaps = HashMap<String, GapLayout?>()

    /**
     * The chords of the stretch: those that start in it, and the one already sounding when it starts if it goes on for
     * 1.5 s more; not one that starts in its last 2.5 s and sounds mostly in the next line; at most 24. A labelled row for the intro, the outro and gaps of 8 s or more; shorter gaps show only
     * their chords.
     */
    private fun gapLayout(fromMs: Long, toMs: Long, kind: Int, width: Float): GapLayout? {
        val key = "$fromMs:$toMs:${width.toInt()}"
        if (gaps.containsKey(key)) return gaps[key]
        val a = fromMs - offsetMs
        val b = toMs - offsetMs
        val segs = ArrayList<Int>()
        for ((k, seg) in view.segments.withIndex()) {
            if (seg.chord == null) continue
            if (seg.startMs >= b) break
            val inside = seg.startMs >= a || seg.endMs > a + 1_500
            // a chord that starts less than 2.5 s before the next line and sounds mostly in it is that line's first chord
            // (the singer's pickup), not the row's: chord sheets write it over the line only (beta 29, "Penjaga Hati")
            val pickup = seg.endMs > b && b - seg.startMs < 2_500 && b - seg.startMs < seg.endMs - b
            if (inside && seg.endMs > a && !pickup) segs += k
            if (segs.size >= 24) break
        }
        val result =
            if (segs.isEmpty()) {
                null
            } else {
                // chord-sheet labels: Intro, Outro; between lines "Musik" from 16 s, "Int." from 8 s, none below
                val text =
                    when {
                        kind != GapKind.BETWEEN -> gapLabels[kind]
                        toMs - fromMs >= 16_000 -> gapLabels[3]
                        toMs - fromMs >= 8_000 -> gapLabels[0]
                        else -> null
                    }
                val label = text?.let { model.measurer.measure(it, labelStyle) }
                val ts = Array(segs.size) { textOf(names[segs[it]]) }
                val xs = FloatArray(segs.size)
                val ys = FloatArray(segs.size)
                val top = label?.let { it.size.height + labelGapPx } ?: 0f
                val lineH = ts.maxOf { it.size.height } + lineGapPx
                // flow the names into lines
                val lineOf = IntArray(segs.size)
                var x = 0f
                var line = 0
                for (i in segs.indices) {
                    val w = ts[i].size.width
                    if (x > 0f && x + w > width) {
                        line++
                        x = 0f
                    }
                    xs[i] = x
                    lineOf[i] = line
                    x += w + gapPx
                }
                // lines follow the lyrics' alignment
                val shift = when (model.rows.firstOrNull { !it.gap }?.align) {
                    TextAlign.Center -> 0.5f
                    TextAlign.End, TextAlign.Right -> 1f
                    else -> 0f
                }
                for (l in 0..line) {
                    val members = segs.indices.filter { lineOf[it] == l }
                    val used = members.maxOf { xs[it] + ts[it].size.width }
                    for (i in members) {
                        xs[i] += (width - used) * shift
                        ys[i] = top + l * lineH
                    }
                }
                val labelX = label?.let { (width - it.size.width) * shift } ?: 0f
                GapLayout(label, labelX, segs.toIntArray(), xs, ys, ts, (top + (line + 1) * lineH - lineGapPx).toInt())
            }
        gaps[key] = result
        return result
    }

    override fun gapHeight(fromMs: Long, toMs: Long, kind: Int, width: Float): Int = gapLayout(fromMs, toMs, kind, width)?.height ?: 0

    override fun DrawScope.drawGapMarks(fromMs: Long, toMs: Long, kind: Int, width: Float, align: TextAlign, near: Boolean) {
        val g = gapLayout(fromMs, toMs, kind, width) ?: return
        g.label?.let { drawText(it, color = model.look.ink.copy(alpha = model.look.ink.alpha * 0.55f), topLeft = Offset(g.labelX, 0f)) }
        // only a row near the sung line reads the clock
        val t = if (near) model.ticker.time - offsetMs else Long.MIN_VALUE
        val now = if (near) view.indexAt(t) else -2
        for (i in g.segs.indices) {
            val text = g.text[i]
            if (g.segs[i] == now) {
                val since = (t - view.segments[now].startMs).coerceAtLeast(0L).toFloat()
                val pop = if (model.look.animations && since < 700f) 1f + 0.16f * kotlin.math.exp(-since / 120f) * kotlin.math.cos(since / 38f) else 1f
                val cx = g.x[i] + text.size.width / 2f
                val cy = g.y[i] + text.size.height / 2f
                scale(pop, pop, Offset(cx, cy)) {
                    val w = text.size.width + 2 * chipPadX
                    val h = text.size.height + 2 * chipPadY
                    val tl = Offset(cx - w / 2, cy - h / 2)
                    drawRoundRect(color.copy(alpha = 0.20f), topLeft = tl, size = Size(w, h), cornerRadius = CornerRadius(h / 2))
                    drawRoundRect(color.copy(alpha = 0.50f), topLeft = tl, size = Size(w, h), cornerRadius = CornerRadius(h / 2), style = Stroke(rimPx))
                    drawText(text, color = color, topLeft = Offset(g.x[i], g.y[i]))
                }
            } else {
                drawText(text, color = color.copy(alpha = 0.85f), topLeft = Offset(g.x[i], g.y[i]))
            }
        }
    }

    private val chipPadX = with(density) { 7.dp.toPx() }
    private val chipPadY = with(density) { 1.dp.toPx() }
    private val rimPx = with(density) { 1.dp.toPx() }

    override fun longPress(line: Int, layout: TextLayoutResult, offset: Offset): Boolean {
        val p = place(line, layout) ?: return false
        val list = marks[line]
        for (k in list.indices) {
            val t = p.text[k]
            val inX = offset.x >= p.x[k] - hitPx && offset.x <= p.x[k] + t.size.width + hitPx
            val inY = offset.y >= p.y[k] - hitPx && offset.y <= p.y[k] + t.size.height + hitPx
            if (inX && inY) {
                onLongPress(view.segments[list[k].segment])
                return true
            }
        }
        return false
    }
}
