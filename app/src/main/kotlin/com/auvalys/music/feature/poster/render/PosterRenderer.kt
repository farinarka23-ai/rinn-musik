package com.auvalys.music.feature.poster.render

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.util.LruCache
import com.auvalys.music.feature.poster.Background
import com.auvalys.music.feature.poster.CARD_H
import com.auvalys.music.feature.poster.CARD_W
import com.auvalys.music.feature.poster.CardState
import com.auvalys.music.feature.poster.LightColor
import com.auvalys.music.feature.poster.PosterDoc
import com.auvalys.music.feature.poster.PosterLayouts
import com.auvalys.music.feature.poster.StickerKind
import com.auvalys.music.feature.share.BrandMark
import com.auvalys.music.feature.share.Gfx
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** A bright spot of the photo, in photo pixels, with its strength 0..1. */
class Highlight(val x: Float, val y: Float, val strength: Float)

/** The photo and everything derived from it, at one resolution (the editor keeps a small one for the preview). */
class PhotoLayer(
    /** The photo as loaded (orientation applied), possibly scaled down from [fullW] x [fullH]. */
    val bitmap: Bitmap,
    val fullW: Int,
    val fullH: Int,
    /** The cut-out person (photo pixels with the matte as alpha, edges cleaned), or null. */
    val person: Bitmap? = null,
    /** The matte alone (ALPHA_8), for shadows and hit tests. */
    val mask: Bitmap? = null,
)

/** Everything a render needs besides the document. */
class RenderInput(
    val covers: List<Bitmap?>,
    val coverColors: CoverColors,
    val photo: PhotoLayer?,
    val highlights: List<Highlight>,
    val userStickers: Map<String, Bitmap>,
    val userStickerAlpha: Map<String, Bitmap>,
    val fonts: CardFonts,
    /** Bounds of the person in photo pixels (top 30 % is treated as the head), or null. */
    val personBox: RectF?,
    /**
     * A video with a cut-out: in the moving modes the person comes with every video frame ([VideoFrame.matte]), the
     * still's person ([PhotoLayer.person]) is only for the still.
     */
    val videoPerson: Boolean = false,
)

/**
 * The one software renderer for the poster (FEATURES.md 22): the editor preview, the moving preview and every export
 * (picture, video frames) draw with it through [PosterScene], so the poster looks the same on every Android version.
 * Drawing order per 22.7: background, cards, person shadow on cards, glints behind the person, person, glints on the
 * person, stickers, texts, grade/light/vignette/band/dither, bloom, streak, grain, the Auvalys mark. This class keeps
 * the caches the scenes share (card contents, glow masks, blurred photos and covers).
 */
class PosterRenderer {
    private val faces = LruCache<String, Bitmap>(14)
    private val blurredPhotos = LruCache<String, Bitmap>(2)
    private val coverBlur = LruCache<String, Bitmap>(2)

    fun clear() {
        synchronized(faces) { faces.evictAll() }
        synchronized(blurredPhotos) { blurredPhotos.evictAll() }
        synchronized(coverBlur) { coverBlur.evictAll() }
        synchronized(glowMasks) { glowMasks.evictAll() }
    }

    /** Inner-glow masks of the card glass, per corner radius and size. */
    internal val glowMasks = LruCache<String, Bitmap>(6)

    /**
     * Renders [doc] into a new bitmap of [outScale] x the poster size. [full] = export quality (depth of field, more
     * thickness slices); [lite] = the lighter preview of weak phones.
     */
    fun render(doc: PosterDoc, input: RenderInput, outScale: Float, full: Boolean, lite: Boolean = false): Bitmap {
        val ow = max(1, (doc.w * outScale).roundToInt())
        val oh = max(1, (doc.h * outScale).roundToInt())
        val scene = PosterScene(this, doc, input, ow, oh, full, lite, SceneMode.STILL)
        val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
        try {
            scene.draw(out, com.auvalys.music.feature.poster.motion.MotionPose.rest(doc.cards))
        } finally {
            scene.release()
        }
        return out
    }

