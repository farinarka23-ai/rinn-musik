package com.auvalys.music.feature.lyrics

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection

/**
 * Draws a text layout with a karaoke sweep: the unsung part in a dim ink, the sung part in full ink, with a soft edge
 * of [edgePx]. Works line by line for wrapped text and from the right for right-to-left text. Allocation free per
 * frame (one offscreen layer for the edge).
 */
class SweepPainter(private val edgePx: Float) {
    private val layerPaint = Paint()
    private val ltrEdge = Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black, startX = 0f, endX = edgePx)
    private val rtlEdge = Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent, startX = 0f, endX = edgePx)
    private var bounds = Rect.Zero

    /**
     * Draws [layout] swept to [along] px along the wrapped text (7D.5): the unsung text in [dim], the sung part in [full]
     * with the soft edge ending at the edge position; every visual line before it fully sung (the edge runs its width past
     * the end of a line, so the last letter is fully lit). Left-to-right lines.
     */
    fun DrawScope.drawAlong(layout: TextLayoutResult, along: Float, full: Color, dim: Color) {
        if (along <= 0f) {
            drawText(layout, color = dim)
            return
        }
        drawText(layout, color = dim)
        val w = layout.size.width.toFloat()
        val h = layout.size.height.toFloat()
        if (bounds.width != w + edgePx * 2 || bounds.height != h) bounds = Rect(-edgePx, 0f, w + edgePx, h)
        val canvas = drawContext.canvas
        canvas.saveLayer(bounds, layerPaint)
        var cum = 0f
        for (line in 0 until layout.lineCount) {
            val left = layout.getLineLeft(line)
            val right = layout.getLineRight(line)
            val top = layout.getLineTop(line)
            val bottom = layout.getLineBottom(line)
            val len = right - left + edgePx
            if (along >= cum + len) {
                clipRect(left = -edgePx, top = top, right = w + edgePx, bottom = bottom) { drawText(layout, color = full) }
                cum += len
                continue
            }
            val x = left + (along - cum)
            clipRect(left = -edgePx, top = top, right = x, bottom = bottom) { drawText(layout, color = full) }
            translate(left = x - edgePx, top = top) { drawRect(ltrEdge, size = Size(edgePx, bottom - top), blendMode = BlendMode.DstOut) }
            break
        }
        canvas.restore()
    }

    /** [filled] is the sung part in characters of the layout's text (fractional). */
    fun DrawScope.drawSwept(layout: TextLayoutResult, filled: Float, full: Color, dim: Color, hardEdge: Boolean = false) {
        val len = layout.layoutInput.text.length
        if (filled <= 0f || len == 0) {
            drawText(layout, color = dim)
            return
        }
        if (filled >= len) {
            drawText(layout, color = full)
            return
        }
        drawText(layout, color = dim)
        val w = layout.size.width.toFloat()
        val h = layout.size.height.toFloat()
        if (bounds.width != w + edgePx * 2 || bounds.height != h) bounds = Rect(-edgePx, 0f, w + edgePx, h)
        val canvas = drawContext.canvas
        canvas.saveLayer(bounds, layerPaint)
        for (line in 0 until layout.lineCount) {
            val start = layout.getLineStart(line)
            if (filled <= start) break
            val end = layout.getLineEnd(line, visibleEnd = true)
            val top = layout.getLineTop(line)
            val bottom = layout.getLineBottom(line)
            val left = layout.getLineLeft(line)
            val right = layout.getLineRight(line)
            val rtl = layout.getParagraphDirection(start) == ResolvedTextDirection.Rtl
            val whole = filled >= end
            val x =
                if (whole) {
                    if (rtl) left else right
                } else {
                    val ci = filled.toInt().coerceIn(start, end)
                    val frac = filled - ci
                    val x0 = layout.getHorizontalPosition(ci, usePrimaryDirection = true)
                    val x1 = if (ci + 1 >= end) (if (rtl) left else right) else layout.getHorizontalPosition(ci + 1, usePrimaryDirection = true)
                    x0 + (x1 - x0) * frac
                }
            // the soft edge: full ink at x - edge fading to nothing at the edge position x
            val soft = !(hardEdge || whole)
            if (!rtl) {
                clipRect(left = -edgePx, top = top, right = x, bottom = bottom) { drawText(layout, color = full) }
                if (soft) translate(left = x - edgePx, top = top) { drawRect(ltrEdge, size = Size(edgePx, bottom - top), blendMode = BlendMode.DstOut) }
            } else {
                clipRect(left = x, top = top, right = w + edgePx, bottom = bottom) { drawText(layout, color = full) }
                if (soft) translate(left = x, top = top) { drawRect(rtlEdge, size = Size(edgePx, bottom - top), blendMode = BlendMode.DstOut) }
            }
        }
        canvas.restore()
    }
}

/** Total sweep length of [layout] in px: every visual line counts as its width plus [edgePx] (7D.5). */
internal fun sweepLength(layout: TextLayoutResult, edgePx: Float): Float {
    var sum = 0f
    for (line in 0 until layout.lineCount) sum += layout.getLineRight(line) - layout.getLineLeft(line) + edgePx
    return sum
}

/** Distance along the wrapped text (px, each visual line = width + [edgePx]) of the left edge of character [ci]. */
internal fun alongOfChar(layout: TextLayoutResult, ci: Int, edgePx: Float): Float {
    val len = layout.layoutInput.text.length
    val c = ci.coerceIn(0, len)
    val target = if (c >= len) layout.lineCount - 1 else layout.getLineForOffset(c)
    var sum = 0f
    for (line in 0 until target) sum += layout.getLineRight(line) - layout.getLineLeft(line) + edgePx
    val x = if (c >= len) layout.getLineRight(target) else layout.getHorizontalPosition(c, usePrimaryDirection = true)
    return sum + (x - layout.getLineLeft(target)).coerceAtLeast(0f)
}

/** What the phone can afford for lyrics effects (16.9: blur off on low-RAM phones, in battery saver, without animations). */
object LyricsDevice {
    fun animationsOn(context: Context): Boolean =
        try {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        } catch (_: RuntimeException) {
            true
        }

    fun lowRam(context: Context): Boolean = context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true

    fun powerSave(context: Context): Boolean = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true

    /** Blurring other lines is possible (Android 12+, enough memory, no battery saver, animations on). */
    fun canBlur(context: Context): Boolean = Build.VERSION.SDK_INT >= 31 && !lowRam(context) && !powerSave(context) && animationsOn(context) && com.auvalys.music.feature.performance.PerfMode.current.lyricBlur
}
