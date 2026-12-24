package com.auvalys.music.ui.player

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.ActionContext
import com.auvalys.music.core.feature.Features
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.findActivity
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.icons.DockIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.player.queue.QueueCapsule
import com.auvalys.music.ui.player.queue.QueueGrabber
import com.auvalys.music.ui.player.queue.QueueLook
import com.auvalys.music.ui.player.queue.QueueMotion
import com.auvalys.music.ui.player.queue.QueueRoundButton
import com.auvalys.music.ui.player.queue.QueueRows
import com.auvalys.music.ui.player.queue.queueControlFill
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuDialog
import com.auvalys.music.ui.theme.CoverColor
import com.auvalys.music.ui.theme.DialogButton
import com.auvalys.music.ui.theme.Hsl
import com.auvalys.music.ui.theme.IosPop
import com.auvalys.music.ui.theme.Palette
import com.auvalys.music.ui.theme.PopMotion
import com.auvalys.music.ui.theme.frameCapped
import com.auvalys.music.ui.theme.popupRim
import com.auvalys.music.ui.theme.pressScale
import com.auvalys.music.ui.theme.smoothstep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

/** A queue row's song: the media item and its index in the player's list. */
private data class QueueRow(val index: Int, val item: MediaItem) {
    val key: String get() = "$index:${item.mediaId}"
}

/** What the list shows, in order: the songs, with the "Berikutnya" label right after the playing one. */
private sealed interface QueueEntry {
    val key: String
}

private class SongEntry(val pos: Int, val row: QueueRow) : QueueEntry {
    override val key: String get() = row.key
}

private object NextLabel : QueueEntry {
    override val key: String = "label:next"
}

/** One message of the queue (7C.11): shown above the queue's bottom bar, one at a time, short. */
private class QueueMessage(val id: Long, val text: String, val action: String?, val onAction: (() -> Unit)?)

/** Shows a message inside the queue: text, an optional action label and what it does. */
private typealias QueueSay = (text: String, action: String?, onAction: (() -> Unit)?) -> Unit

private val LocalQueueSay = staticCompositionLocalOf<QueueSay> { { t, a, o -> if (a != null && o != null) Toasts.action(t, a, onAction = o) else Toasts.show(t) } }

/** The queue sheet's state, made by the player host: the action bar (in the player) opens it, the host draws it. */
internal val LocalQueueSheet = staticCompositionLocalOf<QueueSheetState?> { null }

/** The host's queue sheet state, or one of this composition's own (a player shown outside the host). */
@Composable
internal fun rememberQueueSheet(): QueueSheetState = LocalQueueSheet.current ?: remember { QueueSheetState() }

/**
 * The queue sheet (FEATURES 14.5): [progress] 0 = closed (the player's action bar shows), 1 = open, a little above 1
 * while it is pulled up past the top. Every move runs on the frame-capped clock; the numbers are in [QueueMotion].
 */
@Stable
internal class QueueSheetState {
    val progress = Animatable(0f)

    /** The sheet's height (its travel), px; set by the layer every layout. */
    var travelPx = 1f

    /** A release faster than this (px/s) goes the way of the fling; set by the layer. */
    var flingPx = 1500f

    /** How far the sheet can be pulled up past the top, px; set by the layer. */
    var rubberPx = 60f

    /** The finger is on the action bar's Antrean button: the sheet's content is built ahead of the tap. */
    var warm by mutableStateOf(false)

    /**
     * "Siapkan layar di latar" (the performance mode): the content was built ahead while the player rested open and is
     * kept between openings ([KeepQueueReady]); it is given back when the switch is turned off.
     */
    var kept by mutableStateOf(false)

    /** Tap on Antrean: a relaxed glide up (spring 0.9 / 170). */
    suspend fun open() = frameCapped { progress.animateTo(1f, spring(QueueMotion.OPEN_DAMPING, QueueMotion.OPEN_STIFFNESS)) }

    /** Close button, Back, a tap beside the sheet: a firmer glide down (spring 1.0 / 450). */
    suspend fun close() = frameCapped { progress.animateTo(0f, spring(QueueMotion.CLOSE_DAMPING, QueueMotion.CLOSE_STIFFNESS)) }

    /** The finger moved the sheet up by [dyUp] px (negative = down). */
    suspend fun dragBy(dyUp: Float) {
        progress.snapTo(QueueMotion.dragged(progress.value, dyUp, travelPx, rubberPx))
    }

    /** The finger let go at [velocityUp] px/s (positive = up): open or close, carrying the finger's speed. */
    suspend fun release(velocityUp: Float) {
        val v = QueueMotion.carriedVelocity(velocityUp, travelPx)
        val target = QueueMotion.releaseTarget(progress.value, velocityUp, flingPx)
        frameCapped {
            if (target >= 1f) {
                progress.animateTo(1f, spring(QueueMotion.SETTLE_DAMPING, QueueMotion.SETTLE_STIFFNESS), initialVelocity = v)
            } else {
                progress.animateTo(0f, spring(QueueMotion.CLOSE_DAMPING, QueueMotion.CLOSE_STIFFNESS), initialVelocity = v)
            }
        }
    }
}

/**
 * The action bar at the bottom of the player (7B.12 / 7C.2): four equal columns (three for a phone song): Lirik,
 * Antrean, Bagikan, Timer tidur, in its own 28 dp glyphs at ink 66 % (ink when active). An active item sits on a 14 dp
 * plate (ink 20 % -> 9 %, 0.5 dp border) that springs in from 0.68 while the glyph pops to 1.1x and its filled variant
 * fades in to 30 %. It stays where it is when the queue opens: the sheet rises from the bottom over it (it is never
 * drawn inside the sheet). Dragging it up opens the queue, following the finger.
 */
