package com.auvalys.music.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.animation.core.Animatable
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.core.util.Consumer
import androidx.core.view.WindowCompat
import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.Features
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.appearance.ContentPrefs
import com.auvalys.music.feature.appearance.DisplayStyle
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.feature.appearance.Shade
import com.auvalys.music.feature.appearance.ShadeLevels
import com.auvalys.music.feature.appearance.StartTab
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.components.ItemActions
import com.auvalys.music.ui.components.Splash
import com.auvalys.music.ui.components.ToastHost
import com.auvalys.music.ui.nav.Entry
import com.auvalys.music.ui.nav.MinimalTabBar
import com.auvalys.music.ui.nav.GlassTabBar
import com.auvalys.music.ui.nav.LocalNavigator
import com.auvalys.music.ui.nav.NavFold
import com.auvalys.music.ui.nav.PageHost
import com.auvalys.music.ui.nav.Navigator
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.nav.SideRail
import com.auvalys.music.ui.nav.RailWidth
import com.auvalys.music.ui.nav.TabGestures
import com.auvalys.music.ui.player.CoverSpin
import com.auvalys.music.ui.player.FlyingCover
import com.auvalys.music.ui.player.FullPlayer
import com.auvalys.music.ui.player.MiniPlayer
import com.auvalys.music.ui.player.MiniPlayerHooks
import com.auvalys.music.ui.player.PlayerSheetHost
import com.auvalys.music.ui.player.PlayerSheetState
import com.auvalys.music.ui.player.SheetGeometry
import com.auvalys.music.ui.player.uiDismiss
import com.auvalys.music.ui.player.uiPlayFrom
import com.auvalys.music.ui.screens.AlbumScreen
import com.auvalys.music.ui.screens.ArtistScreen
import com.auvalys.music.ui.screens.HomeScreen
import com.auvalys.music.ui.screens.PlaylistScreen
import com.auvalys.music.ui.screens.SearchScreen
import com.auvalys.music.ui.screens.ShelvesScreen
import com.auvalys.music.ui.settings.SettingsHub
import com.auvalys.music.ui.settings.TabPlaceholder
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.CoverColor
import com.auvalys.music.ui.theme.GlassDevice
import com.auvalys.music.ui.theme.GlassMaterial
import com.auvalys.music.ui.theme.Hsl
import com.auvalys.music.ui.theme.LocalBackdrop
import com.auvalys.music.ui.theme.rememberPowerSave
import com.auvalys.engine.YouTubeMusic
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Track
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/** Launcher shortcut actions (static shortcuts "Search" and "Library"). */
const val ACTION_OPEN_SEARCH = "com.auvalys.music.action.SEARCH"
const val ACTION_OPEN_LIBRARY = "com.auvalys.music.action.LIBRARY"

internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** Keeps the navigator across a configuration change (the activity is recreated, the view model store is kept). */
class NavKeeper : androidx.lifecycle.ViewModel() {
    var nav: Navigator? = null
}

/** A new navigator on the start tab: a launcher shortcut, else the "Tab awal" setting. */
private fun createNavigator(activity: Activity?, prefs: com.auvalys.music.core.settings.Prefs): Navigator {
    val fromShortcut =
        when (activity?.intent?.action) {
            ACTION_OPEN_SEARCH -> Navigator.TAB_SEARCH
            ACTION_OPEN_LIBRARY -> Navigator.TAB_LIBRARY
            else -> null
        }
    val start = fromShortcut ?: when (runCatching { prefs.now(LookPrefs.DefaultTab) }.getOrDefault(StartTab.HOME)) {
        StartTab.HOME -> Navigator.TAB_HOME
        StartTab.SEARCH -> Navigator.TAB_SEARCH
        StartTab.LIBRARY -> Navigator.TAB_LIBRARY
    }
    return Navigator(start)
}

/**
 * The app shell: pages with their transitions, the bottom bar (Glass or Flat) or side rail, the mini player and the
 * player sheet, item menus, pop-up messages, and the window-level settings (status bar icons, refresh rate,
 * app language below Android 13).
 */
