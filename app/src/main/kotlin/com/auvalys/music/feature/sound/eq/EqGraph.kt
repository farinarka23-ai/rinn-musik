package com.auvalys.music.feature.sound.eq

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.ui.theme.Au
import kotlin.math.log10

private const val GRAPH_POINTS = 200
private const val GRAPH_RATE = 48_000.0
private const val F_MIN = 20.0
private const val F_MAX = 20_000.0

/** The curve's dB value at each of [GRAPH_POINTS] log-spaced frequencies (preamp not included). */
internal fun curvePoints(bands: List<EqBand>): DoubleArray {
    val designs = bands.mapNotNull { Biquad.design(it, GRAPH_RATE) }
    return DoubleArray(GRAPH_POINTS) { i ->
        val f = EqMath.logFreq(i, GRAPH_POINTS)
        var db = 0.0
        for (c in designs) db += c.magnitudeDb(f, GRAPH_RATE)
        if (db.isFinite()) db else 0.0
    }
}

/**
 * Frequency-response graph as measured on the old page (it fills its card minus 4 dp, clipped): the plot 14.5 dp from
 * the left (dB labels right-aligned 1.8 dp before it, clipped at the left edge), 2.9 dp from the top and the right and
 * 8.4 dp from the bottom; log axis 20 Hz - 20 kHz with lines at 100 / 1k / 10k (their labels just under the plot, cut by
 * the bottom edge), a hairline every 2.5 dB, the curve 2 dp in ink (accent when the equalizer is on) and ink 8 % from
 * the curve down to the bottom of the plot. Labels: 11 sp in the system font, grey 70 %.
 */
@Composable
internal fun EqGraph(bands: List<EqBand>, sliderMode: Boolean, active: Boolean, modifier: Modifier = Modifier) {
    val points = remember(bands) { curvePoints(bands) }
    val scale = remember(points, sliderMode) { EqMath.graphScale(points, sliderMode) }
    val c = Au.colors
    val curveColor = if (active) c.accent else c.text
    val gridColor = c.text.copy(alpha = 0.19f)
    val fillColor = c.text.copy(alpha = 0.08f)
    val labelStyle = TextStyle(fontSize = 11.sp, color = c.muted.copy(alpha = 0.7f))
    val measurer = rememberTextMeasurer()
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]

    Canvas(modifier.fillMaxSize().clipToBounds()) {
        val left = 14.5.dp.toPx()
        val top = 2.9.dp.toPx()
        val right = size.width - 2.8.dp.toPx()
        val bottom = size.height - 8.4.dp.toPx()
        val w = right - left
        val h = bottom - top
        val logSpan = log10(F_MAX / F_MIN)
        fun xOf(f: Double) = left + (log10(f / F_MIN) / logSpan * w).toFloat()
        fun yOf(db: Double) = (top + h / 2f - (db / scale * (h / 2f)).toFloat()).coerceIn(top, bottom)

        // dB lines every 2.5 dB with their labels
        var db = -scale
        while (db <= scale + 1e-6) {
            val y = yOf(db)
            drawLine(gridColor, Offset(left, y), Offset(right, y), strokeWidth = 1f)
            val r = kotlin.math.round(db * 10.0) / 10.0
            val text = if (r % 1.0 == 0.0) r.toInt().toString() else String.format(locale, "%.1f", r)
            val layout = measurer.measure(text, labelStyle)
            drawText(layout, topLeft = Offset(left - 1.8.dp.toPx() - layout.size.width, y - layout.size.height / 2f))
            db += 2.5
        }
        // frequency lines, labels centred under them
        for ((f, label) in listOf(100.0 to "100", 1000.0 to "1k", 10_000.0 to "10k")) {
            val x = xOf(f)
            drawLine(gridColor, Offset(x, top), Offset(x, bottom), strokeWidth = 1f)
            val layout = measurer.measure(label, labelStyle)
            drawText(layout, topLeft = Offset(x - layout.size.width / 2f, bottom + 1.dp.toPx()))
        }

        val line = Path()
        val fill = Path()
        for (i in points.indices) {
            val x = left + i.toFloat() / (points.size - 1) * w
            val y = yOf(points[i])
            if (i == 0) {
                line.moveTo(x, y)
                fill.moveTo(x, bottom)
                fill.lineTo(x, y)
            } else {
                line.lineTo(x, y)
                fill.lineTo(x, y)
            }
        }
        fill.lineTo(right, bottom)
        fill.close()
        drawPath(fill, fillColor)
        drawPath(line, curveColor, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
