package com.auvalys.music.feature.playlists

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.downloads.Downloads
import com.auvalys.music.feature.downloads.SongCacheApi
import com.auvalys.music.feature.library.CoverImage
import com.auvalys.music.feature.library.Fab
import com.auvalys.music.feature.library.FilterChip
import com.auvalys.music.feature.library.LibIcons
import com.auvalys.music.feature.library.LibraryAccounts
import com.auvalys.music.feature.library.LibraryPrefs
import com.auvalys.music.feature.library.Msg
import com.auvalys.music.feature.library.PlayerOps
import com.auvalys.music.feature.library.SongSort
import com.auvalys.music.feature.library.toTrack
import com.auvalys.music.feature.library.totalLength
import com.auvalys.music.feature.menus.ListPageMenu
import com.auvalys.music.feature.menus.MenuContext
import com.auvalys.music.feature.menus.PageMenuKind
import com.auvalys.music.feature.menus.SelectionKind
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Play / Pause / Shuffle / More header shared by the collection pages. */
@Composable
private fun CollectionHeader(scope: ScreenScope, title: String, songs: List<SongEntity>, queueTitle: String, cover: String?, onMore: () -> Unit, withLength: Boolean = true) {
    val context = LocalContext.current
    val ui = androidx.compose.runtime.rememberCoroutineScope()
    val ids = remember(songs) { songs.mapTo(HashSet()) { it.id } }
    val fromHere = PlayerOps.playingFrom(scope.player, ids)
    val totalSec = remember(songs) { songs.sumOf { (it.durationSec ?: 0).toLong() } }
    ListHeaderBlock(
        cover = null,
        coverUrl = cover,
        title = title,
        line = pluralStringResource(R.plurals.library_n_songs, songs.size, songs.size) + if (withLength && totalSec > 0) " • " + totalLength(totalSec) else "",
        playing = fromHere && scope.player.isPlaying,
        enabled = songs.isNotEmpty(),
        onPlay = {
            if (fromHere) scope.player.toggle() else PlayerOps.play(context, ui, scope.player, songs.map { it.toTrack() }, 0, false, queueTitle)
        },
        onShuffle = { PlayerOps.play(context, ui, scope.player, songs.map { it.toTrack() }, 0, true, queueTitle) },
        onMore = onMore,
    )
}

/** The sort row of the automatic and cache lists (spec 8.7): the shared song sort with its direction arrow. */
@Composable
private fun SongSortRow(scope: ScreenScope): @Composable androidx.compose.foundation.layout.RowScope.() -> Unit {
    val prefs = scope.graph.prefs
    val sort by prefs.state(LibraryPrefs.SongSortBy)
    val desc by prefs.state(LibraryPrefs.SongDesc)
    return {
        com.auvalys.music.feature.library.SortControl(
            sort,
            SongSort.entries,
            { com.auvalys.music.feature.library.songSortLabel(it) },
            desc,
            true,
            { prefs.put(LibraryPrefs.SongSortBy, it) },
            { prefs.put(LibraryPrefs.SongDesc, !desc) },
            fill = true,
            modifier = Modifier.weight(1f).padding(end = 16.dp),
        )
    }
}

