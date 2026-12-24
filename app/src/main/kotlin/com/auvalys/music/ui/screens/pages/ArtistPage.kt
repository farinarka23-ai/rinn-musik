package com.auvalys.music.ui.screens.pages

import com.auvalys.music.ui.components.FloatingStack
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import com.auvalys.music.ui.components.ProvideRowContext
import android.content.Context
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.room.withTransaction
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.ArtistExtraEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.Account
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.explore.ContentFilter
import com.auvalys.music.feature.explore.ContentPrefs
import com.auvalys.music.graph
import com.auvalys.music.ui.components.ItemActions
import com.auvalys.music.ui.components.ItemCard
import com.auvalys.music.ui.components.ShelfHeader
import com.auvalys.music.ui.components.formatDuration
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Entry
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.common.EmptyMessage
import com.auvalys.music.ui.screens.common.ProblemView
import com.auvalys.music.ui.screens.common.ShimmerRows
import com.auvalys.music.ui.screens.common.YtIcons
import com.auvalys.music.ui.screens.common.YtJson
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.screens.common.isPhoneSong
import com.auvalys.music.ui.screens.common.problemText
import com.auvalys.music.ui.screens.common.say
import com.auvalys.music.ui.screens.common.thumbsOf
import com.auvalys.music.ui.screens.common.toAlbum
import com.auvalys.music.ui.screens.common.toArtistEntity
import com.auvalys.music.ui.screens.common.toTrack
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.ArtistPage
import com.auvalys.engine.model.Link
import com.auvalys.engine.model.Shelf
import com.auvalys.engine.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** The stored copy of an artist page (artist_extra.pageJson): shown instantly, then replaced by a fresh fetch. */
@Serializable
internal data class ArtistSnapshot(
    val artist: Artist,
    val description: String? = null,
    val shelves: List<Shelf> = emptyList(),
    val shuffle: Link? = null,
    val radio: Link? = null,
    val channelId: String? = null,
    val subscribed: Boolean = false,
    val subscribers: String? = null,
    val monthlyListeners: String? = null,
)

internal fun ArtistPage.toSnapshot() = ArtistSnapshot(artist, description, shelves, shuffle, radio, channelId, subscribed, subscribers, monthlyListeners)

/** A section shown as song rows (not videos or episodes, which are carousels). */
internal fun isSongShelf(s: Shelf): Boolean = s.items.isNotEmpty() && s.items.all { it is Track && !it.isVideo && !it.isEpisode }

internal class ArtistState(private val scope: CoroutineScope, private val graph: AppGraph, val id: String) {
    /** Artists made from phone files never go online. */
    val phone = isPhoneSong(id)

    var snapshot by mutableStateOf<ArtistSnapshot?>(null)
        private set
    var error by mutableStateOf<Throwable?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var libraryView by mutableStateOf(false)

    /** The user's own subscribe choice on this page (wins over the stored page until the next fetch agrees). */
    var subscribedOverride by mutableStateOf<Boolean?>(null)
        private set

    /** The artist's full song list (for "Play all" and the missing lengths), once fetched. */
    private var allSongs: List<Track>? = null
    private var lastFilter: ContentFilter? = null
    private var job: Job? = null

