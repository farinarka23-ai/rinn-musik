package com.auvalys.music.feature.spotify

import com.auvalys.music.ui.components.RowCover
import com.auvalys.music.ui.components.PushedTopBar
import com.auvalys.music.ui.components.specClick
import com.auvalys.music.ui.components.controlGlass
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.imports.ImportsHooks
import com.auvalys.music.feature.imports.PlaylistSaver
import com.auvalys.music.feature.imports.SongMatcher
import com.auvalys.music.feature.imports.WantedSong
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.BackBar
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.Track
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import com.auvalys.engine.spotify.SpotifyPlaylistInfo
import com.auvalys.engine.spotify.SpotifyTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Matching state of one Spotify song. */
internal sealed interface RowStatus {
    data object Matching : RowStatus

    data object Missing : RowStatus

    data class Found(val track: Track) : RowStatus
}

/**
 * One Spotify playlist with its songs matched to YouTube Music in the background (19.7): the list shows at once from
 * Spotify's data; matches arrive 3 searches at a time with a 150 ms pause after each; the screen is refreshed about
 * every 150 ms rather than on every match.
 */
internal class SpotifyPlaylistState(
    private val scope: CoroutineScope,
    private val graph: AppGraph,
    val uri: String,
    initialName: String,
    initialOwner: String?,
    initialCover: String?,
) {
    var name by mutableStateOf(initialName)
        private set
    var owner by mutableStateOf(initialOwner)
        private set
    var cover by mutableStateOf(initialCover)
        private set
    var total by mutableStateOf<Int?>(null)
        private set

    /** Entries read from Spotify, songs and skipped ones (episodes, local files) together. */
    var read by mutableStateOf(0)
        private set
    var songs by mutableStateOf<List<SpotifyTrack>>(emptyList())
        private set
    var statuses by mutableStateOf<List<RowStatus>>(emptyList())
        private set
    var loading by mutableStateOf(true)
        private set
    var problem by mutableStateOf<SpotifyProblem?>(null)
        private set
    var saving by mutableStateOf(false)
        private set
    var savedId by mutableStateOf<String?>(null)
        private set

    private val all = ArrayList<SpotifyTrack>()
    private var raw = arrayOfNulls<RowStatus>(0)
    @Volatile private var dirty = false
    private var queue = Channel<Int>(Channel.UNLIMITED)
    private var jobs = ArrayList<Job>()
    private val matcher = SongMatcher(graph.youtube)
    @Volatile private var pending = 0

    val matched: Int get() = statuses.count { it is RowStatus.Found }
    val missing: Int get() = statuses.count { it is RowStatus.Missing }
    val matchingDone: Boolean get() = !loading && statuses.none { it is RowStatus.Matching }

    fun start() {
        stop()
        problem = null
        loading = true
        all.clear()
        raw = arrayOfNulls(0)
        songs = emptyList()
        statuses = emptyList()
        read = 0
        queue = Channel(Channel.UNLIMITED)
        jobs += scope.launch { publisher() }
        repeat(3) { jobs += scope.launch { worker() } }
        jobs +=
            scope.launch {
                try {
                    SpotifyFeature.api.tracks(uri).collect { page ->
                        page.name?.takeIf { it.isNotBlank() && uri != SpotifyPlaylistInfo.LIKED_SONGS_URI }?.let { name = it }
                        page.owner?.let { owner = it }
                        if (cover == null || uri != SpotifyPlaylistInfo.LIKED_SONGS_URI) page.coverUrl?.let { cover = it }
                        page.total?.let { total = it }
                        val from = all.size
                        synchronized(this@SpotifyPlaylistState) {
                            all += page.tracks
                            raw = raw.copyOf(all.size)
                            for (i in from until all.size) {
                                val cached = SpotifyMatchCache.get(SpotifyMatchCache.keyOf(all[i]))
                                raw[i] =
                                    when (cached) {
                                        is Track -> RowStatus.Found(cached)
                                        SpotifyMatchCache.MISS -> RowStatus.Missing
                                        else -> RowStatus.Matching
                                    }
                            }
                        }
                        songs = all.toList()
                        read += page.received
                        dirty = true
                        for (i in from until all.size) if (raw[i] == RowStatus.Matching) enqueue(i)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (all.isEmpty()) problem = SpotifyProblem.of(e)
                } finally {
                    loading = false
                    dirty = true
                }
            }
    }

    private fun enqueue(i: Int) {
        pending++
        queue.trySend(i)
    }

    private suspend fun worker() {
        for (i in queue) {
            val t = synchronized(this) { all.getOrNull(i) } ?: continue
            val key = SpotifyMatchCache.keyOf(t)
            val found =
                when (val c = SpotifyMatchCache.get(key)) {
                    is Track -> c
                    SpotifyMatchCache.MISS -> null
                    else -> {
                        val m =
                            try {
                                matcher.match(WantedSong(t.title, t.artists, t.durationMs?.let { (it / 1000).toInt() }, t.album))
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                null
                            }
                        SpotifyMatchCache.put(key, m)
                        delay(150)
                        m
                    }
                }
            synchronized(this) { if (i < raw.size) raw[i] = if (found != null) RowStatus.Found(found) else RowStatus.Missing }
            pending--
            dirty = true
        }
    }

    private suspend fun publisher() {
        while (scope.isActive) {
            if (dirty) {
                dirty = false
                statuses = synchronized(this) { raw.map { it ?: RowStatus.Matching } }
            }
            delay(150)
        }
    }

    /** "Match again": forgets the misses and tries them once more. */
    fun matchAgain() {
        val missingIdx = statuses.indices.filter { statuses[it] is RowStatus.Missing }
        SpotifyMatchCache.forgetMisses(missingIdx.mapNotNull { all.getOrNull(it)?.let(SpotifyMatchCache::keyOf) })
        synchronized(this) { for (i in missingIdx) if (i < raw.size) raw[i] = RowStatus.Matching }
        dirty = true
        for (i in missingIdx) enqueue(i)
    }

    /** The matched YouTube Music songs in playlist order (a song may appear twice). */
    fun matchedTracks(): List<Track> = statuses.mapNotNull { (it as? RowStatus.Found)?.track }

    fun save(context: Context, likedName: String) {
        if (saving || savedId != null) return
        val tracks = matchedTracks()
        if (tracks.isEmpty() || !matchingDone) return
        saving = true
        scope.launch {
            val title = if (uri == SpotifyPlaylistInfo.LIKED_SONGS_URI) context.getString(R.string.spotify_liked_suffix, likedName) else name
            val id =
                try {
                    PlaylistSaver.save(graph, title, cover, tracks, "spotify")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            saving = false
            savedId = id
            Toast.makeText(context, if (id != null) R.string.spotify_saved else R.string.spotify_save_failed, Toast.LENGTH_SHORT).show()
        }
    }

    fun stop() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        queue.close()
        pending = 0
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SpotifyPlaylistScreen(scope: ScreenScope) {
    val context = LocalContext.current
    val uri = scope.args["uri"] ?: SpotifyPlaylistInfo.LIKED_SONGS_URI
    val likedName = stringResource(R.string.spotify_liked_songs)
    val state =
        scope.entry.keep("spotify_playlist") {
            SpotifyPlaylistState(it, scope.graph, uri, scope.args["name"] ?: likedName, scope.args["owner"], scope.args["cover"]).also { s -> s.start() }
        }
    val connected by SpotifyFeature.api.session.connected.collectAsState()
    LaunchedEffect(connected) { if (!connected) scope.back() }
    var seenChanges by androidx.compose.runtime.remember { mutableIntStateOf(SpotifyFeature.api.changes.value) }
    val changes by SpotifyFeature.api.changes.collectAsState()
    LaunchedEffect(changes) {
        if (changes != seenChanges) {
            seenChanges = changes
            state.start()
        }
    }

    val nowPlaying = scope.player.current?.mediaId
    val pageList = androidx.compose.foundation.lazy.rememberLazyListState()
    val pageDensity = androidx.compose.ui.platform.LocalDensity.current.density
    Box(Modifier.fillMaxSize().background(Au.colors.background)) {
        val problem = state.problem
        if (problem != null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                SpotifyProblemView(problem, onAction = {
                    SpotifyFeature.api.clearFailure()
                    if (problem == SpotifyProblem.EXPIRED) scope.open(Route.Feature(SpotifyFeature.SIGN_IN)) else state.start()
                })
            }
        } else {
            val songs = state.songs
            val statuses = state.statuses
            LazyColumn(Modifier.fillMaxSize(), state = pageList, contentPadding = scope.bottomPadding) {
                item { Header(state, scope, likedName) }
                if (!state.loading && songs.isEmpty()) {
                    item { Text(stringResource(R.string.spotify_playlist_empty), style = com.auvalys.music.ui.components.Ts.secondary, color = Au.colors.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp)) }
                }
                if (state.loading && songs.isEmpty()) {
                    item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { com.auvalys.music.ui.components.BrandLoader() } }
                }
                itemsIndexed(songs, key = { i, _ -> i }) { i, t ->
                    val status = statuses.getOrNull(i) ?: RowStatus.Matching
                    SongLine(
                        t,
                        status,
                        playing = (status as? RowStatus.Found)?.track?.videoId == nowPlaying && nowPlaying != null,
                        onClick = {
                            val found = (status as? RowStatus.Found)?.track ?: return@SongLine
                            if (found.videoId == nowPlaying) {
                                scope.player.toggle()
                            } else {
                                // a queue of only the matched songs, from this row on
                                val list = ArrayList<Track>()
                                var start = 0
                                for (j in statuses.indices) {
                                    val tr = (statuses[j] as? RowStatus.Found)?.track ?: continue
                                    if (j == i) start = list.size
                                    list += tr
                                }
                                scope.player.playList(list, start)
                            }
                        },
                        onMenu = { (status as? RowStatus.Found)?.track?.let { if (ItemMenus.available) ItemMenus.open(it) } },
                    )
                }
                val total = state.total
                if (!state.loading && total != null && total > state.read && songs.isNotEmpty()) {
                    item {
                        Text(stringResource(R.string.spotify_only_first, songs.size), style = Au.type.small, color = Au.colors.faint, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                    }
                }
            }
        }
        // the playlist name always shown in the 64 dp bar (spec 16.2)
        PushedTopBar(state.name, onBack = scope.back, scrim = { com.auvalys.music.ui.components.pushedScrim(com.auvalys.music.ui.components.scrolledPx(pageList), pageDensity) })
    }
}

@Composable
private fun Header(state: SpotifyPlaylistState, scope: ScreenScope, likedName: String) {
    val context = LocalContext.current
    val statuses = state.statuses
    val matched = statuses.count { it is RowStatus.Found }
    val missing = statuses.count { it is RowStatus.Missing }
    val done = state.matchingDone
    val ts = com.auvalys.music.ui.components.Ts
    // spec 16.2: under the bar, 20 x 8 dp; the 112 dp cover r12, the name (Section, 3 lines), owner and count
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = com.auvalys.music.ui.components.TopBarHeight).padding(horizontal = 20.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(112.dp).clip(RoundedCornerShape(12.dp)).background(Au.colors.surfaceHigh)) {
                state.cover?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(state.name, style = ts.section, color = Au.colors.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                state.owner?.let { Text(it, style = ts.secondary, color = Au.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                val count = state.total ?: state.songs.size
                Text(pluralStringResource(R.plurals.spotify_song_count, count, count), style = ts.secondary, color = Au.colors.muted)
            }
        }
        if (state.songs.isNotEmpty()) {
            if (!done) {
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.spotify_matching, matched + missing, state.songs.size), style = ts.secondary, color = Au.colors.muted)
            } else if (missing > 0) {
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.spotify_not_found_count, missing), style = ts.secondary, color = Au.colors.muted, modifier = Modifier.weight(1f))
                    com.auvalys.music.ui.components.InkTextButton(stringResource(R.string.spotify_match_again), { state.matchAgain() })
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.auvalys.music.ui.components.InkPill(stringResource(R.string.spotify_play), Modifier.weight(1f), icon = AuIcons.Play, enabled = matched > 0, iconSize = 24.dp) {
                state.matchedTracks().takeIf { it.isNotEmpty() }?.let { scope.player.playList(it, 0) }
            }
            com.auvalys.music.ui.components.GlassCircle(AuIcons.Shuffle, stringResource(R.string.spotify_shuffle), iconSize = 24.dp, enabled = matched > 0) {
                state.matchedTracks().takeIf { it.isNotEmpty() }?.let { scope.player.playList(it, shuffled = true) }
            }
        }
        Spacer(Modifier.height(8.dp))
        val savedId = state.savedId
        val label = stringResource(if (savedId != null) R.string.spotify_open_in_library else if (state.saving) R.string.spotify_saving else R.string.spotify_save)
        val enabled = savedId != null || (done && matched > 0 && !state.saving)
        val interactions = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        Box(
            Modifier.fillMaxWidth().height(48.dp).controlGlass(com.auvalys.music.ui.theme.AuShape.Pill).clip(com.auvalys.music.ui.theme.AuShape.Pill)
                .specClick(interactions, scale = 0.97f, enabled = enabled) { if (savedId != null) scope.open(ImportsHooks.localPlaylistRoute(savedId)) else state.save(context, likedName) }
                .alpha(if (enabled) 1f else 0.38f),
            contentAlignment = Alignment.Center,
        ) { Text(label, style = ts.button, color = Au.colors.text) }
        Spacer(Modifier.height(6.dp))
    }
}