@Composable
fun AppRoot(graph: AppGraph, player: PlayerConnection, onExit: () -> Unit) {
    val yt: YouTubeMusic = graph.youtube
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val prefs = graph.prefs
    ApplyLanguageBelow33(activity)

    // the navigator outlives the activity across a configuration change (dark mode, font size, language): the old app
    // kept the page you were on, so the back stacks and their pages' states are kept in the activity's view model store
    val keeper = remember(activity) { (activity as? androidx.activity.ComponentActivity)?.let { androidx.lifecycle.ViewModelProvider(it)[NavKeeper::class.java] } }
    val nav =
        remember {
            keeper?.nav ?: createNavigator(activity, prefs).also { keeper?.nav = it }
        }
    // shortcuts while the app is already open (singleTask)
    DisposableEffect(activity) {
        val listener =
            Consumer<Intent> { intent ->
                when (intent.action) {
                    ACTION_OPEN_SEARCH -> nav.select(Navigator.TAB_SEARCH)
                    ACTION_OPEN_LIBRARY -> nav.select(Navigator.TAB_LIBRARY)
                }
            }
        (activity as? ComponentActivity)?.addOnNewIntentListener(listener)
        onDispose { (activity as? ComponentActivity)?.removeOnNewIntentListener(listener) }
    }

    val scope = rememberCoroutineScope()
    val sheet = remember { PlayerSheetState(scope) }
    val saveable = rememberSaveableStateHolder()
    val c = Au.colors
    val look = Au.look
    val density = LocalDensity.current
    val fold = remember { NavFold(with(density) { 56.dp.toPx() }, with(density) { 28.dp.toPx() }) }

    val style by prefs.state(LookPrefs.Style)
    val slim by prefs.state(LookPrefs.SlimBar)
    val collapseBar by prefs.state(LookPrefs.CollapseNavBar)
    val shade by prefs.state(LookPrefs.ShadeEffect)
    val highRefresh = com.auvalys.music.feature.performance.PerfMode.current.highRefresh
    val glassStyle = style == DisplayStyle.GLASS
    val powerSave = rememberPowerSave()

    // the sheet's thresholds (fully open, past half, closed) are read in small scopes of their own below, never in this
    // root: the sheet passing one of them during an opening or a closing must not recompose the whole app
    val fullyOpenState = remember { derivedStateOf { sheet.progress.value >= 0.999f } }
    val fullyOpen by fullyOpenState
    SheetWindowEffects(activity, lightTheme = !c.dark, open = fullyOpenState, sheet = sheet, highRefresh = highRefresh)
    LandscapeStatusBar(activity, LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE)

    val hasPlayer = player.current != null
    sheet.onDismiss = { player.uiDismiss() }

    // the playing cover's colour (Cover colour mode, shaded effect, washes)
    val artwork = player.current?.mediaMetadata?.artworkUri?.toString()
    LaunchedEffect(artwork) { CoverColor.current = CoverColor.of(context, artwork) }
    // no spinning cover is on screen while the player is fully open (the mini player is not placed then and the flying
    // cover is hidden): the angle is not advanced, so the page does not redraw every frame behind the player
    SpinDriver(player, fullyOpenState, powerSave)

    val expandedState = remember { derivedStateOf { sheet.progress.value > 0.5f } }
    val notExpanded = remember(expandedState) { { !expandedState.value } }
    // pages with a back stack are handled by the page host (swipe and predictive back); this is the tab roots' back
    TabRootBack(expandedState) { if (!nav.back()) onExit() }

    val openRoute: (Route) -> Unit = { r -> nav.open(r) }
    val actions =
        remember(nav, player) {
            ItemActions(
                onPlay = { track, list ->
                    val i = list.indexOfFirst { it.videoId == track.videoId }
                    // a song from a list keeps the list as the queue; a single result starts its radio
                    if (i >= 0 && list.size > 1) player.uiPlayFrom(list, i) else player.playWithRadio(track)
                },
                onOpen = { item ->
                    when (item) {
                        is Album -> nav.open(Route.Album(item.browseId))
                        is Artist -> nav.open(Route.Artist(item.browseId))
                        is Playlist -> nav.open(Route.Playlist(item.playlistId))
                        is Track -> player.playWithRadio(item)
                    }
                },
                onPlayNext = player::playNext,
                onAddToQueue = player::addToQueue,
            )
        }
    // search results and home songs start a radio instead of playing the shown list
    val radioActions = remember(actions) { ItemActions({ t, _ -> player.playWithRadio(t) }, actions.onOpen, actions.onPlayNext, actions.onAddToQueue) }

    val config = LocalConfiguration.current
    val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val wide = config.screenWidthDp >= 600 || landscape
    val rail = wide
    val barVisible = nav.atTabRoot && !rail
    // landscape: the side rail takes the start (with the camera cutout or a sideways navigation bar beside it), and the
    // pages keep clear of a cutout or navigation bar at the end; 0 in portrait, which stays exactly as it was
    val layoutDir = androidx.compose.ui.platform.LocalLayoutDirection.current
    val sideInsets = WindowInsets.displayCutout.union(WindowInsets.navigationBars)
    val ltr = layoutDir == androidx.compose.ui.unit.LayoutDirection.Ltr
    val insetStart = with(density) { (if (ltr) sideInsets.getLeft(this, layoutDir) else sideInsets.getRight(this, layoutDir)).toDp() }
    val insetEnd = with(density) { (if (ltr) sideInsets.getRight(this, layoutDir) else sideInsets.getLeft(this, layoutDir)).toDp() }
    val pagesStart = if (rail) RailWidth + insetStart else 0.dp
    val pagesEnd = if (rail) insetEnd else 0.dp
    val sheetClosedState = remember { derivedStateOf { sheet.progress.value <= 0.001f } }
    FoldGate(fold, glassStyle && collapseBar && barVisible, sheetClosedState)
    LaunchedEffect(nav.current.key) { fold.reset() }
    // driven outside composition: a fold or unfold never recomposes the whole root, only what draws the fold
    val foldAnim = remember { Animatable(0f) }
    LaunchedEffect(fold) {
        snapshotFlow { fold.folded && fold.enabled }.collectLatest { on ->
            foldAnim.animateTo(
                if (on) 1f else 0f,
                if (on) spring(dampingRatio = 0.8f, stiffness = 360f) else spring(dampingRatio = 0.72f, stiffness = 420f),
            )
        }
    }
    val foldProgress = foldAnim.asState()

    // the bar slot: 80 dp (slim 68), 0 on pages without the bar; it glides with a spring (no bounce, stiffness 400)
    val slotFull = if (slim) 68.dp else 80.dp
    val slot = animateDpAsState(if (barVisible) slotFull else 0.dp, spring(dampingRatio = 1f, stiffness = 400f), label = "slot")
    val geometry =
        remember(slot, foldProgress, slim, config.screenWidthDp, landscape, pagesStart, pagesEnd) {
            SheetGeometry(
                slot, foldProgress, if (slim) 60.dp else 72.dp, tablet = config.screenWidthDp >= 600 && landscape, onOpen = { fold.reset() },
                pagesStart = pagesStart, pagesEnd = pagesEnd,
            )
        }

    // room the pages leave at the bottom: inset + 80 dp (always 80) + 8 dp + the mini player while a song is loaded.
    // The capsule is 64 dp at rest and grows to the pill (72) once the Kaca bar folds, so the room is for the tallest.
    val navInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val miniSpace = if (hasPlayer && !sheet.dismissed) 80.dp else 0.dp
    // with the side rail there is no bar at the bottom: only the mini player and a small margin (landscape; before, the
    // 80 dp of a bar that is not there pushed the floating buttons up into the page)
    val bottom = PaddingValues(bottom = navInset + (if (rail) 16.dp else 80.dp) + miniSpace)
    val nowPlaying = player.current?.mediaId

    fun scopeOf(entry: Entry, args: Map<String, String> = emptyMap(), forActions: ItemActions = actions) =
        ScreenScope(graph, player, forActions, args, nav::open, { nav.back() }, entry, bottom)

    val gestures =
        remember(nav) {
            TabGestures(
                onSearchLongPress = { Features.screen("recognition")?.let { nav.open(Route.Feature("recognition")) } },
                onHomeHeld = { nav.open(Route.Settings()) },
            )
        }

    val material = look.material
    val sampling = remember(material) { com.auvalys.music.ui.theme.glassSamples(material, context) }
    val pageColor = c.background
    val shadeColor = rememberShade(shade, nav.current.route, glassStyle)
    val backdrop =
        rememberLayerBackdrop {
            // the page colour under the pages (whose own first layer is the cover shade, so the bars blur it too). This
            // only fills the recording the glass samples: the library draws the plain content on screen, so the shade
            // has to be part of the content (beta 30; before, phones with the lens or blur never showed the shade)
            drawRect(pageColor)
            drawContent()
        }

    // messages from playback become pop-ups
    LaunchedEffect(player) { player.messages.collect { com.auvalys.music.ui.components.Toasts.show(it) } }

    // re-tapping the Library tab scrolls the library to the top
    LaunchedEffect(nav) {
        androidx.compose.runtime.snapshotFlow { nav.reselectCount }.collect {
            if (nav.reselectedTab == Navigator.TAB_LIBRARY) com.auvalys.music.feature.library.LibraryScroll.toTop()
        }
    }
    // tapping a tab while the player is open first collapses it
    LaunchedEffect(nav) {
        androidx.compose.runtime.snapshotFlow { nav.tab }.collect { if (sheet.progress.value > 0.001f) sheet.collapse() }
    }

    CompositionLocalProvider(LocalNavigator provides nav) {
        // (the touch watcher only notes the time of the last touch: the player is built ahead while nobody touches)
        // an open sheet no longer sinks the app behind it (owner, 29 Nov 2026: "jangan dibikin ngecil"); it only dims it
        // pop-ups' simple motion: the performance mode's simple motion, or the phone's animations turned off
        val smoothMotion = com.auvalys.music.feature.performance.PerfMode.current.smoothMotion
        LaunchedEffect(powerSave, smoothMotion) {
            com.auvalys.music.ui.theme.PopMotion.simple = !smoothMotion || GlassDevice.animationsOff(context)
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(if (c.pureBlack) Color.Black else pageColor)
                .then(with(com.auvalys.music.ui.player.LastTouch) { Modifier.watchTouches() })
                .then(with(com.auvalys.music.ui.theme.PressPoint) { Modifier.watchPresses() }),
        ) {
            Row(Modifier.fillMaxSize()) {
                // the rail wears the page colour and the same cover shade, so it reads as part of the page (landscape).
                // The shade only beside the three tab pages that show it (Cari and most pushed pages paint their own
                // plain background); it fades with the page change, read in the draw phase only
                if (rail) {
                    val railShade =
                        androidx.compose.animation.core.animateFloatAsState(
                            nav.current.route.let { if (it == Route.Home || it == Route.Library || it == Route.You) 1f else 0f },
                            tween(350, easing = FastOutSlowInEasing),
                            label = "railShade",
                        )
                    SideRail(nav, gestures, startInset = insetStart, shade = { shadeColor.draw(this, railShade.value) })
                }
                Box(Modifier.weight(1f).fillMaxSize().background(c.background)) {
                    // pages (recorded for the bar glass when it samples)
                    Box(
                        Modifier
                            .fillMaxSize()
                            // under the open player (opaque) the pages are not drawn at all: no overdraw on its frames
                            .graphicsLayer { alpha = if (fullyOpen) 0f else 1f }
                            .then(if (sampling) Modifier.layerBackdrop(backdrop) else Modifier)
                            .nestedScroll(fold.connection),
                    ) {
                        Box(Modifier.fillMaxSize().drawBehind { shadeColor.draw(this) })
                        CompositionLocalProvider(
                            com.auvalys.music.ui.player.LocalPagesHidden provides fullyOpenState,
                            com.auvalys.music.ui.components.LocalSideRail provides rail,
                        ) {
                        Box(Modifier.fillMaxSize().padding(end = pagesEnd)) {
                        PageHost(nav, ios = look.iosMotion, enabled = notExpanded) { entry ->
                            // every page is opaque, so a page can slide over the one below; the shade shows through
                            Box(Modifier.fillMaxSize().background(if (shadeColor.active) Color.Transparent else c.background)) {
                                saveable.SaveableStateProvider(entry.key) {
                                    when (val r = entry.route) {
                                        Route.Home -> HomeScreen(entry, yt, radioActions, nav::open, bottom, scopeOf(entry, forActions = radioActions))
                                        is Route.Settings -> SettingsHub(scopeOf(entry), r)
                                        is Route.Feature ->
                                            Features.screen(r.screenId)?.Content(scopeOf(entry, r.args))
                                                ?: TabPlaceholder(null, scopeOf(entry))
                                        Route.Search -> SearchScreen(entry, yt, radioActions, bottom, scopeOf(entry, forActions = radioActions))
                                        Route.Library -> Features.screen("library")?.Content(scopeOf(entry)) ?: TabPlaceholder(Route.Library, scopeOf(entry))
                                        Route.You -> Features.screen("you")?.Content(scopeOf(entry)) ?: TabPlaceholder(Route.You, scopeOf(entry))
                                        is Route.Album -> AlbumScreen(entry, r, yt, actions, { player.playList(it, shuffled = true) }, nav::open, { nav.back() }, bottom, nowPlaying, scopeOf(entry))
                                        is Route.Artist -> ArtistScreen(entry, r, yt, actions, player::playWithRadio, nav::open, { nav.back() }, bottom, scopeOf(entry))
                                        is Route.Playlist ->
                                            // the library's online playlist page (9.3) when it is there
                                            Features.screen("online_playlist")?.Content(scopeOf(entry, mapOf("id" to r.playlistId)))
                                                ?: PlaylistScreen(entry, r, yt, actions, { player.playList(it, shuffled = true) }, { nav.back() }, bottom, nowPlaying, scopeOf(entry))
                                        is Route.Shelves -> ShelvesScreen(entry, r, yt, radioActions, nav::open, { nav.back() }, bottom, scopeOf(entry, forActions = radioActions))
                                    }
                                }
                            }
                        }
                        }
                        }
                    }
                }
            }

            // the player sheet (mini player and full player) over the pages
            CompositionLocalProvider(LocalBackdrop provides if (sampling) backdrop else null) {
                PlayerSheetHost(player, graph, sheet, geometry, open = { route -> nav.open(route) })
            }

            // the bottom bar slot over the sheet: slides away on pages without it and with the player
            if (!rail && (barVisible || slot.value > 0.5.dp)) {
                CompositionLocalProvider(LocalBackdrop provides if (sampling) backdrop else null) {
                    BottomBarSlot(nav, glassStyle, slim, slotFull, slot, sheet, fold, foldProgress, gestures, navInset)
                }
            }
        }

        // the cover flying between the mini player and the full player, above everything
        if (hasPlayer) FlyingCover(sheet, player.current)

        // the item menu (long press / "more") that a feature registered, above everything else
        ItemMenus.openItem?.let { item -> ItemMenus.sheet?.invoke(item, scopeOf(nav.current)) { ItemMenus.close() } }
        ToastHost(bottomInset = if (hasPlayer) 80.dp else 16.dp)
        // Dengar Bersama: a new suggestion is told wherever the host is (draws nothing itself; the banner is the toast's)
        com.auvalys.music.feature.live.LiveNoticeHost(playerOpen = { sheet.progress.value > 0.5f }) { route ->
            if (sheet.progress.value > 0.001f) sheet.collapse()
            nav.open(route)
        }

        // splash, first-launch welcome and incoming links (section 2), above everything
        com.auvalys.music.ui.screens.start.StartHost(scopeOf(nav.current))
        Splash.Overlay()
    }
}