    /** The cached content of card [i] at [kBucket] pixels per card unit (with depth of field when [dofPx] > 0). */
    internal fun cardContent(doc: PosterDoc, input: RenderInput, i: Int, tint: Int, kBucket: Float, dofPx: Float): Bitmap? {
        val song = doc.songs.getOrNull(i) ?: return null
        val g = doc.glass
        val key = "${song.id}|${input.covers.getOrNull(i) != null}|${g.corners}|$kBucket|${(dofPx * 2).roundToInt()}|$tint"
        return synchronized(faces) {
            faces.get(key) ?: run {
                val f = CardPainter.content(song, input.covers.getOrNull(i), tint, g, kBucket, input.fonts) { cv, box -> Gfx.drawLogo(cv, box, 0xFF6FE3F2.toInt(), 0xFF2F8FE0.toInt(), 0xFFE9EEF6.toInt()) }
                val done = if (dofPx >= 0.8f) blurKeepAlpha(f, dofPx).also { f.recycle() } else f
                faces.put(key, done)
                done
            }
        }
    }

    internal fun glowMask(doc: PosterDoc, kBucket: Float): Bitmap {
        val k = (kBucket * 0.5f).coerceIn(0.1f, 1f)
        val key = "${doc.glass.corners}|$k"
        return synchronized(glowMasks) { glowMasks.get(key) ?: CardPainter.innerGlowMask(doc.glass, k).also { glowMasks.put(key, it) } }
    }

    /** The background and the card light gels (step 1 of 22.7) onto [c] (poster coordinates, [s] output px per poster px). */
    internal fun drawBackground(c: Canvas, doc: PosterDoc, input: RenderInput, photo: PhotoLayer?, s: Float, photoM: Matrix?, cached: Boolean, gels: Boolean = true) {
        val w = doc.w
        val h = doc.h
        val photoShown = photo != null && doc.background == Background.ORIGINAL
        if (photoShown) {
            drawPhoto(c, doc, photo!!, s, photoM, cached)
        } else {
            when (doc.background) {
                Background.ORIGINAL, Background.PLAIN ->
                    if (doc.background == Background.ORIGINAL) {
                        val focus = cardsCentroid(doc)
                        Backdrop.studio(c, w, h, input.coverColors, focus.x, focus.y)
                    } else {
                        Backdrop.plain(c, input.coverColors)
                    }
                Background.BLURRED_COVER -> {
                    val cover = input.covers.firstOrNull()
                    if (cover != null) {
                        val key = doc.songs.first().id
                        val small = synchronized(coverBlur) { coverBlur.get(key) ?: Backdrop.preBlur(cover).also { coverBlur.put(key, it) } }
                        Backdrop.blurredCover(c, w, h, small)
                    } else {
                        Backdrop.gradient(c, w, h, input.coverColors)
                    }
                }
                Background.GRADIENT -> Backdrop.gradient(c, w, h, input.coverColors)
            }
        }
        if (gels) drawGels(c, doc, input, photo)
    }

    /** The card light: two soft gels of light screened over the background (22.6). */
    internal fun drawGels(c: Canvas, doc: PosterDoc, input: RenderInput, photo: PhotoLayer?) {
        val tints = doc.songs.indices.map { input.coverColors.main.getOrElse(it) { 0xFF6F9CC8.toInt() } }
        val photoShown = photo != null && doc.background == Background.ORIGINAL
        val lightA: Int
        val lightB: Int
        val fixed = doc.photo.lightColor.argb
        if (fixed != null) {
            lightA = fixed.toInt()
            lightB = fixed.toInt()
        } else {
            val fallback = if (photo != null) Gfx.mean(photo.bitmap) else 0xFF6F9CC8.toInt()
            lightA = Backdrop.gelColor(tints.getOrNull(0) ?: fallback)
            lightB = Backdrop.gelColor(tints.getOrNull(1) ?: tints.getOrNull(0) ?: fallback)
        }
        Backdrop.cardLight(c, doc.w, doc.h, lightA, lightB, doc.photo.cardLight * (if (photoShown) 0.22f else 0.30f))
    }

    // ---- photo ---------------------------------------------------------------------------------------------------

    /** Where the photo sits on the poster: its matrix for a bitmap drawn from it. */
    fun photoMatrix(doc: PosterDoc, layer: PhotoLayer, bmp: Bitmap): Matrix = photoMatrix(doc, layer.fullW, layer.fullH, bmp.width, bmp.height)

    /** The same for a picture of [bmpW] x [bmpH] px showing a photo or video of [fullW] x [fullH] (a playing video). */
    fun photoMatrix(doc: PosterDoc, fullW: Int, fullH: Int, bmpW: Int, bmpH: Int): Matrix {
        val p = doc.photo
        val rot = ((p.rotation % 360) + 360) % 360
        val rw = if (rot % 180 == 0) fullW else fullH
        val rh = if (rot % 180 == 0) fullH else fullW
        val base = max(doc.w / rw.toFloat(), doc.h / rh.toFloat())
        val sc = base * p.zoom
        return Matrix().apply {
            setTranslate(-bmpW / 2f, -bmpH / 2f)
            postScale(fullW / bmpW.toFloat() * (if (p.mirror) -1f else 1f), fullH / bmpH.toFloat())
            postRotate(rot.toFloat())
            postScale(sc, sc)
            postTranslate(doc.w / 2f + p.panX, doc.h / 2f + p.panY)
        }
    }

