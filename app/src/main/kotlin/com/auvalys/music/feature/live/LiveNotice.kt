package com.auvalys.music.feature.live

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.auvalys.music.R
import com.auvalys.music.feature.profile.UserAvatar
import com.auvalys.music.ui.components.SpecCover
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.IosPop
import com.auvalys.music.ui.theme.PopMotion
import com.auvalys.music.ui.theme.hairlineDp
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Which suggestions are new for the host's notice (tester round b56: "I don't know where other users' song requests go
 * on the host's side"). Nothing for the list that comes with creating or joining a room (or a reconnect to the same room:
 * its ids were seen), nothing twice for one id, nothing for the user's own, and nothing while this phone cannot decide
 * (the ids still count as seen, so taking over as host later stays quiet). Pure, tested; [LiveRoom] feeds it.
 */
internal class UsulanWatch {
    private var room: String? = null
    private val seen = LinkedHashSet<String>()

    /** The room's list now ([roomId] null = no room); returns the suggestions to tell about. */
    @Synchronized
    fun update(roomId: String?, items: List<LiveSuggestion>, decide: Boolean, me: String?): List<LiveSuggestion> {
        if (roomId == null) {
            room = null
            seen.clear()
            return emptyList()
        }
        if (roomId != room) {
            room = roomId
            seen.clear()
            items.forEach { seen += it.id }
            return emptyList()
        }
        val fresh = items.filter { it.id !in seen && (me == null || it.by.id != me) }
        items.forEach { seen += it.id }
        // ids never come back (the server's are unique, local ones count up): the oldest can go
        while (seen.size > MAX_SEEN) seen.remove(seen.first())
        return if (decide) fresh else emptyList()
    }

    companion object {
        const val MAX_SEEN = 200
    }
}

/**
 * The host's notice for new requests: wherever the user is in the app, a card slides down from the status bar
 * ([LiveNoticeHost]) and says who asked for what; a tap opens the room and its "Permintaan" sheet; while the room screen
 * itself shows, its "Permintaan" section lights up briefly instead. Suggestions that come while the app is in the
 * background wait and are told when it is back (if they still wait). No system notification: the app has no
 * notification channel for social things (only downloads, recognition and updates).
 */
internal object LiveNotice {
    private val pending = MutableStateFlow<List<LiveSuggestion>>(emptyList())

    /** New suggestions not told yet. */
    val waiting: StateFlow<List<LiveSuggestion>> = pending

    /** The room screen is composed as the page on top (the root host knows whether the player covers it). */
    @Volatile var roomOnScreen = false

    private val _flash = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** The room screen lights up its "Usulan" section. */
    val flash: SharedFlow<Unit> = _flash

    private val _openUsulan = MutableStateFlow(false)

    /** "Lihat": the room screen opens its "Usulan" sheet (the room is a single screen, so this does not go in its args). */
    val openUsulan: StateFlow<Boolean> = _openUsulan

    fun add(fresh: List<LiveSuggestion>) {
        if (fresh.isEmpty()) return
        pending.update { (it + fresh).takeLast(LiveRoom.MAX_SUGGESTIONS) }
    }

    fun take(): List<LiveSuggestion> = pending.getAndUpdate { emptyList() }

    fun clear() {
        pending.value = emptyList()
    }

    fun requestUsulan() {
        _openUsulan.value = true
    }

    fun usulanOpened() {
        _openUsulan.value = false
    }

    internal fun flashNow() {
        _flash.tryEmit(Unit)
    }

    /** What the banner says: who suggested which song, or how many came at once. */
    fun text(context: android.content.Context, items: List<LiveSuggestion>): String {
        if (items.size > 1) return context.resources.getQuantityString(R.plurals.live_b56_notice_many, items.size, items.size)
        val s = items.first()
        // the name people know (round b57), the @username only without one
        val who = LiveRequester.label(s.by).ifBlank { context.getString(R.string.live_b56_notice_someone) }
        return context.getString(R.string.live_b56_notice_one, who, s.song.title)
    }
}