    val row: StateFlow<ArtistEntity?> =
        graph.db.artists().observe(id).catch { emit(null) }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)
    val librarySongs: StateFlow<List<SongEntity>> =
        graph.db.ytPages().artistLibrarySongs(id).catch { emit(emptyList()) }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val libraryAlbums: StateFlow<List<AlbumEntity>> =
        graph.db.ytPages().artistLibraryAlbums(id).catch { emit(emptyList()) }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val marks: StateFlow<Marks> = marksOf(graph).stateIn(scope, SharingStarted.WhileSubscribed(5_000), Marks.NONE)

    init {
        scope.launch {
            val json = withContext(Dispatchers.IO) { runCatching { graph.db.ytPages().artistExtra(id)?.pageJson }.getOrNull() }
            if (json != null) {
                val stored = withContext(Dispatchers.Default) { runCatching { YtJson.decodeFromString(ArtistSnapshot.serializer(), json) }.getOrNull() }
                if (stored != null && snapshot == null) snapshot = stored
            }
        }
        refresh()
    }

    /** Fetches the page again (always on open, and when the hide explicit / video / Shorts settings change). */
    fun refresh() {
        if (phone) return
        job?.cancel()
        loading = true
        error = null
        job =
            scope.launch {
                try {
                    val page = withContext(Dispatchers.IO) { graph.youtube.artist(id) }
                    val fresh = page.toSnapshot()
                    snapshot = fresh
                    saveRow(page)
                    val filled = fillLengths(fresh)
                    if (filled !== fresh) snapshot = filled
                    persist(filled)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("Auvalys", "artist $id failed", e)
                    error = e
                } finally {
                    loading = false
                }
            }
    }

    fun onFilter(filter: ContentFilter) {
        val last = lastFilter
        lastFilter = filter
        if (last != null && last != filter) refresh()
    }

    /** Stores or refreshes the artist row (keeping the subscription) and its channel id. */
    private suspend fun saveRow(page: ArtistPage) {
        withContext(Dispatchers.IO) {
            runCatching {
                val db = graph.db
                db.withTransaction {
                    val old = db.ytPages().artist(id)
                    db.artists().upsert(page.artist.toArtistEntity(old).copy(updatedAt = System.currentTimeMillis()))
                    val extra = db.ytPages().artistExtra(id)
                    db.ytPages().upsertArtistExtra((extra ?: ArtistExtraEntity(artistId = id)).copy(channelId = page.channelId ?: extra?.channelId))
                }
            }.onFailure { android.util.Log.w("Auvalys", "storing artist failed", it) }
        }
    }

    private suspend fun persist(snap: ArtistSnapshot) {
        withContext(Dispatchers.IO) {
            runCatching {
                val json = YtJson.encodeToString(ArtistSnapshot.serializer(), snap)
                val dao = graph.db.ytPages()
                val extra = dao.artistExtra(id)
                dao.upsertArtistExtra(
                    (extra ?: ArtistExtraEntity(artistId = id)).copy(
                        channelId = snap.channelId ?: extra?.channelId,
                        pageJson = json,
                        pageAt = System.currentTimeMillis(),
                    ),
                )
            }.onFailure { android.util.Log.w("Auvalys", "storing artist page failed", it) }
        }
    }

    /** The first song section often comes without lengths: read the artist's song list to fill them in. */
    private suspend fun fillLengths(snap: ArtistSnapshot): ArtistSnapshot {
        val si = snap.shelves.indexOfFirst(::isSongShelf)
        if (si < 0) return snap
        val shelf = snap.shelves[si]
        val songs = shelf.items.filterIsInstance<Track>()
        if (songs.none { it.durationSec == null }) return snap
        val listId = shelf.more?.browseId?.takeIf { it.startsWith("VL") } ?: return snap
        val full = fetchSongs(listId)
        if (full.isNullOrEmpty()) return snap
        val lengths = full.associate { it.videoId to it.durationSec }
        val items = songs.map { t -> if (t.durationSec == null) t.copy(durationSec = lengths[t.videoId]) else t }
        return snap.copy(shelves = snap.shelves.toMutableList().also { it[si] = shelf.copy(items = items) })
    }

    private suspend fun fetchSongs(listId: String): List<Track>? =
        try {
            withContext(Dispatchers.IO) { graph.youtube.playlistAll(listId.removePrefix("VL"), maxPages = 3).second }
                .distinctBy { it.videoId }
                .also { allSongs = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("Auvalys", "artist songs of $id failed", e)
            null
        }

    /** Subscribe pill: immediate locally, then mirrored to the account. */
    fun setSubscribed(on: Boolean, name: String) {
        subscribedOverride = on
        snapshot = snapshot?.copy(subscribed = on)
        val snap = snapshot
        graph.scope.launch(Dispatchers.IO) {
            var channel: String? = snap?.channelId
            runCatching {
                val db = graph.db
                val now = System.currentTimeMillis()
                val old = db.ytPages().artist(id)
                val base = old ?: snap?.artist?.toArtistEntity() ?: ArtistEntity(id = id, name = name)
                db.artists().upsert(base.copy(followedAt = if (on) (old?.followedAt ?: now) else null, updatedAt = now))
                if (channel == null) channel = db.ytPages().artistExtra(id)?.channelId
            }.onFailure { android.util.Log.w("Auvalys", "subscribe failed", it) }
            if (snap != null && !phone) persist(snap)
            if (!phone) runCatching { Account.active?.setSubscribed(channel ?: id, on) }
        }
    }

    /** Plays one of the page's YouTube lists (radio or shuffle). */
    fun playLink(context: Context, link: Link, play: PagePlay, shuffled: Boolean) {
        scope.launch {
            try {
                val q = withContext(Dispatchers.IO) { graph.youtube.queue(link.videoId, link.playlistId, link.params) }
                if (q.tracks.isEmpty()) {
                    context.say(R.string.pages_nothing_to_play)
                } else {
                    play.play(q.tracks, if (shuffled) 0 else q.current, shuffled)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                context.say(context.problemText(e))
            }
        }
    }

    /** Floating Play all: library songs in library view; online the full song list (else the rows, else the shuffle list). */
    fun playAll(context: Context, play: PagePlay, filter: ContentFilter, library: List<Track>, libraryView: Boolean) {
        if (libraryView) {
            play.play(filter.apply(library))
            return
        }
        allSongs?.let {
            play.play(filter.apply(it))
            return
        }
        val snap = snapshot
        val shelf = snap?.shelves?.firstOrNull(::isSongShelf)
        val listId = shelf?.more?.browseId?.takeIf { it.startsWith("VL") }
        val rows = shelf?.items?.filterIsInstance<Track>().orEmpty()
        val shuffleLink = snap?.shuffle
        scope.launch {
            val full = if (listId != null) fetchSongs(listId) else null
            when {
                !full.isNullOrEmpty() -> play.play(filter.apply(full))
                rows.isNotEmpty() -> play.play(filter.apply(rows))
                shuffleLink != null -> playLink(context, shuffleLink, play, shuffled = false)
                else -> context.say(R.string.pages_nothing_to_play)
            }
        }
    }
}

@Composable
internal fun ArtistPageView(
    entry: Entry,
    id: String,
    actions: ItemActions,
    open: (Route) -> Unit,
    onBack: () -> Unit,
    bottomPadding: PaddingValues,
    screen: ScreenScope?,
) {
    val context = LocalContext.current
    val graph = context.graph
    val state = entry.keep("pages.artist") { ArtistState(it, graph, id) }
    val filter = ContentFilter.current(graph.prefs)
    LaunchedEffect(filter) { state.onFilter(filter) }
    val row by state.row.collectAsState()
    val libSongs by state.librarySongs.collectAsState()
    val libAlbums by state.libraryAlbums.collectAsState()
    val marks by state.marks.collectAsState()
    val showDescription by graph.prefs.state(ContentPrefs.ArtistDescription)
    val play = rememberPagePlay(screen, actions)
    val current = screen?.player?.current?.mediaId
    val snap = state.snapshot
    val unknown = stringResource(R.string.pages_unknown_artist)
    val name = ArtistAliases.nameOf(graph.prefs, id, snap?.artist?.title?.takeIf { it.isNotBlank() } ?: row?.name?.takeIf { it.isNotBlank() } ?: unknown)
    val thumbs = snap?.artist?.thumbnails?.takeIf { it.isNotEmpty() } ?: thumbsOf(row?.thumbnailUrl)
    val subscribed = state.subscribedOverride ?: (row?.followedAt != null || snap?.subscribed == true)
    val libTracks = remember(libSongs) { libSongs.map { it.toTrack() } }
    val libraryView = state.phone || (state.libraryView && libTracks.isNotEmpty())
    val sections = remember(snap, filter) { snap?.shelves.orEmpty().map { s -> s.copy(items = filter.apply(s.items)) }.filter { it.items.isNotEmpty() } }
    val list = rememberLazyListState()
    val scrim = heroScrim(list, opaque = false)
    val bottom = bottomPadding.calculateBottomPadding()

    val isPlaying = screen?.player?.isPlaying == true
    val fabs by com.auvalys.music.ui.components.rememberShowOnScrollUp(list)
    ProvideRowContext(graph, screen?.player) {
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, contentPadding = PaddingValues(bottom = bottom), modifier = Modifier.fillMaxSize()) {
            if (snap == null && row == null && !state.phone && state.error == null) {
                // nothing known yet: the skeleton (spec 6.5)
                item(key = "skeleton") { ArtistSkeleton() }
            } else {
                item(key = "header") {
                    HeroHeader(thumbs, name) {
                        HeroActions {
                            // not subscribed = the outline pill "Berlangganan"; subscribed = the filled ink pill "Terlangganan"
                            InkPill(stringResource(if (subscribed) R.string.pages_subscribed else R.string.pages_subscribe), null, ink = subscribed) { state.setSubscribed(!subscribed, name) }
                            if (!libraryView) {
                                snap?.radio?.let { r -> GlassCircle(AuIcons.Radio, stringResource(R.string.pages_radio)) { state.playLink(context, r, play, shuffled = false) } }
                                snap?.shuffle?.let { s -> GlassCircle(AuIcons.Shuffle, stringResource(R.string.pages_shuffle)) { state.playLink(context, s, play, shuffled = true) } }
                            }
                        }
                    }
                }
            }
            if (libraryView) {
                if (libTracks.isNotEmpty()) {
                    item(key = "lib-songs") {
                        com.auvalys.music.ui.components.SectionTitle(stringResource(R.string.pages_library_songs), onMore = {
                            open(Route.Feature(YtScreens.ARTIST_SONGS, mapOf(YtScreens.ARG_ID to id, YtScreens.ARG_TITLE to name)))
                        })
                    }
                    items(libTracks.size, key = { "ls$it" }, contentType = { "song" }) { k ->
                        val t = libTracks[k]
                        PageSongRow(
                            t,
                            actions,
                            playing = t.videoId == current,
                            isPlaying = isPlaying,
                            liked = t.videoId in marks.liked,
                            inLibrary = true,
                            downloaded = t.videoId in marks.downloaded,
                            onClick = { if (t.videoId == current) play.toggle() else play.play(filter.apply(libTracks), k) },
                            onLongClick = { if (ItemMenus.available) ItemMenus.open(t) },
                        )
                    }
                }
                if (libAlbums.isNotEmpty()) {
                    item(key = "lib-albums") {
                        val albums = remember(libAlbums) { libAlbums.map { it.toAlbum() } }
                        Column {
                            com.auvalys.music.ui.components.SectionTitle(stringResource(R.string.pages_library_albums), onMore = {
                                open(Route.Feature(YtScreens.ARTIST_ALBUMS, mapOf(YtScreens.ARG_ID to id, YtScreens.ARG_TITLE to name)))
                            })
                            LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                                itemsIndexed(albums, key = { i, a -> "$i:${a.browseId}" }) { _, a -> ItemCard(a, actions, emptyList()) }
                            }
                        }
                    }
                }
            } else {
                if (snap != null) {
                    val subs = snap.subscribers?.takeIf { it.isNotBlank() }
                    val listeners = snap.monthlyListeners?.takeIf { it.isNotBlank() }
                    val description = snap.description?.takeIf { showDescription && it.isNotBlank() }
                    if (subs != null || listeners != null || description != null) {
                        // "Tentang" directly under the header (spec 6.2)
                        item(key = "about") {
                            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) {
                                if (description != null) {
                                    Text(stringResource(R.string.pages_about), style = com.auvalys.music.ui.components.Ts.rowTitle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = Au.colors.text)
                                    Spacer(Modifier.height(8.dp))
                                }
                                subs?.let {
                                    Text(it, style = com.auvalys.music.ui.components.Ts.secondary, color = Au.colors.muted)
                                    Spacer(Modifier.height(4.dp))
                                }
                                listeners?.let {
                                    Text(it, style = com.auvalys.music.ui.components.Ts.secondary, color = Au.colors.muted)
                                    if (description != null) Spacer(Modifier.height(8.dp))
                                }
                                description?.let { FoldText(it) }
                            }
                        }
                    }
                } else {
                    val err = state.error
                    if (err != null && !state.loading) {
                        item(key = "problem") { ProblemView(err, { state.refresh() }) }
                    } else if (row != null) {
                        item(key = "loading") { com.auvalys.music.ui.components.RowPlaceholders(4) }
                    }
                }
                sections.forEachIndexed { si, s ->
                    val link = s.more
                    val more: (() -> Unit)? =
                        link?.browseId?.let { b ->
                            {
                                open(
                                    Route.Feature(
                                        YtScreens.ARTIST_ITEMS,
                                        buildMap {
                                            put(YtScreens.ARG_ID, b)
                                            link.params?.let { put(YtScreens.ARG_PARAMS, it) }
                                            s.title?.let { put(YtScreens.ARG_TITLE, it) }
                                        },
                                    ),
                                )
                            }
                        }
                    if (isSongShelf(s)) {
                        val songs = s.items.filterIsInstance<Track>()
                        item(key = "sh$si", contentType = "title") { s.title?.let { com.auvalys.music.ui.components.SectionTitle(it, onMore = more) } }
                        items(songs.size, key = { "s$si:$it" }, contentType = { "song" }) { k ->
                            val t = songs[k]
                            PageSongRow(
                                t,
                                actions,
                                playing = t.videoId == current,
                                isPlaying = isPlaying,
                                liked = t.videoId in marks.liked,
                                downloaded = t.videoId in marks.downloaded,
                                onClick = { if (t.videoId == current) play.toggle() else actions.onPlay(t, songs) },
                                onLongClick = { if (ItemMenus.available) ItemMenus.open(t) },
                            )
                        }
                    } else {
                        item(key = "sc$si", contentType = "carousel") { CarouselSection(s, actions, more) }
                    }
                }
            }
        }

        // icon-only floating glass buttons (spec 6.4): the play button alone is the 56 dp main one; with the library /
        // online toggle the toggle is the main one and the play button the small one above it
        val canPlay = if (libraryView) libTracks.isNotEmpty() else (sections.any(::isSongShelf) || snap?.shuffle != null)
        val toggle = !state.phone && libTracks.isNotEmpty()
        // a pushed page has no bottom bar: the buttons sit 16 dp above the mini player (the page's room minus the bar's 80 dp),
        // as measured on the old artist page
        FloatingStack(visible = fabs && (canPlay || toggle), bottomPadding = (bottom - 80.dp).coerceAtLeast(0.dp)) {
            if (canPlay) {
                com.auvalys.music.ui.components.FloatingButton(AuIcons.Play, stringResource(R.string.pages_play_all), main = !toggle) { state.playAll(context, play, filter, libTracks, libraryView) }
            }
            if (toggle) {
                com.auvalys.music.ui.components.FloatingButton(
                    if (libraryView) com.auvalys.music.ui.components.SpecIcons.Language else com.auvalys.music.ui.components.SpecIcons.LibraryMusic,
                    stringResource(if (libraryView) R.string.pages_view_online else R.string.pages_view_library),
                    main = true,
                ) { state.libraryView = !state.libraryView }
            }
        }

        HeroBar(name, scrim, onBack) {
            if (!state.phone) BarCircle(YtIcons.Link, stringResource(R.string.pages_copy_link), scrim) { copyLink(context, "https://music.youtube.com/channel/$id") }
        }
    }
    }
}

/** The skeleton of an artist page while nothing is known (spec 6.5), under the shimmer. */
@Composable
private fun ArtistSkeleton() {
    val color = com.auvalys.music.ui.components.placeholderColor()
    val pill = if (Au.look.glass) androidx.compose.foundation.shape.RoundedCornerShape(50) else androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
    com.auvalys.music.ui.components.ShimmerBlock(Modifier.fillMaxWidth().statusBarsPadding().padding(top = com.auvalys.music.ui.components.TopBarHeight)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).background(Au.colors.text))
        Column(Modifier.padding(16.dp)) {
            Box(Modifier.fillMaxWidth(0.7f).height(36.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(color))
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(120.dp, 40.dp).clip(pill).background(color))
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(100.dp, 40.dp).clip(pill).background(color))
                Spacer(Modifier.width(16.dp))
                Box(Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape).background(color))
            }
        }
        repeat(6) { com.auvalys.music.ui.components.RowPlaceholder() }
    }
}
