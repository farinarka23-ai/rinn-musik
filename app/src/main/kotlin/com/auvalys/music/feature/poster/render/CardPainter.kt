package com.auvalys.music.feature.poster.render

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.text.TextUtils
import android.text.TextPaint
import com.auvalys.music.feature.poster.CARD_H
import com.auvalys.music.feature.poster.CARD_W
import com.auvalys.music.feature.poster.CardState
import com.auvalys.music.feature.poster.GlassStyle
import com.auvalys.music.feature.poster.PosterSong
import com.auvalys.music.feature.poster.ShadowTone
import com.auvalys.music.feature.poster.SongFacts
import com.auvalys.music.feature.share.Gfx
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** The fonts of a card: Plus Jakarta Sans when the app bundles it, else the system sans-serif. */
class CardFonts(val bold: Typeface, val medium: Typeface, val semibold: Typeface, val extraBold: Typeface)

/**
 * One liquid glass "now playing" card (FEATURES.md 22.4): a 440 x 660 card with cover, device line, title, artist,
 * heart, progress, controls and volume, seen in perspective: the background through the glass ([GlassBody]), a glass
 * edge, light on the glass that follows the tilt, and shadows.
 */
object CardPainter {
    private val camera = Camera()

    /** The card's corner radius in card units. */
    fun radius(g: GlassStyle) = 18f + 60f * g.corners

    /** Camera distance in poster px: 3200 (flat) to 600; steps back at extreme tilts so a card never turns inside out. */
    private fun cameraDistance(g: GlassStyle, card: CardState): Float {
        val base = 3200f - 2600f * g.perspective
        val halfDiag = sqrt(CARD_W * CARD_W + CARD_H * CARD_H) / 2f * card.scale
        val tilt = max(abs(card.tiltSide), abs(card.tiltForward))
        val need = halfDiag * (1.15f + 1.6f * sin(Math.toRadians(tilt.toDouble())).toFloat())
        return max(base, need)
    }

    /**
     * The matrix from face-bitmap pixels ([fw] x [fh]) to poster pixels, with the tilt in perspective, the turn and the
     * position. [zOffset] pushes the face back (in card units) to draw the card's thickness.
     */
    fun matrix(card: CardState, g: GlassStyle, fw: Int, fh: Int, zOffset: Float = 0f): Matrix {
        val m = Matrix()
        synchronized(camera) {
            camera.save()
            camera.setLocation(0f, 0f, -cameraDistance(g, card) / 72f)
            camera.rotateY(card.tiltSide)
            camera.rotateX(-card.tiltForward)
            if (zOffset != 0f) camera.translate(0f, 0f, zOffset * card.scale)
            camera.getMatrix(m)
            camera.restore()
        }
        m.preScale(CARD_W * card.scale / fw, CARD_H * card.scale / fh)
        m.preTranslate(-fw / 2f, -fh / 2f)
        m.postRotate(card.turn)
        m.postTranslate(card.x, card.y)
        return m
    }

    /** The card outline (rounded) on the poster. */
    fun outline(card: CardState, g: GlassStyle, zOffset: Float = 0f): Path {
        val r = radius(g)
        val p = Path().apply { addRoundRect(RectF(0f, 0f, CARD_W, CARD_H), r, r, Path.Direction.CW) }
        p.transform(matrix(card, g, CARD_W.toInt(), CARD_H.toInt(), zOffset))
        return p
    }

    /** Shadow colour per tone (Neutral black, Warm 75 % toward #4A2810, Cover colour 50 % toward the cover tint). */
    fun shadowColor(tone: ShadowTone, tint: Int): Int =
        when (tone) {
            ShadowTone.NEUTRAL -> Color.BLACK
            ShadowTone.WARM -> Gfx.mix(Color.BLACK, 0xFF4A2810.toInt(), 0.75f)
            ShadowTone.COVER -> Gfx.mix(Color.BLACK, Gfx.hsl(Gfx.toHsl(tint)[0], 0.6f, 0.22f), 0.5f)
        }