@Composable
internal fun QueueDock(
    state: QueueSheetState,
    player: PlayerConnection,
    graph: AppGraph,
    ink: PlayerInk,
    lyricsOpen: Boolean,
    hasLyrics: Boolean,
    onLyrics: () -> Unit,
    open: (Route) -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val item = player.current
    val actions = remember { Features.playerActions() }
    val sleep = actions.firstOrNull { it.id.contains("sleep") }
    val sleepLeft = rememberSleepLeft(player)
    val drag = rememberDraggableState { d -> scope.launch { state.dragBy(-d) } }
    var index = 0
    Row(
        Modifier
            .fillMaxWidth()
            .draggable(
                drag,
                Orientation.Vertical,
                onDragStarted = { state.warm = true },
                onDragStopped = { v ->
                    scope.launch {
                        try {
                            state.release(-v)
                        } finally {
                            state.warm = false
                        }
                    }
                },
            )
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .heightIn(max = 53.dp)
            .height(53.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasLyrics) {
            DockItem(index++, DockIcons.Lyrics, DockIcons.LyricsFill, stringResource(R.string.look_lyrics), ink, active = lyricsOpen, label = null) {
                haptic.performHapticFeedback(if (lyricsOpen) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                onLyrics()
            }
        }
        DockItem(
            index++,
            DockIcons.Queue,
            null,
            stringResource(R.string.queue),
            ink,
            active = false,
            label = null,
            // the sheet's content is built while the finger is still down, so the tap starts a finished sheet
            onPress = {
                state.warm = true
                scope.launch {
                    delay(1500)
                    if (state.progress.value <= 0.001f && !state.progress.isRunning) state.warm = false
                }
            },
        ) {
            haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
            scope.launch {
                try {
                    state.open()
                } finally {
                    state.warm = false
                }
            }
        }
        if (item != null && !item.isLocal) {
            DockItem(index++, DockIcons.Share, null, stringResource(R.string.look_share), ink, active = false, label = null) {
                haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                shareSong(context, item)
            }
        }
        if (sleep != null) {
            val running = sleepLeft != null
            DockItem(index++, DockIcons.Moon, DockIcons.MoonFill, stringResource(sleep.label), ink, active = running, label = sleepLeft) {
                if (running) {
                    haptic.performHapticFeedback(HapticFeedbackType.ToggleOff)
                    player.cancelSleepTimer()
                } else {
                    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                    sleep.onClick(ActionContext(context, graph, player, open))
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.DockItem(
    index: Int,
    icon: ImageVector,
    filled: ImageVector?,
    description: String,
    ink: PlayerInk,
    active: Boolean,
    label: String?,
    enabled: Boolean = true,
    onPress: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val ios = Au.look.iosMotion
    val tint by animateColorAsState(
        (if (active) ink.ink else ink.ink.copy(alpha = 0.66f)).let { if (enabled) it else it.copy(alpha = it.alpha * 0.38f) },
        tween(200),
        label = "dockTint",
    )
    val plateScale = remember { Animatable(if (active) 1f else 0.68f) }
    val plateAlpha = remember { Animatable(if (active) 1f else 0f) }
    val pop = remember { Animatable(1f) }
    val fill = remember { Animatable(if (active) 0.3f else 0f) }
    LaunchedEffect(active) {
        launch { plateScale.animateTo(if (active) 1f else 0.68f, spring(dampingRatio = if (ios) 0.46f else 0.62f, stiffness = 380f)) }
        launch { plateAlpha.animateTo(if (active) 1f else 0f, tween(if (active) 140 else 110)) }
        launch { fill.animateTo(if (active) 0.3f else 0f, tween(220)) }
        if (active) {
            launch {
                pop.animateTo(1.1f, spring(dampingRatio = if (ios) 0.28f else 0.36f, stiffness = 420f))
                pop.animateTo(1f, spring(dampingRatio = if (ios) 0.28f else 0.36f, stiffness = 420f))
            }
        }
    }
    // iOS motion: the actions rise in one after the other
    val rise = remember { Animatable(if (ios) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (ios) {
            delay(45L * index)
            rise.animateTo(1f, spring(dampingRatio = 0.74f, stiffness = 280f))
        }
    }
    val interactions = remember { MutableInteractionSource() }
    // [onPress] at the finger's first contact: the press interaction can come a tap timeout later, on a quick tap
    // together with the release, which left nothing to build ahead of the tap (only watches, consumes nothing)
    val press by rememberUpdatedState(onPress)
    Box(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .graphicsLayer {
                alpha = rise.value.coerceIn(0f, 1f)
                translationY = (1f - rise.value) * 22.dp.toPx()
            }
            .then(
                if (onPress == null) {
                    Modifier
                } else {
                    Modifier.pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            press?.invoke()
                        }
                    }
                },
            )
            .clickable(interactions, indication = null, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .pressScale(interactions, normal = 0.9f)
                .heightIn(min = 44.dp)
                .drawBehind {
                    val a = plateAlpha.value
                    if (a <= 0.001f) return@drawBehind
                    val s = plateScale.value
                    val w = size.width * s
                    val h = size.height * s
                    val left = (size.width - w) / 2f
                    val top = (size.height - h) / 2f
                    val r = CornerRadius(14.dp.toPx())
                    drawRoundRect(
                        Brush.verticalGradient(listOf(ink.ink.copy(alpha = 0.20f), ink.ink.copy(alpha = 0.09f)), startY = top, endY = top + h),
                        topLeft = Offset(left, top),
                        size = Size(w, h),
                        cornerRadius = r,
                        alpha = a,
                    )
                    drawRoundRect(
                        ink.ink.copy(alpha = 0.14f),
                        topLeft = Offset(left, top),
                        size = Size(w, h),
                        cornerRadius = r,
                        alpha = a,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(0.5.dp.toPx()),
                    )
                }
                .heightIn(min = 44.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.size(28.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }) {
                if (filled != null) Icon(filled, null, tint = tint.copy(alpha = tint.alpha * fill.value), modifier = Modifier.size(28.dp))
                Icon(icon, description, tint = tint, modifier = Modifier.size(28.dp))
            }
            if (label != null) {
                Spacer(Modifier.width(5.dp))
                Text(label, style = Au.type.chip.copy(fontFeatureSettings = "tnum"), color = tint)
            }
        }
    }
}

/** Time left of a running sleep timer ("12:04"), or of the song in end-of-song mode; null when it is off. */
@Composable
private fun rememberSleepLeft(player: PlayerConnection): String? {
    val state by player.sleep.collectAsState()
    var now by remember { mutableStateOf(android.os.SystemClock.elapsedRealtime()) }
    val hidden = com.auvalys.music.core.feature.LocalPlayerSheet.current?.hidden
    LaunchedEffect(state, hidden) {
        while (state != com.auvalys.music.playback.SleepState.Off) {
            // the hidden player's dock does not count down (it catches up when it shows)
            if (hidden != null && hidden.value) snapshotFlow { hidden.value }.first { !it }
            now = android.os.SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    return when (val s = state) {
        is com.auvalys.music.playback.SleepState.Countdown -> formatTime((s.endsAtElapsedMs - now).coerceAtLeast(0L))
        com.auvalys.music.playback.SleepState.EndOfSong -> formatTime((player.durationMs - player.positionMs()).coerceAtLeast(0L))
        else -> null
    }
}

/**
 * The open queue over the player (FEATURES 14.5), drawn by the player host above the player card: a sheet that rises
 * from the bottom of the screen to [QueueMotion.TOP_GAP_DP] under the status bar, with 28 dp top corners (Datar 24)
 * and a grabber; the player behind dims (it no longer sinks back: [QueueMotion.PLAYER_SINKS]). Touches
 * beside the sheet close it (tap) or move it (drag). It fades with the player when the player itself closes.
 */
@Composable
internal fun QueueLayer(state: QueueSheetState, player: PlayerConnection, graph: AppGraph, sheet: PlayerSheetState, open: (Route) -> Unit) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val composed by remember(state) { derivedStateOf { state.progress.value > 0.001f || state.progress.isRunning || state.warm || state.kept } }
    val catching by remember(state) { derivedStateOf { state.progress.value > 0.001f && state.progress.targetValue > 0f } }
    // (a threshold: every step of a dragged sheet sets the target too, and must not recompose the layer)
    val backEnabled by remember(state) { derivedStateOf { state.progress.targetValue > 0f } }

    PredictiveBackHandler(enabled = backEnabled) { events ->
        val start = state.progress.value.coerceAtMost(1f)
        try {
            // the sheet follows the back gesture a little, then glides away when it is committed
            events.collect { e -> state.progress.snapTo(start * (1f - 0.35f * e.progress)) }
            state.close()
        } catch (e: CancellationException) {
            scope.launch { state.open() }
            throw e
        }
    }
    QueueStatusIcons(state, sheet)
    KeepQueueReady(state, sheet)
    if (!composed) return

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                // the player closing with the queue open (a link from the row menu): the queue fades with its content
                val p = sheet.progress.value
                alpha = if (p >= 0.999f) 1f else smoothstep((p - 0.08f) / 0.42f)
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
    ) {
        val glass = Au.look.glass
        val heightPx = constraints.maxHeight.toFloat()
        val top = WindowInsets.statusBars.getTop(density) + with(density) { QueueMotion.TOP_GAP_DP.dp.toPx() }
        val sheetH = (heightPx - top).coerceAtLeast(1f)
        val room = 28.dp
        // the rows' width: the sheet's (at most 640 dp, the whole width on a phone)
        val rowWidth = minOf(constraints.maxWidth, with(density) { QueueMotion.MAX_WIDTH_DP.dp.roundToPx() }).toFloat().coerceAtLeast(1f)
        state.travelPx = sheetH
        state.flingPx = with(density) { QueueMotion.FLING_DP_PER_S.dp.toPx() }
        state.rubberPx = with(density) { QueueMotion.RUBBER_DP.dp.toPx() }
        val close: () -> Unit = { scope.launch { state.close() } }
        // a link from a row's menu closes the player: the queue glides down with it, and the cover does not fly out
        // from under the sheet (the decision is taken as the player starts to move)
        val openRoute: (Route) -> Unit = { route ->
            sheet.flightAllowed = false
            close()
            open(route)
        }

        // beside the sheet (the dimmed player above it): a tap closes, a drag moves the sheet
        if (catching) {
            val drag = rememberDraggableState { d -> scope.launch { state.dragBy(-d) } }
            Box(
                Modifier
                    .fillMaxSize()
                    .draggable(drag, Orientation.Vertical, onDragStopped = { v -> scope.launch { state.release(-v) } })
                    .pointerInput(state) { detectTapGestures { close() } },
            )
        }

        val shape = remember(glass) { RoundedCornerShape(topStart = if (glass) 28.dp else 24.dp, topEnd = if (glass) 28.dp else 24.dp) }
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .offset { IntOffset(0, top.roundToInt()) }
                .widthIn(max = QueueMotion.MAX_WIDTH_DP.dp)
                .fillMaxWidth()
                .height(with(density) { sheetH.toDp() } + room)
                .graphicsLayer {
                    val p = state.progress.value
                    translationY = QueueMotion.sheetOffset(p, sheetH)
                    // built ahead (finger on the button) but not out yet: nothing is drawn
                    alpha = if (p <= 0.0005f) 0f else 1f
                    this.shape = shape
                    clip = true
                }
                .then(if (glass) Modifier.popupRim(shape) else Modifier)
                // the sheet takes every touch on it
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            QueueBackground(player.current?.mediaMetadata?.artworkUri?.toString(), Modifier.fillMaxSize())
            QueueBody(state, player, graph, openRoute, rowWidth = rowWidth, bottomRoom = room, onClose = close)
        }
    }
}

/**
 * While the player sinks behind the open queue (the performance mode allows it), black shows around it at the top: the
 * status bar's icons turn light then, and back to the player's own rule when the queue closes.
 */
@Composable
private fun QueueStatusIcons(state: QueueSheetState, sheet: PlayerSheetState) {
    val view = LocalView.current
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val light = !Au.colors.dark
    LaunchedEffect(state, light) {
        val window = activity?.window ?: return@LaunchedEffect
        var turned = false
        try {
            snapshotFlow { (QueueMotion.PLAYER_SINKS && !PopMotion.simple && state.progress.value > 0.5f && sheet.progress.value >= 0.999f) to sheet.heroShown }
                .distinctUntilChanged()
                .collect { (over, _) ->
                    if (over) {
                        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
                        turned = true
                    } else if (turned) {
                        turned = false
                        restoreStatusIcons(window, view, light, sheet)
                    }
                }
        } finally {
            if (turned) restoreStatusIcons(window, view, light, sheet)
        }
    }
}

/**
 * "Siapkan layar di latar" (the performance mode, FEATURES 25.8): the first time the full player rests open, the queue
 * sheet is built ahead in a quiet moment ([QueueMotion.KEEP_AFTER_MS] after the player settled, no finger down, the
 * main thread idle) and then kept, like the full player itself (hidden: not drawn, no clock running), so tapping Antrean
 * only moves a finished sheet (building it took several long frames at the start of every opening). It is given back
 * when the switch is off; without the switch the sheet is built at the touch and dropped after every closing, as before.
 */
@Composable
private fun KeepQueueReady(state: QueueSheetState, sheet: PlayerSheetState) {
    val ahead = com.auvalys.music.feature.performance.PerfMode.current.prepareScreens
    LaunchedEffect(state, sheet, ahead) {
        if (!ahead) {
            state.kept = false
            return@LaunchedEffect
        }
        // (kept from then on, like the full player itself: dropping it at every close of the player and building it
        // again at the next opening cost a long frame each time)
        snapshotFlow { sheet.progress.value >= 0.999f && !sheet.progress.isRunning }.distinctUntilChanged().collectLatest { rest ->
            if (rest && !state.kept) {
                delay(QueueMotion.KEEP_AFTER_MS)
                while (LastTouch.down || android.os.SystemClock.uptimeMillis() - LastTouch.at < QueueMotion.KEEP_QUIET_MS) delay(100)
                awaitMainIdle()
                state.kept = true
            }
        }
    }
}

/** Resumes at the first moment the main thread has nothing queued. */
private suspend fun awaitMainIdle() =
    suspendCancellableCoroutine<Unit> { cont ->
        val queue = android.os.Looper.myQueue()
        val idle =
            android.os.MessageQueue.IdleHandler {
                if (cont.isActive) cont.resume(Unit)
                false
            }
        queue.addIdleHandler(idle)
        cont.invokeOnCancellation { queue.removeIdleHandler(idle) }
    }

/** The player's own rule for the status bar's icons (the app root's window effects): dark on light pages. */
private fun restoreStatusIcons(window: android.view.Window, view: android.view.View, light: Boolean, sheet: PlayerSheetState) {
    val open = sheet.progress.value >= 0.999f
    WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = if (open) light && !sheet.heroShown else light
}

/** The colour the sheet takes from the song or the colour setting, and how strongly. */
private class QueueTint(val color: Color?, val strong: Boolean)

/**
 * Sampul: the cover tint of the theme; Kustom: the picked colour (the accent); Netral: the playing cover's colour,
 * clamped like the cover tint, as a hint only.
 */
@Composable
private fun rememberQueueTint(c: Palette): QueueTint {
    val cover = CoverColor.current
    return remember(c, cover) {
        when {
            c.coverTint.isSpecified -> QueueTint(c.coverTint, true)
            !c.neutral -> QueueTint(c.accent, true)
            cover != null -> QueueTint(Hsl.clamp(cover, 0.35f, 0.55f, 0.55f), false)
            else -> QueueTint(null, false)
        }
    }
}

/**
 * The sheet's background, in a layer of its own (the list scrolling over it never redraws it). The sheet colour is
 * [QueueLook.solid]: surface-1 with the song's tint brought to the sheet's lightness mixed in; it glides to the next
 * song's colour. Kaca with the glass blur of the performance mode: the frosted cover (the Panel kontrol's, made once per
 * cover) under a veil of that colour ([QueueLook.veilAlpha]), a fine grain; the next song's frost cross-fades in. Kaca
 * adds a soft light from the top, Datar a hairline along the top edge.
 */
@Composable
private fun QueueBackground(url: String?, modifier: Modifier) {
    val c = Au.colors
    val dark = c.dark
    val glass = Au.look.glass
    val frosted = glass && com.auvalys.music.feature.performance.PerfMode.current.glassBlur
    val tint = rememberQueueTint(c)
    val base = c.sheet
    val solidTarget = remember(base, tint, dark) { Color(QueueLook.solid(base.toArgb(), tint.color?.toArgb(), dark, tint.strong)) }
    val solid by animateColorAsState(solidTarget, tween(450), label = "queueSheet")
    val frost = if (frosted) rememberFrost(url) else null
    // the frost of the song before, while the new one fades in over it
    var shown by remember { mutableStateOf(frost) }
    var before by remember { mutableStateOf<CoverBitmaps.Frost?>(null) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(frost) {
        if (frost == null || frost === shown) return@LaunchedEffect
        // the first frost fades in over the plain colour, a later one over the song before's
        before = shown
        shown = frost
        fade.snapTo(0f)
        fade.animateTo(1f, tween(450))
        before = null
    }
    Box(
        modifier
            .graphicsLayer()
            .drawWithCache {
                val sheen =
                    if (glass) Brush.verticalGradient(0f to Color.White.copy(alpha = if (dark) 0.06f else 0.30f), 1f to Color.Transparent, startY = 0f, endY = 220.dp.toPx())
                    else null
                val hair = 1.dp.toPx()
                onDrawBehind {
                    drawRect(solid)
                    val now = if (frosted) shown else null
                    if (now != null) {
                        val old = before
                        val t = fade.value
                        if (old != null && t < 1f) drawFrost(old, solid, dark, 1f)
                        drawFrost(now, solid, dark, t)
                        drawRect(PanelGrain.brush, alpha = if (dark) 0.8f else 0.45f)
                    }
                    if (sheen != null) drawRect(sheen)
                    if (!glass) drawRect(c.line, size = Size(size.width, hair))
                }
            },
    )
}

/** One frosted cover under its veil of the sheet colour [veil], at [alpha]. */
private fun DrawScope.drawFrost(frost: CoverBitmaps.Frost, veil: Color, dark: Boolean, alpha: Float) {
    if (alpha <= 0f) return
    drawCroppedAlpha(frost.image, alpha)
    drawRect(veil, alpha = QueueLook.veilAlpha(frost.luminance, dark) * alpha)
}

/** [img] centre-cropped over the whole area at [alpha] (bilinear: the blurred picture stays soft). */
private fun DrawScope.drawCroppedAlpha(img: ImageBitmap, alpha: Float) {
    val iw = img.width.toFloat()
    val ih = img.height.toFloat()
    if (iw <= 0f || ih <= 0f || size.width <= 0f || size.height <= 0f) return
    val scale = maxOf(size.width / iw, size.height / ih)
    val sw = (size.width / scale).coerceAtMost(iw)
    val sh = (size.height / scale).coerceAtMost(ih)
    drawImage(
        img,
        IntOffset(((iw - sw) / 2f).roundToInt(), ((ih - sh) / 2f).roundToInt()),
        IntSize(sw.roundToInt().coerceAtLeast(1), sh.roundToInt().coerceAtLeast(1)),
        IntOffset.Zero,
        IntSize(size.width.roundToInt(), size.height.roundToInt()),
        alpha = alpha,
        filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
    )
}

/** The row being dragged by its handle: where its top should be (viewport px) = where it was + the finger's travel. */
@Stable
private class QueueReorder {
    var key by mutableStateOf<String?>(null)
    var from = -1
    var at = -1
    val anchor = mutableFloatStateOf(0f)
    val finger = mutableFloatStateOf(0f)

    fun top(): Float = anchor.floatValue + finger.floatValue

    /** The dragged row's shift from its laid-out place to under the finger. */
    fun shift(list: LazyListState): Float {
        val k = key ?: return 0f
        val laid = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == k }?.offset?.toFloat() ?: return 0f
        return top() - laid
    }
}

/**
 * The sheet's content: the header (grabber, "Antrean", the summary, the lock and the menu; the selection bar while
 * selecting), the list (played songs dimmed above the playing one, "Berikutnya", the songs to come, "Mirip dengan ini")
 * and the bottom bar (Acak, close, Ulangi). The rows of the first screen fade and rise in one after the other once the
 * sheet starts to move ([QueueMotion.entrance]); simple motion shows them at once.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QueueBody(state: QueueSheetState, player: PlayerConnection, graph: AppGraph, open: (Route) -> Unit, rowWidth: Float, bottomRoom: androidx.compose.ui.unit.Dp, onClose: () -> Unit) {
    val c = Au.colors
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val prefs = graph.prefs
    val locked by prefs.state(LookPrefs.QueueLocked)
    var selection by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var selectMode by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<QueueRow?>(null) }
    // the queue's own messages, above its bottom bar, one at a time
    var message by remember { mutableStateOf<QueueMessage?>(null) }
    val say: QueueSay = remember { { text, action, onAction -> message = QueueMessage(System.nanoTime(), text, action, onAction) } }
    LaunchedEffect(message?.id) {
        if (message != null) {
            delay(4_000)
            message = null
        }
    }

    val queue = player.queue
    val suggestions by player.suggestions.collectAsState()
    val playOrder = player.uiPlayOrder()
    val rows = remember(queue, playOrder) { playOrder.filter { it in queue.indices }.map { QueueRow(it, queue[it]) } }
    val local = remember { mutableStateListOf<QueueRow>() }
    val reorder = remember { QueueReorder() }
    if (reorder.key == null && local.toList() != rows) {
        local.clear()
        local.addAll(rows)
    }
    val totalSec = remember(queue) { queue.sumOf { it.mediaMetadata.extras?.getInt(ItemExtras.DURATION) ?: 0 } }
    val currentPos = rows.indexOfFirst { it.index == player.index }.coerceAtLeast(0)
    // the song right after the playing one in play order ("already next" for its swipe): found once here, not by a
    // search of the whole order in every row
    val nextIndex = remember(playOrder, player.index) { QueueRows.nextAfter(playOrder, player.index) }
    // the list in its live order (a dragged row moves the label with the playing song)
    val cur = local.indexOfFirst { it.index == player.index }
    val entries =
        remember(local.toList(), cur) {
            buildList<QueueEntry> {
                local.forEachIndexed { i, r ->
                    add(SongEntry(i, r))
                    if (i == cur && i < local.lastIndex) add(NextLabel)
                }
            }
        }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (currentPos - 1).coerceAtLeast(0))
    // the row before the playing song is the first one on screen (on appear, song change, shuffle)
    LaunchedEffect(player.index, player.shuffle) { list.scrollToItem((currentPos - 1).coerceAtLeast(0)) }
    // a kept sheet that is closed follows a new queue at once, so its next opening finds the list in place
    LaunchedEffect(rows) {
        val first = (currentPos - 1).coerceAtLeast(0)
        val closed = state.progress.value <= 0.0005f && !state.progress.isRunning
        if (state.kept && closed && (list.firstVisibleItemIndex != first || list.firstVisibleItemScrollOffset != 0)) list.scrollToItem(first)
    }
    val selecting = selectMode || selection.isNotEmpty()
    BackHandler(enabled = selecting) {
        selection = emptySet()
        selectMode = false
    }

    // the entrance clock: starts when the sheet starts to move; the rows rank from the first one on screen then
    val simple = PopMotion.simple
    val entrance = remember { Animatable(if (simple) QueueMotion.ENTRANCE_DONE_MS else 0f) }
    val entranceFrom = remember { mutableIntStateOf(0) }
    // the header's pull-down starts closed at every opening of a kept sheet
    val opening = remember { mutableIntStateOf(0) }
    val firstRow by rememberUpdatedState((currentPos - 1).coerceAtLeast(0))
    LaunchedEffect(Unit) {
        while (true) {
            snapshotFlow { state.progress.value > 0.0005f }.first { it }
            // (a kept sheet is put back at its place as it closes; this only catches what changed while it was hidden)
            if (list.firstVisibleItemIndex != firstRow || list.firstVisibleItemScrollOffset != 0) list.scrollToItem(firstRow)
            if (entrance.value < QueueMotion.ENTRANCE_DONE_MS) {
                entranceFrom.intValue = list.firstVisibleItemIndex
                frameCapped { entrance.animateTo(QueueMotion.ENTRANCE_DONE_MS, tween(QueueMotion.ENTRANCE_DONE_MS.toInt(), easing = LinearEasing)) }
            }
            snapshotFlow { state.progress.value <= 0.0005f && !state.progress.isRunning }.first { it }
            // closed: a kept sheet waits for the next opening as a fresh one would come (nothing selected, no message,
            // no menu or question, the rows ready for their entrance, the list at the row before the playing song); a
            // sheet that is not kept is dropped now
            if (state.kept) {
                selection = emptySet()
                selectMode = false
                confirm = null
                menuFor = null
                message = null
                opening.intValue++
                if (!PopMotion.simple) entrance.snapTo(0f)
                if (list.firstVisibleItemIndex != firstRow || list.firstVisibleItemScrollOffset != 0) list.scrollToItem(firstRow)
            }
        }
    }
    // the playing row's bars move only while the sheet shows (a kept sheet waits without a clock running)
    val sheetShown = remember(state) { derivedStateOf { state.progress.value > 0.0005f } }
    // A sheet built ahead (kept, closed, nothing of it showing) lets its list grow a few rows a frame, so the rows are
    // composed over several short frames instead of one long one; a sheet built at the touch, or any opening, gets the
    // whole list at once.
    // (read without observing: the sheet's progress must not recompose the body; the room is read only in the list's
    // layout, so its growth only measures the list again)
    val buildAhead = remember { Snapshot.withoutReadObservation { state.kept && !state.warm && state.progress.value <= 0.0005f && !state.progress.isRunning } }
    val listRoom = remember { mutableIntStateOf(if (buildAhead) 0 else Int.MAX_VALUE) }
    val listFull = remember { IntArray(1) }
    if (buildAhead) {
        LaunchedEffect(Unit) {
            val step = with(density) { (QueueMotion.BUILD_ROWS_PER_FRAME * 64).dp.roundToPx() }
            var frames = 0
            while (true) {
                withFrameNanos { }
                val opening = state.warm || state.progress.value > 0.0005f || state.progress.isRunning
                val next = listRoom.intValue + step
                if (opening || listFull[0] in 1..next || ++frames > 30) {
                    listRoom.intValue = Int.MAX_VALUE
                    break
                }
                listRoom.intValue = next
            }
        }
    }
    val rise = with(density) { QueueMotion.ENTRANCE_RISE_DP.dp.toPx() }
    val entranceOf: (Int) -> Float = { lazyIndex -> if (entrance.value >= QueueMotion.ENTRANCE_DONE_MS) 1f else QueueMotion.entrance(lazyIndex - entranceFrom.intValue, entrance.value) }

    // the list hands the sheet over at its top (pulling down there moves the sheet)
    val nested =
        remember(state) {
            object : NestedScrollConnection {
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (source == NestedScrollSource.UserInput && available.y > 0f) {
                        scope.launch { state.dragBy(-available.y) }
                        return Offset(0f, available.y)
                    }
                    return Offset.Zero
                }

                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (source == NestedScrollSource.UserInput && available.y < 0f && state.progress.value < 0.995f) {
                        scope.launch { state.dragBy(-available.y) }
                        return Offset(0f, available.y)
                    }
                    return Offset.Zero
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (state.progress.value < 0.995f) {
                        scope.launch { state.release(-available.y) }
                        return available
                    }
                    return Velocity.Zero
                }
            }
        }
    val headerDrag = rememberDraggableState { d -> scope.launch { state.dragBy(-d) } }
    val lift = remember(c) { if (c.dark) IosPop.raised(true) else Color.White }

    androidx.compose.runtime.CompositionLocalProvider(LocalQueueSay provides say) {
        Column(Modifier.fillMaxSize()) {
            QueueHeader(
                player = player,
                graph = graph,
                rows = rows,
                selection = selection,
                selecting = selecting,
                locked = locked,
                summary =
                    context.getString(R.string.look_queue_summary, rows.size, formatTime(totalSec * 1000L)) +
                        (player.queueTitle?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                drag = headerDrag,
                onRelease = { v -> scope.launch { state.release(v) } },
                onClose = onClose,
                onLock = { prefs.put(LookPrefs.QueueLocked, !locked) },
                onSelect = { selectMode = true },
                onAsk = { confirm = it },
                onSelection = {
                    selection = it
                    if (it.isEmpty()) selectMode = false
                },
                opening = opening.intValue,
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = list,
                    modifier =
                        Modifier
                            // the room of a list that is still being built ahead (see listRoom); the whole box otherwise
                            .layout { measurable, constraints ->
                                val room = listRoom.intValue
                                listFull[0] = constraints.maxHeight
                                if (room >= constraints.maxHeight) {
                                    val p = measurable.measure(constraints)
                                    layout(p.width, p.height) { p.place(0, 0) }
                                } else {
                                    val p = measurable.measure(constraints.copy(minHeight = 0, maxHeight = room.coerceAtLeast(0)))
                                    layout(constraints.maxWidth, constraints.maxHeight) { p.place(0, 0) }
                                }
                            }.fillMaxSize()
                            .graphicsLayer()
                            .nestedScroll(nested),
                    contentPadding = PaddingValues(top = 2.dp, bottom = 16.dp),
                ) {
                    itemsIndexed(entries, key = { _, e -> e.key }, contentType = { _, e -> if (e is SongEntry) "row" else "label" }) { lazyIndex, entry ->
                        when (entry) {
                            is NextLabel ->
                                SectionLabel(
                                    stringResource(R.string.look_queue_up_next),
                                    Modifier.animateItem().graphicsLayer {
                                        val e = entranceOf(lazyIndex)
                                        alpha = e
                                        translationY = (1f - e) * rise
                                    },
                                )
                            is SongEntry -> {
                                val row = entry.row
                                val key = row.key
                                val dragging = reorder.key == key
                                QueueRowView(
                                    row = row,
                                    player = player,
                                    width = rowWidth,
                                    locked = locked,
                                    alreadyNext = row.index == nextIndex,
                                    sheetShown = sheetShown,
                                    played = cur >= 0 && entry.pos < cur,
                                    selected = row.index in selection,
                                    selecting = selecting,
                                    dragging = dragging,
                                    lift = lift,
                                    onTap = {
                                        if (selecting) {
                                            val next = if (row.index in selection) selection - row.index else selection + row.index
                                            selection = next
                                        } else if (row.index == player.index) {
                                            player.toggle()
                                        } else {
                                            player.skipTo(row.index)
                                        }
                                    },
                                    onLongPress = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        selection = selection + row.index
                                    },
                                    onMenu = { menuFor = row },
                                    onUnlock = { prefs.put(LookPrefs.QueueLocked, false) },
                                    handle =
                                        Modifier.pointerInput(key, local.size) {
                                            detectDragGestures(
                                                onDragStart = {
                                                    val me = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
                                                    reorder.from = local.indexOfFirst { it.key == key }
                                                    reorder.at = reorder.from
                                                    reorder.anchor.floatValue = me?.offset?.toFloat() ?: 0f
                                                    reorder.finger.floatValue = 0f
                                                    reorder.key = key
                                                    haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                                },
                                                onDragEnd = {
                                                    val from = reorder.from
                                                    val to = reorder.at
                                                    reorder.key = null
                                                    if (from >= 0 && to >= 0 && from != to) player.uiMovePlayOrder(from, to)
                                                },
                                                onDragCancel = {
                                                    val from = reorder.from
                                                    val to = reorder.at
                                                    reorder.key = null
                                                    if (from >= 0 && to >= 0 && from != to) player.uiMovePlayOrder(from, to)
                                                },
                                            ) { change, d ->
                                                change.consume()
                                                reorder.finger.floatValue += d.y
                                                // the others move out of the way once the dragged row's centre passes theirs
                                                val info = list.layoutInfo.visibleItemsInfo
                                                val me = info.firstOrNull { it.key == key } ?: return@detectDragGestures
                                                val centre = reorder.top() + me.size / 2f
                                                val target = info.firstOrNull { it.key != key && it.contentType == "row" && centre > it.offset && centre < it.offset + it.size }
                                                if (target != null) {
                                                    val to = local.indexOfFirst { it.key == target.key }
                                                    val from = reorder.at
                                                    if (to >= 0 && from in local.indices && to != from) {
                                                        local.add(to, local.removeAt(from))
                                                        reorder.at = to
                                                        haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                                    }
                                                }
                                                // auto-scroll near the list's edges
                                                val edge = 48.dp.toPx()
                                                val y = reorder.top()
                                                if (y < list.layoutInfo.viewportStartOffset + edge) scope.launch { list.scrollBy(-12f) }
                                                if (y + me.size > list.layoutInfo.viewportEndOffset - edge) scope.launch { list.scrollBy(12f) }
                                            }
                                        },
                                    modifier =
                                        (if (dragging) Modifier.zIndex(1f) else Modifier.animateItem()).graphicsLayer {
                                            val e = entranceOf(lazyIndex)
                                            alpha = e
                                            translationY = (1f - e) * rise + (if (dragging) reorder.shift(list) else 0f)
                                            if (dragging) {
                                                scaleX = 1.02f
                                                scaleY = 1.02f
                                            }
                                            compositingStrategy = CompositingStrategy.ModulateAlpha
                                        },
                                )
                            }
                        }
                    }
                    if (suggestions.isNotEmpty() && !selecting) {
                        item(key = "label:similar", contentType = "label") {
                            SectionLabel(stringResource(R.string.look_queue_similar))
                        }
                        itemsIndexed(suggestions, key = { i, s -> "s$i:${s.mediaId}" }, contentType = { _, _ -> "suggestion" }) { i, s ->
                            SuggestionRow(s, onNext = { player.acceptSuggestion(i, next = true) }, onQueue = { player.acceptSuggestion(i, next = false) }, onMenu = { if (ItemMenus.available) ItemMenus.open(s.toTrack()) })
                        }
                    }
                }
                // hairlines where the list runs under the header and the bottom bar
                Box(Modifier.fillMaxWidth().height(1.dp).align(Alignment.TopCenter).drawBehind { if (list.canScrollBackward) drawRect(c.line) })
                Box(Modifier.fillMaxWidth().height(1.dp).align(Alignment.BottomCenter).drawBehind { if (list.canScrollForward) drawRect(c.line) })
                QueueMessageHost(message, onDismiss = { message = null })
            }
            QueueBottomBar(player, list, currentPos, onClose)
            Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars).height(bottomRoom))
        }
    }

    confirm?.let { what ->
        AuDialog(
            title = stringResource(if (what == "played") R.string.look_queue_remove_played else R.string.look_queue_clear),
            message = stringResource(if (what == "played") R.string.look_queue_remove_played_ask else R.string.look_queue_clear_ask),
            buttons =
                listOf(
                    DialogButton(stringResource(R.string.look_cancel)) { confirm = null },
                    DialogButton(stringResource(R.string.look_ok), main = true) {
                        confirm = null
                        if (what == "played") {
                            player.uiRemovePlayed { n -> say(context.getString(R.string.look_queue_removed_n, n), null, null) }
                        } else {
                            player.uiClearQueue()
                        }
                    },
                ),
            onDismiss = { confirm = null },
        )
    }
    menuFor?.let { row -> androidx.compose.runtime.CompositionLocalProvider(LocalQueueSay provides say) { QueueItemMenu(player, graph, row, onDismiss = { menuFor = null }, open = open) } }
}

/**
 * The header: the grabber, then "Antrean" (28 sp bold) over "N lagu · total · source"; at the end the lock (a switch,
 * lit while locked) and the menu (Pilih lagu, Hapus lagu yang sudah diputar, Kosongkan antrean), hidden while selecting.
 * Dragging the header moves the sheet. In selection mode the selection bar slides in under it.
 */
@Composable
private fun QueueHeader(
    player: PlayerConnection,
    graph: AppGraph,
    rows: List<QueueRow>,
    selection: Set<Int>,
    selecting: Boolean,
    locked: Boolean,
    summary: String,
    drag: DraggableState,
    onRelease: (Float) -> Unit,
    onClose: () -> Unit,
    onLock: () -> Unit,
    onSelect: () -> Unit,
    onAsk: (String) -> Unit,
    onSelection: (Set<Int>) -> Unit,
    opening: Int,
) {
    val c = Au.colors
    var menu by remember(opening) { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .draggable(drag, Orientation.Vertical, onDragStopped = { v -> onRelease(-v) }),
    ) {
        QueueGrabber(stringResource(R.string.close), onClose, Modifier.align(Alignment.CenterHorizontally))
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 2.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }) {
                Text(stringResource(R.string.queue), style = Au.type.headline, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(summary, style = Au.type.small, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            AnimatedVisibility(!selecting, enter = fadeIn(tween(160)), exit = fadeOut(tween(120))) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    QueueRoundButton(if (locked) AuIcons.Lock else AuIcons.Unlock, stringResource(R.string.look_queue_lock), on = locked, onClick = onLock)
                    Box {
                        QueueRoundButton(AuIcons.MoreHoriz, stringResource(R.string.look_more)) { menu = true }
                        com.auvalys.music.ui.theme.AuPullDown(menu, onDismiss = { menu = false }) {
                            MenuRow(AuIcons.Check, R.string.look_queue_select, enabled = rows.size > 1) {
                                menu = false
                                onSelect()
                            }
                            com.auvalys.music.ui.theme.MenuSectionBreak()
                            MenuRow(AuIcons.DeleteHistory, R.string.look_queue_remove_played, enabled = player.index != rows.firstOrNull()?.index) {
                                menu = false
                                onAsk("played")
                            }
                            MenuRow(AuIcons.ClearAll, R.string.look_queue_clear, enabled = rows.size > 1, destructive = true) {
                                menu = false
                                onAsk("clear")
                            }
                        }
                    }
                }
            }
        }
        AnimatedVisibility(selecting, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            SelectionBar(player, graph, rows, selection, onSelection)
        }
    }
}

/** A section title in the list ("Berikutnya", "Mirip dengan ini"): 17 sp bold. */
@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = Au.type.item.copy(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold),
        color = Au.colors.text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp).semantics { heading() },
    )
}

