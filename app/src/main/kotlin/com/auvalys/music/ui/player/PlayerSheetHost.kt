package com.auvalys.music.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.LocalPlayerSheet
import com.auvalys.music.core.feature.PlayerSheetView
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.player.queue.QueueMotion
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.smoothstep
import kotlin.math.pow
import kotlin.math.roundToInt

/** Where the bottom chrome is, for the sheet's collapsed position. */
class SheetGeometry(
    /** The animated bar slot (80 / 68 dp, 0 without the bar). */
    val slot: State<Dp>,
    /** Fold progress of the Kaca bar (0..1.08). */
    val fold: State<Float>,
    /** Height of the folded pill (72 dp; slim 60). */
    val pill: Dp,
    /** At least 600 dp wide and landscape: a 500 dp capsule centred on the whole window, no fold. */
    val tablet: Boolean,
    /** Opening the player unfolds the bar (it stays unfolded after closing). */
    val onOpen: () -> Unit,
    /**
     * Room the pages leave at the start and end of the window (the side rail, with a camera cutout beside it, and a
     * cutout on the other side; landscape): the mini player is centred on the pages, not on the whole window. 0 without
     * the rail, so portrait is unchanged.
     */
    val pagesStart: Dp = 0.dp,
    val pagesEnd: Dp = 0.dp,
)

/**
 * The player sheet (spec 7A): a sheet box whose top edge is the top of the mini player when collapsed and the top of
 * the window when expanded, following the finger 1:1. Inside it the player is a card (beta 28, like iOS): background and
 * content scaled from the mini player's width (12 dp from each side) to the whole window around the top centre, all
 * corners rounded 32 dp (Datar 16) x (1 - p^3); the background fades in with smoothstep(p / 0.2), the content with
 * smoothstep((p - 0.08) / 0.42). The mini player rides on the top edge while fading ((1 - p / 0.45)^1.5).
 */
