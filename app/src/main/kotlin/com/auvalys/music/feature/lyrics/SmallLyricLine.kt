package com.auvalys.music.feature.lyrics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.graph
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.engine.lyrics.LyricsTimeline
import androidx.compose.foundation.layout.Spacer

/**
 * The small lyric line under the title in the full player (16.11): shown 120 ms early, the sung part sweeps (word by
 * word with word timing), lines cross-fade in 160 ms, the block opens in 220 ms and closes in 160 ms. Background
 * vocals and blank lines are left out. A song without lyrics is looked up (with the retry schedule). It stays composed
 * while the big lyrics are open (the player hides it), so it is there at once when they close.
 */
@Composable
fun SmallLyricLine(player: PlayerConnection, onOpen: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val graph = context.graph
    val on by graph.prefs.state(LyricsPrefs.SmallLine)
    val item = player.current
    if (!on || item == null) return
    val repo = remember { LyricsRepository.get(graph) }
    // inside the hidden full player (the sheet rests collapsed) nothing is looked up and the line does not tick
    val hidden = com.auvalys.music.core.feature.LocalPlayerSheet.current?.hidden?.value == true
    val state by remember(item.mediaId, hidden) { repo.state(item, lookUp = !hidden) }.collectAsState(initial = LyricsState.Loading)
    val lyrics = (state as? LyricsState.Ready)?.lyrics?.takeIf { it.synced && it.timeline.mainLines.isNotEmpty() && it.songId == item.mediaId }
    // the player closes the 20 dp gap above the seek bar while the line shows
    val shown = lyrics != null
    androidx.compose.runtime.SideEffect { com.auvalys.music.ui.player.LyricsBridge.smallLineShown = shown }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { com.auvalys.music.ui.player.LyricsBridge.smallLineShown = false } }
    AnimatedVisibility(
        visible = lyrics != null,
        enter = fadeIn(tween(220)) + expandVertically(tween(220)),
        exit = fadeOut(tween(160)) + shrinkVertically(tween(160)),
        modifier = modifier,
    ) {
        val l = lyrics ?: return@AnimatedVisibility
        // under the open lyrics view (or in the hidden player) it keeps its place but does not tick
        val covered = com.auvalys.music.ui.player.LyricsBridge.covered
        if (hidden || covered) Spacer(Modifier.fillMaxWidth().padding(top = 14.dp).height(22.dp)) else SmallLine(player, l, onOpen)
    }
}

@Composable
private fun SmallLine(player: PlayerConnection, lyrics: SongLyrics, onOpen: () -> Unit) {
    val ticker = rememberLyricsTicker(player, lyrics.offsetMs)
    val timeline = lyrics.timeline
    // the shown line; a short pause between lines keeps the last one
    val line by remember(timeline) {
        derivedStateOf {
            val t = ticker.time
            val i = timeline.singleLineAt(t, 120)
            if (i >= 0) return@derivedStateOf i
            val last = timeline.latestStarted(t)
            if (last >= 0 && t - timeline.singleLineEnd(last) < 3_000) last else -1
        }
    }
    val measurer = rememberTextMeasurer(cacheSize = 8)
    val density = LocalDensity.current
    val painter = remember(density) { with(density) { SweepPainter(10.dp.toPx()) } }
    // 15 sp SemiBold (line 18.75 sp) in the player's ink: the unsung part at 50 %, the sung part full
    val ink = com.auvalys.music.ui.theme.Au.colors.text
    val family = com.auvalys.music.ui.theme.Au.type.title.fontFamily
    val style = remember(family) { TextStyle(fontFamily = family, fontSize = 15.sp, lineHeight = 18.75.sp, fontWeight = FontWeight.SemiBold) }
    Box(
        Modifier.fillMaxWidth().padding(top = 14.dp).height(22.dp).clipToBounds()
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onOpen),
    ) {
        Crossfade(targetState = line, animationSpec = tween(160), label = "line") { i ->
            if (i < 0) return@Crossfade
            val text = timeline.lines[i].text
            val layout = remember(text, style) { measurer.measure(text, style, softWrap = false, maxLines = 1, constraints = Constraints()) }
            Box(
                Modifier.fillMaxWidth().height(22.dp).drawBehind {
                    val over = (layout.size.width - size.width).coerceAtLeast(0f)
                    val t = ticker.time
                    val filled = timeline.filledChars(i, t)
                    val p = if (text.isEmpty()) 0f else filled / text.length
                    // a line wider than the space slides left while it is sung
                    val slide = if (over > 0f) over * ((p - 0.25f) / 0.6f).coerceIn(0f, 1f) else 0f
                    translate(left = -slide) {
                        with(painter) { drawSwept(layout, filled, ink, ink.copy(alpha = 0.5f)) }
                    }
                },
            )
        }
    }
}

/** True when [timeline] has something for a one-line view. */
internal fun LyricsTimeline.hasLines(): Boolean = mainLines.isNotEmpty()
