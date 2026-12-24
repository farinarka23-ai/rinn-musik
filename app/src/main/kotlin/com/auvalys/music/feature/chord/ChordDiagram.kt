package com.auvalys.music.feature.chord

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import com.auvalys.engine.chord.Chord
import com.auvalys.engine.chord.GuitarShape
import com.auvalys.engine.chord.GuitarShapes

/**
 * A guitar chord diagram in the app's own look: the fingerboard as a softly tinted rounded plate, six strings (low E on
 * the left) drawn thicker towards the bass like real strings, five thin frets, a rounded nut at the first fret or the
 * first fret's number in a small accent capsule ("5fr") when the shape sits higher, glossy accent dots (a lighter
 * centre), the barre as one accent capsule, and x (not played) / o (open) above the strings.
 */
@Composable
internal fun ChordDiagram(chord: Chord, ink: Color, accent: Color, modifier: Modifier) {
    val shape = remember(chord) { GuitarShapes.shapeFor(chord) }
    DiagramCanvas(shape, ink, accent, modifier)
}

@Composable
private fun DiagramCanvas(shape: GuitarShape, ink: Color, accent: Color, modifier: Modifier) {
    val measurer = rememberTextMeasurer(cacheSize = 8)
    val base = shape.baseFret
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        // room: the markers above, the fret number on the left
        val left = w * 0.22f
        val right = w * 0.08f
        val top = h * 0.17f
        val bottom = h * 0.05f
        val gridW = w - left - right
        val gridH = h - top - bottom
        val gap = gridW / 5f
        val fretH = gridH / 5f
        val unit = (w / 90f).coerceAtLeast(1f)
        // the fingerboard plate
        val plate = gap * 0.42f
        drawRoundRect(
            Brush.verticalGradient(listOf(ink.copy(alpha = ink.alpha * 0.10f), ink.copy(alpha = ink.alpha * 0.04f)), startY = top, endY = top + gridH),
            topLeft = Offset(left - plate, top),
            size = Size(gridW + 2 * plate, gridH),
            cornerRadius = CornerRadius(plate, plate),
        )
        val fretColor = ink.copy(alpha = ink.alpha * 0.32f)
        for (f in 1..5) {
            val y = top + f * fretH
            drawLine(fretColor, Offset(left, y), Offset(left + gridW, y), strokeWidth = unit * 0.9f)
        }
        // strings: thicker towards the bass
        for (s in 0 until 6) {
            val x = left + s * gap
            val width = unit * (1.9f - 0.2f * s)
            drawLine(ink.copy(alpha = ink.alpha * 0.62f), Offset(x, top), Offset(x, top + gridH), strokeWidth = width, cap = StrokeCap.Round)
        }
        if (base == 1) {
            drawLine(ink.copy(alpha = ink.alpha * 0.9f), Offset(left - unit, top), Offset(left + gridW + unit, top), strokeWidth = unit * 3.4f, cap = StrokeCap.Round)
        } else {
            drawLine(fretColor, Offset(left, top), Offset(left + gridW, top), strokeWidth = unit * 0.9f)
            val label = measurer.measure("${base}fr", TextStyle(fontSize = (h / 14f).toSp(), fontWeight = FontWeight.Bold))
            val padX = label.size.height * 0.35f
            val cw = label.size.width + 2 * padX
            val ch = label.size.height.toFloat()
            val cx = (left - plate - cw - unit * 2).coerceAtLeast(0f)
            val cy = top + fretH / 2 - ch / 2
            drawRoundRect(accent.copy(alpha = 0.20f), topLeft = Offset(cx, cy), size = Size(cw, ch), cornerRadius = CornerRadius(ch / 2, ch / 2))
            drawText(label, color = accent, topLeft = Offset(cx + padX, cy))
        }
        val r = minOf(gap, fretH) * 0.36f
        val shine = lerp(accent, Color.White, 0.45f)
        if (shape.barre > 0) {
            val row = shape.barre - base
            val cy = top + (row + 0.5f) * fretH
            val x0 = left + shape.barreFrom * gap
            val x1 = left + shape.barreTo * gap
            drawRoundRect(
                Brush.verticalGradient(listOf(shine, accent), startY = cy - r, endY = cy + r),
                topLeft = Offset(x0 - r, cy - r),
                size = Size(x1 - x0 + 2 * r, 2 * r),
                cornerRadius = CornerRadius(r, r),
            )
        }
        for ((string, fret) in shape.dots()) {
            val row = fret - base
            if (row !in 0..4) continue
            val c = Offset(left + string * gap, top + (row + 0.5f) * fretH)
            drawCircle(Brush.radialGradient(listOf(shine, accent), center = Offset(c.x - r * 0.3f, c.y - r * 0.35f), radius = r * 1.2f), radius = r, center = c)
        }
        // x and o above the strings
        val my = top * 0.5f
        val mr = (top * 0.24f).coerceAtMost(gap * 0.3f)
        val mark = Stroke(width = unit * 1.4f, cap = StrokeCap.Round)
        val markColor = ink.copy(alpha = ink.alpha * 0.8f)
        for (s in 0 until 6) {
            val x = left + s * gap
            when (shape.frets[s]) {
                -1 -> {
                    drawLine(markColor, Offset(x - mr, my - mr), Offset(x + mr, my + mr), strokeWidth = unit * 1.4f, cap = StrokeCap.Round)
                    drawLine(markColor, Offset(x - mr, my + mr), Offset(x + mr, my - mr), strokeWidth = unit * 1.4f, cap = StrokeCap.Round)
                }
                0 -> drawCircle(markColor, radius = mr, center = Offset(x, my), style = mark)
            }
        }
    }
}
