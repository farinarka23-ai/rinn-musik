package com.auvalys.music.feature.live

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.profile.PublicProfileSheet
import com.auvalys.music.feature.profile.UserAvatar
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.LocalNavigator
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuActionSheet
import com.auvalys.music.ui.theme.AuMenuSheet
import com.auvalys.music.ui.theme.GlassKind
import com.auvalys.music.ui.theme.SheetAction
import com.auvalys.music.ui.theme.glass
import com.auvalys.music.ui.theme.popPress
import com.auvalys.music.ui.theme.pressScale

/**
 * The rules of the room's member strip and list (round b57, the owner on beta-56: "make the members tappable to see
 * their profile; with dozens of members they must not fill the space; a way to see them all when more than the screen
 * shows; when the screen fits 6 and there are 6, no see-all"). Pure, unit tested (LiveMembersTest).
 */
internal object LiveMemberRules {
    /** The narrowest place one member takes in the strip: the 44 dp photo and a little air on both sides. */
    val SLOT_MIN: Dp = 54.dp

    /** How many places of at least [SLOT_MIN] one row of [width] holds (always at least one). */
    fun capacity(width: Dp, slotMin: Dp = SLOT_MIN): Int = if (slotMin.value <= 0f) 1 else (width.value / slotMin.value).toInt().coerceAtLeast(1)

    /** What the strip shows: the first [shown] members, then a "+[more]" circle (0 = everyone fits, no "see all"). */
    @Immutable
    data class Plan(val shown: Int, val more: Int)

    /**
     * Everyone when everyone fits (also exactly: 6 places and 6 members show all 6, no "+N"); otherwise the places
     * minus one, and the last place is "+N" for the rest (N is always 2 or more: a "+1" would take the place of the one
     * member it stands for).
     */
    fun plan(total: Int, capacity: Int): Plan =
        when {
            total <= 0 -> Plan(0, 0)
            total <= capacity -> Plan(total, 0)
            capacity <= 1 -> Plan(0, total)
            else -> Plan(capacity - 1, total - (capacity - 1))
        }

    /** The host first, then whoever controls the music now ([controller]), then the rest in join order. */
    fun order(members: List<LiveMember>, host: String, controller: String?): List<LiveMember> {
        val joined = members.sortedWith(compareBy<LiveMember>({ it.joinedAt }, { it.id }))
        val first = joined.firstOrNull { it.id == host }
        val second = controller?.takeIf { it != host }?.let { id -> joined.firstOrNull { it.id == id } }
        if (first == null && second == null) return joined
        val out = ArrayList<LiveMember>(joined.size)
        first?.let(out::add)
        second?.let(out::add)
        for (m in joined) if (m !== first && m !== second) out += m
        return out
    }

    /**
     * The name under a photo: the first word of the display name ("Bagas Saputra" -> "Bagas"), two words when the first
     * is only an initial or a title ("M. Rizky", "Dr Ani"); the username without "@" when there is no name.
     */
    fun shortName(m: LiveMember): String {
        val words = m.name.trim().split(WHITESPACE).filter { it.isNotEmpty() }
        if (words.isEmpty()) return m.username.orEmpty().removePrefix("@")
        val first = words[0]
        return if (first.trimEnd('.').length <= 2 && words.size > 1) first + " " + words[1] else first
    }

    /** The full name for the list and for screen readers ("@username" only when there is no name). */
    fun fullName(m: LiveMember): String = m.name.trim().ifEmpty { m.username?.let { "@$it" }.orEmpty() }

    private val WHITESPACE = Regex("\\s+")
}

/**
 * Who controls the music now when everyone may ("Semua boleh mengatur musik"): the member (not the host) whose change
 * the room played last. The host's phone sends the playback every 10 s anyway, so a frame of the host takes the role
 * back only when it brings another song (the host skipped, picked a song, or the song ended there). Only the host
 * controls when the room says so; a member who left loses the role. Fed with every playback frame ([LiveRoom]).
 */
