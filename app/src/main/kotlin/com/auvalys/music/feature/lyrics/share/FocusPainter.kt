package com.auvalys.music.feature.lyrics.share

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import com.auvalys.music.feature.lyrics.share.ShareCardRenderer.Companion.withAlpha
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Draws the lyric lines of the "Fokus" look (the app's lyrics view, frozen for a picture or in time for a video) on any
 * canvas: the line in focus sharp and bright with the word fill, the others dimmer, a little smaller and blurred by
 * their distance, the area's top and bottom fading out.
 *
 * [rows] are all shown lines in order (a few lines of the song around the user's lines, which are [selected]); times are
 * clip-relative for a video. Every line is drawn once into bitmaps cut to its letters:
 * - sharp alpha masks at full size and at the stepped-back size (0.94), copied to whole pixels each frame (Android's
 *   fastest bitmap path; the fill and the edge fade are gradients on them);
 * - per blur step a small picture in the ink colour (drawn 1/s small, its alpha blurred with three box passes).
 * Every blurred line of a frame goes into one small layer (2.5 units a pixel; the blur hides it) that fades at its edges
 * and is drawn scaled up once. Only the few frames of a line growing into focus draw a mask scaled. No text layout and
 * little pixel work per frame, so it stays cheap on a weak phone; the export's canvas and the preview's draw the same.
 */
internal class FocusPainter(
    fonts: ShareCardRenderer,
    private val rows: List<VideoLine>,
    private val selected: IntRange,
    private val area: RectF,
    o: ShareCardOptions,
    private val ink: Int,
    private val unit: Float,
    textUnits: Float,
    private val anchorShare: Float,
) {
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val layouts: List<StaticLayout>
    private val tops: FloatArray
    private val size: Float
    private val edge: Float
    private val wordOffset: Float
    private val originX: Float
    private val steps: List<FocusMotion.Step>
    private val left0 = area.left.roundToInt()

    private val sharps = HashMap<Int, Sharp>()
    private val blurs = HashMap<Int, Blur>()
    private val spritePaint = Paint()
    private val scaledPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dst = RectF()

    /** The edge fade in the frame's coordinates (the ink, its alpha 0 - 1 - 1 - 0 over the area). */
    private val fadeShader: Shader
    private val fadeTop: Float
    private val fadeBottom: Float
    private val fadeColors: IntArray

    /** The blurred lines of a frame: one small ARGB layer, [layerScale] frame px per layer px. */
    private val layerScale = max(1f, unit * 2.5f)
    private val layer: Bitmap =
        Bitmap.createBitmap(max(1, ceil(area.width() / layerScale).toInt()), max(1, ceil(area.height() / layerScale).toInt()), Bitmap.Config.ARGB_8888)
    private val layerCanvas = Canvas(layer)
    private val layerFade =
        Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            shader = LinearGradient(0f, 0f, 0f, layer.height.toFloat(), intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK, Color.TRANSPARENT), FADE_STOPS, Shader.TileMode.CLAMP)
        }
    private val layerDraw = Paint(Paint.FILTER_BITMAP_FLAG)

    // timings for the log (export only)
    private var frames = 0
    private var maskNanos = 0L
    private var sharpNanos = 0L
    private var blurNanos = 0L
    private var layerNanos = 0L

    /** A sharp alpha mask placed at whole pixels: its top-left at ([left], [top]) of the line's box. */
    private class Sharp(val bitmap: Bitmap, val left: Int, val top: Int)

    /** A blurred picture in the ink, drawn [scale] times its size from ([left], [top]) of the line's box. */
    private class Blur(val bitmap: Bitmap, val scale: Float, val left: Float, val top: Float)

    init {
        fonts.applyFont(paint, o.font, o.weight.weight)
        paint.color = ink
        val width = max(1, area.width().roundToInt())
        // the size: as large as the look wants, smaller when one of the user's lines would take over half the area
        var s = textUnits * (if (o.font == "caveat") 1.15f else 1f)
        var lays: List<StaticLayout>
        while (true) {
            paint.textSize = s * unit
            lays = rows.map { layout(it.text, width, o.align) }
            val tallest = selected.filter { it in lays.indices }.maxOfOrNull { lays[it].height } ?: 0
            if (tallest <= area.height() * 0.46f || s <= 40f) break
            s -= 4f
        }
        layouts = lays
        size = s * unit
        edge = size * 0.36f
        wordOffset = size * 0.18f
        val gap = size * 0.58f
        tops = FloatArray(rows.size)
        var y = 0f
        for (i in rows.indices) {
            tops[i] = y
            y += layouts[i].height + gap
        }
        originX =
            when (o.align) {
                ShareAlign.LEFT -> 0f
                ShareAlign.CENTER -> area.width() / 2f
                ShareAlign.RIGHT -> area.width()
            }
        steps = FocusMotion.steps(rows.slice(selected))
        // the area's edges fade like the app's lyrics view: 13 % at the top, 14 % at the bottom
        fadeTop = area.top + area.height() * 0.13f
        fadeBottom = area.top + area.height() * 0.86f
        fadeColors = intArrayOf(withAlpha(ink, 0f), withAlpha(ink, 1f), withAlpha(ink, 1f), withAlpha(ink, 0f))
        fadeShader = LinearGradient(0f, area.top, 0f, area.bottom, fadeColors, FADE_STOPS, Shader.TileMode.CLAMP)
    }

    private fun layout(text: String, width: Int, align: ShareAlign): StaticLayout {
        val a =
            when (align) {
                ShareAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL
                ShareAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
                ShareAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
            }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setAlignment(a).setLineSpacing(0f, 1.1f).setIncludePad(false).build()
    }

    /** The frozen look of a picture: the user's line [focus] in focus, its word fill at [fill] (0..1). */
    fun drawFrozen(c: Canvas, focus: Int, fill: Float) {
        if (rows.isEmpty() || selected.isEmpty()) return
        val anchor = selected.first + focus.coerceIn(0, selected.last - selected.first)
        val scroll = tops[anchor]
        frame(c) {
            for (i in rows.indices) {
                val y = place(i, scroll) ?: continue
                val line = rows[i]
                val focused = i == anchor
                val along = if (focused && line.words.isNotEmpty() && ltr(i)) alongAt(i, FocusMotion.timeAtFraction(line.words, fill)) else null
                drawRow(c, i, y, FocusMotion.distance(i, anchor.toFloat()), if (focused) 1f else 0f, along)
            }
        }
    }

    /** The look at [t] ms of a video clip. */
    fun drawAt(c: Canvas, t: Float) {
        if (rows.isEmpty() || selected.isEmpty()) return
        val first = selected.first
        val anchorRow = first + FocusMotion.anchorAt(steps, t)
        val eased = first + FocusMotion.easedAnchor(steps, t)
        val target: (Int) -> Float = { tops[first + it] }
        frame(c) {
            for (i in rows.indices) {
                val delay = FocusMotion.waveDelayMs(tops[i] - tops[anchorRow], size)
                val scroll = FocusMotion.glide(steps, target, t - delay)
                val y = place(i, scroll) ?: continue
                val line = rows[i]
                val lit = if (i in selected) FocusMotion.lit(line.startMs, line.endMs, t) else 0f
                val along = if (lit > 0f && line.words.isNotEmpty() && ltr(i)) alongAt(i, t) else null
                drawRow(c, i, y, FocusMotion.distance(i, eased), lit, along)
            }
        }
    }

    /** Clears the layer, draws [body] (sharp lines on [c], blurred ones into the layer), then the faded layer. */
    private inline fun frame(c: Canvas, body: () -> Unit) {
        frames++
        layer.eraseColor(Color.TRANSPARENT)
        c.save()
        c.clipRect(area)
        body()
        val t0 = System.nanoTime()
        layerCanvas.drawRect(0f, 0f, layer.width.toFloat(), layer.height.toFloat(), layerFade)
        dst.set(area.left, area.top, area.left + layer.width * layerScale, area.top + layer.height * layerScale)
        c.drawBitmap(layer, null, dst, layerDraw)
        layerNanos += System.nanoTime() - t0
        c.restore()
    }

    /** Frees the masks (the small layer is left to the garbage collector) and logs where the time went. */
    fun release() {
        if (frames > 1) {
            Log.i(
                "AuvalysVideo",
                "focus: $frames frames; sharp ${sharpNanos / 1_000_000} ms, blurred ${blurNanos / 1_000_000} ms, layer ${layerNanos / 1_000_000} ms; " +
                    "${sharps.size + blurs.size} masks made in ${maskNanos / 1_000_000} ms",
            )
        }
        for (m in sharps.values) m.bitmap.recycle()
        for (m in blurs.values) m.bitmap.recycle()
        sharps.clear()
        blurs.clear()
    }

    /** The top of row [i] on the canvas with the view scrolled to [scroll], or null when it is outside the area. */
    private fun place(i: Int, scroll: Float): Float? {
        val y = area.top + area.height() * anchorShare + tops[i] - scroll
        if (y > area.bottom || y + layouts[i].height < area.top) return null
        return y
    }

    private fun ltr(i: Int): Boolean = layouts[i].lineCount == 0 || layouts[i].getParagraphDirection(0) == Layout.DIR_LEFT_TO_RIGHT

    private fun drawRow(c: Canvas, i: Int, rowY: Float, d: Float, lit: Float, along: Float?) {
        val base = FocusMotion.alphaFor(d)
        val blur = FocusMotion.blurFor(d) * (1f - lit)
        val scale = FocusMotion.scaleFor(lit)
        val (full, dim) = FocusMotion.inks(base, lit, along != null)
        val sharpShare = 1f - blur.coerceAtMost(1f)
        if (sharpShare > 0.002f) {
            val t0 = System.nanoTime()
            when {
                scale >= 1f -> drawSprite(c, i, 0, rowY, full * sharpShare, dim * sharpShare, along)
                scale <= STEP_BACK + 0.0001f -> drawSprite(c, i, 1, rowY, full * sharpShare, dim * sharpShare, null)
                else -> drawScaled(c, i, rowY, scale, full * sharpShare, dim * sharpShare, along)
            }
            sharpNanos += System.nanoTime() - t0
        }
        if (blur > 0.002f) {
            val t0 = System.nanoTime()
            // into the layer (its own coordinates: the area's top-left, 1 / layerScale)
            layerCanvas.save()
            layerCanvas.scale(1f / layerScale, 1f / layerScale)
            layerCanvas.translate(0f, rowY - area.top)
            if (scale != 1f) layerCanvas.scale(scale, scale, originX, 0f)
            val lo = floor(blur).toInt()
            val f = blur - lo
            // between two steps both, crossfaded (step 0 is the sharp line)
            if (lo >= 1) drawBlur(i, lo, full * (1f - f))
            if (f > 0.002f && lo + 1 <= FocusMotion.MAX_BLUR) drawBlur(i, lo + 1, full * f)
            layerCanvas.restore()
            blurNanos += System.nanoTime() - t0
        }
    }

    /**
     * A sharp line at whole pixels ([key] 0 = full size, 1 = stepped back): one copy of its mask in the ink at [full]
     * (with the edge fade when it reaches an edge), or with the fill ([along]) row by row: before the edge [full],
     * after it [dim], the row with the edge a gradient from full to dim over one soft edge.
     */
    private fun drawSprite(c: Canvas, i: Int, key: Int, rowY: Float, full: Float, dim: Float, along: Float?) {
        val m = sharp(i, key)
        val rowTop = rowY.roundToInt()
        val x = left0 + m.left
        val y = rowTop + m.top
        val fx = x.toFloat()
        val fy = y.toFloat()
        if (along == null) {
            val a = full.coerceIn(0f, 1f)
            if (a <= 0.002f) return
            val edges = fy < fadeTop || fy + m.bitmap.height > fadeBottom
            spritePaint.shader = if (edges) fadeShader else null
            spritePaint.color = if (edges) Color.argb((a * 255).roundToInt(), 0, 0, 0) else withAlpha(ink, a)
            c.drawBitmap(m.bitmap, fx, fy, spritePaint)
            spritePaint.shader = null
            return
        }
        val lay = layouts[i]
        val fullInk = withAlpha(ink, full.coerceIn(0f, 1f))
        val dimInk = withAlpha(ink, dim.coerceIn(0f, 1f))
        var cum = 0f
        for (r in 0 until lay.lineCount) {
            val left = lay.getLineLeft(r)
            val len = lay.getLineRight(r) - left + edge
            val top = if (r == 0) fy else (rowTop + lay.getLineTop(r)).toFloat()
            val bottom = if (r == lay.lineCount - 1) fy + m.bitmap.height else (rowTop + lay.getLineBottom(r)).toFloat()
            c.save()
            c.clipRect(fx, top, fx + m.bitmap.width, bottom)
            when {
                along >= cum + len -> spritePaint.color = fullInk
                along <= cum -> spritePaint.color = dimInk
                else -> {
                    val ex = left0 + left + (along - cum)
                    spritePaint.color = Color.BLACK
                    spritePaint.shader = LinearGradient(ex - edge, 0f, ex, 0f, fullInk, dimInk, Shader.TileMode.CLAMP)
                }
            }
            c.drawBitmap(m.bitmap, fx, fy, spritePaint)
            spritePaint.shader = null
            c.restore()
            cum += len
        }
    }

    /** A line between the two sizes (the few frames it grows into focus): its full-size mask drawn scaled. */
    private fun drawScaled(c: Canvas, i: Int, rowY: Float, scale: Float, full: Float, dim: Float, along: Float?) {
        val m = sharp(i, 0)
        val lay = layouts[i]
        c.save()
        c.translate(left0.toFloat(), rowY)
        c.scale(scale, scale, originX, 0f)
        dst.set(m.left.toFloat(), m.top.toFloat(), (m.left + m.bitmap.width).toFloat(), (m.top + m.bitmap.height).toFloat())
        if (along == null) {
            scaledPaint.color = withAlpha(ink, full.coerceIn(0f, 1f))
            c.drawBitmap(m.bitmap, null, dst, scaledPaint)
        } else {
            val fullInk = withAlpha(ink, full.coerceIn(0f, 1f))
            val dimInk = withAlpha(ink, dim.coerceIn(0f, 1f))
            var cum = 0f
            for (r in 0 until lay.lineCount) {
                val left = lay.getLineLeft(r)
                val len = lay.getLineRight(r) - left + edge
                val top = if (r == 0) dst.top else lay.getLineTop(r).toFloat()
                val bottom = if (r == lay.lineCount - 1) dst.bottom else lay.getLineBottom(r).toFloat()
                c.save()
                c.clipRect(dst.left, top, dst.right, bottom)
                when {
                    along >= cum + len -> scaledPaint.color = fullInk
                    along <= cum -> scaledPaint.color = dimInk
                    else -> {
                        val ex = left + (along - cum)
                        scaledPaint.color = Color.BLACK
                        scaledPaint.shader = LinearGradient(ex - edge, 0f, ex, 0f, fullInk, dimInk, Shader.TileMode.CLAMP)
                    }
                }
                c.drawBitmap(m.bitmap, null, dst, scaledPaint)
                scaledPaint.shader = null
                c.restore()
                cum += len
            }
        }
        c.restore()
    }

    /** Row [i] at blur [level] into the layer (its canvas already placed for the row). */
    private fun drawBlur(i: Int, level: Int, alpha: Float) {
        val a = alpha.coerceIn(0f, 1f)
        if (a <= 0.002f) return
        val m = blurs.getOrPut(i * 8 + level) { makeBlur(layouts[i], level) }
        scaledPaint.color = Color.argb((a * 255).roundToInt(), 0, 0, 0)
        dst.set(m.left, m.top, m.left + m.bitmap.width * m.scale, m.top + m.bitmap.height * m.scale)
        layerCanvas.drawBitmap(m.bitmap, null, dst, scaledPaint)
    }

    /** The fill of row [i] at [t] along its wrapped text. */
    private fun alongAt(i: Int, t: Float): Float {
        val lay = layouts[i]
        val words = rows[i].words
        val text = rows[i].text
        val total = total(lay)
        return FocusMotion.along(
            words, t, total,
            startOf = { k -> alongOfChar(lay, words[k].charStart) + wordOffset },
            endOf = { k ->
                var e = words[k].charEnd.coerceIn(0, text.length)
                while (e > words[k].charStart && text[e - 1].isWhitespace()) e--
                alongOfChar(lay, e) + wordOffset
            },
        )
    }

    private fun total(lay: StaticLayout): Float {
        var sum = 0f
        for (r in 0 until lay.lineCount) sum += lay.getLineRight(r) - lay.getLineLeft(r) + edge
        return sum
    }

    /** Distance along the wrapped text of the left edge of character [ci]. */
    private fun alongOfChar(lay: StaticLayout, ci: Int): Float {
        val len = lay.text.length
        val ch = ci.coerceIn(0, len)
        val row = if (ch >= len) lay.lineCount - 1 else lay.getLineForOffset(ch)
        var sum = 0f
        for (r in 0 until row) sum += lay.getLineRight(r) - lay.getLineLeft(r) + edge
        val x = if (ch >= len) lay.getLineRight(row) else lay.getPrimaryHorizontal(ch)
        return sum + (x - lay.getLineLeft(row)).coerceAtLeast(0f)
    }

    /** The letters' horizontal extent of [lay] (left, right). */
    private fun extent(lay: StaticLayout): Pair<Float, Float> {
        var minLeft = Float.MAX_VALUE
        var maxRight = -Float.MAX_VALUE
        for (r in 0 until lay.lineCount) {
            minLeft = minOf(minLeft, lay.getLineLeft(r))
            maxRight = maxOf(maxRight, lay.getLineRight(r))
        }
        return if (maxRight < minLeft) 0f to 1f else minLeft to maxRight
    }

    /** Row [i]'s sharp mask: [key] 0 at full size, 1 stepped back (0.94 around the alignment edge, as drawn). */
    private fun sharp(i: Int, key: Int): Sharp =
        sharps.getOrPut(i * 2 + key) {
            val t0 = System.nanoTime()
            val lay = layouts[i]
            val s = if (key == 0) 1f else STEP_BACK
            val (minLeft, maxRight) = extent(lay)
            // room for letters that reach past the line's box (italics, swashes)
            val pad = ceil(size * 0.25f).toInt()
            val left = floor(originX + (minLeft - originX) * s).toInt() - pad
            val right = ceil(originX + (maxRight - originX) * s).toInt() + pad
            val bmp = Bitmap.createBitmap(max(1, right - left), max(1, ceil(lay.height * s).toInt() + 2 * pad), Bitmap.Config.ALPHA_8)
            val mc = Canvas(bmp)
            mc.translate(-left.toFloat(), pad.toFloat())
            if (s != 1f) mc.scale(s, s, originX, 0f)
            paint.shader = null
            paint.color = Color.WHITE
            lay.draw(mc)
            maskNanos += System.nanoTime() - t0
            Sharp(bmp, left, -pad)
        }

    /** Row [lay] at blur [level]: drawn 1/s small, its alpha blurred, then put in the ink colour. */
    private fun makeBlur(lay: StaticLayout, level: Int): Blur {
        val t0 = System.nanoTime()
        val sigma = blurUnits(level) * unit
        // three box passes of radius r give a blur of about sqrt(r (r + 1)) px: drawn 1/s small, r = 2 fits
        val s = max(1f, sigma / 2.45f)
        val r = if (sigma / s >= 2f) 2 else 1
        val pad = ceil(sigma * 3f + size * 0.25f)
        val (minLeft, maxRight) = extent(lay)
        val left = floor(minLeft) - pad
        val w = max(1, ceil((maxRight - left + pad) / s).toInt())
        val h = max(1, ceil((lay.height + 2 * pad) / s).toInt())
        val alpha = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val mc = Canvas(alpha)
        mc.scale(1f / s, 1f / s)
        mc.translate(-left, pad)
        paint.shader = null
        paint.color = Color.WHITE
        lay.draw(mc)
        val stride = alpha.rowBytes
        val buf = ByteBuffer.allocate(stride * h)
        alpha.copyPixelsToBuffer(buf)
        val bytes = buf.array()
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) px[y * w + x] = bytes[y * stride + x].toInt() and 0xFF
        val tmp = IntArray(w * h)
        repeat(3) {
            MaskBlur.rows(px, tmp, w, h, r)
            MaskBlur.columns(tmp, px, w, h, r)
        }
        for (y in 0 until h) for (x in 0 until w) bytes[y * stride + x] = px[y * w + x].coerceIn(0, 255).toByte()
        buf.rewind()
        alpha.copyPixelsFromBuffer(buf)
        // in the ink (opaque; the row's opacity is applied when it is drawn)
        val colored = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(colored).drawBitmap(alpha, 0f, 0f, Paint().apply { color = ink or 0xFF000000.toInt() })
        alpha.recycle()
        maskNanos += System.nanoTime() - t0
        return Blur(colored, s, left, -pad)
    }

    companion object {
        private val FADE_STOPS = floatArrayOf(0f, 0.13f, 0.86f, 1f)

        /** The size of a line that is not being sung. */
        private const val STEP_BACK = 0.94f

        /** Blur of a step in units (1 unit = short side / 1080): a little stronger than the app's, for a small picture. */
        fun blurUnits(level: Int): Float = 4f + 3f * (level - 1)
    }
}
