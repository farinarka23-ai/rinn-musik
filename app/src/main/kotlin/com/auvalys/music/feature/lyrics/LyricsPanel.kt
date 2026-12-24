package com.auvalys.music.feature.lyrics

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalDensity
import com.auvalys.music.ui.theme.Au
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
import com.auvalys.music.R
import com.auvalys.music.feature.lyrics.romanize.Romanizer
import com.auvalys.music.feature.lyrics.share.LyricsShareDialog
import com.auvalys.music.graph
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.engine.lyrics.SourceId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.coroutines.resume
import kotlin.math.round

/**
 * The lyrics view in the full player (PlayerSlots.lyrics). Its fullscreen mode lives in the player (in place: the
 * transport and dock slide away, LyricsBridge.fullscreen); its menu opens from the player's title row. The player keeps
 * it composed and hidden while the cover shows (LyricsBridge.shown), so opening the lyrics builds nothing.
 */
@Composable
fun LyricsPanel(player: PlayerConnection, modifier: Modifier) {
    LyricsScreen(player, modifier, fullscreen = com.auvalys.music.ui.player.LyricsBridge.fullscreen, onToggleFullscreen = {
        com.auvalys.music.ui.player.LyricsBridge.fullscreen = !com.auvalys.music.ui.player.LyricsBridge.fullscreen
    })
}

/** The playing cover, blown up, blurred and darkened (kept for other lyrics screens). */
@Composable
internal fun CoverBackdrop(item: MediaItem?) {
    val canBlur = Build.VERSION.SDK_INT >= 31
    AsyncImage(
        model = item?.mediaMetadata?.artworkUri,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier =
            Modifier.fillMaxSize()
                .graphicsLayer {
                    scaleX = 1.35f
                    scaleY = 1.35f
                    alpha = if (canBlur) 0.9f else 0.4f
                }
                .then(if (canBlur) Modifier.blur(64.dp) else Modifier),
    )
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x99000000), Color(0xB3000000), Color(0xD9000000)))))
}

/** What is on screen: the state for a song (kept while the next song's lyrics load). */
private class Shown(val songId: String, val state: LyricsState)

/**
 * What chord mode (feature/chord) adds to this view; it sets [hook] at app start. While [on], synced lyrics get the
 * chord names above their words ([Marks], with [markSpace] of room above each line), unsynced or missing lyrics give way
 * to the chord [Panel], and the [Bar] at the top shows the key and the controls. The lock screen does not use it.
 */
internal interface LyricsChords {
    @Composable
    fun on(): Boolean

    val markSpace: Float

    /** Follows the chords of [model]'s song and hands its labels to the model. [offsetMs]: the lyrics timing offset. */
    @Composable
    fun Marks(model: LyricsBodyModel, offsetMs: Long)

    @Composable
    fun Bar(player: PlayerConnection, item: MediaItem, ink: Color, modifier: Modifier)

    @Composable
    fun Panel(item: MediaItem, ticker: LyricsTicker, ink: Color, modifier: Modifier)

    companion object {
        @Volatile var hook: LyricsChords? = null
    }
}

