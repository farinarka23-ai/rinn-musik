package com.auvalys.music.ui.screens.pages

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.room.withTransaction
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.feature.Account
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.explore.ContentFilter
import com.auvalys.music.graph
import com.auvalys.music.ui.components.ItemActions
import com.auvalys.music.ui.components.ItemCard
import com.auvalys.music.ui.components.ShelfHeader
import com.auvalys.music.ui.components.ShelfView
import com.auvalys.music.ui.components.formatDuration
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Entry
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.common.EmptyMessage
import com.auvalys.music.ui.screens.common.ProblemView
import com.auvalys.music.ui.screens.common.YtIcons
import com.auvalys.music.ui.screens.common.YtStore
import com.auvalys.music.ui.screens.common.isPhoneSong
import com.auvalys.music.ui.screens.common.moreRoute
import com.auvalys.music.ui.screens.common.say
import com.auvalys.music.ui.screens.common.toAlbum
import com.auvalys.music.ui.screens.common.toTrack
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.AlbumPage
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.Track
import com.auvalys.engine.net.YtException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The album page (6.1). The stored album and its tracks show at once (also offline); every open fetches it again from
 * YouTube and stores it (kept out of the library unless it is in it). "Not found" deletes a stored album that is not
 * in the library. The automix / up-next after the last track belongs to playback and is not started here.
 */
internal class AlbumState(private val scope: CoroutineScope, private val graph: AppGraph, val id: String) {
    val phone = isPhoneSong(id)

    var page by mutableStateOf<AlbumPage?>(null)
        private set
    var error by mutableStateOf<Throwable?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var album by mutableStateOf<AlbumEntity?>(null)
        private set

    /** The stored tracks in album order (empty until stored). */
    var stored by mutableStateOf<List<Track>>(emptyList())
        private set
    var dbReady by mutableStateOf(false)
        private set

    val selection = Selection()
    val marks: StateFlow<Marks> = marksOf(graph).stateIn(scope, SharingStarted.WhileSubscribed(5_000), Marks.NONE)

    init {
        scope.launch { graph.db.albums().observe(id).catch { emit(null) }.collect { album = it } }
        scope.launch {
            graph.db.ytPages().albumSongs(id)
                .map { rows -> rows.map { it.toTrack() } }
                .flowOn(Dispatchers.Default)
                .catch { emit(emptyList()) }
                .collect {
                    stored = it
                    dbReady = true
                }
        }
        load()
    }

    fun load() {
        if (phone || loading) return
        loading = true
        error = null
        scope.launch {
            try {
                val p = withContext(Dispatchers.IO) { graph.youtube.album(id) }
                page = p
                YtStore.saveAlbum(graph, p)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Auvalys", "album $id failed", e)
                if (e is YtException && e.status == 404) dropIfNotSaved()
                error = e
            } finally {
                loading = false
            }
        }
    }

    /** YouTube says the album is gone: forget the stored copy unless the user keeps it in the library. */
    private suspend fun dropIfNotSaved() {
        withContext(Dispatchers.IO) {
            runCatching {
                val db = graph.db
                db.withTransaction {
                    val a = db.ytPages().album(id)
                    if (a != null && a.savedAt == null) {
                        db.ytPages().clearAlbumSongs(id)
                        db.ytPages().deleteAlbum(id)
                    }
                }
            }
        }
    }

    /** Heart: saves or removes the album in the library, locally first, then on YouTube. */
    fun toggleSaved(context: Context) {
        val a = album
        val p = page
        if (a == null && p == null) return
        val on = a?.savedAt == null
        graph.scope.launch {
            if (a == null && p != null) {
                YtStore.saveAlbum(graph, p, saved = on)
            } else {
                withContext(Dispatchers.IO) { runCatching { graph.db.ytPages().setAlbumSaved(id, if (on) System.currentTimeMillis() else null) } }
            }
            if (!phone) runCatching { Account.active?.setSaved(p?.playlistId ?: a?.playlistId ?: id, on) }
        }
        context.say(if (on) R.string.pages_saved else R.string.pages_removed)
    }
}

