package com.auvalys.music.feature.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.ui.components.BarAction
import com.auvalys.music.ui.components.ContainedLoader
import com.auvalys.music.ui.components.GlassPillButton
import com.auvalys.music.ui.components.GroupRow
import com.auvalys.music.ui.components.PushedTopBar
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.topRoom
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.LocalNavigator
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuMenuItem
import com.auvalys.music.ui.theme.AuPullDown
import kotlinx.coroutines.launch

/**
 * "Dengar Bersama · 5": the small pill on the full player and the mini player while the user is in a room; a tap opens
 * the room once ([LiveNav]: an open room screen comes back, no second one). Draws nothing (no height) outside a room.
 * [onOpen] = the full player's way to open a page (it collapses the player); the mini player uses the navigator. The
 * song beside it keeps opening the player. For whoever decides on requests, a small accent count of the ones waiting
 * right after the pill, in line (round b57: it sat on the pill's corner and covered the artist beside it).
 *
 * The pill never cuts its words (round b57: "Dengar" alone at 360 dp with a large font): when the whole label and the
 * count do not fit and still leave [PILL_ROOM] for what follows (the artist on the mini player), it shows the mark and
 * the number of members only ([PillLayout]).
 */
@Composable
fun LivePill(modifier: Modifier = Modifier, onOpen: ((Route) -> Unit)? = null) {
    val room by LiveRoom.room.collectAsState()
    val r = room ?: return
    val suggestions by LiveRoom.suggestions.collectAsState()
    val waiting = if (LiveRoom.canDecide(r)) suggestions.size else 0
    val nav = LocalNavigator.current
    val count = r.members.size
    val label = stringResource(R.string.live_pill, count)
    val spoken = if (waiting > 0) label + ", " + pluralStringResource(R.plurals.live_b56_waiting, waiting, waiting) else label
    val open = { if (onOpen != null) LiveNav.openRoom(onOpen) else nav?.let { LiveNav.openRoom(it) } }
    PillLayout(
        full = { PillBody(label) },
        short = { PillBody(count.toString()) },
        badge = { if (waiting > 0) WaitingBadge(waiting) },
        modifier =
            modifier
                .clearAndSetSemantics {
                    contentDescription = spoken
                    role = Role.Button
                    onClick {
                        open()
                        true
                    }
                }
                .clickable(remember { MutableInteractionSource() }, null) { open() },
    )
}

/** What a pill on a narrow row leaves at least for the text after it (the artist on the mini player). */
private val PILL_ROOM = 96.dp

/** The gap between the pill and the count of waiting requests. */
private val BADGE_GAP = 4.dp

/**
 * Lays out the pill: the [full] label when it fits on its line with the [badge] and still leaves [PILL_ROOM] of the
 * width it was given, else the [short] one; the badge right after it, both centred on one line. Nothing overlaps
 * the text that follows, and a label is never cut.
 */
@Composable
private fun PillLayout(full: @Composable () -> Unit, short: @Composable () -> Unit, badge: @Composable () -> Unit, modifier: Modifier) {
    Layout(contents = listOf(full, short, badge), modifier = modifier) { (fullM, shortM, badgeM), constraints ->
        val loose = Constraints()
        val b = badgeM.firstOrNull()?.measure(loose)
        val gap = if (b != null) BADGE_GAP.roundToPx() else 0
        val extra = (b?.width ?: 0) + gap
        val f = fullM.first().measure(loose)
        val budget = if (constraints.hasBoundedWidth) constraints.maxWidth - PILL_ROOM.roundToPx() else Int.MAX_VALUE
        val pill = if (f.width + extra <= budget) f else shortM.first().measure(loose)
        val w = (pill.width + extra).coerceIn(constraints.minWidth, constraints.maxWidth)
        val h = maxOf(pill.height, b?.height ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(w, h) {
            pill.placeRelative(0, (h - pill.height) / 2)
            b?.placeRelative(pill.width + gap, (h - b.height) / 2)
        }
    }
}

/** The tinted capsule: the Dengar Bersama mark and [text], one line. */
@Composable
private fun PillBody(text: String) {
    val c = Au.colors
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(c.accent.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(LiveIcons.Listen, null, tint = c.text, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, style = Ts.caption, color = c.text, maxLines = 1, softWrap = false)
    }
}

/** The accent count of the requests waiting (like an iOS badge), "9+" above nine. */
@Composable
private fun WaitingBadge(waiting: Int) {
    val c = Au.colors
    Box(
        Modifier.heightIn(min = 16.dp).widthIn(min = 16.dp).clip(RoundedCornerShape(50)).background(c.accent).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (waiting > 9) "9+" else waiting.toString(), style = Ts.caption.copy(fontSize = 10.sp, lineHeight = 12.sp), color = c.onAccent, maxLines = 1, textAlign = TextAlign.Center)
    }
}

