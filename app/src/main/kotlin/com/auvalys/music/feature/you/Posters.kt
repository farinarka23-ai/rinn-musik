package com.auvalys.music.feature.you

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.FileProvider
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.auvalys.music.R
import com.auvalys.music.feature.share.Gfx
import com.auvalys.music.ui.components.AuvalysMark
import com.auvalys.music.ui.components.drawAuvalysMark
import com.auvalys.music.ui.components.drawAuvalysTile
import com.auvalys.engine.model.Thumbnail
import com.auvalys.engine.model.sized
import com.auvalys.music.ui.screens.common.say
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.NumberFormat

/**
 * The streak and recap share pictures (11.4, 11.6, 23): 1080 x 1920 PNG drawn off the main thread, saved in the cache
 * folder the file provider exposes and handed to the share sheet.
 */
internal object Posters {
    private const val W = 1080f
    private const val H = 1920f
    private const val WHITE = Color.WHITE

    /** Returns false (after a short message) when the picture could not be made. */
    suspend fun shareStreak(context: Context, s: StreakState): Boolean =
        attempt(context) {
            val bmp = withContext(Dispatchers.Default) { drawStreak(context, s) }
            withContext(Dispatchers.IO) { save(context, bmp, "auvalys-streak.png") }
        }

    /** The recap picture of [v] (v6, b58), drawn by [RecapPoster] off the main thread. */
    suspend fun shareRecap(context: Context, v: RecapV6): Boolean =
        attempt(context) {
            val bmp = RecapPoster.render(context, v)
            withContext(Dispatchers.IO) { save(context, bmp, "auvalys-recap.png") }
        }

