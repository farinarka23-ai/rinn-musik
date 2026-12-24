package com.auvalys.music.feature.local

import com.auvalys.music.ui.components.PushedTopBar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.library.DraggableScrollbar
import com.auvalys.music.feature.library.EmptyMessage
import com.auvalys.music.feature.library.HeaderButtons
import com.auvalys.music.feature.library.LibIcons
import com.auvalys.music.feature.library.LibTopBar
import com.auvalys.music.feature.library.PlayerOps
import com.auvalys.music.feature.library.RoundButton
import com.auvalys.music.feature.library.SongItemRow
import com.auvalys.music.feature.library.SortControl
import com.auvalys.music.feature.library.Text as LibText
import com.auvalys.music.feature.library.toTrack
import com.auvalys.music.feature.menus.Menus
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform

/** Emits the first value at once, then at most one value per [ms] (always the newest). */
internal fun <T> Flow<T>.throttleLatest(ms: Long): Flow<T> =
    conflate().transform {
        emit(it)
        kotlinx.coroutines.delay(ms)
    }

internal fun sortLocal(list: List<SongEntity>, sort: LocalSort, desc: Boolean): List<SongEntity> {
    val byTitle = Comparator<SongEntity> { a, b -> LibText.byName.compare(a.title, b.title) }
    val cmp: Comparator<SongEntity> =
        when (sort) {
            LocalSort.NAME -> byTitle
            LocalSort.ARTIST -> Comparator<SongEntity> { a, b -> LibText.byName.compare(a.artistNames, b.artistNames) }.then(byTitle)
            LocalSort.ADDED -> compareBy<SongEntity> { it.addedAt ?: 0L }.then(byTitle)
        }
    return list.sortedWith(if (desc) cmp.reversed() else cmp)
}

class OnDeviceState(scope: CoroutineScope, graph: AppGraph) {
    val list = LazyListState()
    var scannedOnOpen = false

    /** Sorted phone songs; refreshed at most every 300 ms while a scan writes. */
    val songs: StateFlow<List<SongEntity>?> =
        combine(
            graph.db.songs().onDevice().throttleLatest(300),
            graph.prefs.flow(LocalPrefs.SortBy),
            graph.prefs.flow(LocalPrefs.Desc),
        ) { list, sort, desc -> sortLocal(list, sort, desc) }
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.Eagerly, null)
}

@Composable
fun scanStatus(state: ScanState): String? =
    when (state) {
        ScanState.Idle -> null
        is ScanState.Scanning -> stringResource(R.string.local_scanning, state.count)
        ScanState.Failed -> stringResource(R.string.local_scan_failed)
        is ScanState.Done -> stringResource(R.string.local_scan_result, state.added, state.removed)
    }

@Composable
fun localSortLabel(s: LocalSort): String =
    stringResource(
        when (s) {
            LocalSort.NAME -> R.string.library_sort_name
            LocalSort.ARTIST -> R.string.library_sort_artist
            LocalSort.ADDED -> R.string.library_sort_added
        },
    )