/** Liked / Downloaded / Uploaded / Episodes for later (9.4). */
@Composable
fun AutoPlaylistScreen(scope: ScreenScope) {
    val graph = scope.graph
    val context = LocalContext.current
    val kind = scope.args["kind"] ?: "liked"
    val prefs = graph.prefs
    val sort by prefs.state(LibraryPrefs.SongSortBy)
    val desc by prefs.state(LibraryPrefs.SongDesc)
    val hideExplicit by prefs.state(LibraryPrefs.HideExplicit)
    val hideVideo by prefs.state(LibraryPrefs.HideVideoSongs)
    val source =
        remember(kind) {
            val songs = graph.db.songs()
            when (kind) {
                "downloaded" ->
                    songs.downloaded().combine(graph.db.downloads().all()) { list, dl ->
                        val done = dl.associate { it.songId to (it.doneAt ?: it.createdAt) }
                        list.filter { !it.episode }.map { it to done[it.id] }
                    }
                "uploaded" -> songs.uploaded().map { l -> l.map { it to it.addedAt } }
                "later" -> songs.episodesForLater().map { l -> l.map { it to it.addedAt } }
                else -> songs.liked().map { l -> l.map { it to it.likedAt } }
            }
        }
    val raw by source.collectAsState(initial = null)
    val rows by produceState<List<ListRow>?>(null, raw, sort, desc, hideExplicit, hideVideo) {
        val r = raw ?: return@produceState
        value =
            withContext(Dispatchers.Default) {
                val dates = r.associate { (s, d) -> s.id to d }
                val list = r.map { it.first }.filter { !(hideExplicit && it.explicit) && !(hideVideo && it.isVideo) }
                sortSongs(list, sort, desc, byAlbumToo = kind == "liked") { dates[it.id] }.map { ListRow(it.id, it) }
            }
    }
    val title =
        stringResource(
            when (kind) {
                "downloaded" -> R.string.library_downloaded_songs
                "uploaded" -> R.string.library_uploaded_songs
                "later" -> R.string.library_episodes_later
                else -> R.string.library_liked_songs
            },
        )
    val syncKind = when (kind) {
        "liked" -> "liked"
        "uploaded" -> "uploads"
        "later" -> "later"
        else -> null
    }
    LaunchedEffect(syncKind) { if (syncKind != null) runCatching { LibraryAccounts.active?.syncList(syncKind) } }
    var menu by remember { mutableStateOf(false) }
    val songs = rows.orEmpty().map { it.song }
    SongListPage(
        scope = scope,
        title = title,
        rows = rows,
        queueTitle = title,
        emptyText = stringResource(R.string.playlists_empty_auto),
        selectionKind = if (kind == "uploaded") SelectionKind.UPLOADS else SelectionKind.STORED,
        menuContext = { MenuContext(uploads = kind == "uploaded") },
        header = { CollectionHeader(scope, title, songs, title, songs.firstOrNull()?.thumbnailUrl, onMore = { menu = true }) },
        barActions = SongSortRow(scope),
        onRefresh = if (syncKind != null && LibraryAccounts.active != null) ({ LibraryAccounts.active?.syncList(syncKind, force = true) }) else null,
        fab = { state ->
            if (kind == "uploaded") {
                val visible by com.auvalys.music.ui.components.rememberShowOnScrollUp(state)
                UploadButton(scope, visible = visible)
            }
        },
    )
    if (menu) ListPageMenu(scope, PageMenuKind.AUTO, title, songs) { menu = false }
}

