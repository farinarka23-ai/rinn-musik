package com.auvalys.music.feature.you

import androidx.activity.compose.BackHandler
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import com.auvalys.music.ui.components.*
import com.auvalys.music.ui.icons.AuIcons
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.explore.ContentPrefs
import com.auvalys.music.ui.components.Artwork
import com.auvalys.music.ui.components.Chip
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.common.BarIcon
import com.auvalys.music.ui.screens.common.EmptyMessage
import com.auvalys.music.ui.screens.common.PageTopBar
import com.auvalys.music.ui.screens.common.YtIcons
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.screens.common.openIfExists
import com.auvalys.music.ui.screens.common.say
import com.auvalys.music.ui.screens.common.thumbsOf
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Statistik (spec 13): the large title (the small bar title fades in), the recap entry card, the full streak card, the
 * period chip with its menu and the period chips, then rows of grid items for playlists, songs, artists and albums.
 * Search filters by artists with checkboxes inside the list. No floating button.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StatsScreen(scope: ScreenScope) {
    val graph = scope.graph
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        Streak.start(graph)
        StatsPlaylists.ensure(graph)
    }
    val streak by Streak.state.collectAsState()
    var mode by remember { mutableStateOf(PeriodMode.CONTINUOUS) }
    var chipIndex by remember { mutableStateOf(0) }
    val firstPlay by produceState<Long?>(null) { value = withContext(Dispatchers.IO) { runCatching { graph.db.ytYou().firstPlayAt() }.getOrNull() } }
    val chips = remember(mode, firstPlay) { Periods.chips(context, mode, firstPlay) }
    val chip = chips.getOrNull(chipIndex) ?: chips.firstOrNull()
    val hideVideo by graph.prefs.state(ContentPrefs.HideVideoSongs)
    val rankings by produceState<Rankings?>(null, chip?.from, chip?.to, hideVideo) {
        value = chip?.let { c -> runCatching { Ranker.load(graph, c.from, c.to, hideVideo, youtubeArtistsOnly = true) }.getOrNull() }
    }
    var artistFilter by remember { mutableStateOf<Set<String>>(emptySet()) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var transfer by remember { mutableStateOf(false) }
    val shown = remember(rankings, artistFilter) { rankings?.filtered(artistFilter) }
    val playlists by remember { graph.db.ytYou().statsPlaylists() }.collectAsState(initial = emptyList())
    val recaps by remember { graph.db.ytYou().recapPlaylists() }.collectAsState(initial = emptyList())
    val current = scope.player.current?.mediaId
    val list = rememberLazyListState()
    val density = LocalDensity.current
    val rowPx = with(density) { 56.dp.toPx() }
    val cover = gridCoverSize()

    // background clean-up while Stats is open: stale artist pictures, empty albums
    LaunchedEffect(shown) {
        val ids = shown?.artists?.mapNotNull { it.id }.orEmpty()
        if (ids.isNotEmpty()) launch(Dispatchers.IO) { runCatching { StatsCleanup.artists(graph, ids) } }
    }
    LaunchedEffect(Unit) { launch(Dispatchers.IO) { runCatching { StatsCleanup.albums(graph) } } }
    BackHandler(enabled = searching) {
        searching = false
        query = ""
    }
    val collapse = { if (searching) 1f else if (list.firstVisibleItemIndex > 0) 1f else largeTitleCollapse(list.firstVisibleItemScrollOffset.toFloat(), rowPx) }

    ProvideRowContext(graph, scope.player) {
        Box(Modifier.fillMaxSize().background(Au.colors.background)) {
            LazyColumn(state = list, contentPadding = pagePadding(scope.bottomPadding), modifier = Modifier.fillMaxSize()) {
                if (searching) {
                    // artists with checkboxes: ticking them filters every section (spec 13.2)
                    val q = query.trim().lowercase()
                    val artists = rankings?.artists.orEmpty().filter { q.isEmpty() || it.name.lowercase().contains(q) }
                    if (artists.isEmpty()) item(key = "none") { EmptyState(stringResource(R.string.spec_no_results)) }
                    items(artists, key = { "fa:" + it.key }) { a ->
                        val on = a.key in artistFilter
                        val toggle = { artistFilter = if (on) artistFilter - a.key else artistFilter + a.key }
                        Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                SpecRow(
                                    title = a.name,
                                    subtitle = null,
                                    leading = { SpecCover(a.thumbnailUrl, Modifier.matchParentSize(), radius = 8.dp) },
                                    onClick = toggle,
                                )
                            }
                            Checkbox(checked = on, onCheckedChange = { toggle() }, colors = CheckboxDefaults.colors(checkedColor = Au.colors.text, uncheckedColor = Au.colors.muted, checkmarkColor = Au.colors.background))
                        }
                    }
                    return@LazyColumn
                }
                item(key = "title") { LargeTitleRow(stringResource(R.string.you_stats), collapse) }
                item(key = "recap") { RecapEntry { scope.open(Route.Feature(YtScreens.RECAP)) } }
                streak?.takeIf { it.hasAnyDay }?.let { s -> item(key = "streak") { StreakCard(scope, s) } }
                item(key = "periods") {
                    PeriodControls(mode, chips.map { it.label }, chips.indexOf(chip), onMode = { m -> mode = m; chipIndex = 0 }, onChip = { chipIndex = it })
                }
                if (artistFilter.isEmpty() && (playlists.isNotEmpty() || (graph.youtube.signedIn && recaps.isNotEmpty()))) {
                    val all = playlists + if (graph.youtube.signedIn) recaps else emptyList()
                    item(key = "pl-h") { SectionTitle(plural(R.plurals.you_n_playlists, all.size, all.size)) }
                    item(key = "pl") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 4.dp)) {
                            items(all, key = { it.id }) { p ->
                                val covers by remember(p.id) { graph.db.playlists().covers(p.id) }.collectAsState(initial = emptyList())
                                SpecGridItem(
                                    title = p.title,
                                    subtitle = null,
                                    coverHeight = cover,
                                    cover = {
                                        if (p.thumbnailUrl != null) SpecCover(p.thumbnailUrl, Modifier.matchParentSize(), radius = 12.dp)
                                        else PlaylistCollage(covers, Modifier.matchParentSize(), radius = 12.dp)
                                    },
                                    onClick = {
                                        val remote = p.remoteId
                                        if (remote != null) scope.open(Route.Playlist(remote)) else scope.openIfExists(com.auvalys.music.feature.playlists.PlaylistScreens.LOCAL, mapOf("id" to p.id))
                                    },
                                )
                            }
                        }
                    }
                }
                val r = shown
                if (r == null) {
                    item(key = "loading") { RowPlaceholders(4) }
                } else if (r.isEmpty) {
                    item(key = "empty") { EmptyState(stringResource(R.string.you_stats_empty)) }
                } else {
                    item(key = "songs-h") {
                        SectionTitle(stringResource(R.string.you_n_songs_title, r.songs.size), onPlayAll = { scope.player.playList(r.songs.map { it.track }, 0) })
                    }
                    item(key = "songs") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                            itemsIndexed(r.songs.take(100), key = { i, s -> "${s.song.id}:$i" }) { i, s ->
                                RankCard(
                                    "${i + 1}. ${s.song.title}",
                                    "${plural(R.plurals.you_times, s.plays, s.plays)} • ${Days.listenText(context, s.ms)}",
                                    s.song.thumbnailUrl,
                                    cover,
                                    active = s.song.id == current,
                                    playing = scope.player.isPlaying,
                                    onClick = { if (s.song.id == current) scope.player.toggle() else scope.player.playWithRadio(s.track) },
                                    onLong = { ItemMenus.open(s.track) },
                                )
                            }
                        }
                    }
                    item(key = "artists-h") { SectionTitle(stringResource(R.string.you_n_artists_title, r.artists.size)) }
                    item(key = "artists") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                            itemsIndexed(r.artists.take(100), key = { i, a -> "${a.key}:$i" }) { i, a ->
                                val artist = Artist(a.id ?: a.key, a.name, thumbsOf(a.thumbnailUrl))
                                RankCard("${i + 1}. ${a.name}", "${plural(R.plurals.you_times, a.plays, a.plays)} • ${Days.listenText(context, a.ms)}", a.thumbnailUrl, cover, onClick = { a.id?.let { scope.open(Route.Artist(it)) } }, onLong = { ItemMenus.open(artist) })
                            }
                        }
                    }
                    if (r.albums.isNotEmpty()) {
                        item(key = "albums-h") { SectionTitle(stringResource(R.string.you_n_albums_title, r.albums.size)) }
                        item(key = "albums") {
                            LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                                itemsIndexed(r.albums.take(100), key = { i, a -> "${a.id}:$i" }) { i, a ->
                                    val album = Album(a.id, a.title, thumbnails = thumbsOf(a.thumbnailUrl))
                                    val albumPlaying = scope.player.current?.mediaMetadata?.extras?.getString("album_id") == a.id
                                    RankCard("${i + 1}. ${a.title}", "${plural(R.plurals.you_times, a.plays, a.plays)} • ${Days.listenText(context, a.ms)}", a.thumbnailUrl, cover, active = albumPlaying, playing = scope.player.isPlaying, onClick = { scope.open(Route.Album(a.id)) }, onLong = { ItemMenus.open(album) })
                                }
                            }
                        }
                    }
                }
            }
            val scrim = { pushedScrim(scrolledPx(list), density.density) }
            if (searching) {
                PushedTopBar(null, onBack = { searching = false; query = "" }, scrim = { 1f }, onBackLong = null, titleContent = { BarSearchField(query) { query = it } })
            } else {
                PushedTopBar(stringResource(R.string.you_stats), onBack = scope.back, scrim = scrim, titleAlpha = collapse) {
                    BarAction(AuIcons.Search, stringResource(R.string.you_filter_artists)) { searching = true }
                    BarAction(SpecIcons.Sync, stringResource(R.string.you_time_transfer)) { transfer = true }
                }
            }
        }
    }
    if (transfer) TimeTransferDialog(scope) { transfer = false }
}

