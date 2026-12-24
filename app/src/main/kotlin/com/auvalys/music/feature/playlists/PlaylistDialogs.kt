package com.auvalys.music.feature.playlists

import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.feature.library.AutoPlaylists
import com.auvalys.music.feature.library.CoverImage
import com.auvalys.music.feature.library.FilterChip
import com.auvalys.music.feature.library.LibIcons
import com.auvalys.music.feature.library.LibraryAccounts
import com.auvalys.music.feature.library.LibraryPrefs
import com.auvalys.music.feature.library.Msg
import com.auvalys.music.feature.library.PlaylistSort
import com.auvalys.music.feature.library.SongRepo
import com.auvalys.music.feature.library.Text as LibText
import com.auvalys.music.feature.library.isLocal
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Standard dialog look of these screens. */
@Composable
fun LibDialog(
    title: String?,
    onDismiss: () -> Unit,
    confirmText: String? = null,
    confirmEnabled: Boolean = true,
    onConfirm: (() -> Unit)? = null,
    dismissText: String? = null,
    dismissable: Boolean = true,
    destructive: Boolean = false,
    padded: Boolean = true,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    /** The old question dialog: no title, the question centred, both actions side by side in the middle. */
    compact: Boolean = false,
    content: @Composable () -> Unit,
) {
    // the app's dialog pane (spec 20.1): Kaca iOS-style alert / Datar left-aligned; the caller closes it
    val buttons =
        listOfNotNull(
            dismissText?.let { com.auvalys.music.ui.theme.DialogButton(it, keepOpen = true, cancel = true, onClick = onDismiss) },
            if (confirmText != null && onConfirm != null) com.auvalys.music.ui.theme.DialogButton(confirmText, main = true, destructive = destructive, enabled = confirmEnabled, keepOpen = true, onClick = onConfirm) else null,
        )
    // the iOS alert (16 dp sides like its texts); the caller closes it
    com.auvalys.music.ui.theme.AuDialog(title = title, buttons = buttons, onDismiss = { if (dismissable) onDismiss() }, icon = icon, compact = compact, dismissible = dismissable) {
        Box(if (padded && !compact) Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp) else Modifier.fillMaxWidth()) { content() }
    }
}

/** Red used for destructive actions. */
val com.auvalys.music.ui.theme.Palette.danger: androidx.compose.ui.graphics.Color get() = androidx.compose.ui.graphics.Color(0xFFFF8A80)

/**
 * A yes / no question: an iOS alert, "Batal" on the left and [confirmText] on the right (red when [destructive]).
 * [compact] (the old playlist delete question, only the question): the question is the alert's title.
 */
@Composable
fun ConfirmDialog(title: String, text: String?, confirmText: String, destructive: Boolean = false, onDismiss: () -> Unit, onConfirm: () -> Unit, compact: Boolean = false) {
    val buttons =
        listOf(
            com.auvalys.music.ui.theme.DialogButton(stringResource(R.string.library_cancel), cancel = true, keepOpen = true, onClick = onDismiss),
            com.auvalys.music.ui.theme.DialogButton(confirmText, main = true, destructive = destructive, keepOpen = true) {
                onDismiss()
                onConfirm()
            },
        )
    if (compact) {
        com.auvalys.music.ui.theme.AuDialog(title = text ?: title, buttons = buttons, onDismiss = onDismiss)
    } else {
        com.auvalys.music.ui.theme.AuDialog(title = title, message = text, buttons = buttons, onDismiss = onDismiss)
    }
}

/** Non-dismissable progress (imports): current title, a wavy bar and a percentage. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ProgressDialog(title: String, current: String?, progress: Float?, onCancel: (() -> Unit)? = null, lines: List<String> = emptyList()) {
    LibDialog(
        title = title,
        onDismiss = { onCancel?.invoke() },
        confirmText = if (onCancel != null) stringResource(R.string.library_cancel) else null,
        onConfirm = onCancel,
        dismissable = false,
    ) {
        Column {
            if (current != null) Text(current, style = Au.type.body, color = Au.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(14.dp))
            if (progress != null) {
                LinearWavyProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, color = Au.colors.accent, trackColor = Au.colors.surfaceHigh, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text("${(progress.coerceIn(0f, 1f) * 100).toInt()} %", style = Au.type.small, color = Au.colors.muted)
            } else {
                LinearWavyProgressIndicator(color = Au.colors.accent, trackColor = Au.colors.surfaceHigh, modifier = Modifier.fillMaxWidth())
            }
            lines.forEach { Text(it, style = Au.type.small, color = Au.colors.faint, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** The name field of the playlist dialogs (spec 20.1): the grey field with the hint inside, focused after 300 ms. */
