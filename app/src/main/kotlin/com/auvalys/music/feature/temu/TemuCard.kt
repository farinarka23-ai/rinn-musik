package com.auvalys.music.feature.temu

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.toArgb
import com.auvalys.engine.temu.TasteSong
import com.auvalys.music.R
import com.auvalys.music.feature.share.BrandMark
import com.auvalys.music.feature.share.Gfx
import com.auvalys.music.feature.share.ImageSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * "Bagikan kartu": a 1080 x 1920 PNG through the share sheet (the app's share-picture plumbing: [Gfx] fonts and
 * pictures, [ImageSaver] cache copy, [BrandMark] mark). Flat: one dark page colour, the members' circles around the
 * meeting point as on the cover, the names, the percentage, the connecting song with its cover, the Auvalys mark.
 */
internal object TemuCard {
    private const val W = 1080
    private const val H = 1920
    private const val PAGE = 0xFF101216.toInt()
    private const val INK = 0xFFF2F4F7.toInt()
    private const val MUTED = 0xFF9AA1AE.toInt()
    private const val SURFACE = 0xFF1C1F26.toInt()

    /** Makes and shares the card; false when it could not be made or shared. */
    suspend fun share(context: Context, info: TemuInfo, names: String, match: Int?, bridge: TasteSong?): Boolean {
        val bmp = runCatching { render(context, info, names, match, bridge) }.getOrNull() ?: return false
        val uri = withContext(Dispatchers.IO) { ImageSaver.shareCopy(context, bmp, ImageSaver.timestampName("Rinn-Music-TitikTemu"), ImageSaver.Format.PNG) }
        bmp.recycle()
        if (uri == null) return false
        return withContext(Dispatchers.Main) { ImageSaver.openShareSheet(context, uri, "image/png", context.getString(R.string.share_sheet_title)) }
    }

