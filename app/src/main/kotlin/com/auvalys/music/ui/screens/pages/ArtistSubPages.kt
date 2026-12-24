package com.auvalys.music.ui.screens.pages

import androidx.compose.foundation.layout.Spacer
import com.auvalys.music.ui.components.PushedTopBar
import com.auvalys.music.graph
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.feature.explore.ContentFilter
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.screens.common.EmptyMessage
import com.auvalys.music.ui.screens.common.LoadingMore
import com.auvalys.music.ui.screens.common.PageTopBar
import com.auvalys.music.ui.screens.common.ProblemView
import com.auvalys.music.ui.screens.common.ShimmerRows
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.screens.common.toAlbum
import com.auvalys.music.ui.screens.common.toTrack
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal object ArtistSubPages {
    val all: Map<String, FeatureScreen> =
        mapOf(
            YtScreens.ARTIST_ITEMS to FeatureScreen { ArtistItemsPage(it) },
            YtScreens.ARTIST_SONGS to FeatureScreen { ArtistSongsPage(it) },
            YtScreens.ARTIST_ALBUMS to FeatureScreen { ArtistAlbumsPage(it) },
        )

    enum class SongSort { ADDED, NAME, PLAY_TIME }

    val SortPref = Pref.enum("pages_artist_songs_sort", SongSort.ADDED)
    val SortDescending = Pref.bool("pages_artist_songs_descending", true)
}

/** A section's "more" page of an artist (6.2): a list when it holds songs, else a grid; endless scrolling. */
private class ItemsState(private val scope: kotlinx.coroutines.CoroutineScope, private val s: ScreenScope) {
    var title by mutableStateOf<String?>(s.args[YtScreens.ARG_TITLE])
    var items by mutableStateOf<List<MusicItem>>(emptyList())
    var error by mutableStateOf<Throwable?>(null)
    var loaded by mutableStateOf(false)
    var token: String? = null
    var loadingMore by mutableStateOf(false)

    init {
        load()
    }

    fun load() {
        error = null
        scope.launch {
            try {
                val p = s.graph.youtube.items(s.args[YtScreens.ARG_ID].orEmpty(), s.args[YtScreens.ARG_PARAMS])
                title = title ?: p.title
                items = p.items
                token = p.continuation
                loaded = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
            }
        }
    }

    fun more() {
        val t = token ?: return
        if (loadingMore) return
        loadingMore = true
        scope.launch {
            val next = runCatching { s.graph.youtube.itemsMore(t) }.getOrNull()
            if (next != null) items = (items + next.items).distinctBy(::keyOf)
            token = next?.continuation
            loadingMore = false
        }
    }
}

@Composable
private fun SubPage(s: ScreenScope, title: String, scrolled: () -> Float, content: @Composable (PaddingValues) -> Unit) {
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    com.auvalys.music.ui.components.ProvideRowContext(s.graph, s.player) {
        Box(Modifier.fillMaxSize().background(Au.colors.background)) {
            content(com.auvalys.music.ui.components.pagePadding(s.bottomPadding))
            PushedTopBar(title, onBack = s.back, scrim = { com.auvalys.music.ui.components.pushedScrim(scrolled(), density) })
        }
    }
}

/** The more page of an artist section (spec 6.8): songs as rows, everything else as a 152 / 104 dp grid. */
@Composable
private fun ArtistItemsPage(s: ScreenScope) {
    val state = s.entry.keep("artist.items") { ItemsState(it, s) }
    val filter = ContentFilter.current(s.graph.prefs)
    val items = remember(state.items, filter) { filter.apply(state.items) }
    val tracks = remember(items) { items.filterIsInstance<Track>() }
    val current = s.player.current?.mediaId
    val list = rememberLazyListState()
    val grid = rememberLazyGridState()
    val asList = items.firstOrNull() is Track
    SubPage(s, state.title.orEmpty(), { if (asList) com.auvalys.music.ui.components.scrolledPx(list) else com.auvalys.music.ui.components.scrolledPx(grid) }) { padding ->
        val error = state.error
        when {
            error != null && !state.loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ProblemView(error, state::load) }
            !state.loaded -> Box(Modifier.padding(padding)) { com.auvalys.music.ui.components.RowPlaceholders(8) }
            asList -> {
                val nearEnd by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 4 } == true } }
                LaunchedEffect(nearEnd, items.size) { if (nearEnd) state.more() }
                LazyColumn(state = list, contentPadding = padding) {
                    itemsIndexed(tracks, key = { i, t -> "${t.videoId}:$i" }) { _, t ->
                        PageSongRow(
                            t,
                            s.actions,
                            onClick = { if (t.videoId == current) s.player.toggle() else s.actions.onPlay(t, tracks) },
                            onLongClick = { ItemMenus.open(t) },
                            playing = t.videoId == current,
                            isPlaying = s.player.isPlaying,
                        )
                    }
                    if (state.loadingMore) item(key = "more") { com.auvalys.music.ui.components.RowPlaceholders(3) }
                }
            }
            else -> {
                val context = androidx.compose.ui.platform.LocalContext.current
                val nearEnd by remember { derivedStateOf { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= grid.layoutInfo.totalItemsCount - 6 } == true } }
                LaunchedEffect(nearEnd, items.size) { if (nearEnd) state.more() }
                val cell = if (com.auvalys.music.ui.components.gridCoverSize() == 128.dp) 152.dp else 104.dp
                LazyVerticalGrid(columns = GridCells.Adaptive(cell), state = grid, contentPadding = padding) {
                    itemsIndexed(items, key = { i, it -> keyOf(it) + ":" + i }) { _, item ->
                        GridCard(item, onClick = { s.actions.onOpen(item) }, onLongClick = { ItemMenus.open(item) }, onPlayAlbum = (item as? com.auvalys.engine.model.Album)?.let { al -> { com.auvalys.music.ui.components.playAlbum(context.graph, al.browseId) } })
                    }
                    if (state.loadingMore) item { com.auvalys.music.ui.components.GridPlaceholder() }
                }
            }
        }
    }
}