@Composable
private fun NameField(value: String, onValue: (String) -> Unit, label: String, onDone: () -> Unit) {
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(300)
        runCatching { focus.requestFocus() }
    }
    com.auvalys.music.ui.settings.AuTextField(
        value = value,
        onValueChange = onValue,
        hint = label,
        keyboard = KeyboardOptions(imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
    @Suppress("UNUSED_EXPRESSION") onDone
}

/**
 * "Buat playlist" (spec 20.5): the name field (hint "Nama playlist"); where syncing is allowed, 12 dp under it, the row
 * "Sinkronkan playlist" with its note always visible (a grey cell in Kaca) and the app's switch. Calls [onCreated] with
 * the new id once it exists.
 */
@Composable
fun CreatePlaylistDialog(graph: AppGraph, initialName: String = "", showSync: Boolean = true, onDismiss: () -> Unit, onCreated: (String) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initialName) }
    var sync by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val create = {
        if (name.isNotBlank() && !busy) {
            busy = true
            scope.launch {
                val made = withContext(Dispatchers.IO) { PlaylistRepo.create(graph, name, sync = sync) }
                if (made.syncFailed) Msg.show(context, R.string.playlists_sync_failed_local, long = true)
                onDismiss()
                onCreated(made.id)
            }
        }
    }
    LibDialog(
        title = stringResource(R.string.playlists_new),
        icon = com.auvalys.music.ui.icons.AuIcons.Add,
        onDismiss = onDismiss,
        confirmText = stringResource(R.string.library_ok),
        confirmEnabled = name.isNotBlank() && !busy,
        onConfirm = { create() },
        dismissText = stringResource(R.string.library_cancel),
    ) {
        Column {
            NameField(name, { name = it }, stringResource(R.string.playlists_name)) { create() }
            if (showSync) {
                Spacer(Modifier.height(12.dp))
                val glass = Au.look.glass
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(if (glass) Modifier.clip(RoundedCornerShape(10.dp)).background(Au.colors.text.copy(alpha = 0.08f)).padding(horizontal = 12.dp, vertical = 8.dp) else Modifier),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.playlists_sync_switch), style = com.auvalys.music.ui.components.Ts.rowTitle, color = Au.colors.text)
                        Text(stringResource(R.string.playlists_sync_warning), style = com.auvalys.music.ui.components.Ts.caption, color = Au.colors.muted)
                    }
                    Spacer(Modifier.width(12.dp))
                    com.auvalys.music.ui.components.AuSwitch(sync, { on ->
                        when {
                            !LibraryAccounts.signedIn -> Msg.show(context, R.string.playlists_not_signed_in)
                            else -> sync = on
                        }
                    })
                }
            }
        }
    }
}

@Composable
fun RenamePlaylistDialog(graph: AppGraph, playlist: PlaylistEntity, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(playlist.title) }
    val save = {
        if (name.isNotBlank()) {
            graph.scope.launch { PlaylistRepo.rename(graph, playlist.id, name) }
            onDismiss()
        }
    }
    LibDialog(
        title = stringResource(R.string.playlists_rename),
        onDismiss = onDismiss,
        confirmText = stringResource(R.string.library_ok),
        confirmEnabled = name.isNotBlank(),
        onConfirm = { save() },
        dismissText = stringResource(R.string.library_cancel),
        icon = com.auvalys.music.ui.icons.AuIcons.Edit,
    ) { NameField(name, { name = it }, stringResource(R.string.playlists_name)) { save() } }
}

/** Where songs go: a playlist, or the Liked songs (import variant). */
sealed interface PlaylistTarget {
    data class Existing(val id: String) : PlaylistTarget

    data object Liked : PlaylistTarget
}

