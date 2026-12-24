package com.auvalys.music.feature.playlists

import com.auvalys.music.ui.components.HeroMosaic
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.library.BarIcon
import com.auvalys.music.feature.library.CoverImage
import com.auvalys.music.feature.library.EntrySort
import com.auvalys.music.feature.library.LibIcons
import com.auvalys.music.feature.library.LibraryAccounts
import com.auvalys.music.feature.library.LibraryPrefs
import com.auvalys.music.feature.library.MosaicCover
import com.auvalys.music.feature.library.Msg
import com.auvalys.music.feature.library.PlayerOps
import com.auvalys.music.feature.library.SortControl
import com.auvalys.music.feature.library.Text as LibText
import com.auvalys.music.feature.library.toTrack
import com.auvalys.music.feature.library.totalLength
import com.auvalys.music.feature.menus.LocalPlaylistPageMenu
import com.auvalys.music.feature.menus.MenuContext
import com.auvalys.music.feature.menus.SelectionKind
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun sortLabel(s: EntrySort): String =
    stringResource(
        when (s) {
            EntrySort.CUSTOM -> R.string.library_sort_custom
            EntrySort.ADDED -> R.string.library_sort_added
            EntrySort.NAME -> R.string.library_sort_name
            EntrySort.ARTIST -> R.string.library_sort_artist
            EntrySort.PLAY_TIME -> R.string.library_sort_play_time
        },
    )

