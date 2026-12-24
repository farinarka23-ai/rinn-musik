package com.auvalys.music.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import com.auvalys.music.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/*
 * The iOS look of every pop-up (alerts, action sheets, sheets, pull-down and context menus). It is the same in Kaca and
 * Datar and in both themes; only the material differs: where the glass rules let the bars blur (Kaca, Android 12+,
 * "Efek kaca (blur)" on, so the blur or lens level), a pop-up is drawn over a blurred picture of the app taken when it
 * opens; everywhere else it is a solid grey. "Animasi ala iOS" makes the springs bouncier; the look never changes.
 */

/** Sizes and colours of the iOS pop-ups. */
object IosPop {
    val AlertWidth = 270.dp

    /** Alerts that hold a list, a field or a slider. */
    val AlertBodyWidth = 320.dp
    val AlertRadius = 14.dp
    val AlertButton = 44.dp
    val MenuWidth = 250.dp
    val MenuRadius = 13.dp
    val MenuRow = 44.dp

    /** The thick separator between the sections of a menu. */
    val SectionGap = 8.dp
    val SheetRadius = 38.dp
    val ActionRadius = 13.dp
    val ActionRow = 57.dp
    val ActionGap = 8.dp

    /** Room kept between a pop-up and the screen edges (inside the system bars). */
    val Edge = 8.dp

    /** The solid material (no blur): light grey / dark grey. */
    fun solid(dark: Boolean): Color = if (dark) Color(0xFF29292B) else Color(0xFFF0F0F2)

    /** Laid over the blurred picture. */
    fun veil(dark: Boolean): Color = if (dark) Color(0xC7262628) else Color(0xC7F7F7F8)

    /** The opaque raised fill: the "Batal" block of an action sheet and the lifted item of a context menu. */
    fun raised(dark: Boolean): Color = if (dark) Color(0xFF2C2C2E) else Color(0xFFFFFFFF)

    fun hairline(dark: Boolean): Color = if (dark) Color(0x80545458) else Color(0x4D3C3C43)

    /** Fill of the thick section separator (laid over the material). */
    fun thick(dark: Boolean): Color = if (dark) Color(0x52000000) else Color(0x14000000)

    fun pressed(dark: Boolean): Color = if (dark) Color(0x24FFFFFF) else Color(0x17000000)

    fun red(dark: Boolean): Color = if (dark) Color(0xFFFF453A) else Color(0xFFFF3B30)

    fun grabber(dark: Boolean): Color = if (dark) Color(0x5CEBEBF5) else Color(0x4D3C3C43)

    /** Fill of small controls: slider track, segmented control, menu button. */
    fun controlFill(dark: Boolean): Color = if (dark) Color(0x5C787880) else Color(0x29787880)

    /** Black dim behind alerts, action sheets and sheets. */
    fun dim(dark: Boolean): Float = if (dark) 0.48f else 0.30f
}

/** Springs of the pop-ups; [ios] = "Animasi ala iOS" (bouncier). */
object PopMotion {
    /**
     * "Simple motion" (the light performance level, or the phone's animations turned off): pop-ups only fade (no pop,
     * no spring from the press point) and the player's cover does not turn over (the control panel cross-fades). The
     * app sets it from its performance mode; until then it follows the phone's animator setting.
     */
    var simple: Boolean by mutableStateOf(false)

    fun <T> alert(ios: Boolean): AnimationSpec<T> = spring(dampingRatio = if (ios) 0.74f else 0.9f, stiffness = 620f)

    fun <T> sheet(ios: Boolean): AnimationSpec<T> = spring(dampingRatio = if (ios) 0.84f else 0.96f, stiffness = 380f)

    fun <T> menu(ios: Boolean): AnimationSpec<T> = spring(dampingRatio = if (ios) 0.7f else 0.82f, stiffness = 520f)

    fun <T> fadeIn(): AnimationSpec<T> = tween(140)

    fun <T> fadeOut(): AnimationSpec<T> = tween(130)
}

/** iOS text sizes of the pop-ups, in the app's font and weight shift. */
object PopType {
    @Composable fun title(): TextStyle = Au.type.item.copy(fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.2).sp)

    @Composable fun message(): TextStyle = Au.type.body.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp)

    @Composable fun button(preferred: Boolean): TextStyle = (if (preferred) Au.type.item else Au.type.body).copy(fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.2).sp)

    @Composable fun sheetRow(preferred: Boolean): TextStyle = (if (preferred) Au.type.item else Au.type.body).copy(fontSize = 20.sp, lineHeight = 25.sp, letterSpacing = (-0.3).sp)

    @Composable fun sheetHeader(): TextStyle = Au.type.item.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp)

    @Composable fun item(): TextStyle = Au.type.body.copy(fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.2).sp)

    @Composable fun itemSub(): TextStyle = Au.type.body.copy(fontSize = 13.sp, lineHeight = 17.sp, letterSpacing = 0.sp)

    @Composable fun tile(): TextStyle = Au.type.body.copy(fontSize = 12.sp, lineHeight = 15.sp, letterSpacing = 0.sp)

    @Composable fun section(): TextStyle = Au.type.body.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
}

