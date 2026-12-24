package com.auvalys.music.ui.screens.home

import com.auvalys.music.ui.components.Lux
import com.auvalys.music.ui.components.goldEdge
import com.auvalys.music.ui.components.goldFill
import androidx.activity.compose.BackHandler
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.ripple
import androidx.compose.ui.platform.LocalDensity
import com.auvalys.music.graph
import com.auvalys.music.ui.components.FloatingButton
import com.auvalys.music.ui.components.FloatingStack
import com.auvalys.music.ui.components.LargeTitleRow
import com.auvalys.music.ui.components.ProvideRowContext
import com.auvalys.music.ui.components.ShimmerBlock
import com.auvalys.music.ui.components.PlaceholderBar
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import kotlin.math.roundToInt
import com.auvalys.music.ui.components.SpecChip
import com.auvalys.music.ui.components.SpecCover
import com.auvalys.music.ui.components.TabTopBar
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.largeTitleCollapse
import com.auvalys.music.ui.components.placeholderColor
import com.auvalys.music.ui.components.rememberShowOnScrollUp
import com.auvalys.music.ui.components.rememberTopFrost
import com.auvalys.music.ui.components.scrolledPx
import com.auvalys.music.ui.components.specClick
import com.auvalys.music.ui.components.springPress
import com.auvalys.music.ui.components.topRoom
import com.auvalys.music.ui.nav.OnTabReselected
import com.kyant.backdrop.backdrops.layerBackdrop
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.auvalys.music.R
import com.auvalys.music.core.feature.Features
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.account.YtSession
import com.auvalys.music.feature.explore.ContentFilter
import com.auvalys.music.feature.explore.ContentPrefs
import com.auvalys.music.feature.menus.PeekMenu
import com.auvalys.music.feature.you.StreakBanner
import com.auvalys.music.ui.components.ItemActions
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Entry
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.screens.common.moreRoute
import com.auvalys.music.ui.screens.common.openIfExists
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.YouTubeMusic
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Shelf
import com.auvalys.engine.model.Track
import com.auvalys.music.ui.theme.glass
import com.auvalys.engine.model.sized
import com.auvalys.engine.model.pick
import java.time.LocalTime

