package com.auvalys.music.feature.lyrics.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.res.ResourcesCompat
import com.auvalys.music.R
import com.auvalys.music.feature.lyrics.share.ShareCardRenderer.Companion.luminance
import com.auvalys.music.feature.lyrics.share.ShareCardRenderer.Companion.mix
import com.auvalys.music.feature.lyrics.share.ShareCardRenderer.Companion.withAlpha
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** The looks of the share video (the picture studio offers [FOCUS] and [LYRICS]). */
enum class VideoStyle(val label: Int) {
    /** The app's lyrics view: the line being sung sharp with the word fill, the others dimmer and blurred, gliding on. */
    FOCUS(R.string.lyrics_video_style_focus),

    /** The lyrics card of the picture share, with the lines appearing and lighting up in time. */
    LYRICS(R.string.lyrics_video_style_lyrics),

    /** A glass "now playing" card: cover, title, a running progress bar and times, controls, optional lyric line. */
    CARD(R.string.lyrics_video_style_card),
}

/** Everything a share video shows; the preview and the export draw the same scene. */
class VideoScene(
    val style: VideoStyle,
    val options: ShareCardOptions,
    val title: String,
    val artist: String,
    val cover: Bitmap?,
    val palette: List<Int>,
    /** The selected lines, times relative to the clip start (-1 for plain lyrics); may be empty for the card. */
    val lines: List<VideoLine>,
    /** Where the clip starts in the song (the card's times count from here). */
    val clipStartMs: Long,
    val lengthMs: Long,
    /** Length of the song (0 = unknown). */
    val songMs: Long,
    /** "Fokus": a few lines of the song before and after the user's lines (clip-relative times), shown blurred. */
    val before: List<VideoLine> = emptyList(),
    val after: List<VideoLine> = emptyList(),
)

/**
 * Draws one frame of a share video at time t (ms from the clip start) on any canvas: the sheet's preview (hardware
 * canvas, small) and the export (the overlay bitmap of the encoder, [ShareRatio.videoSize]) use this same code, so the
 * preview is what the file shows. Any ratio; one unit = the short side / 1080.
 *
 * Everything that never changes (scrim, glass, header, footer, controls) is drawn once into [staticLayer]; a frame draws
 * the moving background, that layer, then the parts that change (lyrics, progress, times, waveform).
 */
class VideoRenderer(context: Context, private val scene: VideoScene, val width: Int, val height: Int) {
    private val res = context.resources
    private val fonts = ShareCardRenderer(context)
    private val o = scene.options
    private val u = ShareFit.unit(width, height)
    private val accent = scene.palette.firstOrNull() ?: 0xFF3B4A7A.toInt()
    private val synced = VideoClip.synced(scene.lines)
    private val lightSolid = o.background == ShareBackground.SOLID && luminance(o.solid) > 0.5f
    private val ink = if (o.textColor != 0) o.textColor else if (lightSolid) 0xFF141414.toInt() else Color.WHITE
    private val chrome = if (lightSolid) 0xFF141414.toInt() else Color.WHITE
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()

