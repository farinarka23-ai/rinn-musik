package com.auvalys.music.feature.live

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.account.auvalys.AccountGate
import com.auvalys.music.feature.account.auvalys.AccountGateSheet
import com.auvalys.music.feature.account.auvalys.CloudRestoreFlow
import com.auvalys.music.feature.account.auvalys.UsernamePurpose
import com.auvalys.music.feature.account.auvalys.UsernameSheet
import com.auvalys.music.feature.account.auvalys.rememberSignedIn
import com.auvalys.music.feature.social.SocialErrors
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.feature.social.SocialProblem
import com.auvalys.music.feature.temu.Once
import com.auvalys.music.feature.temu.TemuCodes
import com.auvalys.music.feature.temu.TemuFeature
import com.auvalys.music.ui.components.BarAction
import com.auvalys.music.ui.components.ContainedLoader
import com.auvalys.music.ui.components.GlassPillButton
import com.auvalys.music.ui.components.InkPillButton
import com.auvalys.music.ui.components.PushedTopBar
import com.auvalys.music.ui.components.RowCover
import com.auvalys.music.ui.components.SectionLabel
import com.auvalys.music.ui.components.SpecRow
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.specClick
import com.auvalys.music.ui.components.topRoom
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.settings.ConfirmDialog
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuMenuItem
import com.auvalys.music.ui.theme.AuPullDown
import com.auvalys.music.ui.components.AuSegmented
import kotlinx.coroutines.launch

/** The room the bottom of a page leaves to the input bar: the navigation inset and the mini player (no tab bar here). */
@Composable
internal fun chatBottom(scope: ScreenScope) = (scope.bottomPadding.calculateBottomPadding() - 80.dp).coerceAtLeast(0.dp)

