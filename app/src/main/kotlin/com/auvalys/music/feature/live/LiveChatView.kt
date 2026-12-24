package com.auvalys.music.feature.live

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.profile.PublicProfileSheet
import com.auvalys.music.feature.profile.UserAvatar
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.feature.temu.TemuCodes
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
import com.auvalys.music.ui.theme.Palette
import com.auvalys.music.ui.theme.PopType
import com.auvalys.music.ui.theme.SheetAction
import com.auvalys.music.ui.theme.pressScale
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.exp
import kotlin.math.roundToInt

private typealias ChatRow = ChatLayout.Row

/** The room around a big emoji when it is lifted out of the chat (a bubble or a card rises bare, in its own shape). */
private val LIFT_PAD = 8.dp

/** From the screen's edge to a bubble (own) or to the photo (others). */
private val GUTTER = 12.dp

/** The photo beside someone else's last bubble of a group, and the gap after it. */
private val AVATAR = 28.dp
private val AVATAR_GAP = 8.dp

/** Bubbles never reach closer than this to the far side (own: the left, others: the right). */
private val FAR_SIDE = 60.dp

/** The widest a bubble gets on a big screen. */
private val BUBBLE_MAX = 520.dp

/** Inside a bubble. */
private val BUBBLE_PAD_X = 12.dp
private val BUBBLE_PAD_Y = 7.dp

/** An invite card's width (it shrinks on a narrow screen). */
private val INVITE_WIDTH = 272.dp

/**
 * The bubble corners (round b56): 18 dp, and 5 dp on the speaker's side where a bubble touches the next one of the same
 * group, so a group reads as one stack; no tail. The eight shapes are made once.
 */
private object BubbleShapes {
    private val BIG = 18.dp
    private val SMALL = 5.dp

    private val shapes =
        Array(8) { i ->
            val mine = i and 4 != 0
            val above = i and 2 != 0
            val below = i and 1 != 0
            val top = if (above) SMALL else BIG
            val bottom = if (below) SMALL else BIG
            if (mine) {
                RoundedCornerShape(topStart = BIG, topEnd = top, bottomEnd = bottom, bottomStart = BIG)
            } else {
                RoundedCornerShape(topStart = top, topEnd = BIG, bottomEnd = BIG, bottomStart = bottom)
            }
        }

    val card = RoundedCornerShape(BIG)

    fun of(row: ChatRow): Shape =
        if (row.kind == ChatLayout.Kind.INVITE) card else shapes[(if (row.mine) 4 else 0) + (if (row.joinAbove) 2 else 0) + (if (row.joinBelow) 1 else 0)]
}

/**
 * The chat's colours, worked out once per theme (round b56). Own bubbles: the accent with its text colour (in the
 * neutral look the ink itself: a white bubble on the dark page, a black one on the light page). Someone else's: a calm
 * neutral, the raised surface on dark pages and white with a hairline on light pages; in Kaca a faint light along the
 * top edge. Quotes inside a bubble: a tinted block with a bar in the accent (on an own bubble in its text colour).
 */
@Immutable
private class ChatInk(
    val ownFill: Color,
    val ownText: Color,
    val ownSub: Color,
    val otherFill: Color,
    val otherText: Color,
    val otherSub: Color,
    val otherEdge: Color,
    val rim: Boolean,
    val ownQuote: Color,
    val ownBar: Color,
    val otherQuote: Color,
    val otherBar: Color,
    val otherQuoteName: Color,
    val flash: Color,
) {
    companion object {
        fun of(c: Palette, glass: Boolean): ChatInk {
            val dark = c.dark
            val other = if (dark) (if (glass) lerp(c.background, Color.White, 0.085f) else c.surfaceHigh) else c.surface
            return ChatInk(
                ownFill = c.accent,
                ownText = c.onAccent,
                ownSub = c.onAccent.copy(alpha = 0.74f),
                otherFill = other,
                otherText = c.text,
                otherSub = c.muted,
                otherEdge = if (dark) Color.Transparent else c.text.copy(alpha = 0.075f),
                rim = glass && dark,
                ownQuote = c.onAccent.copy(alpha = if (dark) 0.10f else 0.14f),
                ownBar = c.onAccent.copy(alpha = 0.72f),
                otherQuote = c.text.copy(alpha = if (dark) 0.07f else 0.05f),
                otherBar = c.accent,
                otherQuoteName = c.accent,
                flash = c.text.copy(alpha = if (dark) 0.22f else 0.14f),
            )
        }
    }
}

/**
 * What the chat shares with its rows without recomposing them: the message whose menu is open ([liftId], read only
 * while laying out) reports its place on the screen into [liftBox], which the menu reads while laying out; the room
 * code being joined from an invite card; the message just jumped to from a quote ([flashId], lit by [flash], both read
 * while drawing only).
 */
@Stable
private class ChatUi {
    @Volatile var liftId: String? = null
    var liftBox by mutableStateOf<MenuAnchor?>(null)
    var joining by mutableStateOf<String?>(null)
    var flashId by mutableStateOf<String?>(null)
    val flash = Animatable(0f)
}

/** What a shown message can do (null for the lifted copy in the menu, which only shows). */
private class RowActions(
    val onProfile: (String) -> Unit,
    val onJoin: (LiveInvite) -> Unit,
    val joining: () -> String?,
    val onQuote: (String) -> Unit,
    val onReply: (LiveMsg) -> Unit,
)

/** What the chat does with the server: the live channel, or the developer preview's own copy. */
internal interface ChatOps {
    suspend fun send(text: String, reply: String?): LiveResult

    suspend fun edit(id: String, text: String): LiveResult

    suspend fun invite(): LiveResult
}

private class ChannelOps(private val ch: String) : ChatOps {
    override suspend fun send(text: String, reply: String?): LiveResult = LiveChat.send(ch, text, reply)

    override suspend fun edit(id: String, text: String): LiveResult = LiveChat.edit(ch, id, text)

    override suspend fun invite(): LiveResult = LiveChat.sendInvite()
}

/** Why the chat shows a line instead of messages; [loader] = with the Auvalys loader. */
@Immutable
internal class ChatNotice(val text: String?, val loader: Boolean)

