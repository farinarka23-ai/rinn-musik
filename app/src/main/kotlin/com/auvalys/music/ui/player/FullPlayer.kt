package com.auvalys.music.ui.player

import com.auvalys.music.ui.components.Lux
import com.auvalys.music.ui.components.goldEdge
import com.auvalys.music.ui.components.goldFill
import android.content.Intent
import android.content.res.Configuration
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.LocalPlayerSheet
import com.auvalys.music.core.feature.PlayerSheetView
import com.auvalys.music.core.feature.PlayerSlots
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.feature.appearance.SliderStyle
import com.auvalys.music.graph
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.findActivity
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.MenuAnchor
import com.auvalys.music.ui.theme.GlassKind
import com.auvalys.music.ui.theme.glass
import com.auvalys.music.ui.theme.iconSquash
import com.auvalys.music.ui.theme.pressScale
import com.auvalys.music.ui.theme.smoothstep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged

/** Colours of the player's content: the theme ink tokens (7B.2), never contrast-computed. */
internal class PlayerInk(val ink: Color, val sub: Color, val rest: Color, val button: Color, val onButton: Color)

/** Elapsed / remaining time as m:ss, h:mm:ss or d:hh:mm:ss. */
internal fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val d = total / 86400
    val h = (total % 86400) / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return when {
        d > 0 -> "%d:%02d:%02d:%02d".format(d, h, m, s)
        h > 0 -> "%d:%02d:%02d".format(h, m, s)
        else -> "%d:%02d".format(m, s)
    }
}

/** The ink set of the player: ink, text-2, the divider, the primary (= ink in Netral) and on-primary. */
@Composable
internal fun playerInk(): PlayerInk {
    val c = Au.colors
    return PlayerInk(c.text, c.muted, c.line, c.accent, c.onAccent)
}

/**
 * The full-screen player content (spec 7B) inside the sheet: cover area (full-bleed or card) or lyrics, title block,
 * small lyric line, seek bar, times, transport, volume row and the dock (the collapsed queue sheet). The background is
 * [PlayerBackgroundLayer], drawn by the host behind the sheet. Every part that does not take the vertical drag itself
 * drags the sheet.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FullPlayer(
    player: PlayerConnection,
    graph: AppGraph,
    sheet: PlayerSheetState,
    open: (Route) -> Unit,
    onCollapse: () -> Unit,
) {
    val item = player.current
    val context = LocalContext.current
    val prefs = graph.prefs
    val glass = Au.look.glass
    val config = LocalConfiguration.current
    val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val density = LocalDensity.current

    val hideThumb by prefs.state(LookPrefs.HideThumbnail)
    val fullCoverPref by prefs.state(LookPrefs.FullScreenCover)
    val sliderStyle by prefs.state(LookPrefs.Slider)
    val keepOn by prefs.state(LookPrefs.KeepScreenOn)
    val hideStatusInFull by prefs.state(com.auvalys.music.feature.lyrics.LyricsPrefs.HideStatusBar)

    // the cover <-> lyrics motion (7D.2): the wanted state, its progress and the flying picture
    val morph = remember { LyricsMorph() }
    val showLyrics = morph.open
    // the three-dot menu (7B.18): the app's iOS pull-down menu, opened below the button
    var showMenu by remember { mutableStateOf(false) }
    var menuAnchor by remember { mutableStateOf<MenuAnchor?>(null) }
    val queue = rememberQueueSheet()
    val lyricsSlot = PlayerSlots.lyrics
    // the cover keeps its look while the lyrics are open (it only flies away and back), so it is never built again
    val fullBleed = fullCoverPref && !hideThumb && !landscape
    val lyricsFull = showLyrics && LyricsBridge.fullscreen
    val ink = playerInk()

    sheet.flightAllowed = !landscape && !hideThumb && !showLyrics
    LyricsMorphEffects(morph, sheet, fullBleed)
    LaunchedEffect(showLyrics) { if (!showLyrics) LyricsBridge.fullscreen = false }
    // the player stays composed after closing (hidden): each opening still starts like a fresh one, with the cover
    // shown and the queue and menu closed
    val sheetView = LocalPlayerSheet.current
    LaunchedEffect(sheetView) {
        val hidden = sheetView?.hidden ?: return@LaunchedEffect
        snapshotFlow { hidden.value }.collect { h ->
            if (h) {
                morph.reset()
                showMenu = false
                queue.progress.snapTo(0f)
            }
        }
    }

    // Back, keep-screen-on and the hidden status bar follow the sheet in a scope of their own (a threshold of the sheet
    // must not recompose the whole player while it moves)
    SheetEffects(sheet, player, keepOn, lyricsFull && hideStatusInFull, blockBack = showMenu)
    // the menu is gone with the song and when the screen turns (the button it hangs from has moved)
    LaunchedEffect(item == null, landscape) { showMenu = false }
    val onMore: (MenuAnchor?) -> Unit = { a ->
        menuAnchor = a
        showMenu = true
    }

    val dragState = rememberDraggableState { d -> sheet.dragBy(-d) }
    val dockSpace by animateDpAsState(if (lyricsFull) 0.dp else 65.dp, label = "dock")
    val navInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }

    Box(
        Modifier
            .fillMaxSize()
            // the flying cover lands on the big cover's place inside this box
            .onPlaced { sheet.sheetCoords = it }
            // the open player takes every touch; vertical drags move the sheet
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .draggable(dragState, Orientation.Vertical, onDragStopped = { v -> sheet.release(-v) }),
    ) {
        if (landscape) {
            LandscapePlayer(player, graph, sheet, item, ink, sliderStyle, glass, hideThumb, showLyrics, lyricsSlot, open, onCollapse, onMore, { morph.toggle() })
        } else {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    CoverLayer(player, sheet, item, hideThumb, fullBleed, ink, morph)
                    if (lyricsSlot != null && com.auvalys.music.feature.performance.PerfHooks.lyricsComposed(showLyrics)) LyricsLayer(player, lyricsSlot, morph)
                }
                val panel = RoundedCornerShape(32.dp)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .background(ink.ink.copy(alpha = 0.06f), panel)
                        .goldEdge(panel)
                        .padding(top = 14.dp),
                ) {
                    Controls(player, graph, item, ink, sliderStyle, glass, showLyrics, lyricsFull, open, onCollapse, onMore = onMore, lyricsSlot != null, toggleLyrics = { morph.toggle() }, morph = morph)
                }
                Spacer(Modifier.height(dockSpace + if (lyricsFull) 0.dp else navInset))
            }
            // the cover flying between its place and the title row's small cover
            LyricsFlight(morph, sheet)
            // the status scrim and the header of the full-bleed cover stay above the flying picture
            if (fullBleed) FullBleedTop(player, item, ink, morph)
        }
        // the action bar; the queue sheet itself is drawn by the host above the player (QueueLayer)
        AnimatedVisibility(
            !lyricsFull,
            enter = slideInVertically { it } + fadeIn(),
            exit = shrinkVertically(shrinkTowards = Alignment.Top) + slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            QueueDock(
                state = queue,
                player = player,
                graph = graph,
                ink = ink,
                lyricsOpen = showLyrics,
                hasLyrics = lyricsSlot != null,
                onLyrics = { morph.toggle() },
                open = open,
            )
        }

        // sleep timer, tempo and sound style dialogs that the player's buttons open
        PlaybackDialogsHost(player)
        PlayerMenuHost(player, graph, item, showMenu, menuAnchor, onDismiss = { showMenu = false }, open = open)
    }
}

/**
 * The cover area as a layer of its own (portrait): always at its resting size (the lyrics' extra height is taken away
 * again), so the lyrics opening never measures it again; its picture hands over to the flying picture and the rest
 * fades (see [LyricsMorph]); not placed while the lyrics are fully open. Inside it the sheet looks "moving" while the
 * lyrics move or show (the animated cover pauses and fades with the picture, video mode's picture is made only at rest)
 * and "hidden" while they are fully open (the clip is parked, the video dropped, nothing ticks).
 */
