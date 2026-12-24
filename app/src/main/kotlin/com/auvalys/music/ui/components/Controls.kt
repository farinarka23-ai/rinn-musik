package com.auvalys.music.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.GlassKind
import com.auvalys.music.ui.theme.glass
import com.auvalys.music.ui.theme.pressScale
import kotlin.math.roundToInt

/**
 * The Auvalys switch (both styles): a 52 x 32 dp capsule, 28 dp thumb that widens to 34 dp while pressed; on = ink track
 * with a page-coloured thumb; off = opaque track, light thumb and a 1 dp outline. Can be swiped; haptic tick on change.
 */
@Composable
fun AuSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val c = Au.colors
    val haptic = LocalHapticFeedback.current
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    var dragging by remember { mutableStateOf(false) }
    val thumbWidth by animateDpAsState(if (pressed || dragging) 34.dp else 28.dp, tween(140), label = "thumbW")
    val position by animateFloatAsState(if (checked) 1f else 0f, spring(dampingRatio = 0.75f, stiffness = 700f), label = "thumb")
    val change by rememberUpdatedState(onCheckedChange)
    val current by rememberUpdatedState(checked)
    val track = if (checked) c.accent else c.surfaceHigher
    val thumb = if (checked) c.onAccent else if (c.dark) Color(0xFFD9DCE3) else Color.White
    Box(
        modifier
            .size(52.dp, 32.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .clip(RoundedCornerShape(50))
            .background(track)
            .then(if (!checked) Modifier.border(1.dp, c.text.copy(alpha = 0.5f), RoundedCornerShape(50)) else Modifier)
            .semantics {
                role = Role.Switch
                // exposed as a checked / unchecked toggle (TalkBack reads "on" / "off" in the phone's language)
                toggleableState = androidx.compose.ui.state.ToggleableState(checked)
            }
            .then(
                if (enabled) {
                    Modifier
                        .combinedClickableNoRipple(interactions) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            change(!current)
                        }
                        .pointerInput(Unit) {
                            var total = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { dragging = true; total = 0f },
                                onDragEnd = {
                                    dragging = false
                                    val target = if (total > 8f) true else if (total < -8f) false else current
                                    if (target != current) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        change(target)
                                    }
                                },
                                onDragCancel = { dragging = false },
                            ) { _, dx -> total += dx }
                        }
                } else {
                    Modifier
                },
            ),
    ) {
        val density = LocalDensity.current
        Box(
            Modifier
                .padding(2.dp)
                .offset {
                    val travel = with(density) { (52.dp - 4.dp - thumbWidth).toPx() }
                    IntOffset((travel * position).roundToInt(), 0)
                }
                .size(thumbWidth, 28.dp)
                .shadow(2.dp, RoundedCornerShape(50))
                .clip(RoundedCornerShape(50))
                .background(thumb),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableNoRipple(interactions: MutableInteractionSource, onClick: () -> Unit) =
    this.combinedClickable(interactionSource = interactions, indication = null, onClick = onClick)

/**
 * The iOS slider (both styles): a 4 dp rounded track ([inactiveColor], iOS grey by default), the part up to the thumb
 * in [activeColor] (the accent by default), a 28 dp white round thumb with a soft shadow that keeps its size and colour
 * while dragged. A tap jumps to the place; a vertical scroll across it passes through. [startIcon] / [endIcon] add the
 * small and large end glyphs of the iOS volume slider. TalkBack reads the value and can move it (the range info and a
 * set-progress action). Reports [onValueChange] live and [onValueChangeFinished] on release.
 */
@Composable
fun AuSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    activeColor: Color = Color.Unspecified,
    inactiveColor: Color = Color.Unspecified,
    startIcon: ImageVector? = null,
    endIcon: ImageVector? = null,
    iconTint: Color = Color.Unspecified,
) {
    val c = Au.colors
    val active = if (activeColor.isSpecified) activeColor else c.accent
    val rest = if (inactiveColor.isSpecified) inactiveColor else com.auvalys.music.ui.theme.IosPop.controlFill(c.dark)
    val glyph = if (iconTint.isSpecified) iconTint else c.muted
    if (startIcon != null || endIcon != null) {
        androidx.compose.foundation.layout.Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            if (startIcon != null) {
                Icon(startIcon, null, tint = glyph, modifier = Modifier.size(18.dp))
                androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
            }
            Box(Modifier.weight(1f)) { IosSliderTrack(value, onValueChange, valueRange, steps, enabled, onValueChangeFinished, active, rest, Modifier) }
            if (endIcon != null) {
                androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
                Icon(endIcon, null, tint = glyph, modifier = Modifier.size(24.dp))
            }
        }
    } else {
        IosSliderTrack(value, onValueChange, valueRange, steps, enabled, onValueChangeFinished, active, rest, modifier)
    }
}