    /** The cover blurred small (64 px wide), saturation raised once. */
    private val backdrop: Bitmap? =
        scene.cover?.let { src ->
            val small = fonts.blurred(src, 64)
            Bitmap.createBitmap(small.width, small.height, Bitmap.Config.ARGB_8888).also {
                Canvas(it).drawBitmap(small, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.45f) }) })
            }
        }
    private val glow = RadialGradient(0f, 0f, 1f, intArrayOf(withAlpha(if (lightSolid) Color.BLACK else Color.WHITE, 0.07f), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
    private val gradient = LinearGradient(-1f, 0f, 1f, 0f, accent, mix(accent, Color.BLACK, 0.78f), Shader.TileMode.CLAMP)

    private val layout: Any =
        when (scene.style) {
            VideoStyle.FOCUS -> FocusLayout()
            VideoStyle.LYRICS -> LyricsLayout()
            VideoStyle.CARD -> CardLayout()
        }
    private var staticLayer: Bitmap? = null

    fun draw(c: Canvas, tMs: Float) {
        drawBackground(c, tMs)
        val layer = staticLayer ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            val lc = Canvas(it)
            when (val l = layout) {
                is FocusLayout -> l.drawStatic(lc)
                is LyricsLayout -> l.drawStatic(lc)
                is CardLayout -> l.drawStatic(lc)
            }
            staticLayer = it
        }
        paint.alpha = 255
        c.drawBitmap(layer, 0f, 0f, paint)
        when (val l = layout) {
            is FocusLayout -> l.drawMoving(c, tMs)
            is LyricsLayout -> l.drawMoving(c, tMs)
            is CardLayout -> l.drawMoving(c, tMs)
        }
    }

    /** Frees the cached layer and the blur masks (the export calls it when done). */
    fun release() {
        staticLayer?.recycle()
        staticLayer = null
        (layout as? FocusLayout)?.release()
    }

    // ---- background ---------------------------------------------------------------------------------------------

    private fun drawBackground(c: Canvas, tMs: Float) {
        val t = tMs / 1000f
        val w = width.toFloat()
        val h = height.toFloat()
        val blurLook = o.background == ShareBackground.BLUR || o.background == ShareBackground.GLASS
        when {
            o.background == ShareBackground.SOLID -> {
                c.drawColor(o.solid)
                drawGlow(c, t, w, h)
            }
            o.background == ShareBackground.GRADIENT -> {
                // the gradient turns slowly around the middle (about 14 degrees either way)
                val angle = 35f + 14f * sin(2 * PI.toFloat() * t / 16f)
                val r = max(w, h) * 0.75f
                matrix.reset()
                matrix.setScale(r, r)
                matrix.postRotate(angle)
                matrix.postTranslate(w / 2, h / 2)
                gradient.setLocalMatrix(matrix)
                paint.color = Color.BLACK
                paint.shader = gradient
                c.drawRect(0f, 0f, w, h, paint)
                paint.shader = null
                drawGlow(c, t, w, h)
            }
            blurLook -> {
                c.drawColor(mix(accent, Color.BLACK, 0.6f))
                val b = backdrop
                if (b != null) {
                    // the blurred cover drifts: slow breathing zoom and a small wander, never showing an edge
                    val s0 = max(w / b.width, h / b.height)
                    val s = s0 * (1.24f + 0.06f * sin(2 * PI.toFloat() * t / 17f))
                    val dx = w * 0.035f * sin(2 * PI.toFloat() * t / 13f)
                    val dy = h * 0.025f * sin(2 * PI.toFloat() * t / 19f + 1f)
                    matrix.reset()
                    matrix.setScale(s, s)
                    matrix.postTranslate((w - b.width * s) / 2 + dx, (h - b.height * s) / 2 + dy)
                    paint.alpha = 255
                    c.drawBitmap(b, matrix, paint)
                }
            }
            else -> c.drawColor(mix(accent, Color.BLACK, 0.6f))
        }
    }

    /** A soft light that wanders over plain and gradient backgrounds. */
    private fun drawGlow(c: Canvas, t: Float, w: Float, h: Float) {
        val r = w * 0.9f
        matrix.reset()
        matrix.setScale(r, r)
        matrix.postTranslate(w * (0.5f + 0.25f * sin(2 * PI.toFloat() * t / 15f)), h * (0.42f + 0.18f * sin(2 * PI.toFloat() * t / 21f + 0.7f)))
        glow.setLocalMatrix(matrix)
        paint.color = Color.BLACK
        paint.shader = glow
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
    }

    // ---- shared pieces --------------------------------------------------------------------------------------------

    private fun textPaint(font: String?, weight: Int, size: Float, color: Int): TextPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            fonts.applyFont(this, font, weight)
            textSize = size
            this.color = color
        }

    private fun staticLayout(text: String, p: TextPaint, w: Int, align: ShareAlign, maxLines: Int = Int.MAX_VALUE, spacing: Float = 1.18f): StaticLayout {
        val a =
            when (align) {
                ShareAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL
                ShareAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
                ShareAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
            }
        return StaticLayout.Builder.obtain(text, 0, text.length, p, max(1, w)).setAlignment(a).setLineSpacing(0f, spacing).setIncludePad(false)
            .setMaxLines(maxLines).setEllipsize(if (maxLines == Int.MAX_VALUE) null else TextUtils.TruncateAt.END).build()
    }

    private fun drawCover(c: Canvas, rect: RectF, radius: Float) {
        val cover = scene.cover
        if (cover != null) {
            val sh = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val s = max(rect.width() / cover.width, rect.height() / cover.height)
            sh.setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate(rect.left + (rect.width() - cover.width * s) / 2, rect.top + (rect.height() - cover.height * s) / 2) })
            paint.color = Color.BLACK
            paint.shader = sh
            c.drawRoundRect(rect, radius, radius, paint)
            paint.shader = null
        } else {
            paint.color = accent
            c.drawRoundRect(rect, radius, radius, paint)
        }
    }

    private fun drawMark(c: Canvas, left: Float, top: Float, size: Float, color: Int) {
        val mark = ResourcesCompat.getDrawable(res, R.drawable.ic_notification, null) ?: return
        mark.setBounds(left.roundToInt(), top.roundToInt(), (left + size).roundToInt(), (top + size).roundToInt())
        mark.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        mark.draw(c)
    }

    private fun ease(x: Float): Float {
        val v = x.coerceIn(0f, 1f)
        return v * v * (3 - 2 * v)
    }

    /** Index of the line being sung at [t] (the last one that started), -1 before the first. */
    private fun currentLine(t: Float): Int {
        if (!synced) return -1
        var cur = -1
        for (i in scene.lines.indices) if (scene.lines[i].startMs <= t) cur = i
        return cur
    }

    /**
     * Draws [lay] lit up to where the singing is at [t]: whole rows before the current word, the current word filled
     * left to right by its progress. Left-to-right scripts only (right-to-left lines light up whole).
     */
    private fun drawFill(c: Canvas, lay: StaticLayout, line: VideoLine, t: Float) {
        var charStart = -1
        var charEnd = -1
        var f = 0f
        for (wd in line.words) {
            if (wd.startMs > t) break
            charStart = wd.charStart
            charEnd = wd.charEnd
            f = if (wd.endMs > wd.startMs) ((t - wd.startMs) / (wd.endMs - wd.startMs)).coerceIn(0f, 1f) else 1f
        }
        if (charStart < 0) return
        val len = lay.text.length
        charStart = charStart.coerceIn(0, len)
        charEnd = charEnd.coerceIn(charStart, len)
        val row = lay.getLineForOffset(charStart)
        if (lay.getParagraphDirection(row) != Layout.DIR_LEFT_TO_RIGHT) {
            lay.draw(c)
            return
        }
        val x0 = lay.getPrimaryHorizontal(charStart)
        val x1 =
            if (charEnd > charStart) {
                lay.getPrimaryHorizontal(charEnd - 1) + lay.paint.measureText(lay.text, charEnd - 1, charEnd)
            } else {
                x0
            }
        val lit = x0 + (x1 - x0) * f
        if (row > 0) {
            c.save()
            c.clipRect(-width.toFloat(), -height.toFloat(), width * 2f, lay.getLineTop(row).toFloat())
            lay.draw(c)
            c.restore()
        }
        c.save()
        c.clipRect(-width.toFloat(), lay.getLineTop(row).toFloat(), lit, lay.getLineBottom(row).toFloat())
        lay.draw(c)
        c.restore()
    }

    // ---- style 0: the app's lyrics view ("Fokus") -------------------------------------------------------------------

    /** The app's lyrics view in time ([FocusPainter]) with the cover, title, artist and mark around it ([FocusGeometry]). */
    private inner class FocusLayout {
        private val g = FocusGeometry.of(width, height, o.background == ShareBackground.GLASS)
        private val painter =
            FocusPainter(
                fonts, scene.before + scene.lines + scene.after, scene.before.size until scene.before.size + scene.lines.size,
                RectF(g.area.left, g.area.top, g.area.right, g.area.bottom), o, ink, g.unit, g.textUnits, g.anchorShare,
            )

        fun drawStatic(c: Canvas) {
            if (o.background == ShareBackground.BLUR || o.background == ShareBackground.GLASS) {
                paint.color = Color.BLACK
                paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), Color.argb(90, 0, 0, 0), Color.argb(150, 0, 0, 0), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
                paint.shader = null
            }
            fonts.drawFocusChrome(c, g, scene.title, scene.artist, scene.cover, accent, o, ink)
        }

        fun drawMoving(c: Canvas, t: Float) = painter.drawAt(c, t)

        fun release() = painter.release()
    }

    // ---- style 1: the lyrics card ---------------------------------------------------------------------------------

    /** The picture share's card layout (same measures as [ShareCardRenderer] at this ratio), with lines in time. */
    private inner class LyricsLayout {
        private val margin = 84 * u
        private val glass = o.background == ShareBackground.GLASS
        private val panel = RectF(margin * 0.6f, margin * 0.6f, width - margin * 0.6f, height - margin * 0.6f)
        private val left = if (glass) panel.left + margin * 0.7f else margin
        private val right = width - left
        private val top = if (glass) panel.top + margin * 0.7f else margin
        private val coverRect = RectF(left, top, left + 132 * u, top + 132 * u)
        private val footerY = if (glass) panel.bottom - margin * 0.7f else height - margin
        private val areaTop = coverRect.bottom + 60 * u
        private val areaBottom = footerY - 140 * u
        private val linePaint = textPaint(o.font, o.weight.weight, 40 * u, ink)
        private val layouts: List<StaticLayout>
        private val tops: FloatArray
        private val slide = 28 * u

        init {
            val hand = o.font == "caveat"
            var size = ShareCardRenderer.startSize(width, height) * (if (hand) 1.18f else 1f)
            val avail = (right - left).roundToInt()
            val maxH = areaBottom - (areaTop + 90 * u)
            var lays: List<StaticLayout> = emptyList()
            var gap = 0f
            var total = 0f
            do {
                if (lays.isNotEmpty()) size -= 4f
                linePaint.textSize = size * u
                lays = scene.lines.map { staticLayout(it.text, linePaint, avail, o.align) }
                gap = size * u * 0.32f
                total = lays.sumOf { it.height } + gap * (lays.size - 1).coerceAtLeast(0)
            } while (total > maxH && size > 36f && lays.isNotEmpty())
            layouts = lays
            var y = areaTop + 90 * u + (maxH - total) / 2f
            tops = FloatArray(lays.size)
            for (i in lays.indices) {
                tops[i] = y
                y += lays[i].height + gap
            }
        }

        fun drawStatic(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (o.background == ShareBackground.BLUR || o.background == ShareBackground.GLASS) {
                paint.color = Color.BLACK
                paint.shader = LinearGradient(0f, 0f, 0f, h, Color.argb(90, 0, 0, 0), Color.argb(150, 0, 0, 0), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, paint)
                paint.shader = null
            }
            if (glass) {
                val r = 56 * u
                paint.color = Color.argb(46, 255, 255, 255)
                c.drawRoundRect(panel, r, r, paint)
                paint.color = Color.BLACK
                paint.shader = LinearGradient(0f, panel.top, 0f, panel.top + panel.height() * 0.35f, Color.argb(40, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                c.drawRoundRect(panel, r, r, paint)
                paint.shader = null
                val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 2.2f * u
                    shader = LinearGradient(panel.left, panel.top, panel.right, panel.bottom, Color.argb(150, 255, 255, 255), Color.argb(30, 255, 255, 255), Shader.TileMode.CLAMP)
                }
                c.drawRoundRect(panel, r, r, rim)
            }
            drawCover(c, coverRect, 26 * u)
            val textLeft = coverRect.right + 32 * u
            val tw = right - textLeft
            val tp = textPaint(o.font, max(700, o.weight.weight), 46 * u, ink)
            c.drawText(TextUtils.ellipsize(scene.title, tp, tw, TextUtils.TruncateAt.END).toString(), textLeft, coverRect.centerY() - 8 * u, tp)
            val ap = textPaint(o.font, 400, 36 * u, withAlpha(ink, 0.7f))
            c.drawText(TextUtils.ellipsize(scene.artist, ap, tw, TextUtils.TruncateAt.END).toString(), textLeft, coverRect.centerY() + 42 * u, ap)
            paint.color = withAlpha(ink, 0.22f)
            c.drawRect(left, footerY - 96 * u, right, footerY - 96 * u + max(1f, 2 * u), paint)
            val markSize = 54 * u
            drawMark(c, left, footerY - markSize, markSize, ink)
            val np = textPaint("inter", 700, 38 * u, ink)
            c.drawText("Auvalys", left + markSize + 18 * u, footerY - 14 * u, np)
            val qp = textPaint("playfair_display", 900, 260 * u, withAlpha(ink, 0.18f))
            c.drawText("“", left - 12 * u, areaTop + 170 * u, qp)
        }

        fun drawMoving(c: Canvas, t: Float) {
            val cur = currentLine(t)
            val curStart = if (cur >= 0) scene.lines[cur].startMs.toFloat() else 0f
            for (i in layouts.indices) {
                val line = scene.lines[i]
                val lay = layouts[i]
                // appearing: plain lyrics all together at the start, timed lines 0.3 s before they are sung
                val appear = if (synced) ease((t - (line.startMs - 300f)) / 350f) else ease(t / 400f)
                if (appear <= 0f) continue
                val bright =
                    when {
                        !synced -> 1f
                        i == cur -> DIM + (1 - DIM) * ease((t - line.startMs) / 200f)
                        i == cur - 1 -> 1f - (1 - DIM) * ease((t - curStart) / 200f)
                        else -> DIM
                    }
                c.save()
                c.translate(left, tops[i] + (1 - appear) * slide)
                if (i == cur && line.words.isNotEmpty()) {
                    linePaint.color = withAlpha(ink, DIM * appear)
                    lay.draw(c)
                    linePaint.color = withAlpha(ink, appear)
                    drawFill(c, lay, line, t)
                } else {
                    linePaint.color = withAlpha(ink, bright * appear)
                    lay.draw(c)
                }
                c.restore()
            }
        }
    }

    // ---- style 2: the player card --------------------------------------------------------------------------------

    /**
     * A frosted "now playing" card (measures taken from a 19.5:9 phone screenshot and set on a 9:16 frame): card 80 % of
     * the width with 72-unit corners, a square cover, title and artist with a small moving waveform, a thin progress
     * bar with elapsed and remaining time, previous / pause / next, a volume bar between two speakers, a pill with the
     * Auvalys mark, and a slim rail of three icons outside the card. With lyric lines, the line being sung sits small
     * under the artist.
     */
    private inner class CardLayout {
        /** The card is designed for 9:16; other ratios scale it down until it (and the rail beside it) fits. */
        private val u =
            this@VideoRenderer.u * run {
                val unitsW = width / this@VideoRenderer.u
                val unitsH = height / this@VideoRenderer.u
                minOf(1f, (unitsH - 120f) / cardUnits(scene.lines.isNotEmpty()), (unitsW - 200f) / 865f)
            }
        private val cardW = 865 * u
        private val pad = 64 * u
        private val coverSide = cardW - 2 * pad
        private val hasLyrics = scene.lines.isNotEmpty()
        private val lyricRows = 2
        private val lyricSize = 38 * u
        private val lyricBox = lyricRows * lyricSize * 1.22f

        // vertical layout from the card's top
        private val coverTop = pad
        private val titleBase = coverTop + coverSide + 100 * u
        private val artistBase = titleBase + 50 * u
        private val lyricsTop = artistBase + 36 * u
        private val barY = if (hasLyrics) lyricsTop + lyricBox + 50 * u else artistBase + 70 * u
        private val timesBase = barY + 58 * u
        private val controlsY = timesBase + 100 * u
        private val volumeY = controlsY + 160 * u
        private val pillY = volumeY + 102 * u
        private val cardH = pillY + 108 * u

        private val card = RectF((width - cardW) / 2, (height - cardH) / 2, (width + cardW) / 2, (height + cardH) / 2)
        private val cardR = 72 * u
        private val inL = card.left + pad
        private val inR = card.right - pad
        private val cover = RectF(inL, card.top + coverTop, inR, card.top + coverTop + coverSide)

        private val timePaint = textPaint(o.font, 600, 28 * u, withAlpha(chrome, 0.55f))
        private val lyricPaint = textPaint(o.font, o.weight.weight.coerceAtMost(700), lyricSize, ink)
        private val lyricLayouts: List<StaticLayout> =
            if (!hasLyrics) {
                emptyList()
            } else if (synced) {
                scene.lines.map { staticLayout(it.text, lyricPaint, (inR - inL).roundToInt(), o.align, lyricRows, 1.12f) }
            } else {
                listOf(staticLayout(scene.lines.joinToString(" / ") { it.text }, lyricPaint, (inR - inL).roundToInt(), o.align, 3, 1.12f))
            }
        private val bars = floatArrayOf(0.22f, 0.5f, 0.85f, 1f, 0.7f, 0.42f, 0.2f)
        private val barRect = RectF()

        fun drawStatic(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            // the room is darker than the lyrics card (the card is the light thing on screen)
            if (o.background == ShareBackground.BLUR || o.background == ShareBackground.GLASS) {
                paint.color = Color.BLACK
                paint.shader = LinearGradient(0f, 0f, 0f, h, Color.argb(150, 0, 0, 0), Color.argb(195, 0, 0, 0), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, paint)
                paint.shader = null
            }
            val cardPath = Path().apply { addRoundRect(card, cardR, cardR, Path.Direction.CW) }
            // a soft shadow outside the card only (the glass stays clear)
            c.save()
            c.clipOutPath(cardPath)
            val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(if (lightSolid) 50 else 110, 0, 0, 0)
                maskFilter = BlurMaskFilter(56 * u, BlurMaskFilter.Blur.NORMAL)
            }
            c.drawRoundRect(RectF(card.left, card.top + 22 * u, card.right, card.bottom + 22 * u), cardR, cardR, shadow)
            c.restore()
            // frosted glass: a light fill (faintly the cover's colour), brighter at the top, and a rim lit from the top left
            val glassInk = if (lightSolid) Color.BLACK else Color.WHITE
            val frost = if (lightSolid) Color.BLACK else mix(Color.WHITE, accent, 0.18f)
            paint.color = Color.BLACK
            paint.shader = LinearGradient(0f, card.top, 0f, card.bottom, withAlpha(frost, if (lightSolid) 0.07f else 0.36f), withAlpha(frost, if (lightSolid) 0.04f else 0.27f), Shader.TileMode.CLAMP)
            c.drawPath(cardPath, paint)
            paint.shader = null
            val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.4f * u
                shader = LinearGradient(card.left, card.top, card.right, card.bottom, withAlpha(glassInk, 0.5f), withAlpha(glassInk, 0.08f), Shader.TileMode.CLAMP)
            }
            c.drawPath(cardPath, rim)

            drawCover(c, cover, 26 * u)

            val waveRoom = 92 * u
            val tp = textPaint(o.font, 700, 42 * u, ink)
            c.drawText(TextUtils.ellipsize(scene.title, tp, inR - inL - waveRoom, TextUtils.TruncateAt.END).toString(), inL, card.top + titleBase, tp)
            val ap = textPaint(o.font, 500, 42 * u, withAlpha(ink, 0.55f))
            c.drawText(TextUtils.ellipsize(scene.artist, ap, inR - inL - waveRoom, TextUtils.TruncateAt.END).toString(), inL, card.top + artistBase, ap)

            // previous, pause (it is playing), next
            val cy = card.top + controlsY
            val cx = card.centerX()
            val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = chrome
                style = Paint.Style.FILL_AND_STROKE
                strokeJoin = Paint.Join.ROUND
                strokeWidth = 7 * u
            }
            val barW = 22 * u
            val barH = 82 * u
            val gap = 20 * u
            c.drawRoundRect(RectF(cx - gap / 2 - barW, cy - barH / 2, cx - gap / 2, cy + barH / 2), 7 * u, 7 * u, glyph)
            c.drawRoundRect(RectF(cx + gap / 2, cy - barH / 2, cx + gap / 2 + barW, cy + barH / 2), 7 * u, 7 * u, glyph)
            glyph.color = withAlpha(chrome, 0.6f)
            c.drawPath(skip(cx - 176 * u, cy, forward = false), glyph)
            glyph.color = chrome
            c.drawPath(skip(cx + 176 * u, cy, forward = true), glyph)

            // volume: small speaker, bar, large speaker
            val vy = card.top + volumeY
            val vol = RectF(inL + 70 * u, vy - 7 * u, inR - 70 * u, vy + 7 * u)
            paint.color = withAlpha(chrome, 0.32f)
            c.drawRoundRect(vol, 7 * u, 7 * u, paint)
            paint.color = withAlpha(chrome, 0.78f)
            c.drawRoundRect(RectF(vol.left, vol.top, vol.left + vol.width() * 0.62f, vol.bottom), 7 * u, 7 * u, paint)
            drawSpeaker(c, inL + 14 * u, vy, 0, withAlpha(chrome, 0.55f))
            drawSpeaker(c, inR - 52 * u, vy, 3, withAlpha(chrome, 0.55f))

            // the pill: the Auvalys mark and name
            val py = card.top + pillY
            val np = textPaint("inter", 600, 34 * u, chrome)
            val markSize = 40 * u
            val textW = np.measureText("Auvalys")
            val pillW = markSize + 14 * u + textW + 64 * u
            val pill = RectF(cx - pillW / 2, py - 42 * u, cx + pillW / 2, py + 42 * u)
            paint.color = withAlpha(chrome, 0.13f)
            c.drawRoundRect(pill, 42 * u, 42 * u, paint)
            drawMark(c, pill.left + 32 * u, py - markSize / 2, markSize, chrome)
            c.drawText("Auvalys", pill.left + 32 * u + markSize + 14 * u, py + 12 * u, np)

            // the rail outside the card: heart, music note, output
            val rx = card.right + 54 * u
            val ry = card.centerY() - 60 * u
            drawHeart(c, rx, ry - 150 * u, 40 * u, withAlpha(chrome, 0.55f))
            drawNote(c, rx, ry, 44 * u, chrome)
            drawOutput(c, rx, ry + 150 * u, 44 * u, withAlpha(chrome, 0.55f))
        }

        fun drawMoving(c: Canvas, t: Float) {
            // progress and times at the clip's real place in the song
            val pos = scene.clipStartMs + t.toLong().coerceIn(0, scene.lengthMs)
            val song = if (scene.songMs > 0) scene.songMs else scene.clipStartMs + scene.lengthMs
            val frac = (pos.toFloat() / song).coerceIn(0f, 1f)
            val by = card.top + barY
            barRect.set(inL, by - 8 * u, inR, by + 8 * u)
            paint.color = withAlpha(chrome, 0.28f)
            c.drawRoundRect(barRect, 8 * u, 8 * u, paint)
            barRect.right = inL + max(16 * u, (inR - inL) * frac)
            paint.color = withAlpha(chrome, 0.85f)
            c.drawRoundRect(barRect, 8 * u, 8 * u, paint)
            val tb = card.top + timesBase
            c.drawText(clock(pos), inL, tb, timePaint)
            val rest = "−" + clock((song - pos).coerceAtLeast(0))
            c.drawText(rest, inR - timePaint.measureText(rest), tb, timePaint)

            // the small waveform next to the title
            val wx = inR - 14 * u
            val wy = card.top + titleBase + 8 * u
            val bw = 5 * u
            val bg = 4.5f * u
            paint.color = chrome
            for (k in bars.indices) {
                val phase = k * 1.7f
                val level = 0.45f + 0.55f * abs(sin(t / 1000f * (5.2f + k * 0.9f) + phase))
                val bh = max(bw, 26 * u * bars[k] * level)
                val x = wx - (bars.size - k) * (bw + bg)
                barRect.set(x, wy - bh / 2, x + bw, wy + bh / 2)
                c.drawRoundRect(barRect, bw / 2, bw / 2, paint)
            }

            if (lyricLayouts.isNotEmpty()) drawLyric(c, t)
        }

        /** The line being sung (or the first one before it starts), crossfading 0.25 s when the next line starts. */
        private fun drawLyric(c: Canvas, t: Float) {
            val top = card.top + lyricsTop
            if (!synced) {
                lyricPaint.color = withAlpha(ink, ease(t / 400f))
                c.save()
                c.translate(inL, top)
                lyricLayouts[0].draw(c)
                c.restore()
                return
            }
            val cur = currentLine(t)
            val shown = if (cur < 0) 0 else cur
            val since = if (cur < 0) 0f else t - scene.lines[cur].startMs
            val fade = if (cur <= 0) 1f else ease(since / 250f)
            // the line that was sung leaves lit, fading out
            if (cur > 0 && fade < 1f) drawOneLyric(c, cur - 1, top, 1f - fade, t, current = true)
            drawOneLyric(c, shown, top + (1 - fade) * 18 * u, fade, t, current = cur >= 0)
        }

        private fun drawOneLyric(c: Canvas, i: Int, top: Float, alpha: Float, t: Float, current: Boolean) {
            val line = scene.lines[i]
            val lay = lyricLayouts[i]
            c.save()
            c.translate(inL, top)
            if (current && line.words.isNotEmpty()) {
                lyricPaint.color = withAlpha(ink, DIM * alpha)
                lay.draw(c)
                lyricPaint.color = withAlpha(ink, alpha)
                drawFill(c, lay, line, t)
            } else {
                lyricPaint.color = withAlpha(ink, (if (current) 1f else DIM) * alpha)
                lay.draw(c)
            }
            c.restore()
        }

        /** Two rounded triangles pointing the same way. */
        private fun skip(cx: Float, cy: Float, forward: Boolean): Path {
            val tw = 44 * u
            val th = 50 * u
            val d = if (forward) 1 else -1
            val p = Path()
            for (k in 0..1) {
                val base = cx + d * (k * tw - tw)
                p.moveTo(base, cy - th / 2)
                p.lineTo(base + d * tw, cy)
                p.lineTo(base, cy + th / 2)
                p.close()
            }
            return p
        }

        private fun drawSpeaker(c: Canvas, x: Float, cy: Float, waves: Int, color: Int) {
            val p = Path().apply {
                moveTo(x, cy - 8 * u)
                lineTo(x + 10 * u, cy - 8 * u)
                lineTo(x + 24 * u, cy - 19 * u)
                lineTo(x + 24 * u, cy + 19 * u)
                lineTo(x + 10 * u, cy + 8 * u)
                lineTo(x, cy + 8 * u)
                close()
            }
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.FILL_AND_STROKE
                strokeJoin = Paint.Join.ROUND
                strokeWidth = 3 * u
            }
            c.drawPath(p, fill)
            val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = 4 * u
            }
            for (k in 1..waves) {
                val r = (6 + k * 8) * u
                c.drawArc(RectF(x + 26 * u - r, cy - r, x + 26 * u + r, cy + r), -48f, 96f, false, arc)
            }
        }

        private fun drawHeart(c: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
            val p = Path().apply {
                moveTo(cx, cy + s * 0.42f)
                cubicTo(cx - s * 0.62f, cy, cx - s * 0.58f, cy - s * 0.5f, cx - s * 0.26f, cy - s * 0.46f)
                cubicTo(cx - s * 0.1f, cy - s * 0.44f, cx, cy - s * 0.3f, cx, cy - s * 0.22f)
                cubicTo(cx, cy - s * 0.3f, cx + s * 0.1f, cy - s * 0.44f, cx + s * 0.26f, cy - s * 0.46f)
                cubicTo(cx + s * 0.58f, cy - s * 0.5f, cx + s * 0.62f, cy, cx, cy + s * 0.42f)
                close()
            }
            paint.color = color
            c.drawPath(p, paint)
        }

        /** Two beamed eighth notes. */
        private fun drawNote(c: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
            paint.color = color
            val head = s * 0.2f
            val lx = cx - s * 0.26f
            val rx = cx + s * 0.3f
            val ly = cy + s * 0.34f
            val ry = cy + s * 0.24f
            c.save()
            c.rotate(-20f, lx, ly)
            c.drawOval(RectF(lx - head * 1.25f, ly - head, lx + head * 1.25f, ly + head), paint)
            c.restore()
            c.save()
            c.rotate(-20f, rx, ry)
            c.drawOval(RectF(rx - head * 1.25f, ry - head, rx + head * 1.25f, ry + head), paint)
            c.restore()
            val stem = s * 0.09f
            val sl = lx + head * 1.05f
            val sr = rx + head * 1.05f
            c.drawRect(sl - stem, cy - s * 0.38f, sl, ly, paint)
            c.drawRect(sr - stem, cy - s * 0.48f, sr, ry, paint)
            val beam = Path().apply {
                moveTo(sl - stem, cy - s * 0.38f)
                lineTo(sr, cy - s * 0.5f)
                lineTo(sr, cy - s * 0.32f)
                lineTo(sl - stem, cy - s * 0.2f)
                close()
            }
            c.drawPath(beam, paint)
        }

        /** An output / broadcast mark: a dot with two arcs on each side and a short stand. */
        private fun drawOutput(c: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
            paint.color = color
            c.drawCircle(cx, cy - s * 0.08f, s * 0.09f, paint)
            val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = s * 0.085f
            }
            for (k in 1..2) {
                val r = s * (0.2f + k * 0.15f)
                val o = RectF(cx - r, cy - s * 0.08f - r, cx + r, cy - s * 0.08f + r)
                c.drawArc(o, 140f, 80f, false, arc)
                c.drawArc(o, -40f, 80f, false, arc)
            }
            c.drawLine(cx, cy + s * 0.08f, cx, cy + s * 0.46f, arc)
        }
    }

    companion object {
        /** Brightness of lines that are not being sung. */
        const val DIM = 0.38f

        /** "m:ss". */
        fun clock(ms: Long): String {
            val s = (ms / 1000).coerceAtLeast(0)
            return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
        }

        /** The 9:16 video size for this phone: 1080x1920, or 720x1280 on a weak phone. */
        fun sizeFor(weak: Boolean): Pair<Int, Int> = if (weak) 720 to 1280 else 1080 to 1920

        /** The video size of [ratio] for this phone (short side 1080, or 720 on a weak phone). */
        fun sizeFor(weak: Boolean, ratio: ShareRatio): Pair<Int, Int> = ratio.videoSize(weak)

        /** Height of the player card in its own units (9:16 design): with lyric rows or without. */
        fun cardUnits(lyrics: Boolean): Float {
            val pad = 64f
            val cover = 865f - 2 * pad
            val artist = pad + cover + 100f + 50f
            val bar = if (lyrics) artist + 36f + 2 * 38f * 1.22f + 50f else artist + 70f
            return bar + 58f + 100f + 160f + 102f + 108f
        }
    }
}
