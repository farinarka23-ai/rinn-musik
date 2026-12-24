package com.auvalys.music.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Motion tokens (spec 1.12, 8.1). */
object Motion {
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** The iOS sheet curve of the menu sheet (8.3). */
    val SheetCurve = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
    const val SHORT = 120
    const val MEDIUM = 200
    const val LONG = 320
    const val EXTRA_LONG = 480
    const val PRESS_SCALE = 0.97f

    fun <T> standard(ms: Int = MEDIUM) = tween<T>(ms, easing = Standard)

    /** The springy bounce of iOS-style taps (release, damping 0.32). */
    fun <T> bounce() = spring<T>(dampingRatio = 0.32f, stiffness = 500f)

    /** Page cross-fade (8.2): in 160 ms FastOutSlowIn, out 90 ms FastOutLinearIn. */
    fun <T> fadeIn() = tween<T>(160, easing = FastOutSlowInEasing)

    fun <T> fadeOut() = tween<T>(90, easing = FastOutLinearInEasing)
}

/** t²(3 − 2t) with t clamped to 0..1. */
fun smoothstep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

/**
 * A frame clock whose time advances by at most 32 ms per frame (8.1): a long frame (a page being built, a shader
 * compiled) becomes a short pause instead of a jump. Used by page transitions, the player sheet and the bar's puck.
 */
private class CappedFrameClock(private val parent: MonotonicFrameClock) : MonotonicFrameClock {
    private var lastReal = -1L
    private var virtual = 0L

    override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R =
        parent.withFrameNanos { real ->
            virtual = if (lastReal < 0) real else virtual + (real - lastReal).coerceIn(0L, MAX_STEP_NS)
            lastReal = real
            onFrame(virtual)
        }

    companion object {
        const val MAX_STEP_NS = 32_000_000L
    }
}

/** Runs [block] (usually an `animateTo`) on the frame-capped clock. */
suspend fun <T> frameCapped(block: suspend () -> T): T {
    val parent = coroutineContext[MonotonicFrameClock] ?: return block()
    return withContext(CappedFrameClock(parent)) { block() }
}

/**
 * iOS-style list entrance (only with "Animasi ala iOS" on, 8.5): the first 10 rows rise 22 dp and fade in, 45 ms apart,
 * with a spring of damping 0.74 / stiffness 280. Reads the animation only in the graphics layer.
 */
@Composable
fun Modifier.iosEntrance(index: Int): Modifier {
    if (!Au.look.iosMotion || index >= 10 || !com.auvalys.music.feature.performance.PerfMode.current.smoothMotion) return this
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(45L * index)
        progress.animateTo(1f, spring(dampingRatio = 0.74f, stiffness = 280f))
    }
    return this.graphicsLayer {
        val p = progress.value
        alpha = p.coerceIn(0f, 1f)
        translationY = (1f - p) * 22.dp.toPx()
    }
}

/**
 * The press scale (8.4): on touch-down the element springs to [normal] (damping 0.6, stiffness 900), on release back to
 * 1 (damping 0.55, stiffness 500). With iOS-style motion the pressed scale is [ios] (default 0.05 deeper) and the
 * release bouncier (damping 0.32). Reads the animation only in the graphics layer; never consumes the touch.
 */
@Composable
fun Modifier.pressScale(interactions: InteractionSource, normal: Float = Motion.PRESS_SCALE, ios: Float = normal - 0.05f): Modifier {
    val iosMotion = Au.look.iosMotion
    val target = if (iosMotion) ios else normal
    val scale = remember { Animatable(1f) }
    LaunchedEffect(interactions, target, iosMotion) {
        interactions.interactions.collect { i ->
            when (i) {
                is PressInteraction.Press -> launch { scale.animateTo(target, spring(dampingRatio = 0.6f, stiffness = 900f)) }
                is PressInteraction.Release, is PressInteraction.Cancel ->
                    launch { scale.animateTo(1f, spring(dampingRatio = if (iosMotion) 0.32f else 0.55f, stiffness = 500f)) }
            }
        }
    }
    return this.graphicsLayer {
        val s = scale.value
        scaleX = s
        scaleY = s
    }
}

/**
 * Icon buttons with iOS-style motion (8.4): squash to 0.78 on touch-down (spring 0.62 / 1100), bounce back (0.32 / 380).
 * Without iOS motion nothing happens (the ripple is the feedback).
 */
@Composable
fun Modifier.iconSquash(interactions: InteractionSource): Modifier {
    if (!Au.look.iosMotion) return this
    val scale = remember { Animatable(1f) }
    LaunchedEffect(interactions) {
        interactions.interactions.collect { i ->
            when (i) {
                is PressInteraction.Press -> launch { scale.animateTo(0.78f, spring(dampingRatio = 0.62f, stiffness = 1100f)) }
                is PressInteraction.Release, is PressInteraction.Cancel -> launch { scale.animateTo(1f, spring(dampingRatio = 0.32f, stiffness = 380f)) }
            }
        }
    }
    return this.graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** [pressScale] for places that build their modifier chain with `then`. */
@Composable
fun pressScaleModifier(interactions: InteractionSource): Modifier = Modifier.pressScale(interactions)

/**
 * Open sheets. Sheets report themselves so other code can tell a sheet is open, and the first open sheet gives its
 * presence (0 = gone, 1 = fully up, read while drawing) so the app root can sink the page behind it, as iOS does.
 */
object SheetDepth {
    var open by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    private val stack = ArrayList<() -> Float>()

    /** The presence of the first open sheet, or null. */
    var presence: (() -> Float)? by androidx.compose.runtime.mutableStateOf(null)
        private set

    fun push(p: () -> Float) {
        stack.add(p)
        presence = stack.firstOrNull()
    }

    fun pop(p: () -> Float) {
        stack.remove(p)
        presence = stack.firstOrNull()
    }

    @Composable
    fun Track() {
        androidx.compose.runtime.DisposableEffect(Unit) {
            open++
            onDispose { open = (open - 1).coerceAtLeast(0) }
        }
    }
}

@Suppress("unused")
private val unusedSpring = Spring.StiffnessMedium