@Composable
private fun IosSliderTrack(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
    onValueChangeFinished: (() -> Unit)?,
    active: Color,
    rest: Color,
    modifier: Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val change by rememberUpdatedState(onValueChange)
    val finish by rememberUpdatedState(onValueChangeFinished)
    val span = valueRange.endInclusive - valueRange.start
    fun snap(raw: Float): Float {
        val v = raw.coerceIn(valueRange.start, valueRange.endInclusive)
        if (steps <= 0 || span <= 0f) return v
        val stepSize = span / (steps + 1)
        return valueRange.start + ((v - valueRange.start) / stepSize).roundToInt() * stepSize
    }
    val fraction = if (span > 0f) ((value - valueRange.start) / span).coerceIn(0f, 1f) else 0f
    val fractionState by rememberUpdatedState(fraction)
    val currentValue by rememberUpdatedState(value)
    val thumb = 28.dp
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(valueRange.start, valueRange.endInclusive), valueRange, steps)
                if (enabled) {
                    setProgress { target ->
                        val v = snap(target)
                        if (v != currentValue) change(v)
                        finish?.invoke()
                        true
                    }
                }
            }
            .then(
                if (!enabled) {
                    Modifier
                } else {
                    Modifier.pointerInput(valueRange, steps) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val thumbW = thumb.toPx()
                            val usable = (size.width - thumbW).coerceAtLeast(1f)
                            fun valueAt(x: Float) = snap(valueRange.start + ((x - thumbW / 2f) / usable).coerceIn(0f, 1f) * span)
                            var last = currentValue
                            fun move(x: Float) {
                                val v = valueAt(x)
                                if (v != last) {
                                    if (steps > 0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    last = v
                                    change(v)
                                }
                            }
                            // a vertical scroll across the slider must not move it: wait for a sideways drag
                            val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { ch, _ -> ch.consume() }
                            if (drag == null) {
                                val up = currentEvent.changes.firstOrNull { it.id == down.id }
                                if (up != null && !up.pressed && !up.isConsumed) {
                                    move(up.position.x)
                                    finish?.invoke()
                                }
                                return@awaitEachGesture
                            }
                            try {
                                move(drag.position.x)
                                horizontalDrag(drag.id) { ch ->
                                    move(ch.position.x)
                                    ch.consume()
                                }
                            } finally {
                                finish?.invoke()
                            }
                        }
                    }
                },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier.fillMaxWidth().height(4.dp).drawBehind {
                val r = CornerRadius(size.height / 2f)
                drawRoundRect(rest, cornerRadius = r)
                val usable = size.width - thumb.toPx()
                // the fill runs to the thumb centre
                val w = (thumb.toPx() / 2f + usable * fractionState).coerceAtLeast(size.height)
                drawRoundRect(active, size = Size(w, size.height), cornerRadius = r)
            },
        )
        Box(
            Modifier
                .offset { IntOffset(((maxWidth - thumb).toPx() * fractionState).roundToInt(), 0) }
                .size(thumb)
                .shadow(3.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.30f), spotColor = Color.Black.copy(alpha = 0.30f))
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(Color.White, Color(0xFFEDEEF2))))
                .border(0.5.dp, Brush.verticalGradient(listOf(Color.White, Color.Black.copy(alpha = 0.08f))), CircleShape),
        )
    }
}

/** A round glass button (over covers, in headers). */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    iconSize: Dp = 22.dp,
    tint: Color = Color.Unspecified,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val ink = if (tint.isSpecified) tint else Au.colors.text
    Box(
        modifier
            .size(size)
            .pressScale(interactions, ios = 0.78f)
            .glass(CircleShape, GlassKind.CONTROL)
            .clip(CircleShape)
            .clickableWithLong(interactions, onClick, onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = ink, modifier = Modifier.size(iconSize))
    }
}

@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.clickableWithLong(interactions: MutableInteractionSource, onClick: () -> Unit, onLongClick: (() -> Unit)?) =
    this.combinedClickable(interactionSource = interactions, indication = null, onClick = onClick, onLongClick = onLongClick)

/**
 * The back arrow of every page: tap = up one level, long-press = straight to Home (or the main settings screen on
 * settings pages; the caller decides through [onLongClick]).
 */
@Composable
fun BackButton(onBack: () -> Unit, onLongClick: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    // a plain chevron like the old app and iOS (no disc)
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(46.dp)
            .pressScale(interactions, ios = 0.8f)
            .clickableWithLong(interactions, onBack, onLongClick?.let { l -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); l() } }),
        contentAlignment = Alignment.Center,
    ) { Icon(AuIcons.Back, null, tint = Au.colors.text, modifier = Modifier.size(24.dp)) }
}

/**
 * A bottom sheet in the app's style: the shared menu sheet (spec 8.3) with its 340 ms slide, no half-way detent, the
 * opaque overlay pane and its top highlight in Kaca. [skipPartiallyExpanded] is kept for callers; there is no half state.
 */
@Composable
fun AuSheet(
    onDismiss: () -> Unit,
    @Suppress("UNUSED_PARAMETER") skipPartiallyExpanded: Boolean = true,
    fullHeight: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    com.auvalys.music.ui.theme.AuMenuSheet(onDismiss = onDismiss, fullHeight = fullHeight, content = content)
}
