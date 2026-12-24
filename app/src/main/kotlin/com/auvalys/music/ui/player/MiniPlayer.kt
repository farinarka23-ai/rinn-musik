package com.auvalys.music.ui.player

import com.auvalys.music.ui.components.goldEdge
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.auvalys.music.R
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.feature.appearance.MiniPlayerBackground
import com.auvalys.music.graph
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.CoverColor
import com.auvalys.music.ui.theme.GlassKind
import com.auvalys.music.ui.theme.glass
import com.auvalys.music.ui.theme.iconSquash
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/** What the mini player asks of the sheet around it. */
class MiniPlayerHooks(
    val onExpand: () -> Unit,
    /** Finger moved the sheet up by this many pixels (negative = down). */
    val onSheetDrag: (Float) -> Unit,
    /** Finger lifted after dragging the sheet; velocity in px/s (positive = up). */
    val onSheetRelease: (Float) -> Unit,
    /** Touch-down on the capsule itself (not on one of its buttons): get the full player ready (and drop the lens once the finger rests). */
    val onPrepare: () -> Unit,
    val onRecordPlaced: (androidx.compose.ui.geometry.Rect) -> Unit,
    /** The touch that called [onPrepare] turned out to open nothing (a swipe that changes the song, a cancelled touch). */
    val onPrepareCancel: () -> Unit = {},
)

/** How easily a horizontal swipe on the mini player changes the song (0..1; the old setting's default, 73 %). */
private const val SWIPE_SENSITIVITY = 0.73f

/** Swipe distance threshold in px for sensitivity [s] (0..1): a logistic curve, 400 px at the default 0.73 (6.8.2). */
internal fun swipeDistance(s: Float): Float = Math.round(600.0 / (1.0 + exp(-(-11.44748 * s + 9.04945)))).toFloat()

/** Velocity threshold in px/ms (default 2.48). */
internal fun swipeVelocity(s: Float): Float = 8.5f - 8.25f * s

/**
 * The mini player (spec 6): the floating capsule. The host gives the size and [corner] (a capsule in Kaca at every
 * height, like the navigation bar; 16 dp in Datar). [recordAlpha] hides the record while the flying cover is in the
 * air. Vertical drags go to the sheet; a horizontal swipe moves only the content
 * row and changes the song.
 */
