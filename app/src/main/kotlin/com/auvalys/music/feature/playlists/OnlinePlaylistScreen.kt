package com.auvalys.music.feature.playlists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.library.CoverImage
import com.auvalys.music.feature.library.LibIcons
import com.auvalys.music.feature.library.LibTopBar
import com.auvalys.music.feature.library.LibraryPrefs
import com.auvalys.music.feature.library.Msg
import com.auvalys.music.feature.library.PlayerOps
import com.auvalys.music.feature.library.Selection
import com.auvalys.music.feature.library.toEntity
import com.auvalys.music.feature.library.toTrack
import com.auvalys.music.feature.library.totalLength
import com.auvalys.music.feature.menus.MenuActions
import com.auvalys.music.feature.menus.MenuContext
import com.auvalys.music.feature.menus.Menus
import com.auvalys.music.feature.menus.OnlineSelectionMenuSheet
import com.auvalys.music.ui.components.PillButton
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Track
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Loads a YouTube playlist: the first page, then every other page in the background (duplicates dropped). */
private class OnlineList(private val scope: CoroutineScope, private val graph: AppGraph, val id: String) {
    var page by mutableStateOf<com.auvalys.engine.model.PlaylistPage?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var more by mutableStateOf(false)
        private set
    val tracks = mutableStateListOf<Track>()

    init {
        load()
    }

    fun load() {
        loading = true
        error = null
        scope.launch {
            try {
                val p = graph.youtube.playlist(id)
                page = p
                tracks.clear()
                val seen = HashSet<String>()
                tracks += p.tracks.filter { seen.add(it.videoId) }
                loading = false
                var token = p.continuation
                more = token != null
                while (token != null) {
                    val (next, t) = graph.youtube.playlistMore(token)
                    tracks += next.filter { seen.add(it.videoId) }
                    token = t
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (page == null) {
                    // "Episodes for later": the saved episodes on the phone when YouTube cannot be read
                    val local = if (id == "SE") runCatching { graph.db.songs().episodesForLaterNow() }.getOrDefault(emptyList()) else emptyList()
                    if (local.isNotEmpty()) {
                        tracks.clear()
                        tracks += local.map { it.toTrack() }
                    } else {
                        error = if (id == "SE") graph.app.getString(R.string.playlists_no_saved_episodes) else (e.message ?: e.javaClass.simpleName)
                    }
                }
                loading = false
            } finally {
                more = false
            }
        }
    }
}

/** A YouTube playlist page (9.3). */
@Composable
fun OnlinePlaylistScreen(scope: ScreenScope) {
    val graph = scope.graph
    val context = LocalContext.current
    val id = scope.args["id"] ?: return
    val state = scope.entry.keep("online_playlist") { OnlineList(it, graph, id) }
    val hideVideo by graph.prefs.state(LibraryPrefs.HideVideoSongs)
    val hideExplicit by graph.prefs.state(LibraryPrefs.HideExplicit)
    val stored by remember(id) { graph.db.playlists().observeByRemoteId(id) }.collectAsState(initial = null)
    val liked by remember { graph.db.songs().likedIds() }.collectAsState(initial = emptyList())
    val likedSet = remember(liked) { liked.mapTo(HashSet()) { it.id } }
    val selection = remember { Selection() }
    val page = state.page
    val title = page?.playlist?.title ?: stored?.title ?: when (id) {
        "SE" -> stringResource(R.string.library_episodes_later)
        "RDPN" -> stringResource(R.string.library_new_episodes)
        else -> ""
    }

    if (state.loading && state.tracks.isEmpty()) {
        // the contained loader centred in the page; the bar shows back and search only (spec 8.4)
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { com.auvalys.music.ui.components.ContainedLoader() }
            com.auvalys.music.ui.screens.pages.HeroBar("", { 0f }, scope.back)
        }
        return
    }
    state.error?.let { err ->
        Column(Modifier.fillMaxSize()) {
            LibTopBar(title, scope.back, { scope.open(Route.Home) })
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(err.ifBlank { stringResource(R.string.playlists_load_failed) }, style = com.auvalys.music.ui.components.Ts.body, color = Au.colors.text, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                com.auvalys.music.ui.components.InkTextButton(stringResource(R.string.playlists_retry), { state.load() })
            }
        }
        return
    }
    val visible = state.tracks.filter { !(hideVideo && it.isVideo) }
    val rows = remember(visible.toList(), likedSet) { visible.map { t -> ListRow(t.videoId, t.toEntity().copy(likedAt = if (t.videoId in likedSet) 1L else null)) } }
    val tracksById = remember(visible.toList()) { visible.associateBy { it.videoId } }
    val playlistItem = Playlist(id, title, page?.playlist?.author, page?.playlist?.thumbnails.orEmpty())

