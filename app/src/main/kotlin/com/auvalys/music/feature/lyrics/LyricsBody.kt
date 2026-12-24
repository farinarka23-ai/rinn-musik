package com.auvalys.music.feature.lyrics

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.engine.lyrics.Agent
import com.auvalys.engine.lyrics.LyricLine
import com.auvalys.engine.lyrics.LyricsTimeline
import com.auvalys.engine.lyrics.SyncKind
import com.auvalys.engine.lyrics.Ttml
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** How the lyrics are drawn (from the settings, 7D.4 and 7D.10). */
data class LyricsLook(
    val position: TextPosition = TextPosition.LEFT,
    val agentPositions: Boolean = true,
    val blur: Boolean = true,
    val intervalDots: Boolean = true,
    val tapToSeek: Boolean = true,
    /** "Gulir lirik otomatis": not used by this view (it always follows), kept for the setting. */
    val autoScroll: Boolean = true,
    /** Text size setting / 24, clamped 0.75-1.35. */
    val sizeScale: Float = 1f,
    /** Line spacing setting / 1.2, clamped 0.85-1.3. */
    val spacingScale: Float = 1f,
    val ink: Color = Color.White,
    val animations: Boolean = true,
    /** Romanized text as the main line (original underneath). */
    val romanAsMain: Boolean = false,
    /** The app font (the theme's headline family); null = the platform font. */
    val fontFamily: FontFamily? = null,
    /** Background of a selected row (surfaceContainerHighest). */
    val selectionColor: Color = Color.White.copy(alpha = 0.12f),
    /** Room (sp) above every visual line of the main text for [LineMarks] (chord mode); 0 = none. */
    val markSpace: Float = 0f,
    /**
     * Chord mode: instrumental stretches (before the first line, gaps of more than 4 s, after the last line) are rows of
     * their own drawn by [LineMarks] (Intro / Interlude / Outro with their chords), always open, instead of the dots.
     */
    val chordRows: Boolean = false,
)

/**
 * Labels above the words of synced lines (the chords of chord mode, feature/chord). They are drawn inside each row, so
 * they scroll, dim and blur with it; [LyricsLook.markSpace] keeps room for them above every visual line.
 */
internal interface LineMarks {
    /** Draws the labels of document line [line] above the visual lines of [layout]; the canvas sits at the text's origin. */
    fun DrawScope.drawMarks(line: Int, layout: TextLayoutResult, active: Boolean)

    /** A long press at [offset] (text coordinates) of [line]: true when it hit a label (which then handles it). */
    fun longPress(line: Int, layout: TextLayoutResult, offset: Offset): Boolean

    /** Height (px) of an instrumental row from [fromMs] to [toMs] (lyrics time) [width] px wide; 0 = nothing in it. */
    fun gapHeight(fromMs: Long, toMs: Long, kind: Int, width: Float): Int

    /** Draws an instrumental row [width] px wide at the text's origin; [near] = it is on screen near the sung line. */
    fun DrawScope.drawGapMarks(fromMs: Long, toMs: Long, kind: Int, width: Float, align: TextAlign, near: Boolean)
}

/** Kinds of instrumental rows. */
internal object GapKind {
    const val BETWEEN = 0
    const val INTRO = 1
    const val OUTRO = 2
}

/** What the user can do with a line. */
interface LyricsActions {
    /** Seek so that [lineStartMs] (lyrics time) plays. */
    fun seekToLine(lineStartMs: Long)

    /** The timing bar is open: tapping a line sets the offset. Return true when handled. */
    fun alignToLine(lineStartMs: Long): Boolean = false

    fun selectionChanged(selected: List<Int>) {}

    /** The user tried to select a sixth line. */
    fun selectionLimit() {}
}

/** One row of the view: a main line (with its backing vocals) or an instrumental gap. */
internal class Row(
    val key: Int,
    val gap: Boolean,
    /** Index in the document: the main line, or for a gap the line that follows it. */
    val line: Int,
    val background: IntArray,
    val gapFrom: Long,
    val gapTo: Long,
    val align: TextAlign,
    /** A background-vocal line in a row of its own under its main line ([line] = that line, [parent] = the main line). */
    val bgRow: Boolean = false,
    val parent: Int = -1,
    /** For a gap row: [GapKind]. */
    val kind: Int = GapKind.BETWEEN,
)

/**
 * Rows of the view (7D.3, 7D.7). A gap row of three dots goes after a line when the next line starts more than 4 s after
 * its end (its last word; for a blank line its own start; the song start counts as a blank line at 0). Line-timed lines
 * that are not followed by a blank line have no end, so they get no dots. Singer tags win over the position setting.
 */
