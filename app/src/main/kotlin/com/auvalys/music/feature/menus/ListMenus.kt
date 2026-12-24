package com.auvalys.music.feature.menus

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.downloads.SongCacheApi
import com.auvalys.music.feature.library.CoverImage
import com.auvalys.music.feature.library.LibIcons
import com.auvalys.music.feature.library.LibraryAccounts
import com.auvalys.music.feature.library.LocalIds
import com.auvalys.music.feature.library.MosaicCover
import com.auvalys.music.feature.library.Msg
import com.auvalys.music.feature.library.SongRepo
import com.auvalys.music.feature.library.groupState
import com.auvalys.music.feature.library.rememberDownloadStates
import com.auvalys.music.feature.library.toTrack
import com.auvalys.music.feature.playlists.PlaylistRepo
import com.auvalys.music.feature.playlists.PlaylistShare
import com.auvalys.music.feature.playlists.ProgressDialog
import com.auvalys.music.feature.playlists.danger
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.Track
import kotlinx.coroutines.launch

/** Runs a menu with dialogs: while a dialog shows the sheet is hidden, and the menu ends when the dialog closes. */
@Composable
private fun WithDialogs(scope: ScreenScope, onDismiss: () -> Unit, sheet: @Composable (show: (MenuDialog) -> Unit) -> Unit) {
    var dialog by remember { mutableStateOf<MenuDialog?>(null) }
    val d = dialog
    if (d != null && d !is MenuDialog.AddTo && !(d is MenuDialog.Confirm && d.compact)) {
        MenuDialogHost(scope, d) {
            dialog = null
            onDismiss()
        }
    } else {
        sheet { dialog = it }
        // "Tambah ke playlist" opens over the sheet, which stays open when the dialog closes (old app)
        if (d is MenuDialog.Confirm && d.compact) {
            com.auvalys.music.feature.playlists.ConfirmDialog(d.title, d.text, d.confirm, d.destructive, onDismiss = { dialog = null }, onConfirm = {
                d.action()
                onDismiss()
            }, compact = true)
        }
        if (d is MenuDialog.AddTo) {
            com.auvalys.music.feature.playlists.AddToPlaylistDialog(
                scope.graph,
                d.load,
                includeLiked = d.online,
                onDismiss = { dialog = null },
                onAdded = {
                    dialog = null
                },
            )
        }
    }
}

/** A small stack of covers as the header picture of a selection. */
@Composable
private fun SelectionHeader(songs: List<SongEntity>) {
    MenuHeader(
        cover = { m -> MosaicCover(songs.mapNotNull { it.thumbnailUrl }.take(4), m, RoundedCornerShape(10.dp), seed = songs.firstOrNull()?.id) },
        title = stringResource(R.string.library_selected_n, songs.size),
        subtitle = songs.take(3).joinToString(", ") { it.title },
    )
}

