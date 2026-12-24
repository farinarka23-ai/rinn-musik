package com.auvalys.music.feature.you

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.auvalys.engine.model.Thumbnail
import com.auvalys.engine.model.sized
import com.auvalys.music.R
import com.auvalys.music.feature.share.Gfx
import com.auvalys.music.feature.you.RecapEmblem.drawEmblem
import com.auvalys.music.ui.components.AuvalysMark
import com.auvalys.music.ui.components.drawAuvalysMark
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Color as ComposeColor

/**
 * The recap picture on the phone (spec 23, v6 "Bidang", b58): the words of [V6PosterInput] laid out by [RecapPosterV6]
 * in the recap's palette, drawn into a bitmap off the main thread with the app's fonts (Plus Jakarta Sans, Bricolage
 * Grotesque). [render] at scale 1 makes the 1080 x 1920 share picture; the story's last page shows a half-size one.
 */
internal object RecapPoster {
    /** Top cover link to what its pixels say (read once per cover). */
    private val covers = android.util.LruCache<String, RecapColors.Cover>(32)

    /**
     * The colour family of a recap: read from its top song's cover at 48 px (RecapColors.read: black and white or
     * colourless covers give graphite); graphite without a cover.
     */
    suspend fun familyOf(context: Context, r: Rankings): RecapFamily {
        val url = r.songs.firstOrNull()?.song?.thumbnailUrl ?: return RecapFamily.GRAPHITE
        covers.get(url)?.let { return it.family }
        val bmp = withContext(Dispatchers.IO) { loadBitmap(context, Thumbnail(url).sized(96), 48) } ?: return RecapFamily.GRAPHITE
        val cover =
            withContext(Dispatchers.Default) {
                val px = IntArray(bmp.width * bmp.height)
                bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                RecapColors.read(px)
            }
        covers.put(url, cover)
        return cover.family
    }

    /** The words of the picture of [v], in the phone's language. */
    fun input(context: Context, v: RecapV6): V6PosterInput {
        val res = context.resources
        val locale = Locale.getDefault()
        val r = v.r
        val counts =
            listOf(
                res.getQuantityString(R.plurals.you_n_songs, r.songCount, r.songCount),
                res.getQuantityString(R.plurals.you_n_artists, r.artistCount, r.artistCount),
            ).joinToString("  ·  ")
        val lead = v.genres.top.firstOrNull()
        val c = v.persona.character
        return V6PosterInput(
            brand = context.getString(R.string.app_name),
            kicker = context.getString(R.string.you_recap_kicker).uppercase(locale),
            period = v.period,
            name = v.who.name,
            initial = v.who.initial,
            photo = v.who.photo != null,
            minutes = NumberFormat.getIntegerInstance().format(r.totalMs / 60_000),
            minutesLabel = context.getString(R.string.you_story_minutes).uppercase(locale),
            counts = counts,
            genreLabel = context.getString(R.string.recap6_genre_kicker).uppercase(locale),
            genre = lead?.let { RecapPersonaText.genre(context, it.genre) },
            genreShare = lead?.let { context.getString(R.string.recap6_genre_share, it.percent) }.orEmpty(),
            characterLabel = context.getString(R.string.recap6_character_kicker).uppercase(locale),
            character = c,
            characterName = RecapPersonaText.name(context, c),
            characterNo = "%02d / %02d".format(Locale.ROOT, c.ordinal + 1, RecapCharacter.entries.size),
            songsHeader = context.getString(if (r.songs.size >= 5) R.string.you_story_top5_songs else R.string.you_top_songs).uppercase(locale),
            songs = r.songs.take(5).map { it.song.title to it.song.artistNames },
            artistsHeader = context.getString(R.string.you_top_artists).uppercase(locale),
            artists = r.artists.take(5).map { it.name },
        )
    }

    /**
     * The picture of [v] at [scale] (1 = 1080 x 1920). The covers and photos are fetched together on the IO dispatcher
     * (twice the size they are drawn); laying out and drawing run on the default dispatcher.
     */
    suspend fun render(context: Context, v: RecapV6, scale: Float = 1f): Bitmap {
        val images = withContext(Dispatchers.IO) { images(context, v, scale) }
        return withContext(Dispatchers.Default) {
            val fonts = Fonts(context)
            val model = RecapPosterV6.build(input(context, v), v.palette, fonts.measure)
            draw(model, images, scale, fonts)
        }
    }

    /** The pictures by slot (RecapPosterLayout.SLOT_*); null where a song or artist has none or it fails to load. */
    private suspend fun images(context: Context, v: RecapV6, scale: Float): Array<Bitmap?> =
        coroutineScope {
            fun px(side: Float, min: Int) = max(min, (side * scale * 2f).roundToInt())
            fun fetch(url: String?, size: Int) = async { url?.let { loadBitmap(context, Thumbnail(it).sized(size), size) } }
            val jobs = arrayOfNulls<Deferred<Bitmap?>>(RecapPosterLayout.SLOTS)
            v.r.songs.take(5).forEachIndexed { i, s ->
                if (i == 0) jobs[RecapPosterLayout.SLOT_COVER] = fetch(s.song.thumbnailUrl, px(RecapPosterV6.COVER, 240))
                else jobs[RecapPosterLayout.SLOT_SONG + i] = fetch(s.song.thumbnailUrl, px(RecapPosterV6.THUMB, 96))
            }
            v.r.artists.take(5).forEachIndexed { i, a -> jobs[RecapPosterLayout.SLOT_ARTIST + i] = fetch(a.thumbnailUrl, px(RecapPosterV6.PHOTO, 96)) }
            jobs[RecapPosterLayout.SLOT_ME] = fetch(v.who.photo, px(312f, 192))
            Array(RecapPosterLayout.SLOTS) { jobs[it]?.await() }
        }