/**
 * A chat (FEATURES.md 41.6, DENGAR-BERSAMA-2.md 3.3, round b56): Obrolan umum or a room's chat. Subscribes [ch] while it
 * is shown and hands the channel to [ChatPane]. [bottom] = room under the bar.
 */
@Composable
internal fun LiveChatView(graph: AppGraph, ch: String, bottom: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    DisposableEffect(ch) {
        LiveChat.subscribe(graph, ch)
        onDispose { LiveChat.unsubscribe(ch) }
    }
    LaunchedEffect(Unit) { LiveStore.load(context) }
    val state by LiveChat.state(ch).collectAsState()
    val blocked by LiveStore.blocked.collectAsState()
    val status by LiveConnection.status.collectAsState()
    val stopped by LiveConnection.stopped.collectAsState()
    val editMin by LiveConnection.chatEditMin.collectAsState()
    val me by SocialIdentity.state.collectAsState()
    val blockedIds = remember(blocked) { blocked.mapTo(HashSet()) { it.id } }
    // one row per id (the list's keys must be unique)
    val visible = remember(state.msgs, blockedIds) { state.msgs.filter { it.user.id !in blockedIds }.distinctBy { it.id } }
    val notice =
        when {
            stopped == LiveConnection.Stop.BANNED -> ChatNotice(stringResource(R.string.live_err_banned), false)
            stopped == LiveConnection.Stop.REPLACED -> ChatNotice(stringResource(R.string.live_err_replaced), false)
            stopped == LiveConnection.Stop.NEED_ACCOUNT -> ChatNotice(stringResource(R.string.social_err_need_account), false)
            stopped == LiveConnection.Stop.UNKNOWN_COPY -> ChatNotice(stringResource(R.string.seal_short), false)
            !state.loaded && status != LiveConnection.Status.ONLINE -> ChatNotice(stringResource(R.string.live_chat_connecting), true)
            !state.loaded -> ChatNotice(null, true)
            else -> null
        }
    val ops = remember(ch) { ChannelOps(ch) }
    ChatPane(
        graph = graph,
        global = LiveChannels.isGlobal(ch),
        msgs = visible,
        notice = notice,
        reconnecting = status == LiveConnection.Status.RETRYING && state.loaded,
        readyAt = state.readyAt,
        enabled = stopped == null,
        meId = me?.id,
        meUsername = me?.username,
        admin = me?.admin == true,
        editMin = editMin,
        serverNow = LiveConnection::serverNow,
        ops = ops,
        onDeleted = { id -> LiveChat.dropLocally(ch, id) },
        bottom = bottom,
        modifier = modifier,
    )
}

/**
 * The chat itself (round b56: "bubble chat yang keren, jiwa Auvalys dan iOS"): newest at the bottom, message bubbles
 * grouped by sender (own on the right in the accent, others on the left in a calm neutral with the name above the
 * first and the photo beside the last of a group), a centred day and time line, replies quoted inside the bubble (a tap
 * jumps to the original and lights it), big emoji without a bubble, room invites as cards with "Gabung", "diedit" under
 * an edited message. A long press lifts the bubble sharp out of the blurred chat with the iOS context menu (Balas, Salin,
 * Edit for an own message within the server's window, Laporkan, Blokir; for admins Hapus pesan, Bisukan, Ban); a swipe
 * to the right replies. Below: the message bar ([Composer]) and, in Obrolan umum while the user is in a room, the "+"
 * that sends the room's invite. Everything a row needs is worked out per list change ([ChatLayout.rows]).
 */
