package com.auvalys.music.feature.you

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.height
import com.auvalys.music.ui.components.*
import com.auvalys.music.feature.library.SongItemRow
import com.auvalys.music.feature.library.DlState
import com.auvalys.music.feature.library.rememberDownloadStates
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.Account
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.explore.ContentPrefs
import com.auvalys.music.feature.menus.MenuContext
import com.auvalys.music.feature.menus.Menus
import com.auvalys.music.feature.menus.SelectionKind
import com.auvalys.music.feature.menus.SelectionMenuSheet
import com.auvalys.music.ui.components.Artwork
import com.auvalys.music.ui.components.Chip
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.screens.common.BarIcon
import com.auvalys.music.ui.screens.common.EmptyMessage
import com.auvalys.music.ui.screens.common.LoadingMore
import com.auvalys.music.ui.screens.common.PageTopBar
import com.auvalys.music.ui.screens.common.ProblemView
import com.auvalys.music.ui.screens.common.ShimmerRows
import com.auvalys.music.ui.screens.common.toTrack
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.HistorySection
import com.auvalys.engine.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** One local group of the History screen: each song once, with its latest play. */
private class LocalGroup(val title: String, val rows: List<HistoryEntry>)

private fun localGroups(entries: List<HistoryEntry>, labels: List<String>): List<LocalGroup> {
    val today = LocalDate.now(Days.zone())
    val monday = Days.mondayOf(today)
    val lastMonday = monday.minusWeeks(1)
    val groups = LinkedHashMap<String, LinkedHashMap<String, HistoryEntry>>()
    for (e in entries) {
        val d = Days.dateOf(e.startedAt)
        val title =
            when {
                d == today -> labels[0]
                d == today.minusDays(1) -> labels[1]
                !d.isBefore(monday) -> labels[2]
                !d.isBefore(lastMonday) -> labels[3]
                // older months as "yyyy/MM" (spec 12.2)
                else -> "%04d/%02d".format(d.year, d.monthValue)
            }
        groups.getOrPut(title) { LinkedHashMap() }.putIfAbsent(e.song.id, e)
    }
    return groups.map { (t, rows) -> LocalGroup(t, rows.values.toList()) }
}

/** A day header (spec 12.2): Section 20/26 Bold, 20 dp sides, 12 dp top and bottom; pinned with a page backing in Datar only. */
@Composable
private fun DayHeader(title: String) {
    Text(title, style = Ts.section, color = Au.colors.text, maxLines = 1, modifier = Modifier.fillMaxWidth().then(if (!Au.look.glass) Modifier.background(Au.colors.background) else Modifier).padding(horizontal = 20.dp, vertical = 12.dp))
}

/**
 * The History screen (spec 12): the list scrolls under the transparent 64 dp bar ("Riwayat" + search); the chips
 * "Lokal" (and "Online" when signed in); local plays grouped by day; the account's history. Long press selects;
 * the search field replaces the bar title. No floating button.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HistoryScreen(scope: ScreenScope) {
    val graph = scope.graph
    val signedIn = graph.youtube.signedIn
    var remote by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val hideVideo by graph.prefs.state(ContentPrefs.HideVideoSongs)
    val flow = remember { graph.db.ytYou().history(3000) }
    val entries by flow.collectAsState(initial = null)
    val labels = listOf(stringResource(R.string.you_today), stringResource(R.string.you_yesterday), stringResource(R.string.you_this_week), stringResource(R.string.you_last_week))
    val q = query.trim().lowercase()
    val groups =
        remember(entries, hideVideo, q) {
            val list = entries.orEmpty().filter { !(hideVideo && it.song.isVideo) && (q.isEmpty() || it.song.title.lowercase().contains(q) || it.song.artistNames.lowercase().contains(q)) }
            localGroups(list, labels).filter { it.rows.isNotEmpty() }
        }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var selectionMenu by remember { mutableStateOf(false) }
    val current = scope.player.current?.mediaId
    val isPlaying = scope.player.isPlaying
    val states by rememberDownloadStates(graph)
    val list = rememberLazyListState()
    val density = LocalDensity.current.density
    val glassLook = Au.look.glass

    BackHandler(enabled = selected.isNotEmpty() || searching) {
        if (selected.isNotEmpty()) {
            selected = emptySet()
        } else {
            searching = false
            query = ""
        }
    }

    ProvideRowContext(graph, scope.player) {
        Box(Modifier.fillMaxSize().background(Au.colors.background)) {
            val chips: @Composable () -> Unit = {
                SpecChipRow {
                    SpecChip(stringResource(R.string.you_local), !remote) { remote = false }
                    if (signedIn) SpecChip(stringResource(R.string.you_remote), remote) { remote = true }
                }
            }
            if (remote && signedIn) {
                RemoteHistory(scope, q, hideVideo, list, chips)
            } else {
                LazyColumn(state = list, contentPadding = pagePadding(scope.bottomPadding), modifier = Modifier.fillMaxSize()) {
                    item(key = "chips") { chips() }
                    for (g in groups) {
                        if (glassLook) item(key = "h:" + g.title) { DayHeader(g.title) } else stickyHeader(key = "h:" + g.title) { DayHeader(g.title) }
                        val tracks = g.rows.map { it.song.toTrack() }
                        items(g.rows.size, key = { i -> "e:" + g.rows[i].eventId }) { i ->
                            val e = g.rows[i]
                            val s = e.song
                            SongItemRow(
                                s,
                                playing = s.id == current,
                                isPlaying = isPlaying,
                                download = states[s.id] ?: DlState.NONE,
                                showLibrary = true,
                                selecting = selected.isNotEmpty(),
                                selected = e.eventId in selected,
                                onClick = {
                                    when {
                                        selected.isNotEmpty() -> selected = if (e.eventId in selected) selected - e.eventId else selected + e.eventId
                                        s.id == current -> scope.player.toggle()
                                        else -> scope.player.playList(tracks, i)
                                    }
                                },
                                onLongClick = { selected = selected + e.eventId },
                                onMore = { Menus.open(tracks[i], MenuContext(historyEventId = e.eventId)) },
                            )
                        }
                    }
                }
            }
            val scrim = { pushedScrim(scrolledPx(list), density) }
            when {
                selected.isNotEmpty() -> {
                    val all = groups.flatMap { g -> g.rows.map { it.eventId } }.toSet()
                    PushedTopBar(
                        stringResource(R.string.spec_n_selected, selected.size),
                        onBack = { selected = emptySet() },
                        scrim = scrim,
                        close = true,
                        onBackLong = null,
                    ) {
                        Checkbox(
                            checked = selected.containsAll(all),
                            onCheckedChange = { on -> selected = if (on) all else emptySet() },
                            colors = CheckboxDefaults.colors(checkedColor = Au.colors.text, uncheckedColor = Au.colors.muted, checkmarkColor = Au.colors.background),
                        )
                        BarAction(AuIcons.More, stringResource(R.string.you_more), enabled = selected.isNotEmpty(), tint = Au.colors.text) { selectionMenu = true }
                    }
                }
                searching ->
                    PushedTopBar(null, onBack = { searching = false; query = "" }, scrim = scrim, onBackLong = null, titleContent = { BarSearchField(query) { query = it } })
                else ->
                    PushedTopBar(stringResource(R.string.you_history), onBack = scope.back, scrim = scrim) {
                        BarAction(AuIcons.Search, stringResource(R.string.you_search)) { searching = true }
                    }
            }
        }
    }
    if (selectionMenu) {
        val songs: List<SongEntity> = groups.flatMap { it.rows }.filter { it.eventId in selected }.map { it.song }
        SelectionMenuSheet(scope, songs, SelectionKind.HISTORY, onDismiss = { selectionMenu = false }, onDone = {
            selectionMenu = false
            selected = emptySet()
        })
    }
}

/**
 * The search field in place of a bar title (spec 12.1): transparent, no underline, in Kaca inside a fully round glass
 * pill; the text and the placeholder "Cari" in Section 20/26; the keyboard opens at once.
 */
