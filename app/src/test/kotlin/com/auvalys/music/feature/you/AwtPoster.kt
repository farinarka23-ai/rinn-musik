package com.auvalys.music.feature.you

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.font.FontRenderContext
import java.awt.font.TextAttribute
import java.awt.font.TextLayout
import java.awt.geom.AffineTransform
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A desktop (java.awt) drawing of [PosterModel], for tests: the same layout the phone draws, measured and drawn with
 * the app's own font files (Plus Jakarta Sans at its default instance with bold made by the font engine, Bricolage
 * Grotesque as it is), so the layout can be checked with real text widths and looked at as a PNG. Not part of the app.
 */
internal object AwtPoster {
    init {
        System.setProperty("java.awt.headless", "true")
    }

    private fun load(name: String): Font? = runCatching { Font.createFont(Font.TRUETYPE_FONT, File("src/main/res/font/$name.ttf")) }.getOrNull()

    private val sans: Font = load("plus_jakarta_sans") ?: Font(Font.SANS_SERIF, Font.PLAIN, 12)
    private val display: Font = load("recap_bricolage") ?: Font(Font.SANS_SERIF, Font.BOLD, 12)
    private val frc = FontRenderContext(AffineTransform(), true, true)

    fun font(face: PosterFace, size: Float, tracking: Float): Font {
        val base = if (face.file != null) display else sans
        val style = if (face.file == null && face.weight >= 700) Font.BOLD else Font.PLAIN
        val f = base.deriveFont(style, size)
        return if (tracking == 0f) f else f.deriveFont(mapOf(TextAttribute.TRACKING to tracking))
    }

    val measure = TextMeasure { text, face, size, tracking -> if (text.isEmpty()) 0f else TextLayout(text, font(face, size, tracking), frc).advance }