/**
 * The recap entry (spec 13.2): 16 dp sides, 8 dp above and below, a surface1 card with 16 dp corners, 16 x 14 dp inside:
 * `trending_up` 22 dp in a 32 dp box, 12 dp, "Recap kamu YYYY" (RowTitle Bold) over "Lagu, artis, dan menit teratas",
 * and `arrow_forward` 20 dp in text2. Press 0.97.
 */
@Composable
private fun RecapEntry(onClick: () -> Unit) {
    val interactions = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).springPress(interactions, 0.97f).clip(RoundedCornerShape(16.dp)).background(Au.colors.surface)
            .specClick(interactions, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { androidx.compose.material3.Icon(AuIcons.TrendingUp, null, tint = Au.colors.text, modifier = Modifier.size(22.dp)) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // font metrics only (no extra line height), like the old entry
            Text(stringResource(R.string.you_your_recap, java.time.LocalDate.now().year), style = Ts.rowTitle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified), color = Au.colors.text, maxLines = 1)
            Text(stringResource(R.string.you_recap_hint), style = Ts.secondary.copy(lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified), color = Au.colors.muted, maxLines = 1)
        }
        androidx.compose.material3.Icon(SpecIcons.ArrowForward, null, tint = Au.colors.muted, modifier = Modifier.size(20.dp))
    }
}

