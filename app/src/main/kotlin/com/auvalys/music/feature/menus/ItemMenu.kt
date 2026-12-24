package com.auvalys.music.feature.menus

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.room.withTransaction
import com.auvalys.music.R
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.Account
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.backup.ExportPlaylistDialog
import com.auvalys.music.feature.downloads.Downloads
import com.auvalys.music.feature.downloads.SongCacheApi
import com.auvalys.music.feature.library.AutoPlaylists
import com.auvalys.music.feature.library.CoverImage
import com.auvalys.music.feature.library.DlState
import com.auvalys.music.feature.library.LibIcons
import com.auvalys.music.feature.library.LibraryAccounts
import com.auvalys.music.feature.library.LocalIds
import com.auvalys.music.feature.library.MosaicCover
import com.auvalys.music.feature.library.Msg
import com.auvalys.music.feature.library.SongRepo
import com.auvalys.music.feature.library.groupState
import com.auvalys.music.feature.library.rememberDownloadStates
import com.auvalys.music.feature.library.toDlState
import com.auvalys.music.feature.library.toEntity
import com.auvalys.music.feature.library.toTrack
import com.auvalys.music.feature.playlists.AddToPlaylistDialog
import com.auvalys.music.feature.playlists.ConfirmDialog
import com.auvalys.music.feature.playlists.PlaylistRepo
import com.auvalys.music.feature.playlists.RenamePlaylistDialog
import com.auvalys.music.feature.playlists.danger
import com.auvalys.music.ui.components.formatDuration
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Track
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A dialog opened from a menu; while one shows, the sheet is hidden and the menu closes when it is done. */
internal sealed interface MenuDialog {
    data class AddTo(val load: suspend () -> List<SongEntity>, val online: Boolean = false) : MenuDialog

    data class Export(val name: String, val songs: List<SongEntity>, val online: Boolean) : MenuDialog

    data class Confirm(val title: String, val text: String?, val confirm: String, val destructive: Boolean, val compact: Boolean = false, val action: () -> Unit) : MenuDialog

    data class EditSong(val song: SongEntity) : MenuDialog

    data class Details(val song: SongEntity) : MenuDialog

    data class Artists(val artists: List<ArtistRef>) : MenuDialog

    data class Rename(val playlist: PlaylistEntity) : MenuDialog
}

@Composable
internal fun MenuDialogHost(scope: ScreenScope, dialog: MenuDialog, close: () -> Unit) {
    val graph = scope.graph
    when (dialog) {
        is MenuDialog.AddTo -> AddToPlaylistDialog(graph, dialog.load, includeLiked = dialog.online, onDismiss = close)
        is MenuDialog.Export -> ExportPlaylistDialog(graph, dialog.name, dialog.songs, dialog.online, close)
        is MenuDialog.Confirm -> ConfirmDialog(dialog.title, dialog.text, dialog.confirm, dialog.destructive, onDismiss = close, onConfirm = dialog.action, compact = dialog.compact)
        is MenuDialog.EditSong -> EditSongDialog(scope, dialog.song, close)
        is MenuDialog.Details -> DetailsDialog(scope, dialog.song, close)
        is MenuDialog.Artists -> ArtistPickerDialog(scope, dialog.artists, close)
        is MenuDialog.Rename -> RenamePlaylistDialog(graph, dialog.playlist, close)
    }
}

