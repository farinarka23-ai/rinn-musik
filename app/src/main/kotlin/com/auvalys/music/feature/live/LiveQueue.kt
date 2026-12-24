package com.auvalys.music.feature.live

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.auvalys.music.R
import com.auvalys.music.feature.profile.UserAvatar
import com.auvalys.music.playback.EXTRA_ARTIST_NAMES
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.components.GlassPillButton
import com.auvalys.music.ui.components.RowCover
import com.auvalys.music.ui.components.SpecCover
import com.auvalys.music.ui.components.SpecRow
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.joinArtists
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuActionSheet
import com.auvalys.music.ui.theme.AuMenuSheet
import com.auvalys.music.ui.theme.IosPop
import com.auvalys.music.ui.theme.SheetAction
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One row of "Berikutnya": [index] in this phone's queue and [position] in its play order (-1 for a listener's view);
 * [by] = who requested it ("Diminta @username").
 */
private data class QueueLine(val key: String, val title: String, val subtitle: String, val thumb: String?, val index: Int, val position: Int, val by: LiveSuggestionBy? = null, val id: String = "")

/** The dragged row: where its top should be (viewport px) = where it was + the finger's travel. */
@Stable
private class QueueDrag {
    var key by mutableStateOf<String?>(null)
    var from = -1
    var at = -1
    var rows: List<QueueLine> = emptyList()
    val anchor = mutableFloatStateOf(0f)
    val finger = mutableFloatStateOf(0f)

    fun top(): Float = anchor.floatValue + finger.floatValue

    fun shift(list: LazyListState): Float {
        val k = key ?: return 0f
        val laid = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == k }?.offset?.toFloat() ?: return 0f
        return top() - laid
    }
}