internal fun buildRows(lines: List<LyricLine>, timeline: LyricsTimeline, look: LyricsLook): List<Row> {
    val base =
        when (look.position) {
            TextPosition.LEFT -> TextAlign.Start
            TextPosition.CENTER -> TextAlign.Center
            TextPosition.RIGHT -> TextAlign.End
        }
    val useAgents = look.agentPositions && lines.any { !it.background && it.text.isNotBlank() && it.agent != null }
    fun align(l: LyricLine): TextAlign =
        if (!useAgents || l.agent == null) {
            base
        } else {
            when (l.agent) {
                Agent.V2 -> TextAlign.End
                Agent.GROUP -> TextAlign.Center
                else -> TextAlign.Start
            }
        }
    val out = ArrayList<Row>()
    val synced = timeline.doc.kind != SyncKind.NONE
    var key = 0
    var prevMain = -1
    for (i in lines.indices) {
        val l = lines[i]
        if (l.background || l.text.isBlank()) continue
        if (synced && (look.intervalDots || look.chordRows) && l.startMs >= 0) {
            val prevEnd: Long? =
                if (prevMain < 0) {
                    0L
                } else {
                    val p = lines[prevMain]
                    if (p.hasPieces) {
                        p.endMs
                    } else {
                        // a blank line after it marks its end
                        (prevMain + 1 until i).firstOrNull { !lines[it].background && lines[it].text.isBlank() && lines[it].startMs >= 0 }?.let { lines[it].startMs }
                    }
                }
            if (prevEnd != null && l.startMs - prevEnd > 4000) out += Row(key++, true, i, IntArray(0), prevEnd, l.startMs - 650, align(l), kind = if (prevMain < 0) GapKind.INTRO else GapKind.BETWEEN)
        }
        val bg = ArrayList<Int>()
        var j = i + 1
        while (j < lines.size && lines[j].background) {
            if (lines[j].text.isNotBlank()) bg += j
            j++
        }
        out += Row(key++, false, i, bg.toIntArray(), 0, 0, align(l))
        // each background vocal ("(ooh)") in a row of its own under its main line
        for (b in bg) out += Row(key++, false, b, IntArray(0), 0, 0, align(l), bgRow = true, parent = i)
        prevMain = i
    }
    // chord mode: what comes after the last line (its last word, or 4 s after a line-timed one)
    if (synced && look.chordRows && prevMain >= 0) {
        val last = lines[prevMain]
        val end = if (last.hasPieces) last.endMs else timeline.activeEnd[prevMain]
        out += Row(key++, true, prevMain, IntArray(0), end, Long.MAX_VALUE / 4, align(last), kind = GapKind.OUTRO)
    }
    return out
}

/** Text layouts of one row (rebuilt when the width or the texts change). */
internal class RowCache {
    var width = -1
    var main: TextLayoutResult? = null
    var roman: TextLayoutResult? = null
    var translation: TextLayoutResult? = null
    var background: Array<TextLayoutResult?> = emptyArray()
    var bgText: Array<String> = emptyArray()
    var mainText: String = ""
    var height = 0
    var bgHeight = 0
    var pad = 0

    /** Per-word / per-letter plan of the line (null = the plain sweep). */
    var letters: LetterLine? = null
}

/** Opacity, scale and blur (dp) a row aims for. */
internal data class Depth(val alpha: Float, val scale: Float, val blur: Float)