@Composable
internal fun ChatPane(
    graph: AppGraph,
    global: Boolean,
    msgs: List<LiveMsg>,
    notice: ChatNotice?,
    reconnecting: Boolean,
    readyAt: Long,
    enabled: Boolean,
    meId: String?,
    meUsername: String?,
    admin: Boolean,
    editMin: Int?,
    serverNow: () -> Long,
    ops: ChatOps,
    onDeleted: (String) -> Unit,
    bottom: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val c = Au.colors
    val glass = Au.look.glass
    val ui = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val nav = LocalNavigator.current
    val locale = LocalConfiguration.current.locales[0]
    val ink = remember(c, glass) { ChatInk.of(c, glass) }
    val rows = remember(msgs, meId, meUsername, locale) { ChatLayout.rows(msgs, meId, meUsername, today = LocalDate.now(), locale = locale).asReversed() }
    val list = rememberLazyListState()
    val chat = remember { ChatUi() }
    val bar = remember { ComposerState() }
    var menuFor by remember { mutableStateOf<ChatRow?>(null) }
    var reportFor by remember { mutableStateOf<LiveMsg?>(null) }
    var blockFor by remember { mutableStateOf<LiveMsg?>(null) }
    var profileFor by remember { mutableStateOf<String?>(null) }
    var joinAsk by remember { mutableStateOf<LiveInvite?>(null) }

    // a new message at the bottom stays in view when the list was at the bottom; an own one always comes into view
    LaunchedEffect(msgs.lastOrNull()?.id) {
        val last = msgs.lastOrNull() ?: return@LaunchedEffect
        if (list.firstVisibleItemIndex <= 1 || last.user.id == meId) list.scrollToItem(0)
    }

    fun openRoom() {
        nav?.open(Route.Feature(LiveFeature.ROOM))
    }

    fun join(inv: LiveInvite) {
        if (chat.joining != null) return
        chat.joining = inv.code
        ui.launch {
            val r = LiveRoom.join(graph, inv.code)
            chat.joining = null
            when {
                r is LiveResult.Done -> openRoom()
                r is LiveResult.Failed && ChatInvites.gone(r.code) -> LiveChat.inviteEnded(inv.code)
                else -> liveSay(context, r)
            }
        }
    }

    // a tap on a quote: the original slides into the middle and lights up once
    fun jumpTo(id: String) {
        val index = rows.indexOfFirst { it.msg.id == id }
        if (index < 0) {
            Toasts.show(context.getString(R.string.live_chat_quote_gone))
            return
        }
        ui.launch {
            list.animateScrollToItem(index)
            val third = list.layoutInfo.viewportSize.height / 3f
            if (index > 0) list.animateScrollBy(-third)
            chat.flashId = id
            chat.flash.snapTo(0f)
            chat.flash.animateTo(1f, tween(180))
            chat.flash.animateTo(0f, tween(900))
            chat.flashId = null
        }
    }

    val actions =
        remember {
            RowActions(
                onProfile = { id -> profileFor = id },
                onJoin = { inv -> if (LiveRoom.room.value?.code == inv.code) openRoom() else joinAsk = inv },
                joining = { chat.joining },
                onQuote = { id -> jumpTo(id) },
                onReply = { m -> bar.reply(m) },
            )
        }
    val onMenu: (ChatRow, MenuAnchor?) -> Unit =
        remember {
            { row, box ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                chat.liftId = row.msg.id
                chat.liftBox = box
                menuFor = row
            }
        }

    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                notice != null -> Center(notice.text, loader = notice.loader)
                rows.isEmpty() -> Center(stringResource(R.string.live_chat_empty))
                else ->
                    LazyColumn(state = list, reverseLayout = true, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 10.dp)) {
                        items(rows, key = { it.msg.id }, contentType = { contentTypeOf(it) }) { row ->
                            MessageRow(row, ink, chat, actions, onMenu)
                        }
                    }
            }
            if (reconnecting) {
                Text(
                    stringResource(R.string.live_chat_connecting),
                    style = Ts.caption,
                    color = c.muted,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp).clip(RoundedCornerShape(50)).background(c.surfaceHigh).padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }
        Composer(
            state = bar,
            readyAt = readyAt,
            enabled = enabled,
            bottom = bottom,
            plus =
                if (global) {
                    @Composable {
                        InviteSlot(enabled = enabled) {
                            ui.launch {
                                val r = ops.invite()
                                if (r is LiveResult.Failed) Toasts.show(context.getString(ChatInvites.error(r.code, r.retryMs)))
                            }
                        }
                    }
                } else {
                    null
                },
            onSend = send@{
                if (bar.busy) return@send
                val clean = ChatText.clean(bar.field.text)
                if (clean == null) {
                    Toasts.show(context.getString(R.string.live_chat_bad_text))
                    return@send
                }
                val editing = bar.editing
                if (editing != null) {
                    // the same words: nothing to send (like iOS)
                    if (clean == editing.text) {
                        bar.endEdit()
                        return@send
                    }
                    bar.busy = true
                    ui.launch {
                        when (val r = ops.edit(editing.id, clean)) {
                            LiveResult.Done -> bar.endEdit()
                            is LiveResult.Failed -> Toasts.show(context.getString(ChatEdit.error(r.code, r.retryMs, global, editMin)))
                        }
                        bar.busy = false
                    }
                    return@send
                }
                val reply = bar.replyTo?.id
                bar.busy = true
                ui.launch {
                    when (val r = ops.send(clean, reply)) {
                        LiveResult.Done -> bar.sent()
                        is LiveResult.Failed -> Toasts.show(context.getString(LiveMessages.chat(r.code, r.retryMs, global)))
                    }
                    bar.busy = false
                }
            },
        )
    }

    menuFor?.let { row ->
        val m = row.msg
        val mine = row.mine
        val close: () -> Unit = {
            menuFor = null
            chat.liftId = null
            chat.liftBox = null
        }
        // "Edit" goes away the moment the window closes, also while the menu is open (the server's clock)
        val deadline = ChatEdit.deadline(m, editMin)
        var canEdit by remember(m.id, editMin) { mutableStateOf(ChatEdit.allowed(m, meId, editMin, serverNow())) }
        LaunchedEffect(m.id, deadline, canEdit) {
            if (canEdit && deadline != null) {
                val left = deadline - serverNow()
                if (left > 0) delay(left)
                canEdit = false
            }
        }
        AuPopupMenu(
            onDismiss = close,
            header = { MenuMessage(row, ink) },
            liftFrom = { chat.liftBox },
            liftShape = if (row.kind == ChatLayout.Kind.JUMBO) null else BubbleShapes.of(row),
        ) {
            AuMenuItem(stringResource(R.string.live_msg_reply), onClick = { close(); bar.reply(m) }, icon = ChatIcons.Reply)
            AuMenuItem(stringResource(R.string.live_msg_copy), onClick = {
                close()
                copy(context, ChatInvites.copyText(m))
                if (android.os.Build.VERSION.SDK_INT < 33) Toasts.show(context.getString(R.string.live_msg_copied))
            }, icon = AuIcons.Copy)
            if (canEdit) AuMenuItem(stringResource(R.string.live_chat_edit), onClick = { close(); bar.edit(m) }, icon = AuIcons.Edit)
            if (!mine) {
                AuMenuItem(stringResource(R.string.live_msg_report), onClick = { close(); reportFor = m }, icon = AuIcons.Warning)
                AuMenuItem(stringResource(R.string.live_msg_block, m.user.username ?: m.user.name), onClick = { close(); blockFor = m }, icon = AuIcons.EyeOff, destructive = true)
            }
            if (admin) {
                MenuSectionBreak()
                AuMenuItem(stringResource(R.string.live_msg_delete), onClick = { close(); mod(context, ui) { LiveChat.modDelete(m.id).also { r -> if (r is LiveResult.Done) onDeleted(m.id) } } }, icon = AuIcons.Trash, destructive = true)
                // admins cannot be muted or banned
                if (!mine && !m.user.admin) {
                    AuMenuItem(stringResource(R.string.live_msg_mute), onClick = { close(); mod(context, ui) { LiveChat.modMute(m.user.id, 24 * 60) } }, icon = AuIcons.VolumeOff)
                    AuMenuItem(stringResource(R.string.live_msg_ban_hour), onClick = { close(); mod(context, ui) { LiveChat.modBan(m.user.id, 60, "chat") } }, icon = AuIcons.Lock, destructive = true)
                    AuMenuItem(stringResource(R.string.live_msg_ban_day), onClick = { close(); mod(context, ui) { LiveChat.modBan(m.user.id, 24 * 60, "chat") } }, icon = AuIcons.Lock, destructive = true)
                    AuMenuItem(stringResource(R.string.live_msg_ban_perm), onClick = { close(); mod(context, ui) { LiveChat.modBan(m.user.id, 0, "chat") } }, icon = AuIcons.Lock, destructive = true)
                }
            }
        }
    }
    reportFor?.let { m ->
        val reasons =
            listOf(
                "spam" to R.string.live_report_spam,
                "kasar" to R.string.live_report_kasar,
                "judi" to R.string.live_report_judi,
                "sara" to R.string.live_report_sara,
                "pornografi" to R.string.live_report_porn,
                "lainnya" to R.string.live_report_other,
            )
        AuActionSheet(
            title = stringResource(R.string.live_report_title),
            actions =
                reasons.map { (code, label) ->
                    SheetAction(stringResource(label)) {
                        ui.launch {
                            val r = LiveChat.report(m.id, code)
                            if (r is LiveResult.Done) Toasts.show(context.getString(R.string.live_reported)) else liveSay(context, r)
                        }
                    }
                },
            onDismiss = { reportFor = null },
        )
    }
    blockFor?.let { m ->
        val who = m.user.username ?: m.user.name
        ConfirmDialog(
            title = stringResource(R.string.live_block_question, who),
            message = stringResource(R.string.live_block_message),
            confirm = stringResource(R.string.live_block),
            destructive = true,
            onConfirm = {
                ui.launch {
                    LiveChat.block(context, m.user)
                    Toasts.show(context.getString(R.string.live_blocked, who))
                }
            },
            onDismiss = { blockFor = null },
        )
    }
    joinAsk?.let { inv ->
        ConfirmDialog(
            title = stringResource(R.string.live_join_question, inv.name.ifBlank { TemuCodes.pretty(inv.code) }),
            message = stringResource(R.string.live_join_message),
            confirm = stringResource(R.string.live_join),
            onConfirm = { join(inv) },
            onDismiss = { joinAsk = null },
        )
    }
    profileFor?.let { id ->
        // the sheet asks first itself; here the block and the photo removal only run
        val user = msgs.firstOrNull { it.user.id == id }?.user
        val other = id != meId
        PublicProfileSheet(
            graph,
            id,
            onDismiss = { profileFor = null },
            onBlock =
                if (user != null && other) {
                    {
                        ui.launch {
                            LiveChat.block(context, user)
                            Toasts.show(context.getString(R.string.live_blocked, user.username ?: user.name))
                        }
                    }
                } else {
                    null
                },
            onRemovePhoto = if (admin && other) ({ ui.launch { liveSay(context, LiveChat.modAvatar(id)) } }) else null,
        )
    }

    // "Balas" and "Edit": the field takes the focus and the keyboard comes up, like iOS
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    LaunchedEffect(bar.focusTick) {
        if (bar.focusTick == 0) return@LaunchedEffect
        delay(80)
        runCatching { bar.focus.requestFocus() }
        keyboard?.show()
    }
    LaunchedEffect(bar.doneTick) {
        if (bar.doneTick == 0) return@LaunchedEffect
        focusManager.clearFocus()
        keyboard?.hide()
    }
}

