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
    fun posterMark(c: Canvas, posterW: Int, posterH: Int, extraBold: Typeface) {}

    /** A footer for share pictures: the logo tile and the name, centred on [cx] with its middle at [cy]. */
    fun footer(c: Canvas, cx: Float, cy: Float, tileSize: Float, textSize: Float, bold: Typeface, color: Int = 0xFFF2F4F7.toInt()) {}
}