/** Upload button + flow of the Uploaded list (7.4). */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.UploadButton(scope: ScreenScope, visible: Boolean) {
    val graph = scope.graph
    val context = LocalContext.current
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var progress by remember { mutableStateOf<Triple<Int, Int, String>?>(null) }
    var fraction by remember { mutableStateOf(0f) }
    var complete by remember { mutableStateOf(false) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
            if (uris.isEmpty()) return@rememberLauncherForActivityResult
            val extras = LibraryAccounts.active ?: return@rememberLauncherForActivityResult Msg.show(context, R.string.menus_msg_not_available)
            job =
                graph.scope.launch {
                    var ok = 0
                    uris.forEachIndexed { i, uri ->
                        val (name, size) = withContext(Dispatchers.IO) { nameAndSize(context, uri) }
                        val ext = name.substringAfterLast('.', "").lowercase()
                        if (ext !in setOf("mp3", "m4a", "wma", "flac", "ogg")) {
                            Msg.show(context, context.getString(R.string.playlists_upload_unsupported, name))
                            return@forEachIndexed
                        }
                        if (size >= 314_572_800L) {
                            Msg.show(context, context.getString(R.string.playlists_upload_too_large, name))
                            return@forEachIndexed
                        }
                        progress = Triple(i + 1, uris.size, name)
                        fraction = 0f
                        val r =
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    extras.upload(name, size, { context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("cannot open $name") }) { fraction = it }
                                }
                            }
                        if (r.isSuccess) ok++ else if (r.exceptionOrNull() !is kotlinx.coroutines.CancellationException) Msg.show(context, context.getString(R.string.playlists_upload_failed, name))
                    }
                    if (ok > 0) {
                        complete = true
                        delay(1_000)
                        Msg.show(context, context.getString(R.string.playlists_upload_done, ok))
                        runCatching { extras.syncList("uploads", force = true) }
                    }
                    complete = false
                    progress = null
                    job = null
                }
        }
    Fab(LibIcons.Upload, stringResource(R.string.playlists_upload), scope.bottomPadding.calculateBottomPadding(), visible = visible) {
        picker.launch(arrayOf("audio/*"))
    }
    progress?.let { (i, n, name) ->
        val cancel = {
            job?.cancel()
            job = null
            progress = null
        }
        LibDialog(
            title = stringResource(if (complete) R.string.playlists_upload_complete else R.string.playlists_uploading),
            onDismiss = cancel,
            confirmText = if (complete) null else stringResource(R.string.library_cancel),
            onConfirm = cancel,
        ) {
            Column {
                Text(stringResource(R.string.playlists_upload_i_of_n, i, n), style = Au.type.small, color = Au.colors.muted)
                Text(name, style = Au.type.body, color = Au.colors.text, maxLines = 1)
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(progress = { if (complete) 1f else fraction }, color = Au.colors.accent, trackColor = Au.colors.surfaceHigh, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

private fun nameAndSize(context: android.content.Context, uri: Uri): Pair<String, Long> {
    var name = uri.lastPathSegment ?: "audio"
    var size = 0L
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.let { name = it }
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
    }
    return name to size
}

/** Cached (9.5): songs fully in the player cache, checked on every visit. */
@Composable
fun CachedScreen(scope: ScreenScope) {
    val graph = scope.graph
    val context = LocalContext.current
    val sort by graph.prefs.state(LibraryPrefs.SongSortBy)
    val desc by graph.prefs.state(LibraryPrefs.SongDesc)
    var verified by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        runCatching { SongCacheApi.verify(context, graph) }
        verified = true
    }
    val source = remember { graph.db.songs().cached().combine(graph.db.downloads().cachedFlow()) { s, c -> s to c.associate { it.songId to it.cachedAt } } }
    val raw by source.collectAsState(initial = null)
    val rows by produceState<List<ListRow>?>(null, raw, sort, desc, verified) {
        val (songs, dates) = raw ?: return@produceState
        if (!verified) return@produceState
        value =
            withContext(Dispatchers.Default) {
                // downloaded songs are never "cached"
                val list = songs.filter { !Downloads.isDownloaded(it.id) }
                val sorted = if (sort == SongSort.ADDED) list.sortedByDescending { dates[it.id] ?: 0L }.let { if (desc) it else it.reversed() } else sortSongs(list, sort, desc) { dates[it.id] }
                sorted.map { ListRow(it.id, it) }
            }
    }
    val title = stringResource(R.string.library_cached_songs)
    var menu by remember { mutableStateOf(false) }
    val songs = rows.orEmpty().map { it.song }
    SongListPage(
        scope = scope,
        title = title,
        rows = rows,
        queueTitle = title,
        emptyText = stringResource(R.string.playlists_empty_cached),
        selectionKind = SelectionKind.CACHE,
        menuContext = { MenuContext(fromCache = true) },
        header = { CollectionHeader(scope, title, songs, title, songs.firstOrNull()?.thumbnailUrl, onMore = { menu = true }, withLength = false) },
        barActions = SongSortRow(scope),
    )
    if (menu) ListPageMenu(scope, PageMenuKind.CACHED, title, songs) { menu = false }
}

private enum class TopPeriod(val label: Int, val ms: Long) {
    ALL(R.string.playlists_top_all, 0),
    DAY(R.string.playlists_top_day, 86_400_000L),
    WEEK(R.string.playlists_top_week, 7 * 86_400_000L),
    MONTH(R.string.playlists_top_month, 30 * 86_400_000L),
    YEAR(R.string.playlists_top_year, 365 * 86_400_000L),
}

/** My Top N (9.6): ranked by listening time over a period; the period resets on every visit. */
@Composable
fun TopScreen(scope: ScreenScope) {
    val graph = scope.graph
    val n by graph.prefs.state(LibraryPrefs.TopLength)
    val hideVideo by graph.prefs.state(LibraryPrefs.HideVideoSongs)
    var period by remember { mutableStateOf(TopPeriod.ALL) }
    val flow =
        remember(period, n, hideVideo) {
            val limit = n.coerceIn(1, 100)
            val songs = graph.db.songs()
            if (period == TopPeriod.ALL) songs.topAllTime(limit, !hideVideo) else songs.topSince(System.currentTimeMillis() - period.ms, limit, !hideVideo)
        }
    val ranked by flow.collectAsState(initial = null)
    val rows = remember(ranked) { ranked?.mapIndexed { i, r -> ListRow(r.song.id, r.song, rank = i + 1) } }
    val title = stringResource(R.string.library_my_top, n.coerceIn(1, 100))
    var menu by remember { mutableStateOf(false) }
    val songs = rows.orEmpty().map { it.song }
    SongListPage(
        scope = scope,
        title = title,
        rows = rows,
        queueTitle = title,
        emptyText = stringResource(R.string.playlists_empty_top),
        showRank = true,
        header = { CollectionHeader(scope, title, songs, title, songs.firstOrNull()?.thumbnailUrl, onMore = { menu = true }) },
        barActions = {
            // the period as a sort control without the direction arrow (spec 8.8)
            com.auvalys.music.feature.library.SortControl(period, TopPeriod.entries, { stringResource(it.label) }, false, false, { period = it }, {}, fill = true, modifier = Modifier.weight(1f).padding(end = 16.dp))
        },
    )
    if (menu) ListPageMenu(scope, PageMenuKind.TOP, title, songs) { menu = false }
}
