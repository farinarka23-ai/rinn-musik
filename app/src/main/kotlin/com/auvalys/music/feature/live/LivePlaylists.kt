package com.auvalys.music.feature.live

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.feature.library.playlistsForLibrary
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.PlaylistCollage
import com.auvalys.music.ui.components.RowCover
import com.auvalys.music.ui.components.SpecCover
import com.auvalys.music.ui.components.SpecRow
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.formatDuration
import com.auvalys.music.ui.components.joinArtists
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuMenuSheet
import com.auvalys.music.ui.theme.AuShape
import com.auvalys.music.ui.theme.GlassKind
import com.auvalys.music.ui.theme.glass
import com.auvalys.music.ui.theme.pressScale

/** A song of the phone's database as a room song (null for a file on the phone: others cannot play it). */
internal fun SongEntity.toLiveSong(): LiveSong? = LiveOut.song(id, title, artistNames.split(", ").filter { it.isNotBlank() }, thumbnailUrl, durationSec)

/**
 * The host's own playlists in a room (round b57, the owner: "make it possible to pick from a playlist ... only the HOST,
 * e.g. when he wants to play his own playlist"; members keep requesting single songs). Opened from "Tambah lagu" by whoever
 * controls the music: the playlists of Koleksi (the ones with songs on this phone), then one playlist with "Putar" (it
 * plays now in the room, the requests already added stay next: [LivePlayback.playInRoom]), "Tambah semua" (into the room's
 * block in order, as many as the room still sees: the welcome's `queueMax`) and a tap on a song adds that one. Songs that
 * are only files on this phone are left out (others cannot play them). An iOS sheet; Back goes from a playlist to the list.
 */
@Composable
internal fun RoomPlaylistSheet(graph: AppGraph, player: PlayerConnection, onDismiss: () -> Unit) {
    val all by remember { graph.db.playlists().all() }.collectAsState(initial = null)
    val stats by remember { graph.db.playlists().stats() }.collectAsState(initial = emptyList())
    val counts = remember(stats) { stats.associate { it.playlistId to it.count } }
    val lists = remember(all, counts) { all?.let { playlistsForLibrary(it, hideShorts = false).filter { p -> (counts[p.id] ?: 0) > 0 } } }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    // full height while there is a list to show (an empty Koleksi gets a short sheet)
    AuMenuSheet(onDismiss = onDismiss, scrollable = false, fullHeight = lists.isNullOrEmpty().not()) {
        BackHandler(enabled = openId != null) { openId = null }
        AnimatedContent(
            targetState = openId,
            transitionSpec = {
                val forward = targetState != null
                (slideInHorizontally(tween(260)) { w -> if (forward) w / 4 else -w / 4 } + fadeIn(tween(220))) togetherWith fadeOut(tween(120))
            },
            label = "roomPlaylist",
            modifier = Modifier.fillMaxWidth().then(if (lists.isNullOrEmpty()) Modifier else Modifier.weight(1f)),
        ) { id ->
            val open = id?.let { i -> lists?.firstOrNull { it.id == i } }
            if (open == null) {
                PlaylistList(graph, lists, counts) { openId = it.id }
            } else {
                PlaylistSongs(graph, player, open, onBack = { openId = null }, onDone = onDismiss)
            }
        }
    }
}