    /** A stand-in cover: a dark ground, a disc and a band in [color], so the picture's place and crop can be seen. */
    fun fakeCover(color: Int, side: Int = 600, label: String? = "COVER"): BufferedImage {
        val img = BufferedImage(side, side, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(RecapColors.mix(color, 0xFF000000.toInt(), 0.55f))
        g.fillRect(0, 0, side, side)
        g.color = Color(color)
        g.fillOval(side / 6, side / 5, side * 2 / 3, side * 2 / 3)
        g.color = Color(RecapColors.mix(color, 0xFFFFFFFF.toInt(), 0.6f))
        g.fillRect(0, side * 3 / 5, side, side / 9)
        if (label != null) {
            g.color = Color(0xF2F2F2)
            g.font = sans.deriveFont(Font.BOLD, side / 9f)
            g.drawString(label, side / 10, side / 6)
        }
        g.dispose()
        return img
    }

    /** A stand-in artist photo: a head and shoulders on a [color] ground. */
    fun fakePhoto(color: Int, side: Int = 200): BufferedImage {
        val img = BufferedImage(side, side, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(color)
        g.fillRect(0, 0, side, side)
        g.color = Color(RecapColors.mix(color, 0xFF1A1410.toInt(), 0.7f))
        g.fillOval(side * 3 / 10, side / 6, side * 2 / 5, side * 2 / 5)
        g.fillOval(side / 8, side * 3 / 5, side * 3 / 4, side * 3 / 4)
        g.dispose()
        return img
    }

    fun render(model: PosterModel, images: (Int) -> BufferedImage?, scale: Float = 1f): BufferedImage {
        val img = BufferedImage((model.width * scale).toInt(), (model.height * scale).toInt(), BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.scale(scale.toDouble(), scale.toDouble())
        for (op in model.ops) {
            when (op) {
                is PosterOp.Box -> {
                    g.color = Color(op.color, true)
                    g.fill(Rectangle2D.Float(op.l, op.t, op.r - op.l, op.b - op.t))
                }
                is PosterOp.Round -> {
                    g.color = Color(op.color, true)
                    g.fill(RoundRectangle2D.Float(op.l, op.t, op.r - op.l, op.b - op.t, op.radius * 2, op.radius * 2))
                }
                is PosterOp.Disc -> {
                    g.color = Color(op.color, true)
                    g.fill(Ellipse2D.Float(op.cx - op.r, op.cy - op.r, op.r * 2, op.r * 2))
                }
                is PosterOp.Ring -> {
                    g.color = Color(op.color, true)
                    g.stroke = BasicStroke(op.width)
                    g.draw(Ellipse2D.Float(op.cx - op.r, op.cy - op.r, op.r * 2, op.r * 2))
                }
                is PosterOp.Picture -> {
                    val shape = RoundRectangle2D.Float(op.l, op.t, op.r - op.l, op.b - op.t, op.radius * 2, op.radius * 2)
                    val old = g.clip
                    g.clip(shape)
                    val pic = images(op.slot)
                    if (pic != null) {
                        val w = op.r - op.l
                        val h = op.b - op.t
                        val k = max(w / pic.width, h / pic.height)
                        val dw = pic.width * k
                        val dh = pic.height * k
                        g.drawImage(pic, (op.l + (w - dw) / 2).toInt(), (op.t + (h - dh) / 2).toInt(), dw.roundToInt(), dh.roundToInt(), null)
                    } else if (op.empty != 0) {
                        g.color = Color(op.empty)
                        g.fill(shape)
                        val h = op.b - op.t
                        if (op.emptyMark != 0) mark(g, (op.l + op.r) / 2f, (op.t + op.b) / 2f, h * (if (h < 120f) 0.42f else 0.28f), op.emptyMark)
                    }
                    g.clip = old
                }
                is PosterOp.Line -> {
                    if (op.text.isEmpty()) continue
                    val layout = TextLayout(op.text, font(op.face, op.size, op.tracking), frc)
                    g.color = Color(op.color, true)
                    layout.draw(g, op.left(layout.advance), op.baseline)
                }
                is PosterOp.Mark -> mark(g, op.cx, op.cy, op.height, op.color)
                // the emblem (Compose paths) is drawn on the phone; here a disc of its colour holds its place
                is PosterOp.Emblem -> {
                    g.color = Color(op.ink, true)
                    g.fill(Ellipse2D.Float(op.l + op.side * 0.3f, op.t + op.side * 0.3f, op.side * 0.4f, op.side * 0.4f))
                }
            }
        }
        g.dispose()
        return img
    }

    /** The Auvalys mark from its grid (AuvalysMark): the open arc band and the three bars, its box [height] tall. */
    fun mark(g: java.awt.Graphics2D, cx: Float, cy: Float, height: Float, color: Int) {
        val k = height / 373f
        fun x(gx: Float) = cx + (gx - 256f) * k
        fun y(gy: Float) = cy + (gy - 233.5f) * k
        val arc = Path2D.Float()
        val start = 151.0
        val sweep = 238.0
        val n = 48
        for (i in 0..n) {
            val a = Math.toRadians(start + sweep * i / n)
            val px = x(256f + 201f * cos(a).toFloat())
            val py = y(248f + 201f * sin(a).toFloat())
            if (i == 0) arc.moveTo(px, py) else arc.lineTo(px, py)
        }
        for (i in n downTo 0) {
            val a = Math.toRadians(start + sweep * i / n)
            arc.lineTo(x(256f + 155f * cos(a).toFloat()), y(248f + 155f * sin(a).toFloat()))
        }
        arc.closePath()
        g.color = Color(color, true)
        g.fill(arc)
        val lefts = floatArrayOf(154f, 233f, 312f)
        val heights = floatArrayOf(158f, 240f, 184f)
        for (i in 0..2) {
            g.fill(RoundRectangle2D.Float(x(lefts[i]), y(420f - heights[i]), 46f * k, heights[i] * k, 14f * k, 14f * k))
        }
    }
}
