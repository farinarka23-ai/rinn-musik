package com.auvalys.music.feature.you

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import com.auvalys.music.ui.components.drawAuvalysMark
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.auvalys.music.feature.performance.PerfMode
import com.auvalys.music.ui.theme.AppFont
import com.auvalys.music.ui.theme.fontFamilyOf
import kotlinx.coroutines.delay
import java.text.NumberFormat

/*
 * Shared pieces of the recap page and the recap story (spec 14): the text type (Plus Jakarta Sans), counting numbers,
 * the entrances, the fitting title, the user's avatar and the counts.
 */

internal object RecapType {
    val sans: FontFamily get() = fontFamilyOf(AppFont.DEFAULT)


    /** Small capitals over a page: 13/16 Bold, 0.14 em apart. */
    fun kicker(): TextStyle = TextStyle(fontFamily = sans, fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 16.sp, letterSpacing = 0.14.em)

    fun body(size: Int = 17, weight: FontWeight = FontWeight.Medium): TextStyle = TextStyle(fontFamily = sans, fontWeight = weight, fontSize = size.sp, lineHeight = (size * 1.38f).sp)
}

/** True when the phone runs the smooth motion of "Mode performa" (weak phones get the plain version of each motion). */
@Composable
internal fun recapMotion(): Boolean = LocalRecapMotion.current ?: PerfMode.current.smoothMotion

/** The settle curve of every recap entrance. */
internal val RecapSettle = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

/** A long ease-out for counting numbers: fast at first, landing softly. */
internal val CountEase = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

/**
 * A number that counts from 0 (or from the value shown) to [target] after [delayMs], grouped digits; [onLanded] runs
 * when it arrives. Without smooth motion it shows the value at once. Only this text recomposes while it counts.
 */
@Composable
internal fun CountUp(target: Long, style: TextStyle, color: Color, modifier: Modifier = Modifier, delayMs: Int = 0, durationMs: Int = 1400, format: ((Long) -> String)? = null, onLanded: () -> Unit = {}) {
    val smooth = recapMotion()
    val shown = remember { Animatable(if (smooth) 0f else target.toFloat()) }
    LaunchedEffect(target, smooth) {
        if (!smooth || target <= 0L) {
            shown.snapTo(target.toFloat())
        } else {
            delay(delayMs.toLong())
            shown.animateTo(target.toFloat(), tween(if (shown.value == 0f) durationMs else durationMs * 2 / 3, easing = CountEase))
        }
        onLanded()
    }
    val fmt = remember { NumberFormat.getIntegerInstance() }
    val v = shown.value.toLong()
    BasicText(format?.invoke(v) ?: fmt.format(v), modifier, style = style.copy(color = color), maxLines = 1)
}

/** A 0..1 value that runs once after [delayMs] over [durationMs] (at 1 at once without smooth motion). */
@Composable
internal fun rememberDraw(delayMs: Int, durationMs: Int = 520, key: Any? = Unit): Animatable<Float, AnimationVector1D> {
    val smooth = recapMotion()
    val a = remember(key) { Animatable(if (smooth) 0f else 1f) }
    LaunchedEffect(key, smooth) {
        if (!smooth) {
            a.snapTo(1f)
            return@LaunchedEffect
        }
        delay(delayMs.toLong())
        a.animateTo(1f, tween(durationMs, easing = CubicBezierEasing(0.45f, 0f, 0.25f, 1f)))
    }
    return a
}

/** Fades and lifts an element in after [delayMs] (by [lift]); plain at once without smooth motion. */
@Composable
internal fun Modifier.recapEnter(delayMs: Int, lift: Dp = 14.dp, durationMs: Int = 520): Modifier {
    val smooth = recapMotion()
    val a = remember { Animatable(if (smooth) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!smooth) return@LaunchedEffect
        delay(delayMs.toLong())
        a.animateTo(1f, tween(durationMs, easing = RecapSettle))
    }
    val px = with(LocalDensity.current) { lift.toPx() }
    return this.graphicsLayer {
        alpha = a.value
        translationY = (1f - a.value) * px
    }
}

/**
 * A picture laid on the page like a print: it is revealed from its top edge down while it settles from 3 % larger
 * and 10 dp lower ([delayMs], 760 ms). Cheap: one clip rectangle and the layer's scale per frame.
 */