@Composable
private fun CoverLayer(player: PlayerConnection, sheet: PlayerSheetState, item: MediaItem?, hideThumb: Boolean, fullBleed: Boolean, ink: PlayerInk, morph: LyricsMorph) {
    val inner = rememberCoverSheet(morph)
    val gone = remember(morph) { derivedStateOf { morph.open && morph.progress.value >= 1f } }
    androidx.compose.runtime.CompositionLocalProvider(LocalPlayerSheet provides inner) {
        Box(
            Modifier
                .fillMaxSize()
                .coverResting(morph)
                .placedUnless(gone)
                .graphicsLayer {
                    alpha = morph.coverChrome(morph.progress.value)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
        ) {
            CoverArea(player, sheet, item, hideThumb, fullBleed, ink, morph)
        }
    }
}

/** The sheet as the cover's parts see it while the lyrics move or show (see [CoverLayer]). */
@Composable
private fun rememberCoverSheet(morph: LyricsMorph): PlayerSheetView? {
    val outer = LocalPlayerSheet.current
    return remember(outer, morph) {
        outer?.let { o ->
            PlayerSheetView(
                // the animated cover reads this as "the sheet is leaving": hidden at once while the lyrics move or
                // show, and back with its short resume fade when the cover is at rest again
                progress = { if (morph.open || morph.progress.value > 0f) 0f else o.progress() },
                atRest = derivedStateOf { o.atRest.value && !morph.open && morph.progress.value <= 0f },
                hidden = derivedStateOf { o.hidden.value || (morph.open && morph.progress.value >= 1f) },
            )
        }
    }
}

/**
 * The status scrim and the header over the full-bleed cover (portrait), in a layer above the flying picture: the
 * picture takes the cover's place in the first frame of an opening and gives it back only at rest, so drawn below it
 * they vanished at once, came back half faded and, after a close, popped in when it ended. Here they stay on top and
 * fade with the rest of the cover's parts, both ways. At the top of the player, like the cover area.
 */
@Composable
private fun FullBleedTop(player: PlayerConnection, item: MediaItem?, ink: PlayerInk, morph: LyricsMorph) {
    if (rememberIssue(player) != null) return
    val inner = rememberCoverSheet(morph)
    val gone = remember(morph) { derivedStateOf { morph.open && morph.progress.value >= 1f } }
    androidx.compose.runtime.CompositionLocalProvider(LocalPlayerSheet provides inner) {
        Box(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
                .placedUnless(gone)
                .graphicsLayer {
                    alpha = morph.coverChrome(morph.progress.value)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
        ) {
            val aspect = morph.coverAspect
            if (aspect > 0f) StatusScrim(item?.mediaMetadata?.artworkUri?.toString(), aspect)
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
                Header(player, ink.ink, overCover = true)
            }
        }
    }
}

/** Far off the screen: where the hidden lyrics layer waits (no touches reach it). */
private const val OFF_SCREEN = 100_000f

/**
 * The lyrics view as a layer of its own (portrait): composed with the player and kept, hidden (moved off the screen,
 * transparent) while the cover shows, always at its resting size with the lyrics open (so it is not measured again when they open or close);
 * it rises 24 dp and fades in after the cover has made room (see [LyricsMorph]). From the very top of the sheet, 24 dp
 * sides, 12 dp free above the title row.
 */
@Composable
private fun LyricsLayer(player: PlayerConnection, slot: @Composable (PlayerConnection, Modifier) -> Unit, morph: LyricsMorph) {
    Box(
        Modifier
            .fillMaxSize()
            .lyricsResting(morph)
            .graphicsLayer {
                val p = morph.progress.value
                val a = morph.lyrics(p)
                alpha = a
                translationY = (1f - a) * LyricsMorph.RISE.toPx()
                // hidden: placed and drawn (its lines are recorded once, when they are built, not in the first frame
                // of an opening) but moved far off the screen, so it takes no touches; transparent, so nothing is
                // drawn on screen
                translationX = if (!morph.open && p <= 0f) OFF_SCREEN else 0f
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
    ) {
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).padding(horizontal = 24.dp).padding(bottom = 12.dp)) {
            slot(player, Modifier.fillMaxSize())
        }
    }
}

/**
 * Back collapses the player (lyrics stay open) and predictive back scrubs the sheet (7A.7); the screen stays on while
 * the setting is on, the player is fully open and music plays; lyrics full screen with "hide the status bar" hides it.
 */
@Composable
private fun SheetEffects(sheet: PlayerSheetState, player: PlayerConnection, keepOn: Boolean, hideStatusWanted: Boolean, blockBack: Boolean) {
    PredictiveBackHandler(enabled = sheet.expanded && !blockBack) { events ->
        val start = sheet.progress.value.coerceIn(0f, 1f)
        try {
            events.collect { e -> sheet.scrubBack(start, e.progress) }
            sheet.collapse()
        } catch (e: CancellationException) {
            sheet.expand()
            throw e
        }
    }
    val view = LocalView.current
    val expandedNow by remember { derivedStateOf { sheet.progress.value >= 0.999f } }
    val keep = keepOn && expandedNow && player.isPlaying
    DisposableEffect(keep) {
        view.keepScreenOn = keep
        onDispose { view.keepScreenOn = false }
    }
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    // landscape hides the status bar for the whole app (AppRoot.LandscapeStatusBar): this one must not show it on close
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val hideStatus = hideStatusWanted && expandedNow && !landscape
    DisposableEffect(hideStatus) {
        val window = activity?.window
        if (window != null && hideStatus) {
            val ctl = WindowCompat.getInsetsController(window, view)
            ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctl.hide(WindowInsetsCompat.Type.statusBars())
        }
        onDispose { if (window != null && hideStatus) WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.statusBars()) }
    }
}