@Composable
internal fun BarSearchField(query: String, onQuery: (String) -> Unit) {
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }
    Box(
        Modifier
            .fillMaxWidth()
            .padding(end = 12.dp)
            .height(44.dp)
            .then(if (Au.look.glass) Modifier.controlGlass(com.auvalys.music.ui.theme.AuShape.Pill) else Modifier)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (query.isEmpty()) Text(stringResource(R.string.you_search), style = Ts.section, color = Au.colors.muted, maxLines = 1)
        androidx.compose.foundation.text.BasicTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            textStyle = Ts.section.copy(color = Au.colors.text),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(Au.colors.text),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
            modifier = Modifier.fillMaxWidth().focusRequester(requester),
        )
    }
}

/** The account's YouTube history: its own sections; removing an entry asks YouTube, then reloads after 0.5 s. */
@Composable
private fun RemoteHistory(scope: ScreenScope, q: String, hideVideo: Boolean, list: LazyListState, chips: @Composable () -> Unit) {
    val graph = scope.graph
    var sections by remember { mutableStateOf<List<HistorySection>?>(null) }
    var token by remember { mutableStateOf<String?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            val p = graph.youtube.history()
            sections = p.sections
            token = p.continuation
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            sections = emptyList()
        }
    }
    val nearEnd by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 4 } == true } }
    LaunchedEffect(nearEnd, sections) {
        val t = token
        if (nearEnd && t != null && !loadingMore) {
            loadingMore = true
            runCatching { graph.youtube.historyMore(t) }.onSuccess { more ->
                sections = sections.orEmpty() + more.sections
                token = more.continuation
            }.onFailure { token = null }
            loadingMore = false
        }
    }
    val radio = remember(scope) { com.auvalys.music.ui.components.ItemActions({ t, _ -> scope.player.playWithRadio(t) }, scope.actions.onOpen, scope.actions.onPlayNext, scope.actions.onAddToQueue) }
    val filtered = sections.orEmpty().map { s -> s to s.tracks.filter { !(hideVideo && it.isVideo) && (q.isEmpty() || it.title.lowercase().contains(q) || it.artistNames.lowercase().contains(q)) } }.filter { it.second.isNotEmpty() }
    LazyColumn(state = list, contentPadding = pagePadding(scope.bottomPadding), modifier = Modifier.fillMaxSize()) {
        item(key = "chips") { chips() }
        filtered.forEachIndexed { si, (s, tracks) ->
            item(key = "rh:$si") { DayHeader(s.title) }
            items(tracks.size, key = { i -> "r:$si:$i:${tracks[i].videoId}" }) { i -> SongRow(tracks[i], radio, tracks) }
        }
    }
}
