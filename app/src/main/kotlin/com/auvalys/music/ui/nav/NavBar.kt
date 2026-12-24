package com.auvalys.music.ui.nav

import android.graphics.ColorMatrixColorFilter
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.CapsuleShape
import com.auvalys.music.ui.theme.GlassKind
import com.auvalys.music.ui.theme.GlassMaterial
import com.auvalys.music.ui.theme.GlassRuntime
import com.auvalys.music.ui.theme.LocalBackdrop
import com.auvalys.music.ui.theme.defaultGlassShadow
import com.auvalys.music.ui.theme.frameCapped
import com.auvalys.music.ui.theme.glass
import com.auvalys.music.ui.theme.safeLens
import com.auvalys.music.ui.theme.veilOf
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

private val tabLabels = listOf(R.string.look_tab_home, R.string.look_tab_search, R.string.look_tab_library, R.string.look_tab_you)

private fun tabIcon(i: Int, selected: Boolean = true): ImageVector = AuIcons.tab(i, selected)

/**
 * Folding of the Kaca bar on scroll (spec 5.5): the scrolled distance is summed per direction (reset when the direction
 * changes); it folds after 56 dp down and unfolds after 28 dp up or a pull at the top. Never consumes scroll.
 */
@Stable
class NavFold(private val foldPx: Float, private val unfoldPx: Float) {
    var folded by mutableStateOf(false)

    /** Set by the app root: Kaca, the setting on, the bar shown, the player closed. */
    var enabled by mutableStateOf(false)

    private var down = 0f
    private var up = 0f

    val connection =
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!enabled) {
                    if (folded) folded = false
                    return Offset.Zero
                }
                val dy = consumed.y
                if (dy < 0f) {
                    down += -dy
                    up = 0f
                    if (!folded && down > foldPx) folded = true
                } else if (dy > 0f) {
                    up += dy
                    down = 0f
                    if (folded && up > unfoldPx) folded = false
                }
                if (available.y > 0.5f && source == NestedScrollSource.UserInput && folded) {
                    folded = false
                    down = 0f
                }
                return Offset.Zero
            }
        }

    fun reset() {
        folded = false
        down = 0f
        up = 0f
    }
}

/** Actions behind the hidden and long-press gestures of the tab bar. */
class TabGestures(
    val onSearchLongPress: () -> Unit,
    /** Home held for 15 s: the hidden way into Settings. */
    val onHomeHeld: () -> Unit,
)

private fun easeOut(t: Float): Float = 1f - (1f - t) * (1f - t)

/**
 * Gooey merge of the bar and the folded pill (Android 12+): a blur of 10 dp x 4 x p x (1 - p) followed by an alpha
 * threshold (alpha' = 10 alpha - 5), so the two shapes join with a neck and pinch apart. Nothing at rest.
 */
private fun gooeyEffect(radiusPx: Float): androidx.compose.ui.graphics.RenderEffect? {
    if (Build.VERSION.SDK_INT < 31) return null
    val r = kotlin.math.floor(radiusPx)
    if (r < 1f) return null
    val blur = android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.DECAL)
    val matrix =
        android.graphics.ColorMatrix(
            floatArrayOf(
                1f, 0f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f, 0f,
                0f, 0f, 1f, 0f, 0f,
                0f, 0f, 0f, 10f, -5f * 255f,
            ),
        )
    return android.graphics.RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix), blur).asComposeRenderEffect()
}