/**
 * The player background (7B.3), drawn behind the sheet and not moving with it. Kaca: the page colour, then the cover
 * pre-blurred once on the CPU (48 px, 3 box passes of 7 px), centre-cropped and scaled 1.35x, cross-fading 600 ms,
 * under a vertical veil (dark or pure black: black 40 % -> 62 %; light: white 50 % -> 70 %); not drawn at 2 % progress
 * or less. Datar: the flat page colour. A feature's background slot replaces it.
 */
@Composable
fun PlayerBackgroundLayer(player: PlayerConnection, sheet: PlayerSheetState) {
    val c = Au.colors
    val glass = Au.look.glass
    val item = player.current
    val slot = PlayerSlots.background
    Box(Modifier.fillMaxSize().background(c.background)) {
        if (slot != null) {
            slot(item, Modifier.fillMaxSize())
            return@Box
        }
        if (!glass) return@Box
        // the picture is ready before the cover layer shows, so it does not pop in
        val url = item?.mediaMetadata?.artworkUri?.toString()
        val blurred = rememberBlurredCover(url)
        // not drawn at 2 % of the travel or less (a layer at alpha 0 draws nothing; it is not built again either)
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (sheet.progress.value > 0.02f) 1f else 0f }) {
            if (blurred != null) {
                Crossfade(blurred, animationSpec = tween(600), label = "bg") { bmp ->
                    Image(
                        bmp,
                        null,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.Medium,
                        modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = 1.35f; scaleY = 1.35f },
                    )
                }
            }
            val veil =
                if (c.dark) listOf(Color.Black.copy(alpha = 0.40f), Color.Black.copy(alpha = 0.62f))
                else listOf(Color.White.copy(alpha = 0.50f), Color.White.copy(alpha = 0.70f))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(veil)))
        }
    }
}

/** The 8-stop eased black scrim over the top of the full-bleed cover (peak 0.16 + 0.49 x the top's luminance). */
@Composable
private fun StatusScrim(url: String?, aspect: Float) {
    val l = rememberTopLuminance(url, aspect) ?: 0.35f
    val peak by animateFloatAsState(0.16f + 0.49f * l, tween(300), label = "scrim")
    Box(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                val stops = Array(8) { i -> i / 7f to Color.Black.copy(alpha = peak * (1f - i / 7f).let { it * kotlin.math.sqrt(it) }) }
                drawRect(Brush.verticalGradient(*stops))
            }
            .windowInsetsPadding(WindowInsets.statusBars)
            .height(72.dp),
    )
}

/** "Sedang diputar" and the queue or album title (7B.6); white with a soft shadow over the full-bleed cover. */
@Composable
private fun Header(player: PlayerConnection, ink: Color, overCover: Boolean) {
    val item = player.current
    val from =
        remember(item?.mediaId, player.queueTitle) {
            player.queueTitle?.takeIf { it.isNotBlank() } ?: item?.mediaMetadata?.albumTitle?.toString()
        }
    val color = if (overCover) Color.White else ink
    // no marquee runs while the player is hidden
    val hidden = LocalPlayerSheet.current?.hidden?.value == true
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 12.dp)) {
        Text(stringResource(R.string.now_playing), style = Au.type.chip, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!from.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                from,
                style =
                    Au.type.pageTitle.copy(
                        fontStyle = FontStyle.Italic,
                        shadow = if (overCover) Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 1f), 6f) else null,
                    ),
                color = color,
                maxLines = 1,
                modifier = if (hidden) Modifier else Modifier.basicMarquee(),
            )
        }
    }
}