    private suspend fun attempt(context: Context, make: suspend () -> File): Boolean =
        try {
            val file = make()
            withContext(Dispatchers.Main) { share(context, file) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            android.util.Log.w("Auvalys", "share picture failed", e)
            context.say(R.string.you_share_failed)
            false
        }

    // ---- streak ----------------------------------------------------------------------------------------------------

    private fun drawStreak(context: Context, s: StreakState): Bitmap {
        val bmp = Bitmap.createBitmap(W.toInt(), H.toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val tier = if (s.count > 0) FlameTiers[s.level] else UnlitTier
        val outer = tier.edge.toArgb()
        val tip = tier.tip.toArgb()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(0xFF08080B.toInt())
        p.shader = RadialGradient(540f, 620f, 820f, intArrayOf(alpha(outer, 0x75), alpha(outer, 0x22), 0), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, W, H, p)
        p.shader = null
        val rnd = java.util.Random(1080L)
        repeat(90) {
            p.color = Color.argb(25 + rnd.nextInt(75), 255, 255, 255)
            c.drawCircle(rnd.nextFloat() * W, rnd.nextFloat() * H, 1.2f + rnd.nextFloat() * 2.6f, p)
        }

        val t = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        t.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        t.letterSpacing = 0.28f
        t.textSize = 38f
        t.color = Color.argb(190, 255, 255, 255)
        c.drawText(context.getString(R.string.you_poster_streak_heading), W / 2, 170f, t)

        val tierName = context.getString(Flames.NAMES[s.level])
        t.letterSpacing = 0.04f
        t.textSize = 42f
        val tw = t.measureText(tierName)
        val pill = RectF(W / 2 - tw / 2 - 44f, 214f, W / 2 + tw / 2 + 44f, 296f)
        p.color = alpha(outer, 0x48)
        c.drawRoundRect(pill, 41f, 41f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f
        p.color = alpha(tip, 0xB0)
        c.drawRoundRect(pill, 41f, 41f, p)
        p.style = Paint.Style.FILL
        t.color = lighten(tip, 0.35f)
        c.drawText(tierName, W / 2, 270f, t)

        drawFlame(c, tier, s.count > 0, W / 2 - 210f, 336f, 420f, 520f)

        t.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        t.letterSpacing = -0.02f
        t.textSize = 330f
        t.shader = LinearGradient(0f, 960f, 0f, 1220f, WHITE, lighten(tip, 0.1f), Shader.TileMode.CLAMP)
        c.drawText(s.count.toString(), W / 2, 1220f, t)
        t.shader = null
        t.typeface = Typeface.DEFAULT
        t.letterSpacing = 0f
        t.textSize = 50f
        t.color = Color.argb(205, 255, 255, 255)
        c.drawText(context.resources.getQuantityString(R.plurals.you_days_in_row, s.count), W / 2, 1300f, t)

        statBox(c, p, t, RectF(80f, 1360f, 525f, 1548f), context.getString(R.string.you_poster_longest), s.longest.toString())
        statBox(c, p, t, RectF(555f, 1360f, 1000f, 1548f), context.getString(R.string.you_poster_days_listened), s.totalDays.toString())

        // the ladder of every flame: reached ones lit, later ones grey, the current one ringed
        val step = 920f / Flames.DAYS.size
        for (i in Flames.DAYS.indices) {
            val cx = 80f + step / 2 + i * step
            val reached = s.count >= Flames.DAYS[i] && (i > 0 || s.count == 0)
            drawFlame(c, if (reached || i == 0) FlameTiers[i] else UnlitTier, reached || i == 0, cx - 22f, 1608f, 44f, 54f)
            if (i == s.level) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 3f
                p.color = Color.argb(220, 255, 255, 255)
                c.drawCircle(cx, 1636f, 40f, p)
                p.style = Paint.Style.FILL
            }
        }

        t.textSize = 38f
        t.color = Color.argb(170, 255, 255, 255)
        c.drawText(nextLine(context, s), W / 2, 1745f, t)
        footer(c, t, context, 1786f)
        return bmp
    }

    fun nextLine(context: Context, s: StreakState): String {
        val n = s.nextLevel ?: return context.getString(R.string.you_streak_all)
        val left = Flames.DAYS[n] - s.count
        return context.resources.getQuantityString(R.plurals.you_streak_next, left, context.getString(Flames.NAMES[n]), left)
    }

    /** The app's own flame (the same drawing as on screen, still) in the box at ([left], [top]) of [w] x [h]. */
    private fun drawFlame(c: Canvas, tier: FlameTier, lit: Boolean, left: Float, top: Float, w: Float, h: Float) {
        val painter = FlamePainter(tier, lit, Size(w, h))
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(c), Size(W, H)) { painter.drawAt(this, left, top, 0.18f) }
    }

    private fun statBox(c: Canvas, p: Paint, t: TextPaint, r: RectF, label: String, value: String) {
        p.color = Color.argb(22, 255, 255, 255)
        c.drawRoundRect(r, 36f, 36f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2f
        p.color = Color.argb(40, 255, 255, 255)
        c.drawRoundRect(r, 36f, 36f, p)
        p.style = Paint.Style.FILL
        t.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        t.letterSpacing = 0.2f
        t.textSize = 28f
        t.color = Color.argb(160, 255, 255, 255)
        c.drawText(label, r.centerX(), r.top + 58f, t)
        t.letterSpacing = 0f
        t.textSize = 84f
        t.color = WHITE
        c.drawText(value, r.centerX(), r.top + 150f, t)
        t.typeface = Typeface.DEFAULT
    }

    // ---- recap -----------------------------------------------------------------------------------------------------

    // drawn by RecapPoster (RecapPosterV6)

    // ---- shared ----------------------------------------------------------------------------------------------------

    /** The Auvalys logo tile and name, centred, starting at [top]. */
    private fun footer(c: Canvas, t: TextPaint, context: Context, top: Float) {
        val size = 84f
        t.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        t.letterSpacing = 0f
        t.textSize = 50f
        t.color = WHITE
        t.textAlign = Paint.Align.LEFT
        val name = context.getString(R.string.app_name)
        val total = size + 22f + t.measureText(name)
        val left = W / 2 - total / 2
        logo(c, left, top, size)
        c.drawText(name, left + size + 22f, top + size / 2 + 18f, t)
        t.textAlign = Paint.Align.CENTER
    }

    /** The app tile (the default launcher icon) in a square of [size] at ([left], [top]). */
    private fun logo(c: Canvas, left: Float, top: Float, size: Float) {
        c.save()
        c.translate(left, top)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(c), Size(size, size)) { drawAuvalysTile() }
        c.restore()
    }

    private fun save(context: Context, bmp: Bitmap, name: String): File {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, name)
        FileOutputStream(file).use { out -> check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) { "png" } }
        bmp.recycle()
        return file
    }

    private fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, // the app's one file provider (library), which shares cache/shared/
        context.packageName + ".files", file)
        val send =
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(null, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        val chooser = Intent.createChooser(send, context.getString(R.string.you_share_title))
        if (context.findActivity() == null) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    private tailrec fun Context.findActivity(): Activity? =
        when (this) {
            is Activity -> this
            is ContextWrapper -> baseContext.findActivity()
            else -> null
        }

    private fun alpha(color: Int, a: Int): Int = (color and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

    private fun lighten(color: Int, amount: Float): Int {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return Color.rgb(r + ((255 - r) * amount).toInt(), g + ((255 - g) * amount).toInt(), b + ((255 - b) * amount).toInt())
    }
}

/** Loads a picture as a software bitmap ([px] on its longest side), or null. */
internal suspend fun loadBitmap(context: Context, url: String?, px: Int): Bitmap? {
    if (url.isNullOrEmpty()) return null
    return try {
        val request = ImageRequest.Builder(context).data(url).size(px).allowHardware(false).build()
        (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