/**
 * A row of the Spotify playlist (spec 16.2): the standard 64 dp row with the matched YouTube Music song; rows being
 * matched are drawn at 60 %, rows not found at 40 % (not tappable, no more button); the playing row is tinted.
 */
@Composable
private fun SongLine(t: SpotifyTrack, status: RowStatus, playing: Boolean, onClick: () -> Unit, onMenu: () -> Unit) {
    val found = (status as? RowStatus.Found)?.track
    val alpha = when (status) { RowStatus.Matching -> 0.6f; RowStatus.Missing -> 0.4f; else -> 1f }
    val image = found?.thumbnails?.pick(144 / 3)?.sized(144) ?: t.coverUrl
    Box(Modifier.alpha(alpha)) {
        com.auvalys.music.ui.components.SpecRow(
            title = found?.title ?: t.title,
            subtitle =
                when {
                    status is RowStatus.Missing -> stringResource(R.string.spotify_row_not_found)
                    found != null -> com.auvalys.music.ui.components.joinArtists(found.artists.map { it.name })
                    else -> t.artistLine
                },
            state = if (playing) com.auvalys.music.ui.components.RowState.ACTIVE else com.auvalys.music.ui.components.RowState.NORMAL,
            enabled = found != null,
            leading = { RowCover(image, active = playing, playing = true) },
            trailing = if (found != null) ({ com.auvalys.music.ui.components.RowMoreButton(onMenu) }) else null,
            onLongClick = if (found != null) onMenu else null,
            onClick = onClick,
        )
    }
}