@Composable
fun PlayerSheetHost(
    player: PlayerConnection,
    graph: AppGraph,
    sheet: PlayerSheetState,
    geometry: SheetGeometry,
    open: (Route) -> Unit,
) {
    val c = Au.colors
    val glass = Au.look.glass
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    // keep the last song while the sheet sinks away after the queue emptied
    val current = player.current
    var shownItem by remember { mutableStateOf<MediaItem?>(current) }
    if (current != null) shownItem = current
    var present by remember { mutableStateOf(current != null) }
    LaunchedEffect(current != null) {
        if (current != null) {
            // b64: also when the sheet was left below its rest with `present` still true (a hide that started while
            // the song was briefly gone, then the song came back): before, nothing ever brought it up again
            if (!present || sheet.dismissed || sheet.progress.value < -0.001f) {
                present = true
                sheet.show()
            }
        } else if (present) {
            sheet.hide { if (player.current == null) present = false }
        }
    }
    if (!present && current == null) return
    val item = shownItem ?: return

    // for the slots inside the full player (the animated cover shows only while the sheet rests open; clocks and
    // marquees stand still while the player is hidden)
    val sheetView =
        remember(sheet) {
            PlayerSheetView(
                progress = { sheet.progress.value },
                atRest = derivedStateOf { sheet.progress.value >= 0.999f && !sheet.progress.isRunning },
                hidden = derivedStateOf { !(sheet.progress.value > 0.001f || sheet.prepared || sheet.lingering || sheet.progress.targetValue > 0f) },
            )
        }
    // the full player is composed at the first touch or opening and then kept: while the sheet rests collapsed it is
    // hidden (not placed, not drawn, nothing ticking), and the next opening starts on a finished page instead of
    // building the whole player in its first frames (7A.9 composed it anew at every opening)
    val kept = remember { booleanArrayOf(false) }
    // "Siapkan layar di latar" off (performance mode): not built ahead, and let go a while after a close
    val ahead = com.auvalys.music.feature.performance.PerfMode.current.prepareScreens
    // (read here, so letting the player go recomposes the host)
    val drops = remember { androidx.compose.runtime.mutableIntStateOf(0) }.also { it.intValue }
    // (once kept, "hidden" is not read here any more, so its changes do not recompose the host)
    if (!kept[0] && (!sheetView.hidden.value || (ahead && sheet.warm))) kept[0] = true
    val showFull = kept[0]
    if (ahead) WarmUpPlayer(sheet) else com.auvalys.music.feature.performance.PerfHooks.ReleaseHiddenPlayer(sheetView, kept, drops)
    // the mini player stays composed while the full player is open, only not placed (and its clock stands still), so
    // a closing does not build it again in its first frame
    val miniHidden = remember { derivedStateOf { sheet.progress.value >= 0.999f } }
    // the queue sheet: its action bar is in the player, the sheet itself over the player card (QueueLayer)
    val queue = remember { QueueSheetState() }
    val dark = c.dark

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val inset = WindowInsets.navigationBars.getBottom(density).toFloat()
        val insetLeft = WindowInsets.navigationBars.getLeft(density, LocalLayoutDirection.current).toFloat()
        val insetRight = WindowInsets.navigationBars.getRight(density, LocalLayoutDirection.current).toFloat()
        fun dp(v: Dp) = with(density) { v.toPx() }
        // collapsed height = inset + bar slot + 8 dp + the mini player's own height. That height grows from 64 dp to the
        // pill while the Kaca bar folds, so it has to be the measured one: with a fixed 64 the capsule ate the 8 dp gap
        // and sat on the navigation bar once the bar had folded.
        // one reading of the fold for the whole host (b62): the sheet's drop used to leave out the "!glass" the mini
        // player's own layout had, so in Datar the sheet could drop by foldDrop while the capsule stayed full width —
        // the mini player then sat on the bar instead of above it
        fun foldFraction(): Float = if (geometry.tablet || !glass) 0f else geometry.fold.value.coerceIn(0f, 1f)
        fun miniHeightPx(): Float = dp(64.dp) + (dp(geometry.pill) - dp(64.dp)) * foldFraction()
        fun collapsed(): Float = inset + dp(geometry.slot.value) + dp(8.dp) + miniHeightPx()
        sheet.heightPx = heightPx
        val coll = collapsed()
        sheet.collapsedPx = coll
        sheet.travelPx = (heightPx - coll).coerceAtLeast(1f)
        // the mini record is measured only while the sheet rests collapsed and the slot is not gliding
        val slotSettled by remember { derivedStateOf { geometry.slot.value.value.let { it == 0f || it == 68f || it == 80f } } }

        // ---- the sheet ----
        val foldDrop = with(density) { (8.dp + 32.dp + 6.dp + geometry.pill / 2 - (geometry.pill - 64.dp) / 2).toPx() }
        // the card starts as wide as the mini player (12 dp from each side) and grows to the whole window (beta 28)
        val cardStart = if (geometry.tablet) 1f else ((widthPx - dp(24.dp)) / widthPx).coerceIn(0.5f, 1f)
        val cardCorner = if (glass) 32.dp else 16.dp
        val statusTop = WindowInsets.statusBars.getTop(density).toFloat()
        // how deep the player sinks behind the open queue: only where the performance mode allows motion (Hemat: the
        // sheet only slides over a dimmed player)
        fun queueDepth(): Float = if (!QueueMotion.PLAYER_SINKS || com.auvalys.music.ui.theme.PopMotion.simple) 0f else QueueMotion.depth(queue.progress.value)
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = sheet.progress.value
                    val travel = (heightPx - collapsed()).coerceAtLeast(1f)
                    val pf = foldFraction()
                    translationY = (1f - p) * travel + foldDrop * pf * (1f - p.coerceIn(0f, 1f))
                },
        ) {
            if (showFull) {
                // behind the sunken player while the queue is open: black, like an iOS sheet stack (only at full open:
                // a closing player shows the pages again)
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = if (queueDepth() > 0.001f && sheet.progress.value >= 0.999f) 1f else 0f }
                        .background(Color.Black),
                )
                // the card: the player's background and content grow together out of the mini player's place, rounded
                // on all corners until the last part of the way (like an iOS card), then square at rest; behind the
                // open queue it sinks back a little (scale 0.94 from the top, its top under the status bar, 22 dp
                // corners), following the queue sheet
                Box(
                    Modifier
                        .fillMaxSize()
                        .placedUnless(sheetView.hidden)
                        .graphicsLayer {
                            val p = sheet.progress.value.coerceIn(0f, 1f)
                            val d = queueDepth()
                            val s = (cardStart + (1f - cardStart) * p) * (1f - QueueMotion.DEPTH_SCALE * d)
                            scaleX = s
                            scaleY = s
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
                            translationY = d * statusTop
                            val r = maxOf(cardCorner.toPx() * (1f - p * p * p), QueueMotion.DEPTH_CORNER_DP.dp.toPx() * d)
                            if ((p < 0.999f || d > 0.001f) && r > 0.5f) {
                                shape = RoundedCornerShape(r / s)
                                clip = true
                            } else {
                                shape = RectangleShape
                                clip = false
                            }
                        },
                ) {
                    // the background now moves with the card (before: a still layer fading in behind the sheet)
                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = smoothstep(sheet.progress.value / 0.2f) }) {
                        PlayerBackgroundLayer(player, sheet)
                    }
                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = smoothstep((sheet.progress.value - 0.08f) / 0.42f) }) {
                        CompositionLocalProvider(LocalPlayerSheet provides sheetView, LocalQueueSheet provides queue) {
                            FullPlayer(
                                player,
                                graph = graph,
                                sheet = sheet,
                                open = { route ->
                                    sheet.collapse()
                                    open(route)
                                },
                                onCollapse = { sheet.collapse() },
                            )
                        }
                    }
                    // the player dims behind the open queue (a layer at alpha 0 draws nothing)
                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = QueueMotion.dim(queue.progress.value, dark) }.background(Color.Black))
                }
                // the queue sheet over the player (after it, so its Back is asked first)
                QueueLayer(
                    queue,
                    player,
                    graph,
                    sheet,
                    open = { route ->
                        sheet.collapse()
                        open(route)
                    },
                )
            }
            run {
                val pill = dp(geometry.pill)
                MiniPlayer(
                    player,
                    item = item,
                    hooks =
                        MiniPlayerHooks(
                            onExpand = { sheet.expand() },
                            onSheetDrag = { dy -> sheet.dragBy(dy) },
                            onSheetRelease = { v -> sheet.release(v) },
                            onPrepare = { sheet.prepare() },
                            onPrepareCancel = { sheet.cancelPrepare() },
                            onRecordPlaced = { r -> if (sheet.atRestCollapsed && slotSettled) sheet.miniRecord = r },
                        ),
                    corner = foldCorner(geometry, glass),
                    modifier =
                        Modifier
                            .layout { measurable, _ ->
                                val pf = foldFraction()
                                val capH = dp(64.dp) + (pill - dp(64.dp)) * pf
                                val w: Float
                                val x: Float
                                val pagesStart = dp(geometry.pagesStart)
                                val pagesEnd = dp(geometry.pagesEnd)
                                if (geometry.tablet) {
                                    // centred on the pages next to the rail; 80 dp kept free on each side for the
                                    // floating buttons that sit beside it in the bottom corner (landscape)
                                    val pages = (widthPx - pagesStart - pagesEnd).coerceAtLeast(1f)
                                    val room = if (pagesStart > 0f) pages - dp(160.dp) else pages
                                    w = dp(500.dp).coerceAtMost(room).coerceAtLeast(minOf(dp(280.dp), pages))
                                    x = (if (rtl) pagesEnd else pagesStart) + (pages - w) / 2f
                                } else {
                                    val side = if (glass) dp(12.dp) else 0f
                                    val start = side + (dp(22.dp) + pill + dp(10.dp) - dp(12.dp)) * pf + (if (rtl) insetRight else insetLeft) + pagesStart
                                    val end = side + (dp(22.dp) - dp(12.dp)) * pf + (if (rtl) insetLeft else insetRight) + pagesEnd
                                    w = (widthPx - start - end).coerceAtLeast(1f)
                                    x = if (rtl) end else start
                                }
                                val placeable = measurable.measure(Constraints.fixed(w.roundToInt(), capH.roundToInt().coerceAtLeast(1)))
                                layout(placeable.width, placeable.height) { if (!miniHidden.value) placeable.place(x.roundToInt(), 0) }
                            }
                            .graphicsLayer {
                                val p = sheet.progress.value.coerceIn(0f, 1f)
                                alpha = (1f - p / 0.45f).coerceIn(0f, 1f).pow(1.5f)
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
                            },
                    // the flying copy covers the record exactly while it is in the air
                    recordAlpha = { if (sheet.flying()) 0f else 1f },
                    hidden = miniHidden,
                )
            }
        }
    }

    // opening the player unfolds the bar; it stays unfolded after closing
    LaunchedEffect(sheet) {
        snapshotFlow { sheet.progress.value > 0.001f }.collect { if (it) geometry.onOpen() }
    }
}

/**
 * The capsule corner (6.3.1): 24 dp at rest in Kaca; while the bar folds, round(26 + (pill / 2 - 26) x p) whole dp once
 * that passes 26, up to a full capsule (36 dp; slim 30). Recomposes only when the whole-dp value changes.
 */
@Composable
private fun foldCorner(geometry: SheetGeometry, glass: Boolean): Dp {
    if (!glass) return 16.dp
    // a capsule like the navigation bar at every height (owner, beta 28; before: 24 dp at rest): half of the 64 dp at
    // rest, half of the pill once the bar has folded
    val r by remember(geometry) {
        derivedStateOf {
            val p = if (geometry.tablet) 0f else geometry.fold.value.coerceIn(0f, 1f)
            (64f + (geometry.pill.value - 64f) * p) / 2f
        }
    }
    return r.dp
}