@Composable
internal fun LyricsScreen(
    player: PlayerConnection,
    modifier: Modifier,
    @Suppress("UNUSED_PARAMETER") fullscreen: Boolean,
    @Suppress("UNUSED_PARAMETER") onToggleFullscreen: () -> Unit,
    ink: Color = Au.colors.text,
) {
    val context = LocalContext.current
    val graph = context.graph
    val repo = remember { LyricsRepository.get(graph) }
    val item = player.current
    if (item == null) {
        Box(modifier)
        return
    }
    // kept composed in the player: on screen only while LyricsBridge.shown (it ticks, keeps the screen on, looks up,
    // shows the loading bars and fades between lyrics only then)
    val bridge = com.auvalys.music.ui.player.LyricsBridge
    val onScreen = bridge.shown
    val sheet = com.auvalys.music.core.feature.LocalPlayerSheet.current
    val view = LocalView.current
    DisposableEffect(view, onScreen) {
        if (onScreen) view.keepScreenOn = true
        onDispose { if (onScreen) view.keepScreenOn = false }
    }

    // the stored lyrics are followed all the time (they are there when the view opens); a song without them is looked
    // up only while the view is on screen in the open player (one lookup per song: the small line may run it already)
    val state by remember(item.mediaId) { repo.state(item, lookUp = false) }.collectAsState(initial = LyricsState.Loading)
    if (onScreen && sheet?.hidden?.value != true) LaunchedEffect(item.mediaId) { repo.keepLookingUp(item) }
    var shown by remember { mutableStateOf<Shown?>(null) }
    // while a new song's lyrics load, the old ones stay (frozen) on screen; a hidden view lets them go at once
    val keepOld = onScreen && state == LyricsState.Loading && shown?.state is LyricsState.Ready && shown?.songId != item.mediaId
    if (!keepOld && (shown?.songId != item.mediaId || shown?.state != state)) shown = Shown(item.mediaId, state)
    val current = shown ?: Shown(item.mediaId, state)
    val frozen = current.songId != item.mediaId
    val ready = (current.state as? LyricsState.Ready)?.lyrics

    // the timing bar edits the offset locally first; database echoes within 1.5 s are ignored
    var timingOpen by remember(item.mediaId) { mutableStateOf(false) }
    var localOffset by remember(item.mediaId) { mutableStateOf<Long?>(null) }
    var localOffsetAt by remember(item.mediaId) { mutableLongStateOf(0L) }
    val dbOffset = ready?.offsetMs ?: 0L
    val offset = localOffset?.takeIf { timingOpen || it == dbOffset || System.currentTimeMillis() - localOffsetAt < 1_500 } ?: dbOffset

    val chords = LyricsChords.hook
    val chordOn = chords != null && chords.on()
    val look = rememberLyricsLook(ink).let { if (chordOn) it.copy(markSpace = chords!!.markSpace, chordRows = true) else it }
    val canBlur = rememberLyricsBlur()
    val modelHolder = remember { arrayOfNulls<LyricsBodyModel>(1) }
    val ticker =
        rememberLyricsTicker(
            player,
            offset,
            frozen = { frozen },
            busy = { modelHolder[0]?.busy(System.nanoTime()) == true },
            paused = { !com.auvalys.music.ui.player.LyricsBridge.shown },
        )

    var menuOpen by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var editOpen by remember { mutableStateOf(false) }
    var shareLines by remember { mutableStateOf<List<String>?>(null) }
    var selection by remember(item.mediaId) { mutableStateOf<List<Int>>(emptyList()) }
    val scope = rememberCoroutineScope()
    // leaving the screen ends a selection and the timing bar, as closing the view did
    LaunchedEffect(onScreen) {
        if (!onScreen) {
            selection = emptyList()
            timingOpen = false
        }
    }

    // the title row's menu button
    val menuAvailable = ready != null && !frozen
    SideEffect { bridge.menuAvailable = menuAvailable }
    DisposableEffect(Unit) { onDispose { bridge.menuAvailable = false } }
    val requests = bridge.menuRequests
    val seenRequests = remember { intArrayOf(requests) }
    LaunchedEffect(requests) {
        if (requests != seenRequests[0]) {
            seenRequests[0] = requests
            if (menuAvailable) menuOpen = true
        }
    }

    // prefetch the next song's lyrics 400 ms after these loaded (while the view is on screen)
    LaunchedEffect(ready?.songId, onScreen) {
        if (ready == null || !onScreen || !com.auvalys.music.feature.performance.PerfMode.current.prepareScreens) return@LaunchedEffect
        delay(400)
        val next = player.queue.getOrNull(player.index + 1)
        if (next != null && next.mediaId != item.mediaId) repo.prefetch(next)
    }

    Box(modifier) {
        // a new lyrics text fades in over 220 ms; the same lyrics made again (translation, romanization) do not
        val crossKey = current.songId + "#" + current.state.kind() + "#" + ((current.state as? LyricsState.Ready)?.lyrics?.text?.hashCode() ?: 0)
        val states = remember { LinkedHashMap<String, LyricsState>() }
        states[crossKey] = current.state
        while (states.size > 3) states.remove(states.keys.first())
        // the lines of new lyrics are built while the view is on screen, or while it is hidden at a quiet moment of
        // the open player (so the next opening finds them ready); never in the middle of a motion
        val builtKey = remember { arrayOfNulls<String>(1) }
        var quietKey by remember { mutableStateOf<String?>(null) }
        if (onScreen) builtKey[0] = crossKey
        val build = onScreen || builtKey[0] == crossKey || quietKey == crossKey
        if (!build && current.state is LyricsState.Ready && sheet != null) {
            LaunchedEffect(crossKey) {
                snapshotFlow { sheet.atRest.value && !sheet.hidden.value }.first { it }
                delay(1_200)
                awaitQuietMoment()
                quietKey = crossKey
            }
        }
        Crossfade(targetState = crossKey, animationSpec = if (onScreen) tween(220) else snap(), label = "lyrics") { key ->
            when (val st = states[key] ?: LyricsState.Loading) {
                LyricsState.Loading -> if (onScreen) LoadingBars(look)
                // chord mode: no lyrics, the chord panel
                LyricsState.NotFound, LyricsState.Offline -> if (chordOn) chords!!.Panel(item, ticker, ink, Modifier.fillMaxSize()) else if (st == LyricsState.Offline) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.lyrics_offline), style = Au.type.small, color = ink.copy(alpha = 0.7f), textAlign = TextAlign.Center)
                    }
                } else {
                    NotFound(ink, onSource = { pickerOpen = true }) {
                        scope.launch {
                            val msg = repo.manualLookup(item, LyricsRepository.Mode.REFETCH)
                            if (msg != LookupMessage.DONE) toast(context, msg)
                        }
                    }
                }
                is LyricsState.Ready -> {
                    if (!build && key == crossKey) return@Crossfade
                    val lyrics = st.lyrics
                    // chord mode: unsynced lyrics give way to the chord panel
                    if (chordOn && !lyrics.doc.synced) {
                        chords!!.Panel(item, ticker, ink, Modifier.fillMaxSize())
                        return@Crossfade
                    }
                    val model = rememberBodyModel(lyrics, look, ticker, canBlur)
                    modelHolder[0] = model
                    RomanizationEffect(model, lyrics)
                    // the stored translation when it fits the chosen language and mode; while one runs, its lines as they arrive
                    val status = TranslationStatus.current
                    LaunchedEffect(model, lyrics.translation, status) {
                        val target = com.auvalys.music.feature.lyrics.translate.LyricsTranslation.target(graph)
                        val fits = lyrics.translationLang == target.language && lyrics.translationMode == target.mode
                        model.translation =
                            when {
                                status != null && status.songId == lyrics.songId && status.lines != null -> status.lines
                                lyrics.translation != null && fits -> lyrics.translation
                                else -> null
                            }
                    }
                    LaunchedEffect(model, selection) { if (selection.isEmpty()) model.selection = emptyList() }
                    val actions =
                        remember(model) {
                            object : LyricsActions {
                                override fun seekToLine(lineStartMs: Long) {
                                    val target = lineStartMs - ticker.offsetUsed
                                    val dur = player.durationMs
                                    if (dur > 0 && target > dur + 30_000) return
                                    player.seekTo(target.coerceAtLeast(0))
                                }

                                override fun alignToLine(lineStartMs: Long): Boolean {
                                    if (!ticker.aligning) return false
                                    // the tapped line becomes current, with a 100 ms lead, rounded to 10 ms
                                    val position = ticker.time - ticker.offsetUsed
                                    val v = (round((lineStartMs - position + 100) / 10.0) * 10).toLong().coerceIn(-15_000, 15_000)
                                    ticker.onAlign?.invoke(v)
                                    return true
                                }

                                override fun selectionChanged(selected: List<Int>) {
                                    selection = selected
                                }

                                override fun selectionLimit() {
                                    Toast.makeText(context, R.string.lyrics_select_limit, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    if (chordOn) chords!!.Marks(model, offset) else if (model.marks != null) SideEffect { model.marks = null }
                    Box(Modifier.fillMaxSize()) {
                        LyricsBody(model, actions, Modifier.fillMaxSize())
                        // "Lirik dari ..." scrolls with the lines, 32 dp above the first row
                        if (selection.isEmpty()) SourceChip(model, lyrics, ink) { pickerOpen = true }
                    }
                    val resync = model.browsing && model.selection.isEmpty() && model.synced && !timingOpen
                    BottomOverlay(resync, Modifier.align(Alignment.BottomCenter)) {
                        FilledTonalButton(
                            onClick = {
                                model.browsing = false
                                model.advance(ticker.time, seek = true)
                                model.glide.glideTo(model.targetScroll(), ticker.nowNanos)
                                ticker.frame = ticker.nowNanos
                            },
                        ) {
                            Icon(Icons.Rounded.Sync, null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.core_resync), style = Au.type.button)
                        }
                    }
                }
            }
        }
        // the translation status card, 56 dp from the top
        TranslationCard(ready, Modifier.align(Alignment.TopCenter).padding(top = 56.dp))
        // chord mode: key, progress and the controls at the top
        if (chordOn && onScreen) chords!!.Bar(player, item, ink, Modifier.align(Alignment.TopCenter))
        // selection: cancel and share
        BottomOverlay(selection.isNotEmpty() && !timingOpen, Modifier.align(Alignment.BottomCenter)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { selection = emptyList() }) { Icon(Icons.Rounded.Close, stringResource(R.string.lyrics_cancel), modifier = Modifier.size(20.dp)) }
                FilledTonalButton(
                    onClick = {
                        val l = ready ?: return@FilledTonalButton
                        shareLines = selection.mapNotNull { l.doc.lines.getOrNull(it)?.text }
                        selection = emptyList()
                    },
                    enabled = selection.isNotEmpty(),
                ) {
                    Icon(Icons.Rounded.Share, null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.lyrics_share), style = Au.type.button)
                }
            }
        }
        // the timing bar overlays the bottom of the lyric area, 4 dp from the bottom
        AnimatedVisibility(timingOpen && ready != null, enter = fadeIn(tween(160)), exit = fadeOut(tween(160)), modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)) {
            TimingBar(
                offsetMs = offset,
                ink = ink,
                onChange = { v ->
                    localOffset = v
                    localOffsetAt = System.currentTimeMillis()
                    ready?.let { l -> scope.launch { repo.setOffset(l.songId, v) } }
                },
                onDone = { timingOpen = false },
            )
        }
    }

    // the line taps of the timing bar
    ticker.offsetUsed = offset
    ticker.aligning = timingOpen
    ticker.onAlign = { v ->
        localOffset = v
        localOffsetAt = System.currentTimeMillis()
        ready?.let { l -> scope.launch { repo.setOffset(l.songId, v) } }
    }

    // a back press leaves the selection first
    if (selection.isNotEmpty()) BackHandler { selection = emptyList() }

    if (menuOpen && ready != null) {
        LyricsMenu(
            item = item,
            lyrics = ready,
            offsetMs = offset,
            onDismiss = { menuOpen = false },
            onEdit = { editOpen = true },
            onSearch = { searchOpen = true },
            onSource = { pickerOpen = true },
            onTiming = {
                if (ready.synced) timingOpen = true else Toast.makeText(context, R.string.lyrics_timing_needs_sync, Toast.LENGTH_SHORT).show()
            },
        )
    }
    if (pickerOpen) SourcePicker(item, ready, onDismiss = { pickerOpen = false })
    if (searchOpen) SearchLyricsDialog(item, onDismiss = { searchOpen = false })
    if (editOpen && ready != null) EditLyricsDialog(ready, onDismiss = { editOpen = false })
    shareLines?.let { lines -> LyricsShareDialog(item, lines) { shareLines = null } }
}

