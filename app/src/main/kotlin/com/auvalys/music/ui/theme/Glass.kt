package com.auvalys.music.ui.theme

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Density
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.graph
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.Shadow

/**
 * How much of the Liquid Glass look the bar surfaces (navigation bar, folded pill, puck, mini player) get right now
 * (spec 4.12, first match wins):
 * - FLAT: the Datar look.
 * - FROST: nothing is sampled (Android 8-11, or "Efek kaca (blur)" off): an almost opaque body with sheen, floor,
 *   bevelled rim, hairline and a real elevation shadow.
 * - BLUR: saturation + heavier blur of the recorded page (Android 12, lens off, low-RAM, battery saver, animations off,
 *   app hidden, or a lens that failed once).
 * - LENS: saturation + light blur + refraction with depth and colour fringe (Android 13+).
 * Controls inside pages never sample (control glass, 4.8) and overlays are opaque (4.9) on every version.
 */
enum class GlassMaterial { LENS, BLUR, FROST, FLAT }

/** Kinds of glass, each with its own recipe (spec 4.4). */
enum class GlassKind { BAR, MINI, CONTROL, PUCK }

/** Process-wide switches the glass reads while drawing (read in draw lambdas, so changes only redraw). */
object GlassRuntime {
    /**
     * The full player sheet is about to move, moving or closing (from a finger that rests on the mini player's own
     * surface, a drag or an animation of the sheet, until 200 ms after it is back at rest): every lens surface draws at
     * the blur level meanwhile (7A.6). Never set by playback, by a tap on one of the mini player's buttons or by a swipe
     * that changes the song (4.12.1).
     */
    var transitioning by mutableStateOf(false)

    /** Set when a lens shader failed once; the whole process stays at the blur level. */
    var lensFailed by mutableStateOf(false)
}

object GlassDevice {
    /** The system's low-RAM flag only (the lens policy, 4.12). */
    fun lowRam(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
        return am.isLowRamDevice
    }

    /** Android Go and similar phones. */
    fun veryLowRam(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
        return am.isLowRamDevice || am.memoryClass < 96
    }

    /**
     * Default of the "Efek kaca (blur)" switch on a fresh install (4.13): on only for Android 13+, not a low-RAM device
     * and an app heap class of at least 192 MB; every Android 12 phone and mid-range phone starts with frost.
     */
    fun blurByDefault(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        return Build.VERSION.SDK_INT >= 33 && !am.isLowRamDevice && am.memoryClass >= 192
    }

    fun animationsOff(context: Context): Boolean =
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
}

/** The page content glass bars sample from (set by the app root). */
val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/**
 * The level policy of spec 4.12 as a pure function (first match wins). Its inputs are the user's settings and the
 * phone's own state only: nothing that playback changes (playing, paused, buffering, a new song, progress ticks) is an
 * input, so the same inputs give the same material whatever the player does (4.12.1).
 */
internal object GlassPolicy {
    fun material(
        glassStyle: Boolean,
        sdk: Int,
        blurOn: Boolean,
        lensOn: Boolean,
        lowRam: Boolean,
        powerSave: Boolean,
        animationsOff: Boolean,
        visible: Boolean,
        lensFailed: Boolean,
    ): GlassMaterial {
        if (!glassStyle) return GlassMaterial.FLAT
        if (sdk < 31 || !blurOn) return GlassMaterial.FROST
        val lens = lensOn && sdk >= 33 && !lowRam && !powerSave && !animationsOff && visible && !lensFailed
        return if (lens) GlassMaterial.LENS else GlassMaterial.BLUR
    }
}

@Composable
internal fun rememberGlassMaterial(glassStyle: Boolean): GlassMaterial {
    val context = LocalContext.current
    val blurOn = com.auvalys.music.feature.performance.PerfMode.current.glassBlur
    val lensOn = com.auvalys.music.feature.performance.PerfMode.current.glassLens
    val powerSave = rememberPowerSave()
    val lowRam = remember { GlassDevice.lowRam(context) }
    // the app in front (lens only while visible); the animator scale is re-read whenever the app comes back
    var visible by remember { mutableStateOf(true) }
    var resumes by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        visible = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        val observer =
            LifecycleEventObserver { _, event ->
                visible = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                if (event == Lifecycle.Event.ON_START) resumes++
            }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val animationsOff = remember(powerSave, resumes) { GlassDevice.animationsOff(context) }
    return GlassPolicy.material(
        glassStyle = glassStyle,
        sdk = Build.VERSION.SDK_INT,
        blurOn = blurOn,
        lensOn = lensOn,
        lowRam = lowRam,
        powerSave = powerSave,
        animationsOff = animationsOff,
        visible = visible,
        lensFailed = GlassRuntime.lensFailed,
    )
}