/** "On this device": every music file on the phone. */
@Composable
fun OnDeviceScreen(scope: ScreenScope) {
    val graph = scope.graph
    val context = LocalContext.current
    val coroutines = rememberCoroutineScope()
    val state = scope.entry.keep("local_on_device") { OnDeviceState(it, graph) }
    val (permission, ask) = rememberMusicPermission(graph) { LocalScanner.start(context, graph) }
    LaunchedEffect(permission.granted) {
        if (permission.granted && !state.scannedOnOpen) {
            state.scannedOnOpen = true
            LocalScanner.start(context, graph)
        }
    }
    val songs by state.songs.collectAsState()
    val scan by LocalScanner.state.collectAsState()
    val sort by graph.prefs.state(LocalPrefs.SortBy)
    val desc by graph.prefs.state(LocalPrefs.Desc)
    val list = songs.orEmpty()
    val tracks = remember(list) { list.map { it.toTrack() } }
    val ids = remember(list) { list.mapTo(HashSet()) { it.id } }
    val title = stringResource(R.string.local_title)
    val player = scope.player
    val playingHere = player.current?.mediaId?.let { it in ids } == true

    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val ts = com.auvalys.music.ui.components.Ts
    Box(Modifier.fillMaxSize()) {
        if (!permission.granted) {
            Column(Modifier.fillMaxSize().padding(com.auvalys.music.ui.components.pagePadding(scope.bottomPadding))) { PermissionCard(permission, ask) }
        } else {
            LazyColumn(state = state.list, contentPadding = com.auvalys.music.ui.components.pagePadding(scope.bottomPadding), modifier = Modifier.fillMaxSize()) {
                // spec 17.3: "N lagu" in Section with the scan status under it, then Putar + two glass circles 8 dp apart
                item(key = "header") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                        Text(pluralStringResource(R.plurals.library_n_songs, list.size, list.size), style = ts.section, color = Au.colors.text)
                        scanStatus(scan)?.let { Text(it, style = ts.secondary, color = Au.colors.muted, modifier = Modifier.padding(top = 4.dp)) }
                    }
                }
                item(key = "buttons") {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.auvalys.music.ui.components.InkPill(
                            stringResource(if (playingHere && player.isPlaying) R.string.library_pause else R.string.library_play),
                            Modifier.weight(1f),
                            icon = if (playingHere && player.isPlaying) com.auvalys.music.ui.icons.AuIcons.Pause else com.auvalys.music.ui.icons.AuIcons.Play,
                            enabled = list.isNotEmpty(),
                            iconSize = 24.dp,
                        ) { if (playingHere) player.toggle() else PlayerOps.play(context, coroutines, player, tracks, 0, false, title) }
                        com.auvalys.music.ui.components.GlassCircle(com.auvalys.music.ui.icons.AuIcons.Shuffle, stringResource(R.string.library_shuffle), iconSize = 24.dp, enabled = list.isNotEmpty()) {
                            PlayerOps.play(context, coroutines, player, tracks, 0, true, title)
                        }
                        com.auvalys.music.ui.components.GlassCircle(LibIcons.Refresh, stringResource(R.string.local_scan_again), iconSize = 24.dp, enabled = scan !is ScanState.Scanning) {
                            LocalScanner.start(context, graph)
                        }
                    }
                }
                if (list.isNotEmpty()) {
                    item(key = "sort") {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            SortControl(
                                current = sort,
                                options = LocalSort.entries,
                                label = { localSortLabel(it) },
                                descending = desc,
                                showDirection = true,
                                onSelect = { graph.prefs.put(LocalPrefs.SortBy, it) },
                                onToggleDirection = { graph.prefs.put(LocalPrefs.Desc, !desc) },
                            )
                        }
                    }
                }
                if (songs != null && list.isEmpty() && scan !is ScanState.Scanning) {
                    item(key = "empty") { EmptyMessage(stringResource(R.string.local_empty)) }
                }
                itemsIndexed(list, key = { _, s -> s.id }) { i, song ->
                    val current = player.current?.mediaId == song.id
                    SongItemRow(
                        song = song,
                        playing = current,
                        isPlaying = player.isPlaying,
                        showDownload = false,
                        lyingDots = true,
                        onClick = { PlayerOps.playOrToggle(context, coroutines, player, tracks, i, title) },
                        onMore = { Menus.openSong(song) },
                    )
                }
            }
            DraggableScrollbar(state.list, topPadding = com.auvalys.music.ui.components.topRoom(), bottomPadding = scope.bottomPadding.calculateBottomPadding())
        }
        PushedTopBar(title, onBack = scope.back, scrim = { com.auvalys.music.ui.components.pushedScrim(com.auvalys.music.ui.components.scrolledPx(state.list), density) })
    }
}
