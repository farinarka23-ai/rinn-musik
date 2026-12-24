package com.auvalys.music.feature.live

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.profile.UserAvatar
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.feature.temu.MemberDisc
import com.auvalys.music.feature.temu.TemuLook
import com.auvalys.music.ui.components.BarAction
import com.auvalys.music.ui.components.GlassPillButton
import com.auvalys.music.ui.components.InkPillButton
import com.auvalys.music.ui.components.PushedTopBar
import com.auvalys.music.ui.components.SpecCover
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.formatDuration
import com.auvalys.music.ui.components.joinArtists
import com.auvalys.music.ui.components.topRoom
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.ConfirmDialog
import com.auvalys.music.ui.settings.TextInputDialog
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuMenuItem
import com.auvalys.music.ui.theme.AuPullDown
import com.auvalys.music.ui.theme.GlassKind
import com.auvalys.music.ui.theme.glass
import com.auvalys.music.ui.theme.pressScale
import com.auvalys.music.ui.theme.MenuSectionBreak
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A room (DENGAR-BERSAMA.md section 7, DENGAR-BERSAMA-2.md 3.2): what plays with its progress as the room has it
 * ("Lewati" for whoever controls the music), how this phone keeps up ("Menyusul...", "Kamu berhenti mengikuti ruang"
 * with "Ikuti lagi"), the members (photos or initials, the host's crown), "Berikutnya", "Tambah lagu" / "Minta lagu",
 * "Permintaan" (whoever decides: the requests' sheet, with the count; round b57 moved the list there from above the
 * chat), "Undang", and the room chat below (it folds away). The top-right menu holds the host's settings and "Keluar".
 * Songs the host (or anyone who may control) adds go right after the playing song ([LivePlayback.addFromRoom]); "Tambah
 * lagu" also opens the host's own playlists ([RoomPlaylistSheet]); a member's "Minta lagu" keeps to the requests' cap
 * and pace ([LiveRequests]). A new request swells the "Permintaan" count while this screen shows ([LiveNotice]); "Lihat"
 * on the app's banner opens the "Permintaan" sheet here.
 */
@Composable
internal fun LiveRoomScreen(scope: ScreenScope) {
    val graph = scope.graph
    val context = LocalContext.current
    val c = Au.colors
    val ui = rememberCoroutineScope()
    val player = scope.player
    val room by LiveRoom.room.collectAsState()
    val play by LiveRoom.play.collectAsState()
    val following by LiveRoom.following.collectAsState()
    val listen by LiveRoom.listen.collectAsState()
    val suggestions by LiveRoom.suggestions.collectAsState()
    val me by SocialIdentity.state.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var inviting by remember { mutableStateOf(false) }
    var queue by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var allSuggestions by remember { mutableStateOf(false) }
    var playlists by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf<LiveSuggestion?>(null) }
    var kicking by remember { mutableStateOf(false) }
    var kickWho by remember { mutableStateOf<LiveMember?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var ending by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val chatOpen = scope.entry.keep("live.chatOpen") { ChatFold() }
    LaunchedEffect(Unit) { LiveStore.load(context) }
    // a new request while this screen shows: the "Permintaan" count swells instead of the banner
    DisposableEffect(Unit) {
        LiveNotice.roomOnScreen = true
        onDispose { LiveNotice.roomOnScreen = false }
    }
    val flash = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        LiveNotice.flash.collect {
            flash.animateTo(1f, tween(160))
            flash.animateTo(0f, tween(1_100))
        }
    }
    // "Lihat" on the banner: the "Usulan" sheet
    val openUsulan by LiveNotice.openUsulan.collectAsState()
    LaunchedEffect(openUsulan) {
        if (openUsulan) {
            LiveNotice.usulanOpened()
            if (LiveRoom.room.value != null) allSuggestions = true
        }
    }

    fun decline(s: LiveSuggestion) {
        ui.launch { liveSay(context, LiveRoom.decide(s, accepted = false)) }
    }

    val r = room
    Box(Modifier.fillMaxSize().background(c.background)) {
        if (r == null) {
            Column(Modifier.fillMaxSize().padding(top = topRoom()).padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.live_not_in_room), style = Ts.body, color = c.muted, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                GlassPillButton(stringResource(R.string.pages_back), height = 44.dp, onClick = scope.back)
            }
        } else {
            val host = LiveRoom.isHost(r)
            val canControl = host || r.controlAll
            Column(Modifier.fillMaxSize()) {
                Spacer(Modifier.height(topRoom()))
                // who requested what plays: the room's (server 0.7.0), else the host's own queue item
                val requester = play?.song?.by ?: player.current?.takeIf { it.mediaId == play?.song?.id }?.requester()
                NowPlaying(play, requester, canSkip = canControl && player.hasNext) {
                    player.next()
                    LivePlayback.userChanged()
                }
                Status(host, canControl, following, listen, play)
                // one row that fits the width, "+N" for the rest; a tap opens the profile (LiveMembers.kt, round b57)
                LiveMembers(graph, r, onKick = if (host) ({ m -> kickWho = m }) else null)
                // round glass buttons with the label under each (iOS action row): full labels at 360 dp and a large font
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    RoomAction(AuIcons.Queue, stringResource(R.string.live_next), Modifier.weight(1f)) { queue = true }
                    if (canControl || r.suggest) {
                        RoomAction(AuIcons.Add, stringResource(if (canControl) R.string.live_add_song else R.string.live_suggest), Modifier.weight(1f)) { searching = true }
                    }
                    // whoever decides: the requests in a sheet (round b57: no longer a list above the chat), with the count
                    if (LiveRoom.canDecide(r) && (r.suggest || suggestions.isNotEmpty())) {
                        RoomAction(RequestsIcon, stringResource(R.string.live_usulan_title), Modifier.weight(1f), badge = suggestions.size, glow = { flash.value }) { allSuggestions = true }
                    }
                    RoomAction(AuIcons.Share, stringResource(R.string.live_invite), Modifier.weight(1f)) { inviting = true }
                }
                ChatHeader(chatOpen.open) { chatOpen.open = !chatOpen.open }
                // (a debug build's pretend room has no chat: nothing goes to the server)
                if (chatOpen.open && !LiveRoom.fake) {
                    LiveChatView(graph, LiveChannels.room(r.id), chatBottom(scope), Modifier.weight(1f).fillMaxWidth())
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
        PushedTopBar(r?.name ?: stringResource(R.string.live_title), onBack = scope.back, scrim = { 1f }) {
            if (r != null) {
                val host = LiveRoom.isHost(r)
                Box {
                    BarAction(AuIcons.MoreHoriz, stringResource(R.string.library_more), tint = c.text) { menu = true }
                    AuPullDown(menu, { menu = false }) {
                        if (host) {
                            AuMenuItem(stringResource(R.string.live_host_menu_name), onClick = { menu = false; renaming = true }, icon = AuIcons.Edit)
                            AuMenuItem(stringResource(R.string.live_host_menu_public), onClick = { ui.launch { liveSay(context, LiveRoom.settings(listed = !r.listed)) } }, checked = r.listed, radio = false)
                            AuMenuItem(stringResource(R.string.live_host_menu_control), onClick = { ui.launch { liveSay(context, LiveRoom.settings(controlAll = !r.controlAll)) } }, checked = r.controlAll, radio = false)
                            AuMenuItem(stringResource(R.string.live_host_menu_suggest), onClick = { ui.launch { liveSay(context, LiveRoom.settings(suggest = !r.suggest)) } }, checked = r.suggest, radio = false)
                            MenuSectionBreak()
                            AuMenuItem(stringResource(R.string.live_host_menu_kick), onClick = { menu = false; kicking = true }, icon = AuIcons.User, enabled = r.members.size > 1)
                            AuMenuItem(stringResource(R.string.live_host_menu_code), onClick = {
                                menu = false
                                ui.launch {
                                    val res = LiveRoom.newCode()
                                    if (res is LiveResult.Done) Toasts.show(context.getString(R.string.live_code_changed)) else liveSay(context, res)
                                }
                            }, icon = AuIcons.Qr)
                            AuMenuItem(stringResource(R.string.live_host_menu_end), onClick = { menu = false; ending = true }, icon = AuIcons.Close, destructive = true)
                            MenuSectionBreak()
                        }
                        AuMenuItem(stringResource(R.string.live_leave), onClick = { menu = false; leaving = true }, icon = AuIcons.Logout, destructive = true)
                    }
                }
            }
        }
    }

    val rr = r ?: return
    val canControl = LiveRoom.canControl(rr)
    if (inviting) RoomInviteSheet(rr) { inviting = false }
    if (queue) {
        RoomQueueSheet(
            player,
            rr,
            play,
            // the requests at the top of "Berikutnya": all of them for whoever decides (the host finds them where the queue
            // is managed), a member's own waiting ones for a member
            requests = suggestions,
            decide = LiveRoom.canDecide(rr),
            meId = me?.id ?: LiveRoom.myId,
            onAddRequest = { adding = it },
            onDeclineRequest = { decline(it) },
            onAllRequests = {
                queue = false
                allSuggestions = true
            },
        ) { queue = false }
    }
    if (searching) {
        val accent = Au.colors.accent
        // under a picked song: where it went (the host's "Berikutnya", or to the host as a request)
        val doneLine =
            stringResource(if (canControl) R.string.live_b56_added_next else R.string.live_b56_sent_host).let { line ->
                remember(line, accent) { buildAnnotatedString { withStyle(SpanStyle(color = accent)) { append(line) } } }
            }
        // a member: their waiting requests (the cap), the pace after one (round b57: no song after song)
        val myId = me?.id ?: LiveRoom.myId
        val mine = remember(suggestions, myId) { suggestions.filter { myId != null && it.by.id == myId } }
        val limits by LiveConnection.limits.collectAsState()
        val waiting = requestWaiting()
        val requesting = !canControl
        SongSearchAlert(
            graph,
            stringResource(if (canControl) R.string.live_add_song else R.string.live_suggest),
            doneLine = doneLine,
            status = if (requesting) ({ RequestQuotaLine(mine.size) }) else null,
            locked = requesting && (waiting || mine.size >= limits.perUser),
            doneIds = if (requesting) remember(mine) { mine.mapTo(HashSet()) { it.song.id } } else emptySet(),
            // whoever controls the music: their own playlists too (members request single songs only)
            idle = if (canControl) ({ FromPlaylistRow { searching = false; playlists = true } }) else null,
            onPick = { t ->
                val song = LiveOut.song(t.videoId, t.title, t.artists.map { it.name }, t.thumbnails.pick(300)?.sized(544), t.durationSec)
                when {
                    song == null -> PickResult.Failed(context.getString(R.string.social_err_later))
                    LiveRoom.canControl() -> {
                        val max = LiveConnection.limits.value.queueMax
                        if (LivePlayback.freeSlots() == 0) {
                            PickResult.Failed(context.resources.getQuantityString(R.plurals.live_b57_queue_full, max, max))
                        } else {
                            // the room's block right after the playing song (after the songs added before it), so the room
                            // sees it at once in its list
                            if (!LivePlayback.addFromRoom(listOf(song), next = false)) {
                                player.addToQueueItems(listOf(song.toMediaItem()))
                                LivePlayback.userChanged()
                            }
                            PickResult.Done
                        }
                    }
                    else ->
                        // sent only after the server's ok; a refusal never shows the check mark
                        when (val res = LiveRequests.send(song)) {
                            is LiveResult.Failed -> PickResult.Failed(LiveRequests.message(context, res, LiveConnection.limits.value.perUser))
                            else -> PickResult.Done
                        }
                }
            },
            onDismiss = { searching = false },
        )
    }
    if (playlists) RoomPlaylistSheet(graph, player) { playlists = false }
    if (allSuggestions) {
        UsulanSheet(
            decide = LiveRoom.canDecide(rr),
            meId = me?.id,
            onAdd = { adding = it },
            onDecline = { decline(it) },
            onDismiss = { allSuggestions = false },
        )
    }
    adding?.let { s ->
        AddChoiceSheet(
            s,
            onChoice = { next ->
                // the song goes into this phone's queue first (the room's block: right after the playing song for "Putar
                // berikutnya", else after the songs added before it), then the list says it was taken
                // the song keeps who requested it ("Diminta <name>")
                val max = LiveConnection.limits.value.queueMax
                if (LivePlayback.freeSlots() == 0) {
                    // the room sees no more: the request stays in the list for later
                    Toasts.show(context.resources.getQuantityString(R.plurals.live_b57_queue_full, max, max))
                    return@AddChoiceSheet
                }
                val song = s.song.copy(by = s.by)
                if (!LivePlayback.addFromRoom(listOf(song), next)) {
                    val item = song.toMediaItem()
                    if (next) player.playNextItems(listOf(item)) else player.addToQueueItems(listOf(item))
                    LivePlayback.userChanged()
                }
                ui.launch { liveSay(context, LiveRoom.decide(s, accepted = true)) }
            },
            onDismiss = { adding = null },
        )
    }
    if (kicking) KickSheet(rr, onKick = { m -> kickWho = m }, onDismiss = { kicking = false })
    kickWho?.let { m ->
        ConfirmDialog(
            title = stringResource(R.string.live_kick_question, m.name.ifBlank { "@" + m.username.orEmpty() }),
            message = stringResource(R.string.live_kick_message),
            confirm = stringResource(R.string.live_kick),
            destructive = true,
            onConfirm = { ui.launch { liveSay(context, LiveRoom.kick(m.id)) } },
            onDismiss = { kickWho = null },
        )
    }
    if (renaming) {
        TextInputDialog(
            title = stringResource(R.string.live_host_menu_name),
            initial = rr.name,
            canSave = { it.isNotBlank() && it.trim().length <= 40 },
            onSave = { v -> ui.launch { liveSay(context, LiveRoom.settings(name = v)) } },
            onDismiss = { renaming = false },
        )
    }
    if (ending) {
        ConfirmDialog(
            title = stringResource(R.string.live_end_question),
            message = stringResource(R.string.live_end_message),
            confirm = stringResource(R.string.live_end),
            destructive = true,
            onConfirm = {
                ui.launch {
                    val res = LiveRoom.end()
                    if (res is LiveResult.Done) scope.back() else liveSay(context, res)
                }
            },
            onDismiss = { ending = false },
        )
    }
    if (leaving) {
        val host = LiveRoom.isHost(rr)
        ConfirmDialog(
            title = stringResource(R.string.live_leave_question),
            message = if (host && rr.members.size > 1) stringResource(R.string.live_leave_host_message) else null,
            confirm = stringResource(R.string.live_leave),
            destructive = true,
            onConfirm = {
                LiveRoom.leave()
                scope.back()
            },
            onDismiss = { leaving = false },
        )
    }
}

internal class ChatFold {
    var open by mutableStateOf(true)
}

/**
 * The song as the room plays it, with its progress (ticking only while it plays); "Diminta @username" when [requester]
 * asked for it; "Lewati" when [canSkip].
 */
@Composable
private fun NowPlaying(play: LivePlay?, requester: LiveSuggestionBy?, canSkip: Boolean, onSkip: () -> Unit) {
    val c = Au.colors
    val song = play?.song
    var pos by remember { mutableLongStateOf(0L) }
    LaunchedEffect(play) {
        if (play == null) return@LaunchedEffect
        pos = LiveFollow.expected(play, LiveConnection.serverNow())
        while (play.playing) {
            delay(500)
            pos = LiveFollow.expected(play, LiveConnection.serverNow())
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).background(c.surfaceHigh)) {
            if (song?.thumb != null) SpecCover(song.thumb, Modifier.matchParentSize(), radius = 12.dp) else Icon(LiveIcons.Listen, null, tint = c.muted, modifier = Modifier.align(Alignment.Center).size(28.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(song?.title ?: stringResource(R.string.live_room_waiting), style = Ts.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (song != null) Text(joinArtists(song.artists), style = Ts.secondary, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (song != null && requester != null) RequesterLine(requester, Modifier.padding(top = 3.dp))
            val dur = song?.dur?.takeIf { it > 0 }?.let { it * 1000L }
            if (dur != null) {
                Spacer(Modifier.height(8.dp))
                val f = (pos.toFloat() / dur).coerceIn(0f, 1f)
                val track = c.line
                val fill = c.text
                Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).drawBehind {
                    drawRect(track)
                    drawRect(fill, size = Size(size.width * f, size.height))
                })
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth()) {
                    Text(formatDuration((pos / 1000).toInt()), style = Ts.caption, color = c.muted, modifier = Modifier.weight(1f))
                    Text(formatDuration((dur / 1000).toInt()), style = Ts.caption, color = c.muted)
                }
            }
        }
        if (canSkip) {
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = onSkip, modifier = Modifier.size(48.dp)) {
                Icon(AuIcons.SkipNext, stringResource(R.string.look_skip), tint = c.text, modifier = Modifier.size(28.dp))
            }
        }
    }
}

