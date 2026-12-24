package com.auvalys.music.feature.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.content.ContextCompat
import com.auvalys.music.R
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Draws the widget pictures on the CPU: the liquid-glass or solid background pane, the shaped cover and the idle
 * placeholder. Everything is plain pixel and [Canvas] work, so it looks the same on Android 8 to 16 (RemoteViews cannot
 * blur, and Android 8-11 has no RenderEffect at all).
 *
 * The glass is a real lens: every pixel near the rim knows its distance to the edge and the edge's direction (from the
 * rounded rectangle's distance field), samples a lightly blurred copy of the picture further inside (so the content near
 * the edge looks magnified and bent, like the thick rim of a glass pane) and is lit by a light from the upper left, which
 * makes the upper-left and lower-right rims shine.
 */
object WidgetPainter {
    /** Background bitmaps never exceed this size on their long side; covers are kept at most [COVER_MAX]. */
    const val BG_MAX = 900
    const val COVER_MAX = 256

    class Pane(val bitmap: Bitmap, val darkText: Boolean)

    /**
     * The pane behind the widget's content. [wDp] x [hDp] is the widget size, [density] the screen's px per dp.
     * [cover] is the song's cover (or null), [accent] the colour from the cover or the user's swatch.
     */
    fun pane(
        wDp: Float,
        hDp: Float,
        density: Float,
        o: WidgetOptions,
        cover: Bitmap?,
        accent: Int,
    ): Pane {
        val fullW = wDp * density
        val fullH = hDp * density
        val scale = min(1f, BG_MAX / max(fullW, fullH))
        val w = max(8, (fullW * scale).roundToInt())
        val h = max(8, (fullH * scale).roundToInt())
        val dp = density * scale
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val radius = cornerRadiusDp(o, wDp, hDp) * dp
        when (o.style) {
            WidgetOptions.Style.GLASS -> glass(bmp, radius, dp, o, if (o.accent == null) cover else null, o.accent ?: accent)
            WidgetOptions.Style.CLEAR_GLASS -> clearGlass(bmp, radius, dp, o)
            WidgetOptions.Style.DARK -> solid(bmp, radius, dp, o, Color.rgb(0x14, 0x16, 0x1A), null, light = false)
            WidgetOptions.Style.LIGHT -> solid(bmp, radius, dp, o, Color.rgb(0xF4, 0xF1, 0xF8), null, light = true)
            WidgetOptions.Style.COVER_COLOR -> solid(bmp, radius, dp, o, o.accent ?: accent, o.accent ?: accent, light = false)
        }
        return Pane(bmp, darkText = o.style == WidgetOptions.Style.LIGHT)
    }

    fun cornerRadiusDp(o: WidgetOptions, wDp: Float, hDp: Float): Float = min(4f + 36f * o.corners / 100f, min(wDp, hDp) / 2f)