/**
 * "Dengar Bersama" (DENGAR-BERSAMA.md section 7, SATU-AKUN.md 3.2): first Akun Auvalys ("Masuk dulu"), a username (the
 * shared username sheet) and the chat rules, then the segmented control
 * "Ruang" | "Obrolan umum". Ruang: the user's room, "Buat ruang", "Gabung dengan kode", "Ruang aktif". Obrolan umum:
 * the public chat with "N orang online". Links open it with the room's code; the Panel kontrol opens it to create a
 * room with the current song.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveScreen(scope: ScreenScope) {
    val graph = scope.graph
    val context = LocalContext.current
    val c = Au.colors
    val ui = rememberCoroutineScope()
    val holder = scope.entry.keep("live.tab") { TabHolder() }
    var gate by remember { mutableStateOf(LiveGate.CHECK) }
    val me by SocialIdentity.state.collectAsState()
    val room by LiveRoom.room.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var rules by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var coding by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var codeError by remember { mutableStateOf<String?>(null) }
    var joinAsk by remember { mutableStateOf<Pair<String, String?>?>(null) }

    suspend fun evaluate() {
        LiveStore.load(context)
        val signedIn = AccountGate.signedIn(context)
        var user = SocialIdentity.current(context)
        if (signedIn && user != null && user.username == null) {
            // another phone may have chosen it meanwhile
            runCatching { LiveApi.refreshMe(graph) }
            user = SocialIdentity.current(context)
        }
        gate = LiveGates.of(signedIn, user?.username, LiveStore.state.value.rulesAccepted)
    }
    LaunchedEffect(Unit) { evaluate() }
    // signed out (or the account gone) while the screen is open: the gate comes back
    val signed = rememberSignedIn()
    LaunchedEffect(signed) { if (signed == false && gate != LiveGate.CHECK && gate != LiveGate.ACCOUNT) gate = LiveGate.ACCOUNT }

    // a link's code and the Panel kontrol's start, once the screen is ready
    val once = scope.entry.keep("live.once") { Once() }
    LaunchedEffect(gate) {
        if (gate != LiveGate.READY || once.done) return@LaunchedEffect
        once.done = true
        TemuCodes.normalize(scope.args[LiveFeature.ARG_JOIN])?.let { code ->
            if (room?.code == code) scope.open(Route.Feature(LiveFeature.ROOM)) else joinAsk = code to scope.args[LiveFeature.ARG_JOIN_NAME]
        }
        if (scope.args[LiveFeature.ARG_START] == "1") {
            if (room != null) scope.open(Route.Feature(LiveFeature.ROOM)) else creating = true
        }
    }

    fun join(code: String) {
        if (busy) return
        busy = true
        ui.launch {
            val r = LiveRoom.join(graph, code)
            busy = false
            if (r is LiveResult.Done) {
                coding = false
                scope.open(Route.Feature(LiveFeature.ROOM))
            } else {
                liveSay(context, r)
            }
        }
    }

    // "Gabung dengan kode": a room code joins here, a Titik Temu code opens its join question (DENGAR-BERSAMA-2.md 3.2)
    fun joinTyped(typed: JoinCodes.Typed) {
        if (busy) return
        busy = true
        codeError = null
        ui.launch {
            try {
                when (val target = JoinCodes.resolve(graph, typed)) {
                    is JoinCodes.Resolved.Room -> {
                        val r = LiveRoom.join(graph, target.code)
                        when {
                            r is LiveResult.Done -> {
                                coding = false
                                scope.open(Route.Feature(LiveFeature.ROOM))
                            }
                            r is LiveResult.Failed && r.code == "not_found" -> codeError = context.getString(R.string.temu_err_code)
                            r is LiveResult.Failed -> codeError = context.getString(LiveMessages.of(r.code))
                        }
                    }
                    is JoinCodes.Resolved.Temu -> {
                        coding = false
                        scope.open(TemuFeature.joinRoute(target.code))
                    }
                    JoinCodes.Resolved.NotFound -> codeError = context.getString(R.string.temu_err_code)
                }
            } catch (e: SocialException) {
                if (e.problem == SocialProblem.NEED_ACCOUNT) coding = false else codeError = context.getString(SocialErrors.message(e.problem))
            } finally {
                busy = false
            }
        }
    }

    Box(Modifier.fillMaxSize().background(c.background)) {
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(topRoom()))
            if (gate == LiveGate.READY) {
                Box(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    AuSegmented(listOf(0, 1), holder.tab, { holder.tab = it }) { i -> stringResource(if (i == 0) R.string.live_tab_rooms else R.string.live_tab_chat) }
                }
                if (holder.tab == 0) {
                    RoomsTab(
                        scope,
                        room,
                        onCreate = { creating = true },
                        onCode = { coding = true },
                        onOpenRoom = { scope.open(Route.Feature(LiveFeature.ROOM)) },
                        onJoin = { l -> joinAsk = l.code to l.name },
                    )
                } else {
                    val online = LiveChat.state(LiveChannels.GLOBAL).collectAsState().value.online
                    if (online != null) {
                        Text(pluralStringResource(R.plurals.live_online, online, online), style = Ts.caption, color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp))
                    }
                    LiveChatView(graph, LiveChannels.GLOBAL, chatBottom(scope), Modifier.weight(1f).fillMaxWidth())
                }
            } else if (gate != LiveGate.ACCOUNT) {
                // under "Masuk dulu" the page stays empty (no loader: nothing is loading)
                Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) { ContainedLoader() }
            }
        }
        PushedTopBar(stringResource(R.string.live_title), onBack = scope.back, scrim = { 1f }) {
            if (gate == LiveGate.READY) {
                Box {
                    BarAction(AuIcons.MoreHoriz, stringResource(R.string.library_more), tint = c.text) { menu = true }
                    AuPullDown(menu, { menu = false }) {
                        AuMenuItem(stringResource(R.string.live_menu_rules), onClick = { menu = false; rules = true }, icon = AuIcons.Info)
                        if (me?.admin == true) AuMenuItem(stringResource(R.string.live_menu_reports), onClick = { menu = false; scope.open(Route.Feature(LiveFeature.REPORTS)) }, icon = AuIcons.Security)
                        if (me?.admin == true) AuMenuItem(stringResource(R.string.crash_admin_title), onClick = { menu = false; scope.open(Route.Feature(com.auvalys.music.feature.about.CrashFeature.ADMIN)) }, icon = AuIcons.Bug)
                    }
                }
            }
        }
    }

    when (gate) {
        LiveGate.ACCOUNT ->
            AccountGateSheet(
                onSignedIn = {
                    gate = LiveGate.CHECK
                    // the restore after the sign-in (its progress and result) first, then the username and the rules
                    ui.launch {
                        CloudRestoreFlow.awaitEnded()
                        evaluate()
                    }
                },
                onDismiss = { if (gate == LiveGate.ACCOUNT) scope.back() },
            )
        LiveGate.NAME -> UsernameSheet(graph, UsernamePurpose.LIVE, onDone = { ui.launch { evaluate() } }, onDismiss = { if (gate == LiveGate.NAME) scope.back() })
        LiveGate.RULES ->
            RulesSheet(
                agree = true,
                onAgree = {
                    ui.launch {
                        LiveStore.setState(context) { it.copy(rulesAccepted = true) }
                        gate = LiveGate.READY
                    }
                },
                onDismiss = { if (gate == LiveGate.RULES) scope.back() },
            )
        else -> {}
    }
    if (rules) RulesSheet(agree = false, onAgree = {}, onDismiss = { rules = false })
    if (creating) {
        val name = me?.name.orEmpty()
        CreateRoomSheet(
            defaultName = if (name.isBlank()) stringResource(R.string.live_title) else stringResource(R.string.live_room_default_name, name),
            busy = busy,
            onCreate = { n, listed, all, suggest ->
                busy = true
                ui.launch {
                    val r = LiveRoom.create(graph, n, listed, all, suggest)
                    busy = false
                    if (r is LiveResult.Done) {
                        creating = false
                        scope.open(Route.Feature(LiveFeature.ROOM))
                    } else {
                        liveSay(context, r)
                    }
                }
            },
            onDismiss = { creating = false },
        )
    }
    if (coding) {
        JoinCodeAlert(
            busy = busy,
            error = codeError,
            onSubmit = { t -> joinTyped(t) },
            onEdit = { codeError = null },
            onDismiss = {
                coding = false
                codeError = null
            },
        )
    }
    joinAsk?.let { (code, name) ->
        ConfirmDialog(
            title = stringResource(R.string.live_join_question, name ?: TemuCodes.pretty(code)),
            message = stringResource(R.string.live_join_message),
            confirm = stringResource(R.string.live_join),
            onConfirm = { join(code) },
            onDismiss = { joinAsk = null },
        )
    }
}

internal class TabHolder {
    var tab by mutableIntStateOf(0)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.RoomsTab(
    scope: ScreenScope,
    room: LiveRoomInfo?,
    onCreate: () -> Unit,
    onCode: () -> Unit,
    onOpenRoom: () -> Unit,
    onJoin: (LiveRoomListing) -> Unit,
) {
    val graph = scope.graph
    val context = LocalContext.current
    val c = Au.colors
    val ui = rememberCoroutineScope()
    var rooms by remember { mutableStateOf<List<LiveRoomListing>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    suspend fun load() {
        try {
            rooms = LiveApi.rooms(graph)
            failed = false
        } catch (e: SocialException) {
            failed = true
            if (rooms != null) socialSay(context, e)
        }
    }
    LaunchedEffect(Unit) { load() }
    val pull = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            refreshing = true
            ui.launch {
                load()
                refreshing = false
            }
        },
        state = pull,
        indicator = { PullToRefreshDefaults.Indicator(state = pull, isRefreshing = refreshing, modifier = Modifier.align(Alignment.TopCenter)) },
        modifier = Modifier.weight(1f).fillMaxWidth(),
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = scope.bottomPadding.calculateBottomPadding() + 16.dp)) {
            if (room != null) {
                item(key = "mine") {
                    val interactions = remember { MutableInteractionSource() }
                    Row(
                        Modifier
                            .padding(horizontal = 20.dp, vertical = 4.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(c.surface)
                            .specClick(interactions, scale = 0.985f, onClick = onOpenRoom)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(LiveIcons.Listen, null, tint = c.accent, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.live_your_room), style = Ts.secondary, color = c.muted)
                            Text(room.name, style = Ts.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(pluralStringResource(R.plurals.live_listeners, room.members.size, room.members.size), style = Ts.secondary, color = c.muted)
                        Spacer(Modifier.width(6.dp))
                        Icon(AuIcons.ChevronRight, null, tint = c.faint, modifier = Modifier.size(20.dp))
                    }
                }
            }
            item(key = "buttons") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                    InkPillButton(stringResource(R.string.live_create), Modifier.fillMaxWidth(), icon = AuIcons.Add, height = 52.dp, onClick = onCreate)
                    Spacer(Modifier.height(10.dp))
                    GlassPillButton(stringResource(R.string.live_join_code), Modifier.fillMaxWidth(), icon = AuIcons.Qr, height = 52.dp, onClick = onCode)
                }
            }
            item(key = "label") { SectionLabel(stringResource(R.string.live_active), Modifier.padding(start = 4.dp, top = 12.dp)) }
            val list = rooms
            when {
                list == null && !failed -> item(key = "loading") { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { ContainedLoader() } }
                list == null -> item(key = "failed") { Message(stringResource(R.string.social_err_later)) }
                list.isEmpty() -> item(key = "empty") { Message(stringResource(R.string.live_active_empty)) }
                else ->
                    items(list, key = { it.id }) { l ->
                        SpecRow(
                            title = l.name,
                            subtitle = listOfNotNull(l.host.username?.let { "@$it" } ?: l.host.name.takeIf { it.isNotBlank() }, pluralStringResource(R.plurals.live_listeners, l.members, l.members)).joinToString(" · "),
                            leading = { RowCover(l.song?.thumb) },
                            onClick = { if (room?.id == l.id) onOpenRoom() else onJoin(l) },
                        )
                    }
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    Text(text, style = Ts.body, color = Au.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 32.dp, vertical = 20.dp))
}