/**
 * A quiet moment of the open player for building the hidden lyrics: no finger down and no touch for 800 ms, then the
 * first moment the main thread has nothing queued.
 */
private suspend fun awaitQuietMoment() {
    val touch = com.auvalys.music.ui.player.LastTouch
    while (true) {
        val quiet = android.os.SystemClock.uptimeMillis() - touch.at
        if (!touch.down && quiet >= 800) break
        delay((800 - quiet).coerceIn(100, 800))
    }
    kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        val queue = android.os.Looper.myQueue()
        val idle =
            android.os.MessageQueue.IdleHandler {
                if (cont.isActive) cont.resume(Unit)
                false
            }
        queue.addIdleHandler(idle)
        cont.invokeOnCancellation { queue.removeIdleHandler(idle) }
    }
}

/** Battery saver and the animator scale followed while the view is open (blur only when all allow it). */
@Composable
private fun rememberLyricsBlur(): Boolean {
    val context = LocalContext.current
    val powerSave = com.auvalys.music.ui.theme.rememberPowerSave()
    return remember(powerSave, com.auvalys.music.feature.performance.PerfMode.current.lyricBlur) { LyricsDevice.canBlur(context) }
}

/** The bottom overlays (re-sync, selection): 16 dp above the area bottom, sliding up and fading in. */
@Composable
private fun BottomOverlay(visible: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(visible, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(), modifier = modifier.padding(bottom = 16.dp)) {
        content()
    }
}

