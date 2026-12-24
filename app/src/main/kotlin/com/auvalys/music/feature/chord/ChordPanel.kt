package com.auvalys.music.feature.chord

import androidx.compose.foundation.Canvas
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import com.auvalys.music.ui.theme.controlGlass
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import com.auvalys.engine.chord.ChordSegment
import com.auvalys.music.R
import com.auvalys.music.feature.lyrics.LyricsTicker
import com.auvalys.music.ui.theme.Au

/**
 * The chord panel, shown instead of unsynced or missing lyrics: the chord now, big, with its diagram (and the
 * sounding chord when a capo is set); the next chord smaller with a bar that runs out until it comes; a strip of
 * the coming chords moving with the song. A long press on the chord now or on a chord of the strip changes it.
 * Only the bar and the strip redraw on every frame; the rest changes when the chord does.
 */
@Composable
internal fun ChordPanel(item: MediaItem, ticker: LyricsTicker, ink: Color, modifier: Modifier) {
    val context = LocalContext.current
    val song = remember(item.mediaId) { ChordEngine.song(context, item.mediaId) }
    val analysis by song.analysis.collectAsState()
    val user by song.user.collectAsState()
    val status by song.status.collectAsState()
    val color = chordColor(ink)
    val a = analysis
    if (a == null) {
        Box(modifier.padding(24.dp), contentAlignment = Alignment.Center) {
            val text =
                when (val s = status) {
                    is ChordStatus.Working -> stringResource(R.string.chord_analysing, (s.progress * 100).toInt())
                    is ChordStatus.Waiting -> stringResource(if (s.saver) R.string.chord_saver else R.string.chord_waiting)
                    ChordStatus.NoCache -> stringResource(R.string.chord_no_cache)
                    ChordStatus.Failed -> stringResource(R.string.chord_unavailable)
                    else -> stringResource(R.string.chord_analysing, 0)
                }
            Text(text, style = Au.type.small.copy(fontSize = 18.sp, lineHeight = 24.sp), color = ink.copy(alpha = 0.7f), textAlign = TextAlign.Center)
        }
        return
    }
    val view = remember(a, user) { ChordView(a, user) }
    val now by remember(view, ticker) { derivedStateOf { view.indexAt(ticker.time - ticker.offsetUsed) } }
    val next by remember(view, ticker) { derivedStateOf { view.nextChord(now, ticker.time - ticker.offsetUsed) } }
    var editing by remember(item.mediaId) { mutableStateOf<ChordSegment?>(null) }
    val cur = view.segments.getOrNull(now)?.takeIf { it.chord != null }
    val nxt = view.segments.getOrNull(next)

    Column(
        modifier.windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 24.dp).padding(top = 52.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val glass = Au.look.glass
        val palette = Au.colors
        val motion = chordMotion(ink)
        // the chord now, on a glass card; a new chord springs in (scale from 0.86 with a soft overshoot) as the old fades
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(bottom = 10.dp)
                .controlGlass(RoundedCornerShape(30.dp), palette, glass)
                .pointerInput(cur) { detectTapGestures(onLongPress = { cur?.let { editing = it } }) },
            contentAlignment = Alignment.Center,
        ) {
            // the room decides the layout: name over a diagram when the card is tall, side by side when it is short
            // (a phone with a small lyrics area), the diagram as large as fits
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().padding(14.dp), contentAlignment = Alignment.Center) {
                val tall = maxHeight >= 250.dp
                val diagramH = (if (tall) maxHeight - 96.dp else maxHeight).coerceIn(64.dp, 196.dp)
                AnimatedContent(
                    targetState = cur,
                    transitionSpec = {
                        if (motion) {
                            (fadeIn(tween(160)) + scaleIn(spring(dampingRatio = 0.55f, stiffness = 420f), initialScale = 0.86f)) togetherWith fadeOut(tween(120))
                        } else {
                            androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                        }
                    },
                    contentKey = { it?.startMs },
                    label = "chordNow",
                ) { seg ->
                    val name: @Composable () -> Unit = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(seg?.let { view.shapeName(it) } ?: "–", style = TextStyle(fontFamily = Au.type.title.fontFamily, fontSize = 56.sp, lineHeight = 62.sp, fontWeight = FontWeight.Bold), color = color)
                            val sounds = seg?.let { view.soundName(it) }
                            if (view.capo > 0 && sounds != null) {
                                Text(stringResource(R.string.chord_sounds, sounds), style = Au.type.small, color = ink.copy(alpha = 0.65f))
                            }
                        }
                    }
                    val shown = seg?.let { view.shown(it) }
                    val diagram: @Composable () -> Unit = {
                        if (shown != null) ChordDiagram(shown.shape, ink, color, Modifier.height(diagramH).width(diagramH * 0.86f))
                    }
                    if (tall) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            name()
                            Spacer(Modifier.height(10.dp))
                            diagram()
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                            name()
                            if (shown != null) Spacer(Modifier.width(24.dp))
                            diagram()
                        }
                    }
                }
            }
        }
        // the next chord with its countdown, on a smaller glass card
        Row(
            Modifier
                .fillMaxWidth()
                .controlGlass(RoundedCornerShape(22.dp), palette, glass)
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.chord_next), style = Au.type.caption, color = ink.copy(alpha = 0.6f))
                Text(
                    nxt?.let { view.shapeName(it) } ?: "\u2013",
                    style = TextStyle(fontFamily = Au.type.title.fontFamily, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold),
                    color = ink,
                    modifier = Modifier.pointerInput(nxt) { detectTapGestures(onLongPress = { nxt?.let { editing = it } }) },
                )
                Spacer(Modifier.height(8.dp))
                Countdown(view, ticker, now, next, ink, color, Modifier.fillMaxWidth().height(6.dp))
            }
            Spacer(Modifier.width(16.dp))
            val nshown = nxt?.let { view.shown(it) }
            if (nshown != null) ChordDiagram(nshown.shape, ink.copy(alpha = 0.8f), color.copy(alpha = 0.85f), Modifier.size(58.dp, 68.dp))
        }
        Spacer(Modifier.height(10.dp))
        Strip(view, ticker, ink, color, Modifier.fillMaxWidth().height(48.dp)) { editing = it }
    }
    editing?.let { seg -> ChordPicker(song, view, seg) { editing = null } }
}

