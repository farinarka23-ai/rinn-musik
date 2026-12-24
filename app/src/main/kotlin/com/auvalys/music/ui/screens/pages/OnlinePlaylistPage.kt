package com.auvalys.music.ui.screens.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.room.withTransaction
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistRemoteEntity
import com.auvalys.music.core.db.PlaylistSongEntity
import com.auvalys.music.core.feature.Account
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.explore.ContentFilter
import com.auvalys.music.graph
import com.auvalys.music.ui.components.ItemActions
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Entry
import com.auvalys.music.ui.screens.common.EmptyMessage
import com.auvalys.music.ui.screens.common.LoadingMore
import com.auvalys.music.ui.screens.common.ProblemView
import com.auvalys.music.ui.screens.common.ShimmerRows
import com.auvalys.music.ui.screens.common.YtIcons
import com.auvalys.music.ui.screens.common.YtStore
import com.auvalys.music.ui.screens.common.bestUrl
import com.auvalys.music.ui.screens.common.problemText
import com.auvalys.music.ui.screens.common.say
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.PlaylistPage
import com.auvalys.engine.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An online YouTube playlist (9.3): first page, then the rest in the background; save to the library with the heart. */
internal class OnlineListState(private val scope: CoroutineScope, private val graph: AppGraph, val id: String) {
    var page by mutableStateOf<PlaylistPage?>(null)
        private set
    val tracks = mutableStateListOf<Track>()
    var error by mutableStateOf<Throwable?>(null)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    val stored: StateFlow<PlaylistEntity?> = graph.db.ytPages().storedPlaylist(id).stateIn(scope, SharingStarted.Eagerly, null)
    val marks = marksOf(graph).stateIn(scope, SharingStarted.Eagerly, Marks.NONE)

    init {
        load()
    }