/** The registered item menu: picks the menu for the item type, stored or online. */
@Composable
internal fun ItemMenu(item: MusicItem, ctx: MenuContext, scope: ScreenScope, dismiss: () -> Unit) {
    var dialog by remember(item) { mutableStateOf<MenuDialog?>(null) }
    val d = dialog
    // "Tambah ke playlist" opens over the menu, as on the old app: the menu stays under the dialog's scrim and is still
    // open when the dialog closes (cancelled or added); the other dialogs replace the menu
    if (d != null && d !is MenuDialog.AddTo && !(d is MenuDialog.Confirm && d.compact)) {
        MenuDialogHost(scope, d) {
            dialog = null
            dismiss()
        }
        return
    }
    val show: (MenuDialog) -> Unit = { dialog = it }
    when (item) {
        is Track -> SongMenu(item, ctx, scope, dismiss, show)
        is Album -> AlbumMenu(item, scope, dismiss, show)
        is Artist -> ArtistMenu(item, scope, dismiss)
        is Playlist -> PlaylistMenu(item, ctx, scope, dismiss, show)
    }
    if (d is MenuDialog.Confirm && d.compact) {
        ConfirmDialog(d.title, d.text, d.confirm, d.destructive, onDismiss = { dialog = null }, onConfirm = {
            d.action()
            dismiss()
        }, compact = true)
    }
    if (d is MenuDialog.AddTo) {
        AddToPlaylistDialog(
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

// ---------------------------------------------------------------- songs

@Composable
private fun SongMenu(track: Track, ctx: MenuContext, scope: ScreenScope, dismiss: () -> Unit, show: (MenuDialog) -> Unit) {
    val graph = scope.graph
    val context = LocalContext.current
    val ui = rememberCoroutineScope()
    val id = track.videoId
    val storedFlow = remember(id) { graph.db.songs().observe(id) }
    val stored by storedFlow.collectAsState(initial = null)
    val song = stored ?: track.toEntity()
    val isLocal = LocalIds.isLocal(id)
    val episode = song.episode
    val download by remember(id) { graph.db.downloads().observe(id) }.collectAsState(initial = null)
    val dl = download.toDlState()
    val pinned by remember(id) { Pins.observe(graph, Pins.SONG, id) }.collectAsState(initial = false)
    val isStored = stored != null
    val liked = if (episode) song.addedAt != null else song.likedAt != null

    suspend fun ensure(): SongEntity = stored ?: SongRepo.storeOne(graph, track)

    fun toggleLike() {
        graph.scope.launch {
            val s = ensure()
            if (s.episode) {
                setForLater(scope, s, s.addedAt == null)
            } else {
                SongRepo.setLiked(graph, listOf(s), s.likedAt == null)
            }
        }
    }

    MenuSheet(dismiss, header = {
        MenuHeader(
            cover = { CoverImage(song.thumbnailUrl, it, RoundedCornerShape(10.dp), seed = id) },
            title = song.title,
            subtitle = listOfNotNull(song.artistNames.takeIf { it.isNotBlank() }, formatDuration(song.durationSec).takeIf { it.isNotEmpty() }).joinToString(" • "),
        ) {
            IconButton(onClick = ::toggleLike) {
                Icon(
                    if (liked) LibIcons.HeartFilled else LibIcons.Heart,
                    stringResource(if (episode) (if (liked) R.string.menus_remove_later else R.string.menus_save_later) else if (liked) R.string.menus_unlike else R.string.menus_like),
                    tint = if (liked) com.auvalys.music.ui.theme.IosPop.red(Au.colors.dark) else Au.colors.text,
                )
            }
        }
    }) {
        val addTo = QuickTile(LibIcons.PlaylistAdd, stringResource(R.string.menus_add_to_playlist)) { show(MenuDialog.AddTo({ listOf(ensure()) }, online = !isStored)) }
        val share = QuickTile(LibIcons.Share, stringResource(R.string.menus_share)) {
            dismiss()
            ShareLinks.send(context, ShareLinks.song(id), song.title)
        }
        val tiles =
            if (isStored) {
                listOfNotNull(QuickTile(LibIcons.Edit, stringResource(R.string.menus_edit)) { show(MenuDialog.EditSong(song)) }, addTo, share.takeIf { !isLocal })
            } else {
                listOf(
                    QuickTile(AuIcons.Next, stringResource(R.string.menus_play_next)) {
                        dismiss()
                        MenuActions.playNext(context, scope) { listOf(track) }
                    },
                    addTo,
                    share,
                )
            }
        QuickTiles(tiles)
        MenuGroup {
            if (!isLocal) {
                MenuRow(AuIcons.Radio, stringResource(R.string.menus_start_radio), stringResource(R.string.menus_desc_radio)) {
                    dismiss()
                    MenuActions.startRadio(context, scope, song.toTrack())
                }
            }
            if (isStored) {
                MenuRow(com.auvalys.music.ui.components.SpecIcons.PlaylistPlay, stringResource(R.string.menus_play_next)) {
                    dismiss()
                    MenuActions.playNext(context, scope) { listOf(song.toTrack()) }
                }
            }
            MenuRow(AuIcons.Queue, stringResource(R.string.menus_add_to_queue)) {
                dismiss()
                MenuActions.addToQueue(context, scope) { listOf(song.toTrack()) }
            }
        }
        MenuGroup {
            MenuRow(if (pinned) LibIcons.Remove else LibIcons.Plus, stringResource(if (pinned) R.string.menus_unpin else R.string.menus_pin)) {
                val pin = Pins.pin(Pins.SONG, id, song.title, song.artistNames, song.thumbnailUrl, song.explicit)
                graph.scope.launch {
                    ensure()
                    Pins.set(graph, pin, !pinned)
                }
                dismiss()
            }
            if (episode) {
                MenuRow(LibIcons.Clock, stringResource(if (song.addedAt != null) R.string.menus_remove_later else R.string.menus_save_later)) {
                    graph.scope.launch { setForLater(scope, ensure(), song.addedAt == null) }
                }
            } else {
                val inLib = song.addedAt != null
                MenuRow(if (inLib) LibIcons.InLibrary else LibIcons.LibraryAdd, stringResource(if (inLib) R.string.menus_remove_library else R.string.menus_add_library)) {
                    graph.scope.launch { SongRepo.setInLibrary(graph, listOf(ensure()), !inLib) }
                }
            }
            ctx.historyEventId?.let { eventId ->
                MenuRow(LibIcons.Delete, stringResource(R.string.menus_remove_history), destructive = true) {
                    graph.scope.launch(Dispatchers.IO) { runCatching { graph.db.history().deleteEvent(eventId) } }
                    Msg.show(context, R.string.menus_msg_removed_history)
                    dismiss()
                }
            }
            val pid = ctx.playlistId
            val pos = ctx.playlistPosition
            if (pid != null && pos != null) {
                MenuRow(LibIcons.Delete, stringResource(R.string.menus_remove_from_playlist), destructive = true) {
                    graph.scope.launch { PlaylistRepo.removeEntries(graph, pid, listOf(pos)) }
                    Msg.show(context, R.string.menus_msg_removed_playlist)
                    dismiss()
                }
            }
            if (ctx.fromCache) {
                MenuRow(LibIcons.Delete, stringResource(R.string.menus_remove_cache), destructive = true) {
                    SongCacheApi.remove(context, graph, listOf(id))
                    Msg.show(context, R.string.menus_msg_removed_cache)
                    dismiss()
                }
            }
            if ((ctx.uploads || song.uploaded) && !isLocal) {
                MenuRow(LibIcons.Delete, stringResource(R.string.menus_delete_upload), destructive = true) {
                    show(
                        MenuDialog.Confirm(
                            context.getString(R.string.menus_delete_upload),
                            context.getString(R.string.menus_delete_upload_confirm),
                            context.getString(R.string.menus_delete),
                            destructive = true,
                        ) { deleteUploads(scope, listOf(song)) },
                    )
                }
            }
        }
        if (!isLocal) {
            MenuGroup {
                DownloadMenuRow(
                    dl,
                    failedError = download?.error,
                    onDownload = {
                        graph.scope.launch {
                            ensure()
                            Downloads.enqueue(context, graph, listOf(id))
                        }
                    },
                    onCancel = { Downloads.cancel(context, graph, listOf(id)) },
                    onRemove = { Downloads.remove(context, graph, listOf(id)) },
                )
                if (dl == DlState.DONE && Build.VERSION.SDK_INT >= 29) {
                    MenuRow(LibIcons.Folder, stringResource(R.string.menus_save_device), stringResource(R.string.menus_save_device_desc)) {
                        dismiss()
                        Downloads.saveToDevice(context, graph, id)
                    }
                }
            }
        }
        MenuGroup {
            val artists = MenuActions.openableArtists(song.toTrack().artists)
            if (!episode && artists.isNotEmpty()) {
                MenuRow(LibIcons.Person, stringResource(R.string.menus_view_artist), artists.joinToString(", ") { it.name }) {
                    if (artists.size == 1) {
                        dismiss()
                        scope.open(MenuActions.artistRoute(artists[0].id!!))
                    } else {
                        show(MenuDialog.Artists(artists))
                    }
                }
            }
            val albumId = song.albumId
            if (albumId != null) {
                if (episode || albumId.startsWith("MPSP")) {
                    MenuRow(LibIcons.Mic, stringResource(R.string.menus_view_podcast), song.albumTitle) {
                        dismiss()
                        scope.open(MenuActions.podcastRoute(albumId))
                    }
                    PodcastSaveRow(scope, albumId, song.albumTitle)
                } else {
                    MenuRow(LibIcons.Disc, stringResource(R.string.menus_view_album), song.albumTitle) {
                        dismiss()
                        scope.open(MenuActions.albumRoute(albumId))
                    }
                }
            }
            if (!isLocal) {
                RefetchRow(scope, track, isStored)
                MenuRow(LibIcons.Info, stringResource(R.string.menus_details)) { show(MenuDialog.Details(song)) }
            }
        }
    }
}

/**
 * "Muat ulang" as on the old menu: an ordinary row (title, description, the sync icon at the end in Kaca) whose icon turns
 * once counter-clockwise (800 ms) while the song's details are read again from YouTube Music.
 */
@Composable
private fun RefetchRow(scope: ScreenScope, track: Track, isStored: Boolean) {
    val graph = scope.graph
    val context = LocalContext.current
    val ui = rememberCoroutineScope()
    val turn = remember { Animatable(0f) }
    MenuRow(
        com.auvalys.music.ui.components.SpecIcons.Sync,
        stringResource(R.string.menus_refetch),
        stringResource(R.string.menus_desc_refetch),
        iconContent = {
            Icon(
                com.auvalys.music.ui.components.SpecIcons.Sync,
                null,
                tint = if (Au.look.glass) Au.colors.text.copy(alpha = 0.92f) else Au.colors.text,
                modifier = Modifier.size(24.dp).rotate(turn.value),
            )
        },
    ) {
        ui.launch {
            turn.snapTo(0f)
            turn.animateTo(-360f, tween(800))
        }
        graph.scope.launch {
            val ok = refetch(scope, track.videoId, isStored)
            Msg.show(context, if (ok) R.string.menus_msg_refetched else R.string.menus_msg_refetch_failed)
        }
    }
}

/** Reads a song again from YouTube Music and updates what is stored (the user's own title / artist edits too). */
internal suspend fun refetch(scope: ScreenScope, videoId: String, isStored: Boolean): Boolean {
    val graph = scope.graph
    return runCatching {
        val q = graph.youtube.queue(videoId = videoId)
        val t = q.tracks.getOrNull(q.current)?.takeIf { it.videoId == videoId } ?: q.tracks.firstOrNull { it.videoId == videoId } ?: return false
        val dao = graph.db.songs()
        val old = dao.get(videoId)
        val fresh = t.toEntity()
        dao.upsert(
            old?.copy(
                title = fresh.title,
                artistNames = fresh.artistNames.ifEmpty { old.artistNames },
                artistIds = fresh.artistIds.ifEmpty { old.artistIds },
                albumId = fresh.albumId ?: old.albumId,
                albumTitle = fresh.albumTitle ?: old.albumTitle,
                durationSec = fresh.durationSec ?: old.durationSec,
                thumbnailUrl = fresh.thumbnailUrl ?: old.thumbnailUrl,
                explicit = fresh.explicit,
                isVideo = fresh.isVideo,
            ) ?: fresh,
        )
        true
    }.getOrDefault(false)
}

/** Saves / removes an episode for later: locally first, then on the account. */
internal suspend fun setForLater(scope: ScreenScope, song: SongEntity, saved: Boolean) {
    val graph = scope.graph
    val context = graph.app
    graph.db.songs().upsert(song.copy(episode = true, addedAt = if (saved) System.currentTimeMillis() else null))
    val extras = LibraryAccounts.active ?: return
    runCatching { extras.setEpisodeForLater(song.id, saved) }
        .onFailure { Msg.show(context, if (saved) R.string.menus_msg_save_later_failed else R.string.menus_msg_remove_later_failed) }
}

@Composable
private fun PodcastSaveRow(scope: ScreenScope, podcastId: String, name: String?) {
    val graph = scope.graph
    val context = LocalContext.current
    val podcast by remember(podcastId) { graph.db.podcasts().observe(podcastId) }.collectAsState(initial = null)
    val saved = podcast?.savedAt != null
    MenuRow(LibIcons.Mic, stringResource(if (saved) R.string.menus_remove_podcast else R.string.menus_save_podcast)) {
        graph.scope.launch {
            val dao = graph.db.podcasts()
            val now = System.currentTimeMillis()
            dao.upsert(
                (podcast ?: PodcastEntity(id = podcastId, title = name?.takeIf { it.isNotBlank() } ?: context.getString(R.string.menus_unknown_podcast)))
                    .copy(savedAt = if (saved) null else now, updatedAt = now),
            )
            runCatching { LibraryAccounts.active?.setPodcastSaved(podcastId, !saved) }
                .onFailure { Msg.show(context, R.string.menus_msg_account_failed) }
        }
    }
}

/** Deletes uploads on YouTube Music (non-dismissable progress for several), then drops the uploaded mark. */
internal fun deleteUploads(scope: ScreenScope, songs: List<SongEntity>, progress: ((Int, Int) -> Unit)? = null, done: ((Int) -> Unit)? = null) {
    val graph = scope.graph
    val context = graph.app
    val extras = LibraryAccounts.active
    if (extras == null) {
        Msg.show(context, R.string.menus_msg_not_available)
        done?.invoke(0)
        return
    }
    graph.scope.launch {
        var ok = 0
        songs.forEachIndexed { i, s ->
            progress?.invoke(i + 1, songs.size)
            val r = runCatching { extras.deleteUpload(s.id) }
            if (r.isSuccess) {
                ok++
                runCatching { graph.db.songs().upsert(s.copy(uploaded = false, addedAt = null, likedAt = null)) }
            }
        }
        if (songs.size == 1) {
            Msg.show(context, if (ok == 1) R.string.menus_msg_deleted_upload else R.string.menus_msg_delete_failed)
        } else {
            Msg.show(context, context.getString(R.string.menus_msg_deleted_n, ok))
        }
        done?.invoke(ok)
    }
}

// ---------------------------------------------------------------- albums

@Composable
private fun AlbumMenu(album: Album, scope: ScreenScope, dismiss: () -> Unit, show: (MenuDialog) -> Unit) {
    val graph = scope.graph
    val context = LocalContext.current
    val id = album.browseId
    val isLocal = LocalIds.isLocal(id)
    val stored by remember(id) { graph.db.albums().observe(id) }.collectAsState(initial = null)
    // the album's songs: stored ones, or fetched and stored quietly (not added to the library)
    val songs by produceState<List<SongEntity>?>(null, id) {
        value =
            withContext(Dispatchers.IO) {
                val have = graph.db.songs().byAlbumNow(id)
                val known = graph.db.albums().get(id)?.songCount
                if (isLocal || (have.isNotEmpty() && (known == null || have.size >= known))) {
                    have.sortedBy { it.title.lowercase() }
                } else {
                    runCatching { MenuActions.albumSongs(graph, id) }.getOrElse { have }
                }
            }
    }
    val states by rememberDownloadStates(graph)
    val ids = songs.orEmpty().map { it.id }
    val dl = groupState(ids, states)
    val pinned by remember(id) { Pins.observe(graph, Pins.ALBUM, id) }.collectAsState(initial = false)
    val saved = stored?.savedAt != null
    val title = stored?.title ?: album.title
    val artists = stored?.artistNames?.takeIf { it.isNotBlank() } ?: album.artists.joinToString(", ") { it.name }
    val cover = stored?.thumbnailUrl ?: album.thumbnails.pick(300)?.sized(544)
    val tracks = { songs.orEmpty().map { it.toTrack() } }

    MenuSheet(dismiss, header = {
        MenuHeader(
            cover = { CoverImage(cover, it, RoundedCornerShape(10.dp), seed = id) },
            title = title,
            subtitle =
                listOfNotNull(
                    artists.takeIf { it.isNotBlank() },
                    (songs?.size?.takeIf { it > 0 } ?: stored?.songCount)?.let { n -> androidx.compose.ui.res.pluralStringResource(R.plurals.library_n_songs, n, n) },
                    (stored?.year ?: album.year)?.toString(),
                ).joinToString(" • "),
        ) {
            IconButton(onClick = {
                graph.scope.launch {
                    val dao = graph.db.albums()
                    if (dao.get(id) == null) {
                        dao.upsert(
                            AlbumEntity(
                                id = id,
                                title = album.title,
                                artistNames = album.artists.joinToString(", ") { it.name },
                                artistIds = album.artists.joinToString(",") { it.id.orEmpty() }.trimEnd(','),
                                year = album.year,
                                thumbnailUrl = cover,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                    dao.setSaved(id, if (saved) null else System.currentTimeMillis())
                    if (!isLocal) {
                        val remote = dao.get(id)?.playlistId ?: id
                        runCatching { Account.active?.setSaved(remote, !saved) }.onFailure { Msg.show(context, R.string.menus_msg_account_failed) }
                    }
                }
            }) { Icon(if (saved) LibIcons.HeartFilled else LibIcons.Heart, null, tint = if (saved) Au.colors.accent else Au.colors.text) }
        }
    }) {
        // the old album menu had two tiles only, "Acak" and "Bagikan" (the page's own Putar plays the album)
        QuickTiles(
            listOfNotNull(
                QuickTile(AuIcons.Shuffle, stringResource(R.string.menus_shuffle), enabled = songs != null, loading = songs == null) {
                    dismiss()
                    MenuActions.play(context, scope, { tracks() }, shuffle = true, title = title)
                },
                if (!isLocal) {
                    QuickTile(LibIcons.Share, stringResource(R.string.menus_share)) {
                        dismiss()
                        val pl = stored?.playlistId
                        ShareLinks.send(context, if (pl != null) ShareLinks.playlist(pl) else "https://music.youtube.com/browse/$id", title)
                    }
                } else {
                    null
                },
            ),
        )
        MenuGroup {
            MenuActions.posterRoute(ids)?.let { route ->
                MenuRow(LibIcons.Image, stringResource(R.string.menus_make_poster), stringResource(R.string.menus_desc_poster)) {
                    dismiss()
                    scope.open(route)
                }
            }
            MenuRow(com.auvalys.music.ui.components.SpecIcons.PlaylistPlay, stringResource(R.string.menus_play_next), enabled = songs != null) {
                dismiss()
                MenuActions.playNext(context, scope) { tracks() }
            }
            MenuRow(AuIcons.Queue, stringResource(R.string.menus_add_to_queue), enabled = songs != null) {
                dismiss()
                MenuActions.addToQueue(context, scope) { tracks() }
            }
            MenuRow(LibIcons.PlaylistAdd, stringResource(R.string.menus_add_to_playlist), enabled = songs != null) { show(MenuDialog.AddTo({ songs.orEmpty() })) }
            MenuRow(if (pinned) LibIcons.Remove else LibIcons.Plus, stringResource(if (pinned) R.string.menus_unpin else R.string.menus_pin)) {
                graph.scope.launch { Pins.set(graph, Pins.pin(Pins.ALBUM, id, title, artists, cover), !pinned) }
                dismiss()
            }
        }
        // as on the old menu: download, export, and artist + refetch each in a card of their own
        if (!isLocal && songs != null) {
            MenuGroup {
                DownloadMenuRow(
                    dl,
                    onDownload = { Downloads.enqueue(context, graph, ids) },
                    onCancel = { Downloads.cancel(context, graph, ids.filter { states[it] == DlState.WORKING }) },
                    onRemove = { Downloads.remove(context, graph, ids) },
                )
            }
        }
        if (!songs.isNullOrEmpty()) {
            MenuGroup {
                MenuRow(LibIcons.Export, stringResource(R.string.menus_export)) { show(MenuDialog.Export(title, songs.orEmpty(), online = false)) }
            }
        }
        val artistRefs = MenuActions.openableArtists(stored?.let { s -> s.artistNames.split(", ").zip(s.artistIds.split(",")) { n, i -> ArtistRef(n, i.ifBlank { null }) } } ?: album.artists)
        if (artistRefs.isNotEmpty() || !isLocal) MenuGroup {
            if (artistRefs.isNotEmpty()) {
                MenuRow(LibIcons.Person, stringResource(R.string.menus_view_artist)) {
                    if (artistRefs.size == 1) {
                        dismiss()
                        scope.open(MenuActions.artistRoute(artistRefs[0].id!!))
                    } else {
                        show(MenuDialog.Artists(artistRefs))
                    }
                }
            }
            if (!isLocal) {
                MenuRow(com.auvalys.music.ui.components.SpecIcons.Sync, stringResource(R.string.menus_refetch), stringResource(R.string.menus_desc_refetch)) {
                    graph.scope.launch {
                        val ok = runCatching { MenuActions.storeAlbum(graph, id, graph.youtube.album(id)) }.isSuccess
                        Msg.show(context, if (ok) R.string.menus_msg_refetched else R.string.menus_msg_refetch_failed)
                    }
                    dismiss()
                }
            }
        }
    }
}

// ---------------------------------------------------------------- artists

@Composable
private fun ArtistMenu(artist: Artist, scope: ScreenScope, dismiss: () -> Unit) {
    val graph = scope.graph
    val context = LocalContext.current
    val id = artist.browseId
    val isLocal = LocalIds.isLocal(id)
    val stored by remember(id) { graph.db.artists().observe(id) }.collectAsState(initial = null)
    val songs by remember(id) { graph.db.songs().byArtist(id) }.collectAsState(initial = emptyList())
    val library = remember(songs) { songs.filter { it.addedAt != null }.sortedByDescending { it.addedAt } }
    val pinned by remember(id) { Pins.observe(graph, Pins.ARTIST, id) }.collectAsState(initial = false)
    val subscribed = stored?.followedAt != null
    val name = stored?.name ?: artist.title
    val picture = stored?.thumbnailUrl ?: artist.thumbnails.pick(300)?.sized(544)
    // the radio link is only known after reading the artist page
    val radio by produceState<com.auvalys.engine.model.Link?>(null, id) {
        if (!isLocal && library.isEmpty()) value = runCatching { withContext(Dispatchers.IO) { graph.youtube.artist(id).radio } }.getOrNull()
    }

    MenuSheet(dismiss, header = { MenuHeader(cover = { CoverImage(picture, it, CircleShape, seed = id, round = true) }, title = name, subtitle = artist.subtitle) }) {
        val pinTile =
            QuickTile(if (pinned) LibIcons.Remove else LibIcons.Plus, stringResource(if (pinned) R.string.menus_unpin else R.string.menus_pin)) {
                graph.scope.launch { Pins.set(graph, Pins.pin(Pins.ARTIST, id, name, null, picture), !pinned) }
                dismiss()
            }
        val shareTile =
            if (id.startsWith("UC")) {
                QuickTile(LibIcons.Share, stringResource(R.string.menus_share)) {
                    dismiss()
                    ShareLinks.send(context, ShareLinks.artist(id), name)
                }
            } else {
                null
            }
        val tiles =
            if (library.isNotEmpty()) {
                listOfNotNull(
                    QuickTile(AuIcons.Play, stringResource(R.string.menus_play)) {
                        dismiss()
                        MenuActions.play(context, scope, { library.map { it.toTrack() } }, shuffle = false, title = name)
                    },
                    QuickTile(AuIcons.Shuffle, stringResource(R.string.menus_shuffle)) {
                        dismiss()
                        MenuActions.play(context, scope, { library.map { it.toTrack() } }, shuffle = true, title = name)
                    },
                    pinTile,
                    shareTile,
                ).take(3)
            } else {
                listOfNotNull(
                    radio?.let { link ->
                        QuickTile(AuIcons.Radio, stringResource(R.string.menus_start_radio)) {
                            dismiss()
                            MenuActions.playLink(context, scope, graph, link, name)
                        }
                    },
                    pinTile,
                    shareTile,
                )
            }
        QuickTiles(tiles)
        if (library.isNotEmpty() && shareTile != null) {
            MenuGroup {
                MenuRow(LibIcons.Share, stringResource(R.string.menus_share)) {
                    dismiss()
                    ShareLinks.send(context, ShareLinks.artist(id), name)
                }
            }
        }
        MenuGroup {
            MenuRow(if (subscribed) LibIcons.Check else LibIcons.Plus, stringResource(if (subscribed) R.string.menus_subscribed else R.string.menus_subscribe)) {
                graph.scope.launch { MenuActions.setSubscribed(graph, id, name, picture, artist.isChannel, !subscribed) }
            }
        }
    }
}

// ---------------------------------------------------------------- playlists

@Composable
private fun PlaylistMenu(playlist: Playlist, ctx: MenuContext, scope: ScreenScope, dismiss: () -> Unit, show: (MenuDialog) -> Unit) {
    val graph = scope.graph
    val id = playlist.playlistId
    val storedFlow = remember(id) { graph.db.playlists().observeByRemoteId(id) }
    // null until read, then Optional-like: a stored playlist or none
    val stored by produceState<Pair<Boolean, PlaylistEntity?>>(false to null, id) { storedFlow.collect { value = true to it } }
    if (!stored.first) return
    val p = stored.second
    val itemsFlow = remember(p?.id) { p?.let { graph.db.playlists().items(it.id) } ?: flowOf(emptyList()) }
    val items by itemsFlow.collectAsState(initial = null)
    if (p != null && items == null) return
    val songs = items.orEmpty().map { it.song }
    if (p == null || (!p.editable && songs.isEmpty() && p.remoteId != null)) {
        OnlinePlaylistMenu(playlist, p, ctx, scope, dismiss, show)
    } else {
        StoredPlaylistMenu(p, songs, scope, dismiss, show)
    }
}

@Composable
private fun StoredPlaylistMenu(p: PlaylistEntity, songs: List<SongEntity>, scope: ScreenScope, dismiss: () -> Unit, show: (MenuDialog) -> Unit) {
    val graph = scope.graph
    val context = LocalContext.current
    val covers by remember(p.id) { graph.db.playlists().covers(p.id) }.collectAsState(initial = emptyList())
    val states by rememberDownloadStates(graph)
    val ids = songs.map { it.id }
    val remoteIds = songs.filter { !LocalIds.isLocal(it.id) }.map { it.id }
    val dl = groupState(remoteIds, states)
    val pinType = if (p.id.startsWith("local:") || p.editable) Pins.LOCAL_PLAYLIST else Pins.PLAYLIST
    val pinTarget = if (pinType == Pins.LOCAL_PLAYLIST) p.id else (p.remoteId ?: p.id)
    val pinned by remember(pinTarget) { Pins.observe(graph, pinType, pinTarget) }.collectAsState(initial = false)
    val tracks = { songs.map { it.toTrack() } }
    val custom = PlaylistRepo.customCoverFile(p.thumbnailUrl)?.takeIf { it.exists() }

    MenuSheet(dismiss, header = {
        MenuHeader(
            cover = { m -> if (custom != null || p.thumbnailUrl != null) CoverImage(p.thumbnailUrl, m, RoundedCornerShape(10.dp), seed = p.id) else MosaicCover(covers, m, RoundedCornerShape(10.dp), p.id) },
            title = p.title,
            subtitle = androidx.compose.ui.res.pluralStringResource(R.plurals.library_n_songs, songs.size, songs.size),
        ) {
            if (!p.editable) {
                // a saved YouTube list: the heart removes it from the library (here and on YouTube)
                IconButton(onClick = {
                    graph.scope.launch { PlaylistRepo.delete(graph, p.id) }
                    dismiss()
                }) { Icon(LibIcons.HeartFilled, stringResource(R.string.menus_remove_library), tint = Au.colors.accent) }
            }
        }
    }) {
        QuickTiles(
            listOf(
                // the old menu: Acak and Bagikan (no Putar tile)
                QuickTile(AuIcons.Shuffle, stringResource(R.string.menus_shuffle), enabled = songs.isNotEmpty()) {
                    dismiss()
                    MenuActions.play(context, scope, { tracks() }, shuffle = true, title = p.title)
                },
                QuickTile(LibIcons.Share, stringResource(R.string.menus_share)) {
                    dismiss()
                    val remote = p.remoteId
                    // an own playlist: the share menu (Auvalys link, song list, YouTube link) opens from here (FEATURES 44)
                    if (com.auvalys.music.feature.playlists.PlaylistShare.offered(p)) {
                        com.auvalys.music.feature.playlists.PlaylistShare.openMenu(p.id)
                    } else {
                        ShareLinks.send(context, if (remote != null) ShareLinks.playlist(remote) else MenuActions.titlesText(p.title, songs), p.title)
                    }
                },
            ),
        )
        MenuGroup {
            p.remoteId?.let { remote ->
                MenuRow(AuIcons.Radio, stringResource(R.string.menus_start_radio), stringResource(R.string.menus_desc_radio)) {
                    dismiss()
                    MenuActions.play(context, scope, { graph.youtube.queue(null, "RDAMPL$remote").tracks }, shuffle = false, title = p.title)
                }
            }
            MenuRow(com.auvalys.music.ui.components.SpecIcons.PlaylistPlay, stringResource(R.string.menus_play_next), enabled = songs.isNotEmpty()) {
                dismiss()
                MenuActions.playNext(context, scope) { tracks() }
            }
            MenuRow(AuIcons.Queue, stringResource(R.string.menus_add_to_queue), enabled = songs.isNotEmpty()) {
                dismiss()
                MenuActions.addToQueue(context, scope) { tracks() }
            }
        }
        MenuGroup {
            if (p.editable) MenuRow(LibIcons.Edit, stringResource(R.string.menus_rename)) { show(MenuDialog.Rename(p)) }
            MenuRow(if (pinned) LibIcons.Remove else LibIcons.Plus, stringResource(if (pinned) R.string.menus_unpin else R.string.menus_pin)) {
                graph.scope.launch { Pins.set(graph, Pins.pin(pinType, pinTarget, p.title, null, p.thumbnailUrl ?: covers.firstOrNull()), !pinned) }
                dismiss()
            }
            if (remoteIds.isNotEmpty()) {
                ListDownloadRow(scope, p.title, remoteIds, dl, states, show)
            }
            if (songs.isNotEmpty()) MenuRow(LibIcons.Export, stringResource(R.string.menus_export)) { show(MenuDialog.Export(p.title, songs, online = false)) }
            MenuRow(LibIcons.Delete, stringResource(R.string.menus_delete_playlist), destructive = true) {
                show(
                    MenuDialog.Confirm(
                        context.getString(R.string.menus_delete_playlist),
                        context.getString(R.string.menus_delete_playlist_confirm, p.title),
                        context.getString(R.string.library_ok),
                        destructive = false,
                        compact = true,
                    ) { graph.scope.launch { PlaylistRepo.delete(graph, p.id) } },
                )
            }
        }
    }
}

/** Download row of a list: removing asks first, naming the list. */
@Composable
internal fun ListDownloadRow(scope: ScreenScope, name: String, ids: List<String>, state: DlState, states: Map<String, DlState>, show: (MenuDialog) -> Unit, withDescriptions: Boolean = false, onRemoved: () -> Unit = {}) {
    val graph = scope.graph
    val context = LocalContext.current
    DownloadMenuRow(
        state,
        description =
            if (!withDescriptions) {
                null
            } else {
                stringResource(
                    when (state) {
                        // state always comes from groupState(), which already folds FAILED into NONE; kept here only
                        // so this `when` stays exhaustive
                        DlState.NONE, DlState.FAILED -> R.string.menus_download_all_desc
                        DlState.WORKING -> R.string.menus_downloading_desc
                        DlState.DONE -> R.string.menus_remove_all_desc
                    },
                )
            },
        onDownload = { Downloads.enqueue(context, graph, ids) },
        onCancel = { Downloads.cancel(context, graph, ids.filter { states[it] == DlState.WORKING }) },
        onRemove = {
            show(
                MenuDialog.Confirm(
                    context.getString(R.string.menus_remove_download),
                    context.getString(R.string.menus_remove_downloads_confirm, name),
                    context.getString(R.string.menus_delete),
                    destructive = true,
                ) {
                    Downloads.remove(context, graph, ids)
                    onRemoved()
                },
            )
        },
    )
}

@Composable
private fun OnlinePlaylistMenu(playlist: Playlist, stored: PlaylistEntity?, ctx: MenuContext, scope: ScreenScope, dismiss: () -> Unit, show: (MenuDialog) -> Unit) {
    val graph = scope.graph
    val context = LocalContext.current
    val id = playlist.playlistId
    val title = stored?.title ?: playlist.title
    val cover = playlist.thumbnails.pick(300)?.sized(544) ?: stored?.thumbnailUrl
    val pinned by remember(id) { Pins.observe(graph, Pins.PLAYLIST, id) }.collectAsState(initial = false)
    val states by rememberDownloadStates(graph)
    // the list's songs, read once when an action needs them
    var cached by remember { mutableStateOf<List<Track>?>(null) }
    suspend fun tracks(): List<Track> = cached ?: MenuActions.fetchPlaylistTracks(graph, id).also { cached = it }
    suspend fun storedSongs(): List<SongEntity> = SongRepo.store(graph, tracks())
    val isPodcast = id.startsWith("MPSP")
    val owned = stored?.editable == true
    val showHeart = id != "LM" && !owned

    MenuSheet(dismiss, header = {
        MenuHeader(
            cover = { CoverImage(cover, it, RoundedCornerShape(10.dp), seed = id) },
            title = title,
            subtitle = playlist.author?.name ?: playlist.subtitle,
        ) {
            if (showHeart) {
                val saved = stored != null
                IconButton(onClick = {
                    graph.scope.launch {
                        if (saved) {
                            PlaylistRepo.delete(graph, stored!!.id)
                        } else if (isPodcast) {
                            val now = System.currentTimeMillis()
                            graph.db.podcasts().upsert(PodcastEntity(id = id, title = title, author = playlist.author?.name, thumbnailUrl = cover, channelId = playlist.author?.id, savedAt = now, updatedAt = now))
                            runCatching { LibraryAccounts.active?.setPodcastSaved(id, true) }.onFailure { Msg.show(context, R.string.menus_msg_account_failed) }
                        } else {
                            runCatching { MenuActions.saveOnlinePlaylist(graph, id, title, playlist.author?.name, cover, cached) }
                                .onFailure { Msg.show(context, R.string.menus_msg_account_failed) }
                        }
                    }
                }) { Icon(if (saved) LibIcons.HeartFilled else LibIcons.Heart, null, tint = if (saved) Au.colors.accent else Au.colors.text) }
            }
        }
    }) {
        QuickTiles(
            listOf(
                QuickTile(AuIcons.Play, stringResource(R.string.menus_play)) {
                    dismiss()
                    MenuActions.play(context, scope, { tracks() }, shuffle = false, title = title)
                },
                QuickTile(AuIcons.Shuffle, stringResource(R.string.menus_shuffle)) {
                    dismiss()
                    MenuActions.play(context, scope, { tracks() }, shuffle = true, title = title)
                },
                QuickTile(AuIcons.Radio, stringResource(R.string.menus_start_radio)) {
                    dismiss()
                    MenuActions.play(context, scope, { graph.youtube.queue(null, "RDAMPL$id").tracks }, shuffle = false, title = title)
                },
            ),
        )
        MenuGroup {
            cached?.let { list ->
                MenuActions.posterRoute(list.map { it.videoId })?.let { route ->
                    MenuRow(LibIcons.Image, stringResource(R.string.menus_make_poster), stringResource(R.string.menus_desc_poster)) {
                        dismiss()
                        graph.scope.launch { SongRepo.store(graph, list) }
                        scope.open(route)
                    }
                }
            }
            MenuRow(com.auvalys.music.ui.components.SpecIcons.PlaylistPlay, stringResource(R.string.menus_play_next)) {
                dismiss()
                MenuActions.playNext(context, scope) { tracks() }
            }
            MenuRow(AuIcons.Queue, stringResource(R.string.menus_add_to_queue)) {
                dismiss()
                MenuActions.addToQueue(context, scope) { tracks() }
            }
            MenuRow(LibIcons.PlaylistAdd, stringResource(R.string.menus_add_to_playlist)) { show(MenuDialog.AddTo({ storedSongs() }, online = true)) }
            MenuRow(if (pinned) LibIcons.Remove else LibIcons.Plus, stringResource(if (pinned) R.string.menus_unpin else R.string.menus_pin)) {
                graph.scope.launch { Pins.set(graph, Pins.pin(Pins.PLAYLIST, id, title, playlist.author?.name, cover), !pinned) }
                dismiss()
            }
        }
        MenuGroup {
            val known = cached?.map { it.videoId }
            val dl = if (known == null) DlState.NONE else groupState(known, states)
            ListDownloadRow(
                scope,
                title,
                known.orEmpty(),
                dl,
                states,
                show,
            )
            if (known == null) {
                // the download row needs the song list; reading it starts the download once it is there
                LaunchedEffect(Unit) { runCatching { withContext(Dispatchers.IO) { tracks() } } }
            }
            MenuRow(LibIcons.Export, stringResource(R.string.menus_export)) {
                graph.scope.launch {
                    val songs = runCatching { storedSongs() }.getOrElse { emptyList() }
                    if (songs.isEmpty()) Msg.show(context, R.string.menus_msg_no_songs) else show(MenuDialog.Export(title, songs, online = true))
                }
            }
            MenuRow(LibIcons.Share, stringResource(R.string.menus_share)) {
                dismiss()
                ShareLinks.send(context, ShareLinks.playlist(id.removePrefix("MPSP")), title)
            }
            ctx.onSelectAll?.let { select ->
                MenuRow(LibIcons.SelectAll, stringResource(R.string.menus_select_all)) {
                    dismiss()
                    select()
                }
            }
        }
    }
}

/** Liking songs that came from YouTube stores them first. */
internal suspend fun likeTracks(scope: ScreenScope, tracks: List<Track>, liked: Boolean) {
    val graph = scope.graph
    val songs = SongRepo.store(graph, tracks)
    val target = if (liked) songs.filter { it.likedAt == null } else songs.filter { it.likedAt != null }
    SongRepo.setLiked(graph, target, liked)
}

/** Is [p] one of the built-in lists that never shows as a normal playlist? */
internal fun isBuiltIn(p: PlaylistEntity) = AutoPlaylists.isAuto(p.id)