@Stable
internal class LyricsBodyModel(
    val lyrics: SongLyrics,
    val look: LyricsLook,
    val ticker: LyricsTicker,
    val measurer: TextMeasurer,
    density: Density,
    val canBlur: Boolean,
) {
    val timeline = lyrics.timeline
    val lines = lyrics.doc.lines
    val synced = lyrics.doc.kind != SyncKind.NONE
    val lineSynced = lyrics.doc.kind == SyncKind.LINE
    val rows: List<Row> = buildRows(lines, timeline, look)

    /** Row index of each document line (-1 for lines without a row). */
    val rowOfLine = IntArray(lines.size) { -1 }.also { a -> rows.forEachIndexed { r, row -> if (!row.gap) a[row.line] = r } }

    /** The 14 dp soft edge and the 7 dp word offset of the sweep (7D.5). */
    val edgePx = with(density) { 14.dp.toPx() }
    val wordOffsetPx = with(density) { 7.dp.toPx() }
    val bgBottomPx = with(density) { 2.dp.toPx() }.roundToInt()

    val glide = ScrollGlide()
    val painter = with(density) { SweepPainter(14.dp.toPx()) }
    val sidePx = with(density) { (if (look.position == TextPosition.CENTER) 24.dp else 20.dp).toPx() }
    val rowPadPx = with(density) { 10.dp.toPx() }.roundToInt()
    val gapPx = with(density) { 6.dp.toPx() }.roundToInt()
    val dotPx = with(density) { 12.dp.toPx() }
    val dotGapPx = with(density) { 9.dp.toPx() }
    val dotRowPx = with(density) { (12.dp + 32.dp).toPx() }.roundToInt()
    val romanPadPx = with(density) { 2.dp.toPx() }.roundToInt()
    val translationPadPx = with(density) { 4.dp.toPx() }.roundToInt()
    val wavePx = with(density) { 68.dp.toPx() }
    val limitTopPx = with(density) { 100.dp.toPx() }
    val limitBottomPx = with(density) { 150.dp.toPx() }
    val blurUnitPx = with(density) { 0.8.dp.toPx() }
    private val risePx = with(density) { 18.dp.toPx() }

    private val trim = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both)

    /** With marks: the room goes above each visual line (the first one too). */
    private val markTrim = LineHeightStyle(LineHeightStyle.Alignment.Bottom, LineHeightStyle.Trim.LastLineBottom)
    val mainStyle =
        TextStyle(
            fontFamily = look.fontFamily,
            fontSize = (36 * look.sizeScale).sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.3).sp,
            lineHeight = (36 * look.sizeScale * 1.25f * look.spacingScale + look.markSpace).sp,
            lineHeightStyle = if (look.markSpace > 0f) markTrim else trim,
        )

    /** The labels above the lines (chord mode), or null. */
    var marks: LineMarks? by mutableStateOf(null)
    val bgStyle = mainStyle.copy(fontSize = (36 * 0.7f * look.sizeScale).sp, lineHeight = (36 * 0.7f * look.sizeScale * 1.25f * look.spacingScale).sp, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Italic, lineHeightStyle = trim)
    val romanStyle = TextStyle(fontFamily = look.fontFamily, fontSize = 18.sp, fontWeight = FontWeight.Normal, lineHeight = 20.sp)
    val translationStyle = TextStyle(fontFamily = look.fontFamily, fontSize = 16.sp, fontWeight = FontWeight.Normal, lineHeight = 20.sp)

    var romanized: List<String?>? by mutableStateOf(null)
    var translation: List<String?>? by mutableStateOf(lyrics.translation)

    /** Selected document lines (selection mode when not empty). */
    var selection by mutableStateOf<List<Int>>(emptyList())
    var browsing by mutableStateOf(false)

    /** A finger is on the lyrics (no automatic return meanwhile). */
    var touching = false

    /** A gap's dots are showing (they breathe on the wall clock, so frames keep coming). */
    var breathing = false

    // ---- layout ------------------------------------------------------------------------------------------------
    var tops = IntArray(rows.size)
    var heights = IntArray(rows.size)
    var viewport = 0
    var layoutVersion by mutableIntStateOf(0)

    fun onLayout(newTops: IntArray, newHeights: IntArray, height: Int) {
        val changed = height != viewport || !newTops.contentEquals(tops) || !newHeights.contentEquals(heights)
        tops = newTops
        heights = newHeights
        viewport = height
        if (changed) layoutVersion++
    }

    /** Hand scrolling stops dead where the last row's bottom is 100 dp below the top, or the first row's top 150 dp above the bottom. */
    val minScroll: Float get() = ((tops.firstOrNull() ?: 0) - viewport + limitBottomPx).coerceAtMost(maxScrollRaw)
    private val maxScrollRaw: Float get() = (tops.lastOrNull() ?: 0) + (heights.lastOrNull() ?: 0) - limitTopPx
    val maxScroll: Float get() = maxScrollRaw.coerceAtLeast(minScroll)

    // ---- which line is sung and where the view sits ---------------------------------------------------------------

    /** Document line the view sits on (-1 = before the first line). */
    private var anchorLine = -2
    var anchorRow by mutableIntStateOf(0)
        private set

    /** +1 while the view moves on to a later line, -1 back. */
    var direction = 1

    /** The latest active main line at [t], or -1. */
    private fun latestActive(t: Long): Int {
        val latest = timeline.latestStarted(t)
        if (latest < 0) return -1
        if (lineSynced) return if (t < timeline.activeEnd[latest]) latest else -1
        var k = latest
        var seen = 0
        while (k >= 0 && seen < 6) {
            val l = lines[k]
            if (!l.background && l.text.isNotBlank()) {
                seen++
                if (timeline.isActive(k, t)) return k
            }
            k--
        }
        return -1
    }

    private fun nextMainAfter(line: Int): Int {
        for (i in line + 1 until lines.size) if (!lines[i].background && lines[i].text.isNotBlank() && lines[i].startMs >= 0) return i
        return -1
    }

    /**
     * Moves the anchor (7D.6): new lyrics and seeks go to the latest active main line (in a pause the last that has
     * started); line-synced lyrics move 250 ms before a line starts. When the line ends the view moves to the latest
     * active line, else on to the next line (it waits there dim); it never moves backwards except on a seek.
     */
    fun advance(t: Long, seek: Boolean) {
        if (!synced) return
        val lead = if (lineSynced) 250L else 0L
        val started = timeline.latestStarted(t + lead)
        val before = anchorLine
        if (anchorLine == -2 || seek) {
            anchorLine = latestActive(t).takeIf { it >= 0 } ?: started
        } else if (anchorLine < 0) {
            if (started >= 0) anchorLine = started
        } else {
            val cur = anchorLine
            val next = timeline.nextStart(cur)
            val ended = if (lineSynced) next >= 0 && t + lead >= next else t >= timeline.activeEnd[cur]
            if (ended) {
                val act = latestActive(t)
                val n = nextMainAfter(cur)
                anchorLine = if (act > cur) act else if (n >= 0) n else cur
            } else if (!timeline.isActive(cur, t) && started > cur) {
                anchorLine = started
            }
        }
        if (anchorLine != before && before >= -1) direction = if (anchorLine >= before) 1 else -1
        anchorRow = rowFor(anchorLine, t)
    }

    /** The row of [line]; a blank LRC line's dots row while it shows; the intro's dots (row 0) before the first line. */
    private fun rowFor(line: Int, t: Long): Int {
        if (rows.isEmpty()) return 0
        if (line < 0) return 0
        val r = rowOfLine[line].coerceAtLeast(0)
        val n = r + 1
        if (lineSynced && n < rows.size && rows[n].gap && t >= rows[n].gapFrom && t < rows[n].gapTo) return n
        return r
    }

    /** Document lines sung right now (duets may have several). */
    val activeLines by derivedStateOf {
        if (!synced) return@derivedStateOf ActiveSet.NONE
        val t = ticker.time
        val latest = timeline.latestStarted(t)
        if (latest < 0) return@derivedStateOf ActiveSet.NONE
        if (lineSynced) return@derivedStateOf if (t < timeline.activeEnd[latest]) ActiveSet(intArrayOf(latest)) else ActiveSet.NONE
        var a = -1
        var b = -1
        var c = -1
        var k = latest
        var seen = 0
        while (k >= 0 && seen < 6) {
            val l = lines[k]
            if (!l.background && l.text.isNotBlank()) {
                seen++
                if (timeline.isActive(k, t)) {
                    if (a < 0) a = k else if (b < 0) b = k else if (c < 0) c = k
                }
            }
            k--
        }
        when {
            a < 0 -> ActiveSet.NONE
            b < 0 -> ActiveSet(intArrayOf(a))
            c < 0 -> ActiveSet(intArrayOf(b, a))
            else -> ActiveSet(intArrayOf(c, b, a))
        }
    }

    var appearStart = 0L
    var lastTouch by mutableLongStateOf(0L)

    /** Until this time (System.nanoTime) rows take their depth at once instead of animating to it (a first show). */
    var snapDepthUntil = 0L

    /**
     * The view comes on screen again after it was kept hidden: it sits on the sung line at once (no glide, no rows
     * dimming or sharpening into place), as on a first show.
     */
    fun reveal(t: Long, now: Long) {
        browsing = false
        advance(t, seek = true)
        snapDepthUntil = System.nanoTime() + REVEAL_SNAP_NS
        if (viewport > 0) glide.snapTo(targetScroll(), now)
        ticker.frame = now
    }

    fun busy(now: Long): Boolean = glide.moving(now) || breathing || (!synced && now - appearStart < 1_200_000_000L)

    fun targetScroll(): Float {
        if (rows.isEmpty() || viewport == 0) return 0f
        val r = anchorRow.coerceIn(0, rows.lastIndex)
        return tops[r] - viewport * 0.32f
    }

    /**
     * Depth by distance (7D.4): the sung line 1 / 1 / no blur; every other row max(0.56 - 0.09 x max(d, 1), 0.18) at
     * 0.94 with a 0.8 dp x d blur for 1-4 rows (none beyond); while browsing or selecting the sung line 1, the rest 0.5,
     * no blur. Background-vocal rows are inside their main row.
     */
    fun depthOf(index: Int): Depth {
        val row = rows[index]
        // a background-vocal row is never stepped back
        if (row.bgRow) return Depth(1f, 1f, 0f)
        // a background vocal being sung also marks its main line as sung
        val t = ticker.time
        val sung = !row.gap && (activeLines.contains(row.line) || row.background.any { timeline.isActive(it, t) })
        if (sung) return Depth(1f, 1f, 0f)
        if (browsing || selection.isNotEmpty()) {
            val selected = !row.gap && selection.contains(row.line)
            return Depth(if (selected) 1f else 0.5f, 0.94f, 0f)
        }
        val d = abs(index - anchorRow).coerceAtMost(5)
        val alpha = maxOf(0.56f - 0.09f * maxOf(d, 1), 0.18f)
        val blur = if (d in 1..4) 0.8f * d else 0f
        return Depth(alpha, 0.94f, blur)
    }

    fun blurOf(px: Float): RenderEffect? {
        if (!canBlur || !look.blur) return null
        if (px < 0.05f * blurUnitPx / 0.8f) return null
        val step = (px * 2).roundToInt()
        if (step <= 0) return null
        return blurCache.getOrPut(step) { BlurEffect(step / 2f, step / 2f, TileMode.Decal) }
    }

    private val blurCache = HashMap<Int, RenderEffect>()

    /** Unsynced lyrics ease in one after another (min(i, 14) x 40 ms, 450 ms each, rising 18 dp): the eased share. */
    fun appearShare(row: Int, now: Long): Float {
        if (synced || !look.animations) return 1f
        val t = ((now - appearStart) / 1_000_000f - 40f * minOf(row, 14)) / 450f
        val p = t.coerceIn(0f, 1f)
        return 1f - (1f - p) * (1f - p) * (1f - p)
    }

    fun appearRise(share: Float): Float = (1f - share) * risePx

    /** The wave (7D.6): rows behind the anchor in the direction of travel start late, 20 ms per 68 dp, at most 200 ms. */
    fun waveDelayNs(index: Int): Long {
        if (rows.isEmpty() || !look.animations) return 0L
        val a = anchorRow.coerceIn(0, rows.lastIndex)
        val dist = (tops.getOrElse(index) { 0 } - tops.getOrElse(a) { 0 }).toFloat()
        val behind = if (direction >= 0) dist > 0f else dist < 0f
        if (!behind) return 0L
        val ms = (abs(dist) / wavePx * 20f).coerceAtMost(200f)
        return (ms * 1_000_000L).toLong()
    }

    // ---- measuring -----------------------------------------------------------------------------------------------

    fun measure(row: Row, cache: RowCache, width: Int): RowCache {
        if (row.gap && look.chordRows) {
            // chord mode: an instrumental row is as tall as its chords need (the marks are read as state)
            val m = marks
            cache.height = m?.gapHeight(row.gapFrom, row.gapTo, row.kind, width - 2 * sidePx)?.let { if (it > 0) it + 2 * rowPadPx else 0 } ?: 0
            cache.width = -1
            return cache
        }
        val main = mainTextOf(row)
        val roman = secondTextOf(row)
        val tr = if (row.gap) null else translation?.getOrNull(row.line)?.takeIf { it.isNotBlank() }
        val bgTexts = Array(row.background.size) { Ttml.stripBrackets(lines[row.background[it]].text).first }
        val textWidth = (width - 2 * sidePx).roundToInt().coerceAtLeast(1)
        val sameTexts =
            cache.width == width && cache.mainText == main &&
                (cache.roman?.layoutInput?.text?.text ?: "") == (roman ?: "") &&
                (cache.translation?.layoutInput?.text?.text ?: "") == (tr ?: "") && cache.bgText.contentEquals(bgTexts)
        if (sameTexts) return cache
        val c = Constraints(maxWidth = textWidth)
        val align = row.align
        cache.width = width
        cache.mainText = main
        cache.pad = rowPadPx
        if (row.gap) {
            cache.main = null
            cache.roman = null
            cache.translation = null
            cache.background = emptyArray()
            cache.bgText = emptyArray()
            cache.letters = null
            cache.height = dotRowPx
            cache.bgHeight = 0
            if (look.chordRows) cache.width = -1
            return cache
        }
        if (row.bgRow) {
            // 0.7 x the main size, SemiBold italic, the parentheses removed; no top padding, 2 dp under it
            cache.main = measurer.measure(main, bgStyle.copy(textAlign = align), constraints = c)
            cache.roman = null
            cache.translation = null
            cache.background = emptyArray()
            cache.bgText = emptyArray()
            cache.letters = null
            cache.pad = 0
            cache.height = cache.main!!.size.height + bgBottomPx
            cache.bgHeight = 0
            return cache
        }
        cache.letters = letterLineOf(lines[row.line], main, timeline, row.line)
        cache.main = measurer.measure(main, mainStyle.copy(textAlign = align), constraints = c)
        cache.roman = roman?.let { measurer.measure(it, romanStyle.copy(textAlign = align), constraints = c) }
        cache.translation = tr?.let { measurer.measure(it, translationStyle.copy(textAlign = align), constraints = c) }
        cache.bgText = bgTexts
        cache.background = Array(bgTexts.size) { measurer.measure(bgTexts[it], bgStyle.copy(textAlign = align), constraints = c) }
        cache.height =
            2 * rowPadPx + cache.main!!.size.height +
                (cache.roman?.let { it.size.height + romanPadPx } ?: 0) +
                (cache.translation?.let { it.size.height + translationPadPx } ?: 0)
        cache.bgHeight = cache.background.sumOf { it?.size?.height ?: 0 }
        return cache
    }

    fun mainTextOf(row: Row): String {
        if (row.gap) return ""
        if (row.bgRow) return Ttml.stripBrackets(lines[row.line].text).first
        val original = lines[row.line].text
        if (look.romanAsMain) romanized?.getOrNull(row.line)?.takeIf { it.isNotBlank() }?.let { return it }
        return original
    }

    /** The line under the main text: romanization, or the original when romanization is the main line. */
    fun secondTextOf(row: Row): String? {
        if (row.gap) return null
        val r = romanized?.getOrNull(row.line)?.takeIf { it.isNotBlank() } ?: return null
        return if (look.romanAsMain) lines[row.line].text else r
    }

    /**
     * How far the sweep of [row] has gone at [t], in px along the wrapped text (7D.5). Word timing: a piecewise linear
     * curve through (word start, left edge + 7 dp) and (word end, right edge + 7 dp), creeping across the space between
     * two words; the first word starts at 0, the last ends at 100 %. Line timing (or a shown text that is not the
     * original): linear over the line.
     */
    fun along(row: Row, cache: RowCache, t: Long): Float {
        val layout = cache.main ?: return 0f
        val total = sweepLength(layout, edgePx)
        val line = lines[row.line]
        if (!line.hasPieces || cache.mainText != line.text) return timeline.progress(row.line, t) * total
        val ps = line.pieces
        if (t <= ps.first().startMs) return 0f
        if (t >= ps.last().endMs) return total
        fun startOf(k: Int): Float = if (k == 0) 0f else alongOfChar(layout, ps[k].charStart, edgePx) + wordOffsetPx
        fun endOf(k: Int): Float {
            if (k == ps.lastIndex) return total
            var e = ps[k].charEnd.coerceIn(0, line.text.length)
            while (e > ps[k].charStart && line.text[e - 1].isWhitespace()) e--
            return alongOfChar(layout, e, edgePx) + wordOffsetPx
        }
        for (k in ps.indices) {
            val p = ps[k]
            if (t < p.startMs) {
                // between word k - 1 and word k: the edge creeps across the space
                val a = endOf(k - 1)
                val b = startOf(k)
                val prevEnd = ps[k - 1].endMs
                val f = ((t - prevEnd).toFloat() / (p.startMs - prevEnd).coerceAtLeast(1)).coerceIn(0f, 1f)
                return (a + (b - a) * f).coerceIn(0f, total)
            }
            if (t < p.endMs) {
                val f = ((t - p.startMs).toFloat() / (p.endMs - p.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
                val a = startOf(k)
                return (a + (endOf(k) - a) * f).coerceIn(0f, total)
            }
        }
        return total
    }

    /** Sung characters of the main text of [row] at [t]. */
    fun filled(row: Row, cache: RowCache, t: Long): Float {
        val shown = cache.mainText
        val original = lines[row.line].text
        if (shown == original) return timeline.filledChars(row.line, t)
        return timeline.progress(row.line, t) * shown.length
    }
}

/** A small set of active line indices with content equality (so derived states only fire on real changes). */
internal class ActiveSet(val lines: IntArray) {
    fun contains(i: Int): Boolean {
        for (l in lines) if (l == i) return true
        return false
    }

    override fun equals(other: Any?): Boolean = other is ActiveSet && other.lines.contentEquals(lines)

    override fun hashCode(): Int = lines.contentHashCode()

    companion object {
        val NONE = ActiveSet(IntArray(0))
    }
}

/**
 * The lyrics lines (7D.3-7D.7): the view sits with its anchor row's top at 32 % of the area, the edges fade (13 % /
 * 86 %), rows step back in depth, the sung part sweeps word by word. Following and seeks glide along a critically
 * damped curve with a wave; a drag takes the view off the song (hard limits, friction 1.8) until 8 s after the last
 * touch. All per-frame work happens in layer and draw lambdas.
 */
@Composable
internal fun LyricsBody(
    model: LyricsBodyModel,
    actions: LyricsActions,
    modifier: Modifier = Modifier,
    /** False on the lock screen: the view only follows the song. */
    handScroll: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    val ticker = model.ticker

    // a view kept hidden and shown again sits on the sung line at once
    androidx.compose.runtime.DisposableEffect(model) {
        val reveal = { model.reveal(ticker.time, ticker.nowNanos) }
        ticker.onReveal = reveal
        // a first show places the rows at their depth without animating into it
        model.snapDepthUntil = System.nanoTime() + REVEAL_SNAP_NS
        onDispose { if (ticker.onReveal === reveal) ticker.onReveal = null }
    }

    // the anchor follows the song (stateful: it never moves backwards except on a seek)
    LaunchedEffect(model) {
        var lastSeeks = ticker.seeks
        snapshotFlow { ticker.time to ticker.seeks }.collect { (t, seeks) ->
            val seek = seeks != lastSeeks
            lastSeeks = seeks
            if (!model.browsing || seek) model.advance(t, seek)
        }
    }
    // follow the anchor: new lyrics are placed at once; changes and seeks glide
    LaunchedEffect(model) {
        var first = true
        var lastSeeks = ticker.seeks
        snapshotFlow { Triple(model.anchorRow, model.layoutVersion, ticker.seeks) }.collect { (_, _, seeks) ->
            if (model.viewport == 0) return@collect
            val now = ticker.nowNanos
            val target = model.targetScroll()
            if (first) {
                model.glide.snapTo(target, now)
                first = false
            } else if (seeks != lastSeeks) {
                model.browsing = false
                if (model.look.animations) model.glide.glideTo(target, now) else model.glide.snapTo(target, now)
            } else if (!model.browsing && model.synced) {
                if (model.look.animations) model.glide.glideTo(target, now) else model.glide.snapTo(target, now)
            }
            lastSeeks = seeks
            ticker.frame = now
        }
    }
    // 8 s after the last touch (or the end of a fling) the view follows the song again
    LaunchedEffect(model.lastTouch, model.browsing) {
        if (!model.browsing || !model.synced) return@LaunchedEffect
        delay(8_000)
        if (model.selection.isEmpty() && !model.touching) {
            model.browsing = false
            model.advance(ticker.time, seek = true)
            model.glide.glideTo(model.targetScroll(), ticker.nowNanos)
            ticker.frame = ticker.nowNanos
        }
    }

    val dragState =
        rememberDraggableState { delta ->
            val now = ticker.nowNanos
            val current = model.glide.valueAt(now)
            model.browsing = true
            model.glide.setManual((current - delta).coerceIn(model.minScroll, model.maxScroll), now)
            ticker.frame = System.nanoTime()
        }

    Layout(
        content = {
            model.rows.forEachIndexed { index, row ->
                key(row.key) { LyricRowView(model, row, index, actions, scope) }
            }
        },
        modifier =
            modifier
                .clipToBounds()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val fade = Brush.verticalGradient(0f to Color.Transparent, 0.13f to Color.Black, 0.86f to Color.Black, 1f to Color.Transparent)
                    onDrawWithContent {
                        drawContent()
                        drawRect(fade, blendMode = BlendMode.DstIn)
                    }
                }
                .draggable(
                    state = dragState,
                    orientation = Orientation.Vertical,
                    enabled = handScroll,
                    onDragStarted = {
                        model.touching = true
                        model.lastTouch = System.nanoTime()
                    },
                    onDragStopped = { velocity ->
                        model.touching = false
                        scope.launch {
                            // exponential decay with friction 1.8, stopping dead at a limit
                            AnimationState(model.glide.valueAt(ticker.nowNanos), -velocity).animateDecay(exponentialDecay(frictionMultiplier = 1.8f)) {
                                val v = value.coerceIn(model.minScroll, model.maxScroll)
                                model.glide.setManual(v, System.nanoTime())
                                ticker.frame = System.nanoTime()
                                if (v != value) cancelAnimation()
                            }
                            model.lastTouch = System.nanoTime()
                        }
                    },
                ),
    ) { measurables, constraints ->
        val w = constraints.maxWidth
        val h = if (constraints.hasBoundedHeight) constraints.maxHeight else 2000
        val placeables = measurables.map { it.measure(Constraints(minWidth = w, maxWidth = w)) }
        val tops = IntArray(placeables.size)
        val heights = IntArray(placeables.size)
        var y = 0
        for (i in placeables.indices) {
            // 6 dp between rows, none before a dots row or a background-vocal row
            val next = model.rows.getOrNull(i + 1)
            tops[i] = y
            heights[i] = placeables[i].height
            y += placeables[i].height + if (next != null && !next.gap && !next.bgRow) model.gapPx else 0
        }
        model.onLayout(tops, heights, h)
        layout(w, h) { placeables.forEachIndexed { i, p -> p.place(0, tops[i]) } }
    }
}