/** The Kamu tab's row next to Titik Temu; the room's name under it while the user is in one. */
@Composable
internal fun LiveYouRow(scope: ScreenScope) {
    val room by LiveRoom.room.collectAsState()
    GroupRow(stringResource(R.string.live_title), icon = LiveIcons.Listen, subtitle = room?.name) {
        val route = Route.Feature(if (room != null) LiveFeature.ROOM else LiveFeature.SCREEN)
        // Akun Auvalys first ("Masuk dulu" over the Kamu tab), then the screen (SATU-AKUN.md 3.2)
        val open = scope.open
        com.auvalys.music.feature.account.auvalys.AccountGate.open(scope.graph, toLive = true) { open(route) }
    }
}

/** "Laporan" (admins): reported messages with their count and reasons; delete, dismiss, mute or ban. */
@Composable
internal fun LiveReportsScreen(scope: ScreenScope) {
    val graph = scope.graph
    val context = LocalContext.current
    val c = Au.colors
    val ui = rememberCoroutineScope()
    val me by SocialIdentity.state.collectAsState()
    var items by remember { mutableStateOf<List<LiveReport>?>(null) }
    var failed by remember { mutableStateOf(false) }
    suspend fun load() {
        val r = LiveChat.reports()
        if (r == null) failed = true else items = r
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        LiveConnection.hold(graph, "reports")
        onDispose { LiveConnection.release("reports") }
    }
    LaunchedEffect(Unit) {
        LiveConnection.awaitOnline()
        load()
    }
    fun act(done: suspend () -> LiveResult, id: String) {
        ui.launch {
            val r = done()
            if (r is LiveResult.Done) {
                items = items?.filter { it.msg.id != id }
                Toasts.show(context.getString(R.string.live_mod_done))
            } else {
                liveSay(context, r)
            }
        }
    }
    Box(Modifier.fillMaxSize().background(c.background)) {
        when {
            me?.admin != true -> Center(stringResource(R.string.live_err_forbidden))
            items == null && failed -> Center(stringResource(R.string.social_err_later))
            items == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ContainedLoader() }
            items!!.isEmpty() -> Center(stringResource(R.string.live_reports_empty))
            else ->
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topRoom() + 8.dp, bottom = scope.bottomPadding.calculateBottomPadding() + 16.dp)) {
                    items(items!!, key = { it.msg.id }) { rep ->
                        var menu by remember { mutableStateOf(false) }
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface).padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("@" + rep.msg.user.username.orEmpty(), style = Ts.rowTitleSmall, color = c.accent, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(pluralStringResource(R.plurals.live_report_count, rep.count, rep.count), style = Ts.caption, color = c.muted)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(rep.msg.text, style = Ts.body, color = c.text)
                            val where = if (rep.ch == null || rep.ch == LiveChannels.GLOBAL) stringResource(R.string.live_tab_chat) else stringResource(R.string.live_room_chat)
                            val tags = listOfNotNull(where, rep.reasons.joinToString(", ").takeIf { it.isNotEmpty() }, if (rep.hidden) stringResource(R.string.live_report_hidden) else null)
                            Spacer(Modifier.height(4.dp))
                            Text(tags.joinToString(" · "), style = Ts.caption, color = c.muted)
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                GlassPillButton(stringResource(R.string.live_msg_delete), height = 36.dp) { act({ LiveChat.modDelete(rep.msg.id) }, rep.msg.id) }
                                Spacer(Modifier.width(8.dp))
                                GlassPillButton(stringResource(R.string.live_report_clear), height = 36.dp) { act({ LiveChat.modClear(rep.msg.id) }, rep.msg.id) }
                                Spacer(Modifier.weight(1f))
                                if (!rep.msg.user.admin) Box {
                                    BarAction(AuIcons.MoreHoriz, stringResource(R.string.library_more), tint = c.text) { menu = true }
                                    AuPullDown(menu, { menu = false }) {
                                        val user = rep.msg.user.id
                                        AuMenuItem(stringResource(R.string.live_msg_mute), onClick = { menu = false; act({ LiveChat.modMute(user, 24 * 60) }, rep.msg.id) }, icon = AuIcons.VolumeOff)
                                        AuMenuItem(stringResource(R.string.live_msg_ban_hour), onClick = { menu = false; act({ LiveChat.modBan(user, 60, rep.reasons.firstOrNull() ?: "report") }, rep.msg.id) }, icon = AuIcons.Lock, destructive = true)
                                        AuMenuItem(stringResource(R.string.live_msg_ban_day), onClick = { menu = false; act({ LiveChat.modBan(user, 24 * 60, rep.reasons.firstOrNull() ?: "report") }, rep.msg.id) }, icon = AuIcons.Lock, destructive = true)
                                        AuMenuItem(stringResource(R.string.live_msg_ban_perm), onClick = { menu = false; act({ LiveChat.modBan(user, 0, rep.reasons.firstOrNull() ?: "report") }, rep.msg.id) }, icon = AuIcons.Lock, destructive = true)
                                    }
                                }
                            }
                        }
                    }
                }
        }
        PushedTopBar(stringResource(R.string.live_reports_title), onBack = scope.back, scrim = { 1f })
    }
}

@Composable
private fun Center(text: String) {
    Text(text, style = Ts.body, color = Au.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 160.dp, start = 32.dp, end = 32.dp))
}