/** Battery saver, followed live. */
@Composable
fun rememberPowerSave(): Boolean {
    val context = LocalContext.current
    val pm = remember { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    var on by remember { mutableStateOf(pm?.isPowerSaveMode == true) }
    DisposableEffect(pm) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(c: Context?, i: Intent?) {
                    on = pm?.isPowerSaveMode == true
                }
            }
        runCatching { context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)) }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return on
}

/**
 * True when the page area is recorded for the bar glass to sample: only at the blur and lens levels (Android 12+ with
 * the blur setting on). Otherwise nothing is recorded at all and the bars use frost (4.2).
 */
@Suppress("UNUSED_PARAMETER")
fun glassSamples(material: GlassMaterial, context: Context): Boolean = material == GlassMaterial.LENS || material == GlassMaterial.BLUR

/** Tier-1 veil (4.4): white 58 % on light pages, #101216 at 62 % on dark ones; the lens level uses x0.72 (bar) / x0.78 (mini). */
internal fun veilOf(kind: GlassKind, dark: Boolean, material: GlassMaterial): Color {
    val base = if (dark) Color(0xFF101216).copy(alpha = 0.62f) else Color.White.copy(alpha = 0.58f)
    val factor =
        if (material == GlassMaterial.LENS) {
            when (kind) {
                GlassKind.BAR, GlassKind.PUCK -> 0.72f
                GlassKind.MINI -> 0.78f
                GlassKind.CONTROL -> 1f
            }
        } else {
            1f
        }
    return base.copy(alpha = base.alpha * factor)
}

/** The library's default shadow as the old app used it: radius 24 dp, offset (0, 4 dp), black 10 %. */
internal fun defaultGlassShadow(alpha: Float = 1f): Shadow = Shadow(radius = 24.dp, offset = DpOffset(0.dp, 4.dp), color = Color.Black.copy(alpha = 0.10f), alpha = alpha)

/** The mini player's rim: 0.9 dp, the default angled style in white 95 % (light) / 60 % (dark). */
internal fun miniHighlight(dark: Boolean): Highlight =
    Highlight(width = 0.9.dp, blurRadius = 0.45.dp, alpha = 1f, style = HighlightStyle.Default(color = Color.White.copy(alpha = if (dark) 0.60f else 0.95f)))

/** Runs the lens; a shader that cannot be built switches the whole process to the blur level. */
internal fun BackdropEffectScope.safeLens(height: Float, amount: Float, depth: Boolean): Boolean =
    try {
        lens(height, amount, depthEffect = depth, chromaticAberration = true)
        true
    } catch (t: Throwable) {
        GlassRuntime.lensFailed = true
        false
    }

/**
 * A glass surface in [shape] (spec 4.4-4.11). Bars (BAR, MINI, PUCK) sample the recorded page at the lens or blur
 * level, or fall back to frost; CONTROL is the cheap translucent control glass (never sampled, [strong] for floating
 * buttons); FLAT is the Datar look (surface-1, with a 1 dp divider border for the bar). [tint] is ignored: the old
 * app never tinted the bar or mini player glass with the cover.
 */
