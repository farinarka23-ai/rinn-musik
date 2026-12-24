package com.auvalys.music.feature.lyrics.share

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.res.ResourcesCompat
import com.auvalys.music.R
import kotlin.math.max
import kotlin.math.roundToInt

enum class ShareBackground(val label: Int) { GLASS(R.string.lyrics_share_glass), SOLID(R.string.lyrics_share_solid), BLUR(R.string.lyrics_share_blur), GRADIENT(R.string.lyrics_share_gradient) }

enum class ShareWeight(val label: Int, val weight: Int) { REGULAR(R.string.lyrics_share_regular, 400), MEDIUM(R.string.lyrics_share_medium, 500), BOLD(R.string.lyrics_share_bold, 700), BLACK(R.string.lyrics_share_black, 900) }

enum class ShareAlign { LEFT, CENTER, RIGHT }

data class ShareCardOptions(
    val background: ShareBackground = ShareBackground.GLASS,
    val ratio: ShareRatio = ShareRatio.SQUARE,
    /** Font resource name (null = the phone's font); the studios start with the app's lyrics font. */
    val font: String? = "inter",
    val weight: ShareWeight = ShareWeight.BOLD,
    val align: ShareAlign = ShareAlign.LEFT,
    val solid: Int = 0xFF121212.toInt(),
    /** 0 = automatic. */
    val textColor: Int = 0,
)

/** The "Fokus" look of a picture: all shown [rows], the user's lines among them ([selected]), the line in [focus], its fill. */
class FocusPicture(val rows: List<VideoLine>, val selected: IntRange, val focus: Int, val fill: Float)

/**
 * Draws the lyrics share picture (16.12) in any [ShareRatio]; one unit = the short side / 1080. The same code draws the
 * preview and the export.
 * - "Lirik" (the card): header with cover, title and artist; a big quote mark; the lines fitted from 118 units (124 for
 *   4:5, 132 for 9:16; x1.18 for handwriting) down to 36, line spacing 1.18; a footer with a hairline, the Auvalys mark
 *   and name.
 * - "Fokus" ([FocusPicture]): the app's lyrics view frozen ([FocusPainter], [FocusGeometry]).
 */
class ShareCardRenderer(private val context: Context) {
    @SuppressLint("DiscouragedApi")
    private fun bundled(name: String): Typeface? {
        val id = context.resources.getIdentifier(name, "font", context.packageName)
        return if (id == 0) null else runCatching { ResourcesCompat.getFont(context, id) }.getOrNull()
    }