@Composable
private fun PlaylistList(graph: AppGraph, lists: List<PlaylistEntity>?, counts: Map<String, Int>, onOpen: (PlaylistEntity) -> Unit) {
    val c = Au.colors
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.live_b57_your_playlists), style = Ts.section, color = c.text, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 8.dp))
        when {
            lists == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { BrandLoader(size = 30.dp) }
            lists.isEmpty() ->
                Text(stringResource(R.string.live_b57_playlists_empty), style = Ts.secondary, color = c.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp))
            else ->
                LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 6.dp, end = 6.dp, bottom = 16.dp)) {
                    items(lists, key = { it.id }) { p ->
                        val n = counts[p.id] ?: 0
                        val covers by remember(p.id) { graph.db.playlists().covers(p.id) }.collectAsState(initial = emptyList())
                        SpecRow(
                            title = p.title,
                            subtitle = pluralStringResource(R.plurals.library_n_songs, n, n),
                            leading = {
                                if (p.thumbnailUrl != null) SpecCover(p.thumbnailUrl, Modifier.matchParentSize(), radius = 8.dp) else PlaylistCollage(covers, Modifier.matchParentSize(), radius = 8.dp)
                            },
                            trailing = { Icon(AuIcons.ChevronRight, null, tint = c.muted, modifier = Modifier.padding(end = 4.dp).size(20.dp)) },
                            onClick = { onOpen(p) },
                        )
                    }
                }
        }
    }
}

