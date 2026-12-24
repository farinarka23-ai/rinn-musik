package com.auvalys.music.feature.performance

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.R
import com.auvalys.music.ui.components.InkPillButton
import com.auvalys.music.ui.components.InkTextButton
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.Brand
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** What the Tes HP part of the hero shows. */
internal sealed interface TestUi {
    data object Idle : TestUi

    data object Running : TestUi

    class Done(val stats: FrameStats, val pick: PerfLevel) : TestUi
}

/** The running test's clock and live numbers, read while drawing (the hero does not recompose every frame). */
@Stable
internal class TestClock {
    var seconds by mutableFloatStateOf(0f)
    var progress by mutableFloatStateOf(0f)
    var fps by mutableFloatStateOf(0f)
}

/** The two colours of a level's meter, its own Auvalys palette around the brand cyan. */
internal fun levelColors(level: PerfLevel): Pair<Color, Color> =
    when (level) {
        PerfLevel.SAVER -> Color(0xFF5EE3A1) to Brand.Cyan
        PerfLevel.BALANCED, PerfLevel.AUTO -> Brand.Cyan to Color(0xFF4C7DFF)
        PerfLevel.MAX -> Color(0xFFFFB547) to Color(0xFFFF4D7E)
        PerfLevel.CUSTOM -> Color(0xFFB78CFF) to Brand.Cyan
    }

/** The level's name. */
@Composable
internal fun levelName(level: PerfLevel): String =
    stringResource(
        when (level) {
            PerfLevel.AUTO -> R.string.perf_level_auto
            PerfLevel.SAVER -> R.string.perf_level_saver
            PerfLevel.BALANCED -> R.string.perf_level_balanced
            PerfLevel.MAX -> R.string.perf_level_max
            PerfLevel.CUSTOM -> R.string.perf_level_custom
        },
    )

/** The icons of the nine switches, in the order of [PerfChoices.toList]. */
internal val switchIcons: List<ImageVector>
    get() = listOf(AuIcons.Droplet, AuIcons.Layers, AuIcons.Lyrics, AuIcons.Gradient, AuIcons.GraphicEq, AuIcons.Speed, AuIcons.Image, AuIcons.Bolt, AuIcons.Video)

/** Meter height of each switch's bar (a rising line, like a sound level). */
private val barSteps = FloatArray(PerfChoices.COUNT) { i -> 0.46f + 0.54f * i / (PerfChoices.COUNT - 1) }

/**
 * The top card of the Performa page: the level in effect and its meter (nine bars, one per switch, lit when on, with
 * the switch's icon under it). While Tes HP runs the bars play like a level meter over drifting blurred light (the
 * test's own load) and the live frame rate shows; afterwards the card shows the advice with one tap to use it.
 */