private fun contentTypeOf(row: ChatRow): String =
    when (row.kind) {
        ChatLayout.Kind.INVITE -> "invite"
        ChatLayout.Kind.JUMBO -> "jumbo"
        ChatLayout.Kind.TEXT -> if (row.mine) "own" else "other"
    }

private fun mod(context: android.content.Context, scope: kotlinx.coroutines.CoroutineScope, block: suspend () -> LiveResult) {
    scope.launch {
        val r = block()
        if (r is LiveResult.Done) Toasts.show(context.getString(R.string.live_mod_done)) else liveSay(context, r)
    }
}

@Composable
private fun Center(text: String?, loader: Boolean = false) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        if (loader) BrandLoader(size = 36.dp)
        if (text != null) {
            if (loader) Spacer(Modifier.height(12.dp))
            Text(text, style = Ts.body, color = Au.colors.muted, textAlign = TextAlign.Center)
        }
    }
}

// ---------------------------------------------------------------- one message

/** The swipe of a row while it replies: [offset] px shown (read while drawing), [raw] the finger's way. */
@Stable
private class SwipeState {
    var offset by mutableFloatStateOf(0f)
    var raw = 0f
    var armed = false
}

/**
 * One message (round b56): the day and time line when due; someone else's name (and the admin shield) above
 * the first bubble of a group and the photo beside the last; the bubble, big emoji or invite card on the sender's side;
 * "diedit" under an edited one. The row follows a swipe to the right (a reply arrow grows in the space it leaves; past
 * the mark a tick, and letting go replies). The bubble notes its place on the screen while it is laid out, so the
 * long-press menu can lift it at exactly that place.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(row: ChatRow, ink: ChatInk, chat: ChatUi, actions: RowActions, onMenu: (ChatRow, MenuAnchor?) -> Unit) {
    val c = Au.colors
    val m = row.msg
    val density = LocalDensity.current
    val pad = if (row.kind == ChatLayout.Kind.JUMBO) with(density) { LIFT_PAD.roundToPx().toFloat() } else 0f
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
    val swipe = remember { SwipeState() }
    val haptic = LocalHapticFeedback.current
    val reply by rememberUpdatedState { actions.onReply(m) }
    val maxPx = with(density) { 84.dp.toPx() }
    val armPx = with(density) { 52.dp.toPx() }
    val hint = c.text
    val top =
        when {
            row.stamp != null -> 0.dp
            row.groupStart -> 10.dp
            else -> 2.dp
        }
    Column(Modifier.fillMaxWidth().padding(top = top)) {
        row.stamp?.let { StampLine(it) }
        if (!row.mine && row.groupStart) NameLine(m.user, actions, onLong)
        Box(
            Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    coroutineScope {
                        var settle: Job? = null
                        fun back() {
                            settle = launch { animate(swipe.offset, 0f, animationSpec = spring(dampingRatio = 0.82f, stiffness = 520f)) { v, _ -> swipe.offset = v } }
                        }
                        detectHorizontalDragGestures(
                            onDragStart = {
                                settle?.cancel()
                                swipe.raw = swipe.offset
                                swipe.armed = false
                            },
                            onDragEnd = {
                                val fire = swipe.armed
                                swipe.armed = false
                                back()
                                if (fire) reply()
                            },
                            onDragCancel = {
                                swipe.armed = false
                                back()
                            },
                            onHorizontalDrag = { change, dx ->
                                val raw = (swipe.raw + dx).coerceAtLeast(0f)
                                swipe.raw = raw
                                // follows the finger, slower the further it goes
                                val shown = maxPx * (1f - exp(-raw / maxPx))
                                if (shown > 0f) change.consume()
                                val armed = shown >= armPx
                                if (armed && !swipe.armed) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                swipe.armed = armed
                                swipe.offset = shown
                            },
                        )
                    }
                }
                .drawBehind {
                    // only while the row is swiped (nothing is made for rows that are not)
                    val o = swipe.offset
                    if (o > 1f) {
                        val p = (o / armPx).coerceIn(0f, 1f)
                        val r = 15.dp.toPx()
                        val cx = 14.dp.toPx() + r
                        val cy = size.height / 2f
                        val s = 0.6f + 0.4f * p
                        drawCircle(hint.copy(alpha = 0.10f * p), radius = r * s, center = Offset(cx, cy))
                        val half = 9.dp.toPx()
                        withTransform({
                            translate(cx - half * s, cy - half * s)
                            scale(s, s, Offset.Zero)
                        }) { drawPath(ReplyArrow.path(18.dp.toPx() / 24f), hint.copy(alpha = p), style = ReplyArrow.stroke(1.8.dp.toPx())) }
                    }
                },
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    // moved at placement (no layer per row)
                    .offset { IntOffset(swipe.offset.roundToInt(), 0) }
                    .padding(start = if (row.mine) FAR_SIDE else GUTTER, end = if (row.mine) GUTTER else FAR_SIDE),
                horizontalArrangement = if (row.mine) Arrangement.End else Arrangement.Start,
                verticalAlignment = Alignment.Bottom,
            ) {
                if (!row.mine) {
                    Box(Modifier.size(AVATAR)) {
                        if (row.groupEnd) {
                            Box(Modifier.clip(CircleShape).profileTap(m.user, actions, onLong)) { UserAvatar(ChatLayout.displayName(m.user), ChatPhotos.url(m.user.avatar), AVATAR, seed = m.user.id) }
                        }
                    }
                    Spacer(Modifier.width(AVATAR_GAP))
                }
                val press =
                    Modifier.combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                        onLongClick = onLong,
                    )
                when (row.kind) {
                    ChatLayout.Kind.TEXT -> Bubble(row, ink, chat, actions, onLong, Modifier.widthIn(max = BUBBLE_MAX).then(track).then(press))
                    ChatLayout.Kind.JUMBO -> Jumbo(row, Modifier.then(track).then(press))
                    ChatLayout.Kind.INVITE -> ChatInvites.of(m)?.let { InviteCard(it, ink, actions, Modifier.widthIn(max = INVITE_WIDTH).then(track).then(press)) }
                }
            }
        }
        if (m.edited != null) EditedLine(row.mine)
    }
}

/** The centred day and time line ("Hari ini 07.12"): the day a little heavier, both small and quiet. */
@Composable
private fun StampLine(s: ChatLayout.Stamp) {
    val c = Au.colors
    val day =
        when (s.day) {
            ChatLayout.Day.TODAY -> stringResource(R.string.live_chat_today)
            ChatLayout.Day.YESTERDAY -> stringResource(R.string.live_chat_yesterday)
            else -> s.date
        }
    val text =
        remember(day, s.time) {
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(day) }
                append(' ')
                append(s.time)
            }
        }
    Text(
        text,
        style = Ts.caption.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Normal),
        color = c.faint,
        textAlign = TextAlign.Center,
        maxLines = 1,
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp),
    )
}