/**
 * The depth of one row (opacity 320 ms, scale on a spring 1.0 / 300, blur 420 ms), animated from where it is; one
 * effect per row instead of one per value.
 */
private class DepthMotion(start: Depth) {
    val alpha = Animatable(start.alpha)
    val scale = Animatable(start.scale)
    val blur = Animatable(start.blur)
    private var last = start

    suspend fun follow(target: Depth, model: LyricsBodyModel) {
        if (target == last) return
        last = target
        if (!model.look.animations || System.nanoTime() < model.snapDepthUntil) {
            alpha.snapTo(target.alpha)
            scale.snapTo(target.scale)
            blur.snapTo(target.blur)
            return
        }
        coroutineScope {
            launch { alpha.animateTo(target.alpha, tween(320)) }
            launch { scale.animateTo(target.scale, spring(dampingRatio = 1f, stiffness = 300f)) }
            launch { blur.animateTo(target.blur, tween(420)) }
        }
    }
}

@Composable
private fun LyricRowView(model: LyricsBodyModel, row: Row, index: Int, actions: LyricsActions, scope: kotlinx.coroutines.CoroutineScope) {
    val cache = remember(row) { RowCache() }
    val ticker = model.ticker
    // a tap squeezes the line to 0.985 (120 ms); animated only while pressed
    val squeeze = remember { Animatable(1f) }

    // each row animates its own depth: scale spring(1.0, 300), opacity 320 ms, blur 420 ms
    val target by remember(model, index) { derivedStateOf { if (model.synced) model.depthOf(index) else Depth(1f, 1f, 0f) } }
    val depth = remember(model, index) { DepthMotion(target) }
    LaunchedEffect(depth, target) { depth.follow(target, model) }

    // a background-vocal row shows while it or its main line sings: its height at once, fading in 250 ms after 100 ms
    // and out in 250 ms
    val bgShown: State<Boolean>? =
        if (!row.bgRow) {
            null
        } else {
            remember(model, row) {
                derivedStateOf {
                    if (!model.synced) return@derivedStateOf true
                    val t = ticker.time
                    val main = model.lines[row.parent]
                    t >= main.startMs && t < maxOf(model.timeline.activeEnd[row.line], model.timeline.activeEnd[row.parent])
                }
            }
        }
    val bgFrac: State<Float>? =
        if (bgShown == null) null else animateFloatAsState(if (bgShown.value) 1f else 0f, if (bgShown.value) tween(250, delayMillis = 100) else tween(250), label = "bg")

    // an instrumental gap unfolds while it shows and the view follows the song (260 ms)
    val gapFrac: State<Float>? =
        if (!row.gap) {
            null
        } else if (model.look.chordRows) {
            remember { mutableStateOf(1f) }
        } else {
            val gapShown by remember(model, row) {
                derivedStateOf { model.synced && !model.browsing && ticker.time >= row.gapFrom && ticker.time < row.gapTo }
            }
            LaunchedEffect(gapShown) { model.breathing = gapShown }
            animateFloatAsState(if (gapShown) 1f else 0f, if (model.look.animations) tween(260, easing = FastOutSlowInEasing) else tween(0), label = "gap")
        }

    Spacer(
        Modifier
            .layout { measurable, constraints ->
                val c = model.measure(row, cache, constraints.maxWidth)
                val h =
                    if (gapFrac != null) {
                        (c.height * gapFrac.value).roundToInt()
                    } else if (bgShown != null && bgFrac != null) {
                        if (bgShown.value || bgFrac.value > 0.001f) c.height else 0
                    } else {
                        c.height
                    }
                val p = measurable.measure(Constraints.fixed(constraints.maxWidth, h.coerceAtLeast(0)))
                layout(constraints.maxWidth, h.coerceAtLeast(0)) { p.place(0, 0) }
            }
            .graphicsLayer {
                val now = ticker.frame
                val scroll = model.glide.valueAt(now - model.waveDelayNs(index))
                val appearAlpha = model.appearShare(index, ticker.frame)
                translationY = -scroll + model.appearRise(appearAlpha)
                if (model.synced) {
                    alpha = depth.alpha.value * appearAlpha * (gapFrac?.value ?: bgFrac?.value ?: 1f)
                    val s = depth.scale.value * (if (gapFrac != null) 0.85f + 0.15f * gapFrac.value else 1f)
                    scaleX = s * squeeze.value
                    scaleY = s * squeeze.value
                    renderEffect = model.blurOf(depth.blur.value * model.blurUnitPx / 0.8f)
                } else {
                    // unsynced: the row's step by its centre's distance from the middle of the area
                    val center = model.viewport / 2f
                    val rowMid = (model.tops.getOrElse(index) { 0 } + model.heights.getOrElse(index) { 0 } / 2f) - scroll
                    val share = if (model.viewport > 0) abs(rowMid - center) / model.viewport else 0f
                    val step = if (share < 0.28f) 0 else if (share < 0.38f) 1 else 2
                    alpha = (if (step == 0) 0.94f else if (step == 1) 0.78f else 0.62f) * appearAlpha
                    scaleX = squeeze.value
                    scaleY = squeeze.value
                    renderEffect = model.blurOf((if (step == 0) 0f else if (step == 1) 0.7f else 1.4f) * model.blurUnitPx / 0.8f)
                }
                transformOrigin =
                    androidx.compose.ui.graphics.TransformOrigin(
                        when (row.align) {
                            TextAlign.End -> 1f
                            TextAlign.Center -> 0.5f
                            else -> 0f
                        },
                        0.5f,
                    )
            }
            .drawBehind { drawRow(model, row, index, cache, gapFrac?.value ?: 0f) }
            .pointerInput(model, row) {
                if (row.gap || row.bgRow) return@pointerInput
                detectTapGestures(
                    onPress = {
                        scope.launch { squeeze.animateTo(0.985f, tween(120)) }
                        tryAwaitRelease()
                        scope.launch { squeeze.animateTo(1f, tween(120)) }
                    },
                    onTap = {
                        val line = row.line
                        if (model.selection.isNotEmpty()) {
                            val sel = model.selection
                            when {
                                line in sel -> model.selection = sel - line
                                sel.size >= 5 -> actions.selectionLimit()
                                else -> model.selection = (sel + line).sorted()
                            }
                            if (model.selection != sel) actions.selectionChanged(model.selection)
                            return@detectTapGestures
                        }
                        val start = model.lines[line].startMs
                        if (!model.synced || start < 0) return@detectTapGestures
                        if (actions.alignToLine(start)) return@detectTapGestures
                        if (model.look.tapToSeek) {
                            model.browsing = false
                            actions.seekToLine(start)
                        }
                    },
                    onLongPress = { at ->
                        // a long press on a chord label edits it instead of selecting the line
                        val m = model.marks
                        val main = cache.main
                        if (m != null && main != null && model.selection.isEmpty() && m.longPress(row.line, main, Offset(at.x - model.sidePx, at.y - cache.pad))) {
                            return@detectTapGestures
                        }
                        if (model.selection.isEmpty()) {
                            model.selection = listOf(row.line)
                            actions.selectionChanged(model.selection)
                        }
                    },
                )
            },
    )
}

