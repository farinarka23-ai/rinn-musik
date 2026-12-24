package com.auvalys.music.feature.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.feature.profile.UserAvatar
import com.auvalys.music.ui.components.SpecCover
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.joinArtists
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuActionSheet
import com.auvalys.music.ui.theme.AuMenuSheet
import com.auvalys.music.ui.theme.AuShape
import com.auvalys.music.ui.theme.GlassKind
import com.auvalys.music.ui.theme.SheetAction
import com.auvalys.music.ui.theme.glass
import com.auvalys.music.ui.theme.pressScale

/*
 * The room's song requests, "Permintaan" (DENGAR-BERSAMA-2.md 2.4 and 3.2; the protocol and the code still say
 * "suggestion"): songs members asked for wait here. Whoever decides (the host, or everyone when everyone may control)
 * takes one ("Tambah": "Putar berikutnya" / "Tambah ke antrean", both into the room's block right after the playing song)
 * or declines it ("Tolak"); a member sees their own as "Menunggu" and gets a short note when it was decided. A new one is
 * told wherever the host is ([LiveNotice]). Tester round b56: each row shows the cover, the title, the artist and who
 * asked (photo and name) and the section sits at the top of "Berikutnya". Round b57 (the owner: "move the requests menu,
 * not above the chat, it makes the chat space narrow"): on the room screen whoever decides has a round "Permintaan"
 * button with the count ([RequestsBadge]) that opens [UsulanSheet]; the list no longer takes the chat's room. A member
 * finds their own waiting requests at the top of "Berikutnya" and their count in "Minta lagu" ([RequestQuotaLine]).
 */

/** What this user sees of the list: all of it when they decide, else only their own. */
internal fun usulanFor(items: List<LiveSuggestion>, decide: Boolean, meId: String?): List<LiveSuggestion> =
    if (decide) items else items.filter { meId != null && it.by.id == meId }

/**
 * The section on the room screen (and at the top of "Berikutnya"): "Permintaan" with its count, the first [max] songs and
 * "Lihat semua" for the rest. [showEmpty] = the host's section stays with "Belum ada permintaan" while nothing waits, so
 * the place is known before the first request. [highlight] (0..1, read while drawing) lights it up when a new request
 * came while the screen shows.
 */
@Composable
internal fun Usulan(
    items: List<LiveSuggestion>,
    decide: Boolean,
    meId: String?,
    max: Int,
    onAll: () -> Unit,
    onAdd: (LiveSuggestion) -> Unit,
    onDecline: (LiveSuggestion) -> Unit,
    highlight: () -> Float = { 0f },
    showEmpty: Boolean = false,
) {
    val shown = usulanFor(items, decide, meId)
    if (shown.isEmpty() && !showEmpty) return
    val c = Au.colors
    val glow = c.accent
    Column(
        Modifier.fillMaxWidth().drawBehind {
            val h = highlight()
            if (h > 0f) drawRect(glow.copy(alpha = 0.12f * h))
        },
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(start = 20.dp, end = 12.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.live_usulan_title), style = Ts.rowTitleSmall, color = c.text)
            if (shown.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                CountBadge(shown.size)
            }
            Spacer(Modifier.weight(1f))
            if (shown.size > max) {
                Text(
                    stringResource(R.string.live_usulan_all),
                    style = Ts.secondary,
                    color = c.accent,
                    modifier = Modifier.clip(AuShape.Pill).clickable(onClick = onAll).padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
        if (shown.isEmpty()) {
            Text(stringResource(R.string.live_usulan_empty), style = Ts.secondary, color = c.muted, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp))
        } else {
            shown.take(max).forEach { s -> UsulanRow(s, decide, onAdd, onDecline) }
        }
    }
}

/** The accent count pill of the "Permintaan" title. */
@Composable
private fun CountBadge(n: Int) {
    val c = Au.colors
    Box(Modifier.heightIn(min = 20.dp).widthIn(min = 20.dp).clip(AuShape.Pill).background(c.accent).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
        Text(n.toString(), style = Ts.caption, color = c.onAccent, textAlign = TextAlign.Center, maxLines = 1)
    }
}