/**
 * Someone else's name above the first bubble of a group: the display name only (the username without "@" when there is
 * no name; round b57, the owner: "just the normal name"), then the admin shield, all quiet. A tap opens the profile.
 */
@Composable
private fun NameLine(user: LiveChatUser, actions: RowActions?, onLong: (() -> Unit)?) {
    val c = Au.colors
    Row(
        Modifier.padding(start = GUTTER + AVATAR + AVATAR_GAP + BUBBLE_PAD_X, end = FAR_SIDE, bottom = 3.dp).profileTap(user, actions, onLong),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(ChatLayout.displayName(user), style = Ts.caption.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (user.admin) {
            Spacer(Modifier.width(3.dp))
            Icon(AuIcons.Security, stringResource(R.string.live_admin), tint = c.accent, modifier = Modifier.size(12.dp))
        }
    }
}

/** "diedit" under an edited message, on the sender's side. */
@Composable
private fun EditedLine(mine: Boolean) {
    Text(
        stringResource(R.string.live_chat_edited),
        style = Ts.caption.copy(fontSize = 11.sp, fontWeight = FontWeight.Normal),
        color = Au.colors.faint,
        textAlign = if (mine) TextAlign.End else TextAlign.Start,
        maxLines = 1,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, start = if (mine) FAR_SIDE else GUTTER + AVATAR + AVATAR_GAP + BUBBLE_PAD_X, end = if (mine) GUTTER + BUBBLE_PAD_X else FAR_SIDE),
    )
}

private fun displayName(u: LiveChatUser): String = ChatLayout.displayName(u)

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

/**
 * The bubble's surface in [shape]: the fill, a hairline on light pages, in Kaca on dark pages a faint light along the
 * top edge, and the light of a quote jump ([chat]'s flash, read while drawing). Made once per size.
 */