private fun DrawScope.drawRow(model: LyricsBodyModel, row: Row, index: Int, cache: RowCache, gapFrac: Float) {
    val ink = model.look.ink
    if (row.gap) {
        if (model.look.chordRows) {
            val m = model.marks ?: return
            val near = kotlin.math.abs(index - model.anchorRow) <= 3
            translate(left = model.sidePx, top = model.rowPadPx.toFloat()) { with(m) { drawGapMarks(row.gapFrom, row.gapTo, row.kind, size.width - 2 * model.sidePx, row.align, near) } }
            return
        }
        if (gapFrac <= 0f) return
        drawGap(model, row)
        return
    }
    val main = cache.main ?: return
    if (row.bgRow) {
        // background vocals: ink x 0.7 sung, 28 % unsung
        translate(left = model.sidePx) {
            val t = model.ticker.time
            val full = ink.copy(alpha = ink.alpha * 0.7f)
            if (model.synced && model.timeline.isActive(row.line, t)) {
                with(model.painter) { drawSwept(main, model.timeline.progress(row.line, t) * cache.mainText.length, full, ink.copy(alpha = ink.alpha * 0.28f)) }
            } else {
                drawText(main, color = full)
            }
        }
        return
    }
    // a selected row gets its background in the 8 dp rounded row
    if (model.selection.contains(row.line)) drawRoundRect(model.look.selectionColor, cornerRadius = CornerRadius(8.dp.toPx()))
    translate(left = model.sidePx, top = cache.pad.toFloat()) {
        val active = model.synced && model.activeLines.contains(row.line)
        val plan = cache.letters
        val near = kotlin.math.abs(index - model.anchorRow) <= 3
        // the lyrics time is read only by rows that sweep: a row drawn plainly is not redrawn on every frame of the song
        if (plan != null && model.synced && (active || near)) {
            val t = model.ticker.time
            // right-to-left / Indic lines word by word; held syllables letter by letter
            if (plan.kind == LetterKind.WORDS) drawWords(main, plan, t, ink) else drawLetters(main, plan, t, ink, row.align)
        } else if (active) {
            val t = model.ticker.time
            // the unsung part at 40 %, the sung part swept along the text with the 7 dp word offset
            with(model.painter) { drawAlong(main, model.along(row, cache, t), ink, ink.copy(alpha = 0.4f)) }
        } else {
            drawText(main, color = ink)
        }
        model.marks?.let { m -> with(m) { drawMarks(row.line, main, active) } }
        var y = main.size.height.toFloat()
        cache.roman?.let {
            y += model.romanPadPx
            drawText(it, color = ink.copy(alpha = 0.6f), topLeft = Offset(0f, y))
            y += it.size.height
        }
        cache.translation?.let {
            y += model.translationPadPx
            drawText(it, color = ink.copy(alpha = 0.5f), topLeft = Offset(0f, y))
            y += it.size.height
        }
    }
}

