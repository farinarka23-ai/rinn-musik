package com.auvalys.music.feature.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.auvalys.music.graph
import com.auvalys.music.ui.components.AuvalysMark
import com.auvalys.music.ui.components.drawAuvalysMark
import okhttp3.Request
import androidx.compose.ui.graphics.Color as ComposeColor
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Drawing helpers shared by the poster maker and the share pictures. Everything here is plain software drawing. */
object Gfx {
    // ---- fonts ---------------------------------------------------------------------------------------------------

    private val fontCache = HashMap<String, Typeface?>()

    /**
     * A font bundled by the app's theme (res/font/<name>), looked up by name so this feature never ships its own copy.
     * Falls back to the system sans-serif when it is missing.
     */
    fun font(context: Context, name: String, weight: Int, italic: Boolean = false): Typeface {
        val base =
            synchronized(fontCache) {
                fontCache.getOrPut(name) {
                    runCatching {
                        val id = context.resources.getIdentifier(name, "font", context.packageName)
                        if (id != 0) ResourcesCompat.getFont(context, id) else null
                    }.getOrNull()
                }
            } ?: Typeface.SANS_SERIF
        return weighted(base, weight, italic)
    }

    fun weighted(base: Typeface, weight: Int, italic: Boolean = false): Typeface =
        if (Build.VERSION.SDK_INT >= 28) {
            Typeface.create(base, weight.coerceIn(100, 900), italic)
        } else {
            val style =
                when {
                    weight >= 600 && italic -> Typeface.BOLD_ITALIC
                    weight >= 600 -> Typeface.BOLD
                    italic -> Typeface.ITALIC
                    else -> Typeface.NORMAL
                }
            Typeface.create(base, style)
        }

    /** Plus Jakarta Sans (the cards' and pictures' font) at a weight. */
    fun jakarta(context: Context, weight: Int): Typeface = font(context, "plus_jakarta_sans", weight)

    // ---- images --------------------------------------------------------------------------------------------------

    /** A YouTube Music artwork address at [px] (other addresses unchanged). */
    fun sized(url: String, px: Int): String {
        val i = url.lastIndexOf("=w")
        if (i < 0 || !(url.contains("googleusercontent.com") || url.contains("ggpht.com"))) return url
        return url.substring(0, i) + "=w$px-h$px-l90-rj"
    }

