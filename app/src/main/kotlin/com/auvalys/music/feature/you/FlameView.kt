package com.auvalys.music.feature.you

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.flow.collectLatest

// The streak flame (visual spec 2.4.1): the shapes, gradients and lights come from the pure model in FlameModel.kt and
// FlameForms.kt; this file only draws them with Compose and runs the shared clock. The lights (halo, floor pool, rays,
// bloom, core glow, embers) are added together with BlendMode.Plus inside the flame's own offscreen layer, so they look
// the same on any surface and nothing of the flame leaves its box.

/** One tier of the flame: its form, plus "accent" and "tip" (the progress bar) and "edge" (the share picture). */
internal class FlameTier(val form: FlameForm) {
    val accent: Color = Color(form.accent)
    val tip: Color = Color(form.tip)
    val edge: Color = Color(form.edge)
}

internal val FlameTiers: List<FlameTier> = FlameForms.TIERS.map { FlameTier(it) }

/** The quiet grey flame of a day without listening (it stands still). */
internal val UnlitTier = FlameTier(FlameForms.UNLIT)

/** The tier of a streak: its level when lit, the greys otherwise. */
internal fun tierOf(s: StreakState): FlameTier = if (s.lit) FlameTiers[s.level] else UnlitTier

// ---------------------------------------------------------------------------------------------------------------
// The clock

/**
 * One loop of [FlameNoise.LOOP_S] seconds shared by the flames that use it. It only ticks while at least one of its
 * moving flames is on screen and the page is not hidden, and Compose stops frames while the app is in the background.
 */
@Stable
internal class FlameClock {
    /** 0..1, read only while drawing, so a tick redraws the flames without recomposing anything. */
    var phase by mutableFloatStateOf(FLAME_STILL)
        internal set
    internal var onScreen by mutableIntStateOf(0)
}

@Composable
internal fun rememberFlameClock(): FlameClock {
    val clock = remember { FlameClock() }
    // still while the open player hides the page (the flame is not seen, nothing needs a new frame)
    val hidden = com.auvalys.music.ui.player.LocalPagesHidden.current
    LaunchedEffect(clock, hidden) {
        snapshotFlow { clock.onScreen > 0 && !hidden.value }.collectLatest { running ->
            if (!running) return@collectLatest
            var last = -1L
            while (true) {
                withFrameNanos { now ->
                    if (last >= 0) clock.phase = (clock.phase + (now - last) / LOOP_NS) % 1f
                    last = now
                }
            }
        }
    }
    return clock
}

private const val LOOP_NS = FlameNoise.LOOP_S * 1_000_000_000f

// ---------------------------------------------------------------------------------------------------------------
// The composable

/**
 * The flame of spec 2.4.1 in a box of any size. [clock] shares one loop between several flames; without it the flame
 * has its own. A moving flame redraws only itself (its own offscreen layer), allocates nothing per frame and stops while
 * it is out of view. [still], and every unlit flame, draw one frame once into a cached layer and never redraw. On a light
 * theme the light is deeper and stronger so it still reads.
 */
@Composable
internal fun SpecFlame(tier: FlameTier, lit: Boolean, modifier: Modifier = Modifier, clock: FlameClock? = null, still: Boolean = false) {
    val onLight = !Au.colors.dark
    if (still || !lit) {
        StillFlame(tier, lit, onLight, modifier)
        return
    }
    val c = clock ?: rememberFlameClock()
    val seen = remember(c) { BooleanArray(1) }
    DisposableEffect(c) {
        onDispose {
            if (seen[0]) c.onScreen--
            seen[0] = false
        }
    }
    Spacer(
        modifier
            .onGloballyPositioned { coords ->
                val b = coords.boundsInWindow()
                val visible = b.width >= 1f && b.height >= 1f
                if (visible != seen[0]) {
                    seen[0] = visible
                    c.onScreen += if (visible) 1 else -1
                }
            }
            // its own offscreen layer: each frame of the flame redraws only the flame (not the page around it, nor the
            // glass that samples the page), and the added lights stay inside it
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithCache {
                // every brush and gradient is made here, once per size; a frame only moves points, lights and sparks
                val painter = FlamePainter(tier, lit, size, FlameRig.glowFor(size.height / density), onLight)
                onDrawBehind { with(painter) { draw(c.phase) } }
            },
    )
}