/**
 * "Berikutnya" (DENGAR-BERSAMA-2.md 3.2): what plays now ("Lewati" for whoever controls the music) and the room's
 * next songs. The host (and everyone when everyone may control) drags a row by its handle to move it, taps a row to
 * play it now and removes one from its menu (also a long press); every change goes to the room at once. A listener
 * sees the room's list as it is. For whoever decides ([decide]), the waiting song [requests] come first ("Permintaan",
 * tester round b56: the host manages the queue here), at most three with "Lihat semua" ([onAllRequests]) for the rest; a
 * member sees their own waiting requests there ("Menunggu", round b57: the room screen no longer lists them). The list
 * holds as many songs as the room sees (the welcome's `queueMax`: 20 on server 0.7.0, 50 on 0.7.1). A tap on a song
 * plays it now and keeps the songs before it ([LivePlayback.playNow], round b57's queue fix).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RoomQueueSheet(
    player: PlayerConnection,
    room: LiveRoomInfo,
    play: LivePlay?,
    requests: List<LiveSuggestion> = emptyList(),
    decide: Boolean = true,
    meId: String? = null,
    onAddRequest: (LiveSuggestion) -> Unit = {},
    onDeclineRequest: (LiveSuggestion) -> Unit = {},
    onAllRequests: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val c = Au.colors
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val control = LiveRoom.canControl(room)
    val queue = player.queue
    val order = player.playOrder
    val index = player.index
    val limits by LiveConnection.limits.collectAsState()
    val max = limits.queueMax
    // who requested which song as the room has it (server 0.7.0); this phone's own items know theirs too
    val roomBy = remember(play) { (listOfNotNull(play?.song) + play?.queue.orEmpty()).mapNotNull { s -> s.by?.let { s.id to it } }.toMap() }
    val source: List<QueueLine> =
        if (control) {
            remember(queue, order, index, roomBy, max) {
                LiveQueueRows.of(queue.map { it.mediaId }, order, index, max).map { r ->
                    val item = queue[r.index]
                    val m = item.mediaMetadata
                    val artists = m.extras?.getString(EXTRA_ARTIST_NAMES)?.split('\u001F')?.filter { it.isNotBlank() }?.let { joinArtists(it) } ?: m.artist?.toString().orEmpty()
                    QueueLine(r.key, m.title?.toString().orEmpty().ifBlank { r.id }, artists, m.artworkUri?.toString(), r.index, r.position, item.requester() ?: roomBy[r.id], r.id)
                }
            }
        } else {
            remember(play) { play?.queue.orEmpty().mapIndexed { i, s -> QueueLine("$i:${s.id}", s.title, joinArtists(s.artists), s.thumb, -1, -1, s.by, s.id) } }
        }
    val local = remember { mutableStateListOf<QueueLine>().apply { addAll(source) } }
    val drag = remember { QueueDrag() }
    var drops by remember { mutableIntStateOf(0) }
    var menuFor by remember { mutableStateOf<QueueLine?>(null) }
    val latest by rememberUpdatedState(source)
    // the list follows the player, except while a row is held; a move that never arrived is undone after 2 s
    LaunchedEffect(source) {
        if (drag.key == null) {
            local.clear()
            local.addAll(source)
        }
    }
    LaunchedEffect(drops) {
        if (drops == 0) return@LaunchedEffect
        delay(2_000)
        if (drag.key == null && local.toList() != latest) {
            local.clear()
            local.addAll(latest)
        }
    }
    val list = rememberLazyListState()
    val lift = if (c.dark) IosPop.raised(true) else Color.White

    fun changed() = LivePlayback.userChanged()

    fun playNow(line: QueueLine) {
        if (line.index < 0) return
        // the songs between the playing one and this one stay next (a plain jump left them behind, out of the room's view)
        if (!LivePlayback.playNow(line.index, line.id)) player.skipTo(line.index)
        changed()
    }

    fun remove(line: QueueLine) {
        if (line.index < 0) return
        local.remove(line)
        player.removeAt(line.index)
        changed()
    }

    fun drop() {
        val from = drag.from
        val to = drag.at
        val rows = drag.rows
        drag.key = null
        if (from < 0 || to < 0 || from == to || from >= rows.size || to >= rows.size) return
        player.movePlayOrder(rows[from].position, rows[to].position)
        changed()
        drops++
    }

    AuMenuSheet(onDismiss = onDismiss, scrollable = false, fullHeight = local.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().then(if (local.isNotEmpty()) Modifier.weight(1f) else Modifier).padding(top = 4.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.live_next), style = Ts.section, color = c.text, modifier = Modifier.weight(1f))
                if (local.isNotEmpty()) Text(pluralStringResource(R.plurals.live_queue_count, local.size, local.size), style = Ts.secondary, color = c.muted)
            }
            Spacer(Modifier.height(10.dp))
            if (usulanFor(requests, decide, meId).isNotEmpty()) {
                Usulan(items = requests, decide = decide, meId = meId, max = 3, onAll = onAllRequests, onAdd = onAddRequest, onDecline = onDeclineRequest)
                Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp).height(0.7.dp).background(c.line))
            }
            NowRow(player, play, control, roomBy) {
                player.next()
                changed()
            }
            Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(0.7.dp).background(c.line))
            if (local.isEmpty()) {
                Text(stringResource(R.string.live_next_empty), style = Ts.secondary, color = c.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 20.dp))
            } else {
                LazyColumn(state = list, modifier = Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)) {
                    itemsIndexed(local, key = { _, r -> r.key }) { _, line ->
                        val dragging = drag.key == line.key
                        val by = line.by
                        SpecRow(
                            title = line.title,
                            subtitle = line.subtitle,
                            // "Diminta @username · artist" with the requester's small photo in front
                            subtitleText =
                                by?.let {
                                    val lead = stringResource(R.string.live_b56_requested_by, LiveRequester.label(it))
                                    AnnotatedString(if (line.subtitle.isBlank()) lead else "$lead · ${line.subtitle}")
                                },
                            badges = {
                                if (by != null) {
                                    UserAvatar(by.name.ifBlank { by.username.orEmpty() }, by.avatar, 14.dp, seed = by.id.ifBlank { null })
                                    Spacer(Modifier.width(5.dp))
                                }
                            },
                            modifier =
                                (if (dragging) Modifier.zIndex(1f) else Modifier.animateItem())
                                    .graphicsLayer {
                                        if (dragging) {
                                            translationY = drag.shift(list)
                                            scaleX = 1.02f
                                            scaleY = 1.02f
                                        }
                                    }
                                    .then(if (dragging) Modifier.clip(RoundedCornerShape(12.dp)).background(lift) else Modifier),
                            leading = { RowCover(line.thumb) },
                            trailing =
                                if (control) {
                                    {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(onClick = { menuFor = line }, modifier = Modifier.size(40.dp)) {
                                                Icon(AuIcons.MoreHoriz, stringResource(R.string.library_more), tint = c.muted, modifier = Modifier.size(20.dp))
                                            }
                                            val reorder = stringResource(R.string.look_reorder)
                                            Box(
                                                Modifier
                                                    .size(40.dp)
                                                    .semantics { contentDescription = reorder }
                                                    .pointerInput(line.key, local.size) {
                                                        detectDragGestures(
                                                            onDragStart = {
                                                                val me = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == line.key }
                                                                drag.rows = local.toList()
                                                                drag.from = local.indexOfFirst { it.key == line.key }
                                                                drag.at = drag.from
                                                                drag.anchor.floatValue = me?.offset?.toFloat() ?: 0f
                                                                drag.finger.floatValue = 0f
                                                                drag.key = line.key
                                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            },
                                                            onDragEnd = { drop() },
                                                            onDragCancel = { drop() },
                                                        ) { change, d ->
                                                            change.consume()
                                                            drag.finger.floatValue += d.y
                                                            val info = list.layoutInfo.visibleItemsInfo
                                                            val me = info.firstOrNull { it.key == line.key } ?: return@detectDragGestures
                                                            // the others move out of the way once the held row's centre passes theirs
                                                            val centre = drag.top() + me.size / 2f
                                                            val target = info.firstOrNull { it.key != line.key && centre > it.offset && centre < it.offset + it.size }
                                                            if (target != null) {
                                                                val to = local.indexOfFirst { it.key == target.key }
                                                                val from = drag.at
                                                                if (to >= 0 && from in local.indices && to != from) {
                                                                    local.add(to, local.removeAt(from))
                                                                    drag.at = to
                                                                    haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                                                }
                                                            }
                                                            // scrolls near the list's edges
                                                            val edge = 48.dp.toPx()
                                                            val y = drag.top()
                                                            if (y < list.layoutInfo.viewportStartOffset + edge) scope.launch { list.scrollBy(-12f) }
                                                            if (y + me.size > list.layoutInfo.viewportEndOffset - edge) scope.launch { list.scrollBy(12f) }
                                                        }
                                                    },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(AuIcons.Drag, null, tint = c.muted, modifier = Modifier.size(22.dp))
                                            }
                                        }
                                    }
                                } else {
                                    null
                                },
                            onLongClick = if (control) ({ menuFor = line }) else null,
                            onClick = { if (control) playNow(line) },
                        )
                    }
                }
            }
        }
    }
    menuFor?.let { line ->
        AuActionSheet(
            title = line.title,
            actions =
                listOf(
                    SheetAction(stringResource(R.string.live_queue_play_now)) { playNow(line) },
                    SheetAction(stringResource(R.string.look_queue_remove), destructive = true) { remove(line) },
                ),
            onDismiss = { menuFor = null },
        )
    }
}

/** What plays now ("Diminta @username" when someone requested it), with "Lewati" for whoever controls the music. */
@Composable
private fun NowRow(player: PlayerConnection, play: LivePlay?, control: Boolean, roomBy: Map<String, LiveSuggestionBy>, onSkip: () -> Unit) {
    val c = Au.colors
    val item = player.current
    val title: String
    val artists: String
    val thumb: String?
    val by: LiveSuggestionBy?
    if (control && item != null) {
        val m = item.mediaMetadata
        title = m.title?.toString().orEmpty()
        artists = m.extras?.getString(EXTRA_ARTIST_NAMES)?.split('\u001F')?.filter { it.isNotBlank() }?.let { joinArtists(it) } ?: m.artist?.toString().orEmpty()
        thumb = m.artworkUri?.toString()
        by = item.requester() ?: roomBy[item.mediaId]
    } else {
        val s = play?.song
        title = s?.title ?: stringResource(R.string.live_room_waiting)
        artists = s?.let { joinArtists(it.artists) }.orEmpty()
        thumb = s?.thumb
        by = s?.by
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).background(c.surfaceHigh)) {
            if (thumb != null) SpecCover(thumb, Modifier.matchParentSize(), radius = 10.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.live_queue_now), style = Ts.caption, color = c.muted, maxLines = 1)
            Text(title, style = Ts.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (artists.isNotBlank()) Text(artists, style = Ts.secondary, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (by != null) RequesterLine(by, Modifier.padding(top = 2.dp))
        }
        if (control) {
            Spacer(Modifier.width(8.dp))
            GlassPillButton(stringResource(R.string.look_skip), icon = AuIcons.SkipNext, height = 36.dp, onClick = onSkip)
        }
    }
}
