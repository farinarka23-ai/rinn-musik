package com.auvalys.music.feature.live.old

// The beta 55 chat look (before round b56), copied only into the developer preview for the before/after comparison.
// Not part of the app.

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.profile.PublicProfileSheet
import com.auvalys.music.feature.profile.UserAvatar
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.SpecCover
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.LocalNavigator
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.settings.ConfirmDialog
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuActionSheet
import com.auvalys.music.ui.theme.AuMenuItem
import com.auvalys.music.ui.theme.AuPopupMenu
import com.auvalys.music.ui.theme.AuPullDown
import com.auvalys.music.ui.theme.LocalMenuHeaderMode
import com.auvalys.music.ui.theme.MenuAnchor
import com.auvalys.music.ui.theme.MenuHeaderMode
import com.auvalys.music.ui.theme.MenuSectionBreak
import com.auvalys.music.ui.theme.PopType
import com.auvalys.music.ui.theme.SheetAction
import com.auvalys.music.ui.theme.pressScale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

import com.auvalys.music.feature.live.ChatInvites
import com.auvalys.music.feature.live.ChatPhotos
import com.auvalys.music.feature.live.ChatText
import com.auvalys.music.feature.live.LiveChat
import com.auvalys.music.feature.live.LiveChatUser
import com.auvalys.music.feature.live.LiveIcons
import com.auvalys.music.feature.live.LiveInvite
import com.auvalys.music.feature.live.LiveMsg
import com.auvalys.music.feature.live.SlowMode

private object ChatLayout {
    const val GROUP_GAP_MS = 3 * 60_000L
    const val STAMP_GAP_MS = 5 * 60_000L

    class Row(val msg: LiveMsg, val first: Boolean, val last: Boolean, val stamp: Boolean)

    fun rows(msgs: List<LiveMsg>): List<Row> {
        val out = ArrayList<Row>(msgs.size)
        for (i in msgs.indices) {
            val m = msgs[i]
            val prev = msgs.getOrNull(i - 1)
            val next = msgs.getOrNull(i + 1)
            val stamp = prev == null || m.at - prev.at >= STAMP_GAP_MS
            val first = prev == null || stamp || prev.user.id != m.user.id || m.at - prev.at > GROUP_GAP_MS
            val nextStamp = next != null && next.at - m.at >= STAMP_GAP_MS
            val last = next == null || nextStamp || next.user.id != m.user.id || next.at - m.at > GROUP_GAP_MS
            out += Row(m, first, last, stamp)
        }
        return out
    }
}

private val clock = DateTimeFormatter.ofPattern("HH:mm")
private val dayClock = DateTimeFormatter.ofPattern("d MMM, HH:mm")

/** The room around a message when it is lifted out of the chat (the lifted card's padding). */
private val LIFT_PAD = 8.dp

/** The avatar's column of a message (32 dp photo in 36 dp, then 10 dp). */
private val AVATAR_COLUMN = 46.dp

@Composable
private fun stampText(at: Long): String {
    val zone = ZoneId.systemDefault()
    val t = Instant.ofEpochMilli(at).atZone(zone)
    val today = LocalDate.now(zone)
    return when (t.toLocalDate()) {
        today -> t.format(clock)
        today.minusDays(1) -> stringResource(R.string.live_time_yesterday, t.format(clock))
        else -> t.format(dayClock)
    }
}

/**
 * What the chat shares with its rows without recomposing them: the message whose menu is open ([liftId], read only
 * while laying out) reports its place on the screen into [liftBox], which the menu reads while laying out; the room
 * code being joined from an invite card.
 */
@Stable
private class ChatUi {
    @Volatile var liftId: String? = null
    var liftBox by mutableStateOf<MenuAnchor?>(null)
    var joining by mutableStateOf<String?>(null)
}

/** What a shown message can do (null for the lifted copy in the menu, which only shows). */
private class RowActions(val onProfile: (String) -> Unit, val onJoin: (LiveInvite) -> Unit, val joining: () -> String?)

/** The beta 55 chat: the list and the message bar, without menus. */
@Composable
internal fun OldChat(msgs: List<LiveMsg>, myId: String?, modifier: Modifier = Modifier) {
    val rows = remember(msgs) { ChatLayout.rows(msgs).asReversed() }
    val list = rememberLazyListState()
    val chat = remember { ChatUi() }
    val focus = remember { FocusRequester() }
    var text by remember { mutableStateOf("") }
    val actions = remember { RowActions(onProfile = {}, onJoin = {}, joining = { null }) }
    val onMenu: (ChatLayout.Row, MenuAnchor?) -> Unit = { _, _ -> }
    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(state = list, reverseLayout = true, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(rows, key = { it.msg.id }, contentType = { if (it.msg.invite != null) "invite" else if (it.first) "first" else "more" }) { row ->
                    MessageRow(row, mine = row.msg.user.id == myId, chat = chat, actions = actions, onMenu = onMenu)
                }
            }
        }
        Composer(text = text, onText = { text = it }, replyTo = null, onCancelReply = {}, readyAt = 0L, enabled = true, bottom = 0.dp, focus = focus, plus = null, onSend = {})
    }
}