@Composable
fun Modifier.glass(
    shape: Shape,
    kind: GlassKind,
    tint: Color = Color.Unspecified,
    material: GlassMaterial = Au.look.material,
    elevation: Dp = if (kind == GlassKind.CONTROL || kind == GlassKind.PUCK) 0.dp else 12.dp,
    strong: Boolean = false,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
): Modifier {
    val palette = Au.colors
    val dark = palette.dark
    if (kind == GlassKind.CONTROL) return this.controlGlass(shape, palette, glass = material != GlassMaterial.FLAT, strong = strong)
    val backdrop = LocalBackdrop.current
    // a transform of the surface itself (the bar's swell): the sampled page stays in place under it
    val layered = if (layerBlock != null && (backdrop == null || material == GlassMaterial.FROST || material == GlassMaterial.FLAT)) this.graphicsLayer(layerBlock) else this
    return when {
        material == GlassMaterial.FLAT -> layered.flatSurface(shape, palette, border = kind == GlassKind.BAR)
        backdrop == null || material == GlassMaterial.FROST -> layered.frost(shape, dark, palette, elevation)
        else -> {
            val scaled = if (kind == GlassKind.BAR || kind == GlassKind.MINI) rememberScaledBackdrop(backdrop) else null
            // kept across recompositions: a new element would rebuild the effect chain (blur, lens shader) of the node
            val sampled =
                remember(backdrop, scaled, shape, kind, dark, material, elevation, layerBlock) {
                    Modifier.barGlass(backdrop, shape, kind, dark, material, elevation, layerBlock, scaled)
                }
            this.then(sampled)
        }
    }
}

/** Bar glass at the lens or blur level (4.4). */
private fun Modifier.barGlass(
    backdrop: Backdrop,
    shape: Shape,
    kind: GlassKind,
    dark: Boolean,
    material: GlassMaterial,
    elevation: Dp,
    layerBlock: (GraphicsLayerScope.() -> Unit)?,
    scaled: ScaledBackdrop?,
): Modifier {
    val lensVeil = veilOf(kind, dark, GlassMaterial.LENS)
    val blurVeil = veilOf(kind, dark, GlassMaterial.BLUR)
    val lensAllowed = material == GlassMaterial.LENS
    // the old capture scale (4.2): the bar samples at 0.5 and the mini player at 0.35 of their pixels; saturation and
    // blur run on that small picture, the lens, veil, rim and shadow at full size
    if (scaled != null) {
        scaled.scale = if (kind == GlassKind.MINI) 0.35f else 0.5f
        scaled.saturation = if (kind == GlassKind.MINI) 1.6f else 1.5f
        // read while drawing, so a change of level (lens <-> blur) re-records the picture
        scaled.radius = {
            val lensNow = lensAllowed && !GlassRuntime.transitioning && !GlassRuntime.lensFailed
            when {
                kind == GlassKind.MINI -> 8.dp.toPx()
                lensNow -> 10.dp.toPx()
                else -> 20.dp.toPx()
            }
        }
    }
    return this.drawBackdrop(
        backdrop = scaled ?: backdrop,
        shape = { shape },
        effects = {
            val useLens = lensAllowed && !GlassRuntime.transitioning && !GlassRuntime.lensFailed
            when (kind) {
                GlassKind.MINI -> {
                    if (scaled == null) {
                        colorControls(saturation = 1.6f)
                        blur(8.dp.toPx())
                    }
                    if (useLens) safeLens(18.dp.toPx().coerceAtMost(size.minDimension / 2f), 22.dp.toPx(), depth = true)
                }
                GlassKind.PUCK -> {
                    vibrancy()
                    if (useLens) safeLens(12.dp.toPx().coerceAtMost(size.minDimension / 2f), 14.dp.toPx(), depth = false)
                }
                else -> {
                    if (scaled == null) {
                        vibrancy()
                        blur(if (useLens) 10.dp.toPx() else 20.dp.toPx())
                    }
                    if (useLens) safeLens(24.dp.toPx().coerceAtMost(size.minDimension / 2f), 24.dp.toPx(), depth = true)
                }
            }
        },
        highlight = { if (kind == GlassKind.MINI) miniHighlight(dark) else Highlight.Default },
        shadow = if (elevation > 0.dp) ({ defaultGlassShadow() }) else null,
        layerBlock = layerBlock,
        onDrawSurface = {
            val lensNow = lensAllowed && !GlassRuntime.transitioning && !GlassRuntime.lensFailed
            drawRect(if (lensNow) lensVeil else blurVeil)
        },
    )
}