/**
 * One frame (light, sparks and wisps included) drawn once into an offscreen layer: the GPU reuses that picture until the
 * size changes, so a still flame costs nothing per frame (the gallery tiles, unlit flames).
 */
@Composable
private fun StillFlame(tier: FlameTier, lit: Boolean, onLight: Boolean, modifier: Modifier) {
    Spacer(
        modifier
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithCache {
                val painter = FlamePainter(tier, lit, size, FlameRig.glowFor(size.height / density), onLight)
                onDrawBehind { with(painter) { draw(FLAME_STILL, still = true) } }
            },
    )
}

// ---------------------------------------------------------------------------------------------------------------
// The drawing

/** Writes shape [s] of [frame] into [path]. */
private fun fill(path: Path, frame: FlameFrame, s: Int) {
    val p = frame.points[s]
    path.reset()
    path.moveTo(p[0], p[1])
    for (k in 0 until frame.segs[s]) {
        val o = 2 + k * 6
        path.cubicTo(p[o], p[o + 1], p[o + 2], p[o + 3], p[o + 4], p[o + 5])
    }
    path.close()
}

private fun stops(stops: FloatArray, colors: IntArray): Array<Pair<Float, Color>> = Array(stops.size) { stops[it] to Color(colors[it]) }

private const val RAD_TO_DEG = 57.29578f

/**
 * Draws the flame of [tier] into a box of [box] size with [glow] room for its light (see [FlameRig.glowFor]); [onLight]
 * for a light surface. In order: the soft rays and ring (top tier), the halo and the pool of light under it, the bloom
 * round the flame (all added together), the gradient layers from [FlameRig] (and the thin lit rim), the wisps, the glow
 * on the core and the embers (added). Every brush is made here once per size; [draw] only changes the lights' strength
 * and size, the shapes' points, the wisps and the embers, reuses one path and allocates nothing. Also used for the
 * streak share picture.
 */
internal class FlamePainter(tier: FlameTier, lit: Boolean, private val box: Size, glow: Float = FlameRig.glowFor(box.height), onLight: Boolean = false) {
    private val rig = FlameRig(tier.form, lit)
    private val glowRoom = glow
    private val layout = rig.layout(box.width, box.height, glow, onLight)
    private val tints = layout.tints
    private val path = Path()
    private val glowCenter = Offset(layout.glowX, layout.glowY)
    private val poolCenter = Offset(layout.poolX, layout.poolY)
    private val bloomCenter = Offset(layout.bloomX, layout.bloomY)
    private val coreCenter = Offset(layout.coreX, layout.coreY)
    private val lights = layout.glowRx > 0f

    private val haloBrush: Array<Brush?> =
        Array(tints) { t -> if (lights) Brush.radialGradient(*stops(layout.glowStops, layout.glowColors[t]), center = glowCenter, radius = layout.glowRy) else null }
    private val poolBrush: Array<Brush?> =
        Array(tints) { t -> if (lights) Brush.radialGradient(*stops(floatArrayOf(0f, 1f), layout.poolColors[t]), center = poolCenter, radius = layout.poolRx) else null }
    private val bloomBrush: Array<Brush?> =
        Array(tints) { t -> if (lights) Brush.radialGradient(*stops(layout.bloomStops, layout.bloomColors[t]), center = bloomCenter, radius = layout.bloomRy) else null }
    private val coreBrush: Array<Brush?> =
        Array(tints) { t -> if (lights) Brush.radialGradient(*stops(layout.coreStops, layout.coreColors[t]), center = coreCenter, radius = layout.coreRy) else null }

    // the soft rays and the ring, in a frame whose origin is the halo's centre
    private val rayPath: Path? =
        if (layout.rayCount > 0) {
            Path().apply {
                val r = layout.rays
                for (i in 0 until layout.rayCount) {
                    moveTo(r[i * 6], r[i * 6 + 1])
                    lineTo(r[i * 6 + 2], r[i * 6 + 3])
                    lineTo(r[i * 6 + 4], r[i * 6 + 5])
                    close()
                }
            }
        } else {
            null
        }
    private val rayBrush: Array<Brush?> =
        Array(tints) { t ->
            if (rayPath != null) {
                Brush.radialGradient(
                    0f to Color(layout.rayColors[t][0]), layout.rayR0 / layout.rayR1 to Color(layout.rayColors[t][1]), 1f to Color(layout.rayColors[t][2]),
                    center = Offset.Zero, radius = layout.rayR1,
                )
            } else {
                null
            }
        }
    private val ringBrush: Array<Brush?> =
        Array(tints) { t -> if (rayPath != null) Brush.radialGradient(*stops(layout.ringStops, layout.ringColors[t]), center = Offset.Zero, radius = layout.ringR) else null }