/** The bar that runs out until the next chord. */
@Composable
private fun Countdown(view: ChordView, ticker: LyricsTicker, now: Int, next: Int, ink: Color, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val t = ticker.time - ticker.offsetUsed
        val from = view.segments.getOrNull(now)?.startMs ?: view.segments.getOrNull(next - 1)?.startMs ?: 0L
        val to = view.segments.getOrNull(next)?.startMs ?: return@Canvas
        val left = (1f - (t - from).toFloat() / (to - from).coerceAtLeast(1)).coerceIn(0f, 1f)
        val r = CornerRadius(size.height / 2, size.height / 2)
        drawRoundRect(ink.copy(alpha = 0.12f), cornerRadius = r)
        val w = size.width * left
        if (w > 0f) {
            drawRoundRect(Brush.horizontalGradient(listOf(color.copy(alpha = 0.55f), color), startX = 0f, endX = w), size = Size(w, size.height), cornerRadius = r)
        }
    }
}

/** The coming chords as blocks as long as they last, 12 s wide, the playhead one second in. */
@Composable
private fun Strip(view: ChordView, ticker: LyricsTicker, ink: Color, color: Color, modifier: Modifier, onLongPress: (ChordSegment) -> Unit) {
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val style = TextStyle(fontFamily = Au.type.title.fontFamily, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    val labels = remember(view) { HashMap<String, TextLayoutResult>() }
    val window = 12_000f
    val past = 1_000L
    Canvas(
        modifier.pointerInput(view) {
            detectTapGestures(onLongPress = { pos ->
                val t = ticker.time - ticker.offsetUsed - past
                val ms = t + (pos.x / size.width * window).toLong()
                val i = view.indexAt(ms)
                view.segments.getOrNull(i)?.takeIf { it.chord != null }?.let(onLongPress)
            })
        },
    ) {
        val t = ticker.time - ticker.offsetUsed
        val from = t - past
        val to = from + window.toLong()
        val gap = 3.dp.toPx()
        val radius = CornerRadius(size.height / 2, size.height / 2)
        val w = size.width
        for ((k, seg) in view.segments.withIndex()) {
            if (seg.endMs <= from) continue
            if (seg.startMs >= to) break
            if (seg.chord == null) continue
            val x0 = ((seg.startMs - from) / window * w).coerceAtLeast(0f)
            val x1 = ((seg.endMs - from) / window * w).coerceAtMost(w)
            if (x1 - x0 <= gap) continue
            val playing = t >= seg.startMs && t < seg.endMs
            val box = Size(x1 - x0 - gap, size.height)
            if (playing) {
                drawRoundRect(Brush.verticalGradient(listOf(color.copy(alpha = 0.34f), color.copy(alpha = 0.16f))), topLeft = Offset(x0, 0f), size = box, cornerRadius = radius)
                drawRoundRect(color.copy(alpha = 0.6f), topLeft = Offset(x0, 0f), size = box, cornerRadius = radius, style = Stroke(1.dp.toPx()))
            } else {
                drawRoundRect(ink.copy(alpha = 0.08f), topLeft = Offset(x0, 0f), size = box, cornerRadius = radius)
            }
            val name = view.labelNames[k]
            val label = labels.getOrPut(name) { measurer.measure(name, style) }
            if (label.size.width + 20.dp.toPx() <= x1 - x0 - gap) {
                drawText(label, color = if (playing) color else ink.copy(alpha = 0.8f), topLeft = Offset(x0 + 12.dp.toPx(), (size.height - label.size.height) / 2))
            }
        }
        // the playhead
        val px = past / window * w
        drawLine(ink.copy(alpha = 0.7f), Offset(px, -2.dp.toPx()), Offset(px, size.height + 2.dp.toPx()), strokeWidth = 2.dp.toPx())
    }
}