/**
 * One message: a time line when due; the first of a group with the photo, the name, the admin shield and @username
 * (accent). The part that lifts on a long press (the whole message of a group's first row, the text of the others)
 * notes its place on the screen while it is laid out, so the menu can draw it at exactly that place.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(row: ChatLayout.Row, mine: Boolean, chat: ChatUi, actions: RowActions, onMenu: (ChatLayout.Row, MenuAnchor?) -> Unit) {
    val c = Au.colors
    val m = row.msg
    val pad = with(LocalDensity.current) { LIFT_PAD.roundToPx().toFloat() }
    val box = remember { FloatArray(4) }
    val onLong = { onMenu(row, if (box[2] > box[0]) MenuAnchor(box[0], box[1], box[2], box[3]) else null) }
    val track =
        Modifier.onGloballyPositioned { co ->
            val p = co.positionOnScreen()
            box[0] = p.x - pad
            box[1] = p.y - pad
            box[2] = p.x + co.size.width + pad
            box[3] = p.y + co.size.height + pad
            if (chat.liftId == m.id) chat.liftBox = MenuAnchor(box[0], box[1], box[2], box[3])
        }
    Column(Modifier.fillMaxWidth()) {
        if (row.stamp) {
            Text(stampText(m.at), style = Ts.caption, color = c.faint, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {}, onLongClick = onLong)
                .padding(start = 16.dp, end = 16.dp, top = if (row.first) 8.dp else 1.dp, bottom = if (row.last) 4.dp else 1.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (!row.first) Spacer(Modifier.width(AVATAR_COLUMN))
            MessageContent(row, mine, Modifier.weight(1f).then(track), actions, onLong)
        }
    }
}

/** The message itself: with the photo column for a group's first row, else only its body. */
@Composable
private fun MessageContent(row: ChatLayout.Row, mine: Boolean, modifier: Modifier, actions: RowActions?, onLong: (() -> Unit)?) {
    val m = row.msg
    if (row.first) {
        Row(modifier, verticalAlignment = Alignment.Top) {
            Box(Modifier.width(36.dp)) {
                Box(Modifier.clip(CircleShape).profileTap(m.user, actions, onLong)) { UserAvatar(displayName(m.user), ChatPhotos.url(m.user.avatar), 32.dp, seed = m.user.id) }
            }
            Spacer(Modifier.width(10.dp))
            MessageBody(row, mine, Modifier.weight(1f), actions, onLong)
        }
    } else {
        MessageBody(row, mine, modifier, actions, onLong)
    }
}

private fun displayName(u: LiveChatUser): String = u.name.ifBlank { u.username.orEmpty() }

/** A tap opens [user]'s public profile (a long press still opens the message's menu); nothing on the lifted copy. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.profileTap(user: LiveChatUser, actions: RowActions?, onLong: (() -> Unit)?): Modifier {
    if (actions == null || user.id.isBlank()) return this
    val label = stringResource(R.string.live_chat_open_profile)
    return this.combinedClickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        role = Role.Button,
        onClickLabel = label,
        onLongClick = onLong,
        onClick = { actions.onProfile(user.id) },
    )
}

@Composable
private fun MessageBody(row: ChatLayout.Row, mine: Boolean, modifier: Modifier, actions: RowActions?, onLong: (() -> Unit)?) {
    val c = Au.colors
    val m = row.msg
    Column(modifier) {
        if (row.first) {
            Row(Modifier.profileTap(m.user, actions, onLong), verticalAlignment = Alignment.CenterVertically) {
                Text(displayName(m.user), style = Ts.rowTitleSmall, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (m.user.admin) {
                    Spacer(Modifier.width(4.dp))
                    Icon(AuIcons.Security, stringResource(R.string.live_admin), tint = c.accent, modifier = Modifier.size(14.dp))
                }
                m.user.username?.let {
                    Spacer(Modifier.width(6.dp))
                    Text("@$it", style = Ts.caption, color = if (mine) c.muted else c.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(2.dp))
        }
        m.reply?.let { r ->
            val line = c.faint
            Column(
                Modifier
                    .padding(bottom = 3.dp)
                    .drawBehind { drawRect(line, size = androidx.compose.ui.geometry.Size(2.dp.toPx(), size.height)) }
                    .padding(start = 8.dp),
            ) {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append("@" + r.username.orEmpty()) }
                        append("  ")
                        append(ChatText.preview(r.text))
                    },
                    style = Ts.caption,
                    color = c.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val invite = ChatInvites.of(m)
        if (invite == null || m.text.isNotBlank()) Text(m.text, style = Ts.body, color = c.text)
        if (invite != null) InviteCard(invite, actions)
    }
}

/**
 * A room invite (DENGAR-BERSAMA-2.md 2.3): the song's cover, "Dengar Bersama", the room's name, "@host · N
 * mendengarkan" (as it was when sent) and "Gabung"; once a join said the room is gone, "Ruang sudah berakhir".
 */
