package com.auvalys.music.feature.explore

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import com.auvalys.music.graph
import com.auvalys.music.ui.components.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.ui.components.ItemActions
import com.auvalys.music.ui.components.ItemCard
import com.auvalys.music.ui.components.ShelfHeader
import com.auvalys.music.ui.components.ShelfView
import com.auvalys.music.ui.components.SongRow
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.SearchResultsPage
import com.auvalys.music.ui.screens.common.PageTopBar
import com.auvalys.music.ui.screens.common.ShimmerBox
import com.auvalys.music.ui.screens.common.ShimmerRows
import com.auvalys.music.ui.screens.common.YtLoadBox
import com.auvalys.music.ui.screens.common.YtLoader
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.screens.common.moreRoute
import com.auvalys.music.ui.screens.common.shimmerAlpha
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Shelf
import com.auvalys.engine.model.Track
import kotlinx.coroutines.flow.first

/** Screens of the explore part (section 5) and the online results page. */
internal object ExploreScreens {
    val all: Map<String, FeatureScreen> =
        mapOf(
            YtScreens.MOODS to FeatureScreen { MoodsScreen(it) },
            YtScreens.BROWSE to FeatureScreen { BrowseScreen(it, plain = false) },
            YtScreens.PLAIN_BROWSE to FeatureScreen { BrowseScreen(it, plain = true) },
            YtScreens.CHARTS to FeatureScreen { ChartsScreen(it) },
            YtScreens.NEW_RELEASES to FeatureScreen { NewReleasesScreen(it) },
            YtScreens.SEARCH_RESULTS to FeatureScreen { SearchResultsPage(it) },
        )
}

/** A single song plays or toggles (with radio); other items open. */
private fun ScreenScope.tap(item: MusicItem, list: List<Track>) {
    if (item is Track) {
        if (player.current?.mediaId == item.videoId) player.toggle() else actions.onPlay(item, list)
    } else {
        actions.onOpen(item)
    }
}

@Composable
private fun gridColumns(): Int = if (LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp) 3 else 2

/**
 * A pushed explore page (spec 4.2): the list scrolls under the transparent 64 dp bar whose page-coloured scrim fades in
 * from 8 dp of scroll (Datar: opaque); [content] gets the list padding.
 */
@Composable
private fun ExplorePage(scope: ScreenScope, title: String?, scrolled: () -> Float, content: @Composable (PaddingValues) -> Unit) {
    val density = LocalDensity.current.density
    ProvideRowContext(scope.graph, scope.player) {
        Box(Modifier.fillMaxSize().background(Au.colors.background)) {
            content(pagePadding(scope.bottomPadding))
            PushedTopBar(title, onBack = scope.back, scrim = { pushedScrim(scrolled(), density) })
        }
    }
}