/**
 * The old app's capture scale (4.2): [source] is drawn into a small layer at [scale] of the surface's pixels (with a
 * margin for the blur), saturated and blurred there with the radius times the scale, and stretched back over the
 * surface. The blur works on a quarter (0.5) or an eighth (0.35) of the pixels and looks the same; the surface's own
 * effects (the lens) then run on the stretched picture. Android 12+ only (the bars sample only there).
 */
internal class ScaledBackdrop(private val source: Backdrop, private val layer: GraphicsLayer) : Backdrop {
    var scale: Float = 0.5f
    var saturation: Float = 1.5f

    /** The blur radius in px of the full-size surface (multiplied by [scale] when applied). */
    var radius: Density.() -> Float = { 0f }
    private var madeFor = -1f
    private var madeSat = -1f

    override val isCoordinatesDependent: Boolean get() = source.isCoordinatesDependent

    override fun DrawScope.drawBackdrop(density: Density, coordinates: LayoutCoordinates?, layerBlock: (GraphicsLayerScope.() -> Unit)?) {
        val s = scale.coerceIn(0.1f, 1f)
        val r = density.radius() * s
        if (r != madeFor || saturation != madeSat) {
            layer.renderEffect = scaledBlur(r, saturation)
            madeFor = r
            madeSat = saturation
        }
        val pad = kotlin.math.ceil(r * 2f)
        val full = size
        val w = (kotlin.math.ceil(full.width * s) + 2 * pad).toInt().coerceAtLeast(1)
        val h = (kotlin.math.ceil(full.height * s) + 2 * pad).toInt().coerceAtLeast(1)
        val src = source
        layer.record(density, layoutDirection, IntSize(w, h)) {
            translate(pad, pad) {
                scale(s, s, pivot = Offset.Zero) {
                    // the source maps the surface's own coordinates (and the pivot of its transform) from this size
                    val saved = drawContext.size
                    drawContext.size = full
                    with(src) { drawBackdrop(density, coordinates, layerBlock) }
                    drawContext.size = saved
                }
            }
        }
        scale(1f / s, 1f / s, pivot = Offset.Zero) {
            translate(-pad, -pad) { drawLayer(layer) }
        }
    }
}

/** Saturation (luma weights 0.213 / 0.715 / 0.072, as the library's vibrancy) followed by a blur of [radius] px. */
private fun scaledBlur(radius: Float, saturation: Float): androidx.compose.ui.graphics.RenderEffect? {
    if (Build.VERSION.SDK_INT < 31) return null
    val k = 1f - saturation
    val lr = 0.213f * k
    val lg = 0.715f * k
    val lb = 0.072f * k
    val matrix =
        android.graphics.ColorMatrix(
            floatArrayOf(
                lr + saturation, lg, lb, 0f, 0f,
                lr, lg + saturation, lb, 0f, 0f,
                lr, lg, lb + saturation, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
    val color = android.graphics.RenderEffect.createColorFilterEffect(android.graphics.ColorMatrixColorFilter(matrix))
    val effect =
        if (radius >= 0.5f) android.graphics.RenderEffect.createBlurEffect(radius, radius, color, android.graphics.Shader.TileMode.CLAMP) else color
    return effect.asComposeRenderEffect()
}

/** A capture-scale wrapper of [source] for one surface (null below Android 12, where nothing is sampled). */
@Composable
internal fun rememberScaledBackdrop(source: Backdrop): ScaledBackdrop? {
    if (Build.VERSION.SDK_INT < 31) return null
    val layer = rememberGraphicsLayer()
    return remember(source, layer) { ScaledBackdrop(source, layer) }
}

/**
 * Frost (4.7), the bars without a recording: body surface-1 at 97 % (+ white 5 % lift in dark), a top sheen and a
 * darker floor under the content; a 0.6 dp hairline and a 0.9 dp bevelled rim over it; a real 12 dp elevation shadow.
 */
private fun Modifier.frost(shape: Shape, dark: Boolean, palette: Palette, elevation: Dp): Modifier {
    val body = palette.surface.copy(alpha = 0.97f)
    val lift = if (dark) Color.White.copy(alpha = 0.05f) else Color.Transparent
    val sheenTop = Color.White.copy(alpha = if (dark) 0.07f else 0.50f)
    val floor = Color.Black.copy(alpha = if (dark) 0.14f else 0.035f)
    val hairline = if (dark) Color.White.copy(alpha = 0.05f) else Color(0xFF0E1116).copy(alpha = 0.10f)
    val rimStops =
        if (dark) arrayOf(0f to Color.White.copy(alpha = 0.28f), 0.45f to Color.White.copy(alpha = 0.03f), 0.70f to Color.White.copy(alpha = 0.03f), 1f to Color.White.copy(alpha = 0.12f))
        else arrayOf(0f to Color.White.copy(alpha = 0.95f), 0.45f to Color.White.copy(alpha = 0.22f), 0.70f to Color.White.copy(alpha = 0.22f), 1f to Color.White.copy(alpha = 0.60f))
    val shadowed =
        if (elevation > 0.dp) {
            this.shadow(
                elevation,
                shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = if (dark) 0.32f else 0.10f),
                spotColor = Color.Black.copy(alpha = if (dark) 0.44f else 0.16f),
            )
        } else {
            this
        }
    return shadowed.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val path = outlinePath(outline)
        val sheen = Brush.verticalGradient(0f to sheenTop, 0.55f to Color.Transparent)
        val floorBrush = Brush.verticalGradient(0.55f to Color.Transparent, 1f to floor)
        val rim = Brush.linearGradient(*rimStops, start = Offset.Zero, end = Offset(size.width, size.height))
        // strokes on the outline are twice as wide and clipped, so exactly the width shows inside the edge
        val hairStroke = Stroke(0.6.dp.toPx() * 2f)
        val rimStroke = Stroke(0.9.dp.toPx() * 2f)
        onDrawWithContent {
            clipPath(path) {
                drawRect(body)
                drawRect(lift)
                drawRect(sheen)
                drawRect(floorBrush)
            }
            drawContent()
            clipPath(path) {
                drawPath(path, hairline, style = hairStroke)
                drawPath(path, rim, style = rimStroke)
            }
        }
    }
}