/**
 * "Tambah ke playlist" (spec 20.2): a list dialog without a title: the full-width ink "Buat playlist" button (8 dp
 * corners), the sort chips (8 dp corners, ink when chosen) with the 36 dp direction toggle, then every playlist as the
 * standard 64 dp row clipped to 16 dp (lists that already hold the song get a surface1 background). The online / import
 * variant ([includeLiked]) ends with "Lagu yang disukai" and the note.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ChooseTargetDialog(
    graph: AppGraph,
    @Suppress("UNUSED_PARAMETER") title: String = "",
    includeLiked: Boolean = false,
    note: String? = null,
    tintSongIds: List<String> = emptyList(),
    onPick: (PlaylistTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    val prefs = graph.prefs
    val sort by prefs.state(LibraryPrefs.AddDialogSort)
    val desc by prefs.state(LibraryPrefs.AddDialogDesc)
    val all by remember { graph.db.playlists().all() }.collectAsState(initial = null)
    val stats by remember { graph.db.playlists().stats() }.collectAsState(initial = emptyList())
    var containing by remember { mutableStateOf(emptySet<String>()) }
    var creating by remember { mutableStateOf(false) }
    LaunchedEffect(tintSongIds) {
        if (tintSongIds.isNotEmpty()) {
            containing = withContext(Dispatchers.IO) { com.auvalys.music.feature.library.chunked(tintSongIds.distinct()) { graph.db.playlists().containingAny(it) }.toSet() }
        }
    }
    val counts = remember(stats) { stats.associate { it.playlistId to it.count } }
    val lists =
        remember(all, counts, sort, desc) {
            val base = (all ?: emptyList()).filter { !AutoPlaylists.isAuto(it.id) }.distinctBy { it.remoteId ?: it.id }
            val cmp: Comparator<PlaylistEntity> =
                when (sort) {
                    PlaylistSort.ADDED -> compareBy { it.createdAt }
                    PlaylistSort.NAME -> Comparator { a, b -> LibText.byName.compare(a.title, b.title) }
                    PlaylistSort.COUNT -> compareBy { counts[it.id] ?: it.remoteSongCount ?: 0 }
                    PlaylistSort.UPDATED -> compareBy { it.updatedAt }
                }
            base.sortedWith(if (desc) cmp.reversed() else cmp)
        }
    val c = Au.colors
    // the iOS sheet (a long list of playlists reads better there than in an alert)
    com.auvalys.music.ui.theme.AuMenuSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 40.dp).clip(RoundedCornerShape(8.dp)).background(c.text).clickable { creating = true }.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(LibIcons.Plus, null, tint = c.background, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.playlists_create), style = com.auvalys.music.ui.components.Ts.rowTitleSmall, color = c.background)
            }
            if (!lists.isEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.layout.FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        PlaylistSort.entries.forEach { s ->
                            val on = s == sort
                            // as on the old dialog (measured): a 32 dp chip inside its 48 dp touch box, the label in the
                            // button size (15 sp), so the chips wrap and stack 54 dp apart like the old Material chips
                            Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                                Box(
                                    Modifier.height(32.dp).clip(RoundedCornerShape(8.dp)).background(if (on) c.text else c.surfaceHigh).clickable { prefs.put(LibraryPrefs.AddDialogSort, s) }.padding(horizontal = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(sortLabel(s), style = com.auvalys.music.ui.components.Ts.button.copy(fontWeight = if (on) FontWeight.Bold else FontWeight.Normal), color = if (on) c.background else c.muted, maxLines = 1)
                                }
                            }
                        }
                    }
                    val toggleBg by androidx.compose.animation.animateColorAsState(if (desc) c.surfaceHigher else c.surfaceHigh, androidx.compose.animation.core.spring(stiffness = 400f), label = "sortToggle")
                    Box(
                        Modifier.padding(start = 6.dp).size(36.dp).clip(RoundedCornerShape(8.dp)).background(toggleBg).clickable { prefs.put(LibraryPrefs.AddDialogDesc, !desc) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(if (desc) com.auvalys.music.ui.components.SpecIcons.ArrowDown else com.auvalys.music.ui.components.SpecIcons.ArrowUp, null, tint = if (desc) c.text else c.muted, modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (all == null) {
                Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { com.auvalys.music.ui.components.BrandLoader() }
            } else {
                Column(Modifier.fillMaxWidth()) {
                    lists.forEach { p ->
                        val n = counts[p.id] ?: p.remoteSongCount ?: 0
                        TargetRow(p, androidx.compose.ui.res.pluralStringResource(R.plurals.library_n_songs, n, n), p.id in containing, graph) { onPick(PlaylistTarget.Existing(p.id)) }
                    }
                    if (includeLiked) {
                        LikedTargetRow { onPick(PlaylistTarget.Liked) }
                        if (note != null) Text(note, fontSize = 12.sp, color = c.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                    }
                }
            }
        }
    }
    if (creating) {
        CreatePlaylistDialog(graph, showSync = !includeLiked, onDismiss = { creating = false }) { id -> onPick(PlaylistTarget.Existing(id)) }
    }
}

@Composable
private fun TargetRow(p: PlaylistEntity, subtitle: String?, contains: Boolean, graph: AppGraph, onClick: () -> Unit) {
    val bg by androidx.compose.animation.animateColorAsState(if (contains) Au.colors.surface else androidx.compose.ui.graphics.Color.Transparent, label = "contains")
    val covers by remember(p.id) { graph.db.playlists().covers(p.id) }.collectAsState(initial = emptyList())
    Box(Modifier.padding(horizontal = 8.dp, vertical = 2.dp).clip(RoundedCornerShape(16.dp)).background(bg)) {
        com.auvalys.music.ui.components.SpecRow(
            title = p.title,
            subtitle = subtitle,
            leading = {
                if (p.thumbnailUrl != null) com.auvalys.music.ui.components.SpecCover(p.thumbnailUrl, Modifier.matchParentSize(), radius = 8.dp)
                else com.auvalys.music.ui.components.PlaylistCollage(covers, Modifier.matchParentSize(), radius = 8.dp)
            },
            onClick = onClick,
        )
    }
}

/** "Lagu yang disukai" of the online variant (spec 20.3): a 64 dp row with a 40 dp heart glyph in ink, no subtitle. */
@Composable
private fun LikedTargetRow(onClick: () -> Unit) {
    Box(Modifier.padding(horizontal = 8.dp, vertical = 2.dp).clip(RoundedCornerShape(16.dp))) {
        com.auvalys.music.ui.components.SpecRow(
            title = stringResource(R.string.playlists_liked_target),
            subtitle = null,
            leading = { Icon(LibIcons.HeartFilled, null, tint = Au.colors.text, modifier = Modifier.size(40.dp)) },
            onClick = onClick,
        )
    }
}
@Composable
fun sortLabel(s: PlaylistSort): String =
    stringResource(
        when (s) {
            PlaylistSort.ADDED -> R.string.library_sort_added
            PlaylistSort.NAME -> R.string.library_sort_name
            PlaylistSort.COUNT -> R.string.library_sort_count
            PlaylistSort.UPDATED -> R.string.library_sort_updated
        },
    )