internal class ControlWatch {
    private var roomId: String? = null
    private var lastSong: String? = null
    var controller: String? = null
        private set

    /** A new [play] of [room] (null = only the room changed: settings, members). Returns [controller]. */
    fun update(room: LiveRoomInfo?, play: LivePlay?): String? {
        if (room == null) {
            reset()
            return null
        }
        if (room.id != roomId) {
            reset()
            roomId = room.id
        }
        if (play != null) {
            val by = play.by
            val song = play.song?.id
            if (by != null && room.controlAll) {
                if (by != room.host) controller = by else if (song != lastSong) controller = null
            }
            lastSong = song
        }
        if (!room.controlAll) controller = null
        val c = controller
        if (c != null && room.members.none { it.id == c }) controller = null
        return controller
    }

    fun reset() {
        roomId = null
        lastSong = null
        controller = null
    }
}

private val PhotoSize = 44.dp

/** The name labels shrink to this size (whatever the system font size) before a long name is cut at its end. */
private const val LABEL_MIN_SP = 9f

/**
 * The room's members (round b57): ONE row that fits the screen's width, as many as fit
 * ([LiveMemberRules.capacity]): the host first (with the crown), then whoever controls the music (a small accent
 * mark), then the rest in join order; each with the photo (or the letter) and the short name, the user's own as
 * "Kamu". When everyone fits, everyone shows and nothing else; when not, the last place is a "+N" circle that opens
 * "Anggota" (every member). A tap on a member opens the public profile; the host's long press (or the "..." in the
 * list) offers "Buka profil" and "Keluarkan" ([onKick]: the screen asks first). Nothing scrolls sideways any more.
 */
@Composable
internal fun LiveMembers(graph: AppGraph, room: LiveRoomInfo, onKick: ((LiveMember) -> Unit)?) {
    val controller by LiveRoom.controller.collectAsState()
    val me = LiveRoom.myId
    val ordered = remember(room.members, room.host, controller) { LiveMemberRules.order(room.members, room.host, controller) }
    var profileFor by remember { mutableStateOf<String?>(null) }
    var all by remember { mutableStateOf(false) }
    var actionsFor by remember { mutableStateOf<LiveMember?>(null) }
    val kick = onKick
    val actions: ((LiveMember) -> Unit)? = if (kick != null) ({ m -> if (m.id != me) actionsFor = m }) else null

    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        val capacity = LiveMemberRules.capacity(maxWidth)
        val plan = LiveMemberRules.plan(ordered.size, capacity)
        val slot = maxWidth / capacity
        Row {
            for (i in 0 until plan.shown) {
                val m = ordered[i]
                key(m.id) {
                    MemberSlot(
                        m,
                        slot,
                        host = m.id == room.host,
                        controls = m.id == controller,
                        you = m.id == me,
                        onTap = { profileFor = m.id },
                        onHold = actions?.takeIf { m.id != me }?.let { a -> { a(m) } },
                    )
                }
            }
            if (plan.more > 0) MoreSlot(plan.more, slot) { all = true }
        }
    }

    if (all) {
        MembersSheet(
            ordered,
            host = room.host,
            controller = controller,
            me = me,
            onProfile = { profileFor = it.id },
            onActions = actions,
            onDismiss = { all = false },
        )
    }
    actionsFor?.let { m ->
        AuActionSheet(
            title = LiveMemberRules.fullName(m),
            actions =
                listOf(
                    SheetAction(stringResource(R.string.live_chat_open_profile)) { profileFor = m.id },
                    SheetAction(stringResource(R.string.live_kick), destructive = true) { kick?.invoke(m) },
                ),
            onDismiss = { actionsFor = null },
        )
    }
    profileFor?.let { id -> PublicProfileSheet(graph, id, onDismiss = { profileFor = null }) }
    // the profile can open another page ("Ubah profil"): the sheets close with the room screen they were opened on
    val nav = LocalNavigator.current
    val page = remember { nav?.current }
    val left = nav != null && nav.current !== page
    LaunchedEffect(left) {
        if (left) {
            all = false
            profileFor = null
            actionsFor = null
        }
    }
}