/**
 * The Kaca bottom bar ("Liquid" tab bar, spec 4.4-4.6 and 5.4-5.5): a 72 dp glass capsule (60 slim) with 22 dp side
 * margins, 6 dp below its slot top. The puck rests as a flat 10 % tint one tab wide and 0.875 x the bar tall; touched,
 * it swells to 1.393x and turns into refracting glass that magnifies a hidden full-ink copy of the tabs, the bar swells
 * by 16 dp and a glow follows it. A tap swells the puck in place, opens the page and glides there (spring 0.86 / 380),
 * deflating within 0.35 tab. Folding retracts the bar towards the start edge while a separate glass circle grows.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GlassTabBar(nav: Navigator, slim: Boolean, fold: State<Float>, folded: Boolean, onUnfold: () -> Unit, gestures: TabGestures, modifier: Modifier = Modifier) {
    val c = Au.colors
    val material = Au.look.material
    val pageBackdrop = LocalBackdrop.current
    val barHeight = if (slim) 60.dp else 72.dp
    val iconSize = if (slim) 24.dp else 26.dp
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val longPressMs = LocalViewConfiguration.current.longPressTimeoutMillis
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val navState by rememberUpdatedState(nav)

    val pos = remember { Animatable(nav.tab.toFloat()) }
    val press = remember { Animatable(0f) }
    val sx = remember { Animatable(1f) }
    val sy = remember { Animatable(1f) }
    val glow = remember { Animatable(0f) }
    val shift = remember { Animatable(0f) }
    val dragVelocity = remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    var gliding by remember { mutableStateOf<Int?>(null) }
    var tapJob by remember { mutableStateOf<Job?>(null) }

    // the press glow belongs to a finger on the puck only; a tap on another tab swells the puck without it
    fun pressTo(on: Boolean, touched: Boolean = false) {
        scope.launch { frameCapped { press.animateTo(if (on) 1f else 0f, spring(dampingRatio = 1f, stiffness = 1000f)) } }
        scope.launch { frameCapped { sx.animateTo(if (on) 78f / 56f else 1f, spring(dampingRatio = 0.7f, stiffness = 520f)) } }
        scope.launch { frameCapped { sy.animateTo(if (on) 78f / 56f else 1f, spring(dampingRatio = 0.78f, stiffness = 520f)) } }
        if (touched || !on) scope.launch { glow.animateTo(if (on && touched) 1f else 0f, spring(dampingRatio = 0.5f, stiffness = 300f, visibilityThreshold = 0.001f)) }
    }

    /** Glides to [target]; the swell is released within 0.35 tab of it, or after at most 250 ms. */
    suspend fun glideTo(target: Int) {
        gliding = target
        val start = System.nanoTime()
        var released = false
        try {
            frameCapped {
                pos.animateTo(target.toFloat(), spring(dampingRatio = 0.86f, stiffness = 380f, visibilityThreshold = 0.001f)) {
                    if (!released && !held && (abs(value - target) < 0.35f || System.nanoTime() - start > 250_000_000L)) {
                        released = true
                        pressTo(false)
                    }
                }
            }
        } finally {
            if (!released && !held) pressTo(false)
            if (gliding == target) gliding = null
        }
    }

    // a tab change from elsewhere (back, shortcut, the rail): glide there
    LaunchedEffect(nav.tab) {
        if (!held && gliding != nav.tab && tapJob?.isActive != true && pos.value != nav.tab.toFloat()) glideTo(nav.tab)
    }

    fun tapTab(i: Int) {
        if (i == navState.tab) {
            navState.select(i)
            return
        }
        tapJob?.cancel()
        tapJob =
            scope.launch {
                // swell in place, build the page in the next frame, glide two frames later
                pressTo(true)
                withFrameNanos {}
                navState.select(i)
                withFrameNanos {}
                withFrameNanos {}
                glideTo(i)
            }
    }

    val tabCopy = rememberLayerBackdrop()
    val sampling = pageBackdrop != null && (material == GlassMaterial.LENS || material == GlassMaterial.BLUR)
    // At rest the puck is a flat tint and the hidden tab copy is never seen: neither samples the page then, so a scroll
    // does not replay the page into two extra layers every frame. Both start sampling the moment the puck is pressed.
    val pressing by remember { derivedStateOf { held || press.value > 0.0005f } }
    // the fold is read here only as two switches, so the bar is not recomposed (and its glass not rebuilt) every frame
    // of a fold
    val barShown by remember(fold) { derivedStateOf { fold.value < 0.9f } }
    val pillShown by remember(fold) { derivedStateOf { fold.value > 0.1f } }
    val sampleNow = sampling && pressing
    val combined = if (sampling) rememberCombinedBackdrop(pageBackdrop!!, tabCopy) else null
    val veil = veilOf(GlassKind.BAR, c.dark, material)

    BoxWithConstraints(modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 6.dp).height(barHeight)) {
        val density = LocalDensity.current
        val fullPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val barPx = with(density) { barHeight.toPx() }
        val padPx = with(density) { 4.dp.toPx() }
        val tabWidthPx = (fullPx - 2 * padPx) / 4f
        val puckH = barHeight * 0.875f
        val puckHpx = with(density) { puckH.toPx() }
        fun puckLeft(p: Float): Float = if (rtl) fullPx - padPx - (p + 1f) * tabWidthPx else padPx + p * tabWidthPx
        val glowCenterX = { puckLeft(pos.value) + tabWidthPx / 2f }
        // the bar swells by about 16 dp while the puck is pressed (remembered, so the glass keeps its node)
        val swellBlock: GraphicsLayerScope.() -> Unit =
            remember(fullPx) {
                {
                    val s = 1f + (16.dp.toPx() / fullPx) * press.value
                    scaleX = s
                    scaleY = s
                }
            }

        // one layer for the bar and the folded pill, so they can merge while folding
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = fold.value
                    renderEffect = if (p > 0f && p < 1f) gooeyEffect(10.dp.toPx() * 4f * p * (1f - p)) else null
                },
        ) {
            // ---- the open bar with its puck (not clipped: the swollen puck reaches past the bar's edges) ----
            if (barShown) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = fold.value
                            transformOrigin = TransformOrigin(if (rtl) 1f else 0f, 0.5f)
                            scaleX = 1f + (barPx / fullPx - 1f) * p
                            alpha = ((0.75f - p) / 0.2f).coerceIn(0f, 1f)
                            translationX = shift.value
                        }
                        // the drag starts only on the puck, at touch-down (no slop)
                        .pointerInput(folded) {
                            if (folded) return@pointerInput
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                val left = puckLeft(pos.value)
                                if (down.position.x < left || down.position.x > left + tabWidthPx) return@awaitEachGesture
                                down.consume()
                                tapJob?.cancel()
                                held = true
                                pressTo(true, touched = true)
                                val startPos = pos.value
                                val startTab = navState.tab
                                var accum = 0f
                                var moved = false
                                var longPressed = false
                                val tracker = VelocityTracker()
                                tracker.addPosition(down.uptimeMillis, down.position)
                                val longPress =
                                    if (startTab == Navigator.TAB_SEARCH) {
                                        scope.launch {
                                            kotlinx.coroutines.delay(longPressMs)
                                            if (!moved && held) {
                                                longPressed = true
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                gestures.onSearchLongPress()
                                            }
                                        }
                                    } else {
                                        null
                                    }
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        change.consume()
                                        break
                                    }
                                    val dx = change.positionChange().x
                                    change.consume()
                                    if (dx == 0f) continue
                                    accum += dx
                                    if (abs(accum) > touchSlop) moved = true
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                    val p = (startPos + (if (rtl) -accum else accum) / tabWidthPx).coerceIn(0f, 3f)
                                    dragVelocity.floatValue = tracker.calculateVelocity().x / tabWidthPx * (if (rtl) -1f else 1f)
                                    val f = (accum / fullPx).coerceIn(-1f, 1f)
                                    scope.launch {
                                        pos.snapTo(p)
                                        shift.snapTo(4.dp.toPx() * sign(f) * easeOut(abs(f)))
                                    }
                                }
                                longPress?.cancel()
                                held = false
                                dragVelocity.floatValue = 0f
                                scope.launch { shift.animateTo(0f, spring(dampingRatio = 1f, stiffness = 300f, visibilityThreshold = 0.5f)) }
                                if (!moved) {
                                    pressTo(false)
                                    scope.launch { frameCapped { pos.animateTo(startTab.toFloat(), spring(dampingRatio = 0.86f, stiffness = 380f)) } }
                                    if (!longPressed) navState.select(startTab)
                                } else {
                                    val target = pos.value.roundToInt().coerceIn(0, 3)
                                    scope.launch { glideTo(target) }
                                    if (target != navState.tab) {
                                        scope.launch {
                                            // the page changes two frames after the puck has left
                                            withFrameNanos {}
                                            withFrameNanos {}
                                            navState.select(target)
                                        }
                                    }
                                }
                            }
                        },
                ) {
                    // the bar glass; it swells by about 16 dp while the puck is pressed (the page under it stays put)
                    Box(
                        Modifier
                            .fillMaxSize()
                            .glass(CapsuleShape, GlassKind.BAR, layerBlock = swellBlock),
                    ) {
                        // press glow over the glass, under the icons
                        Box(Modifier.fillMaxSize().clip(CapsuleShape).drawBehind { drawPressGlow(glow.value, glowCenterX(), barPx) })
                        // the tabs
                        Row(Modifier.fillMaxSize().padding(4.dp)) {
                            for (i in 0..3) {
                                TabItem(
                                    index = i,
                                    selected = nav.tab == i,
                                    slim = slim,
                                    iconSize = iconSize,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                    enabled = !folded,
                                    onTap = { tapTab(i) },
                                    gestures = gestures,
                                )
                            }
                        }
                    }
                    // the hidden full-ink copy of the tabs that the puck shows (recorded, never drawn itself): the same
                    // bar glass and glow, icons and labels in full ink, growing to 1.2x with the press
                    if (sampleNow) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(puckH)
                                .align(Alignment.Center)
                                .graphicsLayer { alpha = 0f }
                                .layerBackdrop(tabCopy)
                                .drawBackdrop(
                                    backdrop = pageBackdrop!!,
                                    shape = { CapsuleShape },
                                    effects = {
                                        vibrancy()
                                        blur(8.dp.toPx())
                                        val p = press.value
                                        if (material == GlassMaterial.LENS && !GlassRuntime.transitioning && !GlassRuntime.lensFailed && p > 0.01f) {
                                            safeLens((24.dp.toPx() * p).coerceAtMost(size.minDimension / 2f), 24.dp.toPx() * p, depth = false)
                                        }
                                    },
                                    highlight = { Highlight.Default.copy(alpha = press.value) },
                                    shadow = null,
                                    onDrawSurface = {
                                        drawRect(veil)
                                        drawPressGlow(glow.value, glowCenterX(), barPx)
                                    },
                                )
                                .padding(horizontal = 4.dp),
                        ) {
                            for (i in 0..3) {
                                Column(
                                    Modifier.weight(1f).fillMaxHeight().graphicsLayer {
                                        val s = 1f + 0.2f * press.value
                                        scaleX = s
                                        scaleY = s
                                    },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Icon(tabIcon(i, nav.tab == i), null, tint = c.text, modifier = Modifier.size(iconSize))
                                    if (!slim) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(stringResource(tabLabels[i]), style = Au.type.label, color = c.text, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                    // the puck, above the tabs; its swell and stretch are a layer transform, so what it shows through its
                    // lens stays registered with the bar instead of being magnified a second time
                    Puck(
                        sampling = sampleNow,
                        material = material,
                        combined = combined,
                        modifier =
                            Modifier
                                .align(Alignment.CenterStart)
                                .layout { m, _ ->
                                    val w = tabWidthPx.roundToInt().coerceAtLeast(1)
                                    val h = puckHpx.roundToInt().coerceAtLeast(1)
                                    val placeable = m.measure(Constraints.fixed(w, h))
                                    layout(w, h) { placeable.place(0, 0) }
                                }
                                .graphicsLayer { translationX = puckLeft(pos.value) },
                        layerBlock = {
                            // velocity squash: v in fractions of the full travel per second
                            val v = abs(if (pos.isRunning) pos.velocity else dragVelocity.floatValue) / 3f
                            scaleX = sx.value / (1f - (0.075f * v).coerceIn(-0.2f, 0.2f))
                            scaleY = sy.value * (1f - (0.025f * v).coerceIn(-0.2f, 0.2f))
                        },
                        press = { press.value },
                    )
                }
            }
            // ---- the folded pill ----
            if (pillShown) {
                val pillInteractions = remember { MutableInteractionSource() }
                val pillPressed by pillInteractions.collectIsPressedAsState()
                val pillPress by animateFloatAsState(if (pillPressed) 0.94f else 1f, spring(dampingRatio = 0.6f, stiffness = 900f), label = "pill")
                Box(
                    Modifier
                        .size(barHeight)
                        .align(if (rtl) Alignment.CenterEnd else Alignment.CenterStart)
                        .graphicsLayer {
                            val p = fold.value
                            val s = (0.72f + 0.28f * p) * pillPress
                            scaleX = s
                            scaleY = s
                            alpha = ((p - 0.35f) / 0.2f).coerceIn(0f, 1f)
                        }
                        .glass(CapsuleShape, GlassKind.BAR)
                        .clip(CapsuleShape)
                        .combinedClickable(interactionSource = pillInteractions, indication = null, enabled = folded, onClick = onUnfold),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(tabIcon(nav.tab, true), stringResource(tabLabels[nav.tab]), tint = c.text, modifier = Modifier.size(26.dp))
                }
            }
        }
    }
}