    /**
     * Sets font [name] at [weight] on [p]. The bundled fonts are variable fonts: the weight is set on their 'wght' axis
     * (as the app's Compose text does), never by Android's fake bold, so every weight looks like itself and like the
     * preview and the pull-down. The phone's font takes the weight from its own family.
     */
    fun applyFont(p: Paint, name: String?, weight: Int) {
        val base = name?.let { bundled(it) }
        if (base == null) {
            p.typeface = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, weight, false) else if (weight >= 600) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            p.fontVariationSettings = null
            return
        }
        p.typeface = base
        // cleared first: a paint keeps its last settings and would skip the same text set on a new typeface
        p.fontVariationSettings = null
        p.fontVariationSettings = "'wght' $weight"
    }

    fun render(lines: List<String>, title: String, artist: String, cover: Bitmap?, palette: List<Int>, o: ShareCardOptions, size: Pair<Int, Int>, focus: FocusPicture? = null): Bitmap {
        val (width, height) = size
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val light = drawBackground(c, cover, palette, o, width, height)
        val ink = if (o.textColor != 0) o.textColor else if (light) 0xFF141414.toInt() else Color.WHITE
        if (focus != null) drawFocus(c, focus, title, artist, cover, palette, o, ink, width, height) else drawCard(c, lines, title, artist, cover, palette, o, ink, width, height)
        return bmp
    }

    /** The background of both looks; true when it is a light solid colour (dark ink then). */
    private fun drawBackground(c: Canvas, cover: Bitmap?, palette: List<Int>, o: ShareCardOptions, width: Int, height: Int): Boolean {
        val accent = palette.firstOrNull() ?: 0xFF3B4A7A.toInt()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        when (o.background) {
            ShareBackground.SOLID -> {
                c.drawColor(o.solid)
                return luminance(o.solid) > 0.5f
            }
            ShareBackground.GRADIENT -> {
                paint.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), accent, mix(accent, Color.BLACK, 0.78f), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            }
            ShareBackground.BLUR, ShareBackground.GLASS -> {
                c.drawColor(mix(accent, Color.BLACK, 0.6f))
                if (cover != null) {
                    val small = blurred(cover, 64)
                    paint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.45f) })
                    val s = max(width.toFloat() / small.width, height.toFloat() / small.height) * 1.15f
                    val dw = small.width * s
                    val dh = small.height * s
                    c.drawBitmap(small, null, RectF((width - dw) / 2, (height - dh) / 2, (width + dw) / 2, (height + dh) / 2), paint)
                    paint.colorFilter = null
                }
                paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), Color.argb(90, 0, 0, 0), Color.argb(150, 0, 0, 0), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            }
        }
        return false
    }

    private fun drawCard(c: Canvas, lines: List<String>, title: String, artist: String, cover: Bitmap?, palette: List<Int>, o: ShareCardOptions, ink: Int, width: Int, height: Int) {
        val u = ShareFit.unit(width, height)
        val accent = palette.firstOrNull() ?: 0xFF3B4A7A.toInt()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val margin = 84 * u
        val panel = RectF(margin * 0.6f, margin * 0.6f, width - margin * 0.6f, height - margin * 0.6f)
        if (o.background == ShareBackground.GLASS) drawGlassPanel(c, panel, u)
        val left = if (o.background == ShareBackground.GLASS) panel.left + margin * 0.7f else margin
        val right = width - left

        // header: cover (or an accent block), title and artist
        val coverSide = 132 * u
        val top = if (o.background == ShareBackground.GLASS) panel.top + margin * 0.7f else margin
        val coverRect = RectF(left, top, left + coverSide, top + coverSide)
        drawCover(c, cover, coverRect, 26 * u, accent)
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
        tp.color = ink
        applyFont(tp, o.font, max(700, o.weight.weight))
        tp.textSize = 46 * u
        val textLeft = coverRect.right + 32 * u
        val tw = right - textLeft
        c.drawText(TextUtils.ellipsize(title, tp, tw, TextUtils.TruncateAt.END).toString(), textLeft, coverRect.centerY() - 8 * u, tp)
        applyFont(tp, o.font, 400)
        tp.textSize = 36 * u
        tp.color = withAlpha(ink, 0.7f)
        c.drawText(TextUtils.ellipsize(artist, tp, tw, TextUtils.TruncateAt.END).toString(), textLeft, coverRect.centerY() + 42 * u, tp)

        // footer: hairline, mark and name
        val footerY = (if (o.background == ShareBackground.GLASS) panel.bottom - margin * 0.7f else height - margin)
        paint.color = withAlpha(ink, 0.22f)
        c.drawRect(left, footerY - 96 * u, right, footerY - 96 * u + max(1f, 2 * u), paint)
        val markSize = 54 * u
        drawMark(c, left, footerY - markSize, markSize, ink)
        applyFont(tp, "inter", 700)
        tp.textSize = 38 * u
        tp.color = ink
        c.drawText("Auvalys", left + markSize + 18 * u, footerY - 14 * u, tp)

        // a large decorative quote mark
        val qp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(ink, 0.18f)
            textSize = 260 * u
        }
        applyFont(qp, "playfair_display", 900)
        val areaTop = coverRect.bottom + 60 * u
        val areaBottom = footerY - 140 * u
        c.drawText("“", left - 12 * u, areaTop + 170 * u, qp)

        // the lyrics, fitted from the largest size down
        val hand = o.font == "caveat"
        var size = startSize(width, height) * (if (hand) 1.18f else 1f)
        val lp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = ink }
        applyFont(lp, o.font, o.weight.weight)
        val text = lines.joinToString("\n")
        val avail = (right - left).roundToInt()
        val maxH = areaBottom - (areaTop + 90 * u)
        var layout: StaticLayout
        while (true) {
            lp.textSize = size * u
            layout = staticLayout(text, lp, avail, o.align)
            if (layout.height <= maxH || size <= 36f) break
            size -= 4f
        }
        val ty = areaTop + 90 * u + (maxH - layout.height) / 2f
        c.save()
        c.translate(left, ty)
        layout.draw(c)
        c.restore()
    }

    /** The "Fokus" picture: header, footer and the lyric lines frozen on the line in focus. */
    private fun drawFocus(c: Canvas, f: FocusPicture, title: String, artist: String, cover: Bitmap?, palette: List<Int>, o: ShareCardOptions, ink: Int, width: Int, height: Int) {
        val g = FocusGeometry.of(width, height, o.background == ShareBackground.GLASS)
        drawFocusChrome(c, g, title, artist, cover, palette.firstOrNull() ?: 0xFF3B4A7A.toInt(), o, ink)
        val area = RectF(g.area.left, g.area.top, g.area.right, g.area.bottom)
        val painter = FocusPainter(this, f.rows, f.selected, area, o, ink, g.unit, g.textUnits, g.anchorShare)
        painter.drawFrozen(c, f.focus, f.fill)
        painter.release()
    }

    /** The still parts of a "Fokus" frame: glass panel, cover, title, artist, the Auvalys mark and name. */
    internal fun drawFocusChrome(c: Canvas, g: FocusGeometry, title: String, artist: String, cover: Bitmap?, accent: Int, o: ShareCardOptions, ink: Int) {
        val u = g.unit
        g.panel?.let { drawGlassPanel(c, RectF(it.left, it.top, it.right, it.bottom), u) }
        val coverRect = RectF(g.cover.left, g.cover.top, g.cover.right, g.cover.bottom)
        drawCover(c, cover, coverRect, (if (g.landscape) 36 else 24) * u, accent)
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
        tp.color = ink
        applyFont(tp, o.font, max(700, o.weight.weight))
        tp.textSize = g.titleSize
        val tw = g.textRight - g.textLeft
        c.drawText(TextUtils.ellipsize(title, tp, tw, TextUtils.TruncateAt.END).toString(), g.textLeft, g.titleBase, tp)
        applyFont(tp, o.font, 400)
        tp.textSize = g.artistSize
        tp.color = withAlpha(ink, 0.7f)
        c.drawText(TextUtils.ellipsize(artist, tp, tw, TextUtils.TruncateAt.END).toString(), g.textLeft, g.artistBase, tp)
        drawMark(c, g.markLeft, g.markTop, g.markSize, withAlpha(ink, 0.85f))
        applyFont(tp, "inter", 700)
        tp.textSize = g.nameSize
        tp.color = withAlpha(ink, 0.85f)
        c.drawText("Auvalys", g.markLeft + g.markSize + 16 * u, g.markTop + g.markSize - 10 * u, tp)
    }

    private fun drawCover(c: Canvas, cover: Bitmap?, rect: RectF, radius: Float, accent: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (cover != null) {
            val sh = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val s = max(rect.width() / cover.width, rect.height() / cover.height)
            sh.setLocalMatrix(android.graphics.Matrix().apply { setScale(s, s); postTranslate(rect.left + (rect.width() - cover.width * s) / 2, rect.top + (rect.height() - cover.height * s) / 2) })
            paint.shader = sh
        } else {
            paint.color = accent
        }
        c.drawRoundRect(rect, radius, radius, paint)
    }

    private fun drawMark(c: Canvas, left: Float, top: Float, size: Float, color: Int) {
        val mark = ResourcesCompat.getDrawable(context.resources, R.drawable.ic_notification, null) ?: return
        mark.setBounds(left.roundToInt(), top.roundToInt(), (left + size).roundToInt(), (top + size).roundToInt())
        mark.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        mark.draw(c)
    }

    private fun staticLayout(text: String, paint: TextPaint, width: Int, align: ShareAlign): StaticLayout {
        val a =
            when (align) {
                ShareAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL
                ShareAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
                ShareAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
            }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setAlignment(a).setLineSpacing(0f, 1.18f).setIncludePad(false).build()
    }

    /** A small blurred copy of [src] (box blur three times on a 64 px picture). */
    internal fun blurred(src: Bitmap, size: Int): Bitmap {
        val w = size
        val h = max(1, size * src.height / max(1, src.width))
        val small = Bitmap.createScaledBitmap(src, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        repeat(3) { box(px, w, h, 3) }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    private fun box(px: IntArray, w: Int, h: Int, r: Int) {
        val tmp = IntArray(px.size)
        for (pass in 0..1) {
            val from = if (pass == 0) px else tmp
            val to = if (pass == 0) tmp else px
            val lenOuter = if (pass == 0) h else w
            val lenInner = if (pass == 0) w else h
            for (o in 0 until lenOuter) {
                for (i in 0 until lenInner) {
                    var a = 0
                    var rr = 0
                    var g = 0
                    var b = 0
                    var n = 0
                    for (k in -r..r) {
                        val j = (i + k).coerceIn(0, lenInner - 1)
                        val p = if (pass == 0) from[o * w + j] else from[j * w + o]
                        a += p ushr 24
                        rr += (p shr 16) and 0xFF
                        g += (p shr 8) and 0xFF
                        b += p and 0xFF
                        n++
                    }
                    val v = ((a / n) shl 24) or ((rr / n) shl 16) or ((g / n) shl 8) or (b / n)
                    if (pass == 0) to[o * w + i] = v else to[i * w + o] = v
                }
            }
        }
    }

    companion object {
        /** The card's first lyric size in units: 132 for 9:16, 124 for 4:5, 118 for 1:1 and 16:9. */
        fun startSize(width: Int, height: Int): Float {
            val tall = height.toFloat() / width
            return if (tall >= 1.7f) 132f else if (tall >= 1.2f) 124f else 118f
        }

        /** The frosted rounded panel of Kaca: a light fill, a top sheen and a specular rim. */
        fun drawGlassPanel(c: Canvas, panel: RectF, u: Float) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val r = 56 * u
            paint.color = Color.argb(46, 255, 255, 255)
            c.drawRoundRect(panel, r, r, paint)
            paint.color = Color.BLACK
            paint.shader = LinearGradient(0f, panel.top, 0f, panel.top + panel.height() * 0.35f, Color.argb(40, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawRoundRect(panel, r, r, paint)
            val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.2f * u
                shader = LinearGradient(panel.left, panel.top, panel.right, panel.bottom, Color.argb(150, 255, 255, 255), Color.argb(30, 255, 255, 255), Shader.TileMode.CLAMP)
            }
            c.drawRoundRect(panel, r, r, rim)
        }

        /** Up to five colours of a cover, most common first. */
        fun coverColors(b: Bitmap): List<Int> {
            val s = Bitmap.createScaledBitmap(b, 24, 24, true)
            val px = IntArray(24 * 24)
            s.getPixels(px, 0, 24, 0, 0, 24, 24)
            val buckets = HashMap<Int, IntArray>()
            for (p in px) {
                val key = ((Color.red(p) shr 5) shl 6) or ((Color.green(p) shr 5) shl 3) or (Color.blue(p) shr 5)
                val acc = buckets.getOrPut(key) { IntArray(4) }
                acc[0] += Color.red(p)
                acc[1] += Color.green(p)
                acc[2] += Color.blue(p)
                acc[3]++
            }
            return buckets.values.sortedByDescending { it[3] }.take(5).map { Color.rgb(it[0] / it[3], it[1] / it[3], it[2] / it[3]) }
        }

        fun luminance(c: Int): Float = (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f

        fun mix(a: Int, b: Int, t: Float): Int =
            Color.rgb(
                (Color.red(a) + (Color.red(b) - Color.red(a)) * t).roundToInt(),
                (Color.green(a) + (Color.green(b) - Color.green(a)) * t).roundToInt(),
                (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).roundToInt(),
            )

        fun withAlpha(c: Int, a: Float): Int = Color.argb((a * 255).roundToInt(), Color.red(c), Color.green(c), Color.blue(c))
    }
}