/**
 * Drawn once at the app's root. [playerOpen] = the full player covers the pages; [open] opens a page (and closes the
 * player first). The notice is a card that slides down from the status bar like an iOS notification (lead review b56:
 * the shared bottom banner sat on the mini player and let it read through): opaque, the song's cover with the
 * requester's photo on its corner, "Permintaan" over "@rizal meminta Despacito" (or "N permintaan baru") and "Lihat".
 * A tap opens the room and its "Permintaan" sheet, a swipe up puts it away, after 4 s it goes by itself. The motion is
 * drawn in the layer (no recomposition per frame); simple motion (Hemat, animations off) only fades.
 */
@Composable
fun LiveNoticeHost(playerOpen: () -> Boolean, open: (Route) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val covered by rememberUpdatedState(playerOpen)
    val openPage by rememberUpdatedState(open)
    var notice by remember { mutableStateOf<List<LiveSuggestion>?>(null) }
    var turn by remember { mutableIntStateOf(0) }
    var away by remember { mutableStateOf(false) }
    val show = remember { Animatable(0f) }
    val drag = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            LiveNotice.waiting.collect { list ->
                if (list.isEmpty()) return@collect
                val fresh = LiveNotice.take()
                val room = LiveRoom.room.value ?: return@collect
                if (!LiveRoom.canDecide(room)) return@collect
                // only the ones that still wait (one taken meanwhile on another phone is not told)
                val now = LiveRoom.suggestions.value.mapTo(HashSet()) { it.id }
                val items = fresh.filter { it.id in now }.distinctBy { it.id }
                if (items.isEmpty()) return@collect
                if (LiveNotice.roomOnScreen && !covered()) {
                    LiveNotice.flashNow()
                    return@collect
                }
                // a notice still showing counts the new ones in
                notice = ((notice ?: emptyList()) + items).distinctBy { it.id }
                away = false
                turn++
            }
        }
    }
    LaunchedEffect(turn) {
        if (turn == 0 || notice == null) return@LaunchedEffect
        drag.floatValue = 0f
        if (PopMotion.simple) show.animateTo(1f, tween(160)) else show.animateTo(1f, spring(dampingRatio = 0.82f, stiffness = 420f))
        withTimeoutOrNull(4_000) { snapshotFlow { away }.first { it } }
        show.animateTo(0f, tween(if (PopMotion.simple) 140 else 220))
        notice = null
        away = false
    }
    val items = notice ?: return
    val c = Au.colors
    val dark = c.dark
    val shape = RoundedCornerShape(22.dp)
    val latest = items.last()
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    val p = show.value
                    alpha = p.coerceIn(0f, 1f)
                    translationY = if (PopMotion.simple) 0f else -(1f - p) * (size.height + 24.dp.toPx()) + drag.floatValue.coerceAtMost(0f)
                }
                .shadow(14.dp, shape, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.25f))
                .clip(shape)
                .background(IosPop.raised(dark))
                .border(hairlineDp(), IosPop.hairline(dark), shape)
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = { if (drag.floatValue < -24.dp.toPx()) away = true else drag.floatValue = 0f },
                        onDragCancel = { drag.floatValue = 0f },
                    ) { change, dy ->
                        change.consume()
                        drag.floatValue += dy
                    }
                }
                .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) {
                    away = true
                    LiveNotice.requestUsulan()
                    openPage(LiveNav.roomRoute)
                }
                .padding(start = 12.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // the song's cover with the requester's photo on its corner
            Box(Modifier.size(48.dp)) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(c.surfaceHigh)) {
                    if (latest.song.thumb != null) SpecCover(latest.song.thumb, Modifier.matchParentSize(), radius = 10.dp)
                }
                Box(Modifier.align(Alignment.BottomEnd).size(22.dp).clip(CircleShape).background(IosPop.raised(dark)).padding(2.dp)) {
                    UserAvatar(latest.by.name.ifBlank { latest.by.username.orEmpty() }, latest.by.avatar, 18.dp, seed = latest.by.id.ifBlank { null })
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.live_usulan_title), style = Ts.rowTitleSmall, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(LiveNotice.text(context, items), style = Ts.secondary, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.live_b56_notice_open), style = Ts.button, color = c.text, maxLines = 1)
        }
    }
}