/**
 * The press glow (4.5), added (Plus) over the glass and veil but under the icons, on the bar and on its hidden tab copy:
 * white 8 % over everything plus a radial white 15 % spot of 1.5 x the bar height around the puck's centre.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPressGlow(q: Float, centerX: Float, barHeightPx: Float) {
    if (q <= 0.001f) return
    drawRect(Color.White.copy(alpha = 0.08f * q), blendMode = BlendMode.Plus)
    drawRect(
        Brush.radialGradient(
            0f to Color.White.copy(alpha = 0.15f * q),
            0.5f to Color.White.copy(alpha = 0.15f * q),
            1f to Color.Transparent,
            center = Offset(centerX, size.height / 2f),
            radius = 1.5f * barHeightPx,
        ),
        blendMode = BlendMode.Plus,
    )
}

/**
 * The selection puck (4.4). At rest a flat tint (black 10 % light / white 10 % dark, fading with the press, plus black
 * 3 % x press). It always samples the page and the hidden tab copy; held, it refracts (lens 12 / 14 dp x press, lens
 * level only) and gets the library highlight and shadow at the press alpha and an 8 dp inner shadow. [layerBlock] (swell
 * and stretch) is applied as the backdrop's own layer, so the sampled picture is not scaled with it. Without a recording
 * it lifts as frost.
 */