/**
 * The bottom bar: Acak (a switch; turning it on first brings the playing song to the top, off scrolls to the start),
 * a round close button, Ulangi (off -> all -> one; TalkBack hears which). An empty part of the bar also closes.
 */
@Composable
private fun QueueBottomBar(player: PlayerConnection, list: LazyListState, currentPos: Int, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val repeat = player.repeatMode
    val repeatState =
        stringResource(
            when (repeat) {
                Player.REPEAT_MODE_ONE -> R.string.playback_button_repeat_one
                Player.REPEAT_MODE_ALL -> R.string.playback_button_repeat_all
                else -> R.string.playback_button_repeat_off
            },
        )
    Row(
        Modifier
            .fillMaxWidth()
            .pointerInput(Unit) { detectTapGestures { onClose() } }
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QueueCapsule(AuIcons.Shuffle, stringResource(R.string.shuffle), on = player.shuffle, modifier = Modifier.weight(1f)) {
            scope.launch {
                if (!player.shuffle) list.animateScrollToItem(currentPos.coerceAtLeast(0)) else list.animateScrollToItem(0)
                player.toggleShuffle()
            }
        }
        QueueRoundButton(AuIcons.ChevronDown, stringResource(R.string.close), modifier = Modifier.padding(horizontal = 4.dp), size = 44.dp, onClick = onClose)
        QueueCapsule(
            if (repeat == Player.REPEAT_MODE_ONE) AuIcons.RepeatOne else AuIcons.Repeat,
            stringResource(R.string.look_repeat),
            on = repeat != Player.REPEAT_MODE_OFF,
            modifier = Modifier.weight(1f),
            state = repeatState,
        ) { player.cycleRepeat() }
    }
}