private fun Modifier.bubbleSurface(shape: Shape, fill: Color, edge: Color, rim: Boolean, flash: Color, chat: ChatUi?, id: String): Modifier =
    this.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val hair = Stroke(1.dp.toPx())
        val top = if (rim) Brush.verticalGradient(0f to Color.White.copy(alpha = 0.13f), 0.45f to Color.White.copy(alpha = 0.02f), 1f to Color.Transparent, endY = size.height) else null
        onDrawBehind {
            drawOutline(outline, fill)
            if (edge.alpha > 0f) drawOutline(outline, edge, style = hair)
            if (top != null) drawOutline(outline, top, style = hair)
            if (chat != null && chat.flashId == id) {
                val f = chat.flash.value
                if (f > 0f) drawOutline(outline, flash.copy(alpha = flash.alpha * f))
            }
        }
    }

/** A text bubble: the quote (when it replies) above the text, as wide as the wider of the two. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(row: ChatRow, ink: ChatInk, chat: ChatUi?, actions: RowActions?, onLong: (() -> Unit)?, modifier: Modifier) {
    val m = row.msg
    val mine = row.mine
    val shape = BubbleShapes.of(row)
    val type = Au.type
    val style = remember(type) { type.body.copy(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal) }
    Box(
        modifier
            .bubbleSurface(shape, if (mine) ink.ownFill else ink.otherFill, if (mine) Color.Transparent else ink.otherEdge, ink.rim, ink.flash, chat, m.id)
            .padding(horizontal = BUBBLE_PAD_X, vertical = BUBBLE_PAD_Y),
    ) {
        Layout(
            content = {
                m.reply?.let { r -> Quote(row, r, ink, Modifier.layoutId(QuoteSlot), actions, onLong) }
                Text(m.text, style = style, color = if (mine) ink.ownText else ink.otherText, modifier = Modifier.layoutId(TextSlot))
            },
        ) { measurables, cons ->
            val loose = cons.copy(minWidth = 0)
            val text = measurables.first { it.layoutId == TextSlot }.measure(loose)
            // the quote is at least as wide as the text, so its block spans the bubble
            val quote = measurables.firstOrNull { it.layoutId == QuoteSlot }?.measure(Constraints(minWidth = text.width.coerceAtMost(cons.maxWidth), maxWidth = cons.maxWidth))
            val gap = if (quote != null) 6.dp.roundToPx() else 0
            // at least the given minimum (the lifted copy is laid out at the bubble's exact width), never centred
            val w = maxOf(text.width, quote?.width ?: 0).coerceAtLeast(cons.minWidth)
            val qh = quote?.height ?: 0
            layout(w, qh + gap + text.height) {
                quote?.place(0, 0)
                text.place(0, qh + gap)
            }
        }
    }
}

private object QuoteSlot

private object TextSlot

/** The quoted message inside a bubble: a tinted block with a bar, who wrote it and one line of it. A tap jumps to it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Quote(row: ChatRow, r: LiveReply, ink: ChatInk, modifier: Modifier, actions: RowActions?, onLong: (() -> Unit)?) {
    val mine = row.mine
    val fill = if (mine) ink.ownQuote else ink.otherQuote
    val bar = if (mine) ink.ownBar else ink.otherBar
    val name = if (row.quoteMine) stringResource(R.string.live_chat_you) else row.quoteName.orEmpty()
    val tap =
        if (actions != null && r.id.isNotBlank()) {
            Modifier.combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onLongClick = onLong, onClick = { actions.onQuote(r.id) })
        } else {
            Modifier
        }
    Column(
        modifier
            .clip(QuoteShape)
            .then(tap)
            .drawBehind {
                drawRect(fill)
                drawRoundRect(bar, size = Size(3.dp.toPx(), size.height), cornerRadius = CornerRadius(1.5.dp.toPx()))
            }.padding(start = 10.dp, end = 10.dp, top = 5.dp, bottom = 6.dp),
    ) {
        if (name.isNotBlank()) {
            Text(name, style = Ts.caption.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = if (mine) ink.ownText else ink.otherQuoteName, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(ChatText.preview(r.text), style = Ts.caption.copy(fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal), color = if (mine) ink.ownSub else ink.otherSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private val QuoteShape = RoundedCornerShape(9.dp)

/** A short message of only emoji: big, without a bubble (one emoji the biggest). */
@Composable
private fun Jumbo(row: ChatRow, modifier: Modifier) {
    val size =
        when (row.emoji) {
            1 -> 46.sp
            2 -> 40.sp
            else -> 34.sp
        }
    Text(row.msg.text.trim(), fontSize = size, lineHeight = size * 1.18f, color = Au.colors.text, modifier = modifier.padding(horizontal = 2.dp))
}

/**
 * A room invite (DENGAR-BERSAMA-2.md 2.3, restyled in round b56 as a card of the bubbles' family): the song's cover,
 * "Dengar Bersama", the room's name, the song, "@host · N mendengarkan" (as it was when sent), then under a hairline
 * the iOS-style action "Gabung" in the accent; once a join said the room is gone, "Ruang sudah berakhir".
 */
