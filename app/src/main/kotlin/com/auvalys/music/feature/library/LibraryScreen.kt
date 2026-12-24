package com.auvalys.music.feature.library

import com.auvalys.music.ui.components.goldEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.IconButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import com.auvalys.music.ui.components.ActiveChip
import com.auvalys.music.ui.components.FloatingButton
import com.auvalys.music.ui.components.FloatingStack
import com.auvalys.music.ui.components.LargeTitleRow
import com.auvalys.music.ui.components.ProvideRowContext
import com.auvalys.music.ui.components.RowMoreButton
import com.auvalys.music.ui.components.SongBadges
import com.auvalys.music.ui.components.SpecChip
import com.auvalys.music.ui.components.SpecChipRow
import com.auvalys.music.ui.components.SpecIcons
import com.auvalys.music.ui.components.SubtitleBadge
import com.auvalys.music.ui.components.TabTopBar
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.largeTitleCollapse
import com.auvalys.music.ui.components.rememberShowOnScrollUp
import com.auvalys.music.ui.components.rememberTopFrost
import com.auvalys.music.ui.components.specClick
import com.auvalys.music.ui.components.topRoom
import com.kyant.backdrop.backdrops.layerBackdrop
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.local.LocalScreens
import com.auvalys.music.feature.menus.MenuActions
import com.auvalys.music.feature.menus.MenuContext
import com.auvalys.music.feature.menus.MenuGroup
import com.auvalys.music.feature.menus.MenuHeader
import com.auvalys.music.feature.menus.MenuRow
import com.auvalys.music.feature.menus.MenuSheet
import com.auvalys.music.feature.menus.Menus
import com.auvalys.music.feature.menus.Pins
import com.auvalys.music.feature.menus.ShareLinks
import com.auvalys.music.feature.playlists.CreatePlaylistDialog
import com.auvalys.music.feature.playlists.PlaylistScreens
import com.auvalys.music.feature.playlists.UploadButton
import com.auvalys.music.ui.components.ExplicitMark
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Thumbnail
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The Library tab (spec 10): one page whose list starts with the large title "Pustaka" and the underline tabs (they
 * scroll away; the small bar title fades in), then the tab's chips, its control row and the items.
 */
@Composable
fun LibraryScreen(scope: ScreenScope) {
    val graph = scope.graph
    val state = scope.entry.keep("library") { LibraryState(it, graph) }
    var tab by remember { mutableStateOf(LibraryMemory.tab ?: graph.prefs.now(LibraryPrefs.DefaultTab).also { LibraryMemory.tab = it }) }
    var creating by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val rowPx = with(density) { 56.dp.toPx() }

    LaunchedEffect(Unit) { LibraryFill.runOnce(graph) }
    LaunchedEffect(tab) {
        LibraryScroll.requests.collect {
            when (tab) {
                LibTab.SONGS -> state.songList.animateScrollToItem(0)
                LibTab.PODCASTS -> state.podcastList.animateScrollToItem(0)
                else -> state.grid(tab).animateScrollToItem(0)
            }
        }
    }
    // the top bar reads the list of the open tab
    val probe: () -> Pair<Int, Int> = {
        when (tab) {
            LibTab.SONGS -> state.songList.firstVisibleItemIndex to state.songList.firstVisibleItemScrollOffset
            LibTab.PODCASTS -> state.podcastList.firstVisibleItemIndex to state.podcastList.firstVisibleItemScrollOffset
            else -> state.grid(tab).let { it.firstVisibleItemIndex to it.firstVisibleItemScrollOffset }
        }
    }
    val head = LibHead(tab) { t ->
        if (t != tab) {
            state.searching = false
            state.query.value = ""
            tab = t
            LibraryMemory.tab = t
        }
    }
    val frost = rememberTopFrost()
    ProvideRowContext(graph, scope.player) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().then(if (frost != null) Modifier.layerBackdrop(frost) else Modifier)) {
                when (tab) {
                    LibTab.ALL -> AllTab(scope, state, head)
                    LibTab.PLAYLISTS -> PlaylistsTab(scope, state, head)
                    LibTab.SONGS -> SongsTab(scope, state, head)
                    LibTab.ALBUMS -> AlbumsTab(scope, state, head)
                    LibTab.ARTISTS -> ArtistsTab(scope, state, head)
                    LibTab.PODCASTS -> PodcastsTab(scope, state, head)
                }
            }
            TabTopBar(
                stringResource(R.string.library_title),
                collapse = {
                    val (i, o) = probe()
                    if (i > 0) 1f else largeTitleCollapse(o.toFloat(), rowPx)
                },
                scrolled = {
                    val (i, o) = probe()
                    if (i > 0) 100_000f else o.toFloat()
                },
                frost = frost,
            )
            if (tab == LibTab.ALL || tab == LibTab.PLAYLISTS) {
                // "Playlist baru": always visible (spec 10.10)
                FloatingStack(visible = true, bottomPadding = scope.bottomPadding.calculateBottomPadding()) {
                    FloatingButton(LibIcons.Plus, stringResource(R.string.playlists_new), main = true) { creating = true }
                }
            }
        }
    }
    if (creating) {
        CreatePlaylistDialog(graph, onDismiss = { creating = false }) { id -> scope.open(Route.Feature(PlaylistScreens.LOCAL, mapOf("id" to id))) }
    }
}