/**
 * The cover area (7B.5): full-bleed (full width x the whole area, square corners, smoothstep bottom fade, the status
 * scrim and the white header over it) or the card (32 dp Kaca card with a 28 dp black 45 % shadow and a glass rim; Datar
 * framed print). Swiping changes the song (play order, one page per fling), double tap seeks 5 s, the Audio | Video
 * pill sits at the bottom centre, the error view replaces everything when playback failed.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CoverArea(player: PlayerConnection, sheet: PlayerSheetState, item: MediaItem?, hideThumb: Boolean, fullBleed: Boolean, ink: PlayerInk, morph: LyricsMorph) {
    val issue = rememberIssue(player)
    // the picture flies to the lyrics only when there is one on screen
    androidx.compose.runtime.SideEffect { morph.flightAllowed = !hideThumb && issue == null }
    if (issue != null) {
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
            PlaybackErrorView(player, issue, ink, Modifier.fillMaxSize().padding(32.dp))
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val aspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 1f
        if (fullBleed) {
            CoverPager(player, sheet, item, hideThumb, fullBleed = true, side = null, morph = morph)
            // the status scrim and the header over this cover are drawn above the flying picture (FullBleedTop)
            androidx.compose.runtime.SideEffect { morph.coverAspect = aspect }
            VideoPill(player, overCover = false, modifier = Modifier.align(Alignment.BottomCenter))
        } else {
            Column(Modifier.fillMaxSize()) {
                Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
                Header(player, ink.ink, overCover = false)
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val side = minOf(maxWidth - 40.dp, maxHeight - 8.dp).coerceAtLeast(0.dp)
                    CoverPager(player, sheet, item, hideThumb, fullBleed = false, side = side, morph = morph)
                    if (!hideThumb) VideoPill(player, overCover = true, modifier = Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }
}

/** The opening scale of the big cover: 0.94 -> 1 between progress 0.04 and 0.60 (iOS motion: from 0.88 with an overshoot). */
private fun coverReveal(p: Float, ios: Boolean): Float {
    val t = ((p - 0.04f) / 0.56f).coerceIn(0f, 1f)
    if (!ios) return 0.94f + 0.06f * smoothstep(t)
    val u = t - 1f
    return 0.88f + 0.12f * (1f + 3f * u * u * u + 2f * u * u)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CoverPager(player: PlayerConnection, sheet: PlayerSheetState, item: MediaItem?, hideThumb: Boolean, fullBleed: Boolean, side: Dp?, morph: LyricsMorph? = null) {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val swipeOn by prefs.state(LookPrefs.SwipeSong)
    val glass = Au.look.glass
    val ios = Au.look.iosMotion
    val c = Au.colors
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val order = player.uiPlayOrder().filter { it in player.queue.indices }.ifEmpty { listOf(player.index.coerceAtLeast(0)) }
    val currentPage = order.indexOf(player.index).coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = currentPage) { order.size.coerceAtLeast(1) }
    // the swipe works only while the sheet is fully open: until then a parent takes every horizontal scroll from the
    // pager (no recomposition when the sheet passes full open)
    val holdWhileMoving =
        remember(sheet) {
            val open = derivedStateOf { sheet.progress.value >= 0.999f }
            object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): Offset =
                    if (open.value) Offset.Zero else Offset(available.x, 0f)

                override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity =
                    if (open.value) androidx.compose.ui.unit.Velocity.Zero else androidx.compose.ui.unit.Velocity(available.x, 0f)
            }
        }

    // follow the player: animate to a neighbour, jump further
    val sheetView = LocalPlayerSheet.current
    LaunchedEffect(currentPage, order.size) {
        if (pager.currentPage != currentPage && !pager.isScrollInProgress) {
            // while the player is hidden it jumps (no frames for a page nobody sees)
            val hidden = sheetView?.hidden?.value == true
            if (!hidden && kotlin.math.abs(pager.currentPage - currentPage) == 1) pager.animateScrollToPage(currentPage) else pager.scrollToPage(currentPage)
        }
    }
    // a swipe that comes to rest on another cover skips there
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.distinctUntilChanged().collect { page ->
            val target = player.uiPlayOrder().getOrNull(page) ?: return@collect
            if (target != player.index && target in player.queue.indices) player.skipTo(target)
        }
    }

    var bubble by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    LaunchedEffect(bubble) { if (bubble != null) { delay(1000); bubble = null } }
    val cardRadius = if (glass) 32.dp else 12.dp

    // the cover boxes of the pages on screen; the flying cover lands on the current one (7A.5)
    val placed = remember { HashMap<Int, androidx.compose.ui.layout.LayoutCoordinates>() }
    val pageNow = androidx.compose.runtime.rememberUpdatedState(currentPage)
    DisposableEffect(sheet) {
        val lookup = { placed[pageNow.value] }
        sheet.coverAt = lookup
        onDispose { if (sheet.coverAt === lookup) sheet.coverAt = null }
    }
    androidx.compose.runtime.SideEffect {
        sheet.bigCoverRadiusPx = with(density) { (if (fullBleed) 0.dp else cardRadius).toPx() }
        // Datar: the picture sits inside the framed print's 12 dp mat
        sheet.bigCoverInsetPx = if (!fullBleed && !glass) with(density) { 12.dp.toPx() } else 0f
        sheet.bigCoverFullBleed = fullBleed
    }
    val fling = PagerDefaults.flingBehavior(state = pager, pagerSnapDistance = PagerSnapDistance.atMost(1))

    Box(Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pager,
            key = { i -> "${order.getOrNull(i)}:${player.queue.getOrNull(order.getOrNull(i) ?: -1)?.mediaId}" },
            userScrollEnabled = swipeOn,
            flingBehavior = fling,
            beyondViewportPageCount = 0,
            modifier = Modifier.fillMaxSize().nestedScroll(holdWhileMoving),
        ) { page ->
            val pageItem = order.getOrNull(page)?.let { player.queue.getOrNull(it) } ?: item
            val isCurrent = page == currentPage
            DisposableEffect(page) { onDispose { placed.remove(page) } }
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = { o ->
                                // a double tap on a side of the cover jumps 5 s back or forward
                                val left = (o.x < size.width / 2f) != rtl
                                val delta = if (left) -5_000L else 5_000L
                                val pos = (player.positionMs() + delta).coerceIn(0L, player.durationMs.coerceAtLeast(0L))
                                player.seekTo(pos)
                                bubble = 5 to left
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                val coverModifier =
                    // the flying cover's landing place: this box inside the sheet, before the opening scale
                    Modifier
                        .onPlaced { coords -> placed[page] = coords }
                        .then(if (side != null) Modifier.size(side) else Modifier.fillMaxSize())
                        .graphicsLayer {
                            val s = coverReveal(sheet.progress.value, ios)
                            scaleX = s
                            scaleY = s
                            // the flying cover takes over until the last 12 % of the travel
                            if (isCurrent) {
                                val u = sheet.progress.value.coerceIn(0f, 1f)
                                alpha = if (sheet.flying()) smoothstep((u - 0.88f) / 0.12f) else 1f
                            }
                        }
                if (fullBleed) {
                    CoverImage(player, pageItem, hideThumb, isCurrent, coverModifier.fadeBottom(), morph)
                } else if (glass) {
                    val rim =
                        if (c.dark) listOf(Color.White.copy(alpha = 0.48f), Color.White.copy(alpha = 0.05f), Color.White.copy(alpha = 0.05f), Color.White.copy(alpha = 0.22f))
                        else listOf(Color.White.copy(alpha = 0.95f), Color.White.copy(alpha = 0.25f), Color.White.copy(alpha = 0.25f), Color.White.copy(alpha = 0.65f))
                    val shape = RoundedCornerShape(32.dp)
                    CoverImage(
                        player,
                        pageItem,
                        hideThumb,
                        isCurrent,
                        coverModifier
                            .shadow(28.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.45f), spotColor = Color.Black.copy(alpha = 0.45f))
                            .clip(shape)
                            .drawWithContent {
                                drawContent()
                                drawRoundRect(
                                    Brush.linearGradient(rim, start = Offset.Zero, end = Offset(size.width, size.height)),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(32.dp.toPx()),
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()),
                                )
                            },
                        morph,
                    )
                } else {
                    // Datar: a framed print, surface-2 panel with a 12 dp mat and an ink 8 % sleeve 2 dp below
                    val panel = RoundedCornerShape(16.dp)
                    Box(
                        coverModifier
                            .drawBehind {
                                drawRoundRect(c.text.copy(alpha = 0.08f), topLeft = Offset(0f, 2.dp.toPx()), size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(16.dp.toPx()))
                            }
                            .clip(panel)
                            .background(c.surfaceHigh)
                            .padding(12.dp),
                    ) {
                        CoverImage(player, pageItem, hideThumb, isCurrent, Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)), morph)
                    }
                }
            }
        }
        // double-tap bubble, centred
        AnimatedVisibility(bubble != null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.Center)) {
            val shown = remember { mutableStateOf(bubble) }
            if (bubble != null) shown.value = bubble
            val (sec, left) = shown.value ?: (5 to true)
            val text = stringResource(if (left) R.string.core_seek_back else R.string.core_seek_forward, sec)
            Text(
                text,
                style = Au.type.item.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                color = c.text,
                modifier =
                    if (glass) Modifier.glass(RoundedCornerShape(16.dp), GlassKind.CONTROL).padding(horizontal = 12.dp, vertical = 8.dp)
                    else Modifier.clip(RoundedCornerShape(8.dp)).background(c.surfaceHigh).padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

/** The bottom fade of the full-bleed cover: opaque to 60 %, then a smoothstep fall to nothing (alpha mask, DstIn). */
internal fun Modifier.fadeBottom(): Modifier =
    this.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(
                0f to Color.Black,
                0.6f to Color.Black,
                0.667f to Color.Black.copy(alpha = 0.926f),
                0.733f to Color.Black.copy(alpha = 0.741f),
                0.8f to Color.Black.copy(alpha = 0.5f),
                0.867f to Color.Black.copy(alpha = 0.259f),
                0.933f to Color.Black.copy(alpha = 0.074f),
                1f to Color.Transparent,
            ),
            blendMode = BlendMode.DstIn,
        )
    }