internal object SelectionMenus {
    @Composable
    fun Stored(
        scope: ScreenScope,
        songs: List<SongEntity>,
        kind: SelectionKind,
        playlistId: String?,
        positions: List<Int>,
        queueIndexes: List<Int>,
        onDismiss: () -> Unit,
        onDone: () -> Unit,
    ) {
        val graph = scope.graph
        val context = LocalContext.current
        val states by rememberDownloadStates(graph)
        var deleting by remember { mutableStateOf<Pair<Int, Int>?>(null) }
        deleting?.let { (i, n) ->
            ProgressDialog(stringResource(R.string.menus_delete_uploads_title), stringResource(R.string.menus_deleting_progress, i, n), i.toFloat() / n.coerceAtLeast(1))
            return
        }
        val tracks = songs.map { it.toTrack() }
        val remote = songs.filter { !LocalIds.isLocal(it.id) }
        val remoteIds = remote.map { it.id }
        val allLiked = songs.isNotEmpty() && songs.all { it.likedAt != null }
        val allInLibrary = songs.isNotEmpty() && songs.all { it.addedAt != null }
        val name = pluralStringResource(R.plurals.library_n_songs, songs.size, songs.size)
        fun end() {
            onDismiss()
            onDone()
        }
        var confirmUploads by remember { mutableStateOf(false) }
        if (confirmUploads) {
            // own dialog: the "deleting x of y" view must stay up after confirming
            com.auvalys.music.feature.playlists.LibDialog(
                title = stringResource(R.string.menus_delete_uploads),
                onDismiss = {
                    confirmUploads = false
                    end()
                },
                confirmText = stringResource(R.string.menus_delete),
                destructive = true,
                onConfirm = {
                    confirmUploads = false
                    deleting = 0 to remote.size
                    deleteUploads(scope, remote, progress = { i, n -> deleting = i to n }) {
                        deleting = null
                        end()
                    }
                },
                dismissText = stringResource(R.string.library_cancel),
            ) { androidx.compose.material3.Text(stringResource(R.string.menus_delete_uploads_confirm, remote.size), style = Au.type.body, color = Au.colors.muted) }
            return
        }
        WithDialogs(scope, onDismiss = { end() }) { show ->
            MenuSheet(onDismiss) {
                // no header on selection sheets (spec 19.4)
                val history = kind == SelectionKind.HISTORY || kind == SelectionKind.QUEUE
                QuickTiles(
                    listOf(
                        QuickTile(AuIcons.Play, stringResource(R.string.menus_play), enabled = songs.isNotEmpty()) {
                            MenuActions.play(context, scope, { tracks }, shuffle = false, title = null)
                            end()
                        },
                        QuickTile(AuIcons.Shuffle, stringResource(R.string.menus_shuffle), enabled = songs.isNotEmpty()) {
                            MenuActions.play(context, scope, { tracks }, shuffle = true, title = null)
                            end()
                        },
                        QuickTile(LibIcons.PlaylistAdd, stringResource(R.string.menus_add_to_playlist), enabled = songs.isNotEmpty()) { show(MenuDialog.AddTo({ songs })) },
                    ),
                )
                MenuGroup {
                    if (kind == SelectionKind.QUEUE && queueIndexes.isNotEmpty()) {
                        MenuRow(LibIcons.Delete, stringResource(R.string.menus_delete), destructive = true) {
                            val c = scope.player.controller
                            if (c != null) queueIndexes.sortedDescending().forEach { i -> if (i in 0 until c.mediaItemCount) c.removeMediaItem(i) }
                            end()
                        }
                    }
                    if (!history) {
                        MenuRow(com.auvalys.music.ui.components.SpecIcons.PlaylistPlay, stringResource(R.string.menus_play_next)) {
                            MenuActions.playNext(context, scope) { tracks }
                            end()
                        }
                    }
                    MenuRow(AuIcons.Queue, stringResource(R.string.menus_add_to_queue)) {
                        MenuActions.addToQueue(context, scope) { tracks }
                        end()
                    }
                    if (!history) {
                        MenuRow(if (allInLibrary) LibIcons.InLibrary else LibIcons.LibraryAdd, stringResource(if (allInLibrary) R.string.menus_remove_library else R.string.menus_add_library)) {
                            graph.scope.launch { SongRepo.setInLibrary(graph, songs, !allInLibrary) }
                            end()
                        }
                    }
                    MenuRow(if (allLiked) LibIcons.Heart else LibIcons.HeartFilled, stringResource(if (allLiked) R.string.menus_unlike_all else R.string.menus_like_all)) {
                        graph.scope.launch { SongRepo.setLiked(graph, if (allLiked) songs else songs.filter { it.likedAt == null }, !allLiked) }
                        end()
                    }
                }
                MenuGroup {
                    if (remoteIds.isNotEmpty()) {
                        ListDownloadRow(scope, name, remoteIds, groupState(remoteIds, states), states, show)
                    }
                    if (kind == SelectionKind.CACHE) {
                        MenuRow(LibIcons.Delete, stringResource(R.string.menus_remove_cache), destructive = true) {
                            SongCacheApi.remove(context, graph, songs.map { it.id })
                            Msg.show(context, R.string.menus_msg_removed_cache)
                            end()
                        }
                    }
                    if (playlistId != null && positions.isNotEmpty()) {
                        MenuRow(LibIcons.Delete, stringResource(R.string.menus_remove_from_playlist), destructive = true) {
                            graph.scope.launch { PlaylistRepo.removeEntries(graph, playlistId, positions) }
                            Msg.show(context, R.string.menus_msg_removed_playlist)
                            end()
                        }
                    }
                    if (kind == SelectionKind.UPLOADS && remote.isNotEmpty()) {
                        MenuRow(LibIcons.Delete, stringResource(R.string.menus_delete_uploads), destructive = true) { confirmUploads = true }
                    }
                }
            }
        }
    }

