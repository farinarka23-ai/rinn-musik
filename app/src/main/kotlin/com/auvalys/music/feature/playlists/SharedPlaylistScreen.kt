package com.auvalys.music.feature.playlists

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.account.auvalys.rememberSignedIn
import com.auvalys.music.feature.library.CoverImage
import com.auvalys.music.feature.library.LibIcons
import com.auvalys.music.feature.library.MosaicCover
import com.auvalys.music.feature.library.PlayerOps
import com.auvalys.music.feature.library.Selection
import com.auvalys.music.feature.library.SongRepo
import com.auvalys.music.feature.library.toEntity
import com.auvalys.music.feature.library.totalLength
import com.auvalys.music.feature.menus.MenuActions
import com.auvalys.music.feature.menus.MenuGroup
import com.auvalys.music.feature.menus.MenuHeader
import com.auvalys.music.feature.menus.MenuRow
import com.auvalys.music.feature.menus.MenuSheet
import com.auvalys.music.feature.menus.Menus
import com.auvalys.music.feature.menus.OnlineSelectionMenuSheet
import com.auvalys.music.feature.menus.QuickTile
import com.auvalys.music.feature.menus.QuickTiles
import com.auvalys.music.feature.menus.ShareLinks
import com.auvalys.music.feature.profile.PublicProfileSheet
import com.auvalys.music.feature.profile.UserAvatar
import com.auvalys.music.feature.temu.TemuCodes
import com.auvalys.music.ui.components.BrandMark
import com.auvalys.music.ui.components.ContainedLoader
import com.auvalys.music.ui.components.GlassCircle
import com.auvalys.music.ui.components.GlassPillButton
import com.auvalys.music.ui.components.HeroMosaic
import com.auvalys.music.ui.components.SpecIcons
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.Thumbnail
import com.auvalys.engine.model.Track
import com.auvalys.engine.model.sized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The mark of a copy saved from a link ([com.auvalys.music.core.db.PlaylistEntity.importedFrom] = "shared:<CODE>"). */
private const val SAVED_FROM = "shared:"

/** A song of a shared playlist as the player and the song menus know songs (artists without ids: names only). */
internal fun SharedSong.toTrack(): Track =
    Track(
        videoId = id,
        title = title,
        artists = artists.map { ArtistRef(it) },
        durationSec = dur,
        thumbnails = thumb?.let { listOf(Thumbnail(it, 544, 544)) }.orEmpty(),
    )

/** Loads a shared playlist once per page (kept while the page is on the back stack) and saves a copy of it. */
private class SharedLoad(private val scope: CoroutineScope, private val graph: AppGraph, val code: String) {
    sealed interface State {
        data object Loading : State

        class Ready(val playlist: SharedPlaylist, val tracks: List<Track>) : State

        class Failed(val problem: ShareProblem) : State
    }

    var state by mutableStateOf<State>(State.Loading)
        private set

    /** The local playlist this link was saved as (found again by its mark), null when it was not saved. */
    var savedId by mutableStateOf<String?>(null)
        private set

    var saving by mutableStateOf(false)
        private set

    init {
        load()
    }

    fun load() {
        state = State.Loading
        scope.launch {
            state =
                try {
                    val p = PlaylistShareApi.load(graph, code)
                    savedId = findSaved()
                    State.Ready(p, p.songs.map { it.toTrack() })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ShareException) {
                    State.Failed(e.problem)
                } catch (e: Exception) {
                    State.Failed(ShareProblem.FAILED)
                }
        }
    }

    private suspend fun findSaved(): String? = graph.db.playlists().allNow().firstOrNull { it.importedFrom == SAVED_FROM + code }?.id