/**
 * The library songs of an artist (spec 6.6): the bar titled with the name of the artist; the sort control at the left
 * (glass capsule in Kaca) and "N lagu" at the right; all songs with the in-library badge. No floating button.
 */
@Composable
private fun ArtistSongsPage(s: ScreenScope) {
    val id = s.args[YtScreens.ARG_ID].orEmpty()
    val name = s.args[YtScreens.ARG_TITLE].orEmpty()
    val prefs = s.graph.prefs
    val flow = remember(id) { s.graph.db.ytPages().artistLibrarySongs(id) }
    val rows by flow.collectAsState(initial = null)
    val sort by prefs.state(ArtistSubPages.SortPref)
    val descending by prefs.state(ArtistSubPages.SortDescending)
    val sorted =
        remember(rows, sort, descending) {
            val r = rows.orEmpty()
            val base =
                when (sort) {
                    ArtistSubPages.SongSort.ADDED -> r.sortedBy { it.addedAt ?: 0L }
                    ArtistSubPages.SongSort.NAME -> r.sortedBy { it.title.lowercase() }
                    ArtistSubPages.SongSort.PLAY_TIME -> r.sortedBy { it.totalPlayMs }
                }
            (if (descending) base.reversed() else base).map { it.toTrack() }
        }
    val current = s.player.current?.mediaId
    val list = rememberLazyListState()
    SubPage(s, name, { com.auvalys.music.ui.components.scrolledPx(list) }) { padding ->
        if (rows != null) {
            LazyColumn(state = list, contentPadding = padding) {
                item(key = "head") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        SortControl(
                            listOf(ArtistSubPages.SongSort.ADDED to R.string.pages_sort_added, ArtistSubPages.SongSort.NAME to R.string.pages_sort_name, ArtistSubPages.SongSort.PLAY_TIME to R.string.pages_sort_play_time),
                            sort,
                            descending,
                            { prefs.put(ArtistSubPages.SortPref, it) },
                            { prefs.put(ArtistSubPages.SortDescending, !descending) },
                        )
                        Spacer(Modifier.weight(1f))
                        Text(pluralStringResource(R.plurals.pages_songs, sorted.size, sorted.size), style = com.auvalys.music.ui.components.Ts.rowTitleSmall, color = Au.colors.muted)
                    }
                }
                itemsIndexed(sorted, key = { i, t -> "${t.videoId}:$i" }) { i, t ->
                    PageSongRow(
                        t,
                        s.actions,
                        onClick = { if (t.videoId == current) s.player.toggle() else s.player.playList(sorted, i) },
                        onLongClick = { ItemMenus.open(t) },
                        playing = t.videoId == current,
                        isPlaying = s.player.isPlaying,
                        inLibrary = true,
                    )
                }
            }
        }
    }
}

/** The library albums of an artist (spec 6.7): the name in the bar, "N album" at the right, a 152 / 104 dp grid. */
@Composable
private fun ArtistAlbumsPage(s: ScreenScope) {
    val id = s.args[YtScreens.ARG_ID].orEmpty()
    val name = s.args[YtScreens.ARG_TITLE].orEmpty()
    val flow = remember(id) { s.graph.db.ytPages().artistLibraryAlbums(id) }
    val rows by flow.collectAsState(initial = null)
    val grid = rememberLazyGridState()
    val context = androidx.compose.ui.platform.LocalContext.current
    SubPage(s, name, { com.auvalys.music.ui.components.scrolledPx(grid) }) { padding ->
        val albums = rows
        if (albums != null) {
            val cell = if (com.auvalys.music.ui.components.gridCoverSize() == 128.dp) 152.dp else 104.dp
            LazyVerticalGrid(columns = GridCells.Adaptive(cell), state = grid, contentPadding = padding) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.CenterEnd) {
                        Text(pluralStringResource(R.plurals.pages_albums, albums.size, albums.size), style = com.auvalys.music.ui.components.Ts.rowTitleSmall, color = Au.colors.muted)
                    }
                }
                itemsIndexed(albums, key = { i, a -> a.id + ":" + i }) { _, a ->
                    val album = remember(a) { a.toAlbum() }
                    GridCard(album, onClick = { s.actions.onOpen(album) }, onLongClick = { ItemMenus.open(album) }, onPlayAlbum = { com.auvalys.music.ui.components.playAlbum(context.graph, album.browseId) })
                }
            }
        }
    }
}