/**
 * A queue row (64 dp): the 48 dp cover (8 dp corners) with the equalizer over it on the playing row, the title (16 sp
 * semibold) over "artists · duration", the menu button (light) and the drag handle (only while the queue is unlocked).
 * The playing row sits on a soft accent plate (ink in Netral); played rows are dimmed (secondary ink, faded cover).
 * Swipe right = play next, left = remove (7C.8, unchanged); TalkBack gets both as actions. Selecting: a round check.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QueueRowView(
    row: QueueRow,
    player: PlayerConnection,
    width: Float,
    locked: Boolean,
    alreadyNext: Boolean,
    sheetShown: androidx.compose.runtime.State<Boolean>,
    played: Boolean,
    selected: Boolean,
    selecting: Boolean,
    dragging: Boolean,
    lift: Color,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onMenu: () -> Unit,
    onUnlock: () -> Unit,
    handle: Modifier,
    modifier: Modifier,
) {
    val c = Au.colors
    val dark = c.dark
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val playing = row.index == player.index
    val say = LocalQueueSay.current
    val offset = remember { Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    var lastLockToast by remember { mutableStateOf(0L) }
    val muted = playing || alreadyNext
    val plate by animateColorAsState(if (playing) c.accent.copy(alpha = QueueLook.currentAlpha(dark)) else Color.Transparent, tween(220), label = "plate")
    val pressFill = IosPop.pressed(dark)
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val iconPop by androidx.compose.animation.core.animateFloatAsState(if (armed && !muted) 1.15f else 1f, spring(dampingRatio = 0.7f, stiffness = 600f), label = "pop")
    val playNextLabel = stringResource(R.string.play_next)
    val removeLabel = stringResource(R.string.look_queue_remove)
    val playingLabel = stringResource(R.string.look_queue_playing_now)

    // a plain box: the row's width comes from the sheet (a BoxWithConstraints here composed every row a second time,
    // inside the list's measuring)
    Box(modifier.fillMaxWidth().height(64.dp)) {
        val action = width * 0.40f
        val rubberLimit = width * 0.22f
        fun rubber(t: Float): Float = rubberLimit * (1f - 1f / (abs(t) * 0.55f / rubberLimit + 1f))
        // the reveal pill behind the row (not for a locked queue): grey, the accent when "play next" arms, red for remove
        if (!locked) {
            val right = offset.value > 0f
            val pillTarget =
                when {
                    armed && !right -> IosPop.red(dark).copy(alpha = 0.20f)
                    armed -> c.accent.copy(alpha = if (dark) 0.24f else 0.16f)
                    else -> queueControlFill()
                }
            val pillColor by animateColorAsState(pillTarget, tween(200), label = "pill")
            Box(
                Modifier.fillMaxSize().drawBehind {
                    val o = offset.value
                    if (abs(o) < 1f) return@drawBehind
                    val edge = 12.dp.toPx()
                    val gap = 8.dp.toPx()
                    val top = 4.dp.toPx()
                    val w = (abs(o) - edge - gap).coerceAtLeast(0f)
                    if (w <= 0f) return@drawBehind
                    val left = if (o > 0f) edge else size.width - edge - w
                    drawRoundRect(pillColor, topLeft = Offset(left, top), size = Size(w, size.height - 2 * top), cornerRadius = CornerRadius(14.dp.toPx()), alpha = (w / 40.dp.toPx()).coerceIn(0f, 1f))
                },
            )
            val q = abs(offset.value) / (if (muted && right) rubberLimit else action)
            val contentAlpha = smoothstep((q - 0.25f) / 0.60f)
            // the action's icon and label exist only while they show (at rest they were an invisible icon and a laid-out
            // label in every row)
            if (contentAlpha > 0f) {
                Column(
                    Modifier
                        .align(if (right) Alignment.CenterStart else Alignment.CenterEnd)
                        .padding(horizontal = 28.dp)
                        .graphicsLayer {
                            alpha = contentAlpha
                            val s = 0.88f + 0.12f * contentAlpha
                            scaleX = s
                            scaleY = s
                            transformOrigin = TransformOrigin(if (right) 0f else 1f, 0.5f)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val (icon, tint, label) =
                        when {
                            !right -> Triple(AuIcons.Trash, IosPop.red(dark), removeLabel)
                            playing -> Triple(AuIcons.Play, c.muted, null)
                            alreadyNext -> Triple(AuIcons.Check, c.muted, null)
                            else -> Triple(AuIcons.PlaylistPlay, c.text, playNextLabel)
                        }
                    Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp).graphicsLayer { scaleX = iconPop; scaleY = iconPop })
                    if (label != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(label, style = Au.type.caption, color = c.text, maxLines = 1)
                    }
                }
            }
        }
        Row(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = offset.value
                    if (dragging) {
                        shadowElevation = 10.dp.toPx()
                        shape = RoundedCornerShape(14.dp)
                        clip = false
                    }
                }
                .drawBehind {
                    val inset = 8.dp.toPx()
                    val r = CornerRadius(14.dp.toPx())
                    val tl = Offset(inset, 2.dp.toPx())
                    val sz = Size(size.width - 2 * inset, size.height - 4.dp.toPx())
                    if (dragging) drawRoundRect(lift, cornerRadius = CornerRadius(14.dp.toPx()), size = size)
                    if (plate.alpha > 0.001f) drawRoundRect(plate, topLeft = tl, size = sz, cornerRadius = r)
                    if (pressed && !dragging) drawRoundRect(pressFill, topLeft = tl, size = sz, cornerRadius = r)
                }
                .combinedClickable(interactionSource = interactions, indication = null, onClick = onTap, onLongClick = onLongPress)
                .semantics {
                    if (playing) stateDescription = playingLabel
                    if (selecting) {
                        role = Role.Checkbox
                        toggleableState = ToggleableState(selected)
                    } else if (!locked) {
                        customActions =
                            buildList {
                                if (!muted) add(CustomAccessibilityAction(playNextLabel) { playNextFromQueue(context, player, row, say); true })
                                add(CustomAccessibilityAction(removeLabel) { removeFromQueue(context, player, row, say); true })
                            }
                    }
                }
                .pointerInput(locked, playing, selecting, alreadyNext) {
                    if (selecting) return@pointerInput
                    var total = 0f
                    var ticked = false
                    val tracker = VelocityTracker()
                    detectHorizontalDragGestures(
                        onDragStart = {
                            total = 0f
                            armed = false
                            ticked = false
                            tracker.resetTracking()
                        },
                        onDragEnd = {
                            val v = tracker.calculateVelocity().x
                            val flingPx = with(density) { 700.dp.toPx() }
                            val travel = abs(total)
                            if (locked) {
                                if (travel >= width * 0.2f) {
                                    val now = System.currentTimeMillis()
                                    if (now - lastLockToast > 3000) {
                                        lastLockToast = now
                                        say(context.getString(R.string.look_queue_locked), context.getString(R.string.look_unlock), onUnlock)
                                    }
                                }
                                scope.launch { offset.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 400f)) }
                                return@detectHorizontalDragGestures
                            }
                            val toRight = total > 0f
                            val commit = travel >= action || (travel >= width * 0.2f && abs(v) >= flingPx && (v > 0) == toRight)
                            scope.launch {
                                if (commit && toRight && !muted) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    playNextFromQueue(context, player, row, say)
                                    offset.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 400f))
                                } else if (commit && toRight && muted) {
                                    say(context.getString(if (playing) R.string.look_queue_playing_now else R.string.look_queue_already_next), null, null)
                                    offset.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 400f))
                                } else if (commit && !toRight) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    offset.animateTo(-width, tween(150, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)))
                                    removeFromQueue(context, player, row, say)
                                    delay(450)
                                    offset.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 400f))
                                } else {
                                    offset.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 400f))
                                }
                            }
                            armed = false
                        },
                        onDragCancel = { scope.launch { offset.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 400f)) } },
                    ) { change, dx ->
                        tracker.addPosition(change.uptimeMillis, change.position)
                        change.consume()
                        total += dx
                        val sign = if (total >= 0f) 1f else -1f
                        val t = abs(total)
                        val shown =
                            when {
                                locked -> rubber(t) * sign
                                total > 0f && muted -> rubber(t)
                                t <= action -> total
                                else -> (action + (t - action) * 0.35f).coerceAtMost(width * 0.70f) * sign
                            }
                        scope.launch { offset.snapTo(shown) }
                        if (locked) {
                            if (!ticked && t >= width * 0.2f) {
                                ticked = true
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            }
                        } else {
                            val nowArmed = t >= action && !(total > 0f && muted)
                            if (nowArmed && !armed) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            armed = nowArmed
                        }
                    }
                }
                .padding(start = 18.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val request = remember(row.item.mediaMetadata.artworkUri) { ImageRequest.Builder(context).data(row.item.mediaMetadata.artworkUri).size(132).build() }
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(c.surfaceHigh)) {
                AsyncImage(request, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (played) 0.55f else 1f })
                if (playing) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)))
                    // the bars move only while the song plays and the performance mode allows motion; still otherwise
                    com.auvalys.music.ui.components.PlayingBars(
                        Modifier.align(Alignment.Center),
                        barWidth = 3.dp,
                        height = 14.dp,
                        gap = 2.5.dp,
                        color = Color.White,
                        playing = player.isPlaying && !PopMotion.simple && sheetShown.value,
                    )
                }
            }
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp)) {
                Text(row.item.titleText, style = Au.type.item, color = if (played) c.muted else c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(row.item.artistText, style = Au.type.small, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    val dur = row.item.mediaMetadata.extras?.getInt(ItemExtras.DURATION) ?: 0
                    if (dur > 0) Text(" · " + formatTime(dur * 1000L), style = Au.type.small.copy(fontFeatureSettings = "tnum"), color = c.muted, maxLines = 1)
                }
            }
            if (selecting) {
                Box(Modifier.width(48.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    val ring by animateColorAsState(if (selected) c.accent else c.faint, tween(160), label = "ring")
                    Box(
                        Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(if (selected) c.accent else Color.Transparent)
                            .border(1.5.dp, ring, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) Icon(AuIcons.Check, null, tint = c.onAccent, modifier = Modifier.size(16.dp))
                    }
                }
            } else {
                Box(
                    Modifier
                        .width(44.dp)
                        .fillMaxHeight()
                        .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onMenu)
                        .semantics { contentDescription = context.getString(R.string.look_more) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AuIcons.More, null, tint = c.muted, modifier = Modifier.size(20.dp))
                }
                if (!locked) {
                    Box(
                        Modifier
                            .width(44.dp)
                            .fillMaxHeight()
                            .then(handle)
                            .semantics { contentDescription = context.getString(R.string.look_reorder) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AuIcons.Drag, null, tint = c.faint, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }
}

/** A "Mirip dengan ini" row: cover, title, artists, Play next and Add to queue; long-press opens the item menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SuggestionRow(item: MediaItem, onNext: () -> Unit, onQueue: () -> Unit, onMenu: () -> Unit) {
    val c = Au.colors
    Row(
        Modifier.fillMaxWidth().height(64.dp).combinedClickable(onClick = {}, onLongClick = onMenu).padding(start = 18.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(item.mediaMetadata.artworkUri, null, contentScale = ContentScale.Crop, modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(c.surfaceHigh))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(item.titleText, style = Au.type.item, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.artistText, style = Au.type.small, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onNext) { Icon(AuIcons.PlaylistPlay, stringResource(R.string.play_next), tint = c.muted, modifier = Modifier.size(22.dp)) }
        IconButton(onClick = onQueue) { Icon(AuIcons.QueueAdd, stringResource(R.string.add_to_queue), tint = c.muted, modifier = Modifier.size(22.dp)) }
    }
}

private fun playNextFromQueue(context: android.content.Context, player: PlayerConnection, row: QueueRow, say: QueueSay) {
    val cur = player.index
    if (row.index == cur) return
    val undo = player.uiPlayNextFromQueue(row.index)
    if (undo != null) say(context.getString(R.string.look_queue_moved_next), context.getString(R.string.look_undo), undo)
    else say(context.getString(R.string.look_queue_moved_next), null, null)
}

/** Removes any row; the playing song is skipped first (to the next one, or the previous one at the end). */
private fun removeFromQueue(context: android.content.Context, player: PlayerConnection, row: QueueRow, say: QueueSay) {
    val undo = (if (row.index == player.index) player.uiRemovePlaying() else player.uiRemove(row.index, row.item)) ?: return
    say(context.getString(R.string.core_queue_removed_title, row.item.titleText), context.getString(R.string.look_undo), undo)
}

