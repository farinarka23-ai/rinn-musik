package com.auvalys.music.feature.podcasts

import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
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
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.ArtistExtraEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.Account
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.graph
import com.auvalys.music.ui.components.ItemActions
import com.auvalys.music.ui.components.formatDuration
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Entry
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.common.EmptyMessage
import com.auvalys.music.ui.screens.common.LoadingMore
import com.auvalys.music.ui.screens.common.PageTopBar
import com.auvalys.music.ui.screens.common.ProblemView
import com.auvalys.music.ui.screens.common.ShimmerRows
import com.auvalys.music.ui.screens.common.YtIcons
import com.auvalys.music.ui.screens.common.say
import com.auvalys.music.ui.screens.common.toPodcastEntity
import com.auvalys.music.ui.screens.common.toTrack
import com.auvalys.music.ui.screens.pages.BarCircle
import com.auvalys.music.ui.screens.pages.FoldText
import com.auvalys.music.ui.screens.pages.GlassCircle
import com.auvalys.music.ui.screens.pages.HeroActions
import com.auvalys.music.ui.screens.pages.HeroBar
import com.auvalys.music.ui.screens.pages.HeroHeader
import com.auvalys.music.ui.screens.pages.InkPill
import com.auvalys.music.ui.screens.pages.ListSearchBar
import com.auvalys.music.ui.screens.pages.MetaLine
import com.auvalys.music.ui.screens.pages.PageSongRow
import com.auvalys.music.ui.screens.pages.fold
import com.auvalys.music.ui.screens.pages.heroScrim
import com.auvalys.music.ui.screens.pages.rememberPagePlay
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.PodcastPage as ShowPage
import com.auvalys.engine.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun episodeLine(t: Track): String = listOfNotNull(t.published, formatDuration(t.durationSec).takeIf { it.isNotEmpty() }).joinToString(" • ")

/** One podcast show (6.4), always fetched fresh. */
internal class PodcastState(private val scope: CoroutineScope, private val graph: AppGraph, val id: String) {
    var page by mutableStateOf<ShowPage?>(null)
        private set
    val episodes = mutableStateListOf<Track>()
    var error by mutableStateOf<Throwable?>(null)
        private set
    private var token: String? = null
    var loadingMore by mutableStateOf(false)
        private set
    val saved = graph.db.ytPodcasts().observe(id).map { it?.savedAt != null }.stateIn(scope, SharingStarted.Eagerly, false)

    init {
        load()
    }

    fun load() {
        error = null
        scope.launch {
            try {
                val p = graph.youtube.podcast(id)
                page = p
                episodes.clear()
                episodes += p.episodes
                token = p.continuation
                withContext(Dispatchers.IO) {
                    runCatching { graph.db.ytPodcasts().upsert(p.podcast.toPodcastEntity(graph.db.ytPodcasts().get(id))) }
                }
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
            val next = runCatching { graph.youtube.podcastMore(t) }.getOrNull()
            if (next != null) {
                val known = episodes.map { it.videoId }.toHashSet()
                episodes += next.first.filter { it.videoId !in known }
            }
            token = next?.second
            loadingMore = false
        }
    }

    val hasMore: Boolean get() = token != null

    fun toggleSaved() {
        val show = page?.podcast ?: return
        val on = !saved.value
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val dao = graph.db.ytPodcasts()
                    dao.upsert(show.toPodcastEntity(dao.get(id)).copy(savedAt = if (on) System.currentTimeMillis() else null))
                }
                Account.active?.setPodcastSaved(id, on)
            }
            graph.app.say(if (on) R.string.podcasts_saved else R.string.podcasts_removed)
        }
    }

    /** "View channel": the author's artist page, marked as a podcast channel. */
    fun channelRoute(): Route? {
        val author = page?.podcast?.author?.id ?: return null
        scope.launch(Dispatchers.IO) {
            runCatching {
                graph.db.ytPages().insertArtistIfAbsent(ArtistEntity(author, page?.podcast?.author?.name.orEmpty()))
                val extra = graph.db.ytPages().artistExtra(author) ?: ArtistExtraEntity(author)
                graph.db.ytPages().upsertArtistExtra(extra.copy(podcastChannel = true))
            }
        }
        return Route.Artist(author)
    }
}