/**
 * The period controls (spec 1.6.2): an assist chip (32 dp, surface2, ink label, `expand_more` in text2 turning 180
 * degrees in 400 ms) with the mode menu, then the mode's filter chips 8 dp apart; the chip set slides and fades when
 * the mode changes.
 */
@Composable
private fun PeriodControls(mode: PeriodMode, labels: List<String>, selected: Int, onMode: (PeriodMode) -> Unit, onChip: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val rotation by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, androidx.compose.animation.core.tween(400), label = "periodArrow")
    val modeLabels = listOf(R.string.you_mode_continuous, R.string.you_mode_weeks, R.string.you_mode_months, R.string.you_mode_years)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
            Row(
                Modifier.height(32.dp).clip(RoundedCornerShape(50)).background(Au.colors.surfaceHigh).clickable { open = true }.padding(start = 16.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(modeLabels[mode.ordinal]), style = Ts.chip, color = Au.colors.text, maxLines = 1)
                Spacer(Modifier.width(4.dp))
                androidx.compose.material3.Icon(SpecIcons.ExpandMore, null, tint = Au.colors.muted, modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = rotation })
            }
            SpecDropdown(open, { open = false }) {
                PeriodMode.entries.forEach { m -> SpecMenuItem(stringResource(modeLabels[m.ordinal]), onClick = { open = false; onMode(m) }, checked = m == mode) }
            }
        }
        androidx.compose.animation.AnimatedContent(
            targetState = mode to labels,
            transitionSpec = {
                (androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInHorizontally { it / 4 })
                    .togetherWith(androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutHorizontally { -it / 4 })
            },
            label = "periodChips",
        ) { (_, ls) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                ls.forEachIndexed { i, l ->
                    Spacer(Modifier.width(8.dp))
                    SpecChip(l, i == selected) { onChip(i) }
                }
            }
        }
    }
}