/**
 * The Home tab (visual spec 2): the greeting as the large title with the quick tiles under it, the streak card, the mood
 * chips, then the sections in their order. Data lives in [HomeData] for the whole process.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeRoot(entry: Entry, yt: YouTubeMusic, actions: ItemActions, open: (Route) -> Unit, bottomPadding: PaddingValues, screen: ScreenScope) {
    val graph = screen.graph
    LaunchedEffect(Unit) { HomeData.start(graph) }
    val filter = ContentFilter.current(graph.prefs)
    val randomOrder by graph.prefs.state(ContentPrefs.HomeRandomOrder)
    val pins by HomeData.pins.collectAsState()
    val playAgain by HomeData.playAgain.collectAsState()
    val content = HomeData.content
    val chip = HomeData.chip
    val feed = HomeData.chipFeed
    val sections =
        remember(content, pins, filter, randomOrder, HomeData.orderSeed, chip, feed) {
            if (chip == null) {
                HomeSections.build(content, pins, filter, randomOrder, HomeData.orderSeed)
            } else {
                val extras = feed?.podcast
                val podcast =
                    if (extras == null) {
                        emptyList()
                    } else {
                        listOfNotNull(
                            extras.shows.takeIf { it.isNotEmpty() }?.let { Sec("shows", SecKind.SHOWS, items = it) },
                            extras.later.takeIf { it.isNotEmpty() }?.let { Sec("later", SecKind.LATER, items = it, tracks = it) },
                            extras.channels.takeIf { it.isNotEmpty() && extras.shows.isEmpty() }?.let { Sec("channels", SecKind.CHANNELS, items = it) },
                        )
                    }
                podcast + HomeSections.youtube(feed?.shelves.orEmpty(), filter)
            }
        }
    val featureSections = remember { Features.homeSections() }
    val list = rememberLazyListState()
    val nearEnd by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 3 } == true } }
    LaunchedEffect(nearEnd, sections.size) { if (nearEnd && HomeData.phase1Done) HomeData.loadMore(graph) }
    val fabsVisible = rememberShowOnScrollUp(list)
    var peek by remember { mutableStateOf<Pair<Track, Rect>?>(null) }
    val cardActions =
        remember(screen, actions) {
            ItemActions(
                onPlay = { t, list -> if (screen.player.current?.mediaId == t.videoId) screen.player.toggle() else actions.onPlay(t, list) },
                onOpen = actions.onOpen,
                onPlayNext = actions.onPlayNext,
                onAddToQueue = actions.onAddToQueue,
            )
        }
    // remembered, so the sections keep their parameters and are not recomposed with the page
    val onPeek: (Track, Rect) -> Unit = remember { { t, r -> peek = t to r } }
    val density = LocalDensity.current
    val rowPx = with(density) { 56.dp.toPx() }
    val restPx = with(density) { 6.dp.toPx() }
    val ui = rememberCoroutineScope()
    // re-tapping Beranda scrolls to the top; back with a chip selected clears the chip (spec 2.1)
    OnTabReselected(com.auvalys.music.ui.nav.Navigator.TAB_HOME) { list.animateScrollToItem(0) }
    BackHandler(enabled = chip != null) { HomeData.selectChip(graph, null) }
    val collapse: () -> Float = {
        if (chip != null || list.firstVisibleItemIndex > 0) 1f else largeTitleCollapse(list.firstVisibleItemScrollOffset - restPx, rowPx)
    }
    val frost = rememberTopFrost()
    val top = topRoom()
    // the catalog's grid follows the page's own width (narrower than the screen next to the side rail)
    var pageWidth by remember { mutableIntStateOf(0) }
    val screenWidth = LocalConfiguration.current.screenWidthDp
    val metrics = remember(pageWidth, screenWidth) { HomeLayout.metrics((if (pageWidth > 0) pageWidth else screenWidth).toFloat()) }

    ProvideRowContext(graph, screen.player) {
        Box(Modifier.fillMaxSize().onSizeChanged { pageWidth = (it.width / density.density).roundToInt() }) {
            val pull = rememberPullToRefreshState()
            PullToRefreshBox(
                isRefreshing = HomeData.refreshing,
                onRefresh = { HomeData.refresh(graph) },
                state = pull,
                modifier = Modifier.fillMaxSize(),
                indicator = { PullToRefreshDefaults.Indicator(state = pull, isRefreshing = HomeData.refreshing, modifier = Modifier.align(Alignment.TopCenter).padding(top = top)) },
            ) {
                // the top bar's recording wraps the list from outside: recorded on the list's own node (next to its
                // overscroll) it made the page redraw every frame while idle
                Box(Modifier.fillMaxSize().then(if (frost != null) Modifier.layerBackdrop(frost) else Modifier)) {
                LazyColumn(
                    state = list,
                    contentPadding = PaddingValues(top = top, bottom = bottomPadding.calculateBottomPadding()),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (chip == null) {
                        item(key = "greeting") {
                            Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                androidx.compose.material3.Text(
                                    java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM", java.util.Locale.getDefault())),
                                    style = Au.type.caption,
                                    color = Au.colors.muted,
                                    modifier = Modifier.padding(start = 20.dp),
                                )
                                LargeTitleRow(stringResource(greeting()), collapse)
                                if (playAgain.isNotEmpty()) PlayAgain(playAgain, screen)
                            }
                        }
                        item(key = "streak") { StreakBanner(screen) }
                    }
                    if (HomeData.chips.isNotEmpty()) {
                        item(key = "chips") {
                            // the chips start at the catalog's inset like every shelf under them
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = HomeLayout.INSET.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                HomeData.chips.forEach { c -> SpecChip(c.title, c == chip) { HomeData.selectChip(graph, if (c == chip) null else c) } }
                            }
                        }
                    } else if (!HomeData.phase1Done) {
                        item(key = "chips-loading") { ChipPlaceholders() }
                    }
                    if (chip == null) items(featureSections.size, key = { "feature:$it" }, contentType = { "feature" }) { i -> featureSections[i].Content(screen) }
                    items(sections, key = { it.key }, contentType = { it.kind }) { s -> Section(s, metrics, screen, cardActions, open, onPeek) }
                    if ((!HomeData.phase1Done && sections.none { it.kind == SecKind.YT_CARDS || it.kind == SecKind.YT_SONGS }) || (chip != null && feed?.loading == true && sections.isEmpty())) {
                        item(key = "shimmer") { HomeShimmer(metrics) }
                    }
                }
                }
            }
            TabTopBar(stringResource(R.string.tab_home), collapse = collapse, scrolled = { scrolledPx(list) }, frost = frost)
            // two small glass buttons, recognition over random play (spec 2.9)
            FloatingStack(visible = { sections.isNotEmpty() && fabsVisible.value }, bottomPadding = bottomPadding.calculateBottomPadding()) {
                FloatingButton(AuIcons.Shuffle, stringResource(R.string.home_shuffle), main = false) { playLucky(screen, sections) }
            }
            peek?.let { (t, r) -> PeekMenu(screen, t, r, onCardTap = { cardActions.onPlay(t, listOf(t)) }, onDismiss = { peek = null }) }
        }
    }
}

private fun greeting(): Int {
    val h = LocalTime.now().hour
    return when (h) {
        in 4..10 -> R.string.home_morning
        in 11..14 -> R.string.home_midday
        in 15..17 -> R.string.home_afternoon
        else -> R.string.home_evening
    }
}

/** "Putar acak": a random song (as a radio), album, artist or playlist of the loaded Home. */
private fun playLucky(screen: ScreenScope, sections: List<Sec>) {
    val pool = sections.flatMap { it.tracks + it.items + it.dial.map { d -> d.item } + it.fresh.map { f -> f.track } }
    when (val pick = pool.randomOrNull()) {
        is Track -> screen.player.playWithRadio(pick)
        is Album, is Artist, is Playlist -> screen.actions.onOpen(pick)
        null -> {}
    }
}