    fun load() {
        error = null
        scope.launch {
            try {
                val p = graph.youtube.playlist(id)
                page = p
                tracks.clear()
                tracks += p.tracks.distinctBy { it.setVideoId ?: it.videoId }
                var token = p.continuation
                loadingMore = token != null
                while (token != null) {
                    val (more, next) = runCatching { graph.youtube.playlistMore(token) }.getOrNull() ?: break
                    val known = tracks.map { it.setVideoId ?: it.videoId }.toHashSet()
                    tracks += more.filter { (it.setVideoId ?: it.videoId) !in known }
                    token = next
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (page == null) error = e
            } finally {
                loadingMore = false
            }
        }
    }

    /** Heart: saves the list (name, cover, songs loaded so far) or removes the saved copy. */
    fun toggleSaved() {
        val p = page ?: return
        val context = graph.app
        scope.launch {
            val existing = stored.value
            withContext(Dispatchers.IO) {
                runCatching {
                    val db = graph.db
                    if (existing != null) {
                        if (!existing.editable) {
                            db.withTransaction {
                                db.playlists().clearEntries(existing.id)
                                db.playlists().delete(existing.id)
                                db.ytPages().deletePlaylistRemote(existing.id)
                            }
                        }
                        Account.active?.setSaved(id, false)
                    } else {
                        val songs = tracks.toList()
                        YtStore.saveTracks(graph, songs)
                        val now = System.currentTimeMillis()
                        db.withTransaction {
                            db.playlists().upsert(
                                PlaylistEntity(
                                    id = id,
                                    title = p.playlist.title,
                                    author = p.playlist.author?.name,
                                    thumbnailUrl = p.playlist.thumbnails.bestUrl(),
                                    remoteId = id,
                                    editable = p.editable,
                                    createdAt = now,
                                    updatedAt = now,
                                ),
                            )
                            db.playlists().clearEntries(id)
                            db.playlists().insertEntries(songs.mapIndexed { i, t -> PlaylistSongEntity(id, i, t.videoId, t.setVideoId, now) })
                            db.ytPages().upsertPlaylistRemote(PlaylistRemoteEntity(id, remoteCount = p.count, syncedAt = now))
                        }
                        Account.active?.setSaved(id, true)
                    }
                }.onFailure { context.say(context.problemText(it)) }
            }
            context.say(if (existing != null) R.string.pages_removed else R.string.pages_saved)
        }
    }
}

@Composable
internal fun OnlinePlaylistPage(
    entry: Entry,
    id: String,
    actions: ItemActions,
    onShuffle: (List<Track>) -> Unit,
    onBack: () -> Unit,
    bottomPadding: PaddingValues,
    nowPlaying: String?,
    screen: ScreenScope?,
) {
    val context = LocalContext.current
    val graph = context.graph
    val state = entry.keep("pages.online") { OnlineListState(it, graph, id) }
    val filter = ContentFilter.current(graph.prefs)
    val play = rememberPagePlay(screen, actions, onShuffle)
    val stored by state.stored.collectAsState()
    val marks by state.marks.collectAsState()
    val list = rememberLazyListState()
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val selection = remember { Selection() }
    val current = screen?.player?.current?.mediaId ?: nowPlaying
    val playing = screen?.player?.isPlaying == true
    val all = state.tracks
    // hide video songs removes rows; hide explicit keeps them visible but not playable (9.3)
    val visible = remember(all.size, filter) { all.indices.filter { !(filter.hideVideo && all[it].isVideo) } }
    val matches = rememberMatches(all, query)
    val shown = remember(visible, matches) { matches?.let { m -> visible.filter { it in m } } ?: visible }
    val playable = remember(shown, filter) { shown.filter { !(filter.hideExplicit && all[it].explicit) } }
    val playableTracks = remember(playable, all.size) { playable.map { all[it] } }
    val page = state.page
    val error = state.error

    Box(Modifier.fillMaxSize().background(Au.colors.background)) {
        when {
            page == null && error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ProblemView(error, state::load) }
            page == null -> Column(Modifier.padding(top = 96.dp)) { ShimmerRows(8) }
            else -> {
                val inThisList = current != null && all.any { it.videoId == current }
                LazyColumn(state = list, contentPadding = bottomPadding) {
                    if (!searching) {
                        item(key = "header") {
                            HeroHeader(page.playlist.thumbnails, page.playlist.title) {
                                val count = page.count ?: all.size
                                MetaLine(listOfNotNull(pluralStringResource(R.plurals.pages_songs, count, count), lengthText(context.resources, totalSeconds(all))).joinToString(" • "))
                                page.playlist.author?.let { a -> ArtistLinks(listOf(a)) { r -> screen?.open?.invoke(r) } }
                                page.description?.takeIf { it.isNotBlank() }?.let { FoldText(it, Modifier.padding(top = 8.dp)) }
                                HeroActions {
                                    InkPill(
                                        stringResource(if (inThisList && playing) R.string.pages_pause else R.string.pages_play),
                                        if (inThisList && playing) AuIcons.Pause else AuIcons.Play,
                                    ) { if (inThisList) play.toggle() else play.play(playableTracks) }
                                    if (!page.editable && id != "LM") {
                                        GlassCircle(if (stored != null) YtIcons.HeartFilled else YtIcons.Heart, stringResource(if (stored != null) R.string.pages_remove_library else R.string.pages_save_library)) { state.toggleSaved() }
                                    }
                                    GlassCircle(AuIcons.More, stringResource(R.string.pages_more)) { ItemMenus.open(page.playlist) }
                                }
                            }
                        }
                    }
                    if (shown.isEmpty()) item(key = "empty") { EmptyMessage(stringResource(if (matches != null) R.string.pages_no_match else R.string.pages_empty_list)) }
                    itemsIndexed(shown, key = { _, i -> "${all[i].setVideoId ?: all[i].videoId}:$i" }, contentType = { _, _ -> "song" }) { _, i ->
                        val t = all[i]
                        val enabled = !(filter.hideExplicit && t.explicit)
                        PageSongRow(
                            t,
                            actions,
                            onClick = {
                                when {
                                    selection.active -> selection.toggle(i)
                                    t.videoId == current -> play.toggle()
                                    else -> play.play(playableTracks, playableTracks.indexOfFirst { it === t }.coerceAtLeast(0))
                                }
                            },
                            onLongClick = { selection.longPress(i, shown) },
                            playing = t.videoId == current,
                            liked = t.videoId in marks.liked,
                            inLibrary = t.videoId in marks.library,
                            downloaded = t.videoId in marks.downloaded,
                            selected = if (selection.active) i in selection.keys else null,
                            enabled = enabled,
                        )
                    }
                    if (state.loadingMore) item(key = "more") { LoadingMore() }
                }
            }
        }
        when {
            selection.active ->
                SelectionBar(selection.keys.size, shown.all { it in selection.keys }, selection::clear, { on -> selection.setAll(shown, on) }, play) {
                    shown.filter { it in selection.keys }.map { all[it] }
                }
            searching -> ListSearchBar(query, { query = it }, stringResource(R.string.pages_search_hint)) {
                searching = false
                query = ""
            }
            else -> {
                val scrim = heroScrim(list, page == null)
                HeroBar(page?.playlist?.title.orEmpty(), scrim, onBack) {
                    BarCircle(AuIcons.Search, stringResource(R.string.pages_search), scrim) { searching = true }
                }
            }
        }
    }
    androidx.activity.compose.BackHandler(enabled = selection.active || searching) {
        if (selection.active) selection.clear() else {
            searching = false
            query = ""
        }
    }
}