/** A playlist stored in the app (9.1, 9.2). */
@Composable
fun LocalPlaylistScreen(scope: ScreenScope) {
    val graph = scope.graph
    val context = LocalContext.current
    val id = scope.args["id"] ?: return
    val prefs = graph.prefs
    val playlistFlow = remember(id) { graph.db.playlists().observe(id) }
    val loaded by produceState<Pair<Boolean, PlaylistEntity?>>(false to null, id) { playlistFlow.collect { value = true to it } }
    val items by remember(id) { graph.db.playlists().items(id) }.collectAsState(initial = null)
    val covers by remember(id) { graph.db.playlists().covers(id) }.collectAsState(initial = emptyList())
    val sort by prefs.state(LibraryPrefs.EntrySortBy)
    val desc by prefs.state(LibraryPrefs.EntryDesc)
    val locked by prefs.state(LibraryPrefs.EditLocked)
    val swipe by prefs.state(LibraryPrefs.SwipeToRemove)
    val hideVideo by prefs.state(LibraryPrefs.HideVideoSongs)
    var menu by remember { mutableStateOf(false) }
    var coverFlow by remember { mutableStateOf(false) }

    LaunchedEffect(id) { runCatching { PlaylistRepo.renumber(graph, id) } }
    if (!loaded.first) return
    val p = loaded.second
    if (p == null) {
        // deleted (here or by a sync)
        LaunchedEffect(Unit) { scope.back() }
        return
    }
    // a custom cover whose file vanished goes back to the mosaic
    LaunchedEffect(p.thumbnailUrl) {
        val f = PlaylistRepo.customCoverFile(p.thumbnailUrl)
        if (f != null && withContext(Dispatchers.IO) { !f.exists() }) graph.db.playlists().setThumbnail(id, null, System.currentTimeMillis())
    }
    // shared with an Auvalys link: "Dibagikan" in the meta line (FEATURES 44)
    val shared = rememberShared(id).takeIf { p.editable }
    val linked = p.remoteId
    val remotePage by produceState<com.auvalys.engine.model.PlaylistPage?>(null, linked) {
        if (linked != null) value = runCatching { withContext(Dispatchers.IO) { graph.youtube.playlist(linked) } }.getOrNull()
    }
    val rows by produceState<List<ListRow>?>(null, items, sort, desc, hideVideo) {
        val list = items ?: return@produceState
        value =
            withContext(Dispatchers.Default) {
                val base = list.filter { !(hideVideo && it.song.isVideo) }
                val sorted =
                    when (sort) {
                        EntrySort.CUSTOM -> base.sortedBy { it.position }
                        else -> {
                            val cmp: Comparator<com.auvalys.music.core.db.PlaylistItem> =
                                when (sort) {
                                    EntrySort.ADDED -> compareBy { it.entryAddedAt }
                                    EntrySort.NAME -> Comparator { a, b -> LibText.byName.compare(a.song.title, b.song.title) }
                                    EntrySort.ARTIST ->
                                        Comparator<com.auvalys.music.core.db.PlaylistItem> { a, b -> LibText.byName.compare(a.song.artistNames, b.song.artistNames) }
                                            .then { a, b -> LibText.byName.compare(a.song.albumTitle.orEmpty(), b.song.albumTitle.orEmpty()) }
                                    else -> compareBy { it.song.totalPlayMs }
                                }
                            base.sortedWith(if (desc) cmp.reversed() else cmp)
                        }
                    }
                sorted.map { ListRow("${it.position}:${it.song.id}", it.song, it.position) }
            }
    }
    val songs = rows.orEmpty().map { it.song }
    val unlocked = p.editable && !locked
    val custom = PlaylistRepo.customCoverFile(p.thumbnailUrl) != null

    SongListPage(
        scope = scope,
        title = p.title,
        rows = rows,
        queueTitle = p.title,
        emptyText = stringResource(R.string.playlists_empty_local),
        selectionKind = SelectionKind.STORED,
        playlistId = id,
        menuContext = { r -> MenuContext(playlistId = id, playlistPosition = r.position) },
        lyingDots = true,
        countAsSongs = false,
        barActions = {
            // the sort capsule stretches to the lock button (or the edge); no arrow for "Urutan kustom" (spec 8.6)
            SortControl(sort, EntrySort.entries, { sortLabel(it) }, desc, sort != EntrySort.CUSTOM, { prefs.put(LibraryPrefs.EntrySortBy, it) }, { prefs.put(LibraryPrefs.EntryDesc, !desc) }, fill = true, modifier = Modifier.weight(1f))
            if (p.editable) {
                androidx.compose.material3.IconButton(onClick = { prefs.put(LibraryPrefs.EditLocked, !locked) }, modifier = Modifier.padding(horizontal = 6.dp)) {
                    Icon(if (locked) LibIcons.Lock else LibIcons.Unlock, stringResource(if (locked) R.string.playlists_unlock else R.string.playlists_lock), tint = Au.colors.text, modifier = Modifier.size(24.dp))
                }
            }
        },
        header = {
            val ids = remember(songs) { songs.mapTo(HashSet()) { it.id } }
            val fromHere = PlayerOps.playingFrom(scope.player, ids)
            val ui = androidx.compose.runtime.rememberCoroutineScope()
            val totalSec = remember(songs) { songs.sumOf { (it.durationSec ?: 0).toLong() } }
            val count = if (songs.isEmpty() && (p.remoteSongCount ?: 0) > 0) p.remoteSongCount!! else songs.size
            val rp = remotePage
            ListHeaderBlock(
                cover =
                    when {
                        p.thumbnailUrl != null -> ({ m -> CoverImage(p.thumbnailUrl, m, RoundedCornerShape(0.dp), seed = id) })
                        covers.size >= 2 -> ({ m -> Box(m) { HeroMosaic(covers) } })
                        covers.size == 1 -> ({ m -> CoverImage(covers[0], m, RoundedCornerShape(0.dp), seed = id) })
                        else -> null
                    },
                title = p.title,
                line =
                    pluralStringResource(R.plurals.library_n_songs, count, count) + (if (totalSec > 0) " • " + totalLength(totalSec) else "") +
                        if (shared != null) " • " + stringResource(R.string.share_pl_shared_badge) else "",
                playing = fromHere && scope.player.isPlaying,
                enabled = songs.isNotEmpty(),
                onPlay = { if (fromHere) scope.player.toggle() else PlayerOps.play(context, ui, scope.player, songs.map { it.toTrack() }, 0, false, p.title) },
                onShuffle = { PlayerOps.play(context, ui, scope.player, songs.map { it.toTrack() }, 0, true, p.title) },
                onMore = { menu = true },
                author = rp?.playlist?.author?.let { a -> { AuthorLine(a.name, null, a.id?.let { aid -> { scope.open(Route.Artist(aid)) } }) } },
                description = rp?.description,
                coverOverlay = { if (p.editable && (p.thumbnailUrl != null || covers.isNotEmpty())) EditCoverButton { coverFlow = true } },
            )
        },
        onMove =
            if (unlocked && sort == EntrySort.CUSTOM) {
                { from, to ->
                    val list = rows.orEmpty()
                    val a = list.getOrNull(from)?.position
                    val b = list.getOrNull(to)?.position
                    if (a != null && b != null) graph.scope.launch { PlaylistRepo.move(graph, id, a, b) }
                }
            } else {
                null
            },
        onSwipeRemove = if (unlocked && swipe) ({ r -> graph.scope.launch { PlaylistRepo.removeEntries(graph, id, listOf(r.position)) } }) else null,
    )
    if (menu) LocalPlaylistPageMenu(scope, p, songs, onDismiss = { menu = false }, onDeleted = { scope.back() })
    if (coverFlow) CoverFlow(scope, p, custom) { coverFlow = false }
}