    /** The picture's text paints: one paint set up per face, size and spacing, the same for measuring and drawing. */
    private class Fonts(context: Context) {
        private val faces = PosterFace.entries.associateWith { f -> if (f.file != null) Gfx.font(context, f.file, f.weight) else Gfx.jakarta(context, f.weight) }
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)

        fun set(face: PosterFace, size: Float, tracking: Float): TextPaint {
            paint.typeface = faces[face] ?: Typeface.DEFAULT
            paint.textSize = size
            paint.letterSpacing = tracking
            paint.fontFeatureSettings = if (face.tabular) "tnum" else null
            // Plus Jakarta Sans is a variable font: without the axis it draws its default weight; the display face is static
            paint.fontVariationSettings = if (face.file != null) null else "'wght' ${face.weight}"
            return paint
        }

        val measure = TextMeasure { text, face, size, tracking -> if (text.isEmpty()) 0f else set(face, size, tracking).measureText(text) }
    }

    private fun draw(model: PosterModel, images: Array<Bitmap?>, scale: Float, fonts: Fonts): Bitmap {
        val bmp = Bitmap.createBitmap((model.width * scale).roundToInt(), (model.height * scale).roundToInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(scale, scale)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        for (op in model.ops) {
            when (op) {
                is PosterOp.Box -> {
                    p.color = op.color
                    c.drawRect(op.l, op.t, op.r, op.b, p)
                }
                is PosterOp.Round -> {
                    p.color = op.color
                    c.drawRoundRect(op.l, op.t, op.r, op.b, op.radius, op.radius, p)
                }
                is PosterOp.Disc -> {
                    p.color = op.color
                    c.drawCircle(op.cx, op.cy, op.r, p)
                }
                is PosterOp.Ring -> {
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = op.width
                    p.color = op.color
                    c.drawCircle(op.cx, op.cy, op.r, p)
                    p.style = Paint.Style.FILL
                }
                is PosterOp.Picture -> picture(c, p, images.getOrNull(op.slot), op)
                is PosterOp.Line -> {
                    if (op.text.isEmpty()) continue
                    val t = fonts.set(op.face, op.size, op.tracking)
                    t.color = op.color
                    c.drawText(op.text, op.left(t.measureText(op.text)), op.baseline, t)
                }
                is PosterOp.Mark -> mark(c, op.cx, op.cy, op.height, op.color)
                is PosterOp.Emblem -> emblem(c, op)
            }
        }
        // the covers and photos belong to the image loader's memory cache: never recycle them here
        return bmp
    }

    /** A picture cropped to fill its box with rounded corners; a quiet tile with the mark when it is missing. */
    private fun picture(c: Canvas, p: Paint, b: Bitmap?, op: PosterOp.Picture) {
        val box = RectF(op.l, op.t, op.r, op.b)
        if (b == null || b.isRecycled || b.width == 0 || b.height == 0) {
            // nothing at all: what lies under it shows (the letter under a profile photo)
            if (op.empty == 0) return
            p.color = op.empty
            c.drawRoundRect(box, op.radius, op.radius, p)
            if (op.emptyMark != 0) mark(c, box.centerX(), box.centerY(), box.height() * (if (box.height() < 120f) 0.42f else 0.28f), op.emptyMark)
            return
        }
        // a shader is drawn with the paint's alpha: make the paint opaque first
        p.color = android.graphics.Color.BLACK
        val shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val k = max(box.width() / b.width, box.height() / b.height)
        val m = Matrix()
        m.setScale(k, k)
        m.postTranslate(box.left + (box.width() - b.width * k) / 2f, box.top + (box.height() - b.height * k) / 2f)
        shader.setLocalMatrix(m)
        p.shader = shader
        c.drawRoundRect(box, op.radius, op.radius, p)
        p.shader = null
    }

    /** The Auvalys mark (the shared drawing), its box [height] tall, centred on ([cx], [cy]). */
    private fun mark(c: Canvas, cx: Float, cy: Float, height: Float, color: Int) {
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(c), Size(RecapPosterLayout.W, RecapPosterLayout.H)) {
            drawAuvalysMark(AuvalysMark.Look(ComposeColor(color)), scale = height / AuvalysMark.BOX_H, centre = Offset(cx, cy))
        }
    }

    /** An emblem, drawn with the story's own drawing on this canvas. */
    private fun emblem(c: Canvas, op: PosterOp.Emblem) {
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(c), Size(RecapPosterLayout.W, RecapPosterLayout.H)) {
            drawEmblem(op.character, EmblemColors(ComposeColor.Transparent, ComposeColor(op.ink), ComposeColor(op.ink), ComposeColor(op.cut)), Offset(op.l, op.t), op.side)
        }
    }
}