/**
 * "Add to playlist" for songs of the app. [load] gives the songs (they are stored first when they came from YouTube).
 * Without duplicates the songs are added and the dialog closes; with duplicates the user chooses.
 * [includeLiked] = the online / import variant with a "Liked songs" row.
 */
@Composable
fun AddToPlaylistDialog(graph: AppGraph, load: suspend () -> List<SongEntity>, includeLiked: Boolean = false, onDismiss: () -> Unit, onAdded: () -> Unit = onDismiss) {
    val context = LocalContext.current
    var songs by remember { mutableStateOf<List<SongEntity>?>(null) }
    var pending by remember { mutableStateOf<Pair<String, Set<String>>?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        songs = runCatching { withContext(Dispatchers.IO) { load() } }.getOrElse {
            Msg.show(context, R.string.library_msg_load_failed)
            emptyList()
        }
    }
    val hasPhoneSongs = songs?.any { it.isLocal } == true
    fun add(id: String, list: List<SongEntity>, skip: Boolean) {
        graph.scope.launch {
            val n = PlaylistRepo.addSongs(graph, id, list, skipDuplicates = skip)
            if (n == 0) Msg.show(context, R.string.playlists_nothing_added)
        }
        onAdded()
    }
    if (pending == null && !busy) ChooseTargetDialog(
        graph = graph,
        includeLiked = includeLiked,
        note = if (includeLiked && hasPhoneSongs) stringResource(R.string.playlists_phone_songs_note) else null,
        tintSongIds = songs?.map { it.id }.orEmpty(),
        onPick = { target ->
            val list = songs
            if (list == null) {
                Msg.show(context, R.string.library_msg_wait)
                return@ChooseTargetDialog
            }
            if (list.isEmpty()) {
                onDismiss()
                return@ChooseTargetDialog
            }
            when (target) {
                PlaylistTarget.Liked -> {
                    graph.scope.launch { SongRepo.setLiked(graph, list.filter { it.likedAt == null }, true) }
                    Msg.show(context, R.string.playlists_liked_n, list.size)
                    onAdded()
                }
                is PlaylistTarget.Existing -> {
                    busy = true
                    graph.scope.launch {
                        val dup = PlaylistRepo.duplicates(graph, target.id, list.map { it.id })
                        busy = false
                        if (dup.isEmpty()) add(target.id, list, skip = false) else pending = target.id to dup
                    }
                }
            }
        },
        onDismiss = onDismiss,
    )
    pending?.let { (id, dup) ->
        val list = songs.orEmpty()
        LibDialog(
            title = stringResource(R.string.playlists_duplicates_title),
            onDismiss = { pending = null },
            confirmText = stringResource(R.string.playlists_add_anyway),
            onConfirm = {
                pending = null
                add(id, list, skip = false)
            },
            dismissText = stringResource(R.string.library_cancel),
        ) {
            Column {
                Text(
                    if (dup.size == 1 && list.size == 1) stringResource(R.string.playlists_duplicate_one) else stringResource(R.string.playlists_duplicate_n, dup.size),
                    style = Au.type.body,
                    color = Au.colors.muted,
                )
                Spacer(Modifier.height(12.dp))
                if (list.size > dup.size) {
                    TextButton(onClick = {
                        pending = null
                        add(id, list, skip = true)
                    }) { Text(stringResource(R.string.playlists_skip_duplicates), color = Au.colors.accent, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}