    @Composable
    fun Online(scope: ScreenScope, tracks: List<Track>, onDismiss: () -> Unit, onDone: () -> Unit) {
        val graph = scope.graph
        val context = LocalContext.current
        val states by rememberDownloadStates(graph)
        val ids = tracks.map { it.videoId }
        val stored by remember(ids) { graph.db.songs().observeMany(ids.take(900)) }.collectAsState(initial = emptyList())
        val byId = stored.associateBy { it.id }
        val allLiked = tracks.isNotEmpty() && tracks.all { byId[it.videoId]?.likedAt != null }
        val allInLibrary = tracks.isNotEmpty() && tracks.all { byId[it.videoId]?.addedAt != null }
        val name = pluralStringResource(R.plurals.library_n_songs, tracks.size, tracks.size)
        fun end() {
            onDismiss()
            onDone()
        }
        WithDialogs(scope, onDismiss = { end() }) { show ->
            MenuSheet(onDismiss) {
                QuickTiles(
                    listOf(
                        QuickTile(AuIcons.Play, stringResource(R.string.menus_play)) {
                            MenuActions.play(context, scope, { tracks }, shuffle = false, title = null)
                            end()
                        },
                        QuickTile(AuIcons.Shuffle, stringResource(R.string.menus_shuffle)) {
                            MenuActions.play(context, scope, { tracks }, shuffle = true, title = null)
                            end()
                        },
                        QuickTile(AuIcons.Queue, stringResource(R.string.menus_add_to_queue)) {
                            MenuActions.addToQueue(context, scope) { tracks }
                            end()
                        },
                    ),
                )
                MenuGroup {
                    MenuRow(LibIcons.PlaylistAdd, stringResource(R.string.menus_add_to_playlist)) { show(MenuDialog.AddTo({ SongRepo.store(graph, tracks) }, online = true)) }
                    MenuRow(if (allInLibrary) LibIcons.InLibrary else LibIcons.LibraryAdd, stringResource(if (allInLibrary) R.string.menus_remove_library else R.string.menus_add_library)) {
                        graph.scope.launch { SongRepo.setInLibrary(graph, SongRepo.store(graph, tracks), !allInLibrary) }
                        end()
                    }
                    MenuRow(if (allLiked) LibIcons.Heart else LibIcons.HeartFilled, stringResource(if (allLiked) R.string.menus_unlike_all else R.string.menus_like_all)) {
                        graph.scope.launch { likeTracks(scope, tracks, !allLiked) }
                        end()
                    }
                    ListDownloadRow(
                        scope,
                        name,
                        ids,
                        groupState(ids, states),
                        states,
                        show,
                    )
                }
            }
        }
    }
}