/** One playlist: its name and count, "Putar" and "Tambah semua", then its songs (a tap adds one). */
@Composable
private fun PlaylistSongs(graph: AppGraph, player: PlayerConnection, p: PlaylistEntity, onBack: () -> Unit, onDone: () -> Unit) {
    val c = Au.colors
    val context = LocalContext.current
    val entities by remember(p.id) { graph.db.playlists().songs(p.id) }.collectAsState(initial = null)
    // only songs others can play, each once
    val songs = remember(entities) { entities?.mapNotNull { it.toLiveSong() }?.distinctBy { it.id } }
    val added = remember(p.id) { mutableStateMapOf<String, Boolean>() }
    val accent = c.accent
    val doneLine = stringResource(R.string.live_b56_added_next).let { line -> remember(line, accent) { AnnotatedString(line, androidx.compose.ui.text.SpanStyle(color = accent)) } }

    fun full(max: Int): String = context.resources.getQuantityString(R.plurals.live_b57_queue_full, max, max)

    fun addOne(s: LiveSong) {
        val free = LivePlayback.freeSlots()
        if (free == 0) {
            Toasts.show(full(LiveConnection.limits.value.queueMax))
            return
        }
        if (!LivePlayback.addFromRoom(listOf(s), next = false)) {
            player.addToQueueItems(listOf(s.toMediaItem()))
            LivePlayback.userChanged()
        }
        added[s.id] = true
    }

    fun addAll(list: List<LiveSong>) {
        val max = LiveConnection.limits.value.queueMax
        val free = LivePlayback.freeSlots() ?: max
        val take = list.filter { added[it.id] != true }.take(free)
        if (take.isEmpty()) {
            Toasts.show(if (free == 0) full(max) else context.resources.getQuantityString(R.plurals.live_b57_added_all, 0, 0))
            return
        }
        if (!LivePlayback.addFromRoom(take, next = false)) {
            player.addToQueueItems(take.map { it.toMediaItem() })
            LivePlayback.userChanged()
        }
        val said = context.resources.getQuantityString(R.plurals.live_b57_added_all, take.size, take.size)
        Toasts.show(if (take.size < list.count { added[it.id] != true }) said + ". " + full(max) else said)
        onDone()
    }

    fun playAll(list: List<LiveSong>) {
        if (!LivePlayback.playInRoom(list, p.title)) {
            player.playItems(list.map { it.toMediaItem() }, 0, title = p.title, shuffle = false)
            LivePlayback.userChanged()
        }
        Toasts.show(context.getString(R.string.live_b57_playing, p.title))
        onDone()
    }

    Column(Modifier.fillMaxWidth()) {
        // the header: back, the playlist's name and count
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 20.dp, top = 2.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            val back = stringResource(R.string.pages_back)
            val taps = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .size(40.dp)
                    .pressScale(taps)
                    .glass(CircleShape, GlassKind.CONTROL)
                    .clip(CircleShape)
                    .clickable(taps, null, role = Role.Button, onClickLabel = back, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AuIcons.Back, back, tint = c.text, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.title, style = Ts.section, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val n = songs?.size
                if (n != null) Text(pluralStringResource(R.plurals.library_n_songs, n, n), style = Ts.secondary, color = c.muted, maxLines = 1)
            }
        }
        val list = songs
        when {
            list == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { BrandLoader(size = 30.dp) }
            list.isEmpty() ->
                Text(stringResource(R.string.live_b57_playlist_nothing), style = Ts.secondary, color = c.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp))
            else -> {
                // side by side; on a narrow screen or with a large font (under 340 dp per font scale) one above the other, so
                // "Tambah semua" is never cut (seen at 360 dp and font 1.3)
                val stacked = LocalConfiguration.current.let { it.screenWidthDp / it.fontScale.coerceAtLeast(0.5f) < 340 }
                if (stacked) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionPill(stringResource(R.string.live_b57_play), AuIcons.Play, accent = true, modifier = Modifier.fillMaxWidth()) { playAll(list) }
                        ActionPill(stringResource(R.string.live_b57_add_all), AuIcons.QueueAdd, accent = false, modifier = Modifier.fillMaxWidth()) { addAll(list) }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionPill(stringResource(R.string.live_b57_play), AuIcons.Play, accent = true, modifier = Modifier.weight(1f)) { playAll(list) }
                        ActionPill(stringResource(R.string.live_b57_add_all), AuIcons.QueueAdd, accent = false, modifier = Modifier.weight(1f)) { addAll(list) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 6.dp, end = 6.dp, bottom = 16.dp)) {
                    items(list, key = { it.id }) { s ->
                        val done = added[s.id] == true
                        SpecRow(
                            title = s.title,
                            subtitle = listOfNotNull(joinArtists(s.artists).takeIf { it.isNotBlank() }, formatDuration(s.dur).takeIf { it.isNotEmpty() }).joinToString(" • "),
                            subtitleText = if (done) doneLine else null,
                            leading = { RowCover(s.thumb) },
                            trailing = {
                                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                                    if (done) {
                                        Icon(AuIcons.Check, stringResource(R.string.live_search_done_one), tint = c.accent, modifier = Modifier.size(22.dp))
                                    } else {
                                        Icon(AuIcons.Add, null, tint = c.muted, modifier = Modifier.size(22.dp))
                                    }
                                }
                            },
                            enabled = !done,
                            onClick = { if (!done) addOne(s) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * A 46 dp capsule with an icon and a one-line label that shrinks a little to fit (the two stand one above the other when
 * the width is too small for both): the accent one ("Putar") and a control-glass one ("Tambah semua").
 */
@Composable
private fun ActionPill(text: String, icon: ImageVector, accent: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = Au.colors
    val taps = remember { MutableInteractionSource() }
    val ink = if (accent) c.onAccent else c.text
    Row(
        modifier
            .heightIn(min = 46.dp)
            .pressScale(taps)
            .then(if (accent) Modifier.clip(AuShape.Pill).background(c.accent) else Modifier.glass(AuShape.Pill, GlassKind.CONTROL).clip(AuShape.Pill))
            .clickable(taps, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = ink, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        BasicText(
            text,
            style = Au.type.button.copy(color = ink),
            maxLines = 1,
            autoSize = PillAutoSize,
        )
    }
}

private val PillAutoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 15.sp, stepSize = 0.5.sp)

/** "Pilih dari playlist" in the host's "Tambah lagu" pop-up while nothing is searched: opens [RoomPlaylistSheet]. */
@Composable
internal fun FromPlaylistRow(onClick: () -> Unit) {
    val c = Au.colors
    SpecRow(
        title = stringResource(R.string.live_b57_from_playlist),
        subtitle = null,
        leading = {
            Box(Modifier.matchParentSize().clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(c.surfaceHigh), contentAlignment = Alignment.Center) {
                Icon(AuIcons.PlaylistPlay, null, tint = c.text, modifier = Modifier.size(24.dp))
            }
        },
        trailing = { Icon(AuIcons.ChevronRight, null, tint = c.muted, modifier = Modifier.padding(end = 4.dp).size(20.dp)) },
        onClick = onClick,
    )
}