/** One member in the strip: the photo with the crown or the control mark, the short name fitted to one line. */
@Composable
private fun MemberSlot(m: LiveMember, slot: Dp, host: Boolean, controls: Boolean, you: Boolean, onTap: () -> Unit, onHold: (() -> Unit)?) {
    val c = Au.colors
    val taps = remember { MutableInteractionSource() }
    val name = if (you) stringResource(R.string.live_b57_you) else LiveMemberRules.shortName(m)
    val full = LiveMemberRules.fullName(m)
    val roleText =
        when {
            host -> stringResource(R.string.live_host_label)
            controls -> stringResource(R.string.live_b57_role_control)
            else -> null
        }
    val spoken = listOfNotNull(if (you) stringResource(R.string.live_b57_member_you, full) else full, roleText).joinToString(", ")
    val open = stringResource(R.string.live_chat_open_profile)
    val more = stringResource(R.string.library_more)
    Column(
        Modifier
            .width(slot)
            .clearAndSetSemantics {
                contentDescription = spoken
                role = Role.Button
                onClick(open) {
                    onTap()
                    true
                }
                if (onHold != null) {
                    onLongClick(more) {
                        onHold()
                        true
                    }
                }
            }
            .combinedClickable(taps, null, onLongClick = onHold, onClick = onTap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.pressScale(taps, ios = 0.9f)) {
            UserAvatar(LiveMemberRules.fullName(m), m.avatar, PhotoSize, seed = m.id)
            if (host) {
                Icon(
                    LiveIcons.Crown,
                    null,
                    tint = c.text,
                    modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-6).dp).size(16.dp).graphicsLayer { rotationZ = 18f },
                )
            } else if (controls) {
                ControlMark(Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp))
            }
        }
        Spacer(Modifier.height(4.dp))
        FittedName(name, Modifier.padding(horizontal = 2.dp))
    }
}

/** The small accent disc with the Dengar Bersama mark on the photo of whoever controls the music (not the host). */
@Composable
private fun ControlMark(modifier: Modifier) {
    val c = Au.colors
    Box(modifier.size(18.dp).background(c.background, CircleShape).padding(2.dp).background(c.accent, CircleShape), contentAlignment = Alignment.Center) {
        Icon(LiveIcons.Listen, null, tint = c.onAccent, modifier = Modifier.size(9.dp))
    }
}

/**
 * A name on one line that fits its place: it shrinks step by step from the caption size down to 9 sp (also with a
 * large system font, where the place does not grow) and is only cut at its end when even that is too wide.
 */
@Composable
private fun FittedName(text: String, modifier: Modifier = Modifier) {
    val c = Au.colors
    val style = Ts.caption
    val scale = LocalDensity.current.fontScale
    val max = style.fontSize
    val auto = remember(max, scale) { TextAutoSize.StepBased(minFontSize = (LABEL_MIN_SP / scale).coerceAtMost(max.value).sp, maxFontSize = max, stepSize = 0.5.sp) }
    BasicText(
        text,
        style = style.copy(color = c.muted, textAlign = TextAlign.Center),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        autoSize = auto,
        modifier = modifier.fillMaxWidth(),
    )
}

