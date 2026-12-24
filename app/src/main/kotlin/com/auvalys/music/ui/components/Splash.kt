package com.auvalys.music.ui.components

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.auvalys.music.R
import com.auvalys.music.ui.theme.AppFont
import com.auvalys.music.ui.theme.fontFamilyOf
import kotlinx.coroutines.delay

/**
 * The brand splash (FEATURES 2.1), once per app process: the logo builds itself and "Rinn Musik" settles under it,
 * about 1.4 s in all, then the page shows. Not replayed when the screen is recreated.
 *
 * Timeline (ms, from the first frame that comes in time): the mark's arc draws in from its top to both ends (0-520),
 * the three bars rise from the bottom with a small level-meter bounce (left 140, middle 210, right 280, 520 each),
 * "Auvalys" rises in letter by letter (440-1045, its 7 letters 37.5 ms apart), "MUSIK" settles while its wide spacing
 * closes in (700-1060); a still hold while the first page is built underneath (to 1180), then the mark and the words
 * fade out with a slight
 * lift (220 ms). Every step follows the system animator scale; at 0 a still version shows instead.
 *
 * It continues the system's start window: the same window colour and the system's day/night (the Android 12+ start
 * screen shows that colour without an icon, Android 8-11 the window background), so nothing can jump at the hand-over;
 * the frame before the first step is that plain colour. The first frames of a cold start are slow (shaders, glyphs,
 * layers): until frames come in time the finished picture is drawn in the background colour (so nothing shows), so that
 * work is done before the first step instead of eating it. Per frame only alpha, transforms and simple paths change, and
 * the letters are layers that only move and fade.
 */
object Splash {
    @Volatile private var played = false

    /** True once the splash has gone and the page shows (also when it was not played in this process). */
    var gone by mutableStateOf(false)
        private set

    private const val MOTION_END = 1060f
    private const val HOLD_MS = 120L
    private const val EXIT_MS = 220

    /** How long the still version (animator scale 0) shows; the page is built under it meanwhile. */
    private const val STILL_MS = 600L

    /** The warm-up before the first step ends after this many frames in time, or after [WARM_MAX_NS]. */
    private const val WARM_FRAMES = 3
    private const val WARM_FRAME_NS = 25_000_000L
    private const val WARM_MAX_NS = 500_000_000L

    /**
     * The splash time moves on by the frame time but never by more than this per frame: when a frame is late (other
     * start-up work on a slow phone), the picture goes on from where it was instead of skipping a piece.
     */
    private const val MAX_STEP_MS = 34f

    private val Decelerate = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** The bars' rise: decelerating with a small overshoot (about 6 %) before they settle, like a level meter. */
    private val Rise = CubicBezierEasing(0.3f, 1.45f, 0.55f, 1f)
    private val Accelerate = CubicBezierEasing(0.4f, 0f, 1f, 1f)