/**
 * The bar slot (spec 5.3, 5.8): system inset + 80 dp (slim 68). The Kaca bar is 72 dp (60) at 6 dp from the slot top,
 * the Datar bar 62 dp (52). It slides down by (inset + 80 dp) x (1 - slot / 80 dp) when the page has no bar and by
 * (inset + 80 dp) x the sheet progress while the player opens. Under it a strip as tall as the inset: transparent in
 * Kaca, a gradient to the page colour in Datar, hidden while the player is even slightly open.
 */
@Composable
private fun BoxScope.BottomBarSlot(
    nav: Navigator,
    glassStyle: Boolean,
    slim: Boolean,
    slotFull: androidx.compose.ui.unit.Dp,
    slot: androidx.compose.runtime.State<androidx.compose.ui.unit.Dp>,
    sheet: PlayerSheetState,
    fold: NavFold,
    foldProgress: androidx.compose.runtime.State<Float>,
    gestures: TabGestures,
    navInset: androidx.compose.ui.unit.Dp,
) {
    val c = Au.colors
    Column(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .graphicsLayer {
                val travel = (navInset + slotFull).toPx()
                val hidden = 1f - (slot.value / slotFull).coerceIn(0f, 1f)
                translationY = travel * hidden + travel * sheet.progress.value.coerceIn(0f, 1f)
            },
    ) {
        Box(Modifier.fillMaxWidth().height(slotFull)) {
            if (glassStyle) {
                GlassTabBar(nav, slim, foldProgress, fold.folded && fold.enabled, onUnfold = { fold.reset() }, gestures = gestures)
            } else {
                if (c.pureBlack) Box(Modifier.fillMaxSize().background(Color.Black))
                MinimalTabBar(nav, slim, gestures)
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .windowInsetsBottomHeight(WindowInsets.navigationBars)
                .graphicsLayer { alpha = if (sheet.progress.value > 0f) 0f else 1f }
                .then(
                    if (glassStyle) {
                        Modifier
                    } else {
                        val page = if (c.pureBlack) Color.Black else c.background
                        Modifier.background(Brush.verticalGradient(0f to page.copy(alpha = 0f), 0.28f to page.copy(alpha = 0.94f), 0.5f to page, 1f to page))
                    },
                ),
        )
    }
}

/** The cover shade as drawn behind every page (1.8). */
private class ShadeDraw(val color: androidx.compose.runtime.State<Color>, val alpha: androidx.compose.runtime.State<Float>, val reach: androidx.compose.runtime.State<Float>, val on: Boolean) {
    val active: Boolean get() = on

    // the last gradient, kept while colour, strength and height stay the same: the pages' recording redraws the shade on
    // every frame of a scroll, and a new 14-stop gradient each time was garbage for nothing
    private var madeColor = Color.Unspecified
    private var madeAlpha = -1f
    private var madeHeight = -1f
    private var made: Brush? = null

    fun draw(scope: androidx.compose.ui.graphics.drawscope.DrawScope, extraAlpha: Float = 1f) {
        val a = alpha.value
        val r = reach.value
        if (a < 0.004f || extraAlpha < 0.004f) return
        with(scope) {
            val h = size.height * r
            if (h < 1f) return
            val col = color.value
            val brush =
                made?.takeIf { col == madeColor && a == madeAlpha && h == madeHeight }
                    ?: run {
                        // 14 stops, every one the same colour with alpha = strength x 0.5 (1 + cos(pi t))
                        val stops = Array(14) { i ->
                            val t = i / 13f
                            t to col.copy(alpha = (a * 0.5f * (1f + cos(t * PI).toFloat())).coerceIn(0f, 1f))
                        }
                        Brush.verticalGradient(*stops, startY = 0f, endY = h).also {
                            made = it
                            madeColor = col
                            madeAlpha = a
                            madeHeight = h
                        }
                    }
            drawRect(brush, size = Size(size.width, h), alpha = extraAlpha.coerceIn(0f, 1f))
        }
    }
}

/**
 * "Efek berbayang" (1.8): one vertical wash of the playing cover colour behind all pages, from the top of the window to
 * 55 % (Kuat 68 %) of its height ([ShadeLevels]). Strength by level and page darkness (x0.8 in Datar), weighted by the
 * cover's chroma (0.75 + 0.25 x smoothstep(0.06, 0.35)); the colour is the cover in HSL with saturation <= 0.6 and lightness clamped,
 * then guarded by luminance. Steps aside (350 ms) on pages with their own header colour; 700 ms otherwise.
 */
@Composable
private fun rememberShade(shade: Shade, route: Route, glass: Boolean): ShadeDraw {
    val c = Au.colors
    val cover = CoverColor.current
    val ownHeader =
        route is Route.Album || route is Route.Artist || route is Route.Playlist ||
            (route is Route.Feature && (route.screenId.contains("playlist") || route.screenId.contains("podcast") || route.screenId.contains("channel")))
    val top = ShadeLevels.top(shade, c.dark, c.pureBlack) * (if (glass) 1f else 0.8f)
    val weight = cover?.let { ShadeLevels.weight(it) } ?: 0f
    val target = if (cover == null || ownHeader) 0f else top * weight
    val alpha = animateFloatAsState(target, tween(if (ownHeader) 350 else 700, easing = FastOutSlowInEasing), label = "shadeA")
    val reach = animateFloatAsState(ShadeLevels.reach(shade), tween(700, easing = FastOutSlowInEasing), label = "shadeR")
    val base = remember(cover, c.dark) { cover?.let { shadeColorOf(it, c.dark) } }
    // the first colour after "nothing" snaps in; later changes cross-fade 700 ms
    val color = remember { androidx.compose.animation.Animatable(base ?: Color.Transparent) }
    LaunchedEffect(base) {
        if (base == null) return@LaunchedEffect
        if (color.value.alpha == 0f) color.snapTo(base) else color.animateTo(base, tween(700, easing = FastOutSlowInEasing))
    }
    val colorState = remember { derivedStateOf { color.value } }
    return remember(colorState, alpha, reach, shade) { ShadeDraw(colorState, alpha, reach, shade != Shade.OFF) }
}

/** The wash colour: HSL with saturation <= 0.60, lightness in [0.30, 0.50] (dark) or [0.42, 0.62] (light), then a luminance guard. */
private fun shadeColorOf(cover: Color, dark: Boolean): Color {
    val (h, s0, l0) = Hsl.of(cover)
    val s = minOf(s0, 0.60f)
    var l = if (dark) l0.coerceIn(0.30f, 0.50f) else l0.coerceIn(0.42f, 0.62f)
    fun lum(col: Color): Double {
        fun ch(v: Float): Double = if (v <= 0.03928f) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        return 0.2126 * ch(col.red) + 0.7152 * ch(col.green) + 0.0722 * ch(col.blue)
    }
    var col = Hsl.color(h, s, l)
    var steps = 0
    if (dark) {
        while (lum(col) > 0.22 && l > 0.04f && steps < 60) {
            l -= 0.01f
            col = Hsl.color(h, s, l)
            steps++
        }
    } else {
        while (lum(col) < 0.12 && l < 0.85f && steps < 60) {
            l += 0.01f
            col = Hsl.color(h, s, l)
            steps++
        }
    }
    return col
}
/**
 * Status-bar icon colours and the refresh rate. Both bars follow the theme (dark icons on a light
 * theme); only once the player is fully open do the status-bar icons turn light for a dark theme or the full-bleed
 * cover (7A.4); the navigation-bar icons never change with the player.
 */
@Composable
private fun SheetWindowEffects(activity: Activity?, lightTheme: Boolean, open: androidx.compose.runtime.State<Boolean>, sheet: PlayerSheetState, highRefresh: Boolean) {
    WindowEffects(activity, lightTheme, playerOpen = open.value, hero = sheet.heroShown, highRefresh = highRefresh)
}

/** Advances the shared record angle while music plays, the player is not fully open and animations are on. */
@Composable
private fun SpinDriver(player: PlayerConnection, fullyOpen: androidx.compose.runtime.State<Boolean>, powerSave: Boolean) {
    val context = LocalContext.current
    val animationsOn = remember(powerSave) { !GlassDevice.animationsOff(context) }
    CoverSpin.Drive(spinning = player.isPlaying && !fullyOpen.value && !powerSave && animationsOn && com.auvalys.music.feature.performance.PerfMode.current.smoothMotion)
}

/** Back on a tab root (not while the player is more than half open: the player takes Back then). */
@Composable
private fun TabRootBack(expanded: androidx.compose.runtime.State<Boolean>, onBack: () -> Unit) {
    BackHandler(enabled = !expanded.value, onBack = onBack)
}

/** The bar may fold only while the sheet is closed. */
@Composable
private fun FoldGate(fold: NavFold, allowed: Boolean, sheetClosed: androidx.compose.runtime.State<Boolean>) {
    val on = allowed && sheetClosed.value
    SideEffect { fold.enabled = on }
}

/**
 * Landscape hides the status bar everywhere, like an iPhone turned sideways (2026-12-02, owner: landscape "biar rapi dan
 * bagus"): on a phone held sideways it took 24 dp of a ~390 dp tall window. A swipe from the top shows it for a moment.
 * The full player's own "hide the status bar" setting steps aside in landscape (its effect would show it again on close).
 */
@Composable
private fun LandscapeStatusBar(activity: Activity?, landscape: Boolean) {
    val view = LocalView.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(landscape, lifecycle) {
        val window = activity?.window
        if (window == null || !landscape) return@DisposableEffect onDispose { }
        fun hideNow() {
            val ctl = WindowCompat.getInsetsController(window, view)
            ctl.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctl.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars())
        }
        // asked again whenever the app comes back or regains focus (after the notification shade, another app, or the
        // system UI restarting, which brought it back on the emulator)
        val resumed = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) hideNow() }
        val focused = android.view.ViewTreeObserver.OnWindowFocusChangeListener { has -> if (has) hideNow() }
        hideNow()
        lifecycle.addObserver(resumed)
        view.viewTreeObserver.addOnWindowFocusChangeListener(focused)
        onDispose {
            lifecycle.removeObserver(resumed)
            view.viewTreeObserver.removeOnWindowFocusChangeListener(focused)
            WindowCompat.getInsetsController(window, view).show(androidx.core.view.WindowInsetsCompat.Type.statusBars())
        }
    }
}