@Composable
private fun Puck(
    sampling: Boolean,
    material: GlassMaterial,
    combined: com.kyant.backdrop.Backdrop?,
    modifier: Modifier,
    layerBlock: androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit,
    press: () -> Float,
) {
    val c = Au.colors
    val dark = c.dark
    val rest = if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.10f)
    if (sampling && combined != null) {
        Box(
            modifier.drawBackdrop(
                backdrop = combined,
                shape = { CapsuleShape },
                effects = {
                    val p = press()
                    if (material == GlassMaterial.LENS && !GlassRuntime.transitioning && !GlassRuntime.lensFailed && p > 0.01f) {
                        safeLens((12.dp.toPx() * p).coerceAtMost(size.minDimension / 2f), 14.dp.toPx() * p, depth = false)
                    }
                },
                highlight = { Highlight.Default.copy(alpha = press()) },
                shadow = { defaultGlassShadow(alpha = press()) },
                innerShadow = {
                    val p = press()
                    InnerShadow(radius = 8.dp * p, offset = DpOffset(0.dp, 8.dp * p), color = Color.Black.copy(alpha = 0.15f), alpha = p)
                },
                layerBlock = layerBlock,
                onDrawSurface = {
                    val p = press()
                    drawRect(rest, alpha = 1f - p)
                    drawRect(Color.Black.copy(alpha = 0.03f * p))
                },
            ),
        )
    } else {
        // frost puck: the same flat tint at rest; held, a 10 dp shadow, a pane, a top sheen and a 1 dp rim
        Box(
            modifier
                .graphicsLayer(layerBlock)
                .graphicsLayer {
                    val p = press()
                    shadowElevation = 10.dp.toPx() * p
                    shape = CapsuleShape
                    clip = false
                    ambientShadowColor = Color.Black.copy(alpha = 0.22f)
                    spotShadowColor = Color.Black.copy(alpha = 0.30f)
                }
                .clip(CapsuleShape)
                .drawBehind {
                    val p = press()
                    drawRect(rest, alpha = 1f - p)
                    if (p > 0f) {
                        drawRect(Color.White.copy(alpha = if (dark) 0.05f else 0.08f), alpha = p)
                        drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = if (dark) 0.12f else 0.40f), 0.45f to Color.Transparent), alpha = p)
                        val rim =
                            if (dark) listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.30f))
                            else listOf(Color.White.copy(alpha = 0.95f), Color.White.copy(alpha = 0.25f), Color.White.copy(alpha = 0.70f))
                        val r = size.height / 2f
                        drawRoundRect(
                            Brush.linearGradient(rim, start = Offset.Zero, end = Offset(size.width, size.height)),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(r),
                            style = Stroke(2.dp.toPx()),
                            alpha = p,
                        )
                    }
                },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TabItem(index: Int, selected: Boolean, slim: Boolean, iconSize: Dp, modifier: Modifier, enabled: Boolean, onTap: () -> Unit, gestures: TabGestures) {
    val c = Au.colors
    val haptic = LocalHapticFeedback.current
    // ink, the others ink at 62 %; switches instantly with the route (Kaca)
    val tint = if (selected) c.text else c.text.copy(alpha = 0.62f)
    Column(
        modifier
            .semantics { role = Role.Tab }
            .then(if (index == Navigator.TAB_HOME && enabled) Modifier.holdFor15s(gestures.onHomeHeld) else Modifier)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                onClick = onTap,
                onLongClick = if (index == Navigator.TAB_SEARCH) ({
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    gestures.onSearchLongPress()
                }) else null,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(tabIcon(index, selected), stringResource(tabLabels[index]), tint = tint, modifier = Modifier.size(iconSize))
        if (!slim) {
            Spacer(Modifier.height(2.dp))
            Text(stringResource(tabLabels[index]), style = Au.type.label, color = tint, maxLines = 1)
        }
    }
}