/** A ranked grid item (spec 13.2): the standard grid item "1. Title" with "N kali • time"; artists stay rounded squares. */
@Composable
private fun RankCard(title: String, line: String, url: String?, cover: Dp, active: Boolean = false, playing: Boolean = false, onClick: () -> Unit, onLong: () -> Unit) {
    SpecGridItem(
        title = title,
        subtitle = line,
        coverHeight = cover,
        cover = {
            SpecCover(url, Modifier.matchParentSize(), radius = 12.dp)
            if (active) ActiveChip(playing)
        },
        onLongClick = onLong,
        onClick = onClick,
    )
}

/** Time transfer (11.5): moves every play and the listening time of one song to another. Cannot be undone. */
@Composable
private fun TimeTransferDialog(scope: ScreenScope, onDismiss: () -> Unit) {
    val graph = scope.graph
    val ui = rememberCoroutineScope()
    var source by remember { mutableStateOf<SongEntity?>(null) }
    var target by remember { mutableStateOf<SongEntity?>(null) }
    var picking by remember { mutableStateOf(0) }
    // an iOS alert: the warning as its message, the two songs to pick, "Tutup" and "Ubah"
    com.auvalys.music.ui.settings.AuAlert(
        stringResource(R.string.you_time_transfer),
        stringResource(R.string.you_transfer_warning),
        listOf(
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.you_close), cancel = true) {},
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.you_convert), main = true, enabled = source != null && target != null && source?.id != target?.id, closes = false) {
                val s = source ?: return@DialogAction
                val t = target ?: return@DialogAction
                ui.launch {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val dao = graph.db.ytYou()
                            dao.moveEvents(s.id, t.id)
                            dao.addTotals(t.id, s.totalPlayMs, s.playCount, s.lastPlayedAt ?: 0L)
                            dao.resetTotals(s.id)
                            StatsPlaylists.ensure(graph, force = true)
                        }
                    }
                    graph.app.say(R.string.you_transfer_done)
                    onDismiss()
                }
            },
        ),
        onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PickRow(stringResource(R.string.you_transfer_from), source) { picking = 1 }
            PickRow(stringResource(R.string.you_transfer_to), target) { picking = 2 }
        }
    }
    if (picking != 0) SongPicker(scope, onDismiss = { picking = 0 }) { picked -> if (picking == 1) source = picked else target = picked; picking = 0 }
}

@Composable
private fun PickRow(label: String, song: SongEntity?, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Au.colors.surfaceHigh).clickable(onClick = onClick).padding(10.dp)) {
        Text(label, style = Au.type.label, color = Au.colors.muted)
        Text(song?.title ?: stringResource(R.string.you_choose_song), style = Au.type.item, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (song != null) Text(Days.clock(song.totalPlayMs), style = Au.type.small, color = Au.colors.muted)
    }
}

@Composable
private fun SongPicker(scope: ScreenScope, onDismiss: () -> Unit, onPick: (SongEntity) -> Unit) {
    var q by remember { mutableStateOf("") }
    val songs by produceState(emptyList<SongEntity>(), q) {
        value = withContext(Dispatchers.IO) { runCatching { if (q.isBlank()) scope.graph.db.ytYou().playedSongs("", 100) else scope.graph.db.ytYou().anySongs(q.trim(), 100) }.getOrDefault(emptyList()) }
    }
    com.auvalys.music.ui.settings.AuAlert(
        stringResource(R.string.you_choose_song),
        null,
        listOf(com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.you_close), cancel = true) {}),
        onDismiss,
    ) {
        com.auvalys.music.ui.settings.AuTextField(q, { q = it }, hint = stringResource(R.string.you_search))
        LazyColumn(Modifier.heightIn(max = 360.dp)) {
            items(songs, key = { it.id }) { s ->
                Column(Modifier.fillMaxWidth().clickable { onPick(s) }.padding(vertical = 8.dp)) {
                    Text(s.title, style = Au.type.item, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${s.artistNames} • ${Days.clock(s.totalPlayMs)}", style = Au.type.small, color = Au.colors.muted, maxLines = 1)
                }
            }
        }
    }
}