@Composable
internal fun AlbumPage(
    entry: Entry,
    id: String,
    actions: ItemActions,
    onShuffle: (List<Track>) -> Unit,
    open: (Route) -> Unit,
    onBack: () -> Unit,
    bottomPadding: PaddingValues,
    nowPlaying: String?,
    screen: ScreenScope?,
) {
    val context = LocalContext.current
    val graph = context.graph
    val state = entry.keep("pages.album") { AlbumState(it, graph, id) }
    val filter = ContentFilter.current(graph.prefs)
    val marks by state.marks.collectAsState()
    val play = rememberPagePlay(screen, actions, onShuffle)
    val current = screen?.player?.current?.mediaId ?: nowPlaying
    val isPlaying = screen?.player?.isPlaying == true
    val page = state.page
    val stored = state.album
    val all = state.stored.ifEmpty { page?.tracks.orEmpty() }
    val visible = remember(all, filter) { all.indices.filter { filter.keep(all[it]) } }
    val visibleTracks = remember(visible, all) { visible.map { all[it] } }
    val album = remember(page, stored) { page?.album ?: stored?.toAlbum() }
    val selection = state.selection
    BackHandler(enabled = selection.active) { selection.clear() }
    val list = rememberLazyListState()
    val scrim = heroScrim(list, opaque = false)
    val title = album?.title.orEmpty()
    var selMenu by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        if (album == null && all.isEmpty()) {
            val err = state.error
            when {
                err != null && !state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ProblemView(err, { state.load() }) }
                state.phone && state.dbReady -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { EmptyMessage(stringResource(R.string.pages_nothing_here)) }
                else -> Box(Modifier.fillMaxWidth().statusBarsPadding().padding(top = com.auvalys.music.ui.components.TopBarHeight).padding(32.dp), contentAlignment = Alignment.TopCenter) { com.auvalys.music.ui.components.ContainedLoader() }
            }
            HeroBar("", { 0f }, onBack)
        } else {
            val albumArtists = album?.artists?.joinToString(", ") { it.name }.orEmpty()
            val versions = page?.otherVersions.orEmpty()
            val shelves =
                remember(page) {
                    page?.let { p ->
                        val ids = p.otherVersions.map { it.browseId }.toSet()
                        p.shelves.filterNot { s -> ids.isNotEmpty() && s.items.filterIsInstance<Album>().map { it.browseId }.containsAll(ids) }
                    }.orEmpty()
                }
            LazyColumn(state = list, contentPadding = bottomPadding, modifier = Modifier.fillMaxSize()) {
                item(key = "header") {
                    HeroHeader(album?.thumbnails.orEmpty(), title) {
                        ArtistLinks(album?.artists.orEmpty(), open)
                        val songs = pluralStringResource(R.plurals.pages_songs, all.size, all.size)
                        val meta = listOfNotNull(album?.year?.toString(), songs.takeIf { all.isNotEmpty() }, lengthText(context.resources, totalSeconds(all)))
                        MetaLine(meta.joinToString(" • "))
                        HeroActions {
                            val mine = current != null && visibleTracks.any { it.videoId == current }
                            val pause = mine && isPlaying
                            InkPill(stringResource(if (pause) R.string.pages_pause else R.string.pages_play), if (pause) AuIcons.Pause else AuIcons.Play) {
                                if (mine) play.toggle() else play.play(visibleTracks)
                            }
                            val saved = stored?.savedAt != null
                            GlassCircle(
                                if (saved) YtIcons.HeartFilled else YtIcons.Heart,
                                stringResource(if (saved) R.string.pages_remove_library else R.string.pages_save_library),
                            ) { state.toggleSaved(context) }
                            if (ItemMenus.available && album != null) GlassCircle(AuIcons.MoreHoriz, stringResource(R.string.pages_more)) { ItemMenus.open(album) }
                        }
                    }
                }
                if (all.isEmpty() && !state.loading) item(key = "none") { EmptyMessage(stringResource(R.string.pages_album_empty)) }
                items(visible.size, key = { k -> "t${visible[k]}" }, contentType = { "track" }) { k ->
                    val i = visible[k]
                    val t = all[i]
                    PageSongRow(
                        t,
                        actions,
                        number = i + 1,
                        playing = t.videoId == current,
                        liked = t.videoId in marks.liked,
                        inLibrary = t.videoId in marks.library,
                        downloaded = t.videoId in marks.downloaded,
                        selected = if (selection.active) i in selection.keys else null,
                        subtitle = rowSubtitle(t),
                        isPlaying = isPlaying,
                        selectedTint = false,
                        onSelect = { selection.toggle(i) },
                        onClick = {
                            when {
                                selection.active -> selection.toggle(i)
                                t.videoId == current -> play.toggle()
                                else -> play.play(visibleTracks, k)
                            }
                        },
                        onLongClick = { selection.longPress(i, visible) },
                    )
                }
                if (versions.isNotEmpty()) {
                    item(key = "versions") {
                        Column {
                            com.auvalys.music.ui.components.SectionTitle(stringResource(R.string.pages_other_versions))
                            LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                                itemsIndexed(versions, key = { i, a -> "$i:${a.browseId}" }) { _, a -> ItemCard(a, actions, emptyList()) }
                            }
                        }
                    }
                }
            }
            if (selection.active) {
                SelectionBar(
                    count = selection.keys.size,
                    allSelected = visible.isNotEmpty() && visible.all { it in selection.keys },
                    onClose = { selection.clear() },
                    onSelectAll = { on -> selection.setAll(visible, on) },
                    play = play,
                    onMenu = if (screen != null) ({ selMenu = true }) else null,
                    chosen = { visible.filter { it in selection.keys }.map { all[it] } },
                )
                if (selMenu && screen != null) {
                    com.auvalys.music.feature.menus.OnlineSelectionMenuSheet(screen, visible.filter { it in selection.keys }.map { all[it] }, onDismiss = { selMenu = false }, onDone = { selMenu = false; selection.clear() })
                }
            } else {
                HeroBar(title, scrim, onBack)
            }
        }
    }
}

/** Track rows of an album show the artists only when they differ from the album's. */
private fun albumRowSubtitle(t: Track, albumArtists: String): String =
    listOfNotNull(
        t.artistNames.takeIf { it.isNotEmpty() && it != albumArtists },
        formatDuration(t.durationSec).takeIf { it.isNotEmpty() },
    ).joinToString(" • ")

/** Artist names of a header; each one with an id opens its artist page. */
@Composable
internal fun ArtistLinks(artists: List<ArtistRef>, open: (Route) -> Unit) {
    if (artists.isEmpty()) return
    val openNow by rememberUpdatedState(open)
    val color = Au.colors.text
    val text =
        remember(artists, color) {
            buildAnnotatedString {
                artists.forEachIndexed { i, a ->
                    if (i > 0) append(if (i == artists.lastIndex) " dan " else ", ")
                    val aid = a.id
                    if (aid.isNullOrEmpty()) {
                        append(a.name)
                    } else {
                        withLink(LinkAnnotation.Clickable(aid, TextLinkStyles(SpanStyle(color = color))) { openNow(Route.Artist(aid)) }) { append(a.name) }
                    }
                }
            }
        }
    // 5 dp under the title, as measured on the old album page
    Text(text, style = com.auvalys.music.ui.components.Ts.rowTitle, color = Au.colors.text, modifier = Modifier.padding(top = 5.dp))
}