    /** A plain dark pane used when anything else fails (never the launcher's grey tile). */
    fun fallbackPane(wDp: Float, hDp: Float, density: Float): Bitmap {
        val scale = min(1f, 400f / max(wDp * density, hDp * density))
        val w = max(8, (wDp * density * scale).roundToInt())
        val h = max(8, (hDp * density * scale).roundToInt())
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val r = 18f * density * scale
        Canvas(bmp).drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x14, 0x16, 0x1A) })
        return bmp
    }

    // ---- Glass ----------------------------------------------------------------------------------------------------

    private fun glass(out: Bitmap, radius: Float, dp: Float, o: WidgetOptions, cover: Bitmap?, tint: Int) {
        val w = out.width
        val h = out.height
        val t = o.thickness / 100f
        val shine = o.shine / 100f
        // 1. the picture behind the glass: the cover, or a wash of the accent with two soft blobs
        val picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pc = Canvas(picture)
        if (cover != null) drawCrop(pc, cover, w, h) else wash(pc, w, h, tint)
        val frost = if (cover != null) o.frost / 100f else 0.4f
        val saturate = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.5f) }) }

        // the frosted body: heavily blurred and saturated
        val blurred = blur(picture, (1.5f + 12.5f * frost) * dp)
        val brightness = meanLuminance(blurred)
        val body = IntArray(w * h)
        fullSize(blurred, w, h, saturate).let { b ->
            b.getPixels(body, 0, w, 0, 0, w, h)
            b.recycle()
        }
        if (blurred !== picture) blurred.recycle()

        // the copy the lens bends: only lightly blurred, so the rim shows the picture sharper than the body
        val lensWidth = (4f + 16f * t) * dp
        val lens = IntArray(w * h)
        val light = blur(picture, 1.2f * dp)
        fullSize(light, w, h, saturate).let { b ->
            b.getPixels(lens, 0, w, 0, 0, w, h)
            b.recycle()
        }
        if (light !== picture) light.recycle()
        picture.recycle()

        // 2. per pixel: lens, veil (keeps white text readable) and the rim light
        val veil = 0.10f + 0.32f * brightness
        val maxShift = lensWidth * (0.30f + 0.45f * t)
        val glow = 0.10f + 0.42f * shine
        val edgeLine = (0.9f + 1.4f * t) * dp
        val lineAlpha = 0.30f + 0.6f * shine
        val px = IntArray(w * h)
        val field = Field(w, h, radius, max(radius, lensWidth + 2f))
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                field.at(x + 0.5f, y + 0.5f)
                val cov = (0.5f - field.sdf).coerceIn(0f, 1f)
                if (cov <= 0f) {
                    px[i] = 0
                    continue
                }
                val c = body[i]
                var r = ((c shr 16) and 0xFF).toFloat()
                var g = ((c shr 8) and 0xFF).toFloat()
                var b = (c and 0xFF).toFloat()
                val depth = -field.sdf
                if (depth < lensWidth) {
                    val k = 1f - depth / lensWidth
                    val shift = maxShift * k * k
                    // red bends a little more than blue: a hint of dispersion at the very edge
                    val sr = sample(lens, w, h, x + 0.5f - field.nx * shift * 1.07f, y + 0.5f - field.ny * shift * 1.07f)
                    val sg = sample(lens, w, h, x + 0.5f - field.nx * shift, y + 0.5f - field.ny * shift)
                    val sb = sample(lens, w, h, x + 0.5f - field.nx * shift * 0.93f, y + 0.5f - field.ny * shift * 0.93f)
                    val m = smooth(k) * 0.94f
                    r += (((sr shr 16) and 0xFF) - r) * m
                    g += (((sg shr 8) and 0xFF) - g) * m
                    b += ((sb and 0xFF) - b) * m
                }
                r *= 1f - veil
                g *= 1f - veil
                b *= 1f - veil
                if (depth < lensWidth) {
                    // light from the upper left: rims facing it (and the opposite, lower-right rims) shine
                    val facing = abs(-field.nx - field.ny) * 0.7071f
                    val k = 1f - depth / lensWidth
                    var a = glow * k * k * (0.3f + 0.7f * facing)
                    if (depth < edgeLine) a += lineAlpha * (1f - depth / edgeLine) * (0.5f + 0.5f * facing)
                    a = a.coerceAtMost(0.92f)
                    r += (255f - r) * a
                    g += (255f - g) * a
                    b += (255f - b) * a
                }
                px[i] = argb(cov, r, g, b)
            }
        }
        out.setPixels(px, 0, w, 0, 0, w, h)

        // 3. a faint sheen from the top and the crisp hairline of the rim
        val c = Canvas(out)
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val clip = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
        c.save()
        c.clipPath(clip)
        sheen(c, rect, shine * 0.10f)
        c.restore()
        hairline(c, rect, radius, dp, shine, dark = false)
    }

    private fun clearGlass(out: Bitmap, radius: Float, dp: Float, o: WidgetOptions) {
        // no picture: the wallpaper shows through; opacity sets how frosted the pane looks
        val w = out.width
        val h = out.height
        val f = (o.opacity - 30) / 70f
        val t = o.thickness / 100f
        val shine = o.shine / 100f
        val darkA = 0.08f + 0.22f * f
        val whiteA = 0.04f + 0.16f * f
        // black then white over nothing
        val baseA = whiteA + darkA * (1f - whiteA)
        val baseC = 255f * whiteA / baseA
        val band = (4f + 16f * t) * dp
        val glow = 0.10f + 0.45f * shine
        val edgeLine = (0.9f + 1.4f * t) * dp
        val lineAlpha = 0.25f + 0.6f * shine
        val px = IntArray(w * h)
        val field = Field(w, h, radius, max(radius, band + 2f))
        for (y in 0 until h) {
            for (x in 0 until w) {
                field.at(x + 0.5f, y + 0.5f)
                val cov = (0.5f - field.sdf).coerceIn(0f, 1f)
                if (cov <= 0f) continue
                var a = baseA
                var col = baseC
                val depth = -field.sdf
                if (depth < band) {
                    val facing = abs(-field.nx - field.ny) * 0.7071f
                    val k = 1f - depth / band
                    var g = glow * k * k * (0.3f + 0.7f * facing)
                    if (depth < edgeLine) g += lineAlpha * (1f - depth / edgeLine) * (0.5f + 0.5f * facing)
                    g = g.coerceAtMost(0.9f)
                    val na = g + a * (1f - g)
                    col = (255f * g + col * a * (1f - g)) / na
                    a = na
                }
                px[y * w + x] = Color.argb((a * cov * 255f).roundToInt().coerceIn(0, 255), col.roundToInt().coerceIn(0, 255), col.roundToInt().coerceIn(0, 255), col.roundToInt().coerceIn(0, 255))
            }
        }
        out.setPixels(px, 0, w, 0, 0, w, h)
        val c = Canvas(out)
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        c.save()
        c.clipPath(Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) })
        sheen(c, rect, shine * 0.12f)
        c.restore()
        hairline(c, rect, radius, dp, shine, dark = false)
    }

    /** The crisp rim: brightest top-left and bottom-right, and an inner hairline that gives it depth. */
    private fun hairline(c: Canvas, rect: RectF, radius: Float, dp: Float, shine: Float, dark: Boolean) {
        val width = 0.9f * dp
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = width
            shader =
                LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    intArrayOf(
                        Color.argb((255 * (0.35f + 0.6f * shine)).roundToInt(), 255, 255, 255),
                        Color.argb((255 * 0.12f).roundToInt(), 255, 255, 255),
                        Color.argb((255 * 0.05f).roundToInt(), 255, 255, 255),
                        Color.argb((255 * 0.12f).roundToInt(), 255, 255, 255),
                        Color.argb((255 * (0.25f + 0.5f * shine)).roundToInt(), 255, 255, 255),
                    ),
                    floatArrayOf(0f, 0.3f, 0.5f, 0.7f, 1f),
                    Shader.TileMode.CLAMP,
                )
        }
        val r = RectF(rect).apply { inset(width / 2f, width / 2f) }
        c.drawRoundRect(r, max(0f, radius - width / 2f), max(0f, radius - width / 2f), p)
        val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.6f * dp
            color = if (dark) Color.argb(26, 0, 0, 0) else Color.argb((255 * (0.04f + 0.06f * shine)).roundToInt(), 255, 255, 255)
        }
        val inset = width + 1.4f * dp
        val ir = RectF(rect).apply { inset(inset, inset) }
        c.drawRoundRect(ir, max(0f, radius - inset), max(0f, radius - inset), inner)
    }

    private fun sheen(c: Canvas, rect: RectF, alpha: Float) {
        if (alpha <= 0f) return
        val p = Paint().apply {
            shader = LinearGradient(0f, rect.top, 0f, rect.top + rect.height() * 0.5f, Color.argb((alpha * 255).roundToInt(), 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        c.drawRect(rect, p)
    }

    // ---- Solid styles (Dark, Light, Cover colour) --------------------------------------------------------------------

    private fun solid(out: Bitmap, radius: Float, dp: Float, o: WidgetOptions, base: Int, gradientOf: Int?, light: Boolean) {
        val c = Canvas(out)
        val rect = RectF(0f, 0f, out.width.toFloat(), out.height.toFloat())
        val clip = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
        c.save()
        c.clipPath(clip)
        val alpha = (o.opacity / 100f * 255).roundToInt()
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        if (gradientOf != null) {
            fill.shader =
                LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    withAlpha(lighten(gradientOf, 0.18f), alpha),
                    withAlpha(darken(gradientOf, 0.55f), alpha),
                    Shader.TileMode.CLAMP,
                )
        } else {
            fill.color = withAlpha(base, alpha)
        }
        c.drawRect(rect, fill)
        val shine = o.shine / 100f
        val t = o.thickness / 100f
        // top sheen
        c.drawRect(
            rect,
            Paint().apply {
                shader = LinearGradient(0f, rect.top, 0f, rect.top + rect.height() * 0.45f, Color.argb((255 * shine * (if (light) 0.35f else 0.16f)).roundToInt(), 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            },
        )
        // glint near the top-left corner
        val gx = rect.left + rect.width() * 0.18f
        val gy = rect.top + rect.height() * 0.12f
        val gr = max(4f, rect.height() * 0.45f)
        c.drawCircle(gx, gy, gr, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(gx, gy, gr, Color.argb((255 * shine * 0.20f).roundToInt(), 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        })
        // bottom shade
        c.drawRect(
            rect,
            Paint().apply {
                shader = LinearGradient(0f, rect.top + rect.height() * 0.55f, 0f, rect.bottom, Color.TRANSPARENT, Color.argb((255 * (if (light) 0.07f else 0.20f)).roundToInt(), 0, 0, 0), Shader.TileMode.CLAMP)
            },
        )
        c.restore()

        // bevel band: lit where the rim faces the light (upper left), shaded on the far side, as wide as the thickness
        bevel(out, radius, (1.5f + 8f * t) * dp, lightA = 0.05f + 0.20f * shine, darkA = if (light) 0.07f else 0.20f)

        // rim
        val rimW = 1f * dp
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = rimW
            color = if (light) Color.argb(30, 0, 0, 0) else Color.argb((255 * (0.10f + 0.22f * shine)).roundToInt(), 255, 255, 255)
        }
        val rr = RectF(rect).apply { inset(rimW / 2f, rimW / 2f) }
        c.drawRoundRect(rr, radius, radius, rim)
        // inner line
        val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.7f * dp
            color = if (light) Color.argb(40, 255, 255, 255) else Color.argb(18, 255, 255, 255)
        }
        val ir = RectF(rect).apply { inset(2.2f * dp, 2.2f * dp) }
        c.drawRoundRect(ir, max(0f, radius - 2.2f * dp), max(0f, radius - 2.2f * dp), inner)
        // specular top line, fading out toward the corners
        val y = rect.top + 1.3f * dp
        val x0 = rect.left + radius * 0.8f
        val x1 = rect.right - radius * 0.8f
        if (x1 > x0) {
            val spec = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                strokeWidth = 1f * dp
                strokeCap = Paint.Cap.ROUND
                shader =
                    LinearGradient(
                        x0, y, x1, y,
                        intArrayOf(Color.TRANSPARENT, Color.argb((255 * (0.15f + 0.45f * shine)).roundToInt(), 255, 255, 255), Color.TRANSPARENT),
                        floatArrayOf(0f, 0.35f, 1f),
                        Shader.TileMode.CLAMP,
                    )
            }
            c.drawLine(x0, y, x1, y, spec)
        }
    }

    /** Lights the rim band of an already drawn pane: white where the edge faces up-left, black where it faces away. */
    private fun bevel(bmp: Bitmap, radius: Float, band: Float, lightA: Float, darkA: Float) {
        if (band < 0.5f) return
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val field = Field(w, h, radius, max(radius, band + 2f))
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val c = px[i]
                val a = c ushr 24
                if (a == 0) continue
                field.at(x + 0.5f, y + 0.5f)
                val depth = -field.sdf
                if (depth >= band || depth < -0.5f) continue
                val k = (1f - depth / band).coerceIn(0f, 1f)
                val f = (-field.nx - field.ny) * 0.7071f
                var r = ((c shr 16) and 0xFF).toFloat()
                var g = ((c shr 8) and 0xFF).toFloat()
                var b = (c and 0xFF).toFloat()
                if (f > 0f) {
                    val s = lightA * k * k * f
                    r += (255f - r) * s
                    g += (255f - g) * s
                    b += (255f - b) * s
                } else {
                    val s = darkA * k * k * -f
                    r *= 1f - s
                    g *= 1f - s
                    b *= 1f - s
                }
                px[i] = (a shl 24) or (r.roundToInt().coerceIn(0, 255) shl 16) or (g.roundToInt().coerceIn(0, 255) shl 8) or b.roundToInt().coerceIn(0, 255)
            }
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }

    // ---- Cover ------------------------------------------------------------------------------------------------------

    /** The cover cut to the chosen shape, at most [COVER_MAX] px, with a faint hairline like a printed sleeve. */
    fun shapedCover(cover: Bitmap, shape: WidgetOptions.CoverShape, sizePx: Int): Bitmap {
        val s = sizePx.coerceIn(24, COVER_MAX)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val shader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val side = min(cover.width, cover.height).toFloat()
        val m = Matrix()
        val k = s / side
        m.setScale(k, k)
        m.postTranslate(-(cover.width - side) / 2f * k, -(cover.height - side) / 2f * k)
        shader.setLocalMatrix(m)
        p.shader = shader
        val r = RectF(0f, 0f, s.toFloat(), s.toFloat())
        val corner =
            when (shape) {
                WidgetOptions.CoverShape.CIRCLE -> s / 2f
                WidgetOptions.CoverShape.ROUNDED -> s * 0.16f
                WidgetOptions.CoverShape.SQUARE -> s * 0.03f
            }
        c.drawRoundRect(r, corner, corner, p)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, s / 160f)
            color = Color.argb(34, 255, 255, 255)
        }
        val inset = line.strokeWidth / 2f
        c.drawRoundRect(RectF(inset, inset, s - inset, s - inset), max(0f, corner - inset), max(0f, corner - inset), line)
        return out
    }

    /** Shown when there is no song or no cover: the app tile (the launcher icon's two layers), full bleed. */
    fun placeholderCover(context: Context, shape: WidgetOptions.CoverShape, sizePx: Int): Bitmap {
        val s = sizePx.coerceIn(24, COVER_MAX)
        val tile = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(tile)
        c.drawColor(Color.rgb(0x14, 0x14, 0x15))
        runCatching {
            // each layer is 108 dp with the visible 72 dp in the middle: 18 dp of it on every side falls outside the tile
            val pad = (s * 18f / 72f).roundToInt()
            for (id in intArrayOf(R.drawable.ic_launcher_background, R.drawable.ic_launcher_foreground)) {
                ContextCompat.getDrawable(context, id)?.let { d ->
                    d.setBounds(-pad, -pad, s + pad, s + pad)
                    d.draw(c)
                }
            }
        }
        val out = shapedCover(tile, shape, s)
        tile.recycle()
        return out
    }

    // ---- Colours ----------------------------------------------------------------------------------------------------

    /**
     * The accent taken from a cover: a dark, muted colour of the picture, darkened further when it is still bright so
     * white text stays readable.
     */
    fun accentOf(cover: Bitmap?): Int {
        if (cover == null) return DEFAULT_ACCENT
        val small = Bitmap.createScaledBitmap(cover, 24, 24, true)
        val px = IntArray(24 * 24)
        small.getPixels(px, 0, 24, 0, 0, 24, 24)
        if (small !== cover) small.recycle()
        val hsl = FloatArray(3)
        var wSum = 0.0
        var rS = 0.0
        var gS = 0.0
        var bS = 0.0
        for (c in px) {
            androidx.core.graphics.ColorUtils.colorToHSL(c, hsl)
            // prefer coloured mid tones over white highlights, black shadows and greys
            val w = (hsl[1] * 0.85 + 0.15) * (1.0 - abs(hsl[2] - 0.42) * 1.6).coerceAtLeast(0.05)
            wSum += w
            rS += Color.red(c) * w
            gS += Color.green(c) * w
            bS += Color.blue(c) * w
        }
        if (wSum <= 0.0) return DEFAULT_ACCENT
        val mean = Color.rgb((rS / wSum).roundToInt(), (gS / wSum).roundToInt(), (bS / wSum).roundToInt())
        androidx.core.graphics.ColorUtils.colorToHSL(mean, hsl)
        hsl[1] = (hsl[1] * 0.8f).coerceAtMost(0.55f)
        hsl[2] = hsl[2].coerceIn(0.16f, 0.34f)
        var accent = androidx.core.graphics.ColorUtils.HSLToColor(hsl)
        if (androidx.core.graphics.ColorUtils.calculateLuminance(accent) > 0.18) accent = darken(accent, 0.55f)
        return accent
    }

    const val DEFAULT_ACCENT = 0xFF2B3550.toInt()

    private fun withAlpha(c: Int, a: Int) = Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))

    fun darken(c: Int, f: Float) = Color.rgb((Color.red(c) * f).roundToInt(), (Color.green(c) * f).roundToInt(), (Color.blue(c) * f).roundToInt())

    private fun lighten(c: Int, f: Float) =
        Color.rgb(
            (Color.red(c) + (255 - Color.red(c)) * f).roundToInt(),
            (Color.green(c) + (255 - Color.green(c)) * f).roundToInt(),
            (Color.blue(c) + (255 - Color.blue(c)) * f).roundToInt(),
        )

    // ---- Helpers ----------------------------------------------------------------------------------------------------

    /**
     * The signed distance to the edge of a w x h rounded rectangle (negative inside) and the edge's outward direction.
     * The direction comes from a rectangle with the rounder corner [normalRadius], so it turns smoothly around the
     * corners even when the visible corner is small (no seam in the lens there).
     */
    private class Field(w: Int, h: Int, private val radius: Float, normalRadius: Float) {
        private val hw = w / 2f
        private val hh = h / 2f
        private val r = radius.coerceIn(0f, min(hw, hh))
        private val rn = normalRadius.coerceIn(0f, min(hw, hh))
        var sdf = 0f
        var nx = 0f
        var ny = 0f

        fun at(x: Float, y: Float) {
            val px = x - hw
            val py = y - hh
            val ax = abs(px)
            val ay = abs(py)
            val sx = if (px < 0f) -1f else 1f
            val sy = if (py < 0f) -1f else 1f
            // distance with the real corner
            val qx = ax - (hw - r)
            val qy = ay - (hh - r)
            sdf =
                if (qx > 0f && qy > 0f) sqrt(qx * qx + qy * qy) - r
                else max(qx, qy) - r
            // direction with the rounder corner
            val ux = ax - (hw - rn)
            val uy = ay - (hh - rn)
            if (ux > 0f && uy > 0f) {
                val len = sqrt(ux * ux + uy * uy).coerceAtLeast(1e-4f)
                nx = sx * ux / len
                ny = sy * uy / len
            } else if (ux > uy) {
                nx = sx
                ny = 0f
            } else {
                nx = 0f
                ny = sy
            }
        }
    }

    private fun smooth(k: Float): Float {
        val x = k.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    private fun argb(cov: Float, r: Float, g: Float, b: Float): Int =
        ((cov * 255f).roundToInt().coerceIn(0, 255) shl 24) or
            (r.roundToInt().coerceIn(0, 255) shl 16) or
            (g.roundToInt().coerceIn(0, 255) shl 8) or
            b.roundToInt().coerceIn(0, 255)

    /** Bilinear sample of an opaque picture (clamped to its edges); returns 0xRRGGBB. */
    private fun sample(px: IntArray, w: Int, h: Int, fx: Float, fy: Float): Int {
        val x = (fx - 0.5f).coerceIn(0f, (w - 1).toFloat())
        val y = (fy - 0.5f).coerceIn(0f, (h - 1).toFloat())
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val x1 = min(w - 1, x0 + 1)
        val y1 = min(h - 1, y0 + 1)
        val tx = x - x0
        val ty = y - y0
        val c00 = px[y0 * w + x0]
        val c10 = px[y0 * w + x1]
        val c01 = px[y1 * w + x0]
        val c11 = px[y1 * w + x1]
        fun ch(shift: Int): Int {
            val a = ((c00 shr shift) and 0xFF) * (1f - tx) + ((c10 shr shift) and 0xFF) * tx
            val b = ((c01 shr shift) and 0xFF) * (1f - tx) + ((c11 shr shift) and 0xFF) * tx
            return (a * (1f - ty) + b * ty).roundToInt().coerceIn(0, 255)
        }
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** [small] drawn up to w x h with filtering (and [paint]'s colour filter). */
    private fun fullSize(small: Bitmap, w: Int, h: Int, paint: Paint): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(small, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
        return out
    }

    private fun drawCrop(c: Canvas, src: Bitmap, w: Int, h: Int) {
        val scale = max(w.toFloat() / src.width, h.toFloat() / src.height)
        val sw = w / scale
        val sh = h / scale
        val left = ((src.width - sw) / 2f).roundToInt()
        val top = ((src.height - sh) / 2f).roundToInt()
        c.drawBitmap(src, Rect(left, top, left + sw.roundToInt(), top + sh.roundToInt()), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
    }

    private fun wash(c: Canvas, w: Int, h: Int, tint: Int) {
        c.drawColor(darken(tint, 0.8f))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r1 = max(w, h) * 0.75f
        p.shader = RadialGradient(w * 0.18f, h * 0.15f, r1, lighten(tint, 0.35f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        val r2 = max(w, h) * 0.65f
        p.shader = RadialGradient(w * 0.88f, h * 0.95f, r2, darken(tint, 0.45f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
    }

    /**
     * A gaussian-like blur of [src] with about [radius] px: the picture is shrunk so the radius becomes a few pixels,
     * box-blurred three times and handed back small (the caller draws it scaled up with filtering).
     */
    fun blur(src: Bitmap, radius: Float): Bitmap {
        if (radius < 0.6f) return src
        val factor = max(1f, radius / 3f)
        val sw = max(4, (src.width / factor).roundToInt())
        val sh = max(4, (src.height / factor).roundToInt())
        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
        val r = max(1, (radius / factor / 1.7f).roundToInt())
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        val tmp = IntArray(px.size)
        repeat(3) {
            boxH(px, tmp, sw, sh, r)
            boxV(tmp, px, sw, sh, r)
        }
        val out = if (small === src) Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888) else small
        out.setPixels(px, 0, sw, 0, 0, sw, sh)
        return out
    }

    private fun boxH(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var a = 0
            var rr = 0
            var g = 0
            var b = 0
            for (i in -r..r) {
                val c = src[row + i.coerceIn(0, w - 1)]
                a += c ushr 24
                rr += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
            }
            for (x in 0 until w) {
                dst[row + x] = ((a / div) shl 24) or ((rr / div) shl 16) or ((g / div) shl 8) or (b / div)
                val out = src[row + (x - r).coerceIn(0, w - 1)]
                val inn = src[row + (x + r + 1).coerceIn(0, w - 1)]
                a += (inn ushr 24) - (out ushr 24)
                rr += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                g += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                b += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }

    private fun boxV(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (x in 0 until w) {
            var a = 0
            var rr = 0
            var g = 0
            var b = 0
            for (i in -r..r) {
                val c = src[i.coerceIn(0, h - 1) * w + x]
                a += c ushr 24
                rr += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
            }
            for (y in 0 until h) {
                dst[y * w + x] = ((a / div) shl 24) or ((rr / div) shl 16) or ((g / div) shl 8) or (b / div)
                val out = src[(y - r).coerceIn(0, h - 1) * w + x]
                val inn = src[(y + r + 1).coerceIn(0, h - 1) * w + x]
                a += (inn ushr 24) - (out ushr 24)
                rr += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                g += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                b += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }

    private fun meanLuminance(bmp: Bitmap): Float {
        val step = max(1, (sqrt((bmp.width * bmp.height) / 400f)).roundToInt())
        var sum = 0.0
        var n = 0
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                val c = bmp.getPixel(x, y)
                sum += (0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)) / 255.0
                n++
                x += step
            }
            y += step
        }
        return if (n == 0) 0.5f else (sum / n).toFloat().coerceIn(0f, 1f)
    }
}