@Composable
private fun WindowEffects(activity: Activity?, lightTheme: Boolean, playerOpen: Boolean, hero: Boolean, highRefresh: Boolean) {
    val view = LocalView.current
    SideEffect {
        val window = activity?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = if (playerOpen) lightTheme && !hero else lightTheme
        controller.isAppearanceLightNavigationBars = lightTheme
    }
    LaunchedEffect(highRefresh) {
        val window = activity?.window ?: return@LaunchedEffect
        runCatching {
            val display = if (Build.VERSION.SDK_INT >= 30) activity.display else @Suppress("DEPRECATION") activity.windowManager.defaultDisplay
            val modes = display?.supportedModes ?: return@runCatching
            val current = display.mode
            val pick =
                if (highRefresh) modes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }.maxByOrNull { it.refreshRate }
                else modes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }.minByOrNull { kotlin.math.abs(it.refreshRate - 60f) }
            val attrs = window.attributes
            attrs.preferredDisplayModeId = pick?.modeId ?: 0
            window.attributes = attrs
        }
    }
}

/**
 * Below Android 13 the app language is applied by hand (newer phones use the system's per-app language). Runs before
 * the first text is read, so there is no flash of the old language.
 */
@Composable
private fun ApplyLanguageBelow33(activity: Activity?) {
    if (Build.VERSION.SDK_INT >= 33 || activity == null) return
    val prefs = LocalContext.current.applicationContext.let { (it as com.auvalys.music.AuvalysApp).graph.prefs }
    val tag by prefs.state(ContentPrefs.AppLanguage)
    remember(tag) {
        val locale = if (tag.isBlank()) null else Locale.forLanguageTag(tag)
        applyLocale(activity, locale)
        tag
    }
}

@Suppress("DEPRECATION")
internal fun applyLocale(activity: Activity, locale: Locale?) {
    val target = locale ?: android.content.res.Resources.getSystem().configuration.locales[0]
    for (res in listOf(activity.resources, activity.applicationContext.resources)) {
        val config = Configuration(res.configuration)
        if (config.locales[0] == target) continue
        config.setLocale(target)
        res.updateConfiguration(config, res.displayMetrics)
    }
    Locale.setDefault(target)
}

