package com.auvalys.music.feature.share

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.auvalys.music.ui.components.drawAuvalysTile

/** The Auvalys mark used on every poster and share picture. */
object BrandMark {
    /** The app tile (the default launcher icon: dark squircle with a light rim, the white mark), [size] px. */
    fun tile(c: Canvas, left: Float, top: Float, size: Float) {
        c.save()
        c.translate(left, top)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(c), Size(size, size)) { drawAuvalysTile() }
        c.restore()
    }

    /**
     * The mandatory poster mark (FEATURES.md 22.11): bottom centre, its bottom 92 px above the poster's bottom edge; a
     * 58 px navy tile and "Auvalys" in extra-bold 44, #F2F4F7 at 97 % with a shadow. Always drawn last.
     */
    fun posterMark(c: Canvas, posterW: Int, posterH: Int, extraBold: Typeface) {
        val tile = 58f
        val gap = 16f
        val text =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                typeface = extraBold
                textSize = 44f
                color = Gfx.withAlpha(0xFFF2F4F7.toInt(), 0.97f)
                setShadowLayer(10f, 0f, 3f, Gfx.withAlpha(Color.BLACK, 0.55f))
            }
        val word = "Auvalys"
        val tw = text.measureText(word)
        val total = tile + gap + tw
        val left = (posterW - total) / 2f
        val bottom = posterH - 92f
        val top = bottom - tile
        // a soft shadow under the tile so it reads on light photos too
        c.drawRoundRect(
            RectF(left, top + 3f, left + tile, bottom + 3f), 15f, 15f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Gfx.withAlpha(Color.BLACK, 0.35f); maskFilter = android.graphics.BlurMaskFilter(8f, android.graphics.BlurMaskFilter.Blur.NORMAL) },
        )
        tile(c, left, top, tile)
        val fm = text.fontMetrics
        val baseline = top + tile / 2f - (fm.ascent + fm.descent) / 2f
        c.drawText(word, left + tile + gap, baseline, text)
    }

    /** A footer for share pictures: the logo tile and the name, centred on [cx] with its middle at [cy]. */
    fun footer(c: Canvas, cx: Float, cy: Float, tileSize: Float, textSize: Float, bold: Typeface, color: Int = 0xFFF2F4F7.toInt()) {
        val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = bold; this.textSize = textSize; this.color = color }
        val gap = tileSize * 0.28f
        val tw = text.measureText("Auvalys")
        val left = cx - (tileSize + gap + tw) / 2f
        tile(c, left, cy - tileSize / 2f, tileSize)
        val fm = text.fontMetrics
        c.drawText("Auvalys", left + tileSize + gap, cy - (fm.ascent + fm.descent) / 2f, text)
    }
}