/**
 * Control glass (4.8): a translucent fill (dark white 12 %, strong 18 %; light ink 7 % + white 46 %, strong 72 %) and a
 * light-following 1 dp rim over the content in three passes (base ring, light spot at 12 % x 5 %, glint at 88 % x
 * 95 %). Never sampled, no shadow. Datar: surface-2, no rim.
 */
fun Modifier.controlGlass(shape: Shape, palette: Palette, glass: Boolean = true, strong: Boolean = false): Modifier {
    if (!glass) {
        return this.drawWithCache {
            val path = outlinePath(shape.createOutline(size, layoutDirection, this))
            onDrawWithContent {
                clipPath(path) { drawRect(palette.surfaceHigh) }
                drawContent()
            }
        }
    }
    val dark = palette.dark
    val ink = Color(0xFF0E1116)
    val film = if (dark) Color.Transparent else ink.copy(alpha = 0.07f)
    val fill = Color.White.copy(alpha = if (dark) (if (strong) 0.18f else 0.12f) else (if (strong) 0.72f else 0.46f))
    val lo = if (dark) 0.06f else 0.28f
    val hi = if (dark) 0.34f else 0.98f
    val glintA = if (dark) 0.40f else 0.65f
    return this.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val path = outlinePath(outline)
        val longer = maxOf(size.width, size.height).coerceAtLeast(1f)
        val base = Brush.linearGradient(listOf(Color.White.copy(alpha = lo), Color.White.copy(alpha = lo * 0.6f)), start = Offset.Zero, end = Offset(size.width, size.height))
        val spot =
            Brush.radialGradient(
                0f to Color.White.copy(alpha = hi),
                0.5f to Color.White.copy(alpha = hi * 0.35f),
                1f to Color.Transparent,
                center = Offset(size.width * 0.12f, size.height * 0.05f),
                radius = longer * 0.75f,
            )
        val glint =
            Brush.radialGradient(
                0f to Color.White.copy(alpha = glintA),
                0.5f to Color.White.copy(alpha = 0.12f),
                1f to Color.Transparent,
                center = Offset(size.width * 0.88f, size.height * 0.95f),
                radius = longer * 0.5f,
            )
        val rim = Stroke(2.dp.toPx())
        onDrawWithContent {
            clipPath(path) {
                drawRect(film)
                drawRect(fill)
            }
            drawContent()
            clipPath(path) {
                drawPath(path, base, style = rim)
                drawPath(path, spot, style = rim)
                drawPath(path, glint, style = rim)
            }
        }
    }
}