    /**
     * Shows the splash until it has completely finished and only then shows [content] (owner: the splash must end
     * before the page appears). While the mark animates nothing composes underneath, so the animation stays smooth;
     * data that the first page needs is fetched in the background meanwhile (MainActivity starts it). The page is built
     * during the still hold before the fade, drawn invisibly, and shown at once when the splash has gone, instead of
     * being built only after the fade.
     */
    @Composable
    fun Gate(content: @Composable () -> Unit) {
        val played0 = remember { played }
        var done by remember {
            if (played) gone = true
            mutableStateOf(played)
        }
        var build by remember { mutableStateOf(played) }
        if (build) {
            // the window's own constraints (fixed) pass on to the page, as when it was the root's child
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (done) 1f else 0f }, propagateMinConstraints = true) { content() }
        }
        if (done && !played0) {
            LaunchedEffect(Unit) {
                androidx.compose.runtime.withFrameNanos {}
                val ms = android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()
                android.util.Log.i("AuvalysPerf", "page shown $ms ms after process start")
            }
        }
        if (!done) {
            Overlay(
                onHold = { build = true },
                onFinished = {
                    done = true
                    gone = true
                },
            )
        }
    }

    @Composable
    fun Overlay(onHold: () -> Unit = {}, onFinished: () -> Unit = {}) {
        var visible by remember { mutableStateOf(!played) }
        if (!visible) return
        val context = LocalContext.current
        val animScale = remember { animatorScale(context) }
        val still = animScale == 0f
        // the finished picture: drawn in the background colour during the warm-up, shown as such in the still version
        val clock = remember { mutableFloatStateOf(MOTION_END) }
        val exit = remember { Animatable(0f) }
        var warm by remember { mutableStateOf(!still) }
        LaunchedEffect(Unit) {
            played = true
            if (!still) {
                val first = withFrameNanos { it }
                var last = first
                var inTime = 0
                while (inTime < WARM_FRAMES && last - first < WARM_MAX_NS) {
                    val now = withFrameNanos { it }
                    inTime = if (now - last <= WARM_FRAME_NS) inTime + 1 else 0
                    last = now
                }
                clock.floatValue = 0f
                warm = false
                last = withFrameNanos { it }
                while (clock.floatValue < MOTION_END) {
                    val now = withFrameNanos { it }
                    val step = ((now - last) / 1_000_000f).coerceAtMost(MAX_STEP_MS) / animScale
                    clock.floatValue = (clock.floatValue + step).coerceAtMost(MOTION_END)
                    last = now
                }
            }
            onHold()
            if (still) {
                delay(STILL_MS)
            } else {
                delay((HOLD_MS * animScale).toLong())
                exit.animateTo(1f, tween(EXIT_MS, easing = Accelerate))
            }
            visible = false
            onFinished()
        }
        val time = remember(clock) { { clock.floatValue } }
        // the start window's colour and day/night, not the app's theme: the hand-over from it must not change colour
        val background = colorResource(R.color.window)
        val ink = colorResource(R.color.accent)
        val dark = isSystemInDarkTheme()
        // white on dark, dark ink on light
        val look = remember(dark) { AuvalysMark.forPage(dark) }
        // the warm-up draws the same shapes in the background colour
        val hidden = remember(background) { AuvalysMark.Look(background) }
        val markInk = if (warm) background else ink
        val family = remember { fontFamilyOf(AppFont.DEFAULT) }
        val wordStyle = remember(family) { TextStyle(fontFamily = family, fontWeight = FontWeight.ExtraBold, fontSize = 36.sp, lineHeight = 42.sp, letterSpacing = (-0.6).sp) }
        val tagStyle = remember(family) { TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.46.em) }
        Box(
            Modifier
                .fillMaxSize()
                .background(background)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            contentAlignment = Alignment.Center,
        ) {
            // the fade is a layer over the whole screen (the column is centred, so the lift still grows from its middle)
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    val e = exit.value
                    alpha = 1f - e
                    scaleX = 1f + 0.035f * e
                    scaleY = 1f + 0.035f * e
                },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    // the mark's own box (112 x 104 dp)
                    Box(Modifier.size(112.dp, 104.dp).mark(time, if (warm) hidden else look))
                    Spacer(Modifier.height(18.dp))
                    Letters("Rinn", wordStyle, markInk, time, start = 440f, stagger = 37.5f, duration = 380f, rise = 16f, spread = 0f)
                    Spacer(Modifier.height(4.dp))
                    Letters("MUSIK", tagStyle, markInk.copy(alpha = 0.62f), time, start = 700f, stagger = 0f, duration = 360f, rise = 6f, spread = 7f)
                }
            }
        }
    }

    /** 0 to 1: how far [t] is into the step that starts at [start] and lasts [duration]. */
    private fun step(t: Float, start: Float, duration: Float): Float = ((t - start) / duration).coerceIn(0f, 1f)

    /**
     * The mark ([AuvalysMark]) filling the box, at the splash time [time]: the arc draws in from its top to both ends
     * (its flat ends follow), the bars rise one after the other with a small bounce.
     */
    private fun Modifier.mark(time: () -> Float, look: AuvalysMark.Look): Modifier =
        drawBehind {
            val t = time()
            val bars = FloatArray(3) { i -> Rise.transform(step(t, 140f + 70f * i, 520f)) }
            drawAuvalysMark(
                look,
                scale = size.height / AuvalysMark.BOX_H,
                arc = Decelerate.transform(step(t, 0f, 520f)),
                bars = bars,
            )
        }

    /**
     * [text] as one layer per letter, each placed where the whole line's layout puts it (kerning and spacing kept),
     * rising by [rise] dp and fading in, [stagger] ms after the one before; [spread] dp of extra spacing per letter closes
     * in at the same time.
     */
    @Composable
    private fun Letters(text: String, style: TextStyle, color: Color, time: () -> Float, start: Float, stagger: Float, duration: Float, rise: Float, spread: Float) {
        val measurer = rememberTextMeasurer(cacheSize = 0)
        val density = LocalDensity.current
        val line = remember(text, style, density) { measurer.measure(text, style, softWrap = false, maxLines = 1) }
        val xs = remember(line) { FloatArray(text.length) { line.getHorizontalPosition(it, usePrimaryDirection = true) } }
        val risePx = with(density) { rise.dp.toPx() }
        val spreadPx = with(density) { spread.dp.toPx() }
        val centre = (text.length - 1) / 2f
        val box = with(density) { DpSize(line.size.width.toDp(), line.size.height.toDp()) }
        Box(Modifier.size(box)) {
            for (i in text.indices) {
                Text(
                    text[i].toString(),
                    style = style,
                    color = color,
                    softWrap = false,
                    maxLines = 1,
                    modifier =
                        Modifier.graphicsLayer {
                            val p = step(time(), start + i * stagger, duration)
                            val e = Decelerate.transform(p)
                            translationX = xs[i] + (i - centre) * spreadPx * (1f - e)
                            translationY = (1f - e) * risePx
                            alpha = (p / 0.7f).coerceAtMost(1f)
                        },
                )
            }
        }
    }

    /** The system's animator duration scale (developer options, or "Remove animations"); 0 = no animations. */
    private fun animatorScale(context: Context): Float =
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f)
}