    /** The photo's rectangle on the poster. */
    fun photoRect(doc: PosterDoc, layer: PhotoLayer): RectF {
        val r = RectF(0f, 0f, layer.bitmap.width.toFloat(), layer.bitmap.height.toFloat())
        photoMatrix(doc, layer, layer.bitmap).mapRect(r)
        return r
    }

    /**
     * The photo (or a video frame) as the background: [matrix] places its bitmap (default: [photoMatrix]); [cached]
     * keeps the blurred copies for the next render (not for video frames, which change every time).
     */
    internal fun drawPhoto(c: Canvas, doc: PosterDoc, layer: PhotoLayer, s: Float, matrix: Matrix? = null, cached: Boolean = true) {
        val p = doc.photo
        val m = matrix ?: photoMatrix(doc, layer, layer.bitmap)
        val rect = RectF(0f, 0f, layer.bitmap.width.toFloat(), layer.bitmap.height.toFloat()).also { m.mapRect(it) }
        val covers = rect.left <= 1f && rect.top <= 1f && rect.right >= doc.w - 1f && rect.bottom >= doc.h - 1f
        val blurPx = 36f * p.blur
        val src =
            if (blurPx >= 0.8f) {
                val unit = mapScale(m)
                val key = "${System.identityHashCode(layer.bitmap)}|${(blurPx * 4).roundToInt()}"
                if (cached) {
                    synchronized(blurredPhotos) { blurredPhotos.get(key) ?: Gfx.blurred(layer.bitmap, blurPx / unit, keepSize = true).also { blurredPhotos.put(key, it) } }
                } else {
                    Gfx.blurred(layer.bitmap, blurPx / unit, keepSize = true)
                }
            } else {
                layer.bitmap
            }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        if (!covers) {
            // a framed print over a blurred 1.3x copy of itself with 42 % black
            val key = "${System.identityHashCode(layer.bitmap)}|frame"
            val makeBg = { Gfx.blurred(Bitmap.createScaledBitmap(layer.bitmap, 64, max(8, 64 * layer.bitmap.height / max(1, layer.bitmap.width)), true), 3f, keepSize = false) }
            val bg = if (cached) synchronized(blurredPhotos) { blurredPhotos.get(key) ?: makeBg().also { blurredPhotos.put(key, it) } } else makeBg()
            val dst = RectF(0f, 0f, doc.w.toFloat(), doc.h.toFloat()).apply { inset(-doc.w * 0.15f, -doc.h * 0.15f) }
            Gfx.drawCrop(c, bg, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
            c.drawColor(Gfx.withAlpha(Color.BLACK, 0.42f))
            c.drawRoundRect(RectF(rect).apply { offset(0f, 18f) }, 34f, 34f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Gfx.withAlpha(Color.BLACK, 0.5f); maskFilter = BlurMaskFilter(40f, BlurMaskFilter.Blur.NORMAL) })
            c.save()
            c.clipPath(Path().apply { addRoundRect(rect, 34f, 34f, Path.Direction.CW) })
            c.drawBitmap(src, m, paint)
            if (p.dim > 0f) c.drawColor(Gfx.withAlpha(Color.BLACK, p.dim))
            c.restore()
            if (!cached) bg.recycle()
        } else {
            c.drawBitmap(src, m, paint)
            if (p.dim > 0f) c.drawColor(Gfx.withAlpha(Color.BLACK, p.dim))
        }
        if (!cached && src !== layer.bitmap) src.recycle()
    }