/**
 * The small accent count on the room screen's round "Permintaan" button (on its top-right corner, like an iOS badge;
 * nothing at 0). [glow] (0..1, read while drawing) swells it when a new request comes while the room screen shows.
 */
@Composable
internal fun RequestsBadge(count: Int, glow: () -> Float, modifier: Modifier = Modifier) {
    if (count <= 0) return
    val c = Au.colors
    val ring = c.background
    Box(
        modifier
            .graphicsLayer {
                val g = glow()
                scaleX = 1f + 0.22f * g
                scaleY = 1f + 0.22f * g
            }
            .heightIn(min = 20.dp)
            .widthIn(min = 20.dp)
            .drawBehind { drawRoundRect(ring, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2f + 2.dp.toPx()), topLeft = androidx.compose.ui.geometry.Offset(-2.dp.toPx(), -2.dp.toPx()), size = androidx.compose.ui.geometry.Size(size.width + 4.dp.toPx(), size.height + 4.dp.toPx())) }
            .clip(AuShape.Pill)
            .background(c.accent)
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (count > 99) "99+" else count.toString(), style = Ts.caption, color = c.onAccent, textAlign = TextAlign.Center, maxLines = 1)
    }
}

/**
 * One request: the cover, the title, the artist and who asked (photo and name); a round "Tolak" (x) and "Tambah" for
 * whoever decides (a tap on the row is "Tambah" too), or "Menunggu" on the member's own.
 */
