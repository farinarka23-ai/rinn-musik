package com.auvalys.music.feature.island

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Everything about the island that changes between frames. Written by the controller, read by the renderer. */
class IslandFrame {
    /** 0 = pill, 1 = open card. */
    var morph = 0f

    /** Size of the whole island for appearing and hiding (0..1). */
    var appear = 1f
    var playing = false

    /** 0 = equaliser still, 1 = moving (eases over 450 ms). */
    var eqLevel = 0f
    var now = 0L
    var spinDeg = 0f
    var title = ""
    var artist = ""

    /** "title - artist", shown in the lyric pill for 3 s after a song change (built once per song). */
    var titleArtist = ""
    var cover: Bitmap? = null

    /** Liquid glass pictures for the pill and the card (null = not ready yet). */
    var liquidPill: Bitmap? = null
    var liquidCard: Bitmap? = null

    /** The glass pictures being replaced and how far the new ones have faded in (0..1). */
    var liquidOldPill: Bitmap? = null
    var liquidOldCard: Bitmap? = null
    var liquidMix = 1f
    var colors: IslandColors = IslandColors.resolve(IslandConfig(), null, true, Color.WHITE)
    var positionMs = 0L
    var durationMs = 0L
    var scrub: Float? = null
    var pressedButton = -1
    var pressScale = 1f
    var hasNext = true

    /** The lyric line to show (null = none) and how much is sung, in characters. */
    var lyric: String? = null
    var lyricFill = 0f

    /** The line before [lyric] and when the change happened (lines cross-fade over 150 ms). */
    var prevLyric: String? = null
    var lyricSince = 0L

    /** Lines around the sung one for the lyric page (index 2 = current). */
    val pageLines = arrayOfNulls<String>(5)
    var pageShift = 0f
    var pageStatus: String? = null

    /** 0 = player page, 1 = lyric page in the card. */
    var lyricPage = 0f
    var lyricsAvailable = false

    /** When the title marquee may start (closed pill while playing). */
    var marqueeFrom = 0L

    /** Until when the lyric pill shows "title - artist" after a song change. */
    var titleUntil = 0L

    /** Sheen sweep progress (0..1), or below 0 when none. */
    var sheen = -1f
    var lite = false

    /** Camera hole centre in screen pixels for the lyric gap (NaN = none). */
    var holeX = Float.NaN
}

/**
 * Draws the island on a canvas whose origin is at screen point ([originX], [originY]). Steady frames allocate nothing:
 * gradients are made once in unit space and placed with a matrix, and texts that need shortening are cached.
 */