/** Five grey pills 72 x 30 at the inset while the chips load (spec 2.5, 2.14.1). */
@Composable
private fun ChipPlaceholders() {
    val color = placeholderColor()
    ShimmerBlock(Modifier.fillMaxWidth(), fade = false) {
        Row(Modifier.padding(start = HomeLayout.INSET.dp, end = HomeLayout.INSET.dp, top = 9.dp, bottom = 9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(5) { Box(Modifier.size(72.dp, 30.dp).clip(RoundedCornerShape(16.dp)).background(color)) }
        }
    }
}

/**
 * The loading block (spec 2.11, 2.14): twice a title bar over a shelf of tile placeholders, then a title bar over the
 * mood grid, all on the catalog's grid so the page does not jump when the shelves arrive.
 */
@Composable
private fun HomeShimmer(m: HomeMetrics) {
    val color = placeholderColor()
    val glass = Au.look.glass
    val bar = RoundedCornerShape(if (glass) 8.dp else 0.dp)
    val tile = HomeShapes.tile(glass)
    val titleBar = Modifier.padding(start = HomeLayout.INSET.dp, top = HomeLayout.SECTION_TOP.dp, bottom = HomeLayout.HEADER_BOTTOM.dp).size(180.dp, 28.dp).clip(bar).background(color)
    // wider than the page on purpose: the third placeholder peeks in at the edge like a real shelf
    val shelf = Modifier.wrapContentWidth(Alignment.Start, unbounded = true).padding(start = HomeLayout.INSET.dp)
    ShimmerBlock(Modifier.fillMaxWidth()) {
        repeat(2) {
            Box(titleBar)
            Row(shelf, horizontalArrangement = Arrangement.spacedBy(HomeLayout.GAP.dp)) {
                repeat(3) {
                    Column(Modifier.width(m.tile.dp)) {
                        Box(Modifier.size(m.tile.dp).clip(tile).background(color))
                        Spacer(Modifier.height(4.dp))
                        PlaceholderBar()
                        PlaceholderBar()
                    }
                }
            }
        }
        Box(titleBar)
        Row(shelf, horizontalArrangement = Arrangement.spacedBy(HomeLayout.GAP.dp)) {
            repeat(3) {
                Column(Modifier.width(m.mood.dp), verticalArrangement = Arrangement.spacedBy(HomeLayout.MOOD_GAP.dp)) {
                    repeat(HomeLayout.MOOD_ROWS) { Box(Modifier.fillMaxWidth().height(HomeLayout.MOOD_HEIGHT.dp).clip(tile).background(color)) }
                }
            }
        }
    }
}

/**
 * The quick picks under the greeting: one large card, then tall numbered cards; a tap plays them from that song.
 */
@Composable
private fun PlayAgain(tracks: List<Track>, screen: ScreenScope) {
    val first = tracks.firstOrNull() ?: return
    val big = RoundedCornerShape(28.dp)
    val heroTouch = remember { MutableInteractionSource() }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(
            Modifier
                .padding(horizontal = 20.dp)
                .fillMaxWidth()
                .height(220.dp)
                .springPress(heroTouch, 0.98f)
                .clip(big)
                .background(Au.colors.surfaceHigh)
                .goldEdge(big)
                .clickable(heroTouch, ripple(color = Au.colors.text)) { screen.player.playList(tracks, 0) },
        ) {
            SpecCover(first.thumbnails.pick(544)?.sized(544), Modifier.matchParentSize(), radius = 0.dp)
            Box(
                Modifier.matchParentSize().background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(androidx.compose.ui.graphics.Color.Transparent, androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.90f)),
                    ),
                ),
            )
            Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(first.title, style = Au.type.playerHeadline, color = androidx.compose.ui.graphics.Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(first.artists.joinToString(", ") { it.name }, style = Au.type.small, color = Lux.GoldLight, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.size(54.dp).goldFill(androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.Icon(AuIcons.Play, null, tint = Lux.OnGold, modifier = Modifier.size(28.dp))
                }
            }
        }
        androidx.compose.foundation.lazy.LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(tracks.size - 1) { n ->
                val t = tracks[n + 1]
                val card = RoundedCornerShape(20.dp)
                val touch = remember { MutableInteractionSource() }
                Column(
                    Modifier
                        .width(118.dp)
                        .springPress(touch, 0.96f)
                        .clickable(touch, indication = null) { screen.player.playList(tracks, n + 1) },
                ) {
                    Box(Modifier.size(118.dp, 150.dp).clip(card).background(Au.colors.surfaceHigh).goldEdge(card)) {
                        SpecCover(t.thumbnails.pick(226)?.sized(360), Modifier.matchParentSize(), radius = 0.dp)
                        Text(
                            (n + 2).toString(),
                            style = Au.type.hero,
                            color = Lux.GoldLight,
                            modifier = Modifier.align(Alignment.BottomStart).background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.60f)).padding(horizontal = 10.dp),
                        )
                    }
                    Text(t.title, style = Au.type.itemSmall, color = Au.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

/** One catalog section: its title and its shelf (spec 2.14). */
@Composable
private fun Section(s: Sec, m: HomeMetrics, screen: ScreenScope, actions: ItemActions, open: (Route) -> Unit, onPeek: (Track, Rect) -> Unit) {
    when (s.kind) {
        SecKind.DIAL -> {
            CatalogHeader(stringResource(R.string.home_go_tos))
            Dial(s, m, screen, actions)
        }
        SecKind.QUICK -> {
            CatalogHeader(stringResource(R.string.home_quick_picks), onPlayAll = { screen.player.playList(s.tracks, 0) })
            SongColumns(s.tracks, m, actions, showLibrary = true)
        }
        SecKind.FORGOTTEN -> {
            CatalogHeader(stringResource(R.string.home_forgotten), onPlayAll = { screen.player.playList(s.tracks, 0) })
            SongColumns(s.tracks, m, actions)
        }
        SecKind.FRESH -> {
            CatalogHeader(stringResource(R.string.home_fresh), onPlayAll = { screen.player.playList(s.fresh.map { it.track }, 0) })
            FreshRow(s.fresh, m, actions, onPeek)
        }
        SecKind.KEEP -> {
            CatalogHeader(stringResource(R.string.home_keep_going))
            if (s.bigCards) FeatureRow(s.items, m, actions, onPeek) else TileRow(s.items, m, actions)
        }
        SecKind.MIXES -> {
            val session = YtSession.current
            val name = session?.name.orEmpty()
            val mixes = stringResource(R.string.home_mixes)
            CatalogHeader(
                title = name.ifBlank { mixes },
                eyebrow = mixes.takeIf { name.isNotBlank() },
                picture = {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(Au.colors.surfaceHigh), contentAlignment = Alignment.Center) {
                        val avatar = session?.avatarUrl
                        if (avatar != null) CatalogCover(avatar, Modifier.matchParentSize()) else Icon(AuIcons.User, null, tint = Au.colors.muted, modifier = Modifier.size(26.dp))
                    }
                },
                onMore = { open(Route.Feature(YtScreens.ACCOUNT)) },
            )
            TileRow(s.items, m, actions)
        }
        SecKind.MORE_LIKE -> {
            val seed = s.seed
            CatalogHeader(
                title = seed?.title.orEmpty(),
                eyebrow = stringResource(R.string.home_more_like),
                picture = seed?.let { sd -> { HeaderPicture(sd.thumbnails.pick(96)?.sized(144), round = sd is Artist) } },
                onMore = {
                    when (seed) {
                        is Track -> seed.album?.id?.let { open(Route.Album(it)) }
                        is Album -> open(Route.Album(seed.browseId))
                        is Artist -> open(Route.Artist(seed.browseId))
                        else -> {}
                    }
                },
            )
            TileRow(s.items, m, actions)
        }
        SecKind.COMMUNITY -> {
            CatalogHeader(stringResource(R.string.home_community))
            CommunityRow(s.community, m, screen, actions)
        }
        SecKind.YT_SONGS, SecKind.YT_CARDS -> {
            val shelf = s.shelf ?: return
            CatalogHeader(
                title = shelf.title.orEmpty(),
                eyebrow = shelf.label,
                picture = shelf.thumbnails.takeIf { it.isNotEmpty() }?.let { th -> { HeaderPicture(th.pick(96)?.sized(144), round = shelf.more?.browseId?.startsWith("UC") == true) } },
                onPlayAll = if (s.tracks.isNotEmpty()) ({ screen.player.playList(s.tracks, 0) }) else null,
                onMore = headerAction(shelf, open),
            )
            if (s.kind == SecKind.YT_SONGS) SongColumns(s.tracks, m, actions) else TileRow(s.items, m, actions, wide = s.wide)
        }
        SecKind.MOODS -> {
            CatalogHeader(stringResource(R.string.home_moods), onMore = { open(Route.Feature(YtScreens.MOODS)) })
            MoodGrid(s.moods, m, open)
        }
        SecKind.SHOWS -> {
            CatalogHeader(stringResource(R.string.home_your_shows), onMore = { open(YtScreens.browse("FEmusic_library_non_music_audio_list", null, null)) })
            TileRow(s.items, m, actions)
        }
        SecKind.LATER -> {
            CatalogHeader(stringResource(R.string.home_episodes_later), onMore = { open(Route.Feature(YtScreens.EPISODES, mapOf(YtScreens.ARG_ID to "SE"))) })
            TileRow(s.items, m, actions)
        }
        SecKind.CHANNELS -> {
            CatalogHeader(stringResource(R.string.home_podcast_channels))
            TileRow(s.items, m, actions)
        }
    }
}

/** A mood / genre button (spec 2.8.10, 4.3): 56 dp, radius 16, surface2, the label RowTitle ink from 16 dp, no stripe. */
@Composable
internal fun MoodButton(title: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier.height(56.dp).clip(RoundedCornerShape(16.dp)).background(Au.colors.surfaceHigh).specClick(interactions, scale = 0.97f, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(title, style = Ts.rowTitle, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Header tap of a YouTube section: moods page, a browse page with parameters, an album/playlist/artist, or a plain page. */
private fun headerAction(shelf: Shelf, open: (Route) -> Unit): (() -> Unit)? {
    val more = shelf.more ?: return null
    val id = more.browseId ?: return null
    return {
        when {
            id == "FEmusic_moods_and_genres" -> open(Route.Feature(YtScreens.MOODS))
            more.params != null -> open(YtScreens.browse(id, more.params, shelf.title))
            id.startsWith("VL") || id.startsWith("MPREb_") || id.startsWith("UC") -> open(moreRoute(shelf, id))
            else -> open(YtScreens.browse(id, null, shelf.title))
        }
    }
}