/** How this phone follows: nothing to say, "Menyusul...", not playable here, or out of sync with "Ikuti lagi". */
@Composable
private fun Status(host: Boolean, canControl: Boolean, following: Boolean, listen: LiveRoom.Listen, play: LivePlay?) {
    val c = Au.colors
    val text: Int? =
        when {
            host -> R.string.live_you_host
            !following -> R.string.live_left_sync
            play?.song == null -> null
            listen == LiveRoom.Listen.UNPLAYABLE -> R.string.live_unplayable
            listen == LiveRoom.Listen.CATCHING_UP -> R.string.live_catching_up
            else -> null
        }
    if (text == null) return
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(text), style = Ts.secondary, color = if (text == R.string.live_unplayable) c.error else c.muted, modifier = Modifier.weight(1f))
        if (!host && !following && !canControl) {
            InkPillButton(stringResource(R.string.live_follow_again), icon = LiveIcons.Follow, height = 36.dp) { LiveRoom.followAgain() }
        }
    }
}

/**
 * One of the room's actions: a 52 dp round control-glass button with its label under it (the whole column is the button;
 * the circle presses). A label of one word stays on one line and shrinks to fit, two words may take two lines, so four
 * buttons at 360 dp and a large font never cut a label. [badge] = a count on the circle's corner ([RequestsBadge]).
 */
