package com.auvalys.music.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import com.auvalys.music.ui.theme.GlassRuntime
import com.auvalys.music.ui.theme.frameCapped
import com.auvalys.music.ui.theme.smoothstep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.pow

/**
 * Inside the pages: true while the full player is completely open over them. Its background is opaque, so the pages
 * are not drawn then and the animations inside them (the streak flame, the playing bars) stand still until the player
 * closes. Always false outside the pages (the player, its sheets, the item menus).
 */
val LocalPagesHidden = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.State<Boolean>> { mutableStateOf(false) }

/**
 * The player sheet (spec 7A). Its state is the visible height above the screen bottom, kept as [progress]:
 * p = (height − collapsed) / (expanded − collapsed); 0 = mini player, 1 = full player, below 0 while it is dragged
 * under the collapsed height, [dismissP] = fully below the screen. The host sets [collapsedPx] and [travelPx]
 * (expanded − collapsed) every layout. The sheet follows the finger 1:1 in px; every spring runs on the frame-capped
 * clock.
 */
@Stable
class PlayerSheetState(private val scope: CoroutineScope) {
    val progress = Animatable(0f)

    /** Touch-down on the mini player composes the full player invisibly; dropped after 1.5 s if it was not opened. */
    var prepared by mutableStateOf(false)

    /** The full player stays composed 300 ms after a close. */
    var lingering by mutableStateOf(false)

    /** The hidden full player may be built ahead of the first opening (the app is quiet after start). */
    var warm by mutableStateOf(false)

    /** Height of the window in px, set by the host. */
    var heightPx = 1f

    /** Collapsed height (inset + bar slot + 8 dp + 64 dp) and the travel to the expanded height, in px. */
    var collapsedPx = 1f
    var travelPx = 1f

    /** Playback was dismissed by dragging the mini player down (the sheet is below the screen). */
    var dismissed by mutableStateOf(false)

    /** Listen Together guests may not dismiss (there is no Listen Together; kept for the rule). */
    var allowDismiss = true

    /** Set by the host: what dismissing does (stop playback, clear the queue). */
    var onDismiss: () -> Unit = {}

    // ---- the flying cover (7A.5); plain fields, read while drawing ----

    /** The mini player's record in root coordinates, measured while the sheet rests collapsed and nothing presses it. */
    var miniRecord: Rect? = null

    /**
     * The layout of the full player's content and of its current big cover (before the cover's opening scale): the
     * landing place is the cover's box inside the sheet, which is where it sits in the window when the sheet is open.
     */
    var sheetCoords: LayoutCoordinates? = null
    var coverAt: (() -> LayoutCoordinates?)? = null

    /** The picture lands this far inside the cover's box (Datar: the 12 dp mat of the framed print). */
    var bigCoverInsetPx = 0f
    var bigCoverRadiusPx = 0f

    /** The big cover is the full-bleed one (the flying cover takes its bottom fade while it lands). */
    var bigCoverFullBleed = false

    /** The flying cover is allowed (portrait, thumbnail shown, lyrics closed). */
    var flightAllowed = false

    /** The playing cover as the flying picture (512 px, decoded when the song changes, never when the sheet moves). */
    var flightPicture: Bitmap? = null

    /** Where the flight lands in the window, fixed when the motion started. */
    var bigCover: Rect? = null
        private set

    private var flightLatched = false

    /**
     * Whether the flying cover is in the air in this frame. It is decided when the sheet leaves a resting place (both
     * resting places, the picture and the permission known then) and kept for the whole motion, so the cover never
     * switches between flying and sliding halfway.
     */
    fun flying(): Boolean {
        val u = progress.value
        if (u <= 0.002f || u >= 0.999f) {
            latchFlight()
            return false
        }
        return flightLatched
    }

    private fun latchFlight() {
        val sheetBox = sheetCoords
        val cover = coverAt?.invoke()
        val landing =
            if (sheetBox != null && cover != null && sheetBox.isAttached && cover.isAttached) {
                runCatching { sheetBox.localBoundingBoxOf(cover, clipBounds = false) }.getOrNull()?.deflate(bigCoverInsetPx)
            } else {
                null
            }
        bigCover = landing
        flightLatched = flightAllowed && miniRecord != null && flightPicture != null && landing != null && landing.width > 1f && landing.height > 1f
    }

    /** The full-bleed hero cover is on screen (status-bar icons turn light at full expansion). */
    var heroShown by mutableStateOf(false)