/** "Mood dan Genre" (spec 4.3): YouTube's groups, Section titles, neutral 56 dp tiles two per row (three in landscape). */
@Composable
private fun MoodsScreen(scope: ScreenScope) {
    val loader = scope.entry.keep("moods") { YtLoader(it) { scope.graph.youtube.moods() } }
    val columns = gridColumns()
    val list = rememberLazyListState()
    ExplorePage(scope, stringResource(R.string.explore_moods), { scrolledPx(list) }) { padding ->
        YtLoadBox(loader.state, { loader.reload() }, loading = { Box(Modifier.padding(padding)) { RowPlaceholders(8) } }) { groups ->
            LazyColumn(state = list, contentPadding = padding) {
                for (g in groups) {
                    item(key = "g:" + g.title) { SectionTitle(g.title) }
                    val rows = g.moods.chunked(columns)
                    items(rows.size, key = { "g:${g.title}:$it" }) { r ->
                        Row(Modifier.padding(horizontal = 14.dp).animateItem()) {
                            for (m in rows[r]) {
                                com.auvalys.music.ui.screens.home.MoodButton(m.title, Modifier.weight(1f).padding(6.dp)) {
                                    m.link.browseId?.let { scope.open(YtScreens.browse(it, m.link.params, m.title)) }
                                }
                            }
                            repeat(columns - rows[r].size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * A YouTube browse page as one grid (spec 4.6): moods, Home section pages with parameters, podcast library links. [plain]
 * = a page reached without parameters: only albums, playlists and artists. Songs and episodes are 16:9.
 */
@Composable
private fun BrowseScreen(scope: ScreenScope, plain: Boolean) {
    val id = scope.args[YtScreens.ARG_ID].orEmpty()
    val params = scope.args[YtScreens.ARG_PARAMS]
    val title = scope.args[YtScreens.ARG_TITLE]
    val loader = scope.entry.keep("browse") { YtLoader(it) { scope.graph.youtube.browsePage(id, params) } }
    val filter = ContentFilter.current(scope.graph.prefs)
    val grid = rememberLazyGridState()
    ExplorePage(scope, loader.value?.title ?: title, { scrolledPx(grid) }) { padding ->
        YtLoadBox(loader.state, { loader.reload() }, loading = { PlaceholderGrid(padding) }) { page ->
            val items =
                remember(page, filter, plain) {
                    filter.apply(page.shelves.flatMap { it.items })
                        .filter { !plain || it is Album || it is Playlist || it is Artist }
                        .distinctBy { keyOf(it) }
                }
            val tracks = remember(items) { items.filterIsInstance<Track>() }
            ItemGrid(scope, items, tracks, grid, padding, wideSongs = true)
        }
    }
}

/**
 * The adaptive grid of new releases and browse pages (spec 4.5): minimum cell 152 dp (Besar) / 104 dp (Kecil), no outer
 * gutter, the standard grid item filling its cell; album covers carry the 32 dp ink play disc.
 */
@Composable
private fun ItemGrid(scope: ScreenScope, items: List<MusicItem>, tracks: List<Track>, grid: LazyGridState, padding: PaddingValues, wideSongs: Boolean = false) {
    val context = LocalContext.current
    val cell = if (gridCoverSize() == 128.dp) 152.dp else 104.dp
    LazyVerticalGrid(state = grid, columns = GridCells.Adaptive(cell), contentPadding = padding, modifier = Modifier.fillMaxSize()) {
        itemsIndexed(items, key = { i, it -> keyOf(it) + ":" + i }) { _, item ->
            com.auvalys.music.ui.screens.pages.GridCard(
                item,
                onClick = { scope.tap(item, tracks) },
                onLongClick = { if (com.auvalys.music.core.feature.ItemMenus.available) com.auvalys.music.core.feature.ItemMenus.open(item) },
                wideSongs = wideSongs && (item is Track),
                onPlayAlbum = (item as? Album)?.let { a -> { playAlbum(context.graph, a.browseId) } },
            )
        }
    }
}

/** Eight grid placeholders under the shimmer (spec 4.5). */
@Composable
private fun PlaceholderGrid(padding: PaddingValues) {
    ShimmerBlock(Modifier.fillMaxWidth().padding(padding)) {
        repeat(4) { Row { repeat(2) { Box(Modifier.weight(1f)) { GridPlaceholder() } } } }
    }
}

/**
 * "Tangga lagu" (spec 4.4): YouTube's sections with the music videos moved to the end; song sections as 4-row grids of
 * numbered rows (snapping, 90 % / 47.5 % columns, duration at the right), "Video musik teratas" as 16:9 cards.
 */
@Composable
private fun ChartsScreen(scope: ScreenScope) {
    val loader = scope.entry.keep("charts") { YtLoader(it) { scope.graph.youtube.charts() } }
    val filter = ContentFilter.current(scope.graph.prefs)
    val list = rememberLazyListState()
    ExplorePage(scope, stringResource(R.string.explore_charts), { scrolledPx(list) }) { padding ->
        YtLoadBox(loader.state, { loader.reload() }, loading = { Box(Modifier.padding(padding)) { RowPlaceholders(8) } }) { page ->
            val shelves =
                remember(page, filter) {
                    val all = page.shelves.map { it.copy(items = filter.apply(it.items)) }.filter { it.items.isNotEmpty() }
                    val (videos, rest) = all.partition { s -> s.items.all { it is Track && it.isVideo } }
                    rest + videos
                }
            LazyColumn(state = list, contentPadding = padding) {
                itemsIndexed(shelves, key = { i, s -> "${s.title}:$i" }) { _, shelf -> ChartShelf(scope, shelf) }
            }
        }
    }
}

@Composable
private fun ChartShelf(scope: ScreenScope, shelf: Shelf) {
    val trending = stringResource(R.string.explore_trending)
    val title =
        when {
            shelf.title.isNullOrBlank() -> stringResource(R.string.explore_charts)
            shelf.title.equals("Trending", ignoreCase = true) -> trending
            else -> shelf.title.orEmpty()
        }
    val tracks = shelf.items.filterIsInstance<Track>()
    val videos = tracks.isNotEmpty() && tracks.all { it.isVideo } && tracks.size == shelf.items.size
    when {
        videos -> {
            SectionTitle(stringResource(R.string.explore_top_videos))
            LazyRow(contentPadding = PaddingValues(horizontal = 0.dp)) {
                items(tracks.size) { i -> ItemCard(tracks[i], scope.actions, tracks, aspect = 16f / 9f) }
            }
        }
        tracks.isNotEmpty() -> {
            // only songs are shown; other kinds are dropped (spec 4.4)
            SectionTitle(title)
            SongGrid(tracks, scope.actions, rows = 4, snap = true, numbered = true)
        }
        else -> {}
    }
}

/** "Album rilis terbaru" (spec 4.5): albums by followed or most-played artists first; explicit ones hidden when asked. */
@Composable
private fun NewReleasesScreen(scope: ScreenScope) {
    val graph = scope.graph
    val loader =
        scope.entry.keep("new") {
            YtLoader(it) {
                val albums = graph.youtube.newReleases()
                val followed = runCatching { graph.db.artists().followed().first().map { a -> a.id }.toSet() }.getOrDefault(emptySet())
                val played =
                    runCatching {
                        val home = graph.db.ytHome()
                        val times = home.songTimes(System.currentTimeMillis() - 90L * 86_400_000, 200)
                        home.songsByIds(times.map { t -> t.songId }).flatMap { s -> s.artistIds.split(",") }.filter { a -> a.startsWith("UC") }.toSet()
                    }.getOrDefault(emptySet())
                val known = followed + played
                albums.sortedByDescending { a -> a.artists.any { r -> r.id in known } }
            }
        }
    val filter = ContentFilter.current(graph.prefs)
    val grid = rememberLazyGridState()
    ExplorePage(scope, stringResource(R.string.explore_new_releases), { scrolledPx(grid) }) { padding ->
        YtLoadBox(loader.state, { loader.reload() }, loading = { PlaceholderGrid(padding) }) { albums ->
            val shown = remember(albums, filter) { filter.apply(albums) }
            ItemGrid(scope, shown, emptyList(), grid, padding)
        }
    }
}

private fun keyOf(item: MusicItem): String =
    when (item) {
        is Track -> "t:" + item.videoId
        is Album -> "a:" + item.browseId
        is Artist -> "r:" + item.browseId
        is Playlist -> "p:" + item.playlistId
    }