@Composable
internal fun Modifier.printIn(delayMs: Int): Modifier {
    val smooth = recapMotion()
    val a = remember { Animatable(if (smooth) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!smooth) return@LaunchedEffect
        delay(delayMs.toLong())
        a.animateTo(1f, tween(760, easing = RecapSettle))
    }
    val drop = with(LocalDensity.current) { 10.dp.toPx() }
    return this
        .graphicsLayer {
            val v = a.value
            val s = 1.03f - 0.03f * v
            scaleX = s
            scaleY = s
            translationY = (1f - v) * drop
            alpha = (v * 4f).coerceAtMost(1f)
        }
        .drawWithContent {
            val v = a.value
            if (v >= 1f) {
                drawContent()
            } else {
                clipRect(bottom = size.height * v) { this@drawWithContent.drawContent() }
            }
        }
}

/** Slides an element in from 28 dp to the right while it fades in, after [delayMs] (plain without smooth motion). */
@Composable
internal fun Modifier.recapSlide(delayMs: Int): Modifier {
    val smooth = recapMotion()
    val a = remember { Animatable(if (smooth) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!smooth) return@LaunchedEffect
        delay(delayMs.toLong())
        a.animateTo(1f, tween(480, easing = RecapSettle))
    }
    val px = with(LocalDensity.current) { 28.dp.toPx() }
    return this.graphicsLayer {
        alpha = a.value
        translationX = (1f - a.value) * px
    }
}
/**
 * A title that never loses a word (b57): as large as [maxSp] allows down to [minSp], broken between words into at most
 * [lines] lines of the width it gets, with [style]'s face (TextFit.title, the same rule as the share picture). Each
 * size is measured once per text and width; the chosen lines are drawn without soft wrapping, so a word is never split.
 */
@Composable
internal fun FitTitle(text: String, style: TextStyle, color: Color, maxSp: Int, minSp: Int, lines: Int, modifier: Modifier = Modifier, align: androidx.compose.ui.text.style.TextAlign = androidx.compose.ui.text.style.TextAlign.Start) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = LocalDensity.current
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = constraints.maxWidth.toFloat()
        val fit =
            remember(text, width, style, maxSp, minSp, lines, density) {
                val m = TextMeasure { t, _, size, _ -> if (t.isEmpty()) 0f else measurer.measure(t, style.copy(fontSize = size.sp, lineBreak = androidx.compose.ui.text.style.LineBreak.Simple), softWrap = false, maxLines = 1).size.width.toFloat() }
                TextFit.title(text, PosterFace.DISPLAY, maxSp.toFloat(), minSp.toFloat(), 0f, width, lines, m)
            }
        val lh = style.lineHeight.takeIf { it.isSp }?.let { (it.value / style.fontSize.value * fit.size).sp } ?: (fit.size * 1.08f).sp
        androidx.compose.material3.Text(
            fit.lines.joinToString("\n"),
            style = style.copy(fontSize = fit.size.sp, lineHeight = lh),
            color = color,
            maxLines = fit.lines.size.coerceAtLeast(1),
            softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Clip,
            textAlign = align,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Whose recap, small (b57): the profile photo in a circle of [size]; without a photo the first letter of the name in
 * the display face, in the tone's accent on its tile; nothing without a name.
 */
@Composable
internal fun RecapAvatar(who: RecapIdentity, size: Dp, tone: RecapTone, modifier: Modifier = Modifier) {
    val letter = who.initial ?: return
    val density = LocalDensity.current
    androidx.compose.foundation.layout.Box(
        modifier.size(size).clip(androidx.compose.foundation.shape.CircleShape).background(Color(tone.tile)),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        // the letter keeps to its circle whatever the system font size is
        androidx.compose.material3.Text(
            letter,
            style = RecapDisplay.style((size.value * 0.5f / density.fontScale).toInt()).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center),
            color = Color(tone.accent),
            maxLines = 1,
        )
        val photo = who.photo
        if (photo != null) {
            val context = LocalContext.current
            val px = with(density) { size.roundToPx() }
            val request = remember(photo, px) { coil3.request.ImageRequest.Builder(context).data(photo).size(px).build() }
            coil3.compose.AsyncImage(request, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/**
 * Counts such as "10 lagu · 7 artis · 3 hari berturut-turut" (b57): each item stays whole on its line; when they do not
 * fit on one line they wrap between items, the dot going with the item after it.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun RecapCounts(items: List<String>, style: TextStyle, color: Color, modifier: Modifier = Modifier, centre: Boolean = false) {
    androidx.compose.foundation.layout.FlowRow(
        modifier,
        horizontalArrangement = if (centre) androidx.compose.foundation.layout.Arrangement.Center else androidx.compose.foundation.layout.Arrangement.Start,
    ) {
        items.forEachIndexed { i, item ->
            androidx.compose.material3.Text(if (i == 0) item else "  ·  $item", style = style, color = color, maxLines = 1, softWrap = false)
        }
    }
}