/**
 * Where the last finger went down, in screen pixels, and whether it is still down. The app root (and every pop-up
 * window) watches the touches; menus open from this point and a press that is still held means a long press.
 */
object PressPoint {
    @Volatile var x: Float = Float.NaN
        private set

    @Volatile var y: Float = Float.NaN
        private set

    @Volatile var at: Long = 0L
        private set

    @Volatile var down: Boolean = false
        private set

    /** The finger that went down at least 300 ms ago is still on the screen: a long press opened the pop-up. */
    fun held(): Boolean = down && SystemClock.uptimeMillis() - at >= 300

    /** A press of the last 2 s is known. */
    fun fresh(): Boolean = !x.isNaN() && SystemClock.uptimeMillis() - at < 2_000

    /** A passive watcher: sees every touch first and consumes nothing. */
    @Composable
    fun Modifier.watchPresses(): Modifier {
        val origin = remember { FloatArray(2) }
        return this
            .onGloballyPositioned { c ->
                val p = c.positionOnScreen()
                origin[0] = p.x
                origin[1] = p.y
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        val changes = e.changes
                        var any = false
                        for (i in changes.indices) {
                            val ch = changes[i]
                            if (ch.pressed) any = true
                            if (ch.pressed && !ch.previousPressed) {
                                x = origin[0] + ch.position.x
                                y = origin[1] + ch.position.y
                                at = SystemClock.uptimeMillis()
                            }
                        }
                        down = any
                    }
                }
            }
    }
}

/** How many pop-ups are open: only the first one blurs (a picture of the app does not show the pop-up under it). */
object PopupStack {
    @Volatile var depth: Int = 0
        internal set
}

/** A blurred, small picture of the app window, taken when a pop-up opens (see the file comment). */
@Stable
class PopupSnapshot internal constructor() {
    var image: ImageBitmap? by mutableStateOf(null)
        internal set
    internal var originX = 0f
    internal var originY = 0f
    internal var width = 0
    internal var height = 0
}

/** The snapshot of the pop-up being drawn (null = solid material). */
val LocalPopupSnapshot = staticCompositionLocalOf<PopupSnapshot?> { null }

/**
 * Counts this pop-up in [PopupStack] and, when the glass rules allow a blur and no other pop-up is open, takes the
 * picture of the app (asynchronously, a twelfth of the size; blurred off the main thread). Null = solid material.
 */
@Composable
fun rememberPopupSnapshot(): PopupSnapshot? {
    val context = LocalContext.current
    val material = Au.look.material
    val snap =
        remember {
            val allowed = Build.VERSION.SDK_INT >= 31 && (material == GlassMaterial.BLUR || material == GlassMaterial.LENS) && PopupStack.depth == 0
            if (allowed) PopupSnapshot() else null
        }
    DisposableEffect(Unit) {
        PopupStack.depth++
        onDispose { PopupStack.depth = (PopupStack.depth - 1).coerceAtLeast(0) }
    }
    if (snap != null) LaunchedEffect(snap) { runCatching { snap.capture(context) } }
    return snap
}

private const val SNAPSHOT_SCALE = 12