    /**
     * "Simpan ke Koleksi": a new playlist of the user with these songs (the songs the app already knows keep their likes
     * and plays), named like the shared one, with " (2)" and so on when that name is taken. Returns its id.
     */
    fun save(onSaved: (String) -> Unit, onFailed: () -> Unit) {
        val ready = state as? State.Ready ?: return
        if (saving) return
        saving = true
        graph.scope.launch {
            try {
                findSaved()?.let { id ->
                    savedId = id
                    onSaved(id)
                    return@launch
                }
                val songs = SongRepo.store(graph, ready.tracks)
                val name = PlaylistShareJson.freeName(ready.playlist.title, graph.db.playlists().allNow().map { it.title })
                val id = PlaylistRepo.create(graph, name, sync = false, songs = songs, importedFrom = SAVED_FROM + code).id
                savedId = id
                onSaved(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFailed()
            } finally {
                saving = false
            }
        }
    }
}

/**
 * "Playlist dibagikan" (FEATURES 44): a playlist someone shared with an Auvalys link, read from the server without an
 * account. The playlist page of the app (the hero header with the 2 x 2 mosaic or one cover, the title, "dari <nama>"
 * with the owner's photo, "<n> lagu • <durasi>", Putar, Acak, Simpan ke Koleksi and the more menu) and its song rows
 * (tap plays the list from that song, the row menu is the normal song menu, long press selects). States: loading,
 * no longer shared, server too old, offline, failed (with "Coba lagi").
 */
@Composable
fun SharedPlaylistScreen(scope: ScreenScope) {
    val graph = scope.graph
    val code = TemuCodes.normalize(scope.args["code"])
    if (code == null) {
        Notice(scope, stringResource(R.string.share_pl_gone_title), stringResource(R.string.share_pl_gone_line), null)
        return
    }
    val load = scope.entry.keep("shared_playlist") { SharedLoad(it, graph, code) }
    when (val s = load.state) {
        SharedLoad.State.Loading ->
            Box(Modifier.fillMaxSize().background(Au.colors.background)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ContainedLoader() }
                com.auvalys.music.ui.screens.pages.HeroBar("", { 0f }, scope.back)
            }
        is SharedLoad.State.Failed ->
            when (s.problem) {
                ShareProblem.NOT_FOUND -> Notice(scope, stringResource(R.string.share_pl_gone_title), stringResource(R.string.share_pl_gone_line), null)
                ShareProblem.TOO_OLD -> Notice(scope, stringResource(R.string.share_pl_old_title), stringResource(R.string.share_pl_err_too_old), null)
                ShareProblem.OFFLINE -> Notice(scope, stringResource(R.string.share_pl_offline_title), stringResource(R.string.share_pl_offline_line)) { load.load() }
                ShareProblem.UNKNOWN_COPY -> Notice(scope, stringResource(R.string.share_pl_old_title), stringResource(PlaylistShareApi.message(s.problem)), null)
                else -> Notice(scope, stringResource(R.string.playlists_load_failed), stringResource(R.string.share_pl_failed_line)) { load.load() }
            }
        is SharedLoad.State.Ready -> Content(scope, load, s.playlist, s.tracks)
    }
}