/** "Lirik dari {source}" with an expand glyph (7D.3): no background, 60 % ink, aligned like the text, 32 dp above row 0. */
@Composable
private fun SourceChip(model: LyricsBodyModel, lyrics: SongLyrics, ink: Color, onClick: () -> Unit) {
    val name = sourceName(lyrics.source) ?: return
    val density = LocalDensity.current
    val chipLift = with(density) { 32.dp.toPx() }
    Box(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val scroll = model.glide.valueAt(model.ticker.frame)
                translationY = (model.tops.firstOrNull() ?: 0) - chipLift - scroll
            }
            .padding(horizontal = 14.dp),
        contentAlignment =
            when (model.look.position) {
                TextPosition.LEFT -> Alignment.CenterStart
                TextPosition.CENTER -> Alignment.Center
                TextPosition.RIGHT -> Alignment.CenterEnd
            },
    ) {
        TextChip(stringResource(R.string.lyrics_from, name), ink, icon = true, onClick = onClick)
    }
}

/** The chip style of the view: labelMedium in ink 60 % (+ an expand glyph), 10 x 6 dp, a pill, no background. */
@Composable
private fun TextChip(text: String, ink: Color, icon: Boolean, busy: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = Au.type.chip, color = ink.copy(alpha = 0.6f), maxLines = 1)
        if (icon) Icon(Icons.Rounded.ExpandMore, null, tint = ink.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
        if (busy) {
            Spacer(Modifier.width(6.dp))
            CircularProgressIndicator(color = ink.copy(alpha = 0.6f), strokeWidth = 2.dp, modifier = Modifier.size(12.dp))
        }
    }
}