@Composable
private fun InviteCard(inv: LiveInvite, actions: RowActions?) {
    val c = Au.colors
    val ended by LiveChat.endedInvites.collectAsState()
    val gone = inv.code in ended
    val busy = actions?.joining?.invoke() == inv.code
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .padding(top = 4.dp, bottom = 2.dp)
            .widthIn(max = 360.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(c.surface)
            .border(0.7.dp, c.line, shape)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).background(c.surfaceHigh), contentAlignment = Alignment.Center) {
            val thumb = inv.song?.thumb
            if (thumb != null) SpecCover(thumb, Modifier.fillMaxSize(), radius = 10.dp) else Icon(LiveIcons.Listen, null, tint = c.muted, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(LiveIcons.Listen, null, tint = c.accent, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.live_title), style = Ts.caption, color = c.muted, maxLines = 1)
            }
            Text(inv.name.ifBlank { stringResource(R.string.live_title) }, style = Ts.rowTitleSmall, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val host = inv.host.username?.let { "@$it" } ?: inv.host.name
            val line =
                if (gone) stringResource(R.string.live_chat_invite_ended)
                else listOfNotNull(host.takeIf { it.isNotBlank() }, pluralStringResource(R.plurals.live_chat_invite_listening, inv.members, inv.members)).joinToString(" · ")
            Text(line, style = Ts.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!gone) {
            Spacer(Modifier.width(10.dp))
            JoinPill(busy, enabled = actions != null) { actions?.onJoin?.invoke(inv) }
        }
    }
}

@Composable
private fun JoinPill(busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier
            .height(32.dp)
            .pressScale(interactions)
            .clip(RoundedCornerShape(50))
            .background(c.accent)
            .then(if (enabled) Modifier.clickable(interactions, null, enabled = !busy, role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.live_join), style = Au.type.button.copy(fontSize = 14.sp), color = c.onAccent.copy(alpha = if (busy) 0.5f else 1f), maxLines = 1)
    }
}

/**
 * The message in the menu. Lifted (a long press): the message exactly as in the chat, on a card [LIFT_PAD] larger
 * than it, so its text stays where it was. Inside the menu (no long press, e.g. TalkBack): the name and three lines.
 */