/**
 * One cover picture: centre-cropped, settling from 1.03 to 1 in 220 ms when it changes, the loader cross-fading 180 ms;
 * the animated cover (or the video) over the current one; the logo card when the thumbnail is hidden.
 */
@Composable
private fun CoverImage(player: PlayerConnection, item: MediaItem?, hideThumb: Boolean, current: Boolean, modifier: Modifier, morph: LyricsMorph? = null) {
    val c = Au.colors
    val context = LocalContext.current
    Box(modifier) {
        if (hideThumb) {
            Box(Modifier.fillMaxSize().background(c.surfaceHigh), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_notification), null, tint = c.text.copy(alpha = 0.70f), modifier = Modifier.size(120.dp))
            }
            return@Box
        }
        val uri = item?.mediaMetadata?.artworkUri
        val settle = remember { Animatable(1f) }
        LaunchedEffect(uri) {
            settle.snapTo(1.03f)
            settle.animateTo(1f, tween(220))
        }
        val request = remember(uri) { ImageRequest.Builder(context).data(uri).crossfade(180).build() }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = settle.value
                scaleY = settle.value
                // the current picture (with the animated cover on it) hands over to the picture flying to the lyrics
                if (current && morph != null) {
                    alpha = morph.picture(morph.progress.value)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
            },
        ) {
            val artwork = PlayerSlots.artwork
            if (current && artwork != null) {
                artwork(item, Modifier.fillMaxSize())
            } else {
                AsyncImage(request, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            if (current) RestingVideoLayer(player, item)
        }
    }
}

/**
 * Video mode's picture over the current cover, made only once the sheet rests open (its player, stream lookup and
 * decoder never start while the sheet moves; the still cover shows meanwhile) and dropped while the player is hidden.
 */
@Composable
private fun RestingVideoLayer(player: PlayerConnection, item: MediaItem?) {
    val sheet = LocalPlayerSheet.current
    if (sheet?.hidden?.value == true) return
    val made = remember(item?.mediaId) { booleanArrayOf(false) }
    if (sheet == null || sheet.atRest.value) made[0] = true
    if (made[0]) VideoLayer(player, item, Modifier.fillMaxSize())
}

/** Title block, small lyric line, seek bar, times, transport and volume row (7B.4, 7B.7-7B.11). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColumnScope.Controls(
    player: PlayerConnection,
    graph: AppGraph,
    item: MediaItem?,
    ink: PlayerInk,
    sliderStyle: SliderStyle,
    glass: Boolean,
    showLyrics: Boolean,
    lyricsFull: Boolean,
    open: (Route) -> Unit,
    onCollapse: () -> Unit,
    onMore: (MenuAnchor?) -> Unit,
    hasLyrics: Boolean,
    toggleLyrics: () -> Unit,
    morph: LyricsMorph? = null,
    volume: Boolean = true,
) {
    TitleBlock(player, graph, item, ink, glass, showLyrics, open, onCollapse, onMore, morph)
    if (morph != null) {
        SmallLineSlot(player, morph, hasLyrics, toggleLyrics)
    } else {
        // small lyric line: 14 dp + 22 dp while shown, a 20 dp gap otherwise (the gap closes in 220 ms)
        if (!showLyrics && hasLyrics) PlayerSlots.lyricLine?.invoke(player, toggleLyrics, Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        val gap by animateDpAsState(if (!showLyrics && LyricsBridge.smallLineShown) 0.dp else 20.dp, tween(220), label = "gap")
        Spacer(Modifier.height(gap))
    }
    // seek bar and times
    val position = rememberPositionState(player, paused = LocalPlayerSheet.current?.hidden)
    var scrub by remember { mutableStateOf<Float?>(null) }
    val duration = player.durationMs
    PlayerSeekBar(
        progress = { if (duration > 0) position.value.toFloat() / duration else 0f },
        style = sliderStyle,
        glass = glass,
        played = if (glass) ink.ink else ink.button,
        unplayed = if (glass) Color.White.copy(alpha = 0.25f) else ink.rest,
        thumb = if (glass) Color.White else ink.button,
        enabled = duration > 0,
        onScrub = { f ->
            scrub = f
            LyricsBridge.scrubMs = f?.let { (it * duration).toLong() } ?: -1L
        },
        onSeek = { f ->
            player.seekTo((f * duration).toLong())
            scrub = null
            LyricsBridge.scrubMs = -1L
        },
        modifier = Modifier.padding(horizontal = 20.dp),
    )
    Spacer(Modifier.height(if (glass) 2.dp else 4.dp))
    Box(Modifier.fillMaxWidth().padding(horizontal = if (glass) 24.dp else 20.dp)) {
        val timeStyle =
            if (glass) Au.type.label.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")
            else Au.type.chip.copy(fontFeatureSettings = "tnum")
        val timeColor = if (glass) ink.ink.copy(alpha = 0.60f) else ink.sub
        Row(Modifier.fillMaxWidth()) { TimeTexts(position, { scrub }, duration, timeStyle, timeColor) }
        // the playing song's quality between the two times (it never changes the row's height)
        QualityLabel(player, duration, timeStyle, timeColor, timeColor.copy(alpha = timeColor.alpha * 0.4f), Modifier.matchParentSize())
    }
    Spacer(Modifier.height(16.dp))
    AnimatedVisibility(
        !lyricsFull,
        enter = slideInVertically { it } + fadeIn(),
        exit = shrinkVertically(shrinkTowards = Alignment.Top) + slideOutVertically { it } + fadeOut(),
    ) {
        Column {
            Transport(player, ink, glass)
            Spacer(Modifier.height(if (glass) 14.dp else 10.dp))
        }
    }
    if (volume) {
        VolumeRow(player, ink, ios = sliderStyle == SliderStyle.IOS)
        Spacer(Modifier.height(30.dp))
    }
}

/**
 * The small lyric line (14 dp + 22 dp while it shows, the 20 dp gap closing in 220 ms) and, with the lyrics open, the
 * 20 dp gap alone. The line stays composed while the lyrics are open: its place switches at once when they are asked
 * for, it is drawn where it was (moving with the title row) while it fades by 35 %, and it is not placed while the
 * lyrics are fully open. The difference of the two heights is how far the title row moves ([LyricsMorph.shiftPx]).
 */
@Composable
private fun SmallLineSlot(player: PlayerConnection, morph: LyricsMorph, hasLyrics: Boolean, toggleLyrics: () -> Unit) {
    val gap by animateDpAsState(if (LyricsBridge.smallLineShown) 0.dp else 20.dp, tween(220), label = "gap")
    val covered = remember(morph) { derivedStateOf { morph.open && morph.progress.value >= 1f } }
    androidx.compose.ui.layout.Layout(
        content = {
            Box(
                Modifier.graphicsLayer {
                    val p = morph.progress.value
                    alpha = morph.smallLine(p)
                    translationY = morph.shiftPx * (p - if (morph.open) 1f else 0f)
                },
            ) {
                if (hasLyrics) PlayerSlots.lyricLine?.invoke(player, toggleLyrics, Modifier.fillMaxWidth().padding(horizontal = 20.dp))
            }
            Spacer(Modifier.height(gap))
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0)
        val line = measurables[0].measure(loose)
        val space = measurables[1].measure(loose)
        val restingGap = 20.dp.roundToPx()
        val withCover = line.height + space.height
        val lyricsOpen = morph.open
        morph.shiftPx = (withCover - restingGap).toFloat()
        layout(constraints.maxWidth, if (lyricsOpen) restingGap else withCover) {
            if (!covered.value) line.place(0, 0)
            if (!lyricsOpen) space.place(0, line.height)
        }
    }
}

