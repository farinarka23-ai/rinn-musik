package com.auvalys.music.feature.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.auvalys.music.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Share pictures (FEATURES.md 23): the song card, the streak poster and the recap poster. All are PNG at full quality and
 * go to the share sheet from a cache copy (decision: sharing does not also leave a copy in the gallery).
 *
 * Other features call the suspend functions below; they never throw and return false when the picture could not be
 * made or shared (show a message then).
 */
object SharePictures {
    // ---- song card -----------------------------------------------------------------------------------------------

    /** Shares the card of a song: 1620 x 2025 px (a 1080 x 1350 design at 1.5x). */
    suspend fun shareSongCard(context: Context, title: String, artist: String, coverUrl: String?): Boolean {
        val bmp = songCard(context, title, artist, coverUrl) ?: return false
        return share(context, bmp, "Rinn-Music-Song")
    }

    suspend fun songCard(context: Context, title: String, artist: String, coverUrl: String?): Bitmap? =
        withContext(Dispatchers.Default) {
            runCatching {
                val cover = withContext(Dispatchers.IO) { coverUrl?.let { Gfx.loadBitmap(context, Gfx.sized(it, 1080), 1080) } }
                val out = Bitmap.createBitmap(1620, 2025, Bitmap.Config.ARGB_8888)
                val c = Canvas(out)
                c.scale(1.5f, 1.5f)
                val w = 1080f
                val h = 1350f
                c.drawColor(0xFF0B0C0F.toInt())
                val vibrant = Gfx.vibrant(cover) ?: 0xFF8C93A3.toInt()
                if (cover != null) {
                    val soft = Gfx.blurred(Bitmap.createScaledBitmap(cover, 96, 96, true), 6f, keepSize = false)
                    Gfx.drawCrop(c, soft, RectF(-60f, -60f, w + 60f, h + 60f), Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
                    c.drawColor(Gfx.withAlpha(Color.BLACK, 0.6f))
                }
                glow(c, 180f, 220f, 700f, vibrant, 0.45f)
                glow(c, 920f, 1180f, 640f, vibrant, 0.32f)
                // glass panel (inset 80 / 110 / 80 / 150, 84 px corners, gradient rim)
                val panel = RectF(80f, 110f, w - 80f, h - 150f)
                c.drawRoundRect(panel, 84f, 84f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Gfx.withAlpha(Color.BLACK, 0.35f); maskFilter = BlurMaskFilter(40f, BlurMaskFilter.Blur.NORMAL) })
                c.drawRoundRect(panel, 84f, 84f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, panel.top, 0f, panel.bottom, Gfx.withAlpha(Color.WHITE, 0.13f), Gfx.withAlpha(Color.WHITE, 0.05f), Shader.TileMode.CLAMP) })
                c.drawRoundRect(RectF(panel).apply { inset(1.5f, 1.5f) }, 84f, 84f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 3f
                    shader = LinearGradient(panel.left, panel.top, panel.right, panel.bottom, intArrayOf(Gfx.withAlpha(Color.WHITE, 0.5f), Gfx.withAlpha(Color.WHITE, 0.08f), Gfx.withAlpha(vibrant, 0.35f)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
                })
                // big square cover with a shadow
                val coverRect = RectF(panel.left + 70f, panel.top + 70f, panel.right - 70f, panel.top + 70f + (panel.width() - 140f))
                c.drawRoundRect(RectF(coverRect).apply { offset(0f, 18f) }, 56f, 56f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Gfx.withAlpha(Color.BLACK, 0.5f); maskFilter = BlurMaskFilter(36f, BlurMaskFilter.Blur.NORMAL) })
                roundImage(c, cover, coverRect, 56f, vibrant)
                // title (bold 58, two lines) and artist (40, one line)
                val bold = Gfx.jakarta(context, 700)
                val medium = Gfx.jakarta(context, 500)
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = bold; textSize = 58f; color = 0xFFF4F5F8.toInt() }
                val textW = (coverRect.width()).toInt()
                val layout = staticLayout(title, tp, textW, 2)
                c.save()
                c.translate(coverRect.left, coverRect.bottom + 44f)
                layout.draw(c)
                c.restore()
                val ap = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = 40f; color = 0xFFB4BAC6.toInt() }
                c.drawText(TextUtils.ellipsize(artist, ap, coverRect.width(), TextUtils.TruncateAt.END).toString(), coverRect.left, coverRect.bottom + 44f + layout.height + 52f, ap)
                // footer: logo 84 px and "Auvalys" bold 50
                BrandMark.footer(c, w / 2f, h - 75f, 84f, 50f, bold)
                cover?.recycle()
                out
            }.getOrNull()
        }

    // ---- streak poster -------------------------------------------------------------------------------------------

    /** One flame level for the ladder of the streak poster. */
    class Tier(val name: String, val days: Int, val color: Int, val reached: Boolean, val current: Boolean)

    /**
     * What the streak poster shows. Texts that depend on the streak rules come from the streak's owner: [levelName],
     * [nextLine] ("Membara, 3 hari lagi" or "every flame unlocked").
     */
    class StreakData(
        val days: Int,
        val levelName: String,
        val flameColor: Int,
        val tipColor: Int,
        val lit: Boolean,
        val longest: Int,
        val daysListened: Int,
        val tiers: List<Tier>,
        val nextLine: String,
    )

    suspend fun shareStreak(context: Context, data: StreakData): Boolean {
        val bmp = streakPoster(context, data) ?: return false
        return share(context, bmp, "Rinn-Music-Streak")
    }

    suspend fun streakPoster(context: Context, d: StreakData): Bitmap? =
        withContext(Dispatchers.Default) {
            runCatching {
                val w = 1080f
                val h = 1920f
                val out = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
                val c = Canvas(out)
                c.drawColor(0xFF08080B.toInt())
                val flame = if (d.lit) d.flameColor else 0xFF6B7078.toInt()
                glow(c, w / 2f, 640f, 900f, flame, 0.42f)
                // 90 faint stars
                val r = Random(1080 + d.days)
                val star = Paint(Paint.ANTI_ALIAS_FLAG)
                repeat(90) {
                    star.color = Gfx.withAlpha(Color.WHITE, 0.08f + 0.22f * r.nextFloat())
                    c.drawCircle(r.nextFloat() * w, r.nextFloat() * h * 0.85f, 1f + 2.2f * r.nextFloat(), star)
                }
                val bold = Gfx.jakarta(context, 800)
                val semi = Gfx.jakarta(context, 600)
                val med = Gfx.jakarta(context, 500)
                val p = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
                // heading and the level pill
                p.typeface = semi
                p.textSize = 40f
                p.letterSpacing = 0.18f
                p.color = Gfx.withAlpha(Color.WHITE, 0.75f)
                centered(c, context.getString(R.string.share_streak_heading), w / 2f, 190f, p)
                p.letterSpacing = 0f
                p.typeface = bold
                p.textSize = 40f
                val pillW = p.measureText(d.levelName) + 72f
                val pill = RectF(w / 2f - pillW / 2f, 230f, w / 2f + pillW / 2f, 306f)
                c.drawRoundRect(pill, 38f, 38f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Gfx.withAlpha(flame, 0.22f) })
                c.drawRoundRect(pill, 38f, 38f, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f; color = Gfx.withAlpha(flame, 0.7f) })
                p.color = Color.WHITE
                centered(c, d.levelName, w / 2f, 282f, p)
                // the flame
                drawFlame(c, w / 2f, 690f, 330f, flame, if (d.lit) d.tipColor else 0xFF9AA0A8.toInt())
                // the number (330 px, white to tip colour) and "days in a row"
                p.typeface = bold
                p.textSize = 330f
                val number = d.days.toString()
                p.shader = LinearGradient(0f, 900f, 0f, 1180f, Color.WHITE, if (d.lit) d.tipColor else 0xFFB8BDC4.toInt(), Shader.TileMode.CLAMP)
                centered(c, number, w / 2f, 1180f, p)
                p.shader = null
                p.typeface = med
                p.textSize = 44f
                p.color = Gfx.withAlpha(Color.WHITE, 0.8f)
                centered(c, context.getString(R.string.share_days_in_a_row), w / 2f, 1250f, p)
                // LONGEST and DAYS LISTENED boxes
                statBox(c, RectF(110f, 1310f, 525f, 1460f), context.getString(R.string.share_longest), d.longest.toString(), semi, bold)
                statBox(c, RectF(555f, 1310f, 970f, 1460f), context.getString(R.string.share_days_listened), d.daysListened.toString(), semi, bold)
                // the ladder of flame tiers
                val tiers = d.tiers.take(10)
                if (tiers.isNotEmpty()) {
                    val left = 110f
                    val right = 970f
                    val y = 1560f
                    val step = if (tiers.size > 1) (right - left) / (tiers.size - 1) else 0f
                    c.drawLine(left, y, right, y, Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 4f; color = Gfx.withAlpha(Color.WHITE, 0.12f) })
                    val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = semi; textSize = 24f }
                    tiers.forEachIndexed { i, t ->
                        val x = left + step * i
                        val col = if (t.reached) t.color else 0xFF3A3D44.toInt()
                        c.drawCircle(x, y, 20f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col })
                        if (t.current) c.drawCircle(x, y, 31f, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f; color = Color.WHITE })
                        small.color = if (t.reached) Gfx.withAlpha(Color.WHITE, 0.85f) else Gfx.withAlpha(Color.WHITE, 0.35f)
                        centered(c, t.days.toString(), x, y + 66f, small)
                    }
                }
                p.typeface = med
                p.textSize = 36f
                p.color = Gfx.withAlpha(Color.WHITE, 0.8f)
                centered(c, d.nextLine, w / 2f, 1700f, p)
                BrandMark.footer(c, w / 2f, 1820f, 72f, 44f, bold)
                out
            }.getOrNull()
        }

    // ---- recap poster ------------------------------------------------------------------------------------------

    class RecapSong(val title: String, val artist: String, val coverUrl: String?)

    class RecapArtist(val name: String, val photoUrl: String?, val minutes: Long)

    class RecapData(
        /** "2026", "Last 30 days", ... as the recap screen names the period. */
        val period: String,
        val minutes: Long,
        val songCount: Int,
        val topSongs: List<RecapSong>,
        val topArtists: List<RecapArtist>,
        val accent: Int = 0xFFC4653F.toInt(),
    )

    suspend fun shareRecap(context: Context, data: RecapData): Boolean {
        val bmp = recapPoster(context, data) ?: return false
        return share(context, bmp, "Rinn-Music-Recap")
    }

    suspend fun recapPoster(context: Context, d: RecapData): Bitmap? =
        withContext(Dispatchers.Default) {
            runCatching {
                val songs = d.topSongs.take(5)
                val artists = d.topArtists.take(5)
                val covers = withContext(Dispatchers.IO) { songs.map { s -> s.coverUrl?.let { Gfx.loadBitmap(context, Gfx.sized(it, 240), 240) } } }
                val photos = withContext(Dispatchers.IO) { artists.map { a -> a.photoUrl?.let { Gfx.loadBitmap(context, Gfx.sized(it, 240), 240) } } }
                val w = 1080f
                val h = 1920f
                val out = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
                val c = Canvas(out)
                c.drawColor(0xFF0A0B0E.toInt())
                val first = covers.firstOrNull()
                val tint = Gfx.vibrant(first) ?: d.accent
                if (first != null) {
                    val soft = Gfx.blurred(Bitmap.createScaledBitmap(first, 96, 96, true), 6f, keepSize = false)
                    Gfx.drawCrop(c, soft, RectF(-80f, -80f, w + 80f, h + 80f), Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
                    c.drawColor(Gfx.withAlpha(Color.BLACK, 0.65f))
                }
                glow(c, 160f, 260f, 760f, tint, 0.4f)
                glow(c, 960f, 1500f, 700f, d.accent, 0.3f)
                val bold = Gfx.jakarta(context, 800)
                val semi = Gfx.jakarta(context, 600)
                val med = Gfx.jakarta(context, 500)
                val p = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
                p.typeface = semi
                p.textSize = 36f
                p.letterSpacing = 0.22f
                p.color = Gfx.withAlpha(Color.WHITE, 0.8f)
                c.drawText(context.getString(R.string.share_recap_heading), 90f, 170f, p)
                p.letterSpacing = 0f
                // the period title, serif style
                p.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                p.textSize = 112f
                p.color = Color.WHITE
                c.drawText(TextUtils.ellipsize(d.period, p, w - 180f, TextUtils.TruncateAt.END).toString(), 90f, 300f, p)
                p.typeface = bold
                p.textSize = 168f
                p.color = Gfx.mix(d.accent, Color.WHITE, 0.45f)
                c.drawText("%,d".format(d.minutes).replace(',', '.'), 90f, 500f, p)
                p.typeface = med
                p.textSize = 40f
                p.color = Gfx.withAlpha(Color.WHITE, 0.82f)
                c.drawText(context.resources.getQuantityString(R.plurals.share_minutes_songs, d.songCount, d.songCount), 94f, 570f, p)
                // glass panel with top songs and top artists
                val panel = RectF(70f, 640f, w - 70f, 1700f)
                c.drawRoundRect(panel, 60f, 60f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Gfx.withAlpha(Color.WHITE, 0.08f) })
                c.drawRoundRect(RectF(panel).apply { inset(1.5f, 1.5f) }, 60f, 60f, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; shader = LinearGradient(panel.left, panel.top, panel.right, panel.bottom, Gfx.withAlpha(Color.WHITE, 0.4f), Gfx.withAlpha(Color.WHITE, 0.06f), Shader.TileMode.CLAMP) })
                val rankAccent = Gfx.mix(d.accent, Color.WHITE, 0.4f)
                var y = panel.top + 90f
                p.typeface = semi
                p.textSize = 34f
                p.color = Gfx.withAlpha(Color.WHITE, 0.7f)
                c.drawText(context.getString(R.string.share_top_songs), panel.left + 50f, y, p)
                y += 30f
                songs.forEachIndexed { i, s ->
                    val rowTop = y + i * 96f
                    rank(c, i, panel.left + 50f, rowTop + 58f, rankAccent, bold)
                    roundImage(c, covers[i], RectF(panel.left + 120f, rowTop + 10f, panel.left + 196f, rowTop + 86f), 14f, tint)
                    line2(c, s.title, s.artist, panel.left + 220f, rowTop + 44f, panel.width() - 270f, semi, med)
                }
                y += songs.size * 96f + 70f
                p.typeface = semi
                p.textSize = 34f
                p.color = Gfx.withAlpha(Color.WHITE, 0.7f)
                if (artists.isNotEmpty()) c.drawText(context.getString(R.string.share_top_artists), panel.left + 50f, y, p)
                y += 30f
                artists.forEachIndexed { i, a ->
                    val rowTop = y + i * 96f
                    rank(c, i, panel.left + 50f, rowTop + 58f, rankAccent, bold)
                    roundImage(c, photos[i], RectF(panel.left + 120f, rowTop + 10f, panel.left + 196f, rowTop + 86f), 38f, tint)
                    line2(c, a.name, context.getString(R.string.share_minutes_short, a.minutes), panel.left + 220f, rowTop + 44f, panel.width() - 270f, semi, med)
                }
                BrandMark.footer(c, w / 2f, 1810f, 72f, 44f, bold)
                (covers + photos).forEach { it?.recycle() }
                out
            }.getOrNull()
        }

    // ---- helpers -----------------------------------------------------------------------------------------------

    private suspend fun share(context: Context, bmp: Bitmap, prefix: String): Boolean {
        val uri = withContext(Dispatchers.IO) { ImageSaver.shareCopy(context, bmp, ImageSaver.timestampName(prefix), ImageSaver.Format.PNG) }
        bmp.recycle()
        if (uri == null) return false
        return withContext(Dispatchers.Main) { ImageSaver.openShareSheet(context, uri, "image/png", context.getString(R.string.share_sheet_title)) }
    }

    private fun glow(c: Canvas, x: Float, y: Float, r: Float, color: Int, a: Float) {
        c.drawCircle(x, y, r, Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { shader = RadialGradient(x, y, r, Gfx.withAlpha(color, a), Gfx.withAlpha(color, 0f), Shader.TileMode.CLAMP) })
    }

    private fun roundImage(c: Canvas, img: Bitmap?, rect: RectF, r: Float, fallback: Int) {
        if (img == null) {
            c.drawRoundRect(rect, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom, Gfx.mix(fallback, Color.WHITE, 0.15f), Gfx.mix(fallback, Color.BLACK, 0.45f), Shader.TileMode.CLAMP) })
            return
        }
        val sh = BitmapShader(img, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val side = min(img.width, img.height).toFloat()
        val k = max(rect.width(), rect.height()) / side
        sh.setLocalMatrix(Matrix().apply { setScale(k, k); postTranslate(rect.left - (img.width - side) / 2f * k, rect.top - (img.height - side) / 2f * k) })
        c.drawRoundRect(rect, r, r, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { shader = sh })
    }

    private fun staticLayout(text: String, p: TextPaint, width: Int, maxLines: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, p, max(1, width))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(0f, 1.05f)
            .build()

    private fun centered(c: Canvas, text: String, cx: Float, baseline: Float, p: Paint) {
        c.drawText(text, cx - p.measureText(text) / 2f, baseline, p)
    }

    private fun statBox(c: Canvas, rect: RectF, label: String, value: String, labelFont: Typeface, valueFont: Typeface) {
        c.drawRoundRect(rect, 32f, 32f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Gfx.withAlpha(Color.WHITE, 0.07f) })
        c.drawRoundRect(RectF(rect).apply { inset(1f, 1f) }, 32f, 32f, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = Gfx.withAlpha(Color.WHITE, 0.12f) })
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = labelFont; textSize = 26f; letterSpacing = 0.14f; color = Gfx.withAlpha(Color.WHITE, 0.6f) }
        centered(c, label, rect.centerX(), rect.top + 52f, p)
        p.typeface = valueFont
        p.textSize = 64f
        p.letterSpacing = 0f
        p.color = Color.WHITE
        centered(c, value, rect.centerX(), rect.bottom - 30f, p)
    }

    private fun rank(c: Canvas, i: Int, x: Float, baseline: Float, accent: Int, font: Typeface) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = 40f; color = if (i == 0) accent else Gfx.withAlpha(Color.WHITE, 0.55f) }
        c.drawText((i + 1).toString(), x, baseline, p)
    }

    private fun line2(c: Canvas, title: String, sub: String, x: Float, y: Float, width: Float, titleFont: Typeface, subFont: Typeface) {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = titleFont; textSize = 36f; color = Color.WHITE }
        c.drawText(TextUtils.ellipsize(title, p, width, TextUtils.TruncateAt.END).toString(), x, y, p)
        p.typeface = subFont
        p.textSize = 28f
        p.color = Gfx.withAlpha(Color.WHITE, 0.65f)
        c.drawText(TextUtils.ellipsize(sub, p, width, TextUtils.TruncateAt.END).toString(), x, y + 38f, p)
    }

    /** A large flame: an outer tongue in the level colour and an inner core toward the tip colour. */
    private fun drawFlame(c: Canvas, cx: Float, cy: Float, size: Float, flameColor: Int, tip: Int) {
        fun tongue(s: Float, dy: Float): Path =
            Path().apply {
                val top = cy - s * 0.62f + dy
                val bottom = cy + s * 0.38f + dy
                moveTo(cx, top)
                cubicTo(cx + s * 0.12f, top + s * 0.22f, cx + s * 0.42f, cy - s * 0.12f + dy, cx + s * 0.36f, cy + s * 0.12f + dy)
                cubicTo(cx + s * 0.31f, bottom - s * 0.05f, cx + s * 0.12f, bottom, cx, bottom)
                cubicTo(cx - s * 0.12f, bottom, cx - s * 0.31f, bottom - s * 0.05f, cx - s * 0.36f, cy + s * 0.12f + dy)
                cubicTo(cx - s * 0.40f, cy - s * 0.06f + dy, cx - s * 0.22f, cy - s * 0.2f + dy, cx - s * 0.16f, cy - s * 0.36f + dy)
                cubicTo(cx - s * 0.08f, cy - s * 0.22f + dy, cx - s * 0.06f, top + s * 0.18f, cx, top)
                close()
            }
        c.drawPath(tongue(size, 0f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Gfx.withAlpha(flameColor, 0.55f); maskFilter = BlurMaskFilter(40f, BlurMaskFilter.Blur.NORMAL) })
        c.drawPath(tongue(size, 0f), Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, cy - size * 0.6f, 0f, cy + size * 0.38f, tip, flameColor, Shader.TileMode.CLAMP) })
        c.drawPath(tongue(size * 0.52f, size * 0.17f), Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, cy - size * 0.2f, 0f, cy + size * 0.4f, Color.WHITE, tip, Shader.TileMode.CLAMP) })
    }
}