@Composable
internal fun UsulanRow(s: LiveSuggestion, decide: Boolean, onAdd: (LiveSuggestion) -> Unit, onDecline: (LiveSuggestion) -> Unit) {
    val c = Au.colors
    // the name people know (round b57: names, not @usernames), the username only when there is no name
    val who = s.by.name.trim().ifBlank { s.by.username?.let { "@$it" }.orEmpty() }
    val artists = joinArtists(s.song.artists)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .then(if (decide) Modifier.clickable { onAdd(s) } else Modifier)
            .padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).background(c.surfaceHigh)) {
            if (s.song.thumb != null) SpecCover(s.song.thumb, Modifier.matchParentSize(), radius = 10.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // the title wraps to a second line instead of being cut
            Text(s.song.title, style = Ts.rowTitle, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (artists.isNotBlank()) Text(artists, style = Ts.secondary, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // who asked; the member's own rows need no name
            if (decide && who.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    UserAvatar(s.by.name.ifBlank { s.by.username.orEmpty() }, s.by.avatar, 16.dp, seed = s.by.id.ifBlank { null })
                    Spacer(Modifier.width(5.dp))
                    Text(who, style = Ts.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        if (decide) {
            val decline = stringResource(R.string.live_usulan_decline)
            val declineTaps = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .size(34.dp)
                    .pressScale(declineTaps)
                    .glass(AuShape.Pill, GlassKind.CONTROL)
                    .clip(AuShape.Pill)
                    .clickable(declineTaps, null, role = Role.Button, onClickLabel = decline) { onDecline(s) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(AuIcons.Close, decline, tint = c.text, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(8.dp))
            val addTaps = remember { MutableInteractionSource() }
            val add = stringResource(R.string.live_suggestion_add)
            // a narrow screen or a large font (round b57: titles were cut at 360 dp and font 1.3): a round accent "+"
            val compact = LocalConfiguration.current.let { it.screenWidthDp / it.fontScale.coerceAtLeast(0.5f) < COMPACT_DP }
            Box(
                Modifier
                    .then(if (compact) Modifier.size(34.dp) else Modifier.height(34.dp))
                    .pressScale(addTaps)
                    .clip(AuShape.Pill)
                    .background(c.accent)
                    .clickable(addTaps, null, role = Role.Button, onClickLabel = add) { onAdd(s) }
                    .then(if (compact) Modifier else Modifier.padding(horizontal = 14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (compact) {
                    Icon(AuIcons.Add, add, tint = c.onAccent, modifier = Modifier.size(18.dp))
                } else {
                    Text(add, style = Au.type.button, color = c.onAccent, maxLines = 1)
                }
            }
        } else {
            Text(stringResource(R.string.live_usulan_pending), style = Ts.secondary, color = c.muted, modifier = Modifier.padding(end = 6.dp))
        }
    }
}

/** Below this width per font scale (dp) a request's "Tambah" is a round "+" (360 dp at font 1.3 is 277). */
private const val COMPACT_DP = 330

/** "Diminta @username": who requested a song (a small photo and muted text), under its title in the room's lists. */
@Composable
internal fun RequesterLine(by: LiveSuggestionBy, modifier: Modifier = Modifier) {
    val c = Au.colors
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        UserAvatar(by.name.ifBlank { by.username.orEmpty() }, by.avatar, 14.dp, seed = by.id.ifBlank { null })
        Spacer(Modifier.width(5.dp))
        Text(stringResource(R.string.live_b56_requested_by, LiveRequester.label(by)), style = Ts.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * "Permintaan": every request this user sees, in a sheet (the room screen's "Permintaan" button, "Lihat semua" in
 * "Berikutnya", "Lihat" on the notice): the title with the count, then each request with "Tolak" and "Tambah".
 */
@Composable
internal fun UsulanSheet(decide: Boolean, meId: String?, onAdd: (LiveSuggestion) -> Unit, onDecline: (LiveSuggestion) -> Unit, onDismiss: () -> Unit) {
    val all by LiveRoom.suggestions.collectAsState()
    val shown = usulanFor(all, decide, meId)
    AuMenuSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 16.dp)) {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.live_usulan_title), style = Ts.section, color = Au.colors.text)
                if (shown.isNotEmpty()) {
                    Spacer(Modifier.width(10.dp))
                    CountBadge(shown.size)
                }
            }
            Spacer(Modifier.heightIn(min = 8.dp))
            if (shown.isEmpty()) {
                Text(stringResource(R.string.live_usulan_empty), style = Ts.secondary, color = Au.colors.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            } else {
                shown.forEach { s -> UsulanRow(s, decide, onAdd, onDecline) }
            }
        }
    }
}

/** "Tambah": right after the playing song, or after the songs added in the room before it (not the end of the queue). */
@Composable
internal fun AddChoiceSheet(s: LiveSuggestion, onChoice: (next: Boolean) -> Unit, onDismiss: () -> Unit) {
    AuActionSheet(
        title = s.song.title,
        actions =
            listOf(
                SheetAction(stringResource(R.string.play_next)) { onChoice(true) },
                SheetAction(stringResource(R.string.add_to_queue)) { onChoice(false) },
            ),
        onDismiss = onDismiss,
    )
}

/** The room screen's "Permintaan" button: a tray with a note coming in (requests that wait), on the 24 grid, 1.9 stroke. */
internal val RequestsIcon: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    val ink = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black)
    androidx.compose.ui.graphics.vector.ImageVector.Builder("live_requests", 24.dp, 24.dp, 24f, 24f).apply {
        // the note: a filled head, its stem and a short flag
        addPath(
            androidx.compose.ui.graphics.vector.PathBuilder().apply {
                moveTo(10.4f, 8f)
                arcToRelative(2.1f, 2.1f, 0f, true, true, 0f, 4.2f)
                arcToRelative(2.1f, 2.1f, 0f, true, true, 0f, -4.2f)
                close()
            }.nodes,
            fill = ink,
        )
        addPath(
            androidx.compose.ui.graphics.vector.PathBuilder().apply {
                moveTo(12.5f, 10.1f)
                verticalLineTo(3.6f)
                curveTo(14.1f, 4f, 15.5f, 4.8f, 16.1f, 6.2f)
                // the tray
                moveTo(3.8f, 13.4f)
                horizontalLineTo(8.1f)
                lineTo(9.5f, 15.6f)
                horizontalLineTo(14.5f)
                lineTo(15.9f, 13.4f)
                horizontalLineTo(20.2f)
                moveTo(3.8f, 13.4f)
                verticalLineTo(17.9f)
                quadTo(3.8f, 20.1f, 6f, 20.1f)
                horizontalLineTo(18f)
                quadTo(20.2f, 20.1f, 20.2f, 17.9f)
                verticalLineTo(13.4f)
            }.nodes,
            stroke = ink,
            strokeLineWidth = 1.9f,
            strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
            strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
        )
    }.build()
}