/** Author row and folded description of a playlist linked to YouTube. */
@Composable
private fun LinkedExtras(scope: ScreenScope, page: com.auvalys.engine.model.PlaylistPage) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        page.playlist.author?.let { a ->
            Row(
                Modifier.clip(RoundedCornerShape(16.dp)).clickable(enabled = a.id != null) { a.id?.let { scope.open(Route.Artist(it)) } }.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(null, Modifier.size(22.dp), CircleShape, seed = a.name, round = true)
                Spacer(Modifier.width(8.dp))
                Text(a.name, style = Au.type.item, color = Au.colors.text)
            }
        }
        page.description?.takeIf { it.isNotBlank() }?.let { d ->
            Text(
                d,
                style = Au.type.small,
                color = Au.colors.muted,
                maxLines = if (open) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { open = !open }.padding(top = 4.dp),
            )
        }
    }
}

/**
 * Custom cover (9.2): choose from the gallery, crop to a square, JPEG 90 in app storage (a new name each time, the
 * old copy deleted); linked playlists also upload it to YouTube when the account offers that.
 */
@Composable
private fun CoverFlow(scope: ScreenScope, p: PlaylistEntity, custom: Boolean, onDone: () -> Unit) {
    val graph = scope.graph
    val context = LocalContext.current
    var picked by remember { mutableStateOf<Uri?>(null) }
    var asked by remember { mutableStateOf(false) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri == null) onDone() else picked = uri
        }
    val uri = picked
    if (uri != null) {
        CropDialog(scope, uri, onCancel = onDone) { jpeg ->
            graph.scope.launch {
                val ok = saveCover(scope, p, jpeg)
                if (!ok) Msg.show(context, R.string.playlists_cover_failed)
            }
            onDone()
        }
        return
    }
    if (asked) return
    if (custom) {
        LibDialog(title = stringResource(R.string.playlists_cover_title), onDismiss = onDone, dismissText = stringResource(R.string.library_cancel)) {
            Column {
                TextButton(onClick = {
                    asked = true
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text(stringResource(R.string.playlists_cover_choose), color = Au.colors.accent, fontWeight = FontWeight.SemiBold) }
                TextButton(onClick = {
                    graph.scope.launch { removeCover(scope, p) }
                    onDone()
                }) { Text(stringResource(R.string.playlists_cover_remove), color = Au.colors.text) }
            }
        }
    } else {
        LibDialog(
            title = stringResource(R.string.playlists_cover_title),
            onDismiss = onDone,
            confirmText = stringResource(R.string.playlists_cover_choose),
            onConfirm = {
                asked = true
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            dismissText = stringResource(R.string.library_cancel),
        ) {
            Text(
                stringResource(if (p.remoteId != null) R.string.playlists_cover_explain_linked else R.string.playlists_cover_explain),
                style = Au.type.body,
                color = Au.colors.muted,
            )
        }
    }
}

private suspend fun saveCover(scope: ScreenScope, p: PlaylistEntity, jpeg: ByteArray): Boolean =
    withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(scope.graph.app.filesDir, "playlist_covers").apply { mkdirs() }
            val file = File(dir, "${p.id.substringAfter(':').take(40)}_${UUID.randomUUID().toString().take(8)}.jpg")
            file.writeBytes(jpeg)
            val old = PlaylistRepo.customCoverFile(p.thumbnailUrl)
            scope.graph.db.playlists().setThumbnail(p.id, "file://" + file.absolutePath, System.currentTimeMillis())
            if (old != null && old.absolutePath != file.absolutePath) old.delete()
            val remote = p.remoteId
            if (remote != null) {
                val extras = LibraryAccounts.active
                if (extras == null) {
                    Msg.show(scope.graph.app, R.string.playlists_cover_local_only)
                } else {
                    runCatching { extras.setPlaylistCover(remote, jpeg) }
                        .onFailure { Msg.show(scope.graph.app, scope.graph.app.getString(R.string.playlists_cover_upload_failed, it.message ?: "")) }
                }
            }
            true
        }.onFailure { Log.w("AuvalysPlaylists", "saving cover failed", it) }.getOrDefault(false)
    }