/**
 * The opaque overlay pane of sheets, dialogs and menus (tier 3, 4.9): surface-1, the cover tint at 6 % in Sampul,
 * and in Kaca a 1 dp full-width line along the top edge (white 70 % light / 10 % dark) behind the content.
 */
@Composable
fun Modifier.overlaySurface(shape: Shape, topHighlight: Boolean = Au.look.glass): Modifier {
    val c = Au.colors
    val fill = overlayColor(c)
    val line = Color.White.copy(alpha = if (c.dark) 0.10f else 0.70f)
    return this.drawWithCache {
        val path = outlinePath(shape.createOutline(size, layoutDirection, this))
        onDrawWithContent {
            clipPath(path) {
                drawRect(fill)
                if (topHighlight) drawRect(line, size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx()))
            }
            drawContent()
        }
    }
}

/** The overlay fill: opaque surface-1 plus the clamped cover tint at 6 % (Warna = Sampul). */
fun overlayColor(c: Palette): Color = if (c.coverTint.isSpecified) lerp(c.sheet, c.coverTint, 0.06f) else c.sheet

/**
 * The frosted strip behind the transparent top bar of the main tabs (4.4 "Top fade"): with a recording the page blurred
 * by 16 dp under a page-colour veil at 34 %; without one the page colour at 62 %. Masked opaque to 55 % of its height,
 * fading to nothing at the bottom; [strength] = the bar's overlapped fraction (0..1), read while drawing.
 */
@Composable
fun Modifier.topFadeGlass(strength: () -> Float): Modifier {
    val c = Au.colors
    val backdrop = LocalBackdrop.current
    val material = Au.look.material
    val page = c.background
    val mask = Brush.verticalGradient(0f to Color.Black, 0.55f to Color.Black, 1f to Color.Transparent)
    return if (backdrop != null && (material == GlassMaterial.LENS || material == GlassMaterial.BLUR)) {
        val scaled =
            rememberScaledBackdrop(backdrop)?.apply {
                scale = 0.5f
                saturation = 1f
                radius = { 16.dp.toPx() }
            }
        this
            .graphicsLayer {
                alpha = strength().coerceIn(0f, 1f)
                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
            }
            .drawWithContent {
                drawContent()
                drawRect(mask, blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
            }
            .drawBackdrop(
                backdrop = scaled ?: backdrop,
                shape = { androidx.compose.ui.graphics.RectangleShape },
                effects = {
                    // captured at half size like the old strip: the blur runs on a quarter of the pixels
                    if (scaled == null) blur(16.dp.toPx())
                },
                highlight = null,
                shadow = null,
                onDrawSurface = { drawRect(page.copy(alpha = 0.34f)) },
            )
    } else {
        this.drawWithCache {
            val brush = Brush.verticalGradient(0f to page.copy(alpha = 0.62f), 0.55f to page.copy(alpha = 0.62f), 1f to page.copy(alpha = 0f))
            onDrawBehind {
                val a = strength().coerceIn(0f, 1f)
                if (a > 0f) drawRect(brush, alpha = a)
            }
        }
    }
}

/** Datar: the opaque surface-1 fill, with a 1 dp divider border for the bar (the mini player has none). */
private fun Modifier.flatSurface(shape: Shape, palette: Palette, border: Boolean): Modifier =
    this.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val path = outlinePath(outline)
        val stroke = Stroke(1.dp.toPx() * 2f)
        onDrawWithContent {
            clipPath(path) { drawRect(palette.surface) }
            drawContent()
            if (border) clipPath(path) { drawPath(path, palette.line, style = stroke) }
        }
    }

internal fun outlinePath(outline: Outline): Path =
    when (outline) {
        is Outline.Generic -> outline.path
        is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
        is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
    }

/** Corner shape of the floating capsules: circular 50 % corners. */
val CapsuleShape: Shape get() = AuShape.Pill