@Composable
internal fun PerfHero(
    now: PerfNow,
    test: TestUi,
    clock: TestClock,
    onApply: (PerfLevel) -> Unit,
    onRetest: () -> Unit,
    onClose: () -> Unit,
) {
    val c = Au.colors
    val done = test as? TestUi.Done
    val running = test is TestUi.Running
    val level = done?.pick ?: now.shown
    val (c1, c2) = levelColors(if (done == null && now.picked == PerfLevel.CUSTOM) PerfLevel.CUSTOM else level)
    val choices = if (done != null) PerfRules.choicesFor(done.pick, PerfMode.device) else now.choices
    val shape = RoundedCornerShape(26.dp)
    val tint1 by androidx.compose.animation.animateColorAsState(c1, tween(500), label = "c1")
    val tint2 by androidx.compose.animation.animateColorAsState(c2, tween(500), label = "c2")

    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.surface)
            .drawBehind {
                // a soft light of the level's colours from the top corner
                drawRect(
                    Brush.radialGradient(
                        0f to tint2.copy(alpha = if (c.dark) 0.26f else 0.18f),
                        1f to Color.Transparent,
                        center = Offset(size.width * 0.92f, 0f),
                        radius = size.width * 0.9f,
                    ),
                )
                drawRect(
                    Brush.radialGradient(
                        0f to tint1.copy(alpha = if (c.dark) 0.16f else 0.12f),
                        1f to Color.Transparent,
                        center = Offset(size.width * 0.05f, size.height),
                        radius = size.width * 0.7f,
                    ),
                )
            },
    ) {
        if (running) TestLight(clock, tint1, tint2, Modifier.matchParentSize())
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    val eyebrow =
                        when {
                            running -> R.string.perf_hero_testing
                            done != null -> R.string.perf_hero_result
                            now.picked == PerfLevel.AUTO -> R.string.perf_hero_auto
                            else -> R.string.perf_hero_mode
                        }
                    Text(
                        stringResource(eyebrow).uppercase(),
                        style = Au.type.label.copy(letterSpacing = 1.4.sp),
                        color = c.muted,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(6.dp))
                    if (done != null) {
                        Text(stringResource(R.string.perf_test_fits), style = Au.type.small, color = c.muted, maxLines = 1)
                    }
                    AnimatedContent(
                        targetState = if (running) "" else levelName(if (done != null) done.pick else if (now.picked == PerfLevel.CUSTOM) PerfLevel.CUSTOM else now.shown),
                        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
                        label = "level",
                    ) { name ->
                        if (name.isEmpty()) {
                            Text(stringResource(R.string.perf_test_running), style = Au.type.headline, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        } else {
                            Text(name, style = Au.type.headline, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    val caption =
                        when {
                            running -> stringResource(R.string.perf_test_hint)
                            done != null -> statsLine(done.stats)
                            now.picked == PerfLevel.AUTO && PerfMode.powerSave -> stringResource(R.string.perf_hero_power_save)
                            now.picked == PerfLevel.AUTO -> stringResource(R.string.perf_hero_auto_caption)
                            else -> stringResource(levelDescription(now.picked))
                        }
                    Spacer(Modifier.height(2.dp))
                    Text(caption, style = Au.type.small.copy(fontWeight = FontWeight.Normal), color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(12.dp))
                BigNumber(running, done, choices, clock)
            }
            Spacer(Modifier.height(18.dp))
            MeterBars(choices, running, clock, tint1, tint2)
            Spacer(Modifier.height(8.dp))
            IconRow(choices)
            if (done != null) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val inUse = done.pick == now.shown && now.picked != PerfLevel.CUSTOM
                    InkPillButton(
                        if (inUse) stringResource(R.string.perf_test_in_use) else stringResource(R.string.perf_test_apply, levelName(done.pick)),
                        enabled = !inUse,
                        height = 44.dp,
                        onClick = { onApply(done.pick) },
                    )
                    InkTextButton(stringResource(R.string.perf_test_again), onClick = onRetest)
                    Spacer(Modifier.weight(1f))
                    InkTextButton(stringResource(R.string.perf_test_close), onClick = onClose, color = c.muted)
                }
            } else {
                Spacer(Modifier.height(10.dp))
                Text(
                    if (running) stringResource(R.string.perf_test_measuring) else stringResource(R.string.perf_on_count, choices.onCount, PerfChoices.COUNT),
                    style = Au.type.caption,
                    color = c.faint,
                    maxLines = 1,
                )
            }
        }
        if (running) ProgressLine(clock, tint1, tint2, Modifier.align(Alignment.BottomCenter))
    }
}

internal fun levelDescription(level: PerfLevel): Int =
    when (level) {
        PerfLevel.AUTO -> R.string.perf_desc_auto
        PerfLevel.SAVER -> R.string.perf_desc_saver
        PerfLevel.BALANCED -> R.string.perf_desc_balanced
        PerfLevel.MAX -> R.string.perf_desc_max
        PerfLevel.CUSTOM -> R.string.perf_desc_custom
    }

/** "58 fps · 4 % frame lambat · RAM 4 GB · Memori aplikasi 256 MB". */
@Composable
private fun statsLine(s: FrameStats): String {
    val d = PerfMode.device
    val ramGb = ((d.totalRamMb + 512) / 1024).coerceAtLeast(1)
    return stringResource(R.string.perf_test_stats, Math.round(s.slowShare * 100f), ramGb, d.memoryClassMb)
}

/** The number on the right: switches on (of nine), the live frame rate while testing, the measured one after. */
@Composable
private fun BigNumber(running: Boolean, done: TestUi.Done?, choices: PerfChoices, clock: TestClock) {
    val c = Au.colors
    Column(horizontalAlignment = Alignment.End) {
        Row(verticalAlignment = Alignment.Bottom) {
            val big =
                when {
                    running -> Math.round(clock.fps).toString()
                    done != null -> Math.round(done.stats.fps).toString()
                    else -> choices.onCount.toString()
                }
            Text(big, style = Au.type.hero.copy(fontSize = 40.sp, lineHeight = 42.sp, fontFeatureSettings = "tnum"), color = c.text, maxLines = 1)
            if (!running && done == null) {
                Text("/${PerfChoices.COUNT}", style = Au.type.title, color = c.faint, maxLines = 1, modifier = Modifier.padding(bottom = 4.dp, start = 1.dp))
            }
        }
        Text(
            if (running || done != null) "fps" else stringResource(R.string.perf_effects),
            style = Au.type.caption,
            color = c.muted,
            maxLines = 1,
        )
    }
}