private suspend fun removeCover(scope: ScreenScope, p: PlaylistEntity) {
    withContext(Dispatchers.IO) {
        PlaylistRepo.customCoverFile(p.thumbnailUrl)?.delete()
        scope.graph.db.playlists().setThumbnail(p.id, null, System.currentTimeMillis())
        p.remoteId?.let { remote -> runCatching { LibraryAccounts.active?.removePlaylistCover(remote) } }
    }
}

/** Square crop: drag and pinch the picture inside a 1:1 frame. Gives a 1024 px JPEG (quality 90). */
@Composable
private fun CropDialog(scope: ScreenScope, uri: Uri, onCancel: () -> Unit, onSave: (ByteArray) -> Unit) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, uri) { value = withContext(Dispatchers.IO) { decodeSampled(context, uri, 2048) } }
    val bmp = bitmap
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var side by remember { mutableFloatStateOf(1f) }
    LibDialog(
        title = stringResource(R.string.playlists_cover_crop),
        onDismiss = onCancel,
        confirmText = stringResource(R.string.library_ok),
        confirmEnabled = bmp != null,
        onConfirm = {
            val b = bmp ?: return@LibDialog
            scope.graph.scope.launch {
                val bytes = withContext(Dispatchers.Default) { crop(b, side, zoom, pan) }
                if (bytes != null) onSave(bytes) else onCancel()
            }
        },
        dismissText = stringResource(R.string.library_cancel),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(Color.Black).onSizeChanged { side = it.width.toFloat().coerceAtLeast(1f) }) {
            if (bmp == null) return@Box
            val image: ImageBitmap = remember(bmp) { bmp.asImageBitmap() }
            Canvas(
                Modifier.matchParentSize().pointerInput(bmp) {
                    detectTransformGestures { _, p, z, _ ->
                        zoom = (zoom * z).coerceIn(1f, 6f)
                        pan = clampPan(pan + p, bmp.width, bmp.height, side, zoom)
                    }
                },
            ) {
                val k = baseScale(bmp.width, bmp.height, side) * zoom
                val w = bmp.width * k
                val h = bmp.height * k
                val left = (side - w) / 2f + pan.x
                val top = (side - h) / 2f + pan.y
                drawImage(image, srcOffset = IntOffset.Zero, srcSize = IntSize(bmp.width, bmp.height), dstOffset = IntOffset(left.roundToInt(), top.roundToInt()), dstSize = IntSize(w.roundToInt(), h.roundToInt()))
            }
        }
    }
}

private fun baseScale(w: Int, h: Int, side: Float) = max(side / w, side / h)

private fun clampPan(p: Offset, w: Int, h: Int, side: Float, zoom: Float): Offset {
    val k = baseScale(w, h, side) * zoom
    val mx = ((w * k - side) / 2f).coerceAtLeast(0f)
    val my = ((h * k - side) / 2f).coerceAtLeast(0f)
    return Offset(p.x.coerceIn(-mx, mx), p.y.coerceIn(-my, my))
}

private fun crop(b: Bitmap, side: Float, zoom: Float, pan: Offset): ByteArray? =
    runCatching {
        val k = baseScale(b.width, b.height, side) * zoom
        val left = ((side - b.width * k) / 2f + pan.x)
        val top = ((side - b.height * k) / 2f + pan.y)
        val size = (side / k).roundToInt().coerceIn(1, min(b.width, b.height))
        val x = (-left / k).roundToInt().coerceIn(0, b.width - size)
        val y = (-top / k).roundToInt().coerceIn(0, b.height - size)
        val square = Bitmap.createBitmap(b, x, y, size, size)
        val out = if (size > 1024) Bitmap.createScaledBitmap(square, 1024, 1024, true) else square
        ByteArrayOutputStream().use { s ->
            out.compress(Bitmap.CompressFormat.JPEG, 90, s)
            s.toByteArray()
        }
    }.getOrNull()

private fun decodeSampled(context: android.content.Context, uri: Uri, maxSide: Int): Bitmap? =
    runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }.getOrNull()