@Composable
fun MiniPlayer(
    player: PlayerConnection,
    hooks: MiniPlayerHooks,
    modifier: Modifier = Modifier,
    corner: Dp = 24.dp,
    recordAlpha: () -> Float = { 1f },
    item: androidx.media3.common.MediaItem? = player.current,
    // the mini player is not placed (under the open full player): its clock stands still
    hidden: androidx.compose.runtime.State<Boolean>? = null,
) {
    item ?: return
    val context = LocalContext.current
    val graph = context.graph
    val prefs = graph.prefs
    val bgChoice by prefs.state(LookPrefs.MiniBackground)
    val swipeOn by prefs.state(LookPrefs.SwipeSong)
    val c = Au.colors
    val glass = Au.look.glass
    val ios = Au.look.iosMotion
    val scope = rememberCoroutineScope()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    // the background style; a stored "Buram" below Android 12 draws as "Gradien"; pure black keeps the glass
    val background = if (bgChoice == MiniPlayerBackground.BLUR && Build.VERSION.SDK_INT < 31) MiniPlayerBackground.GRADIENT else bgChoice
    val onCover = (background == MiniPlayerBackground.GRADIENT || background == MiniPlayerBackground.BLUR || background == MiniPlayerBackground.BLACK)
    val ink = if (onCover) Color.White else c.text
    val trackColor = if (onCover) Color.White.copy(alpha = 0.30f) else c.line
    val fillColor = if (onCover) Color.White else c.accent

    val rowOffset = remember { Animatable(0f) }
    val press = remember { Animatable(1f) }
    val interactions = remember { MutableInteractionSource() }
    val hooksState by rememberUpdatedState(hooks)
    val hasNext = player.hasNextNow()
    val hasPrev = player.hasPreviousNow()
    val canNext by rememberUpdatedState(hasNext)
    val canPrev by rememberUpdatedState(hasPrev)
    val swipe by rememberUpdatedState(swipeOn)
    val iosNow by rememberUpdatedState(ios)

    val shape: Shape = RoundedCornerShape(if (glass) corner else 24.dp)
    val error = rememberIssue(player)
    val position = rememberPositionState(player, 100L, paused = hidden)

    val gestures =
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val pressMark = PressInteraction.Press(down.position)
                val pressed = !down.isConsumed
                if (pressed) {
                    interactions.tryEmit(pressMark)
                    scope.launch { press.animateTo(if (iosNow) 0.935f else 0.985f, spring(dampingRatio = 0.6f, stiffness = 900f)) }
                }
                fun unpress(cancel: Boolean) {
                    if (pressed) interactions.tryEmit(if (cancel) PressInteraction.Cancel(pressMark) else PressInteraction.Release(pressMark))
                    scope.launch { press.animateTo(1f, spring(dampingRatio = if (iosNow) 0.32f else 0.55f, stiffness = 500f)) }
                }
                // a touch on one of the buttons (play, like, next, the room pill) is the button's: it neither prepares the
                // full player nor drops the lens (the glass must not change with playback, 4.12.1)
                val capsuleTouch = SheetTouch.belongsToCapsule(down.isConsumed)
                if (capsuleTouch) hooksState.onPrepare()
                val tracker = VelocityTracker()
                tracker.addPosition(down.uptimeMillis, down.position)
                var axis = 0 // 1 horizontal, 2 vertical
                val slop =
                    awaitTouchSlopOrCancellation(down.id) { change, over ->
                        axis = if (abs(over.x) > abs(over.y)) 1 else 2
                        change.consume()
                    }
                if (slop == null) {
                    val up = currentEvent.changes.firstOrNull { it.id == down.id }
                    val tapped = up != null && !up.pressed && !up.isConsumed
                    unpress(cancel = !tapped)
                    if (tapped) hooksState.onExpand() else if (SheetTouch.givesBackPrepare(capsuleTouch, axis)) hooksState.onPrepareCancel()
                    return@awaitEachGesture
                }
                unpress(cancel = true)
                val startTime = down.uptimeMillis
                var travel = abs(slop.position.x - down.position.x) + abs(slop.position.y - down.position.y)
                var lastTime = slop.uptimeMillis
                var x = 0f
                fun follow(dx: Float) {
                    // only towards a song that exists (mirrored in RTL); always back towards the centre
                    val toPrev = (x + dx > 0) != rtl
                    val next = x + dx
                    val allowed = abs(next) < abs(x) || (if (toPrev) canPrev else canNext)
                    if (allowed && swipe) x = next else if (abs(next) < abs(x)) x = next
                    scope.launch { rowOffset.snapTo(x) }
                }
                if (SheetTouch.givesBackPrepare(capsuleTouch, axis)) hooksState.onPrepareCancel()
                if (axis == 1) follow(slop.position.x - down.position.x) else hooksState.onSheetDrag(-(slop.position.y - down.position.y))
                drag(slop.id) { change ->
                    val d = change.positionChange()
                    travel += abs(d.x) + abs(d.y)
                    tracker.addPosition(change.uptimeMillis, change.position)
                    lastTime = change.uptimeMillis
                    change.consume()
                    if (axis == 1) follow(d.x) else hooksState.onSheetDrag(-d.y)
                }
                if (axis == 1) {
                    val s = SWIPE_SENSITIVITY
                    val v = travel / (lastTime - startTime).coerceAtLeast(1L)
                    val dist = swipeDistance(s)
                    val commit = swipe && ((abs(x) > 50f && v > swipeVelocity(s)) || abs(x) > dist)
                    val toPrev = (x > 0) != rtl
                    if (commit) {
                        if (toPrev && canPrev) player.toPreviousItem() else if (!toPrev && canNext) player.toNextItem()
                    }
                    scope.launch { rowOffset.animateTo(0f, spring(dampingRatio = 1f, stiffness = 200f)) }
                } else {
                    hooksState.onSheetRelease(-tracker.calculateVelocity().y)
                }
            }
        }

    Box(
        modifier
            .graphicsLayer {
                scaleX = press.value
                scaleY = press.value
            }
            .then(
                when {
                    background == MiniPlayerBackground.THEME && !glass -> Modifier.clip(shape).background(c.surfaceHigh).goldEdge(shape)
                    background == MiniPlayerBackground.THEME -> Modifier.glass(shape, GlassKind.MINI)
                    background == MiniPlayerBackground.TRANSPARENT -> Modifier
                    background == MiniPlayerBackground.BLACK -> Modifier.clip(shape).background(Color.Black).border(1.dp, Color.White.copy(alpha = 0.12f), shape)
                    else -> Modifier
                },
            )
            .clip(shape)
            .indication(interactions, ripple())
            .then(gestures),
    ) {
        if (background == MiniPlayerBackground.GRADIENT || background == MiniPlayerBackground.BLUR) {
            CoverBackdrop(item, blur = background == MiniPlayerBackground.BLUR)
        }
        // the 2 dp progress strip along the top edge, the full width clipped by the corners
        Box(
            // its own layer: the strip moves ten times a second without redrawing the mini player and its glass
            Modifier.fillMaxSize().graphicsLayer().drawWithContent {
                drawContent()
                val dur = player.durationMs
                val f = if (dur > 0) (position.value.toFloat() / dur).coerceIn(0f, 1f) else 0f
                val h = 2.dp.toPx()
                drawRect(trackColor, size = Size(size.width, h))
                if (rtl) drawRect(fillColor, topLeft = Offset(size.width * (1f - f), 0f), size = Size(size.width * f, h))
                else drawRect(fillColor, size = Size(size.width * f, h))
            },
        )
        Row(
            Modifier
                .fillMaxSize()
                .graphicsLayer { translationX = rowOffset.value }
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpinningRecord(
                item,
                Modifier
                    .size(44.dp)
                    .graphicsLayer { alpha = recordAlpha() }
                    // where the flying cover starts; not while a press shrinks the capsule
                    .onGloballyPositioned { if (kotlin.math.abs(press.value - 1f) < 0.001f && rowOffset.value == 0f) hooks.onRecordPlaced(it.boundsInRoot()) },
                ringColor = if (onCover) Color.White.copy(alpha = 0.30f) else c.line,
            )
            Spacer(Modifier.width(12.dp))
            MiniTexts(item, ink, error != null, marquee = true)
            Spacer(Modifier.width(8.dp))
            val liked = rememberLiked(graph, item)
            val likeInteractions = remember { MutableInteractionSource() }
            IconButton(onClick = { toggleLike(graph, item, !liked) }, modifier = Modifier.size(44.dp).iconSquash(likeInteractions), interactionSource = likeInteractions) {
                Icon(
                    if (liked) AuIcons.HeartFilled else AuIcons.Heart,
                    stringResource(R.string.look_like),
                    tint = if (liked) (if (onCover) Color.White else c.accent) else ink,
                    modifier = Modifier.size(22.dp),
                )
            }
            PlayDisc(player, glass)
            val nextInteractions = remember { MutableInteractionSource() }
            IconButton(onClick = { player.next() }, enabled = hasNext, modifier = Modifier.size(44.dp).iconSquash(nextInteractions), interactionSource = nextInteractions) {
                Icon(AuIcons.Next, stringResource(R.string.look_next), tint = ink.copy(alpha = if (hasNext) 1f else 0.38f), modifier = Modifier.size(26.dp))
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.MiniTexts(item: androidx.media3.common.MediaItem, ink: Color, error: Boolean, marquee: Boolean) {
    val c = Au.colors
    Column(Modifier.weight(1f), verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
        val marqueeMod = if (marquee) Modifier.basicMarquee(iterations = 1, initialDelayMillis = 3000, velocity = 30.dp) else Modifier
        Text(
            item.titleText,
            style = Au.type.pageTitle.copy(fontSize = 16.sp),
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            modifier = marqueeMod,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            // "Dengar Bersama · N" while in a room (nothing otherwise); a tap opens the room
            com.auvalys.music.feature.live.LivePill(Modifier.padding(end = 6.dp))
            if (item.mediaMetadata.extras?.getBoolean("explicit") == true) {
                Box(Modifier.size(18.dp).padding(end = 2.dp), contentAlignment = Alignment.Center) {
                    Icon(AuIcons.Explicit, null, tint = c.muted, modifier = Modifier.size(16.dp))
                }
            }
            Text(item.artistText, style = Au.type.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Clip, modifier = marqueeMod)
        }
        AnimatedVisibility(error, enter = fadeIn(), exit = fadeOut()) {
            Text(stringResource(R.string.core_error_line), style = Au.type.caption.copy(fontSize = 10.sp, fontWeight = FontWeight.Normal), color = c.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The 38 dp play disc in a 44 dp button: theme primary in every style, a circle in Kaca, 12 dp corners in Datar. */
@Composable
private fun PlayDisc(player: PlayerConnection, glass: Boolean) {
    val c = Au.colors
    val icon =
        when {
            player.endedNow() -> AuIcons.Replay
            player.isPlaying -> AuIcons.Pause
            else -> AuIcons.Play
        }
    val interactions = remember { MutableInteractionSource() }
    IconButton(onClick = { player.playPauseOrReplay() }, modifier = Modifier.size(44.dp).iconSquash(interactions), interactionSource = interactions) {
        Box(
            Modifier.size(38.dp).clip(if (glass) CircleShape else RoundedCornerShape(12.dp)).background(c.accent),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                icon,
                transitionSpec = {
                    (fadeIn(tween(140)) + scaleIn(tween(180), initialScale = 0.6f)) togetherWith (fadeOut(tween(90)) + scaleOut(tween(120), targetScale = 0.6f))
                },
                label = "playIcon",
            ) { i ->
                Icon(i, stringResource(R.string.look_play_pause), tint = c.onAccent, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/**
 * "Gradien": a horizontal gradient [C x 0.75, C x 0.45, black] of the top-ranked cover colour (RGB multiplied), fallback
 * [#2A2A2A, black]. "Buram": black, the cover scaled 1.4 and blurred 40 dp, then a black 45 % veil (6.4.3).
 */
@Composable
private fun CoverBackdrop(item: androidx.media3.common.MediaItem, blur: Boolean) {
    val context = LocalContext.current
    var color by remember(item.mediaId) { mutableStateOf<Color?>(null) }
    LaunchedEffect(item.mediaMetadata.artworkUri) { color = CoverColor.forGradient(context, item.mediaMetadata.artworkUri?.toString()) }
    if (blur) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        val request = remember(item.mediaMetadata.artworkUri) { ImageRequest.Builder(context).data(item.mediaMetadata.artworkUri).size(64).build() }
        AsyncImage(
            request,
            null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = 1.4f; scaleY = 1.4f }.blur(40.dp),
        )
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
    } else {
        val base = color
        val brush =
            if (base == null) {
                Brush.horizontalGradient(listOf(Color(0xFF2A2A2A), Color.Black))
            } else {
                fun scaled(k: Float) = Color(base.red * k, base.green * k, base.blue * k)
                Brush.horizontalGradient(listOf(scaled(0.75f), scaled(0.45f), Color.Black))
            }
        Box(Modifier.fillMaxSize().background(brush))
    }
}