@Composable
internal fun PodcastPage(entry: Entry, id: String, actions: ItemActions, open: (Route) -> Unit, onBack: () -> Unit, bottomPadding: PaddingValues, screen: ScreenScope?) {
    val context = LocalContext.current
    val graph = context.graph
    val state = entry.keep("podcast:$id") { PodcastState(it, graph, id) }
    val saved by state.saved.collectAsState()
    val play = rememberPagePlay(screen, actions)
    val list = rememberLazyListState()
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val current = screen?.player?.current?.mediaId
    val q = fold(query.trim())
    val shown = remember(state.episodes.size, q) { if (q.isEmpty()) state.episodes.toList() else state.episodes.filter { fold(it.title).contains(q) || fold(it.artistNames).contains(q) } }
    val nearEnd by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 4 } == true } }
    LaunchedEffect(nearEnd, state.episodes.size) { if (nearEnd && state.hasMore && q.isEmpty()) state.more() }
    val page = state.page
    val error = state.error

    Box(Modifier.fillMaxSize().background(Au.colors.background)) {
        when {
            page == null && error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ProblemView(error, state::load) }
            page == null ->
                Box(Modifier.fillMaxWidth().statusBarsPadding().padding(top = com.auvalys.music.ui.components.TopBarHeight).padding(32.dp), contentAlignment = Alignment.TopCenter) {
                    com.auvalys.music.ui.components.ContainedLoader()
                }
            else ->
                LazyColumn(state = list, contentPadding = bottomPadding) {
                    if (!searching) {
                        item(key = "header") {
                            // spec 7.1: the author on its own line, the episode count as the meta line, no description;
                            // the library pill (filled / outline) and one circle that opens the channel
                            HeroHeader(page.podcast.thumbnails, page.podcast.title, px = 1080) {
                                page.podcast.author?.name?.takeIf { it.isNotBlank() }?.let { com.auvalys.music.ui.components.HeroSubtitle(it, maxLines = 1) }
                                val n = page.podcast.count ?: state.episodes.size
                                MetaLine(page.podcast.subtitle?.takeIf { it.isNotBlank() } ?: pluralStringResource(R.plurals.podcasts_episodes, n, n))
                                HeroActions {
                                    InkPill(
                                        stringResource(if (saved) R.string.podcasts_remove_library else R.string.podcasts_add_library),
                                        if (saved) com.auvalys.music.ui.components.SpecIcons.LibraryAddCheck else com.auvalys.music.ui.components.SpecIcons.LibraryAdd,
                                        ink = !saved,
                                    ) { state.toggleSaved() }
                                    GlassCircle(YtIcons.Person, stringResource(R.string.podcasts_view_channel)) { state.channelRoute()?.let(open) }
                                }
                            }
                        }
                    }
                    if (shown.isEmpty() && q.isEmpty()) item(key = "empty") { EmptyMessage(stringResource(R.string.podcasts_empty)) }
                    itemsIndexed(shown, key = { i, t -> "${t.videoId}:$i" }) { i, t ->
                        PageSongRow(
                            t,
                            actions,
                            onClick = { if (t.videoId == current) play.toggle() else play.play(shown, i) },
                            onLongClick = { ItemMenus.open(t) },
                            playing = t.videoId == current,
                            isPlaying = screen?.player?.isPlaying == true,
                            subtitle = listOfNotNull(t.artistNames.takeIf { it.isNotBlank() }, com.auvalys.music.ui.components.formatDuration(t.durationSec).takeIf { it.isNotEmpty() }).joinToString(" • "),
                        )
                    }
                }
        }
        if (searching) {
            ListSearchBar(query, { query = it }, stringResource(R.string.podcasts_search_hint)) {
                searching = false
                query = ""
            }
        } else {
            val scrim = heroScrim(list, page == null)
            HeroBar(page?.podcast?.title.orEmpty(), scrim, onBack) { BarCircle(AuIcons.Search, stringResource(R.string.pages_search), scrim) { searching = true } }
        }
    }
    androidx.activity.compose.BackHandler(enabled = searching) {
        searching = false
        query = ""
    }
}

/** "New episodes" (RDPN) and "Episodes for later" (SE); the latter falls back to the episodes saved on this phone. */
@Composable
internal fun EpisodesPage(entry: Entry, id: String, actions: ItemActions, onBack: () -> Unit, bottomPadding: PaddingValues, screen: ScreenScope?) {
    val context = LocalContext.current
    val graph = context.graph
    val loader =
        entry.keep("episodes:$id") { s ->
            com.auvalys.music.ui.screens.common.YtLoader(s) {
                val remote =
                    if (graph.youtube.signedIn) {
                        runCatching { if (id == "SE") graph.youtube.savedEpisodes().second else graph.youtube.newEpisodes().second }.getOrNull()
                    } else {
                        null
                    }
                remote ?: if (id == "SE") {
                    withContext(Dispatchers.IO) { graph.db.ytPodcasts().laterEpisodes().map(SongEntity::toTrack) }
                } else {
                    emptyList()
                }
            }
        }
    val play = rememberPagePlay(screen, actions)
    val current = screen?.player?.current?.mediaId
    Column(Modifier.fillMaxSize().background(Au.colors.background)) {
        PageTopBar(stringResource(if (id == "SE") R.string.podcasts_saved_episodes else R.string.podcasts_new_episodes), onBack)
        com.auvalys.music.ui.screens.common.YtLoadBox(loader.state, { loader.reload() }) { episodes ->
            LazyColumn(contentPadding = bottomPadding) {
                if (episodes.isEmpty()) item(key = "empty") { EmptyMessage(stringResource(if (id == "SE") R.string.podcasts_no_saved else R.string.podcasts_no_new)) }
                itemsIndexed(episodes, key = { i, t -> "${t.videoId}:$i" }) { i, t ->
                    PageSongRow(
                        t,
                        actions,
                        onClick = { if (t.videoId == current) play.toggle() else play.play(episodes, i) },
                        onLongClick = { ItemMenus.open(t) },
                        playing = t.videoId == current,
                        subtitle = listOfNotNull(t.album?.title, episodeLine(t).takeIf { it.isNotEmpty() }).joinToString(" • "),
                    )
                }
            }
        }
    }
}