    SongListPage(
        scope = scope,
        title = title,
        rows = rows,
        queueTitle = title,
        emptyText = stringResource(R.string.playlists_empty_online),
        isDisabled = { hideExplicit && it.explicit },
        selection = selection,
        onMoreRow = { r -> tracksById[r.song.id]?.let { Menus.open(it) } },
        selectionMenu = { chosen, dismiss, done -> OnlineSelectionMenuSheet(scope, chosen.mapNotNull { tracksById[it.song.id] }, dismiss, done) },
        showLibrary = false,
        emptyAsMark = false,
        header = {
            val ids = remember(rows) { rows.mapTo(HashSet()) { it.song.id } }
            val fromHere = PlayerOps.playingFrom(scope.player, ids)
            val ui = androidx.compose.runtime.rememberCoroutineScope()
            val totalSec = remember(rows) { rows.sumOf { (it.song.durationSec ?: 0).toLong() } }
            ListHeaderBlock(
                cover = null,
                coverUrl = page?.playlist?.thumbnails?.pick(500)?.sized(1080) ?: stored?.thumbnailUrl,
                title = title,
                line =
                    pluralStringResource(if (id.startsWith("MPSP") || id == "SE" || id == "RDPN") R.plurals.library_n_episodes else R.plurals.library_n_songs, rows.size, rows.size) +
                        if (totalSec > 0) " • " + totalLength(totalSec) else "",
                playing = fromHere && scope.player.isPlaying,
                enabled = rows.isNotEmpty(),
                onPlay = { if (fromHere) scope.player.toggle() else PlayerOps.play(context, ui, scope.player, visible, 0, false, title) },
                onShuffle = null,
                onMore = null,
                author = page?.playlist?.author?.let { a -> { AuthorLine(a.name, null, a.id?.let { aid -> { scope.open(Route.Artist(aid)) } }) } },
                description = page?.description,
                circles = {
                    // the heart: save the playlist with its songs, or remove it (spec 8.5); then the horizontal dots
                    if (id != "LM" && stored?.editable != true) {
                        val saved = stored != null
                        com.auvalys.music.ui.components.GlassCircle(if (saved) LibIcons.HeartFilled else LibIcons.Heart, stringResource(R.string.menus_like)) {
                            graph.scope.launch {
                                val s = stored
                                if (s != null) {
                                    PlaylistRepo.delete(graph, s.id)
                                } else {
                                    runCatching {
                                        MenuActions.saveOnlinePlaylist(graph, id, title, page?.playlist?.author?.name, page?.playlist?.thumbnails?.pick(300)?.sized(544), state.tracks.toList())
                                    }.onFailure { Msg.show(context, R.string.menus_msg_account_failed) }
                                }
                            }
                        }
                    }
                    com.auvalys.music.ui.components.GlassCircle(com.auvalys.music.ui.icons.AuIcons.MoreHoriz, stringResource(R.string.library_more)) {
                        Menus.open(playlistItem, MenuContext(onSelectAll = { selection.selectAll(rows.map { it.key }) }))
                    }
                },
            )
        },
    )
}
