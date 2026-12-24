package com.auvalys.music.feature.spotify

import com.auvalys.music.ui.components.RowCover
import com.auvalys.music.ui.components.PushedTopBar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.BackBar
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.spotify.SpotifyPlaylistInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** State of the Spotify library list; kept while the screen is on the back stack. */
internal class SpotifyLibraryState(private val scope: CoroutineScope, private val likedName: String) {
    var items: List<SpotifyPlaylistInfo>? by mutableStateOf(null)
        private set
    var problem: SpotifyProblem? by mutableStateOf(null)
        private set
    private var job: Job? = null

    /** The account generation ([SpotifyApi.changes]) the list was loaded for. */
    var loadedFor = -1

    fun load(force: Boolean = false) {
        job?.cancel()
        problem = null
        if (force) items = null
        job =
            scope.launch {
                try {
                    items = SpotifyFeature.api.playlists(likedName, force)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    problem = SpotifyProblem.of(e)
                }
            }
    }
}

/** Library > Collections > Spotify (19.7): Liked Songs first, then the user's playlists. */
@Composable
internal fun SpotifyLibraryScreen(scope: ScreenScope) {
    val context = LocalContext.current
    val api = SpotifyFeature.api
    val connected by api.session.connected.collectAsState()
    val changes by api.changes.collectAsState()
    val state = scope.entry.keep("spotify_library") { SpotifyLibraryState(it, context.getString(R.string.spotify_liked_songs)) }
    // a screen showing Spotify data closes when the account is disconnected from anywhere
    LaunchedEffect(connected) { if (!connected) scope.back() }
    LaunchedEffect(changes) {
        if (state.loadedFor != changes) {
            state.load(force = state.loadedFor >= 0)
            state.loadedFor = changes
        }
    }

    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    Box(Modifier.fillMaxSize().background(Au.colors.background)) {
        val items = state.items
        val problem = state.problem
        when {
            problem != null ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    SpotifyProblemView(problem, onAction = {
                        api.clearFailure()
                        if (problem == SpotifyProblem.EXPIRED) scope.open(Route.Feature(SpotifyFeature.SIGN_IN)) else state.load(force = true)
                    })
                }
            items == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { com.auvalys.music.ui.components.BrandLoader() }
            else ->
                LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = com.auvalys.music.ui.components.pagePadding(scope.bottomPadding)) {
                    items(items, key = { it.uri }) { p ->
                        PlaylistRow(p) {
                            scope.open(
                                Route.Feature(
                                    SpotifyFeature.PLAYLIST,
                                    buildMap {
                                        put("uri", p.uri)
                                        put("name", p.name)
                                        p.owner?.let { put("owner", it) }
                                        p.coverUrl?.let { put("cover", it) }
                                    },
                                ),
                            )
                        }
                    }
                    if (items.size <= 1) {
                        item {
                            Text(
                                stringResource(R.string.spotify_library_empty),
                                style = com.auvalys.music.ui.components.Ts.secondary,
                                color = Au.colors.muted,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp),
                            )
                        }
                    }
                }
        }
        // a normal pushed-page bar titled Spotify (spec 16.1)
        PushedTopBar(stringResource(R.string.spotify_title), onBack = scope.back, scrim = { com.auvalys.music.ui.components.pushedScrim(com.auvalys.music.ui.components.scrolledPx(list), density) })
    }
}

@Composable
private fun PlaylistRow(p: SpotifyPlaylistInfo, onClick: () -> Unit) {
    // the standard 64 dp row with a 48 dp cover (spec 16.1), no trailing button
    com.auvalys.music.ui.components.SpecRow(
        title = p.name,
        subtitle = p.owner,
        leading = { com.auvalys.music.ui.components.SpecCover(p.coverUrl, Modifier.matchParentSize(), radius = 8.dp) },
        onClick = onClick,
    )
}