    // the layers
    private val inner = tier.form.layers.size - 1
    private val layerBrushes: Array<Array<Brush>> =
        Array(tints) { t ->
            Array(tier.form.layers.size) { li ->
                if (li == inner && layout.heartR > 0f) {
                    // the innermost layer glows from a hot centre
                    Brush.radialGradient(
                        0f to Color(layout.heart[t]), 0.5f to Color(layout.layerTop[t][li]), 1f to Color(layout.layerBase[t][li]),
                        center = Offset(layout.heartX, layout.heartY), radius = layout.heartR,
                    )
                } else {
                    Brush.verticalGradient(listOf(Color(layout.layerTop[t][li]), Color(layout.layerBase[t][li])), startY = layout.layerTopY[li], endY = layout.layerBaseY[li] + 0.5f)
                }
            }
        }

    // the thin lit rim along the outline
    private val rimStroke = Stroke(width = layout.rimWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val rimBrush: Array<Brush?> =
        Array(tints) { t ->
            if (layout.rimWidth > 0f) Brush.verticalGradient(listOf(Color(layout.rimTop[t]), Color(layout.rimBase[t])), startY = layout.layerTopY[0], endY = layout.layerBaseY[0]) else null
        }

    // the wisps: one unit shape (bottom at the origin, 1 tall, up = negative y) with a gradient from its tip to its bottom
    private val wispPath: Path? =
        if (tier.form.wisps > 0 && lit) {
            Path().apply {
                val w = FlameRig.WISP_SHAPE
                moveTo(w[0], w[1])
                for (k in 0 until 4) cubicTo(w[2 + k * 6], w[3 + k * 6], w[4 + k * 6], w[5 + k * 6], w[6 + k * 6], w[7 + k * 6])
                close()
            }
        } else {
            null
        }
    private val wispBrush: Array<Brush?> =
        Array(tints) { t -> if (wispPath != null) Brush.verticalGradient(listOf(Color(layout.wispTop[t]), Color(layout.wispBase[t])), startY = -1f, endY = 0f) else null }

    // the soft light round the bigger embers: a unit disc, scaled
    private val emberGlowBrush: Brush? =
        if (layout.emberGlow != 0) {
            Brush.radialGradient(
                0f to Color(FlameRig.withAlpha(layout.emberGlow, 1f)), 1f to Color(FlameRig.withAlpha(layout.emberGlow, 0f)),
                center = Offset.Zero, radius = 1f,
            )
        } else {
            null
        }

    // the cold glint of an unlit flame
    private val glint: Brush? =
        if (layout.glintR > 0f) {
            Brush.radialGradient(
                0f to Color(FlameRig.withAlpha(layout.glint, 0.95f)), 0.35f to Color(FlameRig.withAlpha(layout.glint, 0.35f)), 1f to Color(FlameRig.withAlpha(layout.glint, 0f)),
                center = Offset(layout.glintX, layout.glintY), radius = layout.glintR * 3f,
            )
        } else {
            null
        }

    /**
     * The frame at loop position [p]; [events] false leaves out the tip breaking off, the wisps and the embers; [still]
     * (a picture drawn once) keeps the wisps and embers frozen where they are but no tip breaking.
     */
    fun DrawScope.draw(p: Float, events: Boolean = true, still: Boolean = false) {
        val f = rig.build(p, box.width, box.height, events, glowRoom, still)
        val a = f.tintA
        val b = f.tintB
        val mix = f.tintMix

        if (lights && f.glowAlpha > 0f) {
            // the rays turn a little around the core, the ring stands still
            val rays = rayPath
            if (rays != null) {
                for (k in 0..1) {
                    val t = if (k == 0) a else b
                    val w = if (k == 0) 1f - mix else mix
                    if (w <= 0f) continue
                    withTransform({
                        translate(layout.rayX, layout.rayY)
                        rotate(f.rayRot * RAD_TO_DEG, Offset.Zero)
                    }) {
                        drawPath(rays, rayBrush[t]!!, alpha = f.rayAlpha * w, blendMode = BlendMode.Plus)
                        drawCircle(ringBrush[t]!!, radius = layout.ringR, center = Offset.Zero, alpha = f.rayAlpha * w, blendMode = BlendMode.Plus)
                    }
                }
            }
            for (k in 0..1) {
                val t = if (k == 0) a else b
                val w = if (k == 0) 1f - mix else mix
                if (w <= 0f) continue
                val s = f.glowScale
                withTransform({ scale(layout.glowRx / layout.glowRy * s, s, pivot = glowCenter) }) {
                    drawCircle(haloBrush[t]!!, radius = layout.glowRy, center = glowCenter, alpha = f.glowAlpha * w, blendMode = BlendMode.Plus)
                }
            }
            // the pool and the bloom keep to the nearer palette and fade out and in while the palettes change
            val near = f.tintNear
            withTransform({ scale(1f, layout.poolRy / layout.poolRx, pivot = poolCenter) }) {
                drawCircle(poolBrush[near]!!, radius = layout.poolRx, center = poolCenter, alpha = f.glowAlpha * f.tintDip, blendMode = BlendMode.Plus)
            }
            val sb = f.bloomScale
            withTransform({ scale(layout.bloomRx / layout.bloomRy * sb, sb, pivot = bloomCenter) }) {
                drawCircle(bloomBrush[near]!!, radius = layout.bloomRy, center = bloomCenter, alpha = f.bloomAlpha * f.tintDip, blendMode = BlendMode.Plus)
            }
        }

        for (s in 0 until f.count) {
            fill(path, f, s)
            val li = f.layerOf[s]
            val sa = f.alphaOf[s]
            drawPath(path, layerBrushes[a][li], alpha = sa)
            if (mix > 0f) drawPath(path, layerBrushes[b][li], alpha = sa * mix)
            if (s == 0 && layout.rimWidth > 0f) drawPath(path, rimBrush[f.tintNear]!!, style = rimStroke)
        }

        val wisp = wispPath
        if (wisp != null) {
            val wb = wispBrush[f.tintNear]!!
            for (e in 0 until f.wispCount) {
                val h = f.wispH[e]
                withTransform({
                    translate(f.wispX[e], f.wispY[e])
                    rotate(f.wispRot[e] * RAD_TO_DEG, Offset.Zero)
                    scale(h, h, Offset.Zero)
                }) {
                    drawPath(wisp, wb, alpha = f.wispAlpha[e])
                }
            }
        }

        if (lights && f.coreAlpha > 0f) {
            val sc = f.coreScale
            withTransform({ scale(layout.coreRx / layout.coreRy * sc, sc, pivot = coreCenter) }) {
                drawCircle(coreBrush[f.tintNear]!!, radius = layout.coreRy, center = coreCenter, alpha = f.coreAlpha, blendMode = BlendMode.Plus)
            }
        }

        val glowBrush = emberGlowBrush
        for (e in 0 until f.emberCount) {
            val r = f.emberR[e]
            val gl = f.emberGlow[e]
            if (gl > 0f && glowBrush != null) {
                val gr = r * 3.2f
                withTransform({
                    translate(f.emberX[e], f.emberY[e])
                    scale(gr, gr, Offset.Zero)
                }) {
                    drawCircle(glowBrush, radius = 1f, center = Offset.Zero, alpha = gl, blendMode = BlendMode.Plus)
                }
            }
            drawCircle(Color(f.emberColor[e]), radius = r, center = Offset(f.emberX[e], f.emberY[e]), alpha = f.emberAlpha[e], blendMode = BlendMode.Plus)
        }

        val g = glint
        if (g != null) drawCircle(g, radius = layout.glintR * 3f, center = Offset(layout.glintX, layout.glintY))
    }

    /** Draws the still flame (sparks and wisps frozen) into [scope] at ([left], [top]) at loop position [phase] (the share picture). */
    fun drawAt(scope: DrawScope, left: Float, top: Float, phase: Float) {
        scope.translate(left, top) { draw(phase, still = true) }
    }
}
