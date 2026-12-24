package com.auvalys.music.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.auvalys.music.feature.appearance.SliderStyle
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * The player's seek bar (7B.9). [progress] is read while drawing only; a held finger reports its position through
 * [onScrub] and the song is seeked once in [onSeek] when it lifts (also when the drag is cancelled). No haptics.
 * - Bawaan, Kaca: 48 dp tall, a 4 dp track inset 9 dp at both ends that thickens to 8 dp while held (spring 0.7 / 500)
 *   and an 18 dp white thumb that grows from nothing (spring 0.6 / 500). Datar: a 2 dp track inset 6 dp and a 12 dp
 *   thumb, always shown, never changing.
 * - Ramping: the track of the look without a thumb and without the inset.
 * - Bergelombang (wavy): a flat 3 dp line, 12 dp thumb, about 12 dp tall, the drag moves relatively.
 * - Berkelok (squiggly): a flat 3 dp line with end dots, 12 dp thumb, 48 dp tall, absolute drag.
 * - iOS: the iOS media scrubber in both looks: 48 dp tall, no inset, a 6 dp bar without a thumb that thickens to 11 dp
 *   and stretches 3 % while held (spring 0.7 / 500), the played part at 72 % that turns full while held.
 */
@Composable
fun PlayerSeekBar(
    progress: () -> Float,
    style: SliderStyle,
    glass: Boolean,
    played: Color,
    unplayed: Color,
    thumb: Color,
    enabled: Boolean,
    onScrub: (Float?) -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val held = remember { Animatable(0f) }
    val thumbScale = remember { Animatable(0f) }
    val scrub = remember { mutableFloatStateOf(-1f) }
    val scrubCb by rememberUpdatedState(onScrub)
    val seekCb by rememberUpdatedState(onSeek)
    val progressNow by rememberUpdatedState(progress)
    val relative = style == SliderStyle.WAVY
    val height = if (style == SliderStyle.WAVY) 12.dp else 48.dp
    val inset =
        when (style) {
            SliderStyle.DEFAULT -> if (glass) 9.dp else 6.dp
            else -> 0.dp
        }

    fun hold(on: Boolean) {
        if (style == SliderStyle.IOS) {
            scope.launch { held.animateTo(if (on) 1f else 0f, spring(dampingRatio = 0.7f, stiffness = 500f)) }
            return
        }
        if (style != SliderStyle.DEFAULT && style != SliderStyle.SLIM || !glass) return
        scope.launch { held.animateTo(if (on) 1f else 0f, spring(dampingRatio = 0.7f, stiffness = 500f)) }
        scope.launch { thumbScale.animateTo(if (on) 1f else 0f, spring(dampingRatio = 0.6f, stiffness = 500f)) }
    }

    val gestures =
        if (!enabled) {
            Modifier
        } else {
            Modifier.pointerInput(style, glass) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val insetPx = inset.toPx()
                    val usable = (size.width - 2 * insetPx).coerceAtLeast(1f)
                    fun at(x: Float): Float {
                        val f = ((x - insetPx) / usable).coerceIn(0f, 1f)
                        return if (rtl) 1f - f else f
                    }
                    val start = if (relative) progressNow().coerceIn(0f, 1f) else at(down.position.x)
                    if (!relative) {
                        scrub.floatValue = start
                        scrubCb(start)
                    }
                    hold(true)
                    var vertical = false
                    val slop =
                        awaitTouchSlopOrCancellation(down.id) { change, over ->
                            if (abs(over.y) > abs(over.x)) {
                                vertical = true
                            } else {
                                change.consume()
                            }
                        }
                    if (slop == null || vertical) {
                        hold(false)
                        val up = currentEvent.changes.firstOrNull { it.id == down.id }
                        val tapped = slop == null && up != null && !up.pressed
                        val f = if (relative) at(down.position.x) else start
                        scrub.floatValue = -1f
                        if (tapped) {
                            scrubCb(null)
                            seekCb(f)
                        } else {
                            scrubCb(null)
                        }
                        return@awaitEachGesture
                    }
                    var dxTotal = slop.position.x - down.position.x
                    fun follow(x: Float) {
                        val f = if (relative) (start + (if (rtl) -dxTotal else dxTotal) / usable).coerceIn(0f, 1f) else at(x)
                        scrub.floatValue = f
                        scrubCb(f)
                    }
                    follow(slop.position.x)
                    try {
                        drag(slop.id) { change ->
                            dxTotal += change.positionChange().x
                            follow(change.position.x)
                            change.consume()
                        }
                    } finally {
                        // seeked once when the finger lifts, also when the drag is cancelled
                        val f = scrub.floatValue
                        scrub.floatValue = -1f
                        hold(false)
                        scrubCb(null)
                        if (f >= 0f) seekCb(f)
                    }
                }
            }
        }

    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .then(gestures)
            // its own layer: the progress moves ten times a second without redrawing the whole player
            .graphicsLayer()
            .drawBehind {
                val s = scrub.floatValue
                val f = (if (s >= 0f) s else progress()).coerceIn(0f, 1f)
                val cy = size.height / 2f
                val insetPx = inset.toPx()
                val left = insetPx
                val right = size.width - insetPx
                val x = if (rtl) right - (right - left) * f else left + (right - left) * f
                val startX = if (rtl) right else left
                when (style) {
                    SliderStyle.DEFAULT, SliderStyle.SLIM -> {
                        val thick = if (glass) (4.dp + 4.dp * held.value).toPx() else 2.dp.toPx()
                        drawLine(unplayed, Offset(left, cy), Offset(right, cy), strokeWidth = thick, cap = StrokeCap.Round)
                        if (f > 0f) drawLine(played, Offset(startX, cy), Offset(x, cy), strokeWidth = thick, cap = StrokeCap.Round)
                        if (style == SliderStyle.DEFAULT) {
                            if (glass) {
                                val r = 9.dp.toPx() * thumbScale.value
                                if (r > 0.3f) drawCircle(thumb, radius = r, center = Offset(x, cy))
                            } else {
                                drawCircle(thumb, radius = 6.dp.toPx(), center = Offset(x, cy))
                            }
                        }
                    }
                    SliderStyle.IOS -> {
                        val h = held.value
                        val thick = (6.dp + 5.dp * h).toPx()
                        val grow = size.width * 0.015f * h
                        val l = left - grow
                        val r = right + grow
                        val px = if (rtl) r - (r - l) * f else l + (r - l) * f
                        val sx = if (rtl) r else l
                        drawLine(unplayed, Offset(l, cy), Offset(r, cy), strokeWidth = thick, cap = StrokeCap.Round)
                        if (f > 0f) drawLine(played.copy(alpha = played.alpha * (0.72f + 0.28f * h)), Offset(sx, cy), Offset(px, cy), strokeWidth = thick, cap = StrokeCap.Round)
                    }
                    SliderStyle.WAVY, SliderStyle.SQUIGGLY -> {
                        val thick = 3.dp.toPx()
                        drawLine(unplayed, Offset(left, cy), Offset(right, cy), strokeWidth = thick, cap = StrokeCap.Round)
                        if (f > 0f) drawLine(played, Offset(startX, cy), Offset(x, cy), strokeWidth = thick, cap = StrokeCap.Round)
                        if (style == SliderStyle.SQUIGGLY) {
                            drawCircle(played, radius = 1.5.dp.toPx(), center = Offset(startX, cy))
                            drawCircle(unplayed, radius = 0.75.dp.toPx(), center = Offset(if (rtl) left else right, cy))
                        }
                        drawCircle(played, radius = 6.dp.toPx(), center = Offset(x, cy))
                    }
                }
            },
    )
}

/** The earlier seek-bar entry point (the slider-style previews in settings use it): draws [PlayerSeekBar]. */
@Composable
fun SeekBar(
    progress: () -> Float,
    @Suppress("UNUSED_PARAMETER") playing: Boolean,
    style: SliderStyle,
    glass: Boolean,
    active: Color,
    rest: Color,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") height: androidx.compose.ui.unit.Dp = 32.dp,
    enabled: Boolean = true,
    onScrub: (Float?) -> Unit = {},
    onSeek: (Float) -> Unit = {},
) {
    PlayerSeekBar(progress, style, glass, played = active, unplayed = rest, thumb = active, enabled = enabled, onScrub = onScrub, onSeek = onSeek, modifier = modifier)
}