    /** Downloads a picture through the app's HTTP client; null when it fails. Call off the main thread. */
    fun loadBitmap(context: Context, url: String?, maxSide: Int, timeoutSec: Long = 15): Bitmap? {
        if (url.isNullOrEmpty()) return null
        return runCatching {
            if (url.startsWith("content:") || url.startsWith("file:")) {
                return@runCatching context.contentResolver.openInputStream(android.net.Uri.parse(url))?.use { decode(it.readBytes(), maxSide) }
            }
            val client = context.graph.http.newBuilder().callTimeout(timeoutSec, TimeUnit.SECONDS).build()
            client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) null else r.body?.bytes()?.let { decode(it, maxSide) }
            }
        }.getOrNull()
    }

    fun decode(bytes: ByteArray, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }) ?: return null
        return fit(bmp, maxSide)
    }

    /** Scales [bmp] down so its long side is at most [maxSide]. */
    fun fit(bmp: Bitmap, maxSide: Int): Bitmap {
        val side = max(bmp.width, bmp.height)
        if (side <= maxSide) return bmp
        val k = maxSide.toFloat() / side
        val out = Bitmap.createScaledBitmap(bmp, max(1, (bmp.width * k).roundToInt()), max(1, (bmp.height * k).roundToInt()), true)
        if (out !== bmp) bmp.recycle()
        return out
    }

    /** Draws [src] cropped to fill [dst] (like "center crop"). */
    fun drawCrop(c: Canvas, src: Bitmap, dst: RectF, paint: Paint? = null) {
        val scale = max(dst.width() / src.width, dst.height() / src.height)
        val sw = dst.width() / scale
        val sh = dst.height() / scale
        val l = (src.width - sw) / 2f
        val t = (src.height - sh) / 2f
        c.drawBitmap(src, android.graphics.Rect(l.roundToInt(), t.roundToInt(), (l + sw).roundToInt(), (t + sh).roundToInt()), dst, paint ?: Paint(Paint.FILTER_BITMAP_FLAG))
    }

    // ---- blur ----------------------------------------------------------------------------------------------------

    /**
     * A soft blur of about [radius] px (close to a gaussian): the picture is shrunk until the radius is a few pixels,
     * box-blurred three times and scaled back to the original size. Returns a new bitmap.
     */
    fun blurred(src: Bitmap, radius: Float, keepSize: Boolean = true): Bitmap {
        if (radius < 0.7f) return src.copy(Bitmap.Config.ARGB_8888, true)
        val factor = max(1f, radius / 4f)
        val sw = max(2, (src.width / factor).roundToInt())
        val sh = max(2, (src.height / factor).roundToInt())
        val small = if (sw == src.width && sh == src.height) src.copy(Bitmap.Config.ARGB_8888, true) else Bitmap.createScaledBitmap(src, sw, sh, true)
        val r = max(1, (radius / factor / 1.73f).roundToInt())
        blurInPlace(small, r)
        if (!keepSize) return small
        val out = Bitmap.createScaledBitmap(small, src.width, src.height, true)
        if (out !== small) small.recycle()
        return out
    }

    /** Three box blurs of radius [r] px (a mutable bitmap). */
    fun blurInPlace(bmp: Bitmap, r: Int) {
        if (r < 1) return
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val tmp = IntArray(px.size)
        repeat(3) {
            boxH(px, tmp, w, h, r)
            boxV(tmp, px, w, h, r)
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }

    fun boxH(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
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
                val o = src[row + max(0, x - r)]
                val n = src[row + min(w - 1, x + r + 1)]
                a += (n ushr 24) - (o ushr 24)
                rr += ((n shr 16) and 0xFF) - ((o shr 16) and 0xFF)
                g += ((n shr 8) and 0xFF) - ((o shr 8) and 0xFF)
                b += (n and 0xFF) - (o and 0xFF)
            }
        }
    }

    fun boxV(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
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
                val o = src[max(0, y - r) * w + x]
                val n = src[min(h - 1, y + r + 1) * w + x]
                a += (n ushr 24) - (o ushr 24)
                rr += ((n shr 16) and 0xFF) - ((o shr 16) and 0xFF)
                g += ((n shr 8) and 0xFF) - ((o shr 8) and 0xFF)
                b += (n and 0xFF) - (o and 0xFF)
            }
        }
    }

    // ---- colours -------------------------------------------------------------------------------------------------

    fun hsl(h: Float, s: Float, l: Float): Int = ColorUtils.HSLToColor(floatArrayOf(((h % 360f) + 360f) % 360f, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f)))

    fun toHsl(c: Int): FloatArray = FloatArray(3).also { ColorUtils.colorToHSL(c, it) }

    fun mix(a: Int, b: Int, t: Float): Int = ColorUtils.blendARGB(a, b, t.coerceIn(0f, 1f))

    fun withAlpha(c: Int, a: Float): Int = (c and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).roundToInt() shl 24)

    /** A small RGB sample of a picture (for colour analysis). */
    fun sample(bmp: Bitmap, n: Int = 32): IntArray {
        val s = Bitmap.createScaledBitmap(bmp, n, n, true)
        val px = IntArray(n * n)
        s.getPixels(px, 0, n, 0, 0, n, n)
        if (s !== bmp) s.recycle()
        return px
    }

    /** The most "alive" colour of a picture: saturated mid tones weighted up; null for colourless pictures. */
    fun vibrant(bmp: Bitmap?): Int? {
        if (bmp == null) return null
        val px = sample(bmp, 24)
        val hsl = FloatArray(3)
        val bins = FloatArray(36)
        val rs = FloatArray(36)
        val gs = FloatArray(36)
        val bs = FloatArray(36)
        for (c in px) {
            ColorUtils.colorToHSL(c, hsl)
            if (hsl[1] < 0.18f || hsl[2] < 0.12f || hsl[2] > 0.9f) continue
            val w = hsl[1] * (1f - kotlin.math.abs(hsl[2] - 0.5f) * 1.4f).coerceAtLeast(0.05f)
            val b = (hsl[0] / 10f).toInt().coerceIn(0, 35)
            bins[b] += w
            rs[b] += Color.red(c) * w
            gs[b] += Color.green(c) * w
            bs[b] += Color.blue(c) * w
        }
        var best = -1
        for (i in 0 until 36) if (best < 0 || bins[i] > bins[best]) best = i
        if (best < 0 || bins[best] < 0.5f) return null
        val w = bins[best]
        return Color.rgb((rs[best] / w).roundToInt(), (gs[best] / w).roundToInt(), (bs[best] / w).roundToInt())
    }

    /** The average colour of a picture. */
    fun mean(bmp: Bitmap): Int {
        val px = sample(bmp, 16)
        var r = 0L
        var g = 0L
        var b = 0L
        for (c in px) {
            r += Color.red(c)
            g += Color.green(c)
            b += Color.blue(c)
        }
        val n = px.size
        return Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    // ---- the Auvalys logo and mark --------------------------------------------------------------------------------

    /**
     * The Auvalys mark (an open arc over three sound bars, see [AuvalysMark]) in [ink], scaled into [box]: its box
     * (402 x 373 grid units) fills about 96 % of the box's smaller side, centred. [sunTop] and [sunBottom] are no longer
     * used (the mark is one flat colour); the parameters stay for the poster engine's calls.
     */
    @Suppress("UNUSED_PARAMETER")
    fun drawLogo(c: Canvas, box: RectF, sunTop: Int, sunBottom: Int, ink: Int) {
        val look = AuvalysMark.Look(ComposeColor(ink))
        c.save()
        c.translate(box.left, box.top)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(c), Size(box.width(), box.height())) {
            drawAuvalysMark(look, scale = min(box.width(), box.height()) / 420f)
        }
        c.restore()
    }
}