/**
 * The elapsed and remaining time under the seek bar. The position ticks ten times a second; only the two texts follow
 * it, and only when one of them shows a new second, so the player's controls are not recomposed on every tick.
 */
@Composable
private fun androidx.compose.foundation.layout.RowScope.TimeTexts(position: androidx.compose.runtime.State<Long>, scrub: () -> Float?, duration: Long, style: androidx.compose.ui.text.TextStyle, color: Color) {
    val texts by remember(duration) {
        derivedStateOf {
            val shown = scrub()?.let { (it * duration).toLong() } ?: position.value
            formatTime(shown) to (if (duration > 0) "-" + formatTime(duration - shown) else null)
        }
    }
    Text(texts.first, style = style, color = color)
    Spacer(Modifier.weight(1f))
    texts.second?.let { Text(it, style = style, color = color) }
}

/**
 * Title, artists, like and more (7B.7). Kaca: 20 sp Bold title, 16 sp Medium artists in ink 80 %, two 42 dp control
 * glass circles 8 dp apart. Datar: the album line above, 24 sp Bold title, 16 sp SemiBold artists in text-2, plain
 * 48 dp buttons. While the lyrics are open: a 56 dp cover at the start and Fullscreen / MoreHoriz buttons.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TitleBlock(
    player: PlayerConnection,
    graph: AppGraph,
    item: MediaItem?,
    ink: PlayerInk,
    glass: Boolean,
    showLyrics: Boolean,
    open: (Route) -> Unit,
    onCollapse: () -> Unit,
    onMore: (MenuAnchor?) -> Unit,
    morph: LyricsMorph? = null,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val prefs = graph.prefs
    val crop by prefs.state(LookPrefs.CropArt)
    val hideThumb by prefs.state(LookPrefs.HideThumbnail)
    val meta = item?.mediaMetadata
    val hidden = LocalPlayerSheet.current?.hidden?.value == true
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // with the lyrics motion: laid out for the wanted state at once, drawn where the motion is (the title row moves
    // down by the small line's place, the title text sideways by the small cover's place)
    val moving =
        if (morph == null) {
            Modifier
        } else {
            Modifier
                .onPlaced { morph.titleOuter = it }
                .graphicsLayer { translationY = morph.shiftPx * (morph.progress.value - if (morph.open) 1f else 0f) }
                .onPlaced { morph.titleInner = it }
        }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).then(moving)) {
        // "Dengar Bersama · N" while in a room (nothing otherwise); a tap opens the room
        com.auvalys.music.feature.live.LivePill(Modifier.padding(bottom = 6.dp), onOpen = open)
        if (!glass && !meta?.albumTitle.isNullOrBlank()) {
            Text(meta?.albumTitle.toString(), style = Au.type.chip, color = ink.button, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
        }
        Row(Modifier.fillMaxWidth().height(if (glass) 48.dp else 52.dp), verticalAlignment = Alignment.CenterVertically) {
            if (morph != null) {
                if (showLyrics) {
                    Box(
                        Modifier
                            .onPlaced {
                                morph.thumb = it
                                morph.thumbFresh = true
                            }
                            .graphicsLayer {
                                val p = morph.progress.value
                                alpha = morph.thumbAlpha(p)
                                val k = morph.thumbScale(p)
                                scaleX = k
                                scaleY = k
                            }
                            .size(56.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Au.colors.surfaceHigh),
                        contentAlignment = Alignment.Center,
                    ) { SmallCover(meta, hideThumb, crop, ink) }
                    Spacer(Modifier.width(12.dp))
                }
            } else {
                AnimatedContent(showLyrics, label = "lyricsThumb") { lyrics ->
                    if (lyrics) {
                        Row {
                            Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(Au.colors.surfaceHigh), contentAlignment = Alignment.Center) {
                                SmallCover(meta, hideThumb, crop, ink)
                            }
                            Spacer(Modifier.width(12.dp))
                        }
                    } else {
                        Spacer(Modifier.width(0.dp))
                    }
                }
            }
            val slide =
                if (morph == null) {
                    Modifier
                } else {
                    Modifier.graphicsLayer {
                        val side = LyricsMorph.THUMB_SPACE.toPx() * (morph.progress.value - if (morph.open) 1f else 0f)
                        translationX = if (rtl) -side else side
                    }
                }
            Column(Modifier.weight(1f).then(slide).padding(end = 12.dp)) {
                AnimatedContent(meta?.title?.toString().orEmpty(), transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "title") { title ->
                    Text(
                        title,
                        style = if (glass) Au.type.title.copy(fontWeight = FontWeight.Bold) else Au.type.playerHeadline,
                        color = ink.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier =
                            (if (hidden) Modifier else Modifier.basicMarquee(iterations = 1, initialDelayMillis = 3000, velocity = 30.dp))
                                .combinedClickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {
                                        meta?.extras?.getString(ItemExtras.ALBUM_ID)?.let { id ->
                                            onCollapse()
                                            open(Route.Album(id))
                                        }
                                    },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        copyText(context, "title", title)
                                        Toasts.show(context.getString(R.string.look_copied))
                                    },
                                ),
                    )
                }
                ArtistLine(item, ink, glass, onArtist = { id -> onCollapse(); open(Route.Artist(id)) })
            }
            if (morph != null) {
                TitleButtons(morph, showLyrics, cover = { if (item != null) LikeAndMore(graph, item, ink, glass, onMore) }, lyrics = { LyricsButtons(ink, player) })
            } else {
                AnimatedContent(showLyrics, label = "titleButtons") { lyrics ->
                    if (lyrics) {
                        LyricsButtons(ink, player)
                    } else if (item != null) {
                        LikeAndMore(graph, item, ink, glass, onMore)
                    } else {
                        Spacer(Modifier.width(0.dp))
                    }
                }
            }
        }
    }
}

/** The 56 dp cover of the title row while the lyrics show (Crop / Fit by the setting; the app icon when hidden). */
@Composable
private fun SmallCover(meta: androidx.media3.common.MediaMetadata?, hideThumb: Boolean, crop: Boolean, ink: PlayerInk) {
    if (hideThumb) {
        Icon(painterResource(R.drawable.ic_notification), null, tint = ink.sub, modifier = Modifier.size(32.dp))
    } else {
        AsyncImage(meta?.artworkUri, null, contentScale = if (crop) ContentScale.Crop else ContentScale.Fit, modifier = Modifier.fillMaxSize())
    }
}