    /** p at which the sheet is fully below the screen. */
    val dismissP: Float get() = -(collapsedPx / travelPx.coerceAtLeast(1f))

    val expanded: Boolean get() = progress.targetValue >= 0.5f

    val isOpen: Boolean get() = progress.value > 0.001f || prepared

    /** The sheet is at rest collapsed (not moving, not open). */
    val atRestCollapsed: Boolean get() = !progress.isRunning && progress.value == 0f

    // calmer since beta 28 (owner: "lebih smooth dan santai", an iOS recording opening and closing in about 0.4 s
    // without a bounce): a tap glides about 0.45 s, a released drag carries the finger's speed into 0.35 s
    private val tap = spring<Float>(dampingRatio = 1f, stiffness = 230f)
    private val release = spring<Float>(dampingRatio = 1f, stiffness = 420f)
    private var glassJob: Job? = null
    private var armJob: Job? = null
    private var prepareJob: Job? = null
    private var lingerJob: Job? = null

    /**
     * Lens off from the moment the sheet is about to move until 200 ms after it is back at rest collapsed (7A.6): the
     * sheet is dragged, animated or scrubbed, or a finger has rested on the capsule (see [prepare]).
     */
    fun touch() {
        armJob?.cancel()
        dropLens()
        // a motion starts from a resting place: decide the flight now (the next frame may already be under way)
        val u = progress.value
        if (u <= 0.002f || u >= 0.999f) latchFlight()
    }

    private fun dropLens() {
        glassJob?.cancel()
        GlassRuntime.transitioning = true
    }

    private fun settleGlass() {
        glassJob?.cancel()
        glassJob =
            scope.launch {
                delay(SheetTouch.SETTLE_MS)
                if (progress.value <= 0.001f && !progress.isRunning) GlassRuntime.transitioning = false
            }
    }

    private fun animate(target: Float, spec: AnimationSpec<Float>, velocity: Float = 0f, after: () -> Unit = {}) {
        touch()
        scope.launch {
            try {
                frameCapped { progress.animateTo(target, spec, initialVelocity = velocity) }
            } finally {
                if (progress.value <= 0.001f) {
                    settleGlass()
                    linger()
                }
                after()
            }
        }
    }

    private fun linger() {
        lingerJob?.cancel()
        lingering = true
        lingerJob =
            scope.launch {
                delay(300)
                lingering = false
                prepared = false
            }
    }

    /** Tap on the mini player, an open button: spring(1.0, 230). */
    fun expand() = animate(1f, tap)

    /** Back, links to pages, close buttons: spring(1.0, 230). */
    fun collapse() = animate(0f, tap)

    /**
     * Playback started while nothing was shown: rise from below the screen (spring 1.0 / 480).
     *
     * b64, the owner's "mini player ngebug di belakang dan bawah navbar" (reproduced on the emulator: close the mini
     * player, scroll so the Kaca bar folds, play a song -> the song plays and no mini player ever shows). The old test
     * here, `value > dismissP + 0.001 && value <= 0`, meant "already on screen, nothing to do". But dismissP is not a
     * constant: it is -(collapsed / travel), and collapsed grows when the bar folds (the capsule becomes the 72 dp pill)
     * and shrinks when it unfolds. A sheet parked at the dismissP of the moment it was closed is therefore a little
     * ABOVE the dismissP of a later moment with another bar shape, so it passed the test and was left where it was:
     * below the screen, or (after an interrupted rise) half behind the bar. Now only a sheet that really rests at its
     * place (p >= 0, not moving) or is already moving there counts as shown; anything below the rest rises.
     */
    fun show() {
        dismissed = false
        scope.launch {
            // the host measures after this runs, so before the first song collapsedPx and travelPx are still their
            // 1 px defaults and dismissP would be -1 (b62): wait for the first real measurement
            var waits = 0
            while (travelPx <= 1f && waits++ < 5) withFrameNanos { }
            if (progress.isRunning) {
                // already on its way to the rest or to the open player: let it arrive
                if (progress.targetValue >= 0f) return@launch
            } else if (progress.value >= -0.001f) {
                // resting collapsed (or open): already shown
                return@launch
            }
            // below its rest: rise from where it is (never from further down than the screen's edge)
            if (progress.value < dismissP) progress.snapTo(dismissP)
            frameCapped { progress.animateTo(0f, tap) }
        }
    }