class IslandRenderer(private val density: Float) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)

    /** Times use their own paint with tabular digits set once (so they do not jump and nothing is set per frame). */
    private val timeText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { fontFeatureSettings = "tnum" }

    /** The island's shape; never reused for anything else in a frame. */
    private val path = Path()
    private val edgePath = Path()
    private val glyph = Path()
    private val wave = Path()
    private val rect = RectF()
    private val tmp = RectF()
    private val pillCoverRect = RectF()
    private val pillEq = RectF()
    private val cardCover = RectF()
    private val cardEq = RectF()
    private val fromRect = RectF()
    private val pageArea = RectF()
    private val eqRect = RectF()
    private val coverRect = RectF()

    /** The open card laid out in the island's current (morphing) bounds: the content follows the growing edges. */
    private val live = RectF()
    private val liveCover = RectF()
    private val matrix = Matrix()

    private val semi: Typeface = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 600, false) else Typeface.DEFAULT_BOLD
    private val bold: Typeface = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 700, false) else Typeface.DEFAULT_BOLD
    private val regular: Typeface = Typeface.DEFAULT

    /** Blur masks are drawn by the GPU from Android 9; the glow uses a blurred ring from Android 12. */
    private val glowBlurOk = Build.VERSION.SDK_INT >= 31
    private val shadowBlurOk = Build.VERSION.SDK_INT >= 28
    private var shadowFilter: BlurMaskFilter? = null
    private var shadowFilterR = 0f
    private var glowFilter: BlurMaskFilter? = null
    private var glowFilterR = 0f

    private var coverShader: BitmapShader? = null
    private var coverShaderOf: Bitmap? = null

    private fun dp(v: Float) = v * density

    /** Rectangles of the interactive parts of the open card, in screen pixels (for touch handling). */
    val hitPrev = RectF()
    val hitPlay = RectF()
    val hitNext = RectF()
    val hitLyrics = RectF()
    val hitProgress = RectF()
    val hitInfo = RectF()

    fun draw(canvas: Canvas, geo: IslandGeometry, f: IslandFrame, originX: Float, originY: Float, opacity: Float) {
        val appear = f.appear.coerceIn(0f, 1f)
        if (appear <= 0.001f) return
        canvas.save()
        canvas.translate(-originX, -originY)
        val m = f.morph.coerceIn(0f, 1f)
        val p = geo.pill
        val c = geo.card
        rect.set(lerp(p.left, c.left, m), lerp(p.top, c.top, m), lerp(p.right, c.right, m), lerp(p.bottom, c.bottom, m))
        val radius = lerp(geo.pillRadius, geo.cardRadius, m)
        // fully opaque at 30 % of its size
        val alpha = (min(1f, appear / 0.3f) * opacity).coerceIn(0f, 1f)
        canvas.scale(appear, appear, rect.centerX(), rect.centerY())
        val layerAlpha = (alpha * 255).toInt()
        val useLayer = layerAlpha < 255
        if (useLayer) canvas.saveLayerAlpha(rect.left - dp(22f), rect.top - dp(22f), rect.right + dp(22f), rect.bottom + dp(22f), layerAlpha)
        shapePath(path, geo, rect, radius, m, 0f)
        drawShadowAndGlow(canvas, geo, f, m, radius)
        drawBody(canvas, geo, f, m)
        canvas.save()
        canvas.clipPath(path)
        drawContent(canvas, geo, f, m)
        canvas.restore()
        drawEdges(canvas, geo, f, radius, m)
        if (useLayer) canvas.restore()
        canvas.restore()
    }

    // ---- shape -----------------------------------------------------------------------------------------------------

    /** The island's outline in [r], moved [inset] inward (for a bevel drawn fully inside). */
    private fun shapePath(out: Path, geo: IslandGeometry, r: RectF, radius: Float, m: Float, inset: Float) {
        out.reset()
        val left = r.left + inset
        val right = r.right - inset
        val bottom = r.bottom - inset
        val rad = max(0f, radius - inset)
        if (!geo.config.attached) {
            val top = r.top + inset
            out.addRoundRect(left, top, right, bottom, rad, rad, Path.Direction.CW)
            return
        }
        // attached to the top edge: square top with concave flares on the pill (like a notch), rounded bottom
        val top = r.top
        val flare = geo.flare * (1f - m)
        val br = min(rad, (bottom - top) / 2f)
        out.moveTo(left - flare, top)
        out.lineTo(right + flare, top)
        if (flare > 0.5f) out.quadTo(right, top, right, top + flare)
        out.lineTo(right, bottom - br)
        out.quadTo(right, bottom, right - br, bottom)
        out.lineTo(left + br, bottom)
        out.quadTo(left, bottom, left, bottom - br)
        out.lineTo(left, top + flare)
        if (flare > 0.5f) out.quadTo(left, top, left - flare, top)
        out.close()
    }

    private fun drawShadowAndGlow(canvas: Canvas, geo: IslandGeometry, f: IslandFrame, m: Float, radius: Float) {
        val cfg = geo.config
        if (cfg.attached) return
        val col = f.colors
        stroke.shader = null
        stroke.maskFilter = null
        // pill: three thin rings inside the 2 dp margin
        if (m < 0.5f) {
            val fade = 1f - m * 2f
            for (k in 1..3) {
                stroke.strokeWidth = dp(0.6f)
                stroke.color = Color.argb(((if (col.light) 26 else 64) * fade / k).toInt(), 0, 0, 0)
                tmp.set(rect)
                tmp.inset(-dp(0.6f) * k, -dp(0.6f) * k)
                canvas.drawRoundRect(tmp, radius + dp(0.6f) * k, radius + dp(0.6f) * k, stroke)
            }
        }
        // open card: a soft shadow (5 dp blur, 3 dp drop); without GPU blur, stacked rings that fade outward
        if (m > 0f) {
            val strength = (if (col.light) 0.24f else 0.5f) * m
            shadow.shader = null
            if (shadowBlurOk) {
                val r = dp(5f)
                if (shadowFilter == null || shadowFilterR != r) {
                    shadowFilter = BlurMaskFilter(r, BlurMaskFilter.Blur.NORMAL)
                    shadowFilterR = r
                }
                shadow.maskFilter = shadowFilter
                shadow.color = Color.argb((strength * 255).toInt(), 0, 0, 0)
                canvas.save()
                canvas.translate(0f, dp(3f))
                canvas.drawPath(path, shadow)
                canvas.restore()
            } else {
                shadow.maskFilter = null
                for (k in 0 until SHADOW_STEPS.size) {
                    shadow.color = Color.argb((strength * SHADOW_STEPS[k] * 255).toInt(), 0, 0, 0)
                    val grow = dp(1.25f) * (k + 1)
                    tmp.set(rect.left - grow, rect.top - grow + dp(3f), rect.right + grow, rect.bottom + grow + dp(3f))
                    canvas.drawRoundRect(tmp, radius + grow, radius + grow, shadow)
                }
            }
        }
        // glow: only around the opening or open card, never attached or lite
        if (cfg.glow && !f.lite && m > 0.02f) {
            val i = cfg.glowIntensity.coerceIn(0f, 100f) / 100f
            val strength = lerp(0.35f, 1f, i) * m
            if (glowBlurOk) {
                val blur = dp(lerp(5f, 9f, i))
                if (glowFilter == null || glowFilterR != blur) {
                    glowFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
                    glowFilterR = blur
                }
                glowPaint.maskFilter = glowFilter
                glowPaint.strokeWidth = dp(lerp(1.6f, 4.5f, i))
                glowPaint.color = withAlpha(col.glow, strength)
                canvas.drawPath(path, glowPaint)
            } else {
                // older phones: three thin rings at 55 %, 28 % and 12 %
                glowPaint.maskFilter = null
                for (k in 0 until 3) {
                    glowPaint.strokeWidth = dp(1f)
                    glowPaint.color = withAlpha(col.glow, strength * GLOW_RINGS[k])
                    tmp.set(rect)
                    tmp.inset(-dp(1.5f) * (k + 1), -dp(1.5f) * (k + 1))
                    val rr = radius + dp(1.5f) * (k + 1)
                    canvas.drawRoundRect(tmp, rr, rr, glowPaint)
                }
            }
        }
    }

    // ---- body ------------------------------------------------------------------------------------------------------

    private var bodyGradient: LinearGradient? = null
    private var bodyTop = 0
    private var bodyMid = 0
    private var bodyBottom = 0

    private fun bodyShader(c: IslandColors): LinearGradient {
        val s = bodyGradient
        if (s != null && c.top == bodyTop && c.middle == bodyMid && c.bottom == bodyBottom) return s
        bodyTop = c.top
        bodyMid = c.middle
        bodyBottom = c.bottom
        return LinearGradient(0f, 0f, 0f, 1f, intArrayOf(c.top, c.middle, c.bottom), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP).also { bodyGradient = it }
    }

    /** Places a unit gradient (0..1 down) over the island's height. */
    private fun placeVertical(s: Shader, top: Float, height: Float) {
        matrix.setScale(1f, max(1f, height))
        matrix.postTranslate(0f, top)
        s.setLocalMatrix(matrix)
    }

    private val glassShaders = HashMap<Bitmap, BitmapShader>(8)

    private fun glassShader(b: Bitmap): BitmapShader {
        glassShaders[b]?.let { return it }
        if (glassShaders.size >= 6) glassShaders.clear()
        return BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { glassShaders[b] = it }
    }

    /** Draws a liquid glass picture stretched over the current bounds (anti-aliased edge, no clip needed). */
    private fun drawGlass(canvas: Canvas, b: Bitmap, alpha: Float) {
        if (alpha <= 0.003f || b.isRecycled) return
        val s = glassShader(b)
        matrix.setScale(rect.width() / b.width, rect.height() / b.height)
        matrix.postTranslate(rect.left, rect.top)
        s.setLocalMatrix(matrix)
        glassPaint.shader = s
        glassPaint.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        canvas.drawPath(path, glassPaint)
        glassPaint.shader = null
    }

    private fun drawGradientBody(canvas: Canvas, col: IslandColors, alpha: Float) {
        fill.maskFilter = null
        if (col.top == col.bottom && col.middle == col.top) {
            fill.shader = null
            fill.color = withAlpha(col.top, alpha)
        } else {
            val s = bodyShader(col)
            placeVertical(s, rect.top, rect.height())
            fill.shader = s
            fill.color = Color.BLACK
            fill.alpha = (alpha * 255).toInt()
        }
        canvas.drawPath(path, fill)
        fill.shader = null
        fill.alpha = 255
    }

    private fun drawBody(canvas: Canvas, geo: IslandGeometry, f: IslandFrame, m: Float) {
        val cfg = geo.config
        val col = f.colors
        val pillGlass = f.liquidPill
        val cardGlass = f.liquidCard
        if (cfg.style == IslandStyle.LIQUID && pillGlass != null && cardGlass != null) {
            val mix = f.liquidMix.coerceIn(0f, 1f)
            if (mix < 1f) {
                // the glass being replaced (or, the first time, the plain scene) under the new one
                val op = f.liquidOldPill
                val oc = f.liquidOldCard
                if (op != null && oc != null) {
                    drawGlass(canvas, op, 1f)
                    drawGlass(canvas, oc, m)
                } else {
                    drawGradientBody(canvas, col, 1f)
                }
            }
            // the pill's picture under the card's, which fades in with the morph
            drawGlass(canvas, pillGlass, mix)
            drawGlass(canvas, cardGlass, m * mix)
        } else {
            drawGradientBody(canvas, col, 1f)
        }
        val k = shineK(cfg)
        if ((cfg.style == IslandStyle.GLASS || cfg.style == IslandStyle.LIQUID) && k > 0f) {
            // a soft top sheen, scaled by "Glass shine"
            val s = sheenShader(if (cfg.style == IslandStyle.GLASS) 0.13f * k else 0.16f * k)
            placeVertical(s, rect.top, rect.height() * 0.55f)
            fill.shader = s
            fill.color = Color.BLACK
            canvas.drawPath(path, fill)
            fill.shader = null
        }
        // the light band that sweeps once when the card opens (not in the Light style)
        val sw = f.sheen
        if (sw in 0f..1f && col.sheen) {
            val band = dp(90f)
            val x = rect.left - band + (rect.width() + band * 2) * sw
            matrix.setScale(band, 1f)
            matrix.postTranslate(x - band / 2f, 0f)
            matrix.postRotate(18f, rect.centerX(), rect.centerY())
            sweepBand.setLocalMatrix(matrix)
            fill.shader = sweepBand
            fill.color = Color.BLACK
            canvas.drawPath(path, fill)
            fill.shader = null
        }
    }

    /** "Glass shine" 0-100 as a factor (1 at the default 70). */
    private fun shineK(cfg: IslandConfig): Float = (cfg.shine.coerceIn(0f, 100f) / 70f)

    private var sheenGradient: LinearGradient? = null
    private var sheenFor = -1f

    private fun sheenShader(a: Float): LinearGradient {
        val s = sheenGradient
        if (s != null && sheenFor == a) return s
        sheenFor = a
        return LinearGradient(0f, 0f, 0f, 1f, white(a), Color.TRANSPARENT, Shader.TileMode.CLAMP).also { sheenGradient = it }
    }

    private val sweepBand: LinearGradient =
        LinearGradient(0f, 0f, 1f, 0f, intArrayOf(Color.TRANSPARENT, white(0.17f), Color.TRANSPARENT), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)

    // ---- edges -----------------------------------------------------------------------------------------------------

    private var bevelShader: LinearGradient? = null
    private var rimShader: LinearGradient? = null
    private var topLineShader: LinearGradient? = null
    private var edgeFor = -1f

    private fun edgeShaders(k: Float) {
        if (edgeFor == k && bevelShader != null) return
        edgeFor = k
        bevelShader = LinearGradient(0f, 0f, 0f, 1f, intArrayOf(white(0.34f * k), white(0.07f * k), white(0.19f * k)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        // liquid rim: bright at the top-left, faint in between, a glint at the bottom-right
        rimShader = LinearGradient(0f, 0f, 1f, 1f, intArrayOf(white(0.62f * k), white(0.10f), white(0.08f), white(0.36f * k)), floatArrayOf(0f, 0.38f, 0.66f, 1f), Shader.TileMode.CLAMP)
        topLineShader = LinearGradient(0f, 0f, 1f, 0f, intArrayOf(Color.TRANSPARENT, white(0.62f * k), white(0.62f * k), Color.TRANSPARENT), floatArrayOf(0f, 0.25f, 0.75f, 1f), Shader.TileMode.CLAMP)
    }

    private fun drawEdges(canvas: Canvas, geo: IslandGeometry, f: IslandFrame, radius: Float, m: Float) {
        val cfg = geo.config
        stroke.maskFilter = null
        stroke.shader = null
        val k = shineK(cfg).coerceAtMost(1.43f)
        if (cfg.style == IslandStyle.GLASS && k > 0f) {
            edgeShaders(k)
            // the lit bevel (2.6 dp) drawn fully inside the edge
            val bevel = dp(2.6f)
            val s = bevelShader!!
            placeVertical(s, rect.top, rect.height())
            stroke.shader = s
            stroke.color = Color.BLACK
            if (cfg.attached) {
                canvas.save()
                canvas.clipPath(path)
                stroke.strokeWidth = bevel * 2f
                canvas.drawPath(path, stroke)
                canvas.restore()
            } else {
                shapePath(edgePath, geo, rect, radius, m, bevel / 2f)
                stroke.strokeWidth = bevel
                canvas.drawPath(edgePath, stroke)
            }
            // a bright line along the top, fading out before the corners
            if (!cfg.attached) {
                val l = rect.left + radius
                val r = rect.right - radius
                if (r - l > dp(8f)) {
                    val t = topLineShader!!
                    matrix.setScale(r - l, 1f)
                    matrix.postTranslate(l, 0f)
                    t.setLocalMatrix(matrix)
                    stroke.shader = t
                    stroke.strokeWidth = dp(0.9f)
                    val y = rect.top + dp(1.1f)
                    canvas.drawLine(l, y, r, y, stroke)
                }
            }
            stroke.shader = null
        } else if (cfg.style == IslandStyle.LIQUID && k > 0f) {
            edgeShaders(k)
            val s = rimShader!!
            matrix.setScale(max(1f, rect.width()), max(1f, rect.height()))
            matrix.postTranslate(rect.left, rect.top)
            s.setLocalMatrix(matrix)
            stroke.shader = s
            stroke.color = Color.BLACK
            stroke.strokeWidth = dp(0.9f)
            canvas.drawPath(path, stroke)
            stroke.shader = null
        }
        val w = f.colors.borderDp
        if (w > 0f) {
            stroke.strokeWidth = dp(w)
            stroke.color = f.colors.border
            canvas.drawPath(path, stroke)
        }
    }

    // ---- content -----------------------------------------------------------------------------------------------------

    private fun drawContent(canvas: Canvas, geo: IslandGeometry, f: IslandFrame, m: Float) {
        val cfg = geo.config
        val p = geo.pill
        // pill places
        val pillCover = min(max(p.height() - geo.sdp(12f), geo.sdp(12f)), geo.sdp(26f))
        val inset = min(geo.sdp(6f), (p.height() - pillCover) / 2f)
        pillCoverRect.set(p.left + inset, p.centerY() - pillCover / 2, p.left + inset + pillCover, p.centerY() + pillCover / 2)
        val eqW = geo.sdp(20f)
        val eqH = geo.sdp(14f)
        if (cfg.content == PillContent.EQ) {
            pillEq.set(p.centerX() - eqW / 2, p.centerY() - eqH / 2, p.centerX() + eqW / 2, p.centerY() + eqH / 2)
        } else {
            pillEq.set(p.right - geo.sdp(14f) - eqW, p.centerY() - eqH / 2, p.right - geo.sdp(14f), p.centerY() + eqH / 2)
        }
        // card places (when fully open)
        val c = geo.card
        val card = cfg.layout == CardLayout.CARD
        val cs = geo.coverSide
        cardCover.set(c.left + geo.cardPadX, c.top + geo.cardPadTop, c.left + geo.cardPadX + cs, c.top + geo.cardPadTop + cs)
        if (!card) cardCover.offsetTo(c.left + geo.cardPadX, c.top + (c.height() - cs) / 2f + (if (cfg.attached) geo.sdp(7f) else 0f))
        val cardEqW = geo.sdp(22f)
        val cardEqH = geo.sdp(16f)
        cardEq.set(c.right - geo.cardPadX - cardEqW, cardCover.centerY() - cardEqH / 2, c.right - geo.cardPadX, cardCover.centerY() + cardEqH / 2)

        val hasCoverInPill = cfg.content == PillContent.COVER_EQ || cfg.content == PillContent.COVER || cfg.content == PillContent.COVER_TITLE || cfg.content == PillContent.COVER_LYRIC
        val hasEqInPill = cfg.content == PillContent.COVER_EQ || cfg.content == PillContent.EQ
        val eqInCard = card || !cfg.showButtons

        // the cover glides between its pill and card places
        if (hasCoverInPill || m > 0f) {
            val from = if (hasCoverInPill) pillCoverRect else fromRect.apply { set(pillCoverRect.centerX(), pillCoverRect.centerY(), pillCoverRect.centerX(), pillCoverRect.centerY()) }
            coverRect.set(lerp(from.left, cardCover.left, m), lerp(from.top, cardCover.top, m), lerp(from.right, cardCover.right, m), lerp(from.bottom, cardCover.bottom, m))
            val a = if (hasCoverInPill) 1f else m
            drawCover(canvas, f, coverRect, cfg.shape == CoverShape.CIRCLE, a, if (cfg.spin && cfg.shape == CoverShape.CIRCLE) f.spinDeg else 0f)
        }
        // the equaliser reaches its card place at about 65 % of the morph
        val me = (m / 0.65f).coerceIn(0f, 1f)
        if ((hasEqInPill && (m < 1f || eqInCard)) || (m > 0f && eqInCard)) {
            val from = if (hasEqInPill) pillEq else cardEq
            val to = if (eqInCard) cardEq else pillEq
            eqRect.set(lerp(from.left, to.left, me), lerp(from.top, to.top, me), lerp(from.right, to.right, me), lerp(from.bottom, to.bottom, me))
            val a =
                when {
                    hasEqInPill && eqInCard -> 1f
                    hasEqInPill -> 1f - m
                    else -> m
                }
            drawEqualizer(canvas, geo, cfg.equalizer, eqRect, f, a)
        }
        // pill text fades out in the first third of opening
        val pillTextAlpha = 1f - (m / 0.33f).coerceIn(0f, 1f)
        if (pillTextAlpha > 0f) drawPillText(canvas, geo, f, pillCoverRect, pillEq, hasCoverInPill, hasEqInPill, pillTextAlpha)
        // card content fades in between 42 % and 80 %, laid out in the growing bounds and growing from 0.9 around the
        // pill's centre; closing, it is gone before the card is small
        val ca = ((m - 0.42f) / 0.38f).coerceIn(0f, 1f)
        if (ca > 0f) {
            live.set(rect.left, rect.top, rect.right, rect.top + c.height())
            liveCover.set(cardCover)
            liveCover.offset(live.left - c.left, live.top - c.top)
            canvas.save()
            val s = 0.9f + 0.1f * ca
            canvas.scale(s, s, p.centerX(), p.centerY())
            if (card) drawCard(canvas, geo, f, live, liveCover, ca) else drawRow(canvas, geo, f, live, liveCover, ca)
            canvas.restore()
        } else if (m < 0.42f) {
            clearHits()
        }
        text.alpha = 255
        text.shader = null
        fill.alpha = 255
    }

    private fun clearHits() {
        hitPrev.setEmpty()
        hitPlay.setEmpty()
        hitNext.setEmpty()
        hitLyrics.setEmpty()
        hitProgress.setEmpty()
        hitInfo.setEmpty()
    }

    private fun drawCover(canvas: Canvas, f: IslandFrame, r: RectF, circle: Boolean, alpha: Float, deg: Float) {
        val cover = f.cover
        val corner = if (circle) r.width() / 2 else r.width() * 0.27f
        if (cover == null || cover.isRecycled) {
            fill.shader = null
            fill.color = withAlpha(f.colors.text, 0.14f * alpha)
            canvas.drawRoundRect(r, corner, corner, fill)
            // a note as placeholder
            fill.color = withAlpha(f.colors.text, 0.6f * alpha)
            val u = r.width() / 24f
            canvas.drawCircle(r.left + 10f * u, r.top + 16f * u, 2.6f * u, fill)
            canvas.drawRect(r.left + 11.8f * u, r.top + 6f * u, r.left + 13.2f * u, r.top + 16f * u, fill)
            canvas.drawRect(r.left + 11.8f * u, r.top + 6f * u, r.left + 17f * u, r.top + 8f * u, fill)
            return
        }
        canvas.save()
        if (deg != 0f) canvas.rotate(deg, r.centerX(), r.centerY())
        bitmapPaint.alpha = (alpha * 255).toInt()
        if (coverShaderOf !== cover) {
            coverShader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            coverShaderOf = cover
        }
        val shader = coverShader!!
        val scale = max(r.width() / cover.width, r.height() / cover.height)
        matrix.setScale(scale, scale)
        matrix.postTranslate(r.centerX() - cover.width * scale / 2, r.centerY() - cover.height * scale / 2)
        shader.setLocalMatrix(matrix)
        bitmapPaint.shader = shader
        canvas.drawRoundRect(r, corner, corner, bitmapPaint)
        bitmapPaint.shader = null
        bitmapPaint.alpha = 255
        canvas.restore()
    }

    /**
     * 5 slim rounded bars, 5 dots, or a wave line (16 segments); 2.4 s cycle; at rest 70 % opacity in a fixed uneven
     * shape.
     */
    private fun drawEqualizer(canvas: Canvas, geo: IslandGeometry, style: EqStyle, r: RectF, f: IslandFrame, alpha: Float) {
        if (alpha <= 0f) return
        val level = f.eqLevel
        val phase = (f.now % 2400L) / 2400f * 2f * PI.toFloat()
        val a = alpha * (0.7f + 0.3f * level)
        fill.shader = null
        fill.color = withAlpha(f.colors.eq, a)
        when (style) {
            EqStyle.BARS -> {
                val bw = max(dp(1.5f), r.width() * 0.11f)
                val pitch = (r.width() - bw) / 4f
                for (i in 0 until 5) {
                    val moving = 0.22f + 0.78f * abs(sin(phase * (1f + i * 0.17f) + i * 1.3f))
                    val h = max(bw, r.height() * lerp(REST[i], moving, level))
                    val x = r.left + i * pitch
                    tmp.set(x, r.centerY() - h / 2, x + bw, r.centerY() + h / 2)
                    canvas.drawRoundRect(tmp, bw / 2, bw / 2, fill)
                }
            }
            EqStyle.DOTS -> {
                val pitch = r.width() / 5f
                for (i in 0 until 5) {
                    val moving = 0.25f + 0.75f * abs(sin(phase * (1f + i * 0.17f) + i * 1.3f))
                    val k = lerp(REST[i], moving, level)
                    val rr = pitch * 0.5f * (0.45f + 0.5f * k)
                    // the dots also bob a little while playing
                    val dy = r.height() * 0.22f * level * sin(phase * 2f + i * 1.1f)
                    canvas.drawCircle(r.left + pitch * (i + 0.5f), r.centerY() + dy, rr, fill)
                }
            }
            EqStyle.WAVE -> {
                // a soft line that rolls along, flattening toward its ends
                val n = 16
                val amp = r.height() * 0.36f * lerp(0.7f, 1f, level)
                val shift = if (level > 0f) phase * level else 0f
                wave.reset()
                for (i in 0..n) {
                    val t = i / n.toFloat()
                    val env = sin(PI.toFloat() * t).let { 0.35f + 0.65f * it }
                    val y = r.centerY() - amp * env * sin(t * 3.2f * PI.toFloat() - shift * 1.5f + 0.6f)
                    val x = r.left + r.width() * t
                    if (i == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
                }
                stroke.shader = null
                stroke.maskFilter = null
                stroke.strokeCap = Paint.Cap.ROUND
                stroke.strokeJoin = Paint.Join.ROUND
                stroke.strokeWidth = max(dp(1.6f), r.height() * 0.15f)
                stroke.color = withAlpha(f.colors.eq, a)
                canvas.drawPath(wave, stroke)
                stroke.strokeCap = Paint.Cap.BUTT
                stroke.strokeJoin = Paint.Join.MITER
            }
        }
    }

    private fun drawPillText(canvas: Canvas, geo: IslandGeometry, f: IslandFrame, coverR: RectF, eqR: RectF, hasCover: Boolean, hasEq: Boolean, alpha: Float) {
        val cfg = geo.config
        val p = geo.pill
        val col = f.colors
        val left = if (hasCover) coverR.right + geo.sdp(10f) else p.left + geo.sdp(14f)
        val right = if (hasEq) eqR.left - geo.sdp(8f) else p.right - geo.sdp(14f)
        if (right - left < geo.sdp(10f)) return
        val size = geo.sdp(13f) * DENSITY_SP
        when (cfg.content) {
            PillContent.COVER_TITLE -> marquee(canvas, f.title, left, right, p.centerY(), size, col.text, alpha, f, scroll = f.playing && f.morph == 0f)
            PillContent.COVER_LYRIC, PillContent.LYRIC -> {
                val l = f.lyric
                val center = cfg.content == PillContent.LYRIC
                val showTitle = l == null || f.now < f.titleUntil
                val l0 = if (center) p.left + geo.sdp(14f) else left
                val r0 = p.right - geo.sdp(14f)
                if (showTitle) {
                    val t = if (f.now < f.titleUntil && f.artist.isNotEmpty()) f.titleArtist else f.title
                    marquee(canvas, t, l0, r0, p.centerY(), size, col.text, alpha, f, scroll = true, center = center)
                } else {
                    // lines cross-fade over 150 ms
                    val fade = ((f.now - f.lyricSince) / 150f).coerceIn(0f, 1f)
                    val prev = f.prevLyric
                    if (fade < 1f && prev != null) {
                        lyricLine(canvas, prev, prev.length.toFloat(), l0, r0, p.centerY(), size, col.text, alpha * (1f - fade), f, center, geo, split = true, heavy = true)
                    }
                    lyricLine(canvas, l!!, f.lyricFill, l0, r0, p.centerY(), size, col.text, alpha * (if (prev != null) fade else 1f), f, center, geo, split = true, heavy = true)
                }
            }
            else -> {}
        }
    }

    /** Single-line text; scrolls as a marquee (after 1.2 s, 26 dp/s) when asked and too long, else ellipsised. */
    private fun marquee(canvas: Canvas, s: String, left: Float, right: Float, cy: Float, size: Float, color: Int, alpha: Float, f: IslandFrame, scroll: Boolean, center: Boolean = false) {
        text.typeface = bold
        text.textSize = size
        text.shader = null
        text.color = withAlpha(color, alpha)
        val width = right - left
        val w = text.measureText(s)
        val base = cy - (text.descent() + text.ascent()) / 2
        canvas.save()
        canvas.clipRect(left, cy - size, right, cy + size)
        if (w <= width) {
            canvas.drawText(s, if (center) left + (width - w) / 2 else left, base, text)
        } else if (scroll && f.now > f.marqueeFrom + 1200) {
            val gap = dp(32f)
            val speed = dp(26f) / 1000f
            val off = ((f.now - f.marqueeFrom - 1200) * speed) % (w + gap)
            canvas.drawText(s, left - off, base, text)
            canvas.drawText(s, left - off + w + gap, base, text)
        } else {
            canvas.drawText(ellipsized(s, width), left, base, text)
        }
        canvas.restore()
    }

    /**
     * A lyric line: the line at 50 % with the sung part over it at full opacity (soft 10 dp edge, hard in lite); a line
     * wider than its room slides left while sung; right-to-left lines sit at the right; with "fit around the camera"
     * the line is split at a space so no text sits behind the hole: the beginning that fits left of the hole, the rest
     * right of it (each part slides on its own when too long).
     */
    private fun lyricLine(canvas: Canvas, s: String, filled: Float, left: Float, right: Float, cy: Float, size: Float, color: Int, alpha: Float, f: IslandFrame, center: Boolean, geo: IslandGeometry, split: Boolean, heavy: Boolean) {
        if (alpha <= 0.003f || s.isEmpty()) return
        text.typeface = if (heavy) bold else semi
        text.textSize = size
        val rtl = isRtl(s)
        val base = cy - (text.descent() + text.ascent()) / 2
        val cfg = geo.config
        val hole = f.holeX
        val gap = dp(cfg.cameraGap) + dp(8f)
        if (split && cfg.fitCamera && !rtl && !hole.isNaN() && hole - gap / 2 > left + dp(12f) && hole + gap / 2 < right - dp(12f)) {
            val leftEnd = hole - gap / 2
            val rightStart = hole + gap / 2
            val sp = splitFor(s, leftEnd - left)
            part(canvas, s, 0, sp.aEnd, filled, left, leftEnd, base, cy, size, color, alpha, f.lite)
            part(canvas, s, sp.bStart, s.length, filled - sp.bStart, rightStart, right, base, cy, size, color, alpha, f.lite)
            return
        }
        val width = right - left
        val w = text.measureText(s)
        val progress = filled / s.length
        val x =
            when {
                w > width -> if (rtl) right - w + (w - width) * slide(progress) else left - (w - width) * slide(progress)
                center -> left + (width - w) / 2
                rtl -> right - w
                else -> left
            }
        canvas.save()
        canvas.clipRect(left, cy - size, right, cy + size)
        sweptText(canvas, s, 0, s.length, filled, x, base, color, alpha, f.lite, rtl)
        canvas.restore()
    }

    /** One part of a split line in [l]..[r], left-aligned; slides left while it is sung when it is wider than its room. */
    private fun part(canvas: Canvas, s: String, start: Int, end: Int, filled: Float, l: Float, r: Float, base: Float, cy: Float, size: Float, color: Int, alpha: Float, hard: Boolean) {
        if (end <= start || r - l < 1f) return
        val len = end - start
        val fl = filled.coerceIn(0f, len.toFloat())
        val w = text.measureText(s, start, end)
        val room = r - l
        val x = if (w > room) l - (w - room) * slide(fl / len) else l
        canvas.save()
        canvas.clipRect(l, cy - size, r, cy + size)
        sweptText(canvas, s, start, end, fl, x, base, color, alpha, hard, false)
        canvas.restore()
    }

    /** The slide of a long line: starts at 25 % sung, complete at 85 %, eased. */
    private fun slide(progress: Float): Float {
        val t = ((progress - 0.25f) / 0.6f).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private class Split {
        var src: String? = null
        var room = 0f
        var size = 0f
        var aEnd = 0
        var bStart = 0
    }

    private val splits = arrayOf(Split(), Split(), Split())
    private var splitNext = 0

    /** Where a line is split around the camera (cached: the same line is drawn every frame). */
    private fun splitFor(s: String, room: Float): Split {
        val size = text.textSize
        for (sp in splits) if (sp.room == room && sp.size == size && sp.src == s) return sp
        val sp = splits[splitNext]
        splitNext = (splitNext + 1) % splits.size
        var aEnd = -1
        if (text.measureText(s) <= room) {
            aEnd = s.length
        } else {
            // the longest beginning, cut at a space, that fits left of the hole
            var i = s.indexOf(' ')
            while (i > 0) {
                if (text.measureText(s, 0, i) <= room) aEnd = i else break
                i = s.indexOf(' ', i + 1)
            }
            // the first word is already too long: it stays on the left and slides there
            if (aEnd < 0) aEnd = s.indexOf(' ').let { if (it > 0) it else s.length }
        }
        var b = aEnd
        while (b < s.length && s[b] == ' ') b++
        sp.src = s
        sp.room = room
        sp.size = size
        sp.aEnd = aEnd
        sp.bStart = b
        return sp
    }

    private var sweepShader: LinearGradient? = null
    private var sweepKey = 0L

    /** Draws s[start, end) at [x]: the first [filled] characters in full colour, the rest at 50 %, in one pass. */
    private fun sweptText(canvas: Canvas, s: String, start: Int, end: Int, filled: Float, x: Float, base: Float, color: Int, alpha: Float, hard: Boolean, rtl: Boolean) {
        if (end <= start) return
        val full = withAlpha(color, alpha)
        val dim = withAlpha(color, alpha * 0.5f)
        val len = end - start
        val k = filled.toInt().coerceIn(0, len)
        val pre = text.measureText(s, start, start + k)
        val next = if (k < len) text.measureText(s, start + k, start + k + 1) else 0f
        val fx = pre + next * (filled - k).coerceIn(0f, 1f)
        val total = text.measureText(s, start, end)
        val edge = if (hard) dp(0.5f) else dp(10f)
        var at = if (rtl) x + total - fx else x + fx
        // nothing sung yet / everything sung: keep the soft edge out of the text
        if (filled <= 0f) at += if (rtl) edge else -edge
        if (filled >= len) at += if (rtl) -edge else edge
        val key = (full.toLong() shl 32) or (dim.toLong() and 0xffffffffL) xor (if (rtl) 1L else 0L) xor (edge.toLong() shl 8)
        if (sweepShader == null || sweepKey != key) {
            sweepShader = LinearGradient(0f, 0f, edge, 0f, if (rtl) dim else full, if (rtl) full else dim, Shader.TileMode.CLAMP)
            sweepKey = key
        }
        matrix.setTranslate(at - edge / 2, 0f)
        sweepShader!!.setLocalMatrix(matrix)
        text.color = Color.WHITE
        text.shader = sweepShader
        canvas.drawText(s, start, end, x, base, text)
        text.shader = null
    }

    private fun isRtl(s: String): Boolean {
        for (ch in s) {
            val d = Character.getDirectionality(ch)
            if (d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC) return true
            if (d == Character.DIRECTIONALITY_LEFT_TO_RIGHT) return false
        }
        return false
    }

    // ---- shortened texts (cached) -------------------------------------------------------------------------------------

    private class Fit {
        var src: String? = null
        var width = 0
        var size = 0f
        var face: Typeface? = null
        var out = ""
    }

    private val fits = Array(12) { Fit() }
    private var fitNext = 0

    /** [s] shortened with "…" to [width] in the current text paint; the same answer is reused frame after frame. */
    private fun ellipsized(s: String, width: Float): String {
        val w = width.toInt()
        val size = text.textSize
        val face = text.typeface
        for (f in fits) if (f.width == w && f.size == size && f.face === face && f.src == s) return f.out
        val out = if (text.measureText(s) <= w) s else TextUtils.ellipsize(s, text, w.toFloat(), TextUtils.TruncateAt.END).toString()
        val f = fits[fitNext]
        fitNext = (fitNext + 1) % fits.size
        f.src = s
        f.width = w
        f.size = size
        f.face = face
        f.out = out
        return out
    }

    // ---- open card -----------------------------------------------------------------------------------------------

    private fun drawCard(canvas: Canvas, geo: IslandGeometry, f: IslandFrame, c: RectF, cover: RectF, a: Float) {
        val cfg = geo.config
        val col = f.colors
        val ts = cfg.textSize / 100f
        val textLeft = cover.right + geo.sdp(12f)
        val textRight = c.right - geo.cardPadX - geo.sdp(30f)
        hitInfo.set(c.left, c.top, textRight, cover.bottom)
        val titleSize = geo.sdp(16f) * ts * DENSITY_SP
        val artistSize = geo.sdp(13f) * ts * DENSITY_SP
        val lyricSize = geo.sdp(12f) * ts * DENSITY_SP
        // a lyric line in the header only when three text lines fit beside the cover
        val headerLyric = cfg.showLyrics && f.lyric != null && cover.height() >= geo.sdp(if (cfg.showArtist) 50.5f else 34f) * ts
        val lines = 1 + (if (cfg.showArtist) 1 else 0) + (if (headerLyric) 1 else 0)
        val lineGap = geo.sdp(2f)
        val blockH = titleSize * 1.2f + (if (cfg.showArtist) artistSize * 1.25f else 0f) + (if (headerLyric) lyricSize * 1.3f else 0f) + lineGap * (lines - 1)
        var y = cover.centerY() - blockH / 2
        val room = max(1f, textRight - textLeft)
        text.shader = null
        text.typeface = bold
        text.textSize = titleSize
        text.color = withAlpha(col.text, a)
        canvas.drawText(ellipsized(f.title, room), textLeft, y - text.ascent(), text)
        y += titleSize * 1.2f + lineGap
        if (cfg.showArtist) {
            text.typeface = regular
            text.textSize = artistSize
            text.color = withAlpha(col.text, a * 0.65f)
            canvas.drawText(ellipsized(f.artist, room), textLeft, y - text.ascent(), text)
            y += artistSize * 1.25f + lineGap
        }
        if (headerLyric) {
            // lines cross-fade over 140 ms
            val fade = ((f.now - f.lyricSince) / 140f).coerceIn(0f, 1f)
            val prev = f.prevLyric
            val ly = y + lyricSize * 0.65f
            if (fade < 1f && prev != null) lyricLine(canvas, prev, prev.length.toFloat(), textLeft, textRight, ly, lyricSize, col.text, a * (1f - fade), f, false, geo, split = false, heavy = false)
            lyricLine(canvas, f.lyric!!, f.lyricFill, textLeft, textRight, ly, lyricSize, col.text, a * (if (prev != null) fade else 1f), f, false, geo, split = false, heavy = false)
        }
        val page = f.lyricPage.coerceIn(0f, 1f)
        val areaTop = cover.bottom
        // the player page: progress and buttons
        if (page < 1f) {
            val pa = a * (1f - page)
            var top = areaTop
            if (geo.progressBlock > 0f) {
                drawProgress(canvas, geo, f, c.left + geo.cardPadX, top + geo.sdp(10f), c.right - geo.cardPadX, geo.sdp(18f), pa)
                top += geo.progressBlock
            } else {
                hitProgress.setEmpty()
            }
            if (geo.buttonsBlock > 0f) {
                drawButtons(canvas, geo, f, top + geo.sdp(22f), pa, compact = false, c = c)
            } else {
                hitPrev.setEmpty()
                hitPlay.setEmpty()
                hitNext.setEmpty()
                hitLyrics.setEmpty()
            }
        }
        if (page > 0f) {
            pageArea.set(c.left + geo.cardPadX, areaTop + geo.sdp(2f), c.right - geo.cardPadX, c.top + geo.cardH - geo.sdp(8f))
            drawLyricPage(canvas, geo, f, pageArea, a * page)
        }
    }

    private fun drawRow(canvas: Canvas, geo: IslandGeometry, f: IslandFrame, c: RectF, cover: RectF, a: Float) {
        val cfg = geo.config
        val col = f.colors
        val ts = cfg.textSize / 100f
        val buttonsW = if (cfg.showButtons) geo.sdp(36f) * 3 + geo.sdp(4f) else 0f
        val textLeft = cover.right + geo.sdp(10f)
        val textRight = c.right - geo.cardPadX - buttonsW - geo.sdp(8f) - (if (!cfg.showButtons) geo.sdp(30f) else 0f)
        hitInfo.set(c.left, c.top, textRight, c.bottom)
        val titleSize = geo.sdp(15f) * ts * DENSITY_SP
        val artistSize = geo.sdp(12.5f) * ts * DENSITY_SP
        val blockH = titleSize * 1.2f + if (cfg.showArtist) artistSize * 1.25f else 0f
        var y = cover.centerY() - blockH / 2
        val room = max(1f, textRight - textLeft)
        text.shader = null
        text.typeface = bold
        text.textSize = titleSize
        text.color = withAlpha(col.text, a)
        canvas.drawText(ellipsized(f.title, room), textLeft, y - text.ascent(), text)
        y += titleSize * 1.2f
        if (cfg.showArtist) {
            text.typeface = regular
            text.textSize = artistSize
            text.color = withAlpha(col.text, a * 0.65f)
            canvas.drawText(ellipsized(f.artist, room), textLeft, y - text.ascent(), text)
        }
        hitProgress.setEmpty()
        hitLyrics.setEmpty()
        if (cfg.showButtons) {
            drawButtons(canvas, geo, f, cover.centerY(), a, compact = true, c = c, rowCx = c.right - geo.cardPadX - buttonsW / 2)
        } else {
            hitPrev.setEmpty()
            hitPlay.setEmpty()
            hitNext.setEmpty()
        }
    }

    private var elapsedSec = Long.MIN_VALUE
    private var elapsedText = ""
    private var remainSec = Long.MIN_VALUE
    private var remainText = ""

    /** Elapsed, a thin bar (7 dp with a thumb while touched) and "-remaining"; disabled at 40 % without a length. */
    private fun drawProgress(canvas: Canvas, geo: IslandGeometry, f: IslandFrame, left: Float, top: Float, right: Float, h: Float, a: Float) {
        val col = f.colors
        val known = f.durationMs > 0
        val aa = if (known) a else a * 0.4f
        val text = timeText
        text.textSize = geo.sdp(11f) * DENSITY_SP
        val p = f.scrub ?: if (known) (f.positionMs.toFloat() / f.durationMs).coerceIn(0f, 1f) else 0f
        val shown = if (known) (p * f.durationMs).toLong() else f.positionMs
        val es = shown / 1000
        if (es != elapsedSec) {
            elapsedSec = es
            elapsedText = time(shown)
        }
        val rs = if (known) (f.durationMs - shown + 999) / 1000 else -1
        if (rs != remainSec) {
            remainSec = rs
            remainText = if (known) "-" + time(rs * 1000) else "--:--"
        }
        text.color = withAlpha(col.text, aa * 0.75f)
        val cy = top + h / 2
        val base = cy - (text.descent() + text.ascent()) / 2
        canvas.drawText(elapsedText, left, base, text)
        val rw = text.measureText(remainText)
        canvas.drawText(remainText, right - rw, base, text)
        // both times sit in boxes of the same width, so the bar is centred in the card
        val box = max(geo.sdp(44f), max(rw, text.measureText(elapsedText)) + geo.sdp(6f))
        val bl = left + box + geo.sdp(5f)
        val br = right - box - geo.sdp(5f)
        if (br - bl < geo.sdp(8f)) {
            hitProgress.setEmpty()
            return
        }
        hitProgress.set(bl - geo.sdp(6f), top - geo.sdp(6f), br + geo.sdp(6f), top + h + geo.sdp(6f))
        val touched = f.scrub != null
        val th = if (touched) geo.sdp(7f) else geo.sdp(4f)
        fill.shader = null
        fill.color = withAlpha(col.text, aa * 0.2f)
        tmp.set(bl, cy - th / 2, br, cy + th / 2)
        canvas.drawRoundRect(tmp, th / 2, th / 2, fill)
        val accentFill = geo.config.accentColor != 0 || geo.config.style == IslandStyle.COVER
        fill.color = if (accentFill) withAlpha(col.accent, aa) else withAlpha(col.text, aa * 0.92f)
        tmp.set(bl, cy - th / 2, bl + (br - bl) * p, cy + th / 2)
        if (tmp.width() > 0.5f) canvas.drawRoundRect(tmp, th / 2, th / 2, fill)
        if (touched) {
            fill.color = withAlpha(col.text, aa)
            canvas.drawCircle(bl + (br - bl) * p, cy, geo.sdp(6.5f), fill)
        }
    }

    /**
     * Previous, play/pause and next. Card layout: 40 dp cells 30 dp apart (centred, moved left only when the Lyrics
     * button at the right end needs the room), icons 30 dp and 34 dp. Row layout: 36 dp cells 2 dp apart.
     */
    private fun drawButtons(canvas: Canvas, geo: IslandGeometry, f: IslandFrame, cy: Float, a: Float, compact: Boolean, c: RectF, rowCx: Float = 0f) {
        val col = f.colors
        val cell = if (compact) geo.sdp(36f) else geo.sdp(40f)
        val icon = if (compact) geo.sdp(24f) else geo.sdp(30f)
        val playIcon = if (compact) geo.sdp(28f) else geo.sdp(34f)
        val lyrics = !compact && f.lyricsAvailable && geo.lyricPageSpace >= geo.sdp(50f)
        val lx = c.right - geo.cardPadX - geo.sdp(18f)
        val gap: Float
        val cx: Float
        if (compact) {
            gap = geo.sdp(2f)
            cx = rowCx
        } else {
            val leftLimit = c.left + geo.cardPadX
            val rightLimit = if (lyrics) lx - geo.sdp(20f) - geo.sdp(4f) else c.right - geo.cardPadX
            gap = min(geo.sdp(30f), max(geo.sdp(4f), (rightLimit - leftLimit - cell * 3f) / 2f))
            val half = cell * 1.5f + gap
            cx = c.centerX().coerceAtMost(rightLimit - half).coerceAtLeast(leftLimit + half)
        }
        val step = cell + gap
        val prevC = cx - step
        val nextC = cx + step
        val hit = max(cell / 2f, geo.sdp(22f))
        hitPrev.set(prevC - hit, cy - hit, prevC + hit, cy + hit)
        hitPlay.set(cx - hit, cy - hit, cx + hit, cy + hit)
        hitNext.set(nextC - hit, cy - hit, nextC + hit, cy + hit)
        val outline = geo.config.buttons == ButtonStyle.OUTLINE
        val full = withAlpha(col.text, a)
        drawIcon(canvas, Glyph.PREV, prevC, cy, icon * scaleFor(f, 0), full, outline)
        drawIcon(canvas, if (f.playing) Glyph.PAUSE else Glyph.PLAY, cx, cy, playIcon * scaleFor(f, 1), full, outline)
        drawIcon(canvas, Glyph.NEXT, nextC, cy, icon * scaleFor(f, 2), if (f.hasNext) full else withAlpha(col.text, a * 0.35f), outline)
        if (lyrics) {
            hitLyrics.set(lx - geo.sdp(20f), cy - hit, lx + geo.sdp(20f), cy + hit)
            drawIcon(canvas, Glyph.LYRICS, lx, cy, geo.sdp(24f) * scaleFor(f, 3), withAlpha(col.text, a * (if (f.lyricPage > 0.5f) 1f else 0.62f)), outline = true)
        } else {
            hitLyrics.setEmpty()
        }
    }

    private fun scaleFor(f: IslandFrame, i: Int) = if (f.pressedButton == i) f.pressScale else 1f

    /** Up to 2 lines above and 2 below the sung one, sliding on a spring; neighbours shrink up to 20 % and fade. */
    private fun drawLyricPage(canvas: Canvas, geo: IslandGeometry, f: IslandFrame, area: RectF, a: Float) {
        val col = f.colors
        canvas.save()
        canvas.clipRect(area)
        val size = geo.sdp(15f) * DENSITY_SP
        val step = geo.sdp(22f)
        text.typeface = bold
        text.shader = null
        val status = f.pageStatus
        if (status != null) {
            text.textSize = size
            text.color = withAlpha(col.text, a * 0.7f)
            val w = text.measureText(status)
            canvas.drawText(status, area.centerX() - w / 2, area.centerY() - (text.descent() + text.ascent()) / 2, text)
            canvas.restore()
            return
        }
        for (k in 0 until 5) {
            val s = f.pageLines[k] ?: continue
            val d = (k - 2) + f.pageShift
            val dist = abs(d)
            val sc = 1f - 0.2f * dist.coerceAtMost(1f)
            val la = a * (1f - 0.35f * dist).coerceIn(0f, 1f)
            if (la <= 0f) continue
            text.textSize = size * sc
            val cy = area.centerY() + d * step
            val shortened = ellipsized(s, area.width())
            val w = text.measureText(shortened)
            val base = cy - (text.descent() + text.ascent()) / 2
            if (k == 2) {
                sweptText(canvas, shortened, 0, shortened.length, f.lyricFill.coerceAtMost(shortened.length.toFloat()), area.centerX() - w / 2, base, col.text, la, f.lite, false)
            } else {
                text.color = withAlpha(col.text, la * 0.55f)
                canvas.drawText(shortened, area.centerX() - w / 2, base, text)
            }
        }
        canvas.restore()
    }

    private enum class Glyph { PLAY, PAUSE, PREV, NEXT, LYRICS }

    /**
     * The island's own transport icons (the same in every style): rounded play, two pause bars, skip previous / next
     * (a bar and a triangle) and a speech bubble with lines for the lyrics. A 24-unit grid around the centre.
     */
    private fun drawIcon(canvas: Canvas, g: Glyph, cx: Float, cy: Float, size: Float, color: Int, outline: Boolean) {
        val u = size / 24f
        val p = glyph
        p.reset()
        fun tri(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float) {
            p.moveTo(cx + x0 * u, cy + y0 * u)
            p.lineTo(cx + x1 * u, cy + y1 * u)
            p.lineTo(cx + x2 * u, cy + y2 * u)
            p.close()
        }
        fun bar(l: Float, t: Float, r: Float, b: Float, rad: Float) {
            p.addRoundRect(cx + l * u, cy + t * u, cx + r * u, cy + b * u, rad * u, rad * u, Path.Direction.CW)
        }
        when (g) {
            Glyph.PLAY -> tri(-4.6f, -7.2f, 7.4f, 0f, -4.6f, 7.2f)
            Glyph.PAUSE -> {
                bar(-6.2f, -7f, -2.2f, 7f, 1.4f)
                bar(2.2f, -7f, 6.2f, 7f, 1.4f)
            }
            Glyph.PREV -> {
                bar(-6.6f, -6f, -4.4f, 6f, 1.1f)
                tri(6.2f, -6.2f, -2.8f, 0f, 6.2f, 6.2f)
            }
            Glyph.NEXT -> {
                tri(-6.2f, -6.2f, 2.8f, 0f, -6.2f, 6.2f)
                bar(4.4f, -6f, 6.6f, 6f, 1.1f)
            }
            Glyph.LYRICS -> {
                // a rounded bubble with its tail at the bottom left, and two lines of text inside
                val l = -8.6f
                val t = -7.6f
                val r = 8.6f
                val b = 5.4f
                val rad = 2.8f
                p.moveTo(cx + (l + rad) * u, cy + t * u)
                p.lineTo(cx + (r - rad) * u, cy + t * u)
                p.quadTo(cx + r * u, cy + t * u, cx + r * u, cy + (t + rad) * u)
                p.lineTo(cx + r * u, cy + (b - rad) * u)
                p.quadTo(cx + r * u, cy + b * u, cx + (r - rad) * u, cy + b * u)
                p.lineTo(cx - 1.6f * u, cy + b * u)
                p.lineTo(cx - 5.4f * u, cy + 9f * u)
                p.lineTo(cx - 5.4f * u, cy + b * u)
                p.lineTo(cx + (l + rad) * u, cy + b * u)
                p.quadTo(cx + l * u, cy + b * u, cx + l * u, cy + (b - rad) * u)
                p.lineTo(cx + l * u, cy + (t + rad) * u)
                p.quadTo(cx + l * u, cy + t * u, cx + (l + rad) * u, cy + t * u)
                p.close()
                p.moveTo(cx - 4.6f * u, cy - 3.2f * u)
                p.lineTo(cx + 4.6f * u, cy - 3.2f * u)
                p.moveTo(cx - 4.6f * u, cy + 0.8f * u)
                p.lineTo(cx + 1.6f * u, cy + 0.8f * u)
                stroke.shader = null
                stroke.maskFilter = null
                stroke.strokeCap = Paint.Cap.ROUND
                stroke.strokeJoin = Paint.Join.ROUND
                stroke.strokeWidth = 1.8f * u
                stroke.color = color
                canvas.drawPath(p, stroke)
                stroke.strokeCap = Paint.Cap.BUTT
                stroke.strokeJoin = Paint.Join.MITER
                return
            }
        }
        stroke.shader = null
        stroke.maskFilter = null
        stroke.strokeJoin = Paint.Join.ROUND
        stroke.color = color
        if (outline) {
            stroke.strokeWidth = 1.7f * u
            canvas.drawPath(p, stroke)
        } else {
            // filled, with the corners rounded by a thin round-joined outline of the same colour
            glyphPaint.color = color
            canvas.drawPath(p, glyphPaint)
            stroke.strokeWidth = 1.2f * u
            canvas.drawPath(p, stroke)
        }
        stroke.strokeJoin = Paint.Join.MITER
    }

    private fun time(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val m = s / 60
        val sec = s % 60
        return if (m >= 60) "${m / 60}:${pad(m % 60)}:${pad(sec)}" else "$m:${pad(sec)}"
    }

    private fun pad(v: Long) = if (v < 10) "0$v" else v.toString()

    companion object {
        private val REST = floatArrayOf(0.45f, 0.8f, 0.6f, 0.95f, 0.5f)
        private val GLOW_RINGS = floatArrayOf(0.55f, 0.28f, 0.12f)

        /** Shares of the shadow strength for the stacked rings used without GPU blur (Android 8). */
        private val SHADOW_STEPS = floatArrayOf(0.22f, 0.16f, 0.1f, 0.06f, 0.03f)

        /** Text sizes are given in sp; the island follows the dp scale (font scale is ignored to keep the shape). */
        const val DENSITY_SP = 1f

        fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

        fun withAlpha(c: Int, a: Float): Int = Color.argb((Color.alpha(c) * a.coerceIn(0f, 1f)).toInt(), Color.red(c), Color.green(c), Color.blue(c))

        private fun white(a: Float): Int = Color.argb((255 * a.coerceIn(0f, 1f)).toInt(), 255, 255, 255)
    }
}