/** Full screen and the lyrics menu, the title row's buttons while the lyrics show (a feature's tool first). */
@Composable
private fun LyricsButtons(ink: PlayerInk, player: PlayerConnection) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        PlayerSlots.lyricsTool?.invoke(player, ink.ink)
        IconButton(onClick = { LyricsBridge.fullscreen = !LyricsBridge.fullscreen }) {
            Icon(
                if (LyricsBridge.fullscreen) AuIcons.FullscreenExit else AuIcons.Fullscreen,
                stringResource(R.string.lyrics_fullscreen),
                tint = ink.ink,
                modifier = Modifier.size(24.dp),
            )
        }
        IconButton(onClick = { LyricsBridge.requestMenu() }, enabled = LyricsBridge.menuAvailable) {
            Icon(AuIcons.MoreHoriz, stringResource(R.string.lyrics_menu), tint = ink.ink.copy(alpha = if (LyricsBridge.menuAvailable) 1f else 0.38f), modifier = Modifier.size(24.dp))
        }
    }
}

/**
 * The title row's buttons with the lyrics motion: both sets stay composed and cross-fade (like / more out by 45 %,
 * full screen / menu in from 55 %, growing from 0.9); the row is as wide as the wanted set, the other one takes no
 * touches and is not placed at rest.
 */
@Composable
private fun TitleButtons(morph: LyricsMorph, lyricsWanted: Boolean, cover: @Composable () -> Unit, lyrics: @Composable () -> Unit) {
    val atCover = remember(morph) { derivedStateOf { !morph.open && morph.progress.value <= 0f } }
    val atLyrics = remember(morph) { derivedStateOf { morph.open && morph.progress.value >= 1f } }
    androidx.compose.ui.layout.Layout(
        content = {
            Box(
                Modifier
                    .graphicsLayer { alpha = morph.coverButtons(morph.progress.value) }
                    .blockTouches { morph.open },
            ) { cover() }
            Box(
                Modifier
                    .graphicsLayer {
                        val a = morph.lyricsButtons(morph.progress.value)
                        alpha = a
                        val k = 0.9f + 0.1f * a
                        scaleX = k
                        scaleY = k
                    }
                    .blockTouches { !morph.open },
            ) { lyrics() }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val a = measurables[0].measure(loose)
        val b = measurables[1].measure(loose)
        val w = if (lyricsWanted) b.width else a.width
        val h = maxOf(a.height, b.height)
        layout(w, h) {
            if (!atLyrics.value) a.placeRelative(w - a.width, (h - a.height) / 2)
            if (!atCover.value) b.placeRelative(w - b.width, (h - b.height) / 2)
        }
    }
}

@Composable
private fun LikeAndMore(graph: AppGraph, item: MediaItem, ink: PlayerInk, glass: Boolean, onMore: (MenuAnchor?) -> Unit) {
    // the bounds of the three-dot button on the screen: the menu opens from them
    val moreBox = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    val more: () -> Unit = {
        val c = moreBox[0]
        onMore(if (c != null && c.isAttached) c.positionOnScreen().let { tl -> MenuAnchor(tl.x, tl.y, tl.x + c.size.width, tl.y + c.size.height) } else null)
    }
    val liked = rememberLiked(graph, item)
    val pop = remember { Animatable(1f) }
    var wasLiked by remember(item.mediaId) { mutableStateOf(liked) }
    LaunchedEffect(liked) {
        if (liked && !wasLiked) {
            pop.animateTo(1.3f, tween(90))
            pop.animateTo(1f, spring(dampingRatio = 0.35f, stiffness = 500f))
        }
        wasLiked = liked
    }
    val heart = if (liked) AuIcons.HeartFilled else AuIcons.Heart
    val heartTint = if (liked) ink.button else ink.ink
    if (glass) {
        // the old pair ends 17 dp from the screen edge (centres 41 and 91 dp from it)
        Row(Modifier.offset(x = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassCircleButton(onClick = { toggleLike(graph, item, !liked) }) {
                Icon(heart, stringResource(R.string.look_like), tint = heartTint, modifier = Modifier.size(22.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value })
            }
            // measured on the old app: 48 dp circles whose centres sit 50 dp apart
            Spacer(Modifier.width(2.dp))
            GlassCircleButton(onClick = more, modifier = Modifier.onGloballyPositioned { moreBox[0] = it }) {
                Icon(AuIcons.More, stringResource(R.string.look_player_menu), tint = ink.ink, modifier = Modifier.size(22.dp))
            }
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { toggleLike(graph, item, !liked) }) {
                Icon(heart, stringResource(R.string.look_like), tint = heartTint, modifier = Modifier.size(26.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value })
            }
            IconButton(onClick = more, modifier = Modifier.onGloballyPositioned { moreBox[0] = it }) {
                Icon(AuIcons.More, stringResource(R.string.look_player_menu), tint = ink.ink, modifier = Modifier.size(24.dp))
            }
        }
    }
}

/** A 48 dp control-glass circle (press scale 0.9), as measured on the old player. */
@Composable
private fun GlassCircleButton(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(48.dp)
            .pressScale(interactions, normal = 0.9f)
            .iconSquash(interactions)
            .glass(CircleShape, GlassKind.CONTROL)
            .clip(CircleShape)
            .clickable(interactions, indication = ripple(), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArtistLine(item: MediaItem?, ink: PlayerInk, glass: Boolean, onArtist: (String) -> Unit) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val meta = item?.mediaMetadata ?: return
    val id = meta.extras?.getString(ItemExtras.ARTIST_ID)
    val hidden = LocalPlayerSheet.current?.hidden?.value == true
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (meta.extras?.getBoolean("explicit") == true) {
            Box(Modifier.size(18.dp).padding(end = 2.dp), contentAlignment = Alignment.Center) {
                Icon(AuIcons.Explicit, null, tint = ink.sub, modifier = Modifier.size(16.dp))
            }
        }
        Text(
            meta.artist?.toString().orEmpty(),
            style = if (glass) Au.type.item.copy(fontWeight = FontWeight.Medium) else Au.type.item,
            color = if (glass) ink.button.copy(alpha = 0.80f) else ink.sub,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                (if (hidden) Modifier else Modifier.basicMarquee(iterations = 1, initialDelayMillis = 3000, velocity = 30.dp))
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { id?.let(onArtist) },
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            copyText(context, "artists", meta.artist?.toString().orEmpty())
                            Toasts.show(context.getString(R.string.look_copied))
                        },
                    ),
        )
    }
}

