package com.auvalys.music.feature.poster.render

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.auvalys.music.feature.poster.STICKER_BASE
import com.auvalys.music.feature.poster.StickerItem
import com.auvalys.music.feature.poster.StickerKind
import com.auvalys.music.feature.poster.TEXT_BASE
import com.auvalys.music.feature.poster.TextItem
import com.auvalys.music.feature.poster.TextStyle
import com.auvalys.music.feature.share.Gfx
import androidx.core.graphics.ColorUtils
import kotlin.math.max

/** Stickers and texts on the poster (FEATURES.md 22.8 and 22.9). */
object Decorations {
    // ---- stickers ---------------------------------------------------------------------------------------------

    /** The size of a sticker's box on the poster. */
    fun stickerSize(s: StickerItem, user: Bitmap?): Pair<Float, Float> {
        val base = STICKER_BASE * s.size
        if (s.kind != StickerKind.USER || user == null) return base to base
        val k = base / max(user.width, user.height)
        return user.width * k to user.height * k
    }

    /** The swallow: a dark bird in flight facing right, drawn on a 240 x 240 box centred on 0, 0. */
    private val bird: Path by lazy {
        Path().apply {
            moveTo(92f, -6f)
            quadTo(70f, -18f, 56f, -16f)
            cubicTo(40f, -14f, 24f, -12f, 14f, -14f)
            cubicTo(0f, -40f, -30f, -74f, -78f, -98f)
            cubicTo(-48f, -62f, -26f, -34f, -10f, -12f)
            cubicTo(-30f, -8f, -52f, -10f, -70f, -22f)
            lineTo(-112f, -34f)
            cubicTo(-88f, -8f, -72f, 0f, -58f, 4f)
            lineTo(-108f, 30f)
            cubicTo(-80f, 24f, -56f, 18f, -36f, 14f)
            lineTo(-10f, 10f)
            cubicTo(-26f, 34f, -52f, 66f, -86f, 86f)
            cubicTo(-36f, 70f, -6f, 44f, 14f, 16f)
            cubicTo(30f, 14f, 50f, 12f, 60f, 8f)
            quadTo(74f, 4f, 92f, -6f)
            close()
        }
    }

