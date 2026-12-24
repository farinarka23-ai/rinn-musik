package com.auvalys.music.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/**
 * The touch feedback of the whole app in place of Android's ripple: a soft highlight that appears on touch-down and fades
 * out after the finger lifts, like a pressed row on iOS.
 */
internal class HighlightIndication(private val color: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = HighlightNode(interactionSource, color)

    override fun equals(other: Any?): Boolean = other is HighlightIndication && other.color == color

    override fun hashCode(): Int = color.hashCode()
}

private class HighlightNode(private val source: InteractionSource, private val color: Color) : Modifier.Node(), DrawModifierNode {
    private val level = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            var pressed = 0
            source.interactions.collect { i ->
                when (i) {
                    is PressInteraction.Press -> {
                        pressed++
                        launch { level.animateTo(1f, tween(70)) }
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        pressed = (pressed - 1).coerceAtLeast(0)
                        if (pressed == 0) {
                            launch {
                                // a quick tap still flashes visibly
                                if (level.value < 0.6f) level.snapTo(0.6f)
                                level.animateTo(0f, tween(260))
                            }
                        }
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val a = level.value
        if (a > 0.001f) drawRect(color, alpha = a)
    }
}

/**
 * iOS rubber-band overscroll for every list (with "iOS-style animations"): dragging past an edge moves the content with
 * growing resistance (55 % curve, at most 40 % of the list), it springs back (damping 0.62, stiffness 260) on release,
 * and a fling that hits the edge kicks past it with half the leftover speed (at most 3 list lengths per second).
 * Only the graphics layer moves; nothing recomposes.
 */
internal object RubberBandFactory : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect = RubberBand()

    override fun equals(other: Any?): Boolean = other === this

    override fun hashCode(): Int = 0x52554242
}

private class RubberBand : OverscrollEffect {
    private var shownX by mutableFloatStateOf(0f)
    private var shownY by mutableFloatStateOf(0f)
    private var width = 1
    private var height = 1
    private var springing = false

    override val isInProgress: Boolean get() = shownX != 0f || shownY != 0f || springing

    /** Displacement for a finger travel [raw] past the edge: (1 - 1 / (raw x 0.55 / size + 1)) x size, at most 40 %. */
    private fun band(raw: Float, extent: Int): Float {
        val size = extent.toFloat().coerceAtLeast(1f)
        val d = (1f - 1f / (abs(raw) * 0.55f / size + 1f)) * size
        return sign(raw) * d.coerceAtMost(size * 0.4f)
    }

    /** The finger travel that gives the displacement [shown]. */
    private fun unband(shown: Float, extent: Int): Float {
        val size = extent.toFloat().coerceAtLeast(1f)
        val d = abs(shown).coerceAtMost(size * 0.4f)
        return sign(shown) * (size * (1f / (1f - d / size) - 1f) / 0.55f)
    }

    private fun pull(shown: Float, delta: Float, extent: Int): Float = band(unband(shown, extent) + delta, extent)

    override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
        // 1. a drag back toward the content first relaxes the stretch, one to one
        var relaxX = 0f
        var relaxY = 0f
        if (shownY != 0f && delta.y != 0f && sign(delta.y) != sign(shownY)) {
            relaxY = if (abs(delta.y) >= abs(shownY)) -shownY else delta.y
            shownY += relaxY
        }
        if (shownX != 0f && delta.x != 0f && sign(delta.x) != sign(shownX)) {
            relaxX = if (abs(delta.x) >= abs(shownX)) -shownX else delta.x
            shownX += relaxX
        }
        val left = Offset(delta.x - relaxX, delta.y - relaxY)
        val consumed = performScroll(left)
        val leftover = left - consumed
        // 2. what the list could not take becomes stretch (finger drags only; flings are handled in applyToFling)
        if (source == NestedScrollSource.UserInput) {
            if (abs(leftover.y) > 0.5f) shownY = pull(shownY, leftover.y, height)
            if (abs(leftover.x) > 0.5f) shownX = pull(shownX, leftover.x, width)
            return delta
        }
        return Offset(relaxX, relaxY) + consumed
    }

    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
        if (shownX != 0f || shownY != 0f) {
            springBack(velocity)
            return
        }
        val left = performFling(velocity)
        val kickY = kick(left.y, height)
        val kickX = kick(left.x, width)
        if (kickY != 0f || kickX != 0f) {
            springing = true
            try {
                coroutineScope {
                    if (kickY != 0f) launch { bounce(kickY) { shownY = it } }
                    if (kickX != 0f) launch { bounce(kickX) { shownX = it } }
                }
            } finally {
                springing = false
            }
        }
    }

    private fun kick(v: Float, extent: Int): Float {
        if (abs(v) < 40f) return 0f
        val cap = extent * 3f
        return (v * 0.5f).coerceIn(-cap, cap)
    }

    private suspend fun bounce(velocity: Float, set: (Float) -> Unit) {
        val a = Animatable(0f)
        a.animateTo(0f, spring(dampingRatio = 0.62f, stiffness = 260f), initialVelocity = velocity) { set(value) }
        set(0f)
    }

    private suspend fun springBack(velocity: Velocity) {
        springing = true
        try {
            coroutineScope {
                if (shownY != 0f) {
                    val v = if (sign(velocity.y) != sign(shownY)) velocity.y else 0f
                    launch { settle(shownY, v) { shownY = it } }
                }
                if (shownX != 0f) {
                    val v = if (sign(velocity.x) != sign(shownX)) velocity.x else 0f
                    launch { settle(shownX, v) { shownX = it } }
                }
            }
        } finally {
            springing = false
        }
    }

    private suspend fun settle(from: Float, velocity: Float, set: (Float) -> Unit) {
        val a: Animatable<Float, AnimationVector1D> = Animatable(from)
        a.animateTo(0f, spring(dampingRatio = 0.62f, stiffness = 260f), initialVelocity = velocity) { set(value) }
        set(0f)
    }

    override val node: DelegatableNode =
        object : Modifier.Node(), LayoutModifierNode {
            override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
                val p = measurable.measure(constraints)
                width = p.width.coerceAtLeast(1)
                height = p.height.coerceAtLeast(1)
                return layout(p.width, p.height) {
                    p.placeWithLayer(0, 0) {
                        translationX = shownX
                        translationY = shownY
                    }
                }
            }
        }
}