@Composable
private fun InviteCard(inv: LiveInvite, ink: ChatInk, actions: RowActions?, modifier: Modifier) {
    val c = Au.colors
    val ended by LiveChat.endedInvites.collectAsState()
    val gone = inv.code in ended
    val busy = actions?.joining?.invoke() == inv.code
    Column(modifier.bubbleSurface(BubbleShapes.card, ink.otherFill, ink.otherEdge, ink.rim, ink.flash, null, "").clip(BubbleShapes.card)) {
        Row(Modifier.padding(start = 10.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(c.surfaceHigher), contentAlignment = Alignment.Center) {
                val thumb = inv.song?.thumb
                if (thumb != null) SpecCover(thumb, Modifier.fillMaxSize(), radius = 10.dp) else Icon(LiveIcons.Listen, null, tint = c.muted, modifier = Modifier.size(26.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(LiveIcons.Listen, null, tint = c.accent, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.live_title), style = Ts.caption.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = c.muted, maxLines = 1)
                }
                Spacer(Modifier.height(1.dp))
                Text(inv.name.ifBlank { stringResource(R.string.live_title) }, style = Ts.rowTitleSmall.copy(fontSize = 15.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                inv.song?.let { s ->
                    val line = listOf(s.title, s.artists.joinToString(", ")).filter { it.isNotBlank() }.joinToString(" · ")
                    if (line.isNotBlank()) Text(line, style = Ts.caption.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Normal), color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val host = inv.host.username?.let { "@$it" } ?: inv.host.name
                val line = listOfNotNull(host.takeIf { it.isNotBlank() }, pluralStringResource(R.plurals.live_chat_invite_listening, inv.members, inv.members)).joinToString(" · ")
                Text(line, style = Ts.caption.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal), color = c.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.fillMaxWidth().height(0.7.dp).background(c.line))
        JoinAction(gone, busy, enabled = actions != null) { actions?.onJoin?.invoke(inv) }
    }
}

/** The card's action row: "Gabung" (the accent, iOS alert-button style), or the quiet "Ruang sudah berakhir". */
@Composable
private fun JoinAction(gone: Boolean, busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .then(if (enabled && !gone) Modifier.clickable(interactions, null, enabled = !busy, role = Role.Button, onClick = onClick) else Modifier)
            .pressScale(interactions),
        contentAlignment = Alignment.Center,
    ) {
        if (gone) {
            Text(stringResource(R.string.live_chat_invite_ended), style = Ts.caption.copy(fontSize = 13.sp), color = c.faint, maxLines = 1)
        } else {
            Text(stringResource(R.string.live_join), style = Au.type.button.copy(fontSize = 15.sp), color = c.accent.copy(alpha = if (busy) 0.45f else 1f), maxLines = 1)
        }
    }
}

/**
 * The message in the menu. Lifted (a long press): the bubble or card itself at its own width, in its own shape, so it
 * seems to rise out of the chat (a big emoji on the menu's raised card). Inside the menu (no long press, e.g.
 * TalkBack): the name and three lines.
 */
@Composable
private fun MenuMessage(row: ChatRow, ink: ChatInk) {
    if (LocalMenuHeaderMode.current == MenuHeaderMode.LIFTED) {
        when (row.kind) {
            ChatLayout.Kind.TEXT -> Bubble(row, ink, null, null, null, Modifier.fillMaxWidth())
            ChatLayout.Kind.JUMBO -> Jumbo(row, Modifier.padding(LIFT_PAD))
            ChatLayout.Kind.INVITE -> ChatInvites.of(row.msg)?.let { InviteCard(it, ink, null, Modifier.fillMaxWidth()) }
        }
    } else {
        val c = Au.colors
        val m = row.msg
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(displayName(m.user), style = PopType.sheetHeader(), color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(ChatInvites.preview(m), style = PopType.itemSub(), color = c.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---------------------------------------------------------------- the message bar

/**
 * The message bar's state, read only by the bar (typing recomposes the bar alone): the field, the message replied to
 * or being edited (one at a time), the draft kept while editing, and the ticks that move the focus.
 */
@Stable
private class ComposerState {
    var field by mutableStateOf(TextFieldValue(""))
    var replyTo by mutableStateOf<LiveMsg?>(null)
    var editing by mutableStateOf<LiveMsg?>(null)
    var busy by mutableStateOf(false)
    var focusTick by mutableIntStateOf(0)
    var doneTick by mutableIntStateOf(0)
    val focus = FocusRequester()
    private var draft = TextFieldValue("")

    fun reply(m: LiveMsg) {
        if (editing != null) endEdit(hide = false)
        replyTo = m
        focusTick++
    }

    /** Edit: the field takes the message's words (the draft waits), the cursor at the end. */
    fun edit(m: LiveMsg) {
        if (editing == null) draft = field
        replyTo = null
        editing = m
        field = TextFieldValue(m.text, TextRange(m.text.length))
        focusTick++
    }

    /** The edit was saved or cancelled: the draft comes back. */
    fun endEdit(hide: Boolean = true) {
        editing = null
        field = draft
        draft = TextFieldValue("")
        if (hide) doneTick++
    }

    fun sent() {
        field = TextFieldValue("")
        replyTo = null
    }
}

/**
 * The message bar, like iMessage's: above it the reply preview ("Membalas @user") or the edit bar ("Edit pesan" with
 * the message's first line), each with iOS's round clear button, folding open and closed; the optional [plus] button;
 * then one rounded capsule holding the field (it grows to 4 lines) and the round button at its end: the accent with an
 * arrow (a check while editing) when there is something to send, quiet when empty, the slow mode's seconds while it
 * waits. It rides on the keyboard through the keyboard's inset at layout time (nothing recomposes while the keyboard
 * moves).
 */
@Composable
private fun Composer(state: ComposerState, readyAt: Long, enabled: Boolean, bottom: Dp, plus: (@Composable () -> Unit)?, onSend: () -> Unit) {
    val c = Au.colors
    val fill = fieldFill()
    val edge = fieldEdge()
    val shape = RoundedCornerShape(20.dp)
    val style = Au.type.body.copy(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal, color = c.text)
    val replyTo = state.replyTo
    val editing = state.editing
    // the bar stays drawn while it folds away
    val lastBar = remember { arrayOfNulls<Pair<Boolean, LiveMsg>>(1) }
    if (editing != null) lastBar[0] = true to editing else if (replyTo != null) lastBar[0] = false to replyTo
    Column(
        Modifier
            .fillMaxWidth()
            .background(c.background)
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets(bottom = bottom))),
    ) {
        Box(Modifier.fillMaxWidth().height(0.7.dp).background(c.line))
        AnimatedVisibility(
            visible = replyTo != null || editing != null,
            enter = expandVertically(tween(200)) + fadeIn(tween(160)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(120)),
        ) {
            lastBar[0]?.let { (edit, m) ->
                if (edit) {
                    BarPreview(stringResource(R.string.live_chat_editing), m.text, AuIcons.Edit) { state.endEdit() }
                } else {
                    BarPreview(stringResource(R.string.live_chat_reply_to, m.user.username ?: m.user.name), ChatInvites.preview(m), null) { state.replyTo = null }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (editing == null) plus?.invoke()
            Row(
                Modifier.weight(1f).heightIn(min = 40.dp).clip(shape).background(fill).border(1.dp, edge, shape),
                verticalAlignment = Alignment.Bottom,
            ) {
                val hint = stringResource(R.string.live_chat_hint)
                val field = state.field
                BasicTextField(
                    value = field,
                    onValueChange = { if (it.text.length <= ChatText.MAX + 20) state.field = it },
                    modifier = Modifier.weight(1f).focusRequester(state.focus).padding(start = 14.dp, end = 6.dp, top = 9.5.dp, bottom = 9.5.dp),
                    readOnly = !enabled,
                    textStyle = style,
                    cursorBrush = SolidColor(c.accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    minLines = 1,
                    maxLines = 4,
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (field.text.isEmpty()) Text(hint, style = style.copy(color = c.muted.copy(alpha = 0.7f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            inner()
                        }
                    },
                )
                SendButton(
                    readyAt = if (editing != null) 0L else readyAt,
                    hasText = enabled && field.text.isNotBlank() && !state.busy,
                    save = editing != null,
                    onSend = onSend,
                    modifier = Modifier.padding(end = 4.dp, bottom = 4.dp),
                )
            }
        }
    }
}

/** The field's fill and edge, the same as the iOS alerts' text fields. */
@Composable
private fun fieldFill(): Color = if (Au.colors.dark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.04f)

@Composable
private fun fieldEdge(): Color = Au.colors.text.copy(alpha = if (Au.colors.dark) 0.16f else 0.2f)

/** The bar above the field: an accent bar, [title] (with [icon]) and one quiet line, and iOS's round clear button. */
@Composable
private fun BarPreview(title: String, line: String, icon: ImageVector?, onClose: () -> Unit) {
    val c = Au.colors
    val cancel = stringResource(R.string.look_cancel)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).height(32.dp).clip(RoundedCornerShape(2.dp)).background(c.accent))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(icon, null, tint = c.accent, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(title, style = Ts.caption.copy(fontWeight = FontWeight.SemiBold), color = c.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(ChatText.preview(line), style = Ts.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
 * The circle inside the capsule's end: an up arrow (a check while editing, [save]). The slow mode's countdown ticks
 * here only (the rest of the bar does not recompose for it); the colour fades between ready and waiting in the drawing
 * only.
 */
@Composable
private fun SendButton(readyAt: Long, hasText: Boolean, save: Boolean, onSend: () -> Unit, modifier: Modifier) {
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
    val label = stringResource(if (save) R.string.live_chat_save_edit else R.string.live_chat_send)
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
            Icon(if (save) ChatIcons.Check else ChatIcons.SendUp, null, tint = if (can) c.onAccent else c.faint, modifier = Modifier.size(18.dp))
        }
    }
}

/** The "+" of Obrolan umum, only while the user is in a room (only this part follows the room's changes). */
@Composable
private fun InviteSlot(enabled: Boolean, onInvite: () -> Unit) {
    val room by LiveRoom.room.collectAsState()
    val r = room ?: return
    Box(Modifier.padding(bottom = 2.dp)) { InviteButton(r.name, enabled, onInvite) }
    Spacer(Modifier.width(8.dp))
}

/** "+" before the capsule: a pull-down with "Kirim undangan ruang" (the room's name under it). */
@Composable
private fun InviteButton(roomName: String, enabled: Boolean, onInvite: () -> Unit) {
    val c = Au.colors
    var open by remember { mutableStateOf(false) }
    val interactions = remember { MutableInteractionSource() }
    val label = stringResource(R.string.live_invite)
    Box {
        Box(
            Modifier
                .size(36.dp)
                .pressScale(interactions)
                .clip(CircleShape)
                .background(fieldFill())
                .border(1.dp, fieldEdge(), CircleShape)
                .clickable(interactions, null, enabled = enabled, role = Role.Button) { open = true }
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { Icon(AuIcons.Add, null, tint = c.text, modifier = Modifier.size(20.dp)) }
        AuPullDown(open, { open = false }) {
            AuMenuItem(
                stringResource(R.string.live_chat_invite_send),
                onClick = {
                    open = false
                    onInvite()
                },
                icon = LiveIcons.Listen,
                subtitle = roomName,
            )
        }
    }
}

/**
 * The reply arrow drawn beside a row being swiped: [ChatIcons.Reply]'s strokes as one path ([k] px per grid unit) and
 * its stroke, made once and shared by every row (drawing runs on the main thread only).
 */
private object ReplyArrow {
    private var k = 0f
    private var made: Path? = null
    private var width = 0f
    private var line: Stroke? = null

    fun path(k: Float): Path {
        made?.let { if (this.k == k) return it }
        this.k = k
        return Path().apply {
            moveTo(9.5f * k, 6f * k)
            lineTo(4f * k, 11.5f * k)
            lineTo(9.5f * k, 17f * k)
            moveTo(4f * k, 11.5f * k)
            lineTo(14f * k, 11.5f * k)
            cubicTo(17.3f * k, 11.5f * k, 20f * k, 14.2f * k, 20f * k, 17.5f * k)
            lineTo(20f * k, 19f * k)
        }.also { made = it }
    }

    fun stroke(w: Float): Stroke {
        line?.let { if (width == w) return it }
        width = w
        return Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round).also { line = it }
    }
}

/** The chat's own glyphs on the app's 24 x 24 grid (drawn here): send, save and reply. */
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

    val Check: ImageVector by lazy {
        ImageVector.Builder("live_chat_save", 24.dp, 24.dp, 24f, 24f)
            .apply {
                path(stroke = SolidColor(Color.Black), strokeLineWidth = 2.6f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                    moveTo(5.5f, 12.5f)
                    lineTo(10f, 17f)
                    lineTo(18.5f, 7.5f)
                }
            }.build()
    }

    val Reply: ImageVector by lazy {
        ImageVector.Builder("live_chat_reply", 24.dp, 24.dp, 24f, 24f)
            .apply {
                path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                    moveTo(9.5f, 6f)
                    lineTo(4f, 11.5f)
                    lineTo(9.5f, 17f)
                    moveTo(4f, 11.5f)
                    lineTo(14f, 11.5f)
                    curveTo(17.3f, 11.5f, 20f, 14.2f, 20f, 17.5f)
                    lineTo(20f, 19f)
                }
            }.build()
    }
}