    private suspend fun render(context: Context, info: TemuInfo, names: String, match: Int?, bridge: TasteSong?): Bitmap {
        val cover = withContext(Dispatchers.IO) { bridge?.th?.let { Gfx.loadBitmap(context, Gfx.sized(it, 600), 600) } }
        return withContext(Dispatchers.Default) {
            val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.drawColor(PAGE)
            val bold = Gfx.jakarta(context, 700)
            val extra = Gfx.jakarta(context, 800)
            val medium = Gfx.jakarta(context, 500)

            // the label
            val label = paint(bold, 34f, MUTED).apply { letterSpacing = 0.18f }
            centered(c, context.getString(R.string.temu_title).uppercase(), W / 2f, 170f, label)

            // the members around the meeting point
            constellation(c, info, W / 2f, 470f, 560f, bold)

            // the names (two lines at most)
            val namePaint = TextPaint(paint(bold, 66f, INK))
            val nameLayout = layout(names, namePaint, W - 200, 2, Layout.Alignment.ALIGN_CENTER)
            c.save()
            c.translate(100f, 800f)
            nameLayout.draw(c)
            c.restore()
            var y = 800f + nameLayout.height + 50f

            // the percentage
            if (match != null) {
                val big = paint(extra, 230f, INK)
                val fm = big.fontMetrics
                centered(c, "$match%", W / 2f, y - fm.ascent * 0.82f, big)
                y += -fm.ascent * 0.82f + 24f
                centered(c, context.getString(R.string.temu_card_match), W / 2f, y + 52f, paint(medium, 52f, MUTED))
                y += 120f
            }

            // the connecting song
            if (bridge != null) {
                y = max(y + 30f, 1340f)
                centered(c, context.getString(R.string.temu_card_bridge).uppercase(), W / 2f, y, paint(bold, 34f, MUTED).apply { letterSpacing = 0.1f })
                val box = RectF(110f, y + 40f, W - 110f, y + 40f + 220f)
                c.drawRoundRect(box, 44f, 44f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SURFACE })
                val art = RectF(box.left + 30f, box.top + 30f, box.left + 190f, box.top + 190f)
                roundImage(c, cover, art, 28f)
                val textLeft = art.right + 34f
                val textW = (box.right - 34f - textLeft).toInt()
                val titleLayout = layout(bridge.t, TextPaint(paint(bold, 48f, INK)), textW, 2, Layout.Alignment.ALIGN_NORMAL)
                val artist = bridge.a.joinToString(", ")
                val artistLayout = layout(artist, TextPaint(paint(medium, 38f, MUTED)), textW, 1, Layout.Alignment.ALIGN_NORMAL)
                val block = titleLayout.height + 10f + artistLayout.height
                c.save()
                c.translate(textLeft, box.centerY() - block / 2f)
                titleLayout.draw(c)
                c.translate(0f, titleLayout.height + 10f)
                artistLayout.draw(c)
                c.restore()
            }

            BrandMark.posterMark(c, W, H, extra)
            out
        }
    }

    /** The cover's drawing at [size] px around ([cx], [cy]). */
    private fun constellation(c: Canvas, info: TemuInfo, cx: Float, cy: Float, size: Float, bold: android.graphics.Typeface) {
        val members = info.ordered
        val colors = TemuLook.colors(info)
        val n = members.size
        val r = when {
            n <= 2 -> size * 0.16f
            n <= 4 -> size * 0.135f
            n <= 6 -> size * 0.115f
            else -> size * 0.095f
        }
        val ring = if (n <= 2) size * 0.28f else size * 0.33f
        val spots =
            if (n <= 1) {
                listOf(cx - ring to cy)
            } else {
                List(n) { i ->
                    val a = if (n == 2) PI * i else -PI / 2 + 2 * PI * i / n
                    (cx + (ring * cos(a)).toFloat()) to (cy + (ring * sin(a)).toFloat())
                }
            }
        val stroke = size * 0.012f
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Gfx.withAlpha(INK, 0.3f); strokeWidth = stroke; strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE }
        if (n <= 1) {
            c.drawLine(spots[0].first, spots[0].second, cx, cy, line)
            val dashed = Paint(line).apply { pathEffect = DashPathEffect(floatArrayOf(stroke * 2.5f, stroke * 2.5f), 0f) }
            c.drawLine(cx, cy, cx + ring, cy, dashed)
            c.drawCircle(cx + ring, cy, r, dashed)
        } else {
            for ((x, y) in spots) c.drawLine(x, y, cx, cy, line)
        }
        c.drawCircle(cx, cy, size * 0.04f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PAGE })
        c.drawCircle(cx, cy, size * 0.028f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK })
        members.forEachIndexed { i, m ->
            val (x, y) = spots.getOrNull(i) ?: return@forEachIndexed
            val col = (colors[m.id] ?: TemuLook.colorAt(i)).toArgb()
            c.drawCircle(x, y, r + stroke * 1.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PAGE })
            c.drawCircle(x, y, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col })
            val ink = TemuLook.ink(androidx.compose.ui.graphics.Color(col)).toArgb()
            val p = paint(bold, r * 0.95f, ink)
            val fm = p.fontMetrics
            centered(c, TemuNames.initial(m.name), x, y - (fm.ascent + fm.descent) / 2f, p)
        }
    }

    private fun paint(face: android.graphics.Typeface, size: Float, color: Int) =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = face
            textSize = size
            this.color = color
        }

    private fun centered(c: Canvas, text: String, cx: Float, baseline: Float, p: Paint) {
        c.drawText(text, cx - p.measureText(text) / 2f, baseline, p)
    }

    private fun layout(text: String, p: TextPaint, width: Int, maxLines: Int, align: Layout.Alignment): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, p, max(1, width))
            .setAlignment(align)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(0f, 1.05f)
            .build()

    private fun roundImage(c: Canvas, img: Bitmap?, rect: RectF, radius: Float) {
        if (img == null) {
            c.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2A2E37.toInt() })
            return
        }
        val sh = BitmapShader(img, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val side = min(img.width, img.height).toFloat()
        val k = max(rect.width(), rect.height()) / side
        sh.setLocalMatrix(Matrix().apply { setScale(k, k); postTranslate(rect.left - (img.width - side) / 2f * k, rect.top - (img.height - side) / 2f * k) })
        c.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { shader = sh })
    }
}