    /** The "Kilau" lens star: four long points and four short ones, on a 240 x 240 box centred on 0, 0. */
    private fun star(long: Float, short: Float, waist: Float): Path =
        Path().apply {
            val pts = 8
            for (i in 0 until pts * 2) {
                val angle = Math.toRadians((i * 360.0 / (pts * 2)) - 90.0)
                val r =
                    when {
                        i % 2 == 1 -> waist
                        (i / 2) % 2 == 0 -> long
                        else -> short
                    }
                val x = (Math.cos(angle) * r).toFloat()
                val y = (Math.sin(angle) * r).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }

    /**
     * Draws a sticker. [brightness] returns how bright the poster is around a point (0..1), used for the sparkle's dark
     * under-glow; [shadowAngleDeg] sets where user stickers' shadows fall.
     */
    fun drawSticker(c: Canvas, s: StickerItem, user: Bitmap?, userAlpha: Bitmap?, brightness: (Float, Float) -> Float, shadowAngleDeg: Float) {
        val (w, h) = stickerSize(s, user)
        c.save()
        c.translate(s.x, s.y)
        c.rotate(s.turn)
        if (s.mirror) c.scale(-1f, 1f)
        when (s.kind) {
            StickerKind.BIRD -> {
                val k = w / 240f
                c.scale(k, k)
                c.drawPath(bird, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF15191F.toInt() })
            }
            StickerKind.SPARKLE -> {
                val k = w / 240f
                val under = (0.6f * brightness(s.x, s.y)).coerceIn(0f, 0.6f)
                if (under > 0.02f) {
                    c.drawCircle(0f, 0f, w * 0.42f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        shader = RadialGradient(0f, 0f, w * 0.42f, Gfx.withAlpha(0xFF05070B.toInt(), under), Gfx.withAlpha(0xFF05070B.toInt(), 0f), Shader.TileMode.CLAMP)
                    })
                }
                c.scale(k, k)
                val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(0f, 0f, 70f, Gfx.withAlpha(0xFFFFF4E0.toInt(), 0.55f), Gfx.withAlpha(0xFFFFE2BC.toInt(), 0f), Shader.TileMode.CLAMP) }
                c.drawCircle(0f, 0f, 70f, glow)
                val body = star(112f, 58f, 13f)
                c.drawPath(body, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(0f, 0f, 112f, intArrayOf(Color.WHITE, 0xFFFFF6E8.toInt(), 0xFFFFE0B0.toInt()), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
                })
                c.drawCircle(0f, 0f, 16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            }
            StickerKind.USER -> {
                if (user == null) {
                    c.restore()
                    return
                }
                val k = w / user.width
                val m = Matrix().apply { setScale(k, k); postTranslate(-w / 2f, -h / 2f) }
                if (userAlpha != null) {
                    // drop shadow: 32 % black, blur 2.2 % of the long side, offset 6 % of the size
                    val a = Math.toRadians((shadowAngleDeg - s.turn).toDouble())
                    val off = 0.06f * max(w, h)
                    val sm = Matrix(m).apply { postTranslate((Math.cos(a) * off).toFloat() * (if (s.mirror) -1f else 1f), (Math.sin(a) * off).toFloat()) }
                    val blur = max(0.5f, 0.022f * max(w, h)) / k
                    c.drawBitmap(userAlpha, sm, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        color = Gfx.withAlpha(Color.BLACK, 0.32f)
                        maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
                    })
                }
                c.drawBitmap(user, m, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            }
        }
        c.restore()
    }

    // ---- texts -----------------------------------------------------------------------------------------------

    class TextLook(val paint: Paint, val stroke: Paint?, val plate: Int?, val lines: List<String>, val lineHeight: Float, val width: Float, val height: Float)

    fun textColor(t: TextItem, coverColors: List<Int>): Int =
        when (t.color) {
            -1 -> 0xFFFFFFFF.toInt()
            -2 -> 0xFF101216.toInt()
            -3 -> 0xFFFFC857.toInt()
            else -> coverColors.getOrNull(t.color) ?: Color.WHITE
        }

    fun look(t: TextItem, coverColors: List<Int>): TextLook {
        val color = textColor(t, coverColors)
        val size = TEXT_BASE * t.size * 0.78f
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        var lines = t.text.split('\n').take(3)
        var stroke: Paint? = null
        var plate: Int? = null
        when (t.style) {
            TextStyle.CLEAN -> {
                p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                p.textSize = size
                p.color = color
                p.setShadowLayer(size * 0.14f, 0f, size * 0.04f, Gfx.withAlpha(Color.BLACK, 0.45f))
            }
            TextStyle.BOLD -> {
                p.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
                p.textSize = size
                p.color = color
                p.letterSpacing = 0.12f
                lines = lines.map { it.uppercase() }
                p.setShadowLayer(size * 0.1f, 0f, size * 0.03f, Gfx.withAlpha(Color.BLACK, 0.35f))
            }
            TextStyle.SERIF -> {
                p.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
                p.textSize = size * 1.08f
                p.color = color
                p.setShadowLayer(size * 0.12f, 0f, size * 0.04f, Gfx.withAlpha(Color.BLACK, 0.4f))
            }
            TextStyle.HIGHLIGHT -> {
                p.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
                p.textSize = size * 0.82f
                p.letterSpacing = 0.06f
                lines = lines.map { it.uppercase() }
                plate = color
                p.color = if (ColorUtils.calculateLuminance(color) > 0.45) 0xFF101216.toInt() else Color.WHITE
            }
            TextStyle.OUTLINE -> {
                p.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
                p.textSize = size
                p.color = Color.TRANSPARENT
                stroke = Paint(p).apply { style = Paint.Style.STROKE; strokeWidth = 5f; this.color = color; strokeJoin = Paint.Join.ROUND }
            }
        }
        val fm = p.fontMetrics
        val lh = (fm.descent - fm.ascent) * 1.02f
        val width = lines.maxOf { p.measureText(it) }
        val pad = if (plate != null) p.textSize * 0.32f else 0f
        return TextLook(p, stroke, plate, lines, lh, width + pad * 2, lh * lines.size + pad * 1.2f)
    }

    fun drawText(c: Canvas, t: TextItem, coverColors: List<Int>) {
        val l = look(t, coverColors)
        c.save()
        c.translate(t.x, t.y)
        c.rotate(t.turn)
        val top = -l.height / 2f
        if (l.plate != null) {
            val r = l.paint.textSize * 0.28f
            val plateRect = RectF(-l.width / 2f, top, l.width / 2f, top + l.height)
            c.drawRoundRect(plateRect, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = l.plate; setShadowLayer(r, 0f, r * 0.3f, Gfx.withAlpha(Color.BLACK, 0.3f)) })
        }
        val fm = l.paint.fontMetrics
        val textTop = top + (l.height - l.lineHeight * l.lines.size) / 2f
        l.lines.forEachIndexed { i, line ->
            val w = l.paint.measureText(line)
            val baseline = textTop + i * l.lineHeight - fm.ascent
            if (l.stroke != null) c.drawText(line, -w / 2f, baseline, l.stroke)
            if (l.paint.color != Color.TRANSPARENT) c.drawText(line, -w / 2f, baseline, l.paint)
        }
        c.restore()
    }
}