/** The first item of every tab: the large title row and the underline tab row (spec 10.2). */
private class LibHead(val tab: LibTab, val onTab: (LibTab) -> Unit)

@Composable
private fun LibHeadContent(head: LibHead, collapse: () -> Float) {
    Column(Modifier.fillMaxWidth()) {
        LargeTitleRow(stringResource(R.string.library_title), collapse)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            LibTab.entries.forEach { t -> TextTab(tabLabel(t), t == head.tab) { head.onTab(t) } }
        }
    }
}

/** Collapse value of the large title for a list whose first item is the head. */
private fun headCollapse(index: Int, offset: Int, rowPx: Float): Float = if (index > 0) 1f else largeTitleCollapse(offset.toFloat(), rowPx)

@Composable
private fun tabLabel(t: LibTab) =
    stringResource(
        when (t) {
            LibTab.ALL -> R.string.library_tab_all
            LibTab.PLAYLISTS -> R.string.library_tab_playlists
            LibTab.SONGS -> R.string.library_tab_songs
            LibTab.ALBUMS -> R.string.library_tab_albums
            LibTab.ARTISTS -> R.string.library_tab_artists
            LibTab.PODCASTS -> R.string.library_tab_podcasts
        },
    )

/** Runs a list sync of the account when the account feature offers it (its own switch and cooldown apply). */
@Composable
private fun SyncOnOpen(kind: String?) {
    LaunchedEffect(kind) { if (kind != null) runCatching { LibraryAccounts.active?.syncList(kind) } }
}

// ---------------------------------------------------------------- shared pieces

/** Minimum grid cell (spec 10.4): 152 dp in Besar, 104 dp in Kecil. */
@Composable
private fun cellSize(graph: AppGraph) = if (graph.prefs.state(LibraryPrefs.Grid).value == GridSize.BIG) 152.dp else 104.dp

/**
 * A grid (or a one-column list) under the page's top room: no side padding (cells carry their own), the head first,
 * room at the end for the mini player (+ the 88 dp spacer of Semua and Playlist for the floating button).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibGrid(scope: ScreenScope, grid: LazyGridState, asGrid: Boolean, head: LibHead, endSpace: Boolean = false, onRefresh: (suspend () -> Unit)? = null, content: LazyGridScope.() -> Unit) {
    val ui = rememberCoroutineScope()
    val cell = cellSize(scope.graph)
    val rowPx = with(LocalDensity.current) { 56.dp.toPx() }
    val body: @Composable () -> Unit = {
        LazyVerticalGrid(
            state = grid,
            columns = if (asGrid) GridCells.Adaptive(cell) else GridCells.Fixed(1),
            contentPadding = PaddingValues(top = topRoom(), bottom = scope.bottomPadding.calculateBottomPadding() + if (endSpace) 88.dp else 0.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "head", span = { GridItemSpan(maxLineSpan) }) { LibHeadContent(head) { headCollapse(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset, rowPx) } }
            content()
        }
    }
    if (onRefresh == null) {
        body()
    } else {
        var refreshing by remember { mutableStateOf(false) }
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = {
            refreshing = true
            ui.launch {
                runCatching { onRefresh() }
                refreshing = false
            }
        }) { body() }
    }
}

private fun LazyGridScope.full(key: String, content: @Composable () -> Unit) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }
}

/**
 * The control row of a tab (spec 10.3): 16 dp left padding, the sort control, a gap, the count (RowTitleSmall text2;
 * not on Semua), the 40 dp search button and, where the tab has one, the view toggle showing the CURRENT mode
 * (`list` in list mode, `grid_view` in grid mode). While searching: the library search field.
 */