internal object PageMenusImpl {
    @Composable
    fun Local(scope: ScreenScope, playlist: PlaylistEntity, songs: List<SongEntity>, onDismiss: () -> Unit, onDeleted: () -> Unit) {
        val graph = scope.graph
        val context = LocalContext.current
        val states by rememberDownloadStates(graph)
        val covers by remember(playlist.id) { graph.db.playlists().covers(playlist.id) }.collectAsState(initial = emptyList())
        val remoteIds = songs.filter { !LocalIds.isLocal(it.id) }.map { it.id }
        val tracks = songs.map { it.toTrack() }
        WithDialogs(scope, onDismiss) { show ->
            MenuSheet(onDismiss) {
                MenuGroup {
                    MenuActions.posterRoute(songs.map { it.id })?.let { route ->
                        MenuRow(LibIcons.Image, stringResource(R.string.menus_make_poster), stringResource(R.string.menus_desc_poster)) {
                            onDismiss()
                            scope.open(route)
                        }
                    }
                    if (playlist.editable) MenuRow(LibIcons.Edit, stringResource(R.string.menus_rename)) { show(MenuDialog.Rename(playlist)) }
                    playlist.remoteId?.let { remote ->
                        MenuRow(com.auvalys.music.ui.components.SpecIcons.Sync, stringResource(R.string.menus_sync), stringResource(R.string.menus_desc_sync)) {
                            onDismiss()
                            graph.scope.launch {
                                val extras = LibraryAccounts.active
                                if (extras == null) {
                                    Msg.show(context, R.string.menus_msg_not_available)
                                } else {
                                    runCatching { extras.syncList("playlist:$remote", force = true) }
                                        .onSuccess { Msg.show(context, R.string.menus_msg_synced) }
                                        .onFailure { Msg.show(context, R.string.menus_msg_account_failed) }
                                }
                            }
                        }
                    }
                    MenuRow(AuIcons.Queue, stringResource(R.string.menus_add_to_queue), enabled = songs.isNotEmpty()) {
                        onDismiss()
                        MenuActions.addToQueue(context, scope) { tracks }
                    }
                    // one group on the old sheet: poster, edit, queue, download, share, export, delete
                    if (remoteIds.isNotEmpty()) {
                        ListDownloadRow(scope, playlist.title, remoteIds, groupState(remoteIds, states), states, show, withDescriptions = true) {
                            // a saved list of someone else keeps no songs once its downloads are gone
                            if (!playlist.editable) graph.scope.launch { graph.db.playlists().clearEntries(playlist.id) }
                        }
                    }
                    MenuRow(LibIcons.Share, stringResource(R.string.menus_share), stringResource(R.string.menus_desc_share_local)) {
                        onDismiss()
                        val remote = playlist.remoteId
                        // an own playlist: the share menu (Auvalys link, song list, YouTube link) opens from here (FEATURES 44)
                        if (PlaylistShare.offered(playlist)) {
                            PlaylistShare.openMenu(playlist.id)
                        } else {
                            ShareLinks.send(context, if (remote != null) ShareLinks.playlist(remote) else MenuActions.titlesText(playlist.title, songs), playlist.title)
                        }
                    }
                    if (songs.isNotEmpty()) MenuRow(LibIcons.Export, stringResource(R.string.menus_export)) { show(MenuDialog.Export(playlist.title, songs, online = false)) }
                    MenuRow(LibIcons.Delete, stringResource(R.string.menus_delete_playlist), destructive = true) {
                        show(
                            MenuDialog.Confirm(
                                context.getString(R.string.menus_delete_playlist),
                                context.getString(R.string.menus_delete_playlist_confirm, playlist.title),
                                context.getString(R.string.library_ok),
                                destructive = false,
                                compact = true,
                            ) {
                                graph.scope.launch { PlaylistRepo.delete(graph, playlist.id) }
                                onDeleted()
                            },
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun List(scope: ScreenScope, kind: PageMenuKind, title: String, songs: List<SongEntity>, onDismiss: () -> Unit) {
        val graph = scope.graph
        val context = LocalContext.current
        val states by rememberDownloadStates(graph)
        val remoteIds = songs.filter { !LocalIds.isLocal(it.id) }.map { it.id }
        val tracks = songs.map { it.toTrack() }
        WithDialogs(scope, onDismiss) { show ->
            MenuSheet(onDismiss) {
                MenuGroup {
                    MenuRow(AuIcons.Queue, stringResource(R.string.menus_add_to_queue), enabled = songs.isNotEmpty()) {
                        onDismiss()
                        MenuActions.addToQueue(context, scope) { tracks }
                    }
                    if (kind == PageMenuKind.AUTO && songs.isNotEmpty()) {
                        MenuRow(LibIcons.Export, stringResource(R.string.menus_export)) { show(MenuDialog.Export(title, songs, online = false)) }
                    }
                    if (kind != PageMenuKind.CACHED) {
                        MenuActions.posterRoute(songs.map { it.id })?.let { route ->
                            MenuRow(LibIcons.Image, stringResource(R.string.menus_make_poster), stringResource(R.string.menus_desc_poster)) {
                                onDismiss()
                                scope.open(route)
                            }
                        }
                    }
                    if (remoteIds.isNotEmpty()) ListDownloadRow(scope, title, remoteIds, groupState(remoteIds, states), states, show, withDescriptions = true)
                }
            }
        }
    }
}
