package com.auvalys.music.ui.player

import android.content.Context
import android.content.Intent
import android.media.MediaRouter2
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The full player's volume row (7B.11), 48 dp: a mute button (VolumeDown / VolumeOff, ink 72 %; restores the last level
 * of at least 5 %, else 50 %), the phone's music volume bar, the loud speaker (not a button) and the output button
 * (system output switcher on Android 14+, else Bluetooth settings). The bar is a 4 dp track (ink / ink 25 %) without a
 * thumb at rest; held, it thickens to 8 dp, grows an 18 dp ink thumb and shows the percent in an ink capsule above it.
 * Detents at 0, 50 and 100 % with a tick; outside changes glide in 200 ms. [ios] (seek bar style "iOS"): the bar of the
 * iOS media scrubber instead, 6 dp without a thumb or percent, thickening to 11 dp and stretching 3 % while held.
 */
@Composable
internal fun VolumeRow(player: PlayerConnection, ink: PlayerInk, modifier: Modifier = Modifier, ios: Boolean = false) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val c = Au.colors
    val scope = rememberCoroutineScope()
    val system by player.systemVolume.collectAsState()
    val shown = remember { Animatable(system.fraction) }
    var scrub by remember { mutableStateOf<Float?>(null) }
    var lastAudible by remember { mutableFloatStateOf(system.fraction.takeIf { it >= 0.05f } ?: 0.5f) }
    val held = remember { Animatable(0f) }
    LaunchedEffect(system) {
        if (scrub == null) shown.animateTo(system.fraction, tween(200, easing = Motion.Standard))
    }
    fun set(f: Float) {
        player.uiSetSystemVolume(context, f)
    }
    val level = scrub ?: shown.value
    Row(modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.padding(start = 12.dp)) {
            IconButton(
                onClick = {
                    val now = scrub ?: system.fraction
                    if (now > 0f) {
                        if (now >= 0.05f) lastAudible = now
                        haptic.performHapticFeedback(HapticFeedbackType.ToggleOff)
                        set(0f)
                    } else {
                        haptic.performHapticFeedback(HapticFeedbackType.ToggleOn)
                        set(lastAudible.coerceAtLeast(0.05f))
                    }
                },
            ) {
                Crossfade(level <= 0f, animationSpec = tween(200), label = "mute") { muted ->
                    Icon(
                        if (muted) AuIcons.VolumeOff else AuIcons.VolumeDown,
                        stringResource(R.string.look_mute),
                        tint = if (muted) ink.ink else ink.ink.copy(alpha = 0.72f),
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
        val measurer = rememberTextMeasurer()
        val percentStyle = Au.type.chip.copy(fontFeatureSettings = "tnum")
        Box(
            Modifier
                .weight(1f)
                .height(48.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val inset = 9.dp.toPx()
                        val usable = (size.width - 2 * inset).coerceAtLeast(1f)
                        var snapped = -1
                        fun at(x: Float): Float {
                            val raw = ((x - inset) / usable).coerceIn(0f, 1f)
                            // detents at 0, 50 and 100 % (within 1.5 %)
                            val (v, d) =
                                when {
                                    raw < 0.015f -> 0f to 0
                                    kotlin.math.abs(raw - 0.5f) < 0.015f -> 0.5f to 1
                                    raw > 0.985f -> 1f to 2
                                    else -> raw to -1
                                }
                            if (d >= 0 && d != snapped) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            snapped = d
                            return v
                        }
                        scope.launch { held.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 500f)) }
                        scrub = at(down.position.x)
                        set(scrub!!)
                        val slop =
                            awaitTouchSlopOrCancellation(down.id) { change, _ ->
                                change.consume()
                            }
                        if (slop != null) {
                            scrub = at(slop.position.x)
                            set(scrub!!)
                            drag(slop.id) { ch ->
                                ch.consume()
                                scrub = at(ch.position.x)
                                set(scrub!!)
                            }
                        }
                        val last = scrub
                        scope.launch { held.animateTo(0f, spring(dampingRatio = 0.7f, stiffness = 500f)) }
                        scope.launch {
                            if (last != null) shown.snapTo(last)
                            scrub = null
                            // settle on the real system step a moment later
                            delay(280)
                            shown.animateTo(player.systemVolume.value.fraction, tween(200, easing = Motion.Standard))
                        }
                    }
                }
                .drawWithCache {
                    onDrawBehind {
                        val h = held.value
                        val inset = 9.dp.toPx()
                        val cy = size.height / 2f
                        if (ios) {
                            val grow = size.width * 0.015f * h
                            val l = inset - grow
                            val r = size.width - inset + grow
                            val t = (6.dp + 5.dp * h).toPx()
                            drawLine(ink.ink.copy(alpha = 0.25f), Offset(l, cy), Offset(r, cy), strokeWidth = t, cap = StrokeCap.Round)
                            if (level > 0f) drawLine(ink.ink.copy(alpha = 0.72f + 0.28f * h), Offset(l, cy), Offset(l + (r - l) * level, cy), strokeWidth = t, cap = StrokeCap.Round)
                            return@onDrawBehind
                        }
                        val left = inset
                        val right = size.width - inset
                        val x = left + (right - left) * level
                        val thick = (4.dp + 4.dp * h).toPx()
                        drawLine(ink.ink.copy(alpha = 0.25f), Offset(left, cy), Offset(right, cy), strokeWidth = thick, cap = StrokeCap.Round)
                        if (level > 0f) drawLine(ink.ink, Offset(left, cy), Offset(x, cy), strokeWidth = thick, cap = StrokeCap.Round)
                        if (h > 0.01f) {
                            val r = 9.dp.toPx() * h
                            drawCircle(ink.ink, radius = r, center = Offset(x, cy))
                            // the percent bubble: 26 dp capsule, text + 20 dp (at least 44 dp), 4 dp above the thumb
                            val text = "${(level * 100).roundToInt()}%"
                            val layout = measurer.measure(text, percentStyle)
                            val bw = maxOf(layout.size.width + 20.dp.toPx(), 44.dp.toPx())
                            val bh = 26.dp.toPx()
                            val bx = (x - bw / 2f).coerceIn(0f, size.width - bw)
                            val by = cy - 9.dp.toPx() - 4.dp.toPx() - bh
                            val s = 0.88f + 0.12f * h
                            scale(s, s, pivot = Offset(bx + bw / 2f, by + bh)) {
                                drawRoundRect(ink.ink.copy(alpha = h), topLeft = Offset(bx, by), size = Size(bw, bh), cornerRadius = CornerRadius(bh / 2f))
                                drawText(layout, color = c.background.copy(alpha = h), topLeft = Offset(bx + (bw - layout.size.width) / 2f, by + (bh - layout.size.height) / 2f))
                            }
                        }
                    }
                },
        )
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Icon(AuIcons.Volume, null, tint = ink.ink.copy(alpha = 0.72f), modifier = Modifier.size(24.dp))
        }
        Box(Modifier.padding(end = 12.dp)) {
            IconButton(onClick = { openOutputSwitcher(context) }, modifier = Modifier.size(40.dp)) {
                Icon(AuIcons.Bluetooth, stringResource(R.string.look_output_device), tint = ink.ink, modifier = Modifier.size(24.dp))
            }
        }
    }
}

internal fun openOutputSwitcher(context: Context) {
    val shown =
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching { MediaRouter2.getInstance(context).showSystemOutputSwitcher() }.getOrDefault(false)
        } else {
            false
        }
    if (!shown) {
        runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