    /** The queue became empty: sink below the screen (spring 1.0 / 1500). */
    fun hide(after: () -> Unit = {}) {
        scope.launch {
            frameCapped { progress.animateTo(dismissP, release) }
            after()
        }
    }

    /** The finger moved the sheet up by [dyUp] px (negative = down). */
    fun dragBy(dyUp: Float) {
        touch()
        scope.launch {
            val min = if (allowDismiss) dismissP else 0f
            progress.snapTo((progress.value + dyUp / travelPx.coerceAtLeast(1f)).coerceIn(min, 1f))
        }
    }

    /**
     * The finger lifted; [velocityUp] in px/s, positive = upwards (7A.2): above +250 expands, below −250 dismisses
     * when under the collapsed height (else collapses), otherwise by height: up to half the collapsed height dismisses,
     * up to half the travel collapses, above it expands.
     */
    fun release(velocityUp: Float) {
        val p = progress.value
        val height = collapsedPx + p * travelPx
        val target =
            when {
                velocityUp > 250f -> 1f
                velocityUp < -250f -> if (p < 0f && allowDismiss) dismissP else 0f
                height <= collapsedPx / 2f -> if (allowDismiss) dismissP else 0f
                height < travelPx / 2f -> 0f
                else -> 1f
            }
        // the finger's speed in sheet heights per second, so the sheet goes on at the speed it was let go
        val v = (velocityUp / travelPx.coerceAtLeast(1f)).coerceIn(-12f, 12f)
        if (target == dismissP) {
            animate(dismissP, release, v) {
                if (progress.value <= dismissP + 0.001f) {
                    dismissed = true
                    onDismiss()
                }
            }
        } else {
            animate(target, release, v)
        }
    }

    /** A cancelled drag snaps back to collapsed. */
    fun cancelDrag() {
        scope.launch { progress.snapTo(0f) }
        settleGlass()
    }

    /** Predictive back: the height follows the gesture from [from] down to collapsed. */
    fun scrubBack(from: Float, gesture: Float) {
        touch()
        scope.launch { progress.snapTo(from * (1f - gesture.coerceIn(0f, 1f))) }
    }

    /**
     * A finger went down on the capsule's own surface (not on a button of it, [SheetTouch.belongsToCapsule]): the full
     * player is composed at once, invisibly, and the lens drops once the finger has rested [SheetTouch.LENS_ARM_MS] on it
     * without the gesture being decided (a swipe that changes the song or a button never gets that far). If nothing
     * opens within [SheetTouch.PREPARE_MS] everything is given back.
     */
    fun prepare() {
        prepared = true
        val u = progress.value
        if (u <= 0.002f || u >= 0.999f) latchFlight()
        // a lens that is still coming back from the last motion stays down while the finger is on the capsule
        glassJob?.cancel()
        armJob?.cancel()
        armJob =
            scope.launch {
                delay(SheetTouch.LENS_ARM_MS)
                dropLens()
            }
        prepareJob?.cancel()
        prepareJob =
            scope.launch {
                delay(SheetTouch.PREPARE_MS)
                if (progress.value <= 0.001f && !progress.isRunning) {
                    prepared = false
                    armJob?.cancel()
                    settleGlass()
                }
            }
    }

    /**
     * The touch turned out not to open the player (a horizontal swipe that changes the song, a cancelled touch): the
     * prepared player and the lens are given back at once, so a swipe never changes the look of the bars.
     */
    fun cancelPrepare() {
        armJob?.cancel()
        prepareJob?.cancel()
        if (progress.value <= 0.001f && !progress.isRunning) {
            prepared = false
            settleGlass()
        }
    }
}

/** When the user last touched the app (uptime ms) and whether a finger is down; kept by the root's touch watcher. */
object LastTouch {
    @Volatile var at = 0L
    @Volatile var down = false

    /** A passive watcher for the root: sees every touch first and consumes nothing. */
    fun Modifier.watchTouches(): Modifier =
        pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    at = android.os.SystemClock.uptimeMillis()
                    down = event.changes.any { it.pressed }
                }
            }
        }
}

/**
 * Builds the hidden full player once, ahead of the first opening, when the app has settled: after the splash, 2.5 s,
 * no finger down and no touch for 2 s, then the first moment the main thread has nothing queued. Its one long frame
 * then falls where nothing moves, instead of into the first opening.
 */