/**
 * Three 12 dp dots 9 dp apart (7D.7): each a 25 % ink disc with a solid ink disc growing from its centre as the gap
 * passes (dot k fills over its third); the group breathes between 0.92 and 1.08 (smoothstep, 1.1 s up and 1.1 s down on
 * the wall clock, so also while paused).
 */
private fun DrawScope.drawGap(model: LyricsBodyModel, row: Row) {
    val t = model.ticker.time
    val span = (row.gapTo - row.gapFrom).coerceAtLeast(1)
    val p = ((t - row.gapFrom).toFloat() / span).coerceIn(0f, 1f)
    val total = model.dotPx * 3 + model.dotGapPx * 2
    val left =
        when (row.align) {
            TextAlign.End -> size.width - model.sidePx - total
            TextAlign.Center -> (size.width - total) / 2f
            else -> model.sidePx
        }
    val cy = size.height / 2f
    val breathe =
        if (model.look.animations) {
            val ms = (System.nanoTime() / 1_000_000L) % 2200L
            val tri = if (ms < 1100) ms / 1100f else (2200 - ms) / 1100f
            val e = tri * tri * (3f - 2f * tri)
            0.92f + 0.16f * e
        } else {
            1f
        }
    // read the frame so the breathing redraws every frame while the dots show
    @Suppress("UNUSED_VARIABLE")
    val frame = model.ticker.frame
    val pivotX =
        when (row.align) {
            TextAlign.End -> left + total
            TextAlign.Center -> left + total / 2f
            else -> left
        }
    scale(breathe, breathe, pivot = Offset(pivotX, cy)) {
        val r = model.dotPx / 2f
        for (k in 0 until 3) {
            val fill = (p * 3f - k).coerceIn(0f, 1f)
            val cx = left + r + k * (model.dotPx + model.dotGapPx)
            drawCircle(model.look.ink.copy(alpha = 0.25f), radius = r, center = Offset(cx, cy))
            if (fill > 0f) drawCircle(model.look.ink, radius = r * fill, center = Offset(cx, cy))
        }
    }
}

/** How long after a first show or a reveal the rows take their depth at once. */
private const val REVEAL_SNAP_NS = 400_000_000L

/** Keeps a [LyricsBodyModel] per lyrics + look, with the device's blur ability. */
@Composable
internal fun rememberBodyModel(lyrics: SongLyrics, look: LyricsLook, ticker: LyricsTicker, canBlur: Boolean): LyricsBodyModel {
    val measurer = rememberTextMeasurer(cacheSize = 48)
    val density = LocalDensity.current
    return remember(lyrics.songId, lyrics.text, look, density, canBlur) {
        LyricsBodyModel(lyrics, look, ticker, measurer, density, canBlur).also { it.appearStart = System.nanoTime() }
    }
}