/** The minimal bottom bar: full width, a hairline on top and a short accent line over the chosen tab. */
@Composable
fun MinimalTabBar(nav: Navigator, slim: Boolean, gestures: TabGestures, modifier: Modifier = Modifier) {
    val c = Au.colors
    val line = c.line
    Row(
        modifier
            .fillMaxSize()
            .background(c.background)
            .drawBehind { drawRect(line, size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx())) },
    ) {
        for (i in 0..3) {
            val selected = nav.tab == i
            val mark = if (selected) c.accent else Color.Transparent
            TabItem(
                index = i,
                selected = selected,
                slim = slim,
                iconSize = 24.dp,
                modifier =
                    Modifier.weight(1f).fillMaxHeight().drawBehind {
                        val w = 20.dp.toPx()
                        drawRect(mark, topLeft = Offset((size.width - w) / 2f, 0f), size = androidx.compose.ui.geometry.Size(w, 3.dp.toPx()))
                    },
                enabled = true,
                onTap = { nav.select(i) },
                gestures = gestures,
            )
        }
    }
}

/** Holding the element for 15 s runs [action] (hidden shortcut; never a normal long-press). */
private fun Modifier.holdFor15s(action: () -> Unit): Modifier =
    this.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // Watch the raw pointer in the Initial pass (before the tab's own click handler consumes it) until every
            // finger is lifted.
            val lifted =
                withTimeoutOrNull(15_000L) {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                    } while (event.changes.any { it.pressed })
                    true
                }
            if (lifted == null) action()
        }
    }