/**
 * The transport row (7B.10): shuffle and repeat 26 dp in 48 dp, previous / next 42 dp in 64 dp circles, play 56 dp in
 * an unfilled 72 dp circle (Kaca); Datar 34 dp in 48 dp and a 76 dp ink square with 16 dp corners (38 dp glyph) under a
 * 1 dp rule. Off states in text-2, a 200 ms colour tween; spring press scales.
 */
@Composable
private fun Transport(player: PlayerConnection, ink: PlayerInk, glass: Boolean) {
    val ended = player.endedNow()
    val shuffleTint by animateColorAsState(if (player.shuffle) ink.button else ink.sub, tween(200), label = "shuffle")
    val repeatTint by animateColorAsState(if (player.repeatMode == androidx.media3.common.Player.REPEAT_MODE_OFF) ink.sub else ink.button, tween(200), label = "repeat")
    val canPrev = player.hasPreviousNow() || player.positionMs() > 3000
    val canNext = player.hasNextNow()
    Column(Modifier.fillMaxWidth()) {
        if (!glass) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(1.dp).background(ink.rest))
            Spacer(Modifier.height(8.dp))
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(84.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.goldEdge(CircleShape)) {
                TransportButton(AuIcons.Shuffle, stringResource(R.string.shuffle), shuffleTint, 22.dp, 44.dp, 0.92f) { player.toggleShuffle() }
            }
            TransportButton(AuIcons.Previous, stringResource(R.string.look_previous), ink.ink.copy(alpha = if (canPrev) 1f else 0.38f), if (glass) 42.dp else 34.dp, if (glass) 64.dp else 48.dp, if (glass) 0.86f else 0.92f) {
                player.previous()
            }
            val icon =
                when {
                    ended -> AuIcons.Replay
                    player.isPlaying -> AuIcons.Pause
                    else -> AuIcons.Play
                }
            val playPress = remember { MutableInteractionSource() }
            val shape = CircleShape
            Box(
                Modifier
                    .size(62.dp)
                    .pressScale(playPress, normal = if (glass) 0.88f else 0.92f)
                    .clip(shape)
                    .goldFill(shape)
                    .clickable(playPress, indication = ripple()) { player.playPauseOrReplay() },
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    icon,
                    transitionSpec = { (fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.8f)) togetherWith (fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.8f)) },
                    label = "play",
                ) { i ->
                    Icon(i, stringResource(R.string.look_play_pause), tint = Lux.OnGold, modifier = Modifier.size(30.dp))
                }
            }
            TransportButton(AuIcons.Next, stringResource(R.string.look_next), ink.ink.copy(alpha = if (canNext) 1f else 0.38f), if (glass) 42.dp else 34.dp, if (glass) 64.dp else 48.dp, if (glass) 0.86f else 0.92f) {
                val c = player.controller
                if (c != null && (c.playbackState == androidx.media3.common.Player.STATE_IDLE || c.playbackState == androidx.media3.common.Player.STATE_ENDED)) {
                    c.prepare()
                    c.seekToNext()
                    c.play()
                } else {
                    player.next()
                }
            }
            Box(Modifier.goldEdge(CircleShape)) {
                TransportButton(
                    if (player.repeatMode == androidx.media3.common.Player.REPEAT_MODE_ONE) AuIcons.RepeatOne else AuIcons.Repeat,
                    stringResource(R.string.look_repeat),
                    repeatTint,
                    22.dp,
                    44.dp,
                    0.92f,
                ) { player.cycleRepeat() }
            }
        }
    }
}

@Composable
private fun TransportButton(icon: ImageVector, label: String, tint: Color, iconSize: Dp, size: Dp, press: Float, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(size)
            .pressScale(interactions, normal = press)
            .iconSquash(interactions)
            .clip(CircleShape)
            .clickable(interactions, indication = ripple(bounded = false), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(iconSize))
    }
}

@Composable
internal fun RoundIcon(icon: ImageVector, label: String?, tint: Color, iconSize: Dp, size: Dp = 48.dp, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier.size(size).iconSquash(interactions).clip(CircleShape).clickable(interactions, indication = ripple(bounded = false), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/**
 * Landscape (7B.14): no full-bleed cover, no header; the cover (or the lyrics) on the left, the controls column on the
 * right (weight 1, 0.65 while the lyrics are open), vertically centred; the dock across the full width at the bottom.
 */
@Composable
private fun LandscapePlayer(
    player: PlayerConnection,
    graph: AppGraph,
    sheet: PlayerSheetState,
    item: MediaItem?,
    ink: PlayerInk,
    sliderStyle: SliderStyle,
    glass: Boolean,
    hideThumb: Boolean,
    showLyrics: Boolean,
    lyricsSlot: (@Composable (PlayerConnection, Modifier) -> Unit)?,
    open: (Route) -> Unit,
    onCollapse: () -> Unit,
    onMore: (MenuAnchor?) -> Unit,
    toggleLyrics: () -> Unit,
) {
    val density = LocalDensity.current
    val status = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val nav = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val vertical = maxOf(status, nav)
    // with the lyrics open the controls keep 0.8 of the lyrics' width (was 0.65: the song's title in the compact header
    // was cut to a few letters on a phone held sideways)
    val controlsWeight by animateFloatAsState(if (showLyrics) 0.8f else 1f, label = "weight")
    // a phone held sideways (under 480 dp tall) has no room for the volume row: it was squeezed into a bare bar without
    // its buttons; the phone's own volume keys do that job. Tablets keep it.
    val volume = LocalConfiguration.current.screenHeightDp >= 480
    Row(
        Modifier
            .fillMaxSize()
            // a camera cutout at either side is kept clear too, not only a sideways navigation bar
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal))
            .padding(top = vertical, bottom = vertical + 24.dp + 65.dp),
    ) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            AnimatedContent(showLyrics && lyricsSlot != null, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "landLyrics") { lyrics ->
                if (lyrics && lyricsSlot != null) {
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).padding(horizontal = 24.dp).padding(bottom = 12.dp)) { lyricsSlot(player, Modifier.fillMaxSize()) }
                } else {
                    val issue = rememberIssue(player)
                    if (issue != null) {
                        PlaybackErrorView(player, issue, ink, Modifier.fillMaxSize().padding(32.dp))
                    } else {
                        val side = (minOf(maxWidth, maxHeight) - 40.dp).coerceAtLeast(0.dp)
                        Box(Modifier.size(side + 40.dp), contentAlignment = Alignment.Center) {
                            CoverPager(player, sheet, item, hideThumb, fullBleed = false, side = side)
                        }
                    }
                }
            }
        }
        Column(Modifier.weight(controlsWeight).fillMaxHeight().padding(top = status)) {
            Spacer(Modifier.weight(1f))
            Controls(player, graph, item, ink, sliderStyle, glass, showLyrics, false, open, onCollapse, onMore, lyricsSlot != null, toggleLyrics, volume = volume)
            Spacer(Modifier.weight(1f))
        }
    }
}

/** Shares the song's YouTube Music link. */
internal fun shareSong(context: android.content.Context, item: MediaItem) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, item.watchLink())
    runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