@Composable
internal fun WarmUpPlayer(state: PlayerSheetState) {
    LaunchedEffect(state) {
        snapshotFlow { com.auvalys.music.ui.components.Splash.gone }.first { it }
        delay(2_500)
        while (true) {
            val quiet = android.os.SystemClock.uptimeMillis() - LastTouch.at
            if (!LastTouch.down && quiet >= 2_000) break
            delay((2_000 - quiet).coerceIn(100, 2_000))
        }
        suspendCancellableCoroutine { cont ->
            val queue = android.os.Looper.myQueue()
            val idle = android.os.MessageQueue.IdleHandler {
                if (cont.isActive) cont.resume(Unit)
                false
            }
            queue.addIdleHandler(idle)
            cont.invokeOnCancellation { queue.removeIdleHandler(idle) }
        }
        state.warm = true
    }
}

/**
 * The cover that travels between the mini player's record and the big cover while the sheet moves (7A.5): size grows
 * early (1 − (1 − u)²), the centre moves sideways first (1 − (1 − u)^2.2) and rises later (u^1.5); the corner goes from
 * a circle to the big radius; the spin unwinds by 62 % with the picture turning; the grooves fade by 30 %; it
 * cross-fades with the real cover over the last 12 %. Landing on the full-bleed cover it takes on the same bottom fade.
 *
 * It is one full-window drawing in its own layer, placed at the window's origin whatever constraints it gets: a frame
 * of the flight only draws the picture again (no measuring, no placing, no offscreen buffer), and the picture is
 * decoded when the song changes, not when the sheet starts to move.
 */
@Composable
fun FlyingCover(state: PlayerSheetState, item: MediaItem?) {
    val context = LocalContext.current
    val url = item?.mediaMetadata?.artworkUri?.toString()
    LaunchedEffect(url) {
        state.flightPicture = null
        if (url != null) state.flightPicture = CoverBitmaps.picture(context, url, FLIGHT_PICTURE_PX)
    }
    val painter = remember { FlightPainter() }
    Spacer(
        Modifier
            .fillMaxSize()
            .onPlaced { painter.origin = it.positionInRoot() }
            .graphicsLayer()
            .drawBehind {
                if (!state.flying()) return@drawBehind
                val bitmap = state.flightPicture ?: return@drawBehind
                val from = state.miniRecord ?: return@drawBehind
                val to = state.bigCover ?: return@drawBehind
                val u = state.progress.value.coerceIn(0f, 1f)
                val grow = 1f - (1f - u) * (1f - u)
                val w = lerp(from.width, to.width, grow).coerceAtLeast(1f)
                val h = lerp(from.height, to.height, grow).coerceAtLeast(1f)
                val cx = lerp(from.center.x, to.center.x, 1f - (1f - u).pow(2.2f)) - painter.origin.x
                val cy = lerp(from.center.y, to.center.y, u.pow(1.5f)) - painter.origin.y
                val alpha = if (u < 0.88f) 1f else 1f - smoothstep((u - 0.88f) / 0.12f)
                if (alpha <= 0f) return@drawBehind
                val radius = lerp(minOf(from.width, from.height) / 2f, state.bigCoverRadiusPx, grow).coerceIn(0f, minOf(w, h) / 2f)
                // the spin is read only while the picture still turns
                val unwind = 1f - (u / 0.62f).coerceIn(0f, 1f)
                val angle = if (unwind > 0f) CoverSpin.angle.floatValue * unwind else 0f
                val groove = (1f - u / 0.3f).coerceIn(0f, 1f)
                val mask = if (state.bigCoverFullBleed) smoothstep((u - 0.45f) / 0.55f) else 0f
                drawIntoCanvas { canvas ->
                    painter.draw(canvas.nativeCanvas, bitmap, cx, cy, w, h, radius, angle, alpha, groove, mask, 0.8.dp.toPx())
                }
            },
    )
}

/** The flying picture's size: enough for the landing on a full-width cover, decoded once per song. */
private const val FLIGHT_PICTURE_PX = 512

/** Steps of the landing fade's strength (a step is too small to see on a moving picture). */
private const val MASK_STEPS = 24

/**
 * Draws the flying picture with the platform canvas: the picture centre-cropped into a rounded rectangle through a
 * bitmap shader (smooth edges without a clip or a layer), turned about its centre, the record's grooves over it, and
 * on the full-bleed landing the cover's bottom fade as a gradient inside the same shader. The paints and shaders are
 * kept between frames.
 */