private suspend fun PopupSnapshot.capture(context: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val activity = context.findActivity() ?: return
    val window = activity.window ?: return
    val decor = window.decorView
    val w = decor.width
    val h = decor.height
    if (w <= 0 || h <= 0) return
    val loc = IntArray(2)
    decor.getLocationOnScreen(loc)
    val bmp = Bitmap.createBitmap((w / SNAPSHOT_SCALE).coerceAtLeast(1), (h / SNAPSHOT_SCALE).coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val ok =
        suspendCancellableCoroutine { cont ->
            try {
                PixelCopy.request(window, bmp, { r -> if (cont.isActive) cont.resume(r == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
            } catch (t: Throwable) {
                if (cont.isActive) cont.resume(false)
            }
        }
    if (!ok) return
    withContext(Dispatchers.Default) { SnapshotBlur.run(bmp, radius = 4, passes = 3, saturation = 1.5f) }
    originX = loc[0].toFloat()
    originY = loc[1].toFloat()
    width = w
    height = h
    image = bmp.asImageBitmap()
}

internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** A box blur (a few passes look like a Gaussian) with a saturation lift, on a small bitmap. */
internal object SnapshotBlur {
    fun run(bmp: Bitmap, radius: Int, passes: Int, saturation: Float) {
        val w = bmp.width
        val h = bmp.height
        val a = IntArray(w * h)
        bmp.getPixels(a, 0, w, 0, 0, w, h)
        val b = IntArray(w * h)
        repeat(passes) {
            horizontal(a, b, w, h, radius)
            vertical(b, a, w, h, radius)
        }
        saturate(a, saturation)
        bmp.setPixels(a, 0, w, 0, 0, w, h)
    }

    private fun horizontal(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r..r) {
                val p = src[row + i.coerceIn(0, w - 1)]
                sr += (p shr 16) and 255
                sg += (p shr 8) and 255
                sb += p and 255
            }
            for (x in 0 until w) {
                dst[row + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val out = src[row + (x - r).coerceIn(0, w - 1)]
                val inn = src[row + (x + r + 1).coerceIn(0, w - 1)]
                sr += ((inn shr 16) and 255) - ((out shr 16) and 255)
                sg += ((inn shr 8) and 255) - ((out shr 8) and 255)
                sb += (inn and 255) - (out and 255)
            }
        }
    }

    private fun vertical(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (x in 0 until w) {
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r..r) {
                val p = src[i.coerceIn(0, h - 1) * w + x]
                sr += (p shr 16) and 255
                sg += (p shr 8) and 255
                sb += p and 255
            }
            for (y in 0 until h) {
                dst[y * w + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val out = src[(y - r).coerceIn(0, h - 1) * w + x]
                val inn = src[(y + r + 1).coerceIn(0, h - 1) * w + x]
                sr += ((inn shr 16) and 255) - ((out shr 16) and 255)
                sg += ((inn shr 8) and 255) - ((out shr 8) and 255)
                sb += (inn and 255) - (out and 255)
            }
        }
    }

    private fun saturate(px: IntArray, s: Float) {
        for (i in px.indices) {
            val p = px[i]
            val r = (p shr 16) and 255
            val g = (p shr 8) and 255
            val b = p and 255
            val l = 0.213f * r + 0.715f * g + 0.072f * b
            val nr = (l + (r - l) * s).roundToInt().coerceIn(0, 255)
            val ng = (l + (g - l) * s).roundToInt().coerceIn(0, 255)
            val nb = (l + (b - l) * s).roundToInt().coerceIn(0, 255)
            px[i] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
    }
}

/**
 * The material of a pop-up surface in [shape]: the blurred picture (lined up with the screen) under [veil], or [solid]
 * when there is no picture. [translationY] = a slide of an ancestor layer at the time of layout, taken out of the
 * position so the picture lines up once the slide is over (it moves with the surface while sliding).
 */
@Composable
fun Modifier.popupMaterial(
    shape: Shape,
    solid: Color = IosPop.solid(Au.colors.dark),
    veil: Color = IosPop.veil(Au.colors.dark),
    translationY: (() -> Float)? = null,
    /** The surface's screen position found OUTSIDE its own animated layer ([popupSpot]); null = found here. */
    at: FloatArray? = null,
): Modifier {
    val snap = LocalPopupSnapshot.current
    val own = remember { FloatArray(2) }
    val spot = at ?: own
    val tracked =
        if (snap != null && at == null) {
            this.onGloballyPositioned { c ->
                val p = c.positionOnScreen()
                spot[0] = p.x
                spot[1] = p.y - (translationY?.invoke() ?: 0f)
            }
        } else {
            this
        }
    return tracked.drawWithCache {
        val path = outlinePath(shape.createOutline(size, layoutDirection, this))
        onDrawBehind {
            val img = snap?.image
            clipPath(path) {
                if (img == null || snap == null) {
                    drawRect(solid)
                } else {
                    drawSnapshot(snap, img, snap.originX - spot[0], snap.originY - spot[1])
                    drawRect(veil)
                }
            }
        }
    }
}

/**
 * Notes where a pop-up surface sits on the screen. Put it BEFORE the surface's own animated layer (scale, slide) in
 * the modifier chain and hand the same array to [popupMaterial] (`at`): a position taken inside the layer would be
 * the scaled one of the first frame and the picture would not line up.
 */
fun Modifier.popupSpot(spot: FloatArray): Modifier =
    this.onGloballyPositioned { c ->
        val p = c.positionOnScreen()
        spot[0] = p.x
        spot[1] = p.y
    }

private fun DrawScope.drawSnapshot(snap: PopupSnapshot, img: ImageBitmap, dx: Float, dy: Float, alpha: Float = 1f) {
    drawImage(
        img,
        srcOffset = IntOffset.Zero,
        srcSize = IntSize(img.width, img.height),
        dstOffset = IntOffset(dx.roundToInt(), dy.roundToInt()),
        dstSize = IntSize(snap.width, snap.height),
        alpha = alpha,
        filterQuality = FilterQuality.Low,
    )
}

/**
 * The full-window layer behind a pop-up: the black dim ([dim] at full presence) and, with [blurred], the blurred picture
 * of the app under it (context menus). Its presence is [alpha] (read in the layer only). A tap on it calls [onTap].
 */
@Composable
fun PopupBackdrop(alpha: () -> Float, dim: Float, blurred: Boolean = false, onTap: (() -> Unit)? = null) {
    val snap = LocalPopupSnapshot.current
    val spot = remember { FloatArray(2) }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha().coerceIn(0f, 1f) }
            .then(
                if (blurred && snap != null) {
                    Modifier.onGloballyPositioned { c ->
                        val p = c.positionOnScreen()
                        spot[0] = p.x
                        spot[1] = p.y
                    }
                } else {
                    Modifier
                },
            )
            .drawBehind {
                val img = snap?.image
                if (blurred && img != null && snap != null) drawSnapshot(snap, img, snap.originX - spot[0], snap.originY - spot[1])
                drawRect(Color.Black.copy(alpha = dim))
            }
            .then(if (onTap != null) Modifier.pointerInput(Unit) { detectTapGestures { onTap() } } else Modifier),
    )
}

/**
 * Sets up a pop-up's own window: no platform dim (the pop-up draws its own) and the pop-up window animations (no
 * system entrance; a short fade when it is taken away while showing).
 */
@Composable
fun PopupWindowSetup() {
    val view = LocalView.current
    DisposableEffect(view) {
        (view.parent as? DialogWindowProvider)?.window?.let { w ->
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0f)
            w.setWindowAnimations(R.style.AuPopupWindow)
        }
        onDispose {}
    }
}

/**
 * Auvalys' signature on every pop-up surface: a 1 dp rim that catches the light, bright at the top-left corner, faint
 * along the sides and warm again at the bottom-right (the app's Liquid Glass rim), drawn over the content's edge. The
 * path is made once per size; nothing is allocated while drawing.
 */
@Composable
fun Modifier.popupRim(shape: Shape): Modifier {
    val dark = Au.colors.dark
    val stops =
        if (dark) arrayOf(0f to Color.White.copy(alpha = 0.30f), 0.45f to Color.White.copy(alpha = 0.04f), 0.7f to Color.White.copy(alpha = 0.04f), 1f to Color.White.copy(alpha = 0.14f))
        else arrayOf(0f to Color.White.copy(alpha = 0.95f), 0.45f to Color.White.copy(alpha = 0.35f), 0.7f to Color.White.copy(alpha = 0.35f), 1f to Color.White.copy(alpha = 0.75f))
    return this.drawWithCache {
        val path = outlinePath(shape.createOutline(size, layoutDirection, this))
        val brush = androidx.compose.ui.graphics.Brush.linearGradient(*stops, start = androidx.compose.ui.geometry.Offset.Zero, end = androidx.compose.ui.geometry.Offset(size.width, size.height))
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx() * 2f)
        onDrawWithContent {
            drawContent()
            clipPath(path) { drawPath(path, brush, style = stroke) }
        }
    }
}

/**
 * Makes a pop-up pane a touch target of its own, so a tap on its plain parts (a title, a gap) does not reach the dim
 * behind it and close it. Consumes nothing (rows and scrolling inside work as before).
 */
fun Modifier.popupPane(): Modifier = this.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }

/** The soft fill of a pressed pop-up row or button (40 ms in, 200 ms out), no ripple. */
@Composable
fun Modifier.popPress(interactions: InteractionSource, color: Color = IosPop.pressed(Au.colors.dark)): Modifier {
    val level = remember { Animatable(0f) }
    LaunchedEffect(interactions) {
        interactions.interactions.collect { i ->
            when (i) {
                is PressInteraction.Press -> launch { level.animateTo(1f, tween(40)) }
                is PressInteraction.Release, is PressInteraction.Cancel -> launch { level.animateTo(0f, tween(200)) }
            }
        }
    }
    return this.drawBehind {
        val a = level.value
        if (a > 0f) drawRect(color, alpha = a)
    }
}