@Composable
private fun RoomAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier,
    badge: Int = 0,
    glow: () -> Float = { 0f },
    onClick: () -> Unit,
) {
    val c = Au.colors
    val taps = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val waiting = if (badge > 0) androidx.compose.ui.res.pluralStringResource(R.plurals.live_b56_waiting, badge, badge) else null
    Column(
        modifier
            .clickable(taps, null, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .then(if (waiting != null) Modifier.semantics { stateDescription = waiting } else Modifier)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Box(
                Modifier
                    .size(52.dp)
                    .pressScale(taps, ios = 0.9f)
                    .glass(androidx.compose.foundation.shape.CircleShape, GlassKind.CONTROL)
                    .clip(androidx.compose.foundation.shape.CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = c.text, modifier = Modifier.size(24.dp))
            }
            RequestsBadge(badge, glow, Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-2).dp))
        }
        Spacer(Modifier.height(6.dp))
        androidx.compose.foundation.text.BasicText(
            label,
            style = Ts.caption.copy(color = c.text, textAlign = TextAlign.Center),
            maxLines = if (label.trim().contains(' ')) 2 else 1,
            autoSize = RoomActionLabelSize,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

private val RoomActionLabelSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 12.sp, stepSize = 0.5.sp)

/** "Obrolan ruang" with the chevron that folds the chat away. */
@Composable
private fun ChatHeader(open: Boolean, onToggle: () -> Unit) {
    val c = Au.colors
    val turn by animateFloatAsState(if (open) 0f else 180f, label = "fold")
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(0.7.dp).background(c.line))
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.live_room_chat), style = Ts.rowTitleSmall, color = c.text, modifier = Modifier.weight(1f))
            Icon(AuIcons.ChevronDown, null, tint = c.muted, modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = turn })
        }
    }
}