/** The selection bar (7C.6): close, "N dipilih", delete, and the menu (select all, play, shuffle, add to queue, like). */
@Composable
private fun SelectionBar(player: PlayerConnection, graph: AppGraph, rows: List<QueueRow>, selection: Set<Int>, onSelection: (Set<Int>) -> Unit) {
    val c = Au.colors
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        QueueRoundButton(AuIcons.Close, stringResource(R.string.close)) { onSelection(emptySet()) }
        Text(context.getString(R.string.look_selected_n, selection.size), style = Au.type.item, color = c.text, modifier = Modifier.weight(1f).padding(start = 4.dp))
        QueueRoundButton(
            AuIcons.Trash,
            stringResource(R.string.look_queue_remove),
            enabled = selection.isNotEmpty(),
        ) {
            val byIndex = rows.associateBy { it.index }
            selection.sortedDescending().forEach { i -> byIndex[i]?.let { r -> player.uiRemove(r.index, r.item) } }
            onSelection(emptySet())
        }
        Box {
            QueueRoundButton(AuIcons.MoreHoriz, stringResource(R.string.look_more)) { menu = true }
            val items = rows.filter { it.index in selection }.map { it.item }
            com.auvalys.music.ui.theme.AuPullDown(menu, onDismiss = { menu = false }) {
                val all = selection.size == rows.size
                com.auvalys.music.ui.theme.AuMenuItem(
                    stringResource(R.string.look_select_all),
                    onClick = { onSelection(if (all) emptySet() else rows.map { it.index }.toSet()) },
                    checked = all,
                    radio = false,
                )
                com.auvalys.music.ui.theme.MenuSectionBreak()
                MenuRow(AuIcons.Play, R.string.look_play_selection, enabled = items.isNotEmpty()) {
                    menu = false
                    player.playItems(items, 0, title = context.getString(R.string.look_selection_title), shuffle = false)
                    onSelection(emptySet())
                }
                MenuRow(AuIcons.Shuffle, R.string.shuffle, enabled = items.isNotEmpty()) {
                    menu = false
                    player.playItems(items, 0, title = context.getString(R.string.look_selection_title), shuffle = true)
                    onSelection(emptySet())
                }
                MenuRow(AuIcons.Queue, R.string.add_to_queue, enabled = items.isNotEmpty()) {
                    menu = false
                    player.addToQueueItems(items)
                    onSelection(emptySet())
                }
                MenuRow(AuIcons.Heart, R.string.look_like_all, enabled = items.isNotEmpty()) {
                    menu = false
                    items.forEach { toggleLike(graph, it, true) }
                    onSelection(emptySet())
                }
                MenuRow(AuIcons.HeartFilled, R.string.look_unlike_all, enabled = items.isNotEmpty()) {
                    menu = false
                    items.forEach { toggleLike(graph, it, false) }
                    onSelection(emptySet())
                }
            }
        }
    }
}