@Composable
private fun <T> TabHeader(
    state: LibraryState,
    count: String?,
    sort: T,
    options: List<T>,
    label: @Composable (T) -> String,
    desc: Boolean,
    onSort: (T) -> Unit,
    onDirection: () -> Unit,
    asGrid: Boolean? = null,
    onToggleGrid: () -> Unit = {},
) {
    val query by state.query.collectAsState()
    if (state.searching) {
        LibSearchField(query, { state.query.value = it }, stringResource(R.string.library_search_hint), {
            state.searching = false
            state.query.value = ""
        })
    } else {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            SortControl(sort, options, label, desc, true, onSort, onDirection)
            Spacer(Modifier.weight(1f))
            if (!count.isNullOrEmpty()) Text(count, style = Ts.rowTitleSmall, color = Au.colors.muted, maxLines = 1)
            IconButton(onClick = { state.searching = true }, modifier = Modifier.padding(start = 8.dp, end = if (asGrid == null) 8.dp else 0.dp).size(40.dp)) {
                Icon(AuIcons.Search, stringResource(R.string.library_search), tint = Au.colors.text, modifier = Modifier.size(24.dp))
            }
            if (asGrid != null) {
                IconButton(onClick = onToggleGrid, modifier = Modifier.padding(end = 8.dp).size(40.dp)) {
                    Icon(if (asGrid) SpecIcons.GridView else SpecIcons.ListMode, stringResource(if (asGrid) R.string.library_grid else R.string.library_list), tint = Au.colors.text, modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}

/** The filter chips of a tab (spec 10.2): the shared chip row with 8 dp above and below. */
@Composable
private fun <T> Chips(values: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    SpecChipRow(Modifier.padding(vertical = 8.dp)) {
        values.forEach { v -> SpecChip(label(v), v == selected) { onSelect(v) } }
    }
}

/** The Koleksi block (spec 10.6): the title and one bare 56 dp row per automatic list, filtered by the search text. */
@Composable
private fun CollectionsBlock(scope: ScreenScope, query: String) {
    val prefs = scope.graph.prefs
    val n by prefs.state(LibraryPrefs.TopLength)
    val rows =
        listOfNotNull(
            Triple(AuIcons.HeartFilled, stringResource(R.string.library_liked_songs), Route.Feature(PlaylistScreens.AUTO, mapOf("kind" to "liked"))),
            Triple(SpecIcons.Offline, stringResource(R.string.library_downloaded_songs), Route.Feature(PlaylistScreens.AUTO, mapOf("kind" to "downloaded"))),
            Triple(SpecIcons.Cached, stringResource(R.string.library_cached_songs), Route.Feature(PlaylistScreens.CACHED)),
            Triple(AuIcons.Storage, stringResource(R.string.library_on_device), Route.Feature(LocalScreens.ON_DEVICE)),
            Triple(AuIcons.TrendingUp, stringResource(R.string.library_my_top, n.coerceIn(1, 100)), Route.Feature(PlaylistScreens.TOP)),
            Triple(AuIcons.Upload, stringResource(R.string.library_uploaded_songs), Route.Feature(PlaylistScreens.AUTO, mapOf("kind" to "uploaded"))),
        )
    val f = Text.fold(query.trim())
    val shown = if (f.isEmpty()) rows else rows.filter { Text.matches(it.second, f) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
        Text(stringResource(R.string.library_collections), style = Ts.section, color = Au.colors.text, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        if (f.isEmpty()) LibraryExtensions.collectionsTop?.invoke(scope)
        val card = RoundedCornerShape(22.dp)
        shown.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { (icon, label, route) ->
                    Column(
                        Modifier
                            .weight(1f)
                            .height(108.dp)
                            .clip(card)
                            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Au.colors.surfaceHigher, Au.colors.surface)))
                            .goldEdge(card)
                            .clickable { scope.open(route) }
                            .padding(14.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Icon(icon, null, tint = Au.colors.accent, modifier = Modifier.size(28.dp))
                        Text(label, style = Au.type.itemSmall, color = Au.colors.text, maxLines = 2)
                    }
                }
                if (pair.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PlaylistCover(scope: ScreenScope, p: PlaylistEntity, modifier: Modifier, radius: androidx.compose.ui.unit.Dp) {
    if (p.thumbnailUrl != null) {
        CoverImage(p.thumbnailUrl, modifier, RoundedCornerShape(radius), seed = p.id)
    } else {
        val covers by remember(p.id) { scope.graph.db.playlists().covers(p.id) }.collectAsState(initial = emptyList())
        MosaicCover(covers, modifier, RoundedCornerShape(radius), p.id, radius = radius)
    }
}

private fun thumbs(url: String?) = url?.let { listOf(Thumbnail(it, 544, 544)) } ?: emptyList()

private fun openPlaylist(scope: ScreenScope, e: PlaylistEntry) = scope.open(PlaylistScreens.routeFor(e.p, e.count))

private fun playlistItem(p: PlaylistEntity) = Playlist(p.id, p.title, null, thumbs(p.thumbnailUrl))

private fun openAlbum(scope: ScreenScope, id: String) = scope.open(if (LocalIds.isLocal(id)) Route.Feature(LocalScreens.ALBUM, mapOf("id" to id)) else Route.Album(id))

private fun openArtist(scope: ScreenScope, id: String) = scope.open(if (LocalIds.isLocal(id)) Route.Feature(LocalScreens.ARTIST, mapOf("id" to id)) else Route.Artist(id))

private fun albumItem(a: AlbumEntry) = Album(a.id, a.title, emptyList(), a.year, thumbs(a.cover))

private fun artistItem(a: ArtistEntry) = Artist(a.id, a.name, thumbs(a.picture))

/** A playlist row (collage 48 dp r8, "N lagu") or card (collage r12). */
@Composable
private fun PlaylistCell(scope: ScreenScope, e: PlaylistEntry, asGrid: Boolean) {
    val subtitle = pluralStringResource(R.plurals.library_n_songs, e.count, e.count)
    if (asGrid) {
        GridTile(e.p.title, subtitle, { m -> PlaylistCover(scope, e.p, m, 12.dp) }, onClick = { openPlaylist(scope, e) }, onLongClick = { Menus.open(playlistItem(e.p)) })
    } else {
        ItemListRow(e.p.title, subtitle, { m -> PlaylistCover(scope, e.p, m, 8.dp) }, onClick = { openPlaylist(scope, e) }, onLongClick = { Menus.open(playlistItem(e.p)) }, onMore = { Menus.open(playlistItem(e.p)) })
    }
}

/** An album row (spec 1.2.3) or card (1.3.3, with the 32 dp ink play disc; the active chip while it plays). */
@Composable
private fun AlbumCell(scope: ScreenScope, a: AlbumEntry, asGrid: Boolean) {
    val context = LocalContext.current
    val isCurrent = scope.player.current?.mediaMetadata?.extras?.getString("album_id") == a.id
    val badges: @Composable RowScope.() -> Unit = {
        SongBadges(liked = a.saved, explicit = a.explicit, downloading = a.dl == DlState.WORKING, downloaded = a.dl == DlState.DONE)
    }
    if (asGrid) {
        GridTile(
            a.title,
            a.artists,
            { m -> CoverImage(a.cover, m, RoundedCornerShape(12.dp), seed = a.id) },
            badges = badges,
            overlay = {
                if (isCurrent) {
                    ActiveChip(scope.player.isPlaying)
                } else {
                    CoverPlayButton {
                        MenuActions.play(context, scope, { MenuActions.albumSongs(scope.graph, a.id).map { it.toTrack() } }, shuffle = false, title = a.title)
                    }
                }
            },
            onClick = { openAlbum(scope, a.id) },
            onLongClick = { Menus.open(albumItem(a)) },
        )
    } else {
        val line = listOfNotNull(a.artists.takeIf { it.isNotBlank() }, if (a.count > 0) pluralStringResource(R.plurals.library_n_songs, a.count, a.count) else null, a.year?.toString()).joinToString(" • ")
        ItemListRow(
            a.title,
            line,
            { m -> CoverImage(a.cover, m, RoundedCornerShape(8.dp), seed = a.id) },
            badges = badges,
            active = isCurrent,
            isPlaying = scope.player.isPlaying,
            onClick = { openAlbum(scope, a.id) },
            onLongClick = { Menus.open(albumItem(a)) },
            onMore = { Menus.open(albumItem(a)) },
        )
    }
}

/** An artist row (rounded-square 48 dp r8) or card (rounded square r12), "N lagu" or nothing, heart when followed. */
@Composable
private fun ArtistCell(scope: ScreenScope, a: ArtistEntry, asGrid: Boolean) {
    val subtitle = if (a.songs > 0) pluralStringResource(R.plurals.library_n_songs, a.songs, a.songs) else null
    val badges: @Composable RowScope.() -> Unit = { if (a.subscribed) SubtitleBadge(AuIcons.HeartFilled) }
    if (asGrid) {
        GridTile(a.name, subtitle, { m -> CoverImage(a.picture, m, RoundedCornerShape(12.dp), seed = a.id) }, badges = badges, onClick = { openArtist(scope, a.id) }, onLongClick = { Menus.open(artistItem(a)) })
    } else {
        ItemListRow(a.name, subtitle, { m -> CoverImage(a.picture, m, RoundedCornerShape(8.dp), seed = a.id) }, badges = badges, onClick = { openArtist(scope, a.id) }, onLongClick = { Menus.open(artistItem(a)) }, onMore = { Menus.open(artistItem(a)) })
    }
}

// ---------------------------------------------------------------- All

@Composable
private fun AllTab(scope: ScreenScope, state: LibraryState, head: LibHead) {
    val graph = scope.graph
    val context = LocalContext.current
    val ui = rememberCoroutineScope()
    val prefs = graph.prefs
    val data by state.all.collectAsState()
    val sort by prefs.state(LibraryPrefs.AllSortBy)
    val desc by prefs.state(LibraryPrefs.AllDesc)
    val asGrid by prefs.state(LibraryPrefs.AllGrid)
    val states by rememberDownloadStates(graph)
    val searchedTitle = stringResource(R.string.library_searched_songs)
    SyncOnOpen("all")
    val d = data
    val total = (d?.playlists?.size ?: 0) + (d?.rest?.size ?: 0) + (d?.songs?.size ?: 0)
    val tracks = remember(d?.songs) { d?.songs.orEmpty().map { it.toTrack() } }
    LibGrid(scope, state.grid(LibTab.ALL), asGrid, head, endSpace = true, onRefresh = { LibraryAccounts.active?.syncList("all", force = true) }) {
        full("header") {
            TabHeader(state, null, sort, AllSort.entries, { allSortLabel(it) }, desc, { prefs.put(LibraryPrefs.AllSortBy, it) }, { prefs.put(LibraryPrefs.AllDesc, !desc) }, asGrid) {
                // Semua and Album share one list / grid choice (spec 10.3)
                prefs.put(LibraryPrefs.AllGrid, !asGrid)
                prefs.put(LibraryPrefs.AlbumGrid, !asGrid)
            }
        }
        if (d == null) return@LibGrid
        val searching = d.query.isNotEmpty()
        val inGrid = asGrid && !searching
        if (searching && total == 0) full("none") { EmptyMessage(stringResource(R.string.library_no_results)) }
        items(d.playlists.size, key = { d.playlists[it].key }, span = { if (inGrid) GridItemSpan(1) else GridItemSpan(maxLineSpan) }, contentType = { "playlist" }) { i -> PlaylistCell(scope, d.playlists[i], inGrid) }
        full("collections") { CollectionsBlock(scope, d.query) }
        if (searching) {
            // one flat list: playlists, songs, artists, albums (spec 10.4), no group titles
            items(d.songs.size, key = { "s:" + d.songs[it].id }, span = { GridItemSpan(maxLineSpan) }, contentType = { "song" }) { i ->
                val s = d.songs[i]
                SongItemRow(
                    s,
                    playing = scope.player.current?.mediaId == s.id,
                    isPlaying = scope.player.isPlaying,
                    download = states[s.id] ?: DlState.NONE,
                    onClick = { PlayerOps.playOrToggle(context, ui, scope.player, tracks, i, searchedTitle) },
                    onLongClick = { Menus.openSong(s) },
                    onMore = { Menus.openSong(s) },
                )
            }
            val artists = d.rest.filterIsInstance<ArtistEntry>()
            val albums = d.rest.filterIsInstance<AlbumEntry>()
            items(artists.size, key = { artists[it].key }, span = { GridItemSpan(maxLineSpan) }, contentType = { "artist" }) { i -> ArtistCell(scope, artists[i], false) }
            items(albums.size, key = { albums[it].key }, span = { GridItemSpan(maxLineSpan) }, contentType = { "album" }) { i -> AlbumCell(scope, albums[i], false) }
        } else {
            items(d.rest.size, key = { d.rest[it].key }, contentType = { if (d.rest[it] is AlbumEntry) "album" else "artist" }) { i ->
                when (val e = d.rest[i]) {
                    is AlbumEntry -> AlbumCell(scope, e, asGrid)
                    is ArtistEntry -> ArtistCell(scope, e, asGrid)
                    else -> {}
                }
            }
        }
    }
}

@Composable
private fun allSortLabel(s: AllSort) = stringResource(
    when (s) {
        AllSort.ADDED -> R.string.library_sort_added
        AllSort.NAME -> R.string.library_sort_name
        AllSort.UPDATED -> R.string.library_sort_updated
    },
)

// ---------------------------------------------------------------- Playlists

@Composable
private fun PlaylistsTab(scope: ScreenScope, state: LibraryState, head: LibHead) {
    val prefs = scope.graph.prefs
    val data by state.playlistsTab.collectAsState()
    val sort by prefs.state(LibraryPrefs.PlaylistSortBy)
    val desc by prefs.state(LibraryPrefs.PlaylistDesc)
    val asGrid by prefs.state(LibraryPrefs.PlaylistGrid)
    SyncOnOpen("playlists")
    val d = data
    val n = d?.playlists?.size ?: 0
    LibGrid(scope, state.grid(LibTab.PLAYLISTS), asGrid, head, endSpace = true) {
        full("header") {
            TabHeader(
                state,
                pluralStringResource(R.plurals.library_n_playlists, n, n),
                sort,
                PlaylistSort.entries,
                { com.auvalys.music.feature.playlists.sortLabel(it) },
                desc,
                { prefs.put(LibraryPrefs.PlaylistSortBy, it) },
                { prefs.put(LibraryPrefs.PlaylistDesc, !desc) },
                asGrid,
            ) { prefs.put(LibraryPrefs.PlaylistGrid, !asGrid) }
        }
        if (d == null) return@LibGrid
        if (n == 0 && d.query.isEmpty()) full("empty") { EmptyMessage(stringResource(R.string.library_empty_playlists)) }
        if (n == 0 && d.query.isNotEmpty()) full("empty") { EmptyMessage(stringResource(R.string.library_no_results)) }
        items(d.playlists.size, key = { d.playlists[it].key }) { i -> PlaylistCell(scope, d.playlists[i], asGrid) }
        full("collections") { CollectionsBlock(scope, d.query) }
    }
}

// ---------------------------------------------------------------- Songs

@Composable
private fun SongsTab(scope: ScreenScope, state: LibraryState, head: LibHead) {
    val graph = scope.graph
    val context = LocalContext.current
    val ui = rememberCoroutineScope()
    val prefs = graph.prefs
    val data by state.songs.collectAsState()
    val filter by prefs.state(LibraryPrefs.SongFilterBy)
    val sort by prefs.state(LibraryPrefs.SongSortBy)
    val desc by prefs.state(LibraryPrefs.SongDesc)
    val states by rememberDownloadStates(graph)
    val rowPx = with(LocalDensity.current) { 56.dp.toPx() }
    SyncOnOpen(
        when (filter) {
            SongFilter.LIKED -> "liked"
            SongFilter.LIBRARY -> "library"
            SongFilter.UPLOADED -> "uploads"
            SongFilter.DOWNLOADED -> null
        },
    )
    val d = data
    val songs = d?.songs.orEmpty()
    val tracks = remember(songs) { songs.map { it.toTrack() } }
    val allTitle = stringResource(R.string.library_all_songs)
    val list = state.songList
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, contentPadding = PaddingValues(top = topRoom(), bottom = scope.bottomPadding.calculateBottomPadding()), modifier = Modifier.fillMaxSize()) {
            item(key = "head") { LibHeadContent(head) { headCollapse(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, rowPx) } }
            item(key = "chips") { Chips(SongFilter.entries, filter, { songFilterLabel(it) }) { prefs.put(LibraryPrefs.SongFilterBy, it) } }
            item(key = "header") {
                TabHeader(
                    state,
                    pluralStringResource(R.plurals.library_n_songs, songs.size, songs.size),
                    sort,
                    SongSort.entries,
                    { songSortLabel(it) },
                    desc,
                    { prefs.put(LibraryPrefs.SongSortBy, it) },
                    { prefs.put(LibraryPrefs.SongDesc, !desc) },
                )
            }
            // no empty state for a chip without songs; a search without matches says so (spec 10.7)
            if (d != null && songs.isEmpty() && d.query.isNotEmpty()) item(key = "empty") { EmptyMessage(stringResource(R.string.library_no_results)) }
            itemsIndexed(songs, key = { _, s -> s.id }, contentType = { _, _ -> "song" }) { i, s ->
                SongItemRow(
                    s,
                    playing = scope.player.current?.mediaId == s.id,
                    isPlaying = scope.player.isPlaying,
                    download = states[s.id] ?: DlState.NONE,
                    showDownload = filter != SongFilter.DOWNLOADED,
                    showLibrary = true,
                    onClick = { PlayerOps.playOrToggle(context, ui, scope.player, tracks, i, allTitle) },
                    onLongClick = { Menus.openSong(s, MenuContext(uploads = filter == SongFilter.UPLOADED)) },
                    onMore = { Menus.openSong(s, MenuContext(uploads = filter == SongFilter.UPLOADED)) },
                )
            }
        }
        if (filter == SongFilter.UPLOADED) {
            val visible by rememberShowOnScrollUp(list)
            UploadButton(scope, visible = visible)
        }
    }
}

@Composable
private fun songFilterLabel(f: SongFilter) = stringResource(
    when (f) {
        SongFilter.LIKED -> R.string.library_filter_liked
        SongFilter.LIBRARY -> R.string.library_filter_library
        SongFilter.UPLOADED -> R.string.library_filter_uploaded
        SongFilter.DOWNLOADED -> R.string.library_filter_downloaded
    },
)

@Composable
internal fun songSortLabel(s: SongSort) = stringResource(
    when (s) {
        SongSort.ADDED -> R.string.library_sort_added
        SongSort.NAME -> R.string.library_sort_name
        SongSort.ARTIST -> R.string.library_sort_artist
        SongSort.PLAY_TIME -> R.string.library_sort_play_time
    },
)

// ---------------------------------------------------------------- Albums

@Composable
private fun AlbumsTab(scope: ScreenScope, state: LibraryState, head: LibHead) {
    val prefs = scope.graph.prefs
    val data by state.albums.collectAsState()
    val filter by prefs.state(LibraryPrefs.AlbumFilterBy)
    val sort by prefs.state(LibraryPrefs.AlbumSortBy)
    val desc by prefs.state(LibraryPrefs.AlbumDesc)
    // Semua and Album share one list / grid choice (spec 10.3)
    val asGrid by prefs.state(LibraryPrefs.AllGrid)
    SyncOnOpen(if (filter == AlbumFilter.LIKED) "albums" else null)
    val d = data
    val n = d?.albums?.size ?: 0
    LibGrid(scope, state.grid(LibTab.ALBUMS), asGrid, head) {
        full("chips") { Chips(AlbumFilter.entries, filter, { albumFilterLabel(it) }) { prefs.put(LibraryPrefs.AlbumFilterBy, it) } }
        full("header") {
            TabHeader(
                state,
                pluralStringResource(R.plurals.library_n_albums, n, n),
                sort,
                AlbumSort.entries,
                { albumSortLabel(it) },
                desc,
                { prefs.put(LibraryPrefs.AlbumSortBy, it) },
                { prefs.put(LibraryPrefs.AlbumDesc, !desc) },
                asGrid,
            ) {
                prefs.put(LibraryPrefs.AllGrid, !asGrid)
                prefs.put(LibraryPrefs.AlbumGrid, !asGrid)
            }
        }
        if (d == null) return@LibGrid
        if (n == 0) full("empty") { EmptyMessage(stringResource(if (d.query.isNotEmpty()) R.string.library_no_results else R.string.library_empty_albums)) }
        items(d.albums.size, key = { d.albums[it].key }) { i -> AlbumCell(scope, d.albums[i], asGrid) }
    }
}

@Composable
private fun albumFilterLabel(f: AlbumFilter) = stringResource(
    when (f) {
        AlbumFilter.LIKED -> R.string.library_filter_liked
        AlbumFilter.LIBRARY -> R.string.library_filter_library
        AlbumFilter.UPLOADED -> R.string.library_filter_uploaded
    },
)

@Composable
private fun albumSortLabel(s: AlbumSort) = stringResource(
    when (s) {
        AlbumSort.ADDED -> R.string.library_sort_added
        AlbumSort.NAME -> R.string.library_sort_name
        AlbumSort.ARTIST -> R.string.library_sort_artist
        AlbumSort.YEAR -> R.string.library_sort_year
        AlbumSort.COUNT -> R.string.library_sort_count
        AlbumSort.LENGTH -> R.string.library_sort_length
        AlbumSort.PLAY_TIME -> R.string.library_sort_play_time
    },
)

// ---------------------------------------------------------------- Artists

@Composable
private fun ArtistsTab(scope: ScreenScope, state: LibraryState, head: LibHead) {
    val prefs = scope.graph.prefs
    val data by state.artists.collectAsState()
    val filter by prefs.state(LibraryPrefs.ArtistFilterBy)
    val sort by prefs.state(LibraryPrefs.ArtistSortBy)
    val desc by prefs.state(LibraryPrefs.ArtistDesc)
    val asGrid by prefs.state(LibraryPrefs.ArtistGrid)
    SyncOnOpen(if (filter == ArtistFilter.LIKED) "artists" else null)
    val d = data
    val n = d?.artists?.size ?: 0
    LibGrid(scope, state.grid(LibTab.ARTISTS), asGrid, head) {
        full("chips") { Chips(ArtistFilter.entries, filter, { artistFilterLabel(it) }) { prefs.put(LibraryPrefs.ArtistFilterBy, it) } }
        full("header") {
            TabHeader(
                state,
                pluralStringResource(R.plurals.library_n_artists, n, n),
                sort,
                ArtistSort.entries,
                { artistSortLabel(it) },
                desc,
                { prefs.put(LibraryPrefs.ArtistSortBy, it) },
                { prefs.put(LibraryPrefs.ArtistDesc, !desc) },
                asGrid,
            ) { prefs.put(LibraryPrefs.ArtistGrid, !asGrid) }
        }
        if (d == null) return@LibGrid
        if (n == 0) full("empty") { EmptyMessage(stringResource(if (d.query.isNotEmpty()) R.string.library_no_results else R.string.library_empty_artists)) }
        items(d.artists.size, key = { d.artists[it].key }) { i -> ArtistCell(scope, d.artists[i], asGrid) }
    }
}

@Composable
private fun artistFilterLabel(f: ArtistFilter) = stringResource(if (f == ArtistFilter.LIKED) R.string.library_filter_liked else R.string.library_filter_library)

@Composable
private fun artistSortLabel(s: ArtistSort) = stringResource(
    when (s) {
        ArtistSort.ADDED -> R.string.library_sort_added
        ArtistSort.NAME -> R.string.library_sort_name
        ArtistSort.COUNT -> R.string.library_sort_count
        ArtistSort.PLAY_TIME -> R.string.library_sort_play_time
    },
)

// ---------------------------------------------------------------- Podcasts

/** A podcast-tab row (spec 10.9): 20 dp sides, a 56 dp cover with 12 dp corners on surface2, 12 dp, Body title. */
@Composable
private fun PodcastRow(title: String, subtitle: String?, cover: String?, vertical: androidx.compose.ui.unit.Dp, onClick: () -> Unit, onMore: (() -> Unit)? = null) {
    val interactions = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().specClick(interactions, scale = 0.985f, onLongClick = onMore, onClick = onClick).padding(start = 20.dp, end = if (onMore != null) 6.dp else 20.dp, top = vertical, bottom = vertical),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(Au.colors.surfaceHigh), contentAlignment = Alignment.Center) {
            if (cover != null) CoverImage(cover, Modifier.matchParentSize(), RoundedCornerShape(12.dp)) else Icon(com.auvalys.music.ui.icons.AuIcons.Queue, null, tint = Au.colors.muted, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Ts.body, color = Au.colors.text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) Text(subtitle, style = Ts.secondary, color = Au.colors.muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        if (onMore != null) RowMoreButton(onMore)
    }
}

/** A plain Secondary text2 line with 48 dp vertical padding (the podcast tab's empty texts). */
@Composable
private fun PlainEmpty(text: String) {
    Text(text, style = Ts.secondary, color = Au.colors.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 48.dp))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PodcastsTab(scope: ScreenScope, state: LibraryState, head: LibHead) {
    val graph = scope.graph
    val context = LocalContext.current
    val ui = rememberCoroutineScope()
    val prefs = graph.prefs
    val data by state.podcasts.collectAsState()
    val filter by prefs.state(LibraryPrefs.PodcastFilterBy)
    val sort by prefs.state(LibraryPrefs.SongSortBy)
    val desc by prefs.state(LibraryPrefs.SongDesc)
    val states by rememberDownloadStates(graph)
    var menuFor by remember { mutableStateOf<PodcastEntity?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val episodesTitle = stringResource(R.string.library_downloaded_episodes)
    val rowPx = with(LocalDensity.current) { 56.dp.toPx() }
    SyncOnOpen("podcasts")
    val d = data
    val signedIn = LibraryAccounts.signedIn
    val list = state.podcastList
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = {
        refreshing = true
        ui.launch {
            runCatching {
                LibraryAccounts.active?.syncList("podcasts", force = true)
                LibraryAccounts.active?.syncList("later", force = true)
            }
            refreshing = false
        }
    }) {
        LazyColumn(state = list, contentPadding = PaddingValues(top = topRoom(), bottom = scope.bottomPadding.calculateBottomPadding()), modifier = Modifier.fillMaxSize()) {
            item(key = "head") { LibHeadContent(head) { headCollapse(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, rowPx) } }
            item(key = "chips") { Chips(PodcastFilter.entries, filter, { podcastFilterLabel(it) }) { prefs.put(LibraryPrefs.PodcastFilterBy, it) } }
            if (d == null) return@LazyColumn
            when (filter) {
                PodcastFilter.EPISODES -> {
                    // as on the old tab: both automatic lists, signed in or not; the count only once there is one
                    item(key = "new") {
                        PodcastRow(stringResource(R.string.library_new_episodes), stringResource(R.string.library_auto_n_episodes, 0).substringBefore(" •"), null, 10.dp, onClick = { scope.open(Route.Feature(PlaylistScreens.ONLINE, mapOf("id" to "RDPN"))) })
                    }
                    item(key = "later") {
                        val auto = stringResource(R.string.library_auto_n_episodes, d.laterCount)
                        PodcastRow(stringResource(R.string.library_episodes_later), if (d.laterCount > 0) auto else auto.substringBefore(" •"), null, 10.dp, onClick = {
                            scope.open(if (signedIn) Route.Feature(PlaylistScreens.ONLINE, mapOf("id" to "SE")) else Route.Feature(PlaylistScreens.AUTO, mapOf("kind" to "later")))
                        })
                    }
                    items(d.shows, key = { "show:" + it.id }) { p ->
                        PodcastRow(p.title, p.author, p.thumbnailUrl, 8.dp, onClick = { scope.open(MenuActions.podcastRoute(p.id)) }, onMore = { menuFor = p })
                    }
                }
                PodcastFilter.CHANNELS -> {
                    item(key = "count") {
                        Text(pluralStringResource(R.plurals.library_n_channels, d.channels.size, d.channels.size), style = Ts.rowTitleSmall, color = Au.colors.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    }
                    if (d.channels.isEmpty()) item(key = "nochannels") { PlainEmpty(stringResource(R.string.library_empty_channels)) }
                    items(d.channels, key = { "ch:" + it.id }) { a: ArtistEntity ->
                        PodcastRow(a.name, null, a.thumbnailUrl, 8.dp, onClick = { scope.open(Route.Artist(a.id)) })
                    }
                }
                PodcastFilter.DOWNLOADED -> {
                    val eps = d.episodes
                    val tracks = eps.map { it.toTrack() }
                    item(key = "count") {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            SortControl(sort, SongSort.entries, { songSortLabel(it) }, desc, true, { prefs.put(LibraryPrefs.SongSortBy, it) }, { prefs.put(LibraryPrefs.SongDesc, !desc) })
                            Spacer(Modifier.weight(1f))
                            Text(pluralStringResource(R.plurals.library_n_episodes, eps.size, eps.size), style = Ts.rowTitleSmall, color = Au.colors.muted)
                        }
                    }
                    if (eps.isEmpty()) item(key = "noeps") { PlainEmpty(stringResource(R.string.library_empty_episodes)) }
                    itemsIndexed(eps, key = { _, s: SongEntity -> "ep:" + s.id }) { i, s ->
                        SongItemRow(
                            s,
                            playing = scope.player.current?.mediaId == s.id,
                            isPlaying = scope.player.isPlaying,
                            download = states[s.id] ?: DlState.NONE,
                            showLiked = false,
                            onClick = { PlayerOps.playOrToggle(context, ui, scope.player, tracks, i, episodesTitle) },
                            onLongClick = { Menus.openSong(s) },
                            onMore = { Menus.openSong(s) },
                        )
                    }
                }
            }
        }
    }
    menuFor?.let { p -> PodcastShowMenu(scope, p) { menuFor = null } }
}

@Composable
private fun podcastFilterLabel(f: PodcastFilter) = stringResource(
    when (f) {
        PodcastFilter.EPISODES -> R.string.library_filter_episodes
        PodcastFilter.CHANNELS -> R.string.library_filter_channels
        PodcastFilter.DOWNLOADED -> R.string.library_filter_downloaded
    },
)

/** A saved show's menu: Remove from library (unsaves on YouTube, keeps the channel subscription), Share, Pin. */
@Composable
private fun PodcastShowMenu(scope: ScreenScope, p: PodcastEntity, onDismiss: () -> Unit) {
    val graph = scope.graph
    val context = LocalContext.current
    val pinned by remember(p.id) { Pins.observe(graph, Pins.PLAYLIST, p.id) }.collectAsState(initial = false)
    MenuSheet(onDismiss, header = { MenuHeader({ m -> CoverImage(p.thumbnailUrl, m, RoundedCornerShape(10.dp), seed = p.id) }, p.title, p.author) }) {
        MenuGroup {
            MenuRow(LibIcons.Delete, stringResource(R.string.menus_remove_library), destructive = true) {
                graph.scope.launch {
                    graph.db.podcasts().setSaved(p.id, null)
                    runCatching { LibraryAccounts.active?.setPodcastSaved(p.id, false) }.onFailure { Msg.show(context, R.string.menus_msg_account_failed) }
                }
                onDismiss()
            }
            MenuRow(LibIcons.Share, stringResource(R.string.menus_share)) {
                onDismiss()
                ShareLinks.send(context, ShareLinks.playlist(p.id.removePrefix("MPSP")), p.title)
            }
            MenuRow(if (pinned) LibIcons.Unpin else LibIcons.Pin, stringResource(if (pinned) R.string.menus_unpin else R.string.menus_pin)) {
                graph.scope.launch { Pins.set(graph, Pins.pin(Pins.PLAYLIST, p.id, p.title, p.author, p.thumbnailUrl), !pinned) }
                onDismiss()
            }
        }
    }
}

// ---------------------------------------------------------------- background fill-in

/**
 * Once per process: up to 5 liked albums with an unknown song count are read from YouTube, and up to 5 subscribed
 * artists without a picture or not refreshed for 10 days get a fresh picture (never phone artists).
 */
internal object LibraryFill {
    private val started = AtomicBoolean(false)

    fun runOnce(graph: AppGraph) {
        if (!started.compareAndSet(false, true)) return
        graph.scope.launch {
            runCatching {
                val albums = graph.db.albums().saved().first().filter { it.songCount == null && !LocalIds.isLocal(it.id) }.take(5)
                for (a in albums) runCatching { MenuActions.storeAlbum(graph, a.id, graph.youtube.album(a.id)) }
                val tenDays = System.currentTimeMillis() - 10L * 86_400_000L
                val artists = graph.db.artists().followed().first().filter { !LocalIds.isLocal(it.id) && (it.thumbnailUrl == null || it.updatedAt < tenDays) }.take(5)
                for (r in artists) {
                    runCatching {
                        val page = graph.youtube.artist(r.id)
                        val pic = page.artist.thumbnails.pick(300)?.sized(544)
                        graph.db.artists().upsert(r.copy(thumbnailUrl = pic ?: r.thumbnailUrl, updatedAt = System.currentTimeMillis()))
                    }
                }
            }
        }
    }
}