@Composable
private fun Content(scope: ScreenScope, load: SharedLoad, p: SharedPlaylist, tracks: List<Track>) {
    val graph = scope.graph
    val context = LocalContext.current
    val liked by remember { graph.db.songs().likedIds() }.collectAsState(initial = emptyList())
    val likedSet = remember(liked) { liked.mapTo(HashSet()) { it.id } }
    val rows = remember(tracks, likedSet) { tracks.map { t -> ListRow(t.videoId, t.toEntity().copy(likedAt = if (t.videoId in likedSet) 1L else null)) } }
    val byId = remember(tracks) { tracks.associateBy { it.videoId } }
    val covers = remember(p) { p.songs.mapNotNull { it.thumb }.distinct().take(4) }
    val selection = remember { Selection() }
    val signed = rememberSignedIn()
    var menu by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf<String?>(null) }
    val saved = load.savedId
    val save: () -> Unit = {
        val id = load.savedId
        if (id != null) {
            scope.open(Route.Feature(PlaylistScreens.LOCAL, mapOf("id" to id)))
        } else {
            load.save(
                onSaved = { newId ->
                    Toasts.action(context.getString(R.string.share_pl_saved), context.getString(R.string.share_pl_open)) {
                        scope.open(Route.Feature(PlaylistScreens.LOCAL, mapOf("id" to newId)))
                    }
                },
                onFailed = { Toasts.show(context.getString(R.string.share_pl_save_failed)) },
            )
        }
    }

    SongListPage(
        scope = scope,
        title = p.title,
        rows = rows,
        queueTitle = p.title,
        emptyText = stringResource(R.string.share_pl_empty),
        selection = selection,
        onMoreRow = { r -> byId[r.song.id]?.let { Menus.open(it) } },
        selectionMenu = { chosen, dismiss, done -> OnlineSelectionMenuSheet(scope, chosen.mapNotNull { byId[it.song.id] }, dismiss, done) },
        showLibrary = false,
        header = {
            val ids = remember(rows) { rows.mapTo(HashSet()) { it.song.id } }
            val fromHere = PlayerOps.playingFrom(scope.player, ids)
            val ui = rememberCoroutineScope()
            ListHeaderBlock(
                cover = if (covers.size >= 4) ({ m -> Box(m) { HeroMosaic(covers.map { Thumbnail(it, 544, 544).sized(544) }) } }) else null,
                coverUrl = covers.firstOrNull()?.let { Thumbnail(it, 544, 544).sized(1080) },
                title = p.title,
                line = pluralStringResource(R.plurals.library_n_songs, p.count, p.count) + if (p.dur > 0) " • " + totalLength(p.dur) else "",
                playing = fromHere && scope.player.isPlaying,
                enabled = tracks.isNotEmpty(),
                onPlay = { if (fromHere) scope.player.toggle() else PlayerOps.play(context, ui, scope.player, tracks, 0, false, p.title) },
                onShuffle = { PlayerOps.play(context, ui, scope.player, tracks, 0, true, p.title) },
                onMore = { menu = true },
                author = p.owner?.let { o -> { OwnerLine(o, onClick = if (signed == true && o.id.isNotEmpty()) ({ profile = o.id }) else null) } },
                circles = {
                    GlassCircle(
                        if (saved != null) AuIcons.Check else LibIcons.Plus,
                        stringResource(if (saved != null) R.string.share_pl_open_saved else R.string.share_pl_save),
                        enabled = tracks.isNotEmpty() && !load.saving,
                        onClick = save,
                    )
                },
            )
        },
    )

    if (menu) {
        val dismiss = { menu = false }
        MenuSheet(dismiss, header = {
            MenuHeader(
                cover = { m -> if (covers.size >= 2) MosaicCover(covers, m, RoundedCornerShape(10.dp), p.code) else CoverImage(covers.firstOrNull(), m, RoundedCornerShape(10.dp), seed = p.code) },
                title = p.title,
                subtitle = p.owner?.name?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.share_pl_from, it) },
            )
        }) {
            QuickTiles(
                listOf(
                    QuickTile(SpecIcons.PlaylistPlay, stringResource(R.string.menus_play_next), enabled = tracks.isNotEmpty()) {
                        dismiss()
                        MenuActions.playNext(context, scope) { tracks }
                    },
                    QuickTile(AuIcons.Queue, stringResource(R.string.menus_add_to_queue), enabled = tracks.isNotEmpty()) {
                        dismiss()
                        MenuActions.addToQueue(context, scope) { tracks }
                    },
                    QuickTile(LibIcons.Share, stringResource(R.string.menus_share)) {
                        dismiss()
                        PlaylistCodes.link(p.code)?.let { url -> ShareLinks.send(context, context.getString(R.string.share_pl_text, p.title, url), p.title) }
                    },
                ),
            )
            MenuGroup {
                MenuRow(
                    if (saved != null) AuIcons.Check else LibIcons.PlaylistAdd,
                    stringResource(if (saved != null) R.string.share_pl_open_saved else R.string.share_pl_save),
                    enabled = tracks.isNotEmpty() && !load.saving,
                ) {
                    dismiss()
                    save()
                }
            }
        }
    }
    profile?.let { id -> PublicProfileSheet(graph, id, onDismiss = { profile = null }) }
}

/** "dari <nama>" with the owner's round photo (or letter); a tap opens the owner's profile when [onClick] is given. */
@Composable
private fun OwnerLine(owner: SharedOwner, onClick: (() -> Unit)?) {
    Row(
        Modifier
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UserAvatar(owner.name, owner.avatar, 24.dp, seed = owner.id.ifEmpty { null })
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.share_pl_from, owner.name), style = Ts.rowTitleSmall, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A calm state of the page: the mark, a title, one line and, when it helps, "Coba lagi". */
@Composable
private fun Notice(scope: ScreenScope, title: String, line: String?, retry: (() -> Unit)?) {
    val c = Au.colors
    Box(Modifier.fillMaxSize().background(c.background)) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 32.dp).padding(bottom = scope.bottomPadding.calculateBottomPadding()),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BrandMark(size = 72.dp)
            Spacer(Modifier.height(16.dp))
            Text(title, style = Ts.section, color = c.text, textAlign = TextAlign.Center)
            if (!line.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(line, style = Ts.secondary, color = c.muted, textAlign = TextAlign.Center)
            }
            if (retry != null) {
                Spacer(Modifier.height(20.dp))
                GlassPillButton(stringResource(R.string.playlists_retry), onClick = retry)
            }
        }
        com.auvalys.music.ui.screens.pages.HeroBar("", { 0f }, scope.back)
    }
}