/** The last place of a full strip: "+N" in a round glass button, "lainnya" under it; opens every member. */
@Composable
private fun MoreSlot(more: Int, slot: Dp, onTap: () -> Unit) {
    val c = Au.colors
    val taps = remember { MutableInteractionSource() }
    val spoken = stringResource(R.string.live_b57_members_all)
    Column(
        Modifier
            .width(slot)
            .clearAndSetSemantics {
                contentDescription = spoken
                role = Role.Button
                onClick {
                    onTap()
                    true
                }
            }
            .combinedClickable(taps, null, onClick = onTap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(PhotoSize).pressScale(taps, ios = 0.9f).glass(CircleShape, GlassKind.CONTROL),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                "+$more",
                style = Ts.rowTitleSmall.copy(color = c.text, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                maxLines = 1,
                softWrap = false,
                autoSize = remember { TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 15.sp, stepSize = 0.5.sp) },
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        FittedName(stringResource(R.string.live_b57_members_more), Modifier.padding(horizontal = 2.dp))
    }
}

/**
 * "Anggota": every member of the room in an iOS sheet (lazy, stable keys: smooth with 50 on a weak phone), in the
 * strip's order; the photo, the full name ("(kamu)" for the user) and a quiet role line ("Host", "Mengatur musik").
 * A tap opens the profile over the sheet; for the host the "..." of each other member (or a long press) offers "Buka
 * profil" and "Keluarkan".
 */
@Composable
private fun MembersSheet(
    members: List<LiveMember>,
    host: String,
    controller: String?,
    me: String?,
    onProfile: (LiveMember) -> Unit,
    onActions: ((LiveMember) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val c = Au.colors
    AuMenuSheet(onDismiss = onDismiss, scrollable = false) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.live_b57_members_title), style = Ts.section, color = c.text, maxLines = 1, modifier = Modifier.weight(1f))
            Text(pluralStringResource(R.plurals.live_listeners, members.size, members.size), style = Ts.secondary, color = c.muted, maxLines = 1)
        }
        MemberList(members, host, controller, me, onProfile, onActions)
    }
}

@Composable
private fun ColumnScope.MemberList(
    members: List<LiveMember>,
    host: String,
    controller: String?,
    me: String?,
    onProfile: (LiveMember) -> Unit,
    onActions: ((LiveMember) -> Unit)?,
) {
    val roleHost = stringResource(R.string.live_host_label)
    val roleControl = stringResource(R.string.live_b57_role_control)
    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(bottom = 16.dp)) {
        items(members, key = { it.id }, contentType = { 0 }) { m ->
            val role =
                when (m.id) {
                    host -> roleHost
                    controller -> roleControl
                    else -> null
                }
            MemberRow(m, role, you = m.id == me, host = m.id == host, onClick = { onProfile(m) }, onActions = onActions?.takeIf { m.id != me }?.let { a -> { a(m) } })
        }
    }
}

/** One row of "Anggota": 40 dp photo, the name (two lines at most, never cut while it fits), the role line, "...". */
@Composable
private fun MemberRow(m: LiveMember, role: String?, you: Boolean, host: Boolean, onClick: () -> Unit, onActions: (() -> Unit)?) {
    val c = Au.colors
    val taps = remember { MutableInteractionSource() }
    val full = LiveMemberRules.fullName(m)
    val name = if (you) stringResource(R.string.live_b57_member_you, full) else full
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .popPress(taps)
            .combinedClickable(taps, null, role = Role.Button, onClickLabel = stringResource(R.string.live_chat_open_profile), onLongClick = onActions, onClick = onClick)
            .padding(start = 20.dp, end = if (onActions != null) 8.dp else 20.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            UserAvatar(full, m.avatar, 40.dp, seed = m.id)
            if (host) {
                Icon(
                    LiveIcons.Crown,
                    null,
                    tint = c.text,
                    modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-5).dp).size(14.dp).graphicsLayer { rotationZ = 18f },
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = Ts.rowTitle, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (role != null) Text(role, style = Ts.secondary, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onActions != null) {
            IconButton(onClick = onActions, modifier = Modifier.size(44.dp)) {
                Icon(AuIcons.MoreHoriz, stringResource(R.string.library_more), tint = c.muted, modifier = Modifier.size(20.dp))
            }
        }
    }
}