    /** The card's drop shadow and a soft contact shadow just under it, drawn onto the background. */
    fun drawShadow(c: Canvas, card: CardState, g: GlassStyle, tint: Int, outScale: Float) {
        if (g.shadowStrength <= 0.01f) return
        val length = (4f + 80f * g.shadowDistance) * (0.2f + 1.6f * card.lift) * (0.6f + 0.4f * card.scale)
        val blur = (3f + 34f * g.shadowBlur) * (0.5f + 1.1f * card.lift)
        val a = Math.toRadians(g.shadowDirection.toDouble())
        val dx = cos(a).toFloat()
        val dy = sin(a).toFloat()
        val color = shadowColor(g.shadowTone, tint)
        val path = outline(card, g)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // main shadow
        c.save()
        c.translate(dx * length, dy * length)
        p.color = Gfx.withAlpha(color, 0.72f * g.shadowStrength)
        p.maskFilter = BlurMaskFilter(max(0.5f, blur * outScale) / outScale.coerceAtLeast(0.01f) * 1f, BlurMaskFilter.Blur.NORMAL)
        c.drawPath(path, p)
        c.restore()
        // contact shadow: soft and close, a little below the card, so it sits on something
        c.save()
        c.translate(dx * length * 0.10f, dy * length * 0.10f + 5f * card.scale)
        p.color = Gfx.withAlpha(color, 0.46f * g.shadowStrength)
        p.maskFilter = BlurMaskFilter(7f * card.scale.coerceAtLeast(0.4f), BlurMaskFilter.Blur.NORMAL)
        c.drawPath(path, p)
        c.restore()
    }