/** A row of the player's and the queue's menus: the iOS menu row (label left, icon right). */
@Composable
internal fun MenuRow(icon: ImageVector, label: Int, enabled: Boolean = true, subtitle: String? = null, destructive: Boolean = false, onClick: () -> Unit) {
    com.auvalys.music.ui.theme.AuMenuItem(stringResource(label), onClick = onClick, icon = icon, subtitle = subtitle, enabled = enabled, destructive = destructive)
}

/** The menu of one queue row. */
@Composable
private fun QueueItemMenu(player: PlayerConnection, graph: AppGraph, row: QueueRow, onDismiss: () -> Unit, open: (Route) -> Unit) {
    val context = LocalContext.current
    val say = LocalQueueSay.current
    val c = Au.colors
    val item = row.item
    val playing = row.index == player.index
    com.auvalys.music.ui.theme.AuPopupMenu(onDismiss = onDismiss, header = {
        val lifted = com.auvalys.music.ui.theme.LocalMenuHeaderMode.current == com.auvalys.music.ui.theme.MenuHeaderMode.LIFTED
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(item.mediaMetadata.artworkUri, null, contentScale = ContentScale.Crop, modifier = Modifier.size(if (lifted) 56.dp else 40.dp).clip(RoundedCornerShape(if (lifted) 8.dp else 6.dp)).background(c.surfaceHigh))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(item.titleText, style = Au.type.item.copy(fontSize = if (lifted) 17.sp else 15.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.artistText, style = com.auvalys.music.ui.theme.PopType.itemSub(), color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val liked = rememberLiked(graph, item)
            RoundIcon(if (liked) AuIcons.HeartFilled else AuIcons.Heart, stringResource(R.string.look_like), if (liked) IosPop.red(c.dark) else c.text, 22.dp, 44.dp) { toggleLike(graph, item, !liked) }
        }
    }) {
        if (!item.isLocal) {
            MenuRow(AuIcons.Radio, R.string.look_start_radio) {
                onDismiss()
                player.uiStartRadio(item)
                if (playing) say(context.getString(R.string.look_starting_radio), null, null)
            }
        }
        if (!playing) {
            MenuRow(AuIcons.PlaylistPlay, R.string.play_next) { onDismiss(); playNextFromQueue(context, player, row, say) }
            MenuRow(AuIcons.Trash, R.string.look_queue_remove, destructive = true) { onDismiss(); removeFromQueue(context, player, row, say) }
        }
        item.mediaMetadata.extras?.getString(ItemExtras.ARTIST_ID)?.let { id ->
            MenuRow(AuIcons.Artist, R.string.go_to_artist) { onDismiss(); open(Route.Artist(id)) }
        }
        item.mediaMetadata.extras?.getString(ItemExtras.ALBUM_ID)?.let { id ->
            MenuRow(AuIcons.Album, R.string.go_to_album) { onDismiss(); open(Route.Album(id)) }
        }
        if (!item.isLocal) {
            MenuRow(AuIcons.Share, R.string.look_share) {
                onDismiss()
                shareSong(context, item)
            }
        }
        if (ItemMenus.available) {
            MenuRow(AuIcons.MoreHoriz, R.string.look_more_actions) {
                onDismiss()
                ItemMenus.open(item.toTrack())
            }
        }
    }
}

/**
 * The queue's messages (7C.11): centred above the queue's bottom bar, one at a time, 4 s; the banner of the app's
 * messages (20 dp corners; Kaca #1C1C1E at 92 % with a 0.5 dp white 14 % border, Datar surface-high with a 1 dp ink 8 %
 * border), sliding up half its height (spring 0.85 / 420) and down in 160 ms.
 */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.QueueMessageHost(message: QueueMessage?, onDismiss: () -> Unit) {
    val c = Au.colors
    val glass = Au.look.glass
    val ios = Au.look.iosMotion
    AnimatedVisibility(
        message != null,
        modifier = Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically(spring(dampingRatio = if (ios) 0.68f else 0.85f, stiffness = 420f)) { it / 2 } + fadeIn(tween(160)),
        exit = slideOutVertically(tween(160)) { it / 2 } + fadeOut(tween(140)),
    ) {
        val shown = remember { mutableStateOf(message) }
        if (message != null) shown.value = message
        val m = shown.value ?: return@AnimatedVisibility
        val bg = if (glass) Color(0xFF1C1C1E).copy(alpha = 0.92f) else c.surfaceHigh
        val ink = if (glass) Color.White else c.text
        val border = if (glass) Color.White.copy(alpha = 0.14f) else c.text.copy(alpha = 0.08f)
        val shape = RoundedCornerShape(20.dp)
        Row(
            Modifier
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(shape)
                .background(bg)
                .border(if (glass) 0.5.dp else 1.dp, border, shape)
                .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(m.text, style = Au.type.small.copy(fontSize = 15.sp), color = ink, modifier = Modifier.weight(1f).padding(vertical = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (m.action != null) {
                Text(
                    m.action,
                    style = Au.type.button.copy(fontWeight = FontWeight.Bold),
                    color = ink,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { onDismiss(); m.onAction?.invoke() }.padding(12.dp),
                )
            }
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(50)).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                Icon(AuIcons.Close, null, tint = ink.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
            }
        }
    }
}