/** The translation status (7D.3): a 12 dp card, primary container while it runs, error / tertiary container after. */
@Composable
private fun TranslationCard(lyrics: SongLyrics?, modifier: Modifier) {
    val status = TranslationStatus.current
    val shown = lyrics != null && status != null && status.songId == lyrics.songId
    AnimatedVisibility(shown, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        val s = status ?: return@AnimatedVisibility
        val scheme = androidx.compose.material3.MaterialTheme.colorScheme
        val (bg, fg) =
            when (s.kind) {
                TranslationStatus.Kind.RUNNING -> scheme.primaryContainer to scheme.onPrimaryContainer
                TranslationStatus.Kind.FAILED -> scheme.errorContainer to scheme.onErrorContainer
                TranslationStatus.Kind.DONE -> scheme.tertiaryContainer to scheme.onTertiaryContainer
            }
        Row(
            Modifier.clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (s.kind) {
                TranslationStatus.Kind.RUNNING -> CircularProgressIndicator(color = fg, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                TranslationStatus.Kind.FAILED -> Icon(Icons.Rounded.Error, null, tint = fg, modifier = Modifier.size(16.dp))
                TranslationStatus.Kind.DONE -> Icon(Icons.Rounded.Check, null, tint = fg, modifier = Modifier.size(16.dp))
            }
            Text(
                stringResource(
                    when (s.kind) {
                        TranslationStatus.Kind.RUNNING -> R.string.lyrics_translating
                        TranslationStatus.Kind.DONE -> R.string.lyrics_translated
                        TranslationStatus.Kind.FAILED -> R.string.lyrics_translate_failed
                    },
                ),
                style = Au.type.chip,
                color = fg,
            )
        }
        if (s.kind != TranslationStatus.Kind.RUNNING) {
            LaunchedEffect(s) {
                delay(3_000)
                if (TranslationStatus.current === s) TranslationStatus.current = null
            }
        }
    }
}

private fun LyricsState.kind(): Int =
    when (this) {
        LyricsState.Loading -> 0
        LyricsState.NotFound -> 1
        LyricsState.Offline -> 2
        is LyricsState.Ready -> 3
    }

internal fun toast(context: android.content.Context, msg: LookupMessage) {
    val res =
        when (msg) {
            LookupMessage.DONE -> R.string.lyrics_updated
            LookupMessage.NOTHING_BETTER -> R.string.lyrics_nothing_better
            LookupMessage.NOT_FOUND -> R.string.lyrics_not_found
            LookupMessage.OFFLINE -> R.string.lyrics_offline
            LookupMessage.NO_OTHER_MATCH -> R.string.lyrics_no_other_match
        }
    Toast.makeText(context, res, Toast.LENGTH_SHORT).show()
}
/** Reads the lyrics settings into a [LyricsLook]. */
@Composable
internal fun rememberLyricsLook(ink: Color): LyricsLook {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val position by prefs.state(LyricsPrefs.Position)
    val agents by prefs.state(LyricsPrefs.AgentPositions)
    val blur by prefs.state(LyricsPrefs.BlurOthers)
    val dots by prefs.state(LyricsPrefs.IntervalDots)
    val tap by prefs.state(LyricsPrefs.TapToSeek)
    val auto by prefs.state(LyricsPrefs.AutoScroll)
    val size by prefs.state(LyricsPrefs.TextSize)
    val spacing by prefs.state(LyricsPrefs.LineSpacing)
    val romanMain by prefs.state(LyricsPrefs.RomanMain)
    val animations = com.auvalys.music.feature.performance.PerfMode.current.smoothMotion.let { smooth -> remember(smooth) { smooth && LyricsDevice.animationsOn(context) } }
    // the app font (the theme's headline family), whatever the weight shift
    val family = Au.type.title.fontFamily
    val selectionColor = Au.colors.surfaceHigher
    return remember(position, agents, blur, dots, tap, auto, size, spacing, romanMain, ink, animations, family, selectionColor) {
        LyricsLook(
            position = position,
            agentPositions = agents,
            blur = blur,
            intervalDots = dots,
            tapToSeek = tap,
            autoScroll = auto,
            sizeScale = (size / 24f).coerceIn(0.75f, 1.35f),
            spacingScale = (spacing / 1.2f).coerceIn(0.85f, 1.3f),
            ink = ink,
            animations = animations,
            romanAsMain = romanMain,
            fontFamily = family,
            selectionColor = selectionColor,
        )
    }
}

/** Fills the romanized lines when this song should be romanized. */
@Composable
private fun RomanizationEffect(model: LyricsBodyModel, lyrics: SongLyrics) {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val langs by prefs.state(LyricsPrefs.RomanLanguages)
    val perLine by prefs.state(LyricsPrefs.RomanPerLine)
    LaunchedEffect(model, lyrics.romanize, langs, perLine) {
        model.romanized =
            if (!lyrics.romanize || langs.isEmpty()) {
                null
            } else {
                Romanizer.romanize(context, prefs, lyrics.doc.lines.map { it.text }).takeIf { list -> list.any { it != null } }
            }
    }
}

/** Display name of a stored source; null when unknown or hand-made (the chip is then hidden). */
@Composable
internal fun sourceName(source: String): String? {
    val id = SourceId.ofKey(source) ?: return null
    return sourceLabel(id)
}

@Composable
internal fun sourceLabel(id: SourceId): String = if (id == SourceId.YT_SUBTITLES) stringResource(R.string.lyrics_src_yt_subtitles) else id.displayName

/**
 * Loading (7D.3): ten placeholder bars from 100 dp below the top, 16 dp tall in 24 x 4 dp padding, 25-75 % wide, aligned
 * like the text, shimmering. Kaca: 8 dp corners, white (dark) / black (light) tinted 22 / 35 % towards the primary at
 * 55 / 26 %, the block fading downwards; Datar: square, surfaceContainerHigh.
 */
@Composable
private fun LoadingBars(look: LyricsLook) {
    val c = Au.colors
    val glass = Au.look.glass
    val widths = remember { FloatArray(10) { 0.25f + 0.5f * kotlin.random.Random.nextFloat() } }
    val t = rememberInfiniteTransition(label = "shimmer")
    val phase = t.animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "phase")
    val base =
        if (!glass) c.surfaceHigh
        else if (c.dark) androidx.compose.ui.graphics.lerp(Color.White, c.accent, 0.22f).copy(alpha = 0.55f)
        else androidx.compose.ui.graphics.lerp(Color.Black, c.accent, 0.35f).copy(alpha = 0.26f)
    Box(
        Modifier.fillMaxSize().padding(top = 100.dp)
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .drawBehind {
                val pad = 24.dp.toPx()
                val rowH = 16.dp.toPx() + 8.dp.toPx()
                val barH = 16.dp.toPx()
                val usable = size.width - 2 * pad
                val glow = 0.6f + 0.4f * kotlin.math.abs(kotlin.math.sin(phase.value * Math.PI.toFloat()))
                for (i in widths.indices) {
                    val top = i * (rowH + 8.dp.toPx()) + 4.dp.toPx()
                    if (top > size.height) break
                    val w = usable * widths[i]
                    val left =
                        when (look.position) {
                            TextPosition.LEFT -> pad
                            TextPosition.CENTER -> pad + (usable - w) / 2f
                            TextPosition.RIGHT -> pad + usable - w
                        }
                    drawRoundRect(base.copy(alpha = base.alpha * glow), topLeft = Offset(left, top), size = Size(w, barH), cornerRadius = CornerRadius(if (glass) 8.dp.toPx() else 0f))
                }
                if (glass) drawRect(Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
            },
    )
}

/** No lyrics (7D.3): "Lirik tidak ditemukan" 20 sp Medium at 60 %, then "Pilih sumber" and "Coba lagi" text chips. */
@Composable
private fun NotFound(ink: Color, onSource: () -> Unit, onRetry: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.lyrics_not_found), style = Au.type.small.copy(fontSize = 20.sp, lineHeight = 26.sp), color = ink.copy(alpha = 0.6f), textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextChip(stringResource(R.string.lyrics_choose_source), ink, icon = true, onClick = onSource)
            TextChip(stringResource(R.string.lyrics_try_again), ink, icon = false, busy = busy) {
                if (!busy) {
                    busy = true
                    onRetry()
                }
            }
        }
    }
    if (busy) {
        LaunchedEffect(Unit) {
            delay(10_000)
            busy = false
        }
    }
}

@Composable
internal fun Pill(text: String, ink: Color, filled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        text,
        style = Au.type.button,
        color = if (filled) Au.colors.background else ink,
        modifier =
            modifier.clip(RoundedCornerShape(50))
                .background(if (filled) ink else ink.copy(alpha = 0.08f))
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 9.dp),
    )
}