    /**
     * Draws one liquid glass card: the glass edge (thickness, visible when tilted), the [body] (the background seen
     * through the glass, [GlassBody]) clipped to the card, the [content] (cover, texts, controls), then the light on the
     * glass: a broad reflection that slides with the sideways tilt, a top sheen that slides with the forward tilt, the
     * moving light sweep ([sweep] 0..1, or -1), a soft inner edge glow and a thin specular rim that are brightest where
     * the rim faces the light ([lightDeg], where the light comes from on the poster) and move as the card tilts, a dark
     * inner line that keeps the edge crisp and a faint prism line. [glow] is the inner-glow mask ([innerGlowMask]).
     */
    fun drawCard(
        c: Canvas,
        card: CardState,
        g: GlassStyle,
        content: Bitmap,
        body: Bitmap?,
        tint: Int,
        rimBrightness: Float,
        slices: Int,
        sweep: Float,
        glow: Bitmap?,
        lightDeg: Float,
    ) {
        val r = radius(g)
        val tintLight = Gfx.hsl(Gfx.toHsl(tint)[0], Gfx.toHsl(tint)[1].coerceIn(0.15f, 0.6f), 0.72f)
        // 1. the glass edge: slices pushed back, light glass with a darker base (only seen when the card is tilted)
        val thick = 30f * g.thickness
        if (thick > 0.5f && slices > 0 && (abs(card.tiltSide) > 1f || abs(card.tiltForward) > 1f)) {
            val edge = Paint(Paint.ANTI_ALIAS_FLAG)
            for (i in slices downTo 1) {
                val z = thick * i / slices
                if (i == slices) {
                    edge.color = Gfx.withAlpha(Gfx.mix(0xFF070A0F.toInt(), tint, 0.18f), 0.55f + 0.25f * g.opacity)
                } else {
                    val f = 1f - i.toFloat() / slices
                    edge.color = Gfx.withAlpha(Gfx.mix(tintLight, Color.WHITE, 0.35f + 0.3f * f), 0.16f + 0.18f * f)
                }
                c.drawPath(outline(card, g, z), edge)
            }
        }
        val outline = outline(card, g)
        val unitM = matrix(card, g, CARD_W.toInt(), CARD_H.toInt())
        // 2. the body: what is behind the card, through the glass (the card's outline filled with it, no clip)
        if (body != null) {
            val shader = BitmapShader(body, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            shader.setLocalMatrix(Matrix(unitM).apply { preScale(CARD_W / body.width, CARD_H / body.height) })
            c.drawPath(outline, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply { this.shader = shader })
        }
        // 3. the content in perspective
        c.save()
        c.concat(matrix(card, g, content.width, content.height))
        c.drawBitmap(content, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        c.restore()
        // 4. light on the glass, in card units (shapes cut to the card themselves: no clip, which is slow in perspective)
        c.save()
        c.concat(unitM)
        val rect = RectF(0f, 0f, CARD_W, CARD_H)
        val cardShape = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
        fun inCard(p: Path): Path = Path().apply { op(p, cardShape, Path.Op.INTERSECT) }
        val refl = g.reflection
        if (refl > 0.01f) {
            // a broad soft reflection that slides with the sideways tilt
            val shift = (card.tiltSide / 60f) * CARD_W * 0.45f
            val slant = CARD_H * 0.42f
            val x0 = CARD_W * 0.10f + shift
            val bw = CARD_W * 0.30f
            val pane =
                Path().apply {
                    moveTo(x0, 0f)
                    lineTo(x0 + bw, 0f)
                    lineTo(x0 + bw - slant, CARD_H)
                    lineTo(x0 - slant, CARD_H)
                    close()
                }
            c.drawPath(inCard(pane), Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, 0f, 0f, CARD_H, Gfx.withAlpha(Color.WHITE, 0.10f * refl), Gfx.withAlpha(Color.WHITE, 0f), Shader.TileMode.CLAMP) })
            // the top sheen, sliding with the forward tilt
            val down = (card.tiltForward / 45f) * CARD_H * 0.14f
            val sheenEnd = (CARD_H * 0.36f + down).coerceIn(CARD_H * 0.12f, CARD_H * 0.6f)
            c.drawPath(inCard(Path().apply { addRect(0f, 0f, CARD_W, sheenEnd, Path.Direction.CW) }), Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, 0f, 0f, sheenEnd, Gfx.withAlpha(Color.WHITE, 0.20f * (0.3f + 0.7f * refl)), Gfx.withAlpha(Color.WHITE, 0f), Shader.TileMode.CLAMP) })
        }
        // the light sweep of a moving poster: a bright slanted band gliding across the glass
        if (sweep in 0f..1f) {
            val bw = CARD_W * 0.22f
            val xc = -0.35f * CARD_W + sweep * 1.7f * CARD_W
            val a = 0.26f * (0.45f + 0.55f * refl)
            val turnBack = Matrix().apply { setRotate(-24f, CARD_W / 2f, CARD_H / 2f) }
            val band = Path().apply { addRect(xc - bw, -CARD_H, xc + bw, CARD_H * 2f, Path.Direction.CW); transform(turnBack) }
            c.drawPath(
                inCard(band),
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader =
                        LinearGradient(
                            xc - bw, 0f, xc + bw, 0f,
                            intArrayOf(Gfx.withAlpha(Color.WHITE, 0f), Gfx.withAlpha(Color.WHITE, a * 0.45f), Gfx.withAlpha(Color.WHITE, a), Gfx.withAlpha(Color.WHITE, a * 0.45f), Gfx.withAlpha(Color.WHITE, 0f)),
                            floatArrayOf(0f, 0.3f, 0.5f, 0.7f, 1f),
                            Shader.TileMode.CLAMP,
                        ).also { it.setLocalMatrix(turnBack) }
                },
            )
        }
        val profile = rimProfile(card, lightDeg)
        val lit = 0.35f + 0.9f * rimBrightness
        // soft inner edge glow, brighter on the lit side
        if (glow != null) {
            val glowColors = IntArray(profile.size) { i -> Gfx.withAlpha(Gfx.mix(Color.WHITE, tintLight, 0.3f), ((0.12f + 0.7f * profile[i]) * 0.8f * (0.4f + 0.8f * refl) * lit).coerceIn(0f, 1f)) }
            val glowPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { shader = SweepGradient(CARD_W / 2f, CARD_H / 2f, glowColors, sweepStops(profile.size)) }
            c.drawBitmap(glow, null, rect, glowPaint)
        }
        // a dark inner line keeps the edge crisp on light backgrounds
        c.drawRoundRect(RectF(rect).apply { inset(3.2f, 3.2f) }, r - 3.2f, r - 3.2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.1f; color = Gfx.withAlpha(Color.BLACK, 0.20f) })
        // a faint prism line just inside the rim
        c.drawRoundRect(
            RectF(rect).apply { inset(4.6f, 4.6f) }, r - 4.6f, r - 4.6f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.1f
                val pa = 0.12f * (0.4f + 0.6f * refl)
                shader = SweepGradient(CARD_W / 2f, CARD_H / 2f, intArrayOf(Gfx.withAlpha(0xFF7FE8FF.toInt(), pa), Gfx.withAlpha(0xFFC69BFF.toInt(), pa), Gfx.withAlpha(0xFFFFD08A.toInt(), pa), Gfx.withAlpha(0xFF7FE8FF.toInt(), pa)), null)
            },
        )
        // the bevel: a soft wide band of light along the lit rim, then the thin specular rim on it
        val bevelColors = IntArray(profile.size) { i -> Gfx.withAlpha(Color.WHITE, (0.30f * profile[i] * lit).coerceIn(0f, 0.5f)) }
        c.drawRoundRect(
            RectF(rect).apply { inset(4f, 4f) }, r - 4f, r - 4f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 8f
                shader = SweepGradient(CARD_W / 2f, CARD_H / 2f, bevelColors, sweepStops(profile.size))
            },
        )
        val rimColors = IntArray(profile.size) { i -> Gfx.withAlpha(Color.WHITE, ((0.14f + 1.05f * profile[i]) * lit).coerceIn(0f, 1f) * 0.97f) }
        c.drawRoundRect(
            RectF(rect).apply { inset(1.4f, 1.4f) }, r - 1.4f, r - 1.4f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.8f
                shader = SweepGradient(CARD_W / 2f, CARD_H / 2f, rimColors, sweepStops(profile.size))
            },
        )
        c.restore()
    }

    private val stops = HashMap<Int, FloatArray>()

    private fun sweepStops(n: Int): FloatArray = synchronized(stops) { stops.getOrPut(n) { FloatArray(n) { it / (n - 1f) } } }

    /**
     * How much light the rim catches around the card (73 values, 0..~1.3, from 3 o'clock clockwise as a sweep gradient
     * reads them): the rim is a bevel between the glass face and its edge; its normal is tilted with the card and lit
     * by a light from [lightDeg] (the poster's light direction) a little in front of the poster. The edge opposite the
     * light gets a weaker glow (light that crossed the glass). Turning or tilting the card moves the bright arc.
     */
    fun rimProfile(card: CardState, lightDeg: Float): FloatArray {
        val n = 73
        val out = FloatArray(n)
        val la = Math.toRadians((lightDeg - card.turn).toDouble())
        val lx2 = cos(la).toFloat()
        val ly2 = sin(la).toFloat()
        val lz = 0.70f
        val ll = sqrt(lx2 * lx2 * 0.5184f + ly2 * ly2 * 0.5184f + lz * lz)
        val lx = lx2 * 0.72f / ll
        val ly = ly2 * 0.72f / ll
        val lzn = lz / ll
        val ay = Math.toRadians(card.tiltSide.toDouble())
        val ax = Math.toRadians(-card.tiltForward.toDouble())
        val cay = cos(ay).toFloat()
        val say = sin(ay).toFloat()
        val cax = cos(ax).toFloat()
        val sax = sin(ax).toFloat()
        // the card's own normal after the tilt (for how much the whole face faces the light)
        val nzx = say
        val nzy = -cay * sax
        val nzz = cay * cax
        val facing = 0.75f + 0.5f * max(0f, nzx * lx + nzy * ly + nzz * lzn)
        val nrm = FloatArray(2)
        for (i in 0 until n) {
            val a = Math.toRadians(360.0 * i / (n - 1))
            edgeNormal(cos(a).toFloat(), sin(a).toFloat(), nrm)
            // bevel normal before the tilt: between the edge's outward normal and the face normal
            var bx = nrm[0] * 0.78f
            var by = nrm[1] * 0.78f
            var bz = 0.62f
            // tilt around the vertical axis, then the horizontal one
            val x1 = bx * cay + bz * say
            val z1 = -bx * say + bz * cay
            val y2 = by * cax - z1 * sax
            val z2 = by * sax + z1 * cax
            bx = x1
            by = y2
            bz = z2
            val spec = max(0f, bx * lx + by * ly + bz * lzn).pow(10)
            val caustic = 0.32f * max(0f, -(nrm[0] * lx2 + nrm[1] * ly2)).pow(3)
            out[i] = (spec + caustic) * facing
        }
        return out
    }

    /** The outward normal of the card's edge where a ray from the middle in direction ([dx], [dy]) leaves the card. */
    private fun edgeNormal(dx: Float, dy: Float, n: FloatArray) {
        val hw = CARD_W / 2f
        val hh = CARD_H / 2f
        val r = 48f
        val t = min(if (abs(dx) > 1e-5f) hw / abs(dx) else Float.MAX_VALUE, if (abs(dy) > 1e-5f) hh / abs(dy) else Float.MAX_VALUE)
        val px = dx * t
        val py = dy * t
        val cx = hw - r
        val cy = hh - r
        if (abs(px) > cx && abs(py) > cy) {
            val ox = if (px < 0) -cx else cx
            val oy = if (py < 0) -cy else cy
            val vx = px - ox
            val vy = py - oy
            val len = sqrt(vx * vx + vy * vy).coerceAtLeast(1e-4f)
            n[0] = vx / len
            n[1] = vy / len
        } else if (abs(px) >= hw - 0.01f) {
            n[0] = if (px < 0) -1f else 1f
            n[1] = 0f
        } else {
            n[0] = 0f
            n[1] = if (py < 0) -1f else 1f
        }
    }

    /** The soft band just inside the card's edge (alpha only), at [k] pixels per card unit; tinted by the light when drawn. */
    fun innerGlowMask(g: GlassStyle, k: Float): Bitmap {
        val fw = max(8, (CARD_W * k).roundToInt())
        val fh = max(8, (CARD_H * k).roundToInt())
        val bmp = Bitmap.createBitmap(fw, fh, Bitmap.Config.ALPHA_8)
        val c = Canvas(bmp)
        c.scale(fw / CARD_W, fh / CARD_H)
        val r = radius(g)
        val rect = RectF(0f, 0f, CARD_W, CARD_H)
        c.clipPath(Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) })
        c.drawRoundRect(
            RectF(rect).apply { inset(5f, 5f) }, r - 5f, r - 5f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 12f
                color = Color.BLACK
                maskFilter = BlurMaskFilter(7f, BlurMaskFilter.Blur.NORMAL)
            },
        )
        return bmp
    }

    /**
     * The card's content at [k] pixels per card unit on a clear background (the glass under it is [GlassBody]): a soft
     * glow of the cover colour behind the cover, the cover, the "Auvalys" device line, title and artist with a heart,
     * progress with times, the transport glyphs and the volume row. Texts carry a small shadow so they stay crisp and
     * readable on any glass.
     */
    fun content(
        song: PosterSong,
        cover: Bitmap?,
        tint: Int,
        g: GlassStyle,
        k: Float,
        fonts: CardFonts,
        logo: (Canvas, RectF) -> Unit,
    ): Bitmap {
        val fw = max(8, (CARD_W * k).roundToInt())
        val fh = max(8, (CARD_H * k).roundToInt())
        val bmp = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(fw / CARD_W, fh / CARD_H)
        val r = radius(g)
        val rect = RectF(0f, 0f, CARD_W, CARD_H)
        c.save()
        c.clipPath(Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) })
        // a soft glow of the cover colour behind the cover
        c.drawCircle(
            CARD_W / 2f, 250f, 380f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(CARD_W / 2f, 250f, 380f, Gfx.withAlpha(tint, 0.24f), Gfx.withAlpha(tint, 0f), Shader.TileMode.CLAMP)
            },
        )
        c.restore()

        val textShadow = Gfx.withAlpha(Color.BLACK, 0.38f)
        // device line: wave glyph + "Auvalys"
        val muted = 0xFFC3C9D4.toInt()
        val faint = 0xFFA3AAB7.toInt()
        val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        logo(c, RectF(44f, 30f, 72f, 58f))
        text.typeface = fonts.semibold
        text.textSize = 19f
        text.color = muted
        text.setShadowLayer(2.5f, 0f, 1f, textShadow)
        c.drawText("Rinn Music", 80f, 51f, text)
        // three dots at the right of the device line
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Gfx.withAlpha(muted, 0.85f) }
        for (i in 0..2) c.drawCircle(370f + i * 10f, 44f, 3f, dot)

        // cover
        val coverRect = RectF(44f, 72f, 396f, 424f)
        val cr = (r * 0.5f).coerceIn(12f, 36f)
        c.drawRoundRect(
            RectF(coverRect).apply { offset(0f, 10f) }, cr, cr,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Gfx.withAlpha(Color.BLACK, 0.42f)
                maskFilter = BlurMaskFilter(18f, BlurMaskFilter.Blur.NORMAL)
            },
        )
        val coverPath = Path().apply { addRoundRect(coverRect, cr, cr, Path.Direction.CW) }
        if (cover != null) {
            val sh = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val side = min(cover.width, cover.height).toFloat()
            val sm = Matrix()
            val s = coverRect.width() / side
            sm.setScale(s, s)
            sm.postTranslate(coverRect.left - (cover.width - side) / 2f * s, coverRect.top - (cover.height - side) / 2f * s)
            sh.setLocalMatrix(sm)
            c.drawPath(coverPath, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { shader = sh })
        } else {
            c.drawPath(coverPath, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(coverRect.left, coverRect.top, coverRect.right, coverRect.bottom, 0xFF2B303A.toInt(), 0xFF14171D.toInt(), Shader.TileMode.CLAMP) })
            c.save()
            c.clipPath(coverPath)
            val lr = RectF(coverRect.centerX() - 90f, coverRect.centerY() - 90f, coverRect.centerX() + 90f, coverRect.centerY() + 90f)
            val layer = c.saveLayerAlpha(coverRect, 46)
            logo(c, lr)
            c.restoreToCount(layer)
            c.restore()
        }
        // the cover's own glassy edge
        c.drawPath(coverPath, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f; color = Gfx.withAlpha(Color.WHITE, 0.16f) })

        // title and artist with a heart
        text.typeface = fonts.bold
        text.textSize = 34f
        text.color = 0xFFF5F7FA.toInt()
        text.setShadowLayer(3f, 0f, 1.2f, textShadow)
        c.drawText(ellipsize(song.title, text, 352f), 44f, 474f, text)
        text.typeface = fonts.medium
        text.textSize = 24f
        text.color = muted
        text.setShadowLayer(2.5f, 0f, 1f, textShadow)
        c.drawText(ellipsize(song.artist, text, 300f), 44f, 508f, text)
        heart(c, 382f, 498f, 13f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Gfx.withAlpha(0xFFF5F7FA.toInt(), 0.9f); style = Paint.Style.STROKE; strokeWidth = 2.6f; strokeJoin = Paint.Join.ROUND; setShadowLayer(2f, 0f, 1f, textShadow) })

        // progress with elapsed and remaining time
        val facts = SongFacts.of(song)
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Gfx.withAlpha(Color.WHITE, 0.26f) }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F7FA.toInt() }
        c.drawRoundRect(RectF(44f, 532f, 396f, 538f), 3f, 3f, track)
        val px = 44f + 352f * facts.progress
        c.drawRoundRect(RectF(44f, 532f, px, 538f), 3f, 3f, fill)
        c.drawCircle(px, 535f, 7f, Paint(fill).apply { setShadowLayer(3f, 0f, 1f, textShadow) })
        text.typeface = fonts.medium
        text.textSize = 17f
        text.color = faint
        text.setShadowLayer(2f, 0f, 1f, textShadow)
        val elapsed = (facts.durationSec * facts.progress).toInt()
        c.drawText(clock(elapsed), 44f, 565f, text)
        val remaining = "-" + clock(facts.durationSec - elapsed)
        c.drawText(remaining, 396f - text.measureText(remaining), 565f, text)

        // previous / pause / next glyphs
        val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F7FA.toInt(); setShadowLayer(2.5f, 0f, 1f, textShadow) }
        skip(c, 140f, 606f, 15f, false, glyph)
        c.drawRoundRect(RectF(207f, 589f, 216f, 623f), 3f, 3f, glyph)
        c.drawRoundRect(RectF(224f, 589f, 233f, 623f), 3f, 3f, glyph)
        skip(c, 300f, 606f, 15f, true, glyph)

        // volume row
        val vy = 643f
        speaker(c, 50f, vy, 7f, false, Paint(glyph).apply { color = faint })
        c.drawRoundRect(RectF(76f, vy - 2f, 364f, vy + 2f), 2f, 2f, track)
        c.drawRoundRect(RectF(76f, vy - 2f, 76f + 288f * facts.volume, vy + 2f), 2f, 2f, Paint(fill).apply { color = Gfx.withAlpha(0xFFF5F7FA.toInt(), 0.88f) })
        speaker(c, 378f, vy, 7f, true, Paint(glyph).apply { color = faint })
        return bmp
    }

    private fun ellipsize(s: String, p: TextPaint, width: Float): String = TextUtils.ellipsize(s, p, width, TextUtils.TruncateAt.END).toString()

    private fun clock(sec: Int): String {
        val s = sec.coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }

    private fun heart(c: Canvas, cx: Float, cy: Float, r: Float, p: Paint) {
        val path =
            Path().apply {
                moveTo(cx, cy + r * 0.95f)
                cubicTo(cx - r * 1.6f, cy - r * 0.1f, cx - r * 0.75f, cy - r * 1.25f, cx, cy - r * 0.45f)
                cubicTo(cx + r * 0.75f, cy - r * 1.25f, cx + r * 1.6f, cy - r * 0.1f, cx, cy + r * 0.95f)
                close()
            }
        c.drawPath(path, p)
    }

    private fun skip(c: Canvas, cx: Float, cy: Float, s: Float, forward: Boolean, p: Paint) {
        val d = if (forward) 1f else -1f
        val path = Path()
        for (i in 0..1) {
            val x0 = cx + d * (-s + i * s)
            path.moveTo(x0, cy - s)
            path.lineTo(x0 + d * s * 1.05f, cy)
            path.lineTo(x0, cy + s)
            path.close()
        }
        // rounded tips, like the app's own transport shapes
        c.drawPath(path, Paint(p).apply { pathEffect = android.graphics.CornerPathEffect(s * 0.28f) })
    }

    private fun speaker(c: Canvas, cx: Float, cy: Float, s: Float, loud: Boolean, p: Paint) {
        val path =
            Path().apply {
                moveTo(cx - s, cy - s * 0.45f)
                lineTo(cx - s * 0.35f, cy - s * 0.45f)
                lineTo(cx + s * 0.35f, cy - s)
                lineTo(cx + s * 0.35f, cy + s)
                lineTo(cx - s * 0.35f, cy + s * 0.45f)
                lineTo(cx - s, cy + s * 0.45f)
                close()
            }
        c.drawPath(path, p)
        if (loud) {
            val arc = Paint(p).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f; strokeCap = Paint.Cap.ROUND }
            c.drawArc(RectF(cx - s * 0.2f, cy - s * 0.8f, cx + s * 1.2f, cy + s * 0.8f), -50f, 100f, false, arc)
            c.drawArc(RectF(cx - s * 0.2f, cy - s * 1.4f, cx + s * 1.9f, cy + s * 1.4f), -45f, 90f, false, arc)
        }
    }
}