/** The nine bars: lit with the level's gradient when the switch is on, a short dim stub when off; they move in a wave on change. */
@Composable
private fun MeterBars(choices: PerfChoices, running: Boolean, clock: TestClock, c1: Color, c2: Color) {
    val c = Au.colors
    val list = choices.toList()
    val fills = List(PerfChoices.COUNT) { i ->
        animateFloatAsState(if (list[i]) 1f else 0f, tween(460, delayMillis = i * 32, easing = FastOutSlowInEasing), label = "bar$i")
    }
    // the bars rise once when the page opens
    val rise = remember { Animatable(0f) }
    LaunchedEffect(Unit) { rise.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
    val track = c.text.copy(alpha = if (c.dark) 0.07f else 0.06f)
    val stub = c.text.copy(alpha = if (c.dark) 0.22f else 0.18f)
    Canvas(Modifier.fillMaxWidth().height(78.dp)) {
        val n = PerfChoices.COUNT
        val gap = 10.dp.toPx()
        val w = ((size.width - gap * (n - 1)) / n).coerceAtLeast(2f)
        val r = CornerRadius(w / 2f, w / 2f)
        val gradient = Brush.verticalGradient(0f to c2, 1f to c1, startY = 0f, endY = size.height)
        for (i in 0 until n) {
            val x = i * (w + gap)
            val full = size.height * barSteps[i]
            drawRoundRect(track, topLeft = Offset(x, size.height - full), size = Size(w, full), cornerRadius = r)
            val f = fills[i].value
            val level =
                if (running) {
                    // a level meter: every bar on its own beat
                    val t = clock.seconds
                    0.22f + 0.78f * abs(sin(t * (2.1f + i * 0.37f) + i * 0.9f)) * (0.75f + 0.25f * cos(t * 1.3f + i))
                } else {
                    (0.16f + 0.84f * f) * rise.value
                }
            val h = (full * level).coerceAtLeast(w)
            val top = size.height - h
            if (running || f > 0.01f) {
                drawRoundRect(gradient, topLeft = Offset(x, top), size = Size(w, h), cornerRadius = r, alpha = if (running) 1f else (0.35f + 0.65f * f))
            } else {
                drawRoundRect(stub, topLeft = Offset(x, top), size = Size(w, h), cornerRadius = r)
            }
        }
    }
}

/** The switch icons under the bars, bright when on. */
@Composable
private fun IconRow(choices: PerfChoices) {
    val c = Au.colors
    val list = choices.toList()
    val icons = switchIcons
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (i in 0 until PerfChoices.COUNT) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Icon(icons[i], null, tint = if (list[i]) c.text.copy(alpha = 0.82f) else c.faint.copy(alpha = 0.55f), modifier = Modifier.size(15.dp))
            }
        }
    }
}

/**
 * The test's load: three big lights drifting behind the card, blurred live on Android 12+ (the same kind of work as the
 * glass bars), redrawn every frame while the test runs.
 */
@Composable
private fun TestLight(clock: TestClock, c1: Color, c2: Color, modifier: Modifier) {
    Canvas(
        modifier.graphicsLayer {
            if (Build.VERSION.SDK_INT >= 31) renderEffect = BlurEffect(38.dp.toPx(), 38.dp.toPx(), TileMode.Decal)
            alpha = 0.55f
        },
    ) {
        val t = clock.seconds
        val colors = listOf(c1, c2, Color(0xFFB78CFF))
        for (k in 0 until 3) {
            val a = t * (0.9f + k * 0.35f) + k * 2.1f
            val cx = size.width * (0.5f + 0.38f * cos(a))
            val cy = size.height * (0.5f + 0.34f * sin(a * 1.3f))
            val radius = size.minDimension * (0.42f + 0.08f * sin(t * 2f + k))
            drawCircle(Brush.radialGradient(0f to colors[k].copy(alpha = 0.85f), 1f to Color.Transparent, center = Offset(cx, cy), radius = radius), radius, Offset(cx, cy))
        }
        // a slow sweep across, so the whole card changes each frame
        val sweepX = size.width * ((t / (PhoneTest.LENGTH_MS / 1000f)) % 1f)
        drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.10f), 1f to Color.Transparent, startX = sweepX - 160f, endX = sweepX + 160f))
    }
}

/** The 3 px line along the card's bottom that fills while the test runs. */
@Composable
private fun ProgressLine(clock: TestClock, c1: Color, c2: Color, modifier: Modifier) {
    Canvas(modifier.fillMaxWidth().height(3.dp)) {
        drawRect(Brush.horizontalGradient(listOf(c1, c2)), size = Size(size.width * clock.progress, size.height))
    }
}