internal class FlightPainter {
    var origin = Offset.Zero
    private val picture = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE }
    private val disc = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private var bitmap: Bitmap? = null
    private var shader: android.graphics.BitmapShader? = null
    private val masks = arrayOfNulls<android.graphics.LinearGradient>(MASK_STEPS + 1)
    private val masked = arrayOfNulls<android.graphics.ComposeShader>(MASK_STEPS + 1)
    private val maskMatrix = android.graphics.Matrix()

    fun draw(
        canvas: android.graphics.Canvas,
        bmp: Bitmap,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        radius: Float,
        angle: Float,
        alpha: Float,
        groove: Float,
        mask: Float,
        stroke: Float,
    ) {
        if (bmp !== bitmap) {
            bitmap = bmp
            shader = android.graphics.BitmapShader(bmp, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
            masked.fill(null)
        }
        val base = shader ?: return
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        if (bw <= 0f || bh <= 0f) return
        // centre crop: the part of the picture with the box's shape, scaled to the box
        val s = maxOf(w / bw, h / bh)
        val srcW = w / s
        val srcH = h / s
        val srcL = (bw - srcW) / 2f
        val srcT = (bh - srcH) / 2f
        val level = Math.round(mask.coerceIn(0f, 1f) * MASK_STEPS)
        picture.shader =
            if (level == 0) {
                base
            } else {
                // the fade runs over the visible part of the picture, top to bottom
                val gradient = masks[level] ?: maskGradient(level.toFloat() / MASK_STEPS).also { masks[level] = it }
                maskMatrix.setScale(1f, srcH)
                maskMatrix.postTranslate(0f, srcT)
                gradient.setLocalMatrix(maskMatrix)
                masked[level] ?: android.graphics.ComposeShader(base, gradient, android.graphics.PorterDuff.Mode.DST_IN).also { masked[level] = it }
            }
        picture.alpha = Math.round(alpha * 255f)
        val save = canvas.save()
        if (angle != 0f) canvas.rotate(angle, cx, cy)
        val inner = canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(s, s)
        canvas.translate(-(srcL + srcW / 2f), -(srcT + srcH / 2f))
        canvas.drawRoundRect(srcL, srcT, srcL + srcW, srcT + srcH, radius / s, radius / s, picture)
        canvas.restoreToCount(inner)
        if (groove > 0f) {
            // the record's decoration (6.6), fading out while the picture grows
            val r = minOf(w, h) / 2f
            val g = groove * alpha
            ring.strokeWidth = stroke
            ring.color = argb(0.20f * g, 0)
            canvas.drawCircle(cx, cy, r * 0.72f, ring)
            ring.color = argb(0.14f * g, 0)
            canvas.drawCircle(cx, cy, r * 0.54f, ring)
            disc.color = argb(0.55f * g, 0)
            canvas.drawCircle(cx, cy, r * 0.24f, disc)
            ring.color = argb(0.30f * g, 0xFFFFFF)
            canvas.drawCircle(cx, cy, r * 0.24f, ring)
            disc.color = argb(g, 0x111113)
            canvas.drawCircle(cx, cy, r * 0.09f, disc)
        }
        canvas.restoreToCount(save)
    }

    /**
     * The full-bleed cover's bottom fade (opaque to 60 %, then 1 − smoothstep over six steps to nothing) at strength
     * [m]: each stop's alpha is 1 − m × (1 − its full alpha). Vertical, 0..1.
     */
    private fun maskGradient(m: Float): android.graphics.LinearGradient {
        val positions = FloatArray(8)
        val colors = IntArray(8)
        for (i in 0 until 8) {
            if (i == 0) {
                positions[i] = 0f
                colors[i] = argb(1f, 0)
            } else {
                positions[i] = 0.6f + 0.4f * (i - 1) / 6f
                val full = 1f - smoothstep((i - 1) / 6f)
                colors[i] = argb(1f - m * (1f - full), 0)
            }
        }
        return android.graphics.LinearGradient(0f, 0f, 0f, 1f, colors, positions, android.graphics.Shader.TileMode.CLAMP)
    }

    private fun argb(alpha: Float, rgb: Int): Int = (Math.round(alpha.coerceIn(0f, 1f) * 255f) shl 24) or (rgb and 0xFFFFFF)
}

internal fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