    /** How many poster px one bitmap px covers under [m] (average of both axes). */
    internal fun mapScale(m: Matrix): Float {
        val pts = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f)
        m.mapPoints(pts)
        return ((hypot(pts[2] - pts[0], pts[3] - pts[1]) + hypot(pts[4] - pts[0], pts[5] - pts[1])) / 2f).coerceAtLeast(1e-4f)
    }

    internal fun cardsCentroid(doc: PosterDoc): PointF {
        if (doc.cards.isEmpty()) return PointF(doc.w / 2f, doc.h * 0.45f)
        return PointF(doc.cards.map { it.x }.average().toFloat(), doc.cards.map { it.y }.average().toFloat())
    }

    internal fun blurKeepAlpha(src: Bitmap, r: Float): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        Gfx.blurInPlace(out, max(1, (r / 1.73f).roundToInt()))
        // keep the crisp outline of the card: only the inside gets soft
        val c = Canvas(out)
        c.drawBitmap(src, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        return out
    }

    internal fun sampleBrightness(bmp: Bitmap, x: Float, y: Float): Float {
        var sum = 0f
        var n = 0
        val r = max(2, (bmp.width / 60))
        for (dy in -1..1) for (dx in -1..1) {
            val px = (x + dx * r).roundToInt()
            val py = (y + dy * r).roundToInt()
            if (px !in 0 until bmp.width || py !in 0 until bmp.height) continue
            val col = bmp.getPixel(px, py)
            sum += (0.2126f * Color.red(col) + 0.7152f * Color.green(col) + 0.0722f * Color.blue(col)) / 255f
            n++
        }
        return if (n == 0) 0f else sum / n
    }

    // ---- glints and streak ----------------------------------------------------------------------------------------

    /** A glint at rest; [card] is the card it sits on (-1: on the photo), so a moving card carries its glint along. */
    class Glint(val x: Float, val y: Float, val length: Float, val alpha: Float, val onPerson: Boolean, val strength: Float, val card: Int = -1) {
        fun at(x: Float, y: Float) = Glint(x, y, length, alpha, onPerson, strength, card)
    }

    private class Candidate(val x: Float, val y: Float, val strength: Float, val fromCard: Boolean, val card: Int = -1)

    /** Alpha of the person matte at a poster point (0..1), or 0 without a cut-out. */
    fun personAlphaAt(input: RenderInput, photoM: Matrix?, x: Float, y: Float): Float {
        val layer = input.photo ?: return 0f
        val mask = layer.mask ?: return 0f
        val m = photoM ?: return 0f
        val inv = Matrix()
        val mm = Matrix(m).apply { preScale(layer.bitmap.width / mask.width.toFloat(), layer.bitmap.height / mask.height.toFloat()) }
        if (!mm.invert(inv)) return 0f
        val pt = floatArrayOf(x, y)
        inv.mapPoints(pt)
        val px = pt[0].toInt()
        val py = pt[1].toInt()
        if (px !in 0 until mask.width || py !in 0 until mask.height) return 0f
        return (mask.getPixel(px, py) ushr 24) / 255f
    }

    /** The glints of the poster (deterministic: the same document always gives the same glints). */
    fun glints(doc: PosterDoc, input: RenderInput, photoM: Matrix?): List<Glint> {
        val sp = doc.look.sparkle
        if (sp <= 0.01f) return emptyList()
        val cands = ArrayList<Candidate>()
        val light = Math.toRadians(doc.glass.shadowDirection.toDouble() + 180.0)
        val lx = cos(light).toFloat()
        val ly = sin(light).toFloat()
        // card edges facing the light
        if (sp >= 0.25f) {
            doc.cards.forEachIndexed { ci, card ->
                val corners = cardCorners(card, doc)
                val best = corners.maxByOrNull { (it.x - card.x) * lx + (it.y - card.y) * ly } ?: return@forEachIndexed
                val ix = best.x + (card.x - best.x) * 0.06f
                val iy = best.y + (card.y - best.y) * 0.06f
                cands += Candidate(ix, iy, 0.75f + 0.25f * card.lift, true, ci)
            }
        }
        // real highlights of the photo
        val layer = input.photo
        if (layer != null && photoM != null) {
            val toPoster = Matrix(photoM).apply { preScale(layer.bitmap.width / layer.fullW.toFloat(), layer.bitmap.height / layer.fullH.toFloat()) }
            val pts = FloatArray(2)
            for (hl in input.highlights) {
                pts[0] = hl.x
                pts[1] = hl.y
                toPoster.mapPoints(pts)
                val visible = doc.background == Background.ORIGINAL || personAlphaAt(input, photoM, pts[0], pts[1]) > 0.5f
                if (visible) cands += Candidate(pts[0], pts[1], hl.strength, false)
            }
        }
        val head = headRect(input, photoM)
        val bandTop = doc.h - doc.shape.markBand.toFloat()
        val valid =
            cands.filter { cd ->
                cd.x in 0f..doc.w.toFloat() && cd.y in 0f..bandTop &&
                    (head == null || !head.contains(cd.x, cd.y)) &&
                    !overCardText(doc, cd.x, cd.y)
            }.sortedByDescending { it.strength }
        val total = (1 + 13 * sp).roundToInt()
        val heroes = 1 + (2 * sp).roundToInt()
        val spacing = 90f - 22f * sp
        val rnd = Random(doc.songs.hashCode() * 31 + doc.shape.ordinal)
        val picked = ArrayList<Glint>()
        for (cd in valid) {
            if (picked.size >= total) break
            val hero = picked.count { it.length > 60f } < heroes
            val minDist = if (hero) 300f else spacing
            if (picked.any { hypot(it.x - cd.x, it.y - cd.y) < (if (hero && it.length > 60f) minDist else spacing) }) continue
            val onPerson = personAlphaAt(input, photoM, cd.x, cd.y) > 0.5f
            if (onPerson && cd.strength < 0.5f) continue
            var len = if (hero) 70f + 120f * sp else 12f + (30f + 50f * sp) * cd.strength * (0.5f + 0.5f * rnd.nextFloat())
            if (onPerson) len = min(len, 34f)
            picked += Glint(cd.x, cd.y, len, (0.55f + 0.45f * cd.strength).coerceAtMost(1f), onPerson, cd.strength, cd.card)
        }
        return picked
    }

    private fun cardCorners(card: CardState, doc: PosterDoc): List<PointF> {
        val m = CardPainter.matrix(card, doc.glass, CARD_W.toInt(), CARD_H.toInt())
        val r = CardPainter.radius(doc.glass) * 0.45f
        val pts = floatArrayOf(r, r, CARD_W - r, r, CARD_W - r, CARD_H - r, r, CARD_H - r)
        m.mapPoints(pts)
        return List(4) { PointF(pts[it * 2], pts[it * 2 + 1]) }
    }

    /** True when the point lies over the texts or controls of a card (local y below the cover). */
    private fun overCardText(doc: PosterDoc, x: Float, y: Float): Boolean {
        for (card in doc.cards) {
            if (!PosterLayouts.bounds(card).contains(x, y)) continue
            val inv = Matrix()
            if (!CardPainter.matrix(card, doc.glass, CARD_W.toInt(), CARD_H.toInt()).invert(inv)) continue
            val p = floatArrayOf(x, y)
            inv.mapPoints(p)
            if (p[0] in 0f..CARD_W && p[1] in 430f..CARD_H) return true
        }
        return false
    }

    internal fun headRect(input: RenderInput, photoM: Matrix?): RectF? {
        val box = input.personBox ?: return null
        val layer = input.photo ?: return null
        val m = photoM ?: return null
        val head = RectF(box.left + box.width() * 0.18f, box.top, box.right - box.width() * 0.18f, box.top + box.height() * 0.30f)
        val toPoster = Matrix(m).apply { preScale(layer.bitmap.width / layer.fullW.toFloat(), layer.bitmap.height / layer.fullH.toFloat()) }
        toPoster.mapRect(head)
        return head
    }

    internal fun drawStreak(c: Canvas, doc: PosterDoc, input: RenderInput, photoM: Matrix?, glints: List<Glint>, personAt: ((Float, Float) -> Float)? = null) {
        val amount = doc.look.streak
        // a video's person moves: [personAt] tells where it is in this frame
        val alphaAt = personAt ?: { x: Float, y: Float -> personAlphaAt(input, photoM, x, y) }
        if (amount <= 0.01f || (personAt == null && input.photo?.mask == null)) return
        val src = glints.maxByOrNull { it.strength } ?: return
        if (src.strength < 0.45f) return
        val len = doc.w * (0.1f + 0.32f * amount) * src.strength
        // the streak stops 32 px before the person on either side
        fun reach(dir: Int): Float {
            var d = 4f
            while (d < len) {
                if (alphaAt(src.x + dir * d, src.y) > 0.5f) return max(0f, d - 32f)
                d += 6f
            }
            return len
        }
        val left = src.x - reach(-1)
        val right = src.x + reach(1)
        val tint = when (doc.look.grade) { com.auvalys.music.feature.poster.Grade.WARM, com.auvalys.music.feature.poster.Grade.FILM -> 0xFFFFC99A.toInt() else -> 0xFF9CC8FF.toInt() }
        Effects.drawStreak(c, src.x, src.y, left, right, (0.55f + 0.45f * amount) * src.strength, tint)
    }

    companion object {
        /** True when a light colour or Automatic. */
        @Suppress("unused")
        fun isAuto(l: LightColor) = l == LightColor.AUTO

        @Suppress("unused")
        private fun near(a: Float, b: Float) = abs(a - b) < 1e-3f
    }
}