@Composable
private fun MenuMessage(row: ChatLayout.Row, mine: Boolean) {
    if (LocalMenuHeaderMode.current == MenuHeaderMode.LIFTED) {
        MessageContent(row, mine, Modifier.fillMaxWidth().padding(LIFT_PAD), actions = null, onLong = null)
    } else {
        val c = Au.colors
        val m = row.msg
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(displayName(m.user), style = PopType.sheetHeader(), color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(ChatInvites.preview(m), style = PopType.itemSub(), color = c.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The message bar, like iMessage's: the reply preview with its close button above, the optional [plus] button, then
 * one rounded capsule holding the field (it grows to 4 lines) and the round send button at its end: the accent with
 * an arrow when there is something to send, quiet when empty, the slow mode's seconds while it waits. It rides on the
 * keyboard through the keyboard's inset at layout time (nothing recomposes while the keyboard moves).
 */
@Composable
private fun Composer(
    text: String,
    onText: (String) -> Unit,
    replyTo: LiveMsg?,
    onCancelReply: () -> Unit,
    readyAt: Long,
    enabled: Boolean,
    bottom: Dp,
    focus: FocusRequester,
    plus: (@Composable () -> Unit)?,
    onSend: () -> Unit,
) {
    val c = Au.colors
    val fill = fieldFill()
    val edge = fieldEdge()
    val shape = RoundedCornerShape(20.dp)
    val style = Au.type.body.copy(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal, color = c.text)
    // the reply stays drawn while its preview folds away
    val lastReply = remember { arrayOfNulls<LiveMsg>(1) }
    if (replyTo != null) lastReply[0] = replyTo
    Column(
        Modifier
            .fillMaxWidth()
            .background(c.background)
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets(bottom = bottom))),
    ) {
        Box(Modifier.fillMaxWidth().height(0.7.dp).background(c.line))
        AnimatedVisibility(
            visible = replyTo != null,
            enter = expandVertically(tween(200)) + fadeIn(tween(160)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(120)),
        ) {
            lastReply[0]?.let { ReplyPreview(it, onCancelReply) }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            plus?.invoke()
            Row(
                Modifier.weight(1f).heightIn(min = 40.dp).clip(shape).background(fill).border(1.dp, edge, shape),
                verticalAlignment = Alignment.Bottom,
            ) {
                val hint = stringResource(R.string.live_chat_hint)
                BasicTextField(
                    value = text,
                    onValueChange = { if (it.length <= ChatText.MAX + 20) onText(it) },
                    modifier = Modifier.weight(1f).focusRequester(focus).padding(start = 14.dp, end = 6.dp, top = 9.5.dp, bottom = 9.5.dp),
                    readOnly = !enabled,
                    textStyle = style,
                    cursorBrush = SolidColor(c.accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    minLines = 1,
                    maxLines = 4,
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (text.isEmpty()) Text(hint, style = style.copy(color = c.muted.copy(alpha = 0.7f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            inner()
                        }
                    },
                )
                SendButton(readyAt, hasText = enabled && text.isNotBlank(), onSend = onSend, modifier = Modifier.padding(end = 4.dp, bottom = 4.dp))
            }
        }
    }
}

/** The field's fill and edge, the same as the iOS alerts' text fields. */
@Composable
private fun fieldFill(): Color = if (Au.colors.dark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.04f)

@Composable
private fun fieldEdge(): Color = Au.colors.text.copy(alpha = if (Au.colors.dark) 0.16f else 0.2f)

/** "Membalas @user" with the quoted line and iOS's round clear button. */
@Composable
private fun ReplyPreview(m: LiveMsg, onClose: () -> Unit) {
    val c = Au.colors
    val cancel = stringResource(R.string.look_cancel)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).height(32.dp).clip(RoundedCornerShape(2.dp)).background(c.accent))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.live_chat_reply_to, m.user.username ?: m.user.name), style = Ts.caption.copy(fontWeight = FontWeight.SemiBold), color = c.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(ChatInvites.preview(m), style = Ts.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClose)
                .semantics { contentDescription = cancel },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(20.dp).clip(CircleShape).background(c.muted.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                Icon(AuIcons.Close, null, tint = if (c.dark) Color.Black else Color.White, modifier = Modifier.size(12.dp))
            }
        }
    }
}

/**
 * The send circle inside the capsule's end. The slow mode's countdown ticks here only (the rest of the bar does not
 * recompose for it); the colour fades between ready and waiting in the drawing only.
 */
@Composable
private fun SendButton(readyAt: Long, hasText: Boolean, onSend: () -> Unit, modifier: Modifier) {
    val c = Au.colors
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(readyAt) {
        now = System.currentTimeMillis()
        while (readyAt > now) {
            delay(250)
            now = System.currentTimeMillis()
        }
    }
    val left = SlowMode.secondsLeft(readyAt, now)
    val can = hasText && left == 0
    val bg by animateColorAsState(if (can) c.accent else c.text.copy(alpha = if (c.dark) 0.14f else 0.10f), tween(160), label = "liveChatSend")
    val interactions = remember { MutableInteractionSource() }
    val label = stringResource(R.string.live_chat_send)
    Box(
        modifier
            .size(32.dp)
            .pressScale(interactions)
            .clip(CircleShape)
            .drawBehind { drawRect(bg) }
            .clickable(interactions, null, enabled = can, role = Role.Button, onClick = onSend)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (left > 0) {
            Text(left.toString(), style = Ts.caption.copy(fontWeight = FontWeight.SemiBold), color = c.muted)
        } else {
            Icon(ChatIcons.SendUp, null, tint = if (can) c.onAccent else c.faint, modifier = Modifier.size(18.dp))
        }
    }
}

/** The send arrow, on the app's 24 x 24 grid (drawn here). */
private object ChatIcons {
    val SendUp: ImageVector by lazy {
        ImageVector.Builder("live_chat_send", 24.dp, 24.dp, 24f, 24f)
            .apply {
                path(stroke = SolidColor(Color.Black), strokeLineWidth = 2.6f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                    moveTo(12f, 19f)
                    lineTo(12f, 5.5f)
                    moveTo(6.5f, 11f)
                    lineTo(12f, 5.5f)
                    lineTo(17.5f, 11f)
                }
            }.build()
    }
}