/**
 * The Datar bottom bar (spec 5.6): a 62 dp capsule (52 slim) with 22 dp corners, surface-1 with a 1 dp divider border,
 * 5 dp inner padding. One 17 dp pill glides between the tabs and widens by its closeness to each one (46 dp + label),
 * so the label of the tab it sits on opens; a drag moves it with a rubber band past the ends and a tick per tab; the
 * release projects 0.18 s ahead. The whole capsule grows 1.4 % while touched.
 */
@Composable
fun FlatTabBar(nav: Navigator, slim: Boolean, gestures: TabGestures, modifier: Modifier = Modifier) {
    val c = Au.colors
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val navState by rememberUpdatedState(nav)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val longPressMs = LocalViewConfiguration.current.longPressTimeoutMillis
    val shape = RoundedCornerShape(22.dp)
    val pillShape = RoundedCornerShape(17.dp)
    val pos = remember { Animatable(nav.tab.toFloat()) }
    val pressA = remember { Animatable(0f) }
    val stretch = remember { Animatable(0f) }
    var dragging by remember { mutableStateOf(false) }
    // on the frame-capped clock: the long frame that builds the new page becomes a pause, not a jump of the pill
    LaunchedEffect(nav.tab) { if (!dragging) frameCapped { pos.animateTo(nav.tab.toFloat(), spring(dampingRatio = 0.58f, stiffness = 380f)) } }

    val labelStyle = Au.type.button
    val measurer = rememberTextMeasurer()
    val labels = tabLabels.map { stringResource(it) }
    val density = LocalDensity.current
    val labelWidths = remember(labels, labelStyle, density) { labels.map { measurer.measure(it, labelStyle).size.width.toFloat() } }

    fun closeness(i: Int): Float = (1f - abs(pos.value - i)).coerceIn(0f, 1f)

    Box(
        modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 6.dp)
            .height(if (slim) 52.dp else 62.dp)
            .graphicsLayer {
                val s = 1f + 0.014f * pressA.value
                scaleX = s
                scaleY = s
            }
            .glass(shape, GlassKind.BAR, material = GlassMaterial.FLAT)
            // the pill never shows outside the capsule (at the first and last tab it is wider than the room left)
            .clip(shape)
            .padding(5.dp),
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        scope.launch { pressA.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 700f)) }
                        val tabW = size.width / 4f
                        fun tabAt(x: Float) = ((if (rtl) size.width - x else x) / tabW).toInt().coerceIn(0, 3)
                        var longJob: Job? = null
                        var longDone = false
                        if (tabAt(down.position.x) == Navigator.TAB_SEARCH) {
                            longJob =
                                scope.launch {
                                    kotlinx.coroutines.delay(longPressMs)
                                    longDone = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    gestures.onSearchLongPress()
                                }
                        }
                        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { ch, _ -> ch.consume() }
                        longJob?.cancel()
                        if (drag == null) {
                            scope.launch { pressA.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = 520f)) }
                            val up = currentEvent.changes.firstOrNull { it.id == down.id }
                            if (!longDone && up != null && !up.pressed) navState.select(tabAt(down.position.x))
                            return@awaitEachGesture
                        }
                        dragging = true
                        val tracker = VelocityTracker()
                        val start = pos.value
                        var total = drag.position.x - down.position.x
                        var nearest = navState.tab
                        fun follow() {
                            val raw = start + (if (rtl) -total else total) / tabW
                            // past the ends the pill moves at 45 % of the finger, at most 0.28 tab
                            val shown =
                                when {
                                    raw < 0f -> (raw * 0.45f).coerceAtLeast(-0.28f)
                                    raw > 3f -> (3f + (raw - 3f) * 0.45f).coerceAtMost(3.28f)
                                    else -> raw
                                }
                            scope.launch { pos.snapTo(shown) }
                            val n = shown.roundToInt().coerceIn(0, 3)
                            if (n != nearest) {
                                nearest = n
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                        follow()
                        horizontalDrag(drag.id) { ch ->
                            ch.consume()
                            total += ch.positionChange().x
                            tracker.addPosition(ch.uptimeMillis, ch.position)
                            val v = abs(tracker.calculateVelocity().x)
                            scope.launch { stretch.snapTo((v / (9f * tabW)).coerceIn(0f, 1f)) }
                            follow()
                        }
                        dragging = false
                        val v = tracker.calculateVelocity().x * (if (rtl) -1f else 1f)
                        val projected = pos.value + v / tabW * 0.18f
                        val target = projected.roundToInt().coerceIn(0, 3)
                        scope.launch { stretch.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 500f)) }
                        scope.launch { pressA.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = 520f)) }
                        scope.launch { pos.animateTo(target.toFloat(), spring(dampingRatio = 0.55f, stiffness = 360f)) }
                        if (target != navState.tab) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            navState.select(target)
                        }
                    }
                },
        ) {
            val tabW = constraints.maxWidth / 4f
            val gap = with(density) { 8.dp.toPx() }
            val base = with(density) { 46.dp.toPx() }
            // the pill
            Box(
                Modifier
                    .layout { m, cons ->
                        var w = base
                        for (i in 0..3) w += closeness(i) * (labelWidths[i] + gap)
                        val wi = w.roundToInt()
                        val placeable = m.measure(Constraints.fixed(wi, cons.maxHeight))
                        layout(wi, cons.maxHeight) {
                            val cx = (pos.value + 0.5f) * tabW
                            val x = if (rtl) constraints.maxWidth - cx - wi / 2f else cx - wi / 2f
                            placeable.place(x.roundToInt(), 0)
                        }
                    }
                    .graphicsLayer {
                        scaleX = 1f + 0.07f * pressA.value + 0.12f * stretch.value
                        scaleY = 1f + 0.05f * pressA.value
                    }
                    .clip(pillShape)
                    .background(c.text.copy(alpha = 0.07f))
                    .border(1.dp, c.text.copy(alpha = 0.16f), pillShape),
            )
            Row(Modifier.fillMaxSize()) {
                for (i in 0..3) {
                    val active = if (dragging) pos.value.roundToInt() == i else nav.tab == i
                    val tint by animateColorAsState(if (active) c.text else c.text.copy(alpha = 0.62f), tween(180), label = "tint")
                    val scale by animateFloatAsState(if (active) 1.12f else 1f, spring(dampingRatio = 0.45f, stiffness = 1500f), label = "tab")
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .semantics { role = Role.Tab }
                            .then(if (i == Navigator.TAB_HOME) Modifier.holdFor15s(gestures.onHomeHeld) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(Modifier.wrapUnbounded(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                tabIcon(i, active),
                                labels[i],
                                tint = tint,
                                modifier = Modifier.size(24.dp).graphicsLayer { scaleX = scale; scaleY = scale },
                            )
                            if (!slim) {
                                Text(
                                    labels[i],
                                    style = labelStyle,
                                    color = tint,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier =
                                        Modifier
                                            .layout { m, _ ->
                                                val cl = closeness(i)
                                                val placeable = m.measure(Constraints())
                                                val w = ((placeable.width + gap) * cl).roundToInt()
                                                layout(w, placeable.height) { placeable.placeRelative((gap * cl).roundToInt(), 0) }
                                            }
                                            .graphicsLayer { alpha = (1.3f * closeness(i) - 0.3f).coerceIn(0f, 1f) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Lets a centred row grow wider than its tab (the open label may overlap the neighbours). */
private fun Modifier.wrapUnbounded(): Modifier =
    this.layout { m, cons ->
        val placeable = m.measure(Constraints(maxHeight = cons.maxHeight))
        layout(cons.maxWidth.coerceAtMost(placeable.width).coerceAtLeast(0), placeable.height) {
            placeable.place((cons.maxWidth.coerceAtMost(placeable.width) - placeable.width) / 2, 0)
        }
    }

/** Width of the side rail's own column (a camera cutout or sideways navigation bar beside it comes on top). */
val RailWidth: Dp = 80.dp

/**
 * The side rail in landscape and on wide windows (spec 5.7): an 80 dp rail, the four icons without labels, centred as a
 * group; selected = ink on a 56 x 32 dp pill of ink 10 %, others ink 62 %. Since 2026-12-02 it wears the page colour
 * (black with pure black) and the pages' cover [shade], so it reads as part of the page instead of a white strip; a
 * camera cutout or a sideways navigation bar at its side widens it by [startInset] (before, the navigation bar's width
 * was taken from inside the 80 dp and squeezed the icons on phones with three-button navigation).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SideRail(
    nav: Navigator,
    gestures: TabGestures,
    modifier: Modifier = Modifier,
    startInset: Dp = 0.dp,
    shade: (androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit)? = null,
) {
    val c = Au.colors
    val haptic = LocalHapticFeedback.current
    Column(
        modifier
            .fillMaxHeight()
            .background(if (c.pureBlack) Color.Black else c.background)
            .then(if (shade != null) Modifier.drawBehind(shade) else Modifier)
            .padding(start = startInset)
            .width(RailWidth)
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        for (i in 0..3) {
            val selected = nav.tab == i
            val tint = if (selected) c.text else c.text.copy(alpha = 0.62f)
            Box(
                Modifier
                    .semantics { role = Role.Tab }
                    .then(if (i == Navigator.TAB_HOME) Modifier.holdFor15s(gestures.onHomeHeld) else Modifier)
                    .size(56.dp, 32.dp)
                    .clip(CapsuleShape)
                    .background(if (selected) c.text.copy(alpha = 0.10f) else Color.Transparent)
                    .combinedClickable(
                        onClick = { nav.select(i) },
                        onLongClick = if (i == Navigator.TAB_SEARCH) ({
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            gestures.onSearchLongPress()
                        }) else null,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(tabIcon(i, selected), stringResource(tabLabels[i]), tint = tint, modifier = Modifier.size(24.dp))
            }
        }
    }
}
