package com.auvalys.music.feature.poster.render

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import com.auvalys.music.feature.poster.Background
import com.auvalys.music.feature.poster.CARD_H
import com.auvalys.music.feature.poster.CARD_W
import com.auvalys.music.feature.poster.CardState
import com.auvalys.music.feature.poster.PosterDoc
import com.auvalys.music.feature.poster.PosterLayouts
import com.auvalys.music.feature.poster.StickerKind
import com.auvalys.music.feature.poster.motion.MotionPose
import com.auvalys.music.feature.poster.motion.PosterMotion
import com.auvalys.music.feature.share.BrandMark
import com.auvalys.music.feature.share.Gfx
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** What a [PosterScene] draws for. */
enum class SceneMode {
    /** One picture at rest (the editor preview and the picture export). */
    STILL,

    /** Frames of a moving poster over a photo or a backdrop (the parts that never change are made once). */
    MOTION,

    /**
     * Frames of a video poster: the video frame comes with every frame ([PosterScene.draw]'s `video`). Also the editor's
     * moving preview of a video with a cut-out person, which draws from the cut-out's own small frames.
     */
    VIDEO_EXPORT,

    /** The editor's moving preview of a video poster: a clear background (the video plays under it on screen). */
    VIDEO_PREVIEW,
}

/**
 * A video frame for the moving modes: upright, possibly smaller than the video ([fullW] x [fullH]); with a cut-out
 * person its [matte] (it covers the whole frame at its own size).
 */
class VideoFrame(val bitmap: Bitmap, val fullW: Int, val fullH: Int, val matte: FrameMatte? = null)

/** The person's matte of one video frame: [w] x [h] bytes of alpha (FEATURES.md 22.12). */
class FrameMatte(val alpha: ByteArray, val w: Int, val h: Int)

/**
 * One poster ready to draw, at one output size (FEATURES.md 22.7 and 22.12). [draw] makes a frame for a [MotionPose]:
 * the still is the pose at rest, a moving poster draws one pose per frame. For the moving modes the parts that do not
 * change are prepared once (the background with its card light, the frosted background, each card's shadow, the cut-out
 * person and its shadow, runs of stickers and the texts) and only placed per frame; the glass of every card, its light,
 * the glints, the Kilau stickers, the colour grade, glow and grain are drawn fresh every frame, so the glass shows what
 * is behind it right now. Not thread-safe: one scene per drawing thread (the caches of [renderer] are shared safely).
 */
class PosterScene(
    private val renderer: PosterRenderer,
    val doc: PosterDoc,
    private val input: RenderInput,
    val ow: Int,
    val oh: Int,
    private val full: Boolean,
    private val lite: Boolean,
    val mode: SceneMode,
) {
    private val w = doc.w
    private val h = doc.h
    private val sx = ow / w.toFloat()
    private val sy = oh / h.toFloat()
    private val s = sx
    private val g = doc.glass
    private val tints = doc.songs.indices.map { input.coverColors.main.getOrElse(it) { 0xFF6F9CC8.toInt() } }
    private val photo = input.photo
    private val photoM: Matrix? = photo?.let { renderer.photoMatrix(doc, it, it.bitmap) }
    private val moving = mode != SceneMode.STILL
    private val videoShown = (mode == SceneMode.VIDEO_EXPORT || mode == SceneMode.VIDEO_PREVIEW) && doc.background == Background.ORIGINAL

    /** The cut-out person comes with every video frame (a video with a cut-out) instead of the still's person. */
    private val framePerson = moving && input.videoPerson
    private val lightDeg = g.shadowDirection + 180f
    private val frostRadius = (6f + 42f * g.frost) * s
    // a moving poster draws every frame: fewer slices of the glass edge (it is thin and moves)
    private val slices = if (lite) 3 else if (moving) 4 else if (full) 7 else 5

    /**
     * Time spent per part of [draw] (ns): background, shadows, glass bodies, cards, the person's shadow, glints and
     * person, front, grade, glow and mark.
     */
    val stageNanos = LongArray(10)
    var frames = 0
        private set

    /** The background with its card light (moving modes over a photo or backdrop). */
    private var bgLayer: Bitmap? = null

    /** The card light alone at a quarter of the size, screened over every video frame (it is soft). */
    private var gelLayer: Bitmap? = null

    /** The frosted background (moving modes): from [bgLayer], or from the video's still frame for the preview. */
    private var staticFrost: GlassBody.Frost? = null
    private val bodies = List(doc.cards.size) { GlassBody.Buffer() }
    private val shadows = arrayOfNulls<Sprite>(doc.cards.size)
    private var person: Sprite? = null
    private var personShadow: Sprite? = null
    private var coverage: Bitmap? = null

    // a video frame's person: its matte and the matte blurred for the shadow as small ARGB pictures (Android scales an
    // alpha-only picture through a slow path), reused frame after frame
    private var matteBmp: Bitmap? = null
    private var shadowBmp: Bitmap? = null
    private var shadowBytes = ByteArray(0)
    private var argb = IntArray(0)
    private var blurA = IntArray(0)
    private var blurB = IntArray(0)

    /** The person's box in the matte (px) of the frame being drawn, or empty. */
    private val matteBox = android.graphics.Rect()

    // the video person's shadow on the cards is soft: it is put together at half the output size
    private var halfShadow: Bitmap? = null
    private var halfCover: Bitmap? = null
    private val front = ArrayList<Front>()
    private val restInverse = doc.cards.map { c -> Matrix().also { CardPainter.matrix(c, g, CARD_W.toInt(), CARD_H.toInt()).invert(it) } }
    private val overlapsEarlier = BooleanArray(doc.cards.size)
    private var glints: List<PosterRenderer.Glint> = emptyList()
    private val tipTint = Effects.glintTint(doc.look.grade)
    private val gradeMap: Effects.GradeMap? =
        if (moving) Effects.GradeMap(ow, oh, w, h, s, doc.look.grade, doc.look.keyLight, g.shadowDirection, doc.vignette, doc.shape.bandStart) else null

    /** A picture placed in output pixels at ([left], [top]). */
    private class Sprite(val bitmap: Bitmap, val left: Int, val top: Int)

    /** A piece of the stickers-and-texts layer: a prepared run, or a Kilau sticker drawn live (it twinkles). */
    private sealed interface Front {
        class Run(val sprite: Sprite) : Front

        class Sparkle(val index: Int) : Front
    }

    init {
        val rests = doc.cards.map { PosterLayouts.bounds(it) }
        for (i in doc.cards.indices) for (j in 0 until i) if (RectF.intersects(rests[i], rests[j])) overlapsEarlier[i] = true
        if (moving) prepare()
    }

    private fun prepare() {
        // background, once
        if (!videoShown) {
            val bg = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
            val c = Canvas(bg).apply { scale(sx, sy) }
            renderer.drawBackground(c, doc, input, photo, s, photoM, cached = true)
            bgLayer = bg
            staticFrost = GlassBody.Frost(Gfx.blurred(bg, frostRadius, keepSize = false), Matrix())
        } else if (mode == SceneMode.VIDEO_PREVIEW && photo != null) {
            // the preview's glass shows the video's still frame (the export shows every frame)
            val bg = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
            val c = Canvas(bg).apply { scale(sx, sy) }
            renderer.drawBackground(c, doc, input, photo, s, photoM, cached = true)
            staticFrost = GlassBody.Frost(Gfx.blurred(bg, frostRadius, keepSize = false), Matrix())
            bg.recycle()
        }
        staticFrost?.let { f -> f.toPoster.setScale(w / f.w.toFloat(), h / f.h.toFloat()) }
        if (mode == SceneMode.VIDEO_EXPORT && videoShown && doc.photo.cardLight > 0.01f) {
            val gl = Bitmap.createBitmap(max(2, ow / 4), max(2, oh / 4), Bitmap.Config.ARGB_8888)
            val c = Canvas(gl).apply {
                drawColor(Color.BLACK)
                scale(gl.width / w.toFloat(), gl.height / h.toFloat())
            }
            renderer.drawGels(c, doc, input, photo)
            gelLayer = gl
        }
        // card shadows at rest
        doc.cards.forEachIndexed { i, card ->
            if (g.shadowStrength <= 0.01f) return@forEachIndexed
            val b = PosterLayouts.bounds(card)
            val length = (4f + 80f * g.shadowDistance) * (0.2f + 1.6f * card.lift) * (0.6f + 0.4f * card.scale) + 30f
            val blur = (3f + 34f * g.shadowBlur) * (0.5f + 1.1f * card.lift) * 3f + 30f
            b.inset(-(length + blur), -(length + blur))
            shadows[i] = sprite(b) { c -> CardPainter.drawShadow(c, card, g, tints[i], s) }
        }
        // the cut-out person and its shadow on the cards
        val pl = photo?.person
        val mask = photo?.mask
        if (pl != null && mask != null && photoM != null && mode == SceneMode.MOTION && !framePerson) {
            val pm = Matrix(photoM).apply { preScale(photo.bitmap.width / pl.width.toFloat(), photo.bitmap.height / pl.height.toFloat()) }
            val r = RectF(0f, 0f, pl.width.toFloat(), pl.height.toFloat()).also { pm.mapRect(it) }
            person = sprite(r) { c -> c.drawBitmap(pl, pm, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)) }
            if (doc.cards.isNotEmpty()) {
                val a = Math.toRadians(g.shadowDirection.toDouble())
                val maskM = Matrix(photoM).apply { preScale(photo.bitmap.width / mask.width.toFloat(), photo.bitmap.height / mask.height.toFloat()); postTranslate(cos(a).toFloat() * 26f, sin(a).toFloat() * 26f) }
                val unit = renderer.mapScale(maskM)
                val sr = RectF(0f, 0f, mask.width.toFloat(), mask.height.toFloat()).also { maskM.mapRect(it) }.apply { inset(-80f, -80f) }
                personShadow = sprite(sr) { c ->
                    c.drawBitmap(mask, maskM, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        color = Gfx.withAlpha(Color.BLACK, 0.6f)
                        maskFilter = BlurMaskFilter(max(0.5f, 22f / unit), BlurMaskFilter.Blur.NORMAL)
                    })
                }
                coverage = Bitmap.createBitmap(ow, oh, Bitmap.Config.ALPHA_8)
            }
        }
        if (framePerson && doc.cards.isNotEmpty()) {
            halfShadow = Bitmap.createBitmap(max(1, (ow + 1) / 2), max(1, (oh + 1) / 2), Bitmap.Config.ARGB_8888)
            halfCover = Bitmap.createBitmap(max(1, (ow + 1) / 2), max(1, (oh + 1) / 2), Bitmap.Config.ALPHA_8)
        }
        // stickers in runs (Kilau stickers stay live), then all texts in one run
        var runStart = -1
        fun closeRun(end: Int) {
            if (runStart < 0) return
            val items = doc.stickers.subList(runStart, end)
            val box = RectF()
            for (st in items) box.union(stickerBox(st))
            sprite(box) { c -> for (st in items) drawStickerAt(c, st, 0f, 0f, 1f, 0f, null) }?.let { front += Front.Run(it) }
            runStart = -1
        }
        doc.stickers.forEachIndexed { i, st ->
            if (st.kind == StickerKind.SPARKLE) {
                closeRun(i)
                front += Front.Sparkle(i)
            } else if (runStart < 0) {
                runStart = i
            }
        }
        closeRun(doc.stickers.size)
        if (doc.texts.isNotEmpty()) {
            val box = RectF()
            for (t in doc.texts) {
                val l = Decorations.look(t, input.coverColors.main)
                val half = (l.width + l.height) * 0.75f + 40f
                box.union(RectF(t.x - half, t.y - half, t.x + half, t.y + half))
            }
            sprite(box) { c -> for (t in doc.texts) Decorations.drawText(c, t, input.coverColors.main) }?.let { front += Front.Run(it) }
        }
        // over a video the glints come from the cards only, and a moving person never carries one
        glints = renderer.glints(doc, input, if (videoShown || framePerson) null else photoM)
    }

    private fun stickerBox(st: com.auvalys.music.feature.poster.StickerItem): RectF {
        val user = if (st.kind == StickerKind.USER) input.userStickers[st.userId] else null
        val (bw, bh) = Decorations.stickerSize(st, user)
        val half = (bw + bh) * 0.62f + 24f
        return RectF(st.x - half, st.y - half, st.x + half, st.y + half)
    }

    /** Draws [draw] (poster coordinates) into a sprite covering [box] (poster px), cut to the frame; null when empty. */
    private fun sprite(box: RectF, draw: (Canvas) -> Unit): Sprite? {
        val l = floor(box.left * sx).toInt().coerceIn(0, ow)
        val t = floor(box.top * sy).toInt().coerceIn(0, oh)
        val r = ceil(box.right * sx).toInt().coerceIn(0, ow)
        val b = ceil(box.bottom * sy).toInt().coerceIn(0, oh)
        if (r - l < 1 || b - t < 1) return null
        val bmp = Bitmap.createBitmap(r - l, b - t, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.translate(-l.toFloat(), -t.toFloat())
        c.scale(sx, sy)
        draw(c)
        return Sprite(bmp, l, t)
    }

    /** Draws [sp] with [m] (poster coordinates) on top of the poster-scaled canvas [c]. */
    private fun place(c: Canvas, sp: Sprite, m: Matrix?, paint: Paint? = null) {
        val mm = Matrix().apply {
            setTranslate(sp.left.toFloat(), sp.top.toFloat())
            postScale(1f / sx, 1f / sy)
            if (m != null) postConcat(m)
        }
        c.drawBitmap(sp.bitmap, mm, paint ?: Paint(Paint.FILTER_BITMAP_FLAG))
    }

    /** The background's drift of [pose] (poster coordinates), or null at rest. */
    private fun drift(pose: MotionPose): Matrix? {
        if (pose.still || (pose.bgZoom == 1f && pose.bgDx == 0f && pose.bgDy == 0f)) return null
        return Matrix().apply {
            setTranslate(-pose.bgCx, -pose.bgCy)
            postScale(pose.bgZoom, pose.bgZoom)
            postTranslate(pose.bgCx + pose.bgDx, pose.bgCy + pose.bgDy)
        }
    }

    /**
     * Draws the frame of [pose] into [out] ([ow] x [oh]). [video] is the current video frame ([SceneMode.VIDEO_EXPORT]).
     */
    fun draw(out: Bitmap, pose: MotionPose, video: VideoFrame? = null) {
        frames++
        var tick = System.nanoTime()
        fun lap(stage: Int) {
            val now = System.nanoTime()
            stageNanos[stage] += now - tick
            tick = now
        }
        val c = Canvas(out)
        c.scale(sx, sy)
        val drift = drift(pose)
        val cards = pose.cards
        // a video frame's person: placed like its frame (with the drift)
        val fm = if (framePerson && video != null) video.matte else null
        val frameM = if (fm != null) renderer.photoMatrix(doc, PhotoLayer(video!!.bitmap, video.fullW, video.fullH), video.bitmap).apply { if (drift != null) postConcat(drift) } else null
        val matteM = if (fm != null) Matrix(frameM).apply { preScale(video!!.bitmap.width / fm.w.toFloat(), video.bitmap.height / fm.h.toFloat()) } else null
        if (fm != null) matteBmp = upload(matteBmp, fm.alpha, fm.w, fm.h, matteBox)

        // 1. background (with the card light)
        var frameFrost: GlassBody.Frost? = null
        when {
            mode == SceneMode.STILL -> {
                renderer.drawBackground(c, doc, input, photo, s, photoM, cached = true)
                frameFrost = GlassBody.Frost(Gfx.blurred(out, frostRadius, keepSize = false), Matrix())
            }
            bgLayer != null -> {
                out.eraseColor(Color.BLACK)
                place(c, Sprite(bgLayer!!, 0, 0), drift)
            }
            mode == SceneMode.VIDEO_EXPORT && video != null -> {
                out.eraseColor(Color.BLACK)
                val layer = PhotoLayer(video.bitmap, video.fullW, video.fullH)
                val m = renderer.photoMatrix(doc, layer, video.bitmap).apply { if (drift != null) postConcat(drift) }
                renderer.drawBackground(c, doc, input, layer, s, m, cached = false, gels = gelLayer == null)
                gelLayer?.let { gl -> c.drawBitmap(gl, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }) }
                frameFrost = GlassBody.Frost(Gfx.blurred(out, frostRadius, keepSize = false), Matrix())
            }
            else -> {
                // the preview over a playing video: a clear background with the dim, the card light and the vignette;
                // a video smaller than the poster sits in its framed print, the video showing through the print
                out.eraseColor(Color.TRANSPARENT)
                val ph = photo
                var print: RectF? = null
                if (ph != null && photoM != null) {
                    val m = Matrix(photoM).apply { if (drift != null) postConcat(drift) }
                    val r = RectF(0f, 0f, ph.bitmap.width.toFloat(), ph.bitmap.height.toFloat()).also { m.mapRect(it) }
                    if (!(r.left <= 1f && r.top <= 1f && r.right >= w - 1f && r.bottom >= h - 1f)) {
                        renderer.drawPhoto(c, doc, ph, s, m, cached = true)
                        c.drawRoundRect(r, 34f, 34f, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
                        print = r
                    }
                }
                if (doc.photo.dim > 0f) {
                    if (print != null) {
                        c.save()
                        c.clipPath(android.graphics.Path().apply { addRoundRect(print, 34f, 34f, android.graphics.Path.Direction.CW) })
                        c.drawColor(Gfx.withAlpha(Color.BLACK, doc.photo.dim))
                        c.restore()
                    } else {
                        c.drawColor(Gfx.withAlpha(Color.BLACK, doc.photo.dim))
                    }
                }
                Backdrop.cardLight(c, w, h, Backdrop.gelColor(tints.getOrNull(0) ?: 0xFF6F9CC8.toInt()), Backdrop.gelColor(tints.getOrNull(1) ?: tints.getOrNull(0) ?: 0xFF6F9CC8.toInt()), doc.photo.cardLight * 0.22f)
                if (doc.vignette > 0.01f) {
                    val rad = 0.75f * kotlin.math.hypot(w.toFloat(), h.toFloat())
                    c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
                        shader = android.graphics.RadialGradient(w / 2f, h / 2f, rad, intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Gfx.withAlpha(Color.BLACK, 0.42f * doc.vignette)), floatArrayOf(0f, 0.55f, 1f), android.graphics.Shader.TileMode.CLAMP)
                    })
                }
            }
        }
        frameFrost?.let { f -> f.toPoster.setScale(w / f.w.toFloat(), h / f.h.toFloat()) }
        val frost = frameFrost ?: staticFrost?.let { sf -> if (drift == null) sf else sf.moved(drift) }
        lap(0)

        // 2. cards: shadow, then the glass; later cards on top (a card over another sees it through its glass)
        val needCoverage = (mode == SceneMode.STILL && photo?.person != null && photo.mask != null && photoM != null) || coverage != null
        val cov = if (needCoverage) (coverage?.also { it.eraseColor(Color.TRANSPARENT) } ?: Bitmap.createBitmap(ow, oh, Bitmap.Config.ALPHA_8)) else null
        val covC = cov?.let { Canvas(it).apply { scale(sx, sy) } }
        val covPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        cards.forEachIndexed { i, card ->
            if (doc.songs.getOrNull(i) == null) return@forEachIndexed
            val tint = tints[i]
            val sp = shadows[i]
            if (sp != null && !pose.still) {
                // a higher card throws its shadow further and softer
                val a = Math.toRadians(g.shadowDirection.toDouble())
                val extra = (4f + 80f * g.shadowDistance) * 1.6f * pose.liftDeltas[i] * (0.6f + 0.4f * card.scale)
                // whole output pixels: the blurred shadow is copied, not resampled
                val m = Matrix().apply { setTranslate(((pose.cardMoves[i * 2] + cos(a).toFloat() * extra) * sx).roundToInt() / sx, ((pose.cardMoves[i * 2 + 1] + sin(a).toFloat() * extra) * sy).roundToInt() / sy) }
                place(c, sp, m, Paint().apply { alpha = (255 * (1f - 0.9f * pose.liftDeltas[i]).coerceIn(0.5f, 1f)).roundToInt() })
            } else if (sp != null) {
                place(c, sp, null)
            } else {
                CardPainter.drawShadow(c, card, g, tint, s)
            }
            val k = (card.scale * s * 1.1f).coerceIn(0.2f, 1.9f)
            val kBucket = (k * 20f).roundToInt() / 20f
            val dof = if (full && !lite) g.depthOfField * 5.5f * (1f - card.lift) * (1.25f - card.scale) else 0f
            val content = renderer.cardContent(doc, input, i, tint, kBucket, (dof * s).coerceAtLeast(0f)) ?: return@forEachIndexed
            // a card over an earlier one sees that card through its glass
            var cardFrost = frost
            var own: GlassBody.Frost? = null
            if (i > 0 && overlapsEarlier[i] && mode != SceneMode.VIDEO_PREVIEW) {
                own = GlassBody.Frost(Gfx.blurred(out, frostRadius, keepSize = false), Matrix()).also { f -> f.toPoster.setScale(w / f.w.toFloat(), h / f.h.toFloat()) }
                cardFrost = own
            }
            val unitM = CardPainter.matrix(card, g, CARD_W.toInt(), CARD_H.toInt())
            lap(1)
            val body = cardFrost?.let { f -> GlassBody.render(bodies[i], f, unitM, g, tint, card.scale * s, if (full) 2.6f else if (lite) 4f else 3f, fringe = !lite, lightDeg = lightDeg - card.turn) }
            lap(2)
            CardPainter.drawCard(c, card, g, content, body, tint, doc.look.rim, slices, pose.sweeps.getOrElse(i) { -1f }, renderer.glowMask(doc, kBucket), lightDeg)
            lap(3)
            own?.bitmap?.recycle()
            if (mode == SceneMode.STILL) bodies[i].release()
            covC?.drawPath(CardPainter.outline(card, g), covPaint)
        }
        if (mode == SceneMode.STILL || mode == SceneMode.VIDEO_EXPORT) frameFrost?.bitmap?.recycle()

        // 3. the person's shadow on the cards only (a video person's: at half size, only where it meets a card)
        if (fm != null) drawFrameShadow(c, fm, matteM!!, cards)
        if (cov != null) {
            val layer = c.saveLayer(null, null)
            val ps = personShadow
            if (ps != null) {
                place(c, ps, drift)
            } else if (photo != null && photoM != null && photo.mask != null) {
                val mask = photo.mask
                val a = Math.toRadians(g.shadowDirection.toDouble())
                val maskM = Matrix(photoM).apply { preScale(photo.bitmap.width / mask.width.toFloat(), photo.bitmap.height / mask.height.toFloat()); postTranslate(cos(a).toFloat() * 26f, sin(a).toFloat() * 26f) }
                val unit = renderer.mapScale(maskM)
                c.drawBitmap(mask, maskM, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    color = Gfx.withAlpha(Color.BLACK, 0.6f)
                    maskFilter = BlurMaskFilter(max(0.5f, 22f / unit), BlurMaskFilter.Blur.NORMAL)
                })
            }
            // the coverage is drawn 1:1 in output pixels (Android draws a scaled alpha-only picture through a slow path)
            c.save()
            c.setMatrix(null)
            c.drawBitmap(cov, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
            c.restore()
            c.restoreToCount(layer)
        }
        if (cov != null && coverage == null) cov.recycle()
        lap(4)

        // 4. glints behind the person, the person, glints on the person
        // a video poster's still keeps the card glints behind the person, like its moving frames
        val restGlints = if (moving) glints else renderer.glints(doc, input, if (doc.video != null) null else photoM)
        val posed = restGlints.map { gl -> posedGlint(gl, pose, drift) }
        posed.forEachIndexed { gi, gl -> if (!gl.onPerson) drawGlint(c, gl, gi, pose) }
        val pl = photo?.person
        if (framePerson) {
            if (fm != null) drawFramePerson(c, video!!.bitmap, frameM!!, matteM!!)
        } else if (pl != null && photoM != null && !videoShown) {
            val ps = person
            if (ps != null) {
                place(c, ps, drift)
            } else {
                val pm = Matrix(photoM).apply { preScale(photo.bitmap.width / pl.width.toFloat(), photo.bitmap.height / pl.height.toFloat()) }
                c.drawBitmap(pl, pm, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            }
        }
        posed.forEachIndexed { gi, gl -> if (gl.onPerson) drawGlint(c, gl, gi, pose) }

        lap(5)
        // 5. stickers and texts
        val brightness: (Float, Float) -> Float = { x, y -> renderer.sampleBrightness(out, x * sx, y * sy) }
        if (!moving) {
            for (st in doc.stickers) drawStickerAt(c, st, 0f, 0f, 1f, 0f, brightness)
            for (t in doc.texts) Decorations.drawText(c, t, input.coverColors.main)
        } else {
            val shift = if (pose.still) null else Matrix().apply { setTranslate(pose.frontDx, pose.frontDy) }
            for (piece in front) {
                when (piece) {
                    is Front.Run -> place(c, piece.sprite, shift)
                    is Front.Sparkle -> {
                        val st = doc.stickers[piece.index]
                        val tw = PosterMotion.twinkle(pose.loop, st.uid.hashCode(), pose.amount)
                        drawStickerAt(c, st, if (pose.still) 0f else pose.frontDx, if (pose.still) 0f else pose.frontDy, tw.scale, tw.turn, brightness, tw.alpha)
                    }
                }
            }
        }

        lap(6)
        // 6. grade, key light, vignette, bottom band and dithering; then glow, lens streak and grain (a moving poster:
        // one fast pass with the frame's grain)
        val gm = gradeMap
        if (gm != null) {
            gm.apply(out, if (mode == SceneMode.VIDEO_PREVIEW) 0f else doc.look.grain, pose.frame)
            lap(7)
            // the glow of a moving frame is worked out at an eighth of the size (it is soft anyway); not over the
            // editor's playing video: its screen layer would cover the clear background
            if (mode != SceneMode.VIDEO_PREVIEW) Effects.bloom(out, doc.look.glow, s, f = 8)
            renderer.drawStreak(c, doc, input, photoM, posed, if (framePerson) (fm?.let { matteAlpha(it, matteM!!) } ?: { _, _ -> 0f }) else null)
        } else {
            Effects.gradePass(out, w, h, s, doc.look.grade, doc.look.keyLight, g.shadowDirection, doc.vignette, doc.shape.bandStart)
            Effects.bloom(out, doc.look.glow, s)
            renderer.drawStreak(c, doc, input, photoM, posed)
            Effects.grain(out, doc.look.grain, pose.frame)
        }

        lap(8)
        // 7. the Auvalys mark, always last, cannot be moved or hidden
        BrandMark.posterMark(c, w, h, input.fonts.extraBold)
        lap(9)
    }

    /**
     * Copies a matte into a small ARGB picture, black with the matte as alpha (made once, reused while the size stays);
     * [box] gets the box of its non-empty pixels.
     */
    private fun upload(old: Bitmap?, alpha: ByteArray, mw: Int, mh: Int, box: android.graphics.Rect? = null): Bitmap {
        val bmp = old?.takeIf { it.width == mw && it.height == mh && !it.isRecycled } ?: Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888).also { old?.recycle() }
        val n = mw * mh
        if (argb.size < n) argb = IntArray(n)
        var l = mw
        var t = mh
        var r = -1
        var b = -1
        for (y in 0 until mh) {
            val row = y * mw
            for (x in 0 until mw) {
                val a = alpha[row + x].toInt() and 0xFF
                argb[row + x] = a shl 24
                if (a != 0 && box != null) {
                    if (x < l) l = x
                    if (x > r) r = x
                    if (y < t) t = y
                    if (y > b) b = y
                }
            }
        }
        bmp.setPixels(argb, 0, mw, 0, 0, mw, mh)
        if (box != null) {
            if (r < 0) box.setEmpty() else box.set(l, t, r + 1, b + 1)
        }
        return bmp
    }

    /**
     * The video person's shadow (on the cards only; the caller masks it): the matte blurred about 22 poster px at its
     * own small size, 60 % black, 26 px toward the shadow direction, as the photo's (22.3).
     */
    private fun drawFrameShadow(c: Canvas, fm: FrameMatte, matteM: Matrix, cards: List<CardState>) {
        val hs = halfShadow ?: return
        val hc = halfCover ?: return
        val box = frameShadowBox(matteM, cards) ?: return
        // the part of the half-size pictures it touches
        val hx = hs.width / w.toFloat()
        val hy = hs.height / h.toFloat()
        val ir = android.graphics.Rect(floor(box.left * hx).toInt(), floor(box.top * hy).toInt(), ceil(box.right * hx).toInt(), ceil(box.bottom * hy).toInt())
        if (!ir.intersect(0, 0, hs.width, hs.height)) return
        val n = fm.w * fm.h
        if (shadowBytes.size != n) {
            shadowBytes = ByteArray(n)
            blurA = IntArray(n)
            blurB = IntArray(n)
        }
        // the photo's blur (radius 22 poster px) with the same sigma, counted in matte px
        val unit = renderer.mapScale(matteM)
        com.auvalys.music.feature.poster.cutout.MatteOps.blur(fm.alpha, fm.w, fm.h, 22f / unit * 0.57735f + 0.5f, shadowBytes, blurA, blurB)
        val bmp = upload(shadowBmp, shadowBytes, fm.w, fm.h).also { shadowBmp = it }
        val a = Math.toRadians(g.shadowDirection.toDouble())
        val m = Matrix(matteM).apply { postTranslate(cos(a).toFloat() * 26f, sin(a).toFloat() * 26f) }
        // the cards it may fall on, then the shadow kept only there
        val cover = Canvas(hc)
        cover.clipRect(ir)
        cover.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        cover.scale(hx, hy)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        cards.forEachIndexed { i, card -> if (doc.songs.getOrNull(i) != null && RectF.intersects(PosterLayouts.bounds(card), box)) cover.drawPath(CardPainter.outline(card, g), ink) }
        val sh = Canvas(hs)
        sh.clipRect(ir)
        sh.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        sh.save()
        sh.scale(hx, hy)
        sh.drawBitmap(bmp, m, Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 153 })
        sh.restore()
        sh.drawBitmap(hc, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        c.drawBitmap(hs, ir, RectF(ir.left / hx, ir.top / hy, ir.right / hx, ir.bottom / hy), Paint(Paint.FILTER_BITMAP_FLAG))
    }

    /**
     * The video person: the frame's own pixels kept where its matte (scaled smoothly) is, over the person's box only. In
     * one shader pass from Android 13; before, in a layer the size of the person with two plain filtered pictures.
     */
    private fun drawFramePerson(c: Canvas, frame: Bitmap, frameM: Matrix, matteM: Matrix) {
        val bmp = matteBmp ?: return
        if (matteBox.isEmpty) return
        // the box grows by a matte pixel for the soft edge of the scaled matte
        val box = RectF(matteBox).apply { inset(-1f, -1f) }
        matteM.mapRect(box)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            // one pass: the frame's shader kept where the matte's shader has alpha, both sampled smoothly (from Android
            // 13 a shader can be told so; before, a shader inside another one is sampled roughly)
            val clamp = android.graphics.Shader.TileMode.CLAMP
            val pixels = android.graphics.BitmapShader(frame, clamp, clamp).apply {
                setLocalMatrix(frameM)
                filterMode = android.graphics.BitmapShader.FILTER_MODE_LINEAR
            }
            val alpha = android.graphics.BitmapShader(bmp, clamp, clamp).apply {
                setLocalMatrix(matteM)
                filterMode = android.graphics.BitmapShader.FILTER_MODE_LINEAR
            }
            c.drawRect(box, Paint().apply { shader = android.graphics.ComposeShader(pixels, alpha, PorterDuff.Mode.DST_IN) })
            return
        }
        val layer = c.saveLayer(box, null)
        c.drawBitmap(bmp, matteM, Paint(Paint.FILTER_BITMAP_FLAG))
        c.drawBitmap(frame, frameM, Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) })
        c.restoreToCount(layer)
    }

    /**
     * Where the video person's shadow can fall on a card (poster px): its box moved toward the shadow direction and
     * grown by the blur, cut to the cards; null when it meets none.
     */
    private fun frameShadowBox(matteM: Matrix, cards: List<CardState>): RectF? {
        if (matteBox.isEmpty) return null
        val a = Math.toRadians(g.shadowDirection.toDouble())
        val box = RectF(matteBox)
        matteM.mapRect(box)
        box.offset(cos(a).toFloat() * 26f, sin(a).toFloat() * 26f)
        box.inset(-60f, -60f)
        val hit = RectF()
        var any = false
        for (card in cards) {
            val r = RectF(PosterLayouts.bounds(card))
            if (r.intersect(box)) {
                if (any) hit.union(r) else hit.set(r)
                any = true
            }
        }
        return if (any) hit else null
    }

    /** The video person's alpha at a poster point (for the lens streak, which stops before the person). */
    private fun matteAlpha(fm: FrameMatte, matteM: Matrix): (Float, Float) -> Float {
        val inv = Matrix()
        if (!matteM.invert(inv)) return { _, _ -> 0f }
        val pt = FloatArray(2)
        return { x, y ->
            pt[0] = x
            pt[1] = y
            inv.mapPoints(pt)
            val px = pt[0].toInt()
            val py = pt[1].toInt()
            if (px in 0 until fm.w && py in 0 until fm.h) (fm.alpha[py * fm.w + px].toInt() and 0xFF) / 255f else 0f
        }
    }

    /** "bg 12 shadows 3 ..." ms per frame (for the logs). */
    fun timing(): String {
        val n = frames.coerceAtLeast(1)
        val names = listOf("background", "shadows", "glass", "cards", "person shadow", "glints+person", "front", "grade", "glow", "mark")
        return names.indices.joinToString(" ") { "${names[it]} ${stageNanos[it] / n / 100_000 / 10.0}" } + " ms/frame over $n frames"
    }

    private fun drawStickerAt(c: Canvas, st: com.auvalys.music.feature.poster.StickerItem, dx: Float, dy: Float, scale: Float, turn: Float, brightness: ((Float, Float) -> Float)?, alpha: Float = 1f) {
        val user = if (st.kind == StickerKind.USER) input.userStickers[st.userId] else null
        if (st.kind == StickerKind.USER && user == null) return
        val item = if (dx == 0f && dy == 0f && scale == 1f && turn == 0f) st else st.copy(x = st.x + dx, y = st.y + dy, size = st.size * scale, turn = st.turn + turn)
        val layer = if (alpha < 0.999f) c.saveLayerAlpha(null, (255 * alpha).roundToInt()) else -1
        Decorations.drawSticker(c, item, user, if (user != null) input.userStickerAlpha[st.userId] else null, brightness ?: { _, _ -> 0f }, g.shadowDirection)
        if (layer >= 0) c.restoreToCount(layer)
    }

    /** Where a glint is in [pose]: a card's glint rides on its card, the photo's on the background. */
    private fun posedGlint(gl: PosterRenderer.Glint, pose: MotionPose, drift: Matrix?): PosterRenderer.Glint {
        if (pose.still) return gl
        val pt = floatArrayOf(gl.x, gl.y)
        if (gl.card in pose.cards.indices) {
            val m = CardPainter.matrix(pose.cards[gl.card], g, CARD_W.toInt(), CARD_H.toInt())
            m.preConcat(restInverse[gl.card])
            m.mapPoints(pt)
        } else {
            drift?.mapPoints(pt)
        }
        return gl.at(pt[0], pt[1])
    }

    private fun drawGlint(c: Canvas, gl: PosterRenderer.Glint, index: Int, pose: MotionPose) {
        val tw = PosterMotion.twinkle(pose.loop, index * 7919 + 13, pose.amount)
        Effects.drawGlint(c, gl.x, gl.y, gl.length * tw.scale, tipTint, gl.alpha * tw.alpha, tw.turn)
    }

    /** Frees the prepared pictures (the shared caches stay with the renderer). */
    fun release() {
        bgLayer?.recycle()
        bgLayer = null
        gelLayer?.recycle()
        gelLayer = null
        staticFrost?.bitmap?.recycle()
        staticFrost = null
        bodies.forEach { it.release() }
        shadows.forEachIndexed { i, sp -> sp?.bitmap?.recycle(); shadows[i] = null }
        person?.bitmap?.recycle()
        person = null
        personShadow?.bitmap?.recycle()
        personShadow = null
        coverage?.recycle()
        coverage = null
        matteBmp?.recycle()
        matteBmp = null
        shadowBmp?.recycle()
        shadowBmp = null
        halfShadow?.recycle()
        halfShadow = null
        halfCover?.recycle()
        halfCover = null
        front.forEach { if (it is Front.Run) it.sprite.bitmap.recycle() }
        front.clear()
    }

    @Suppress("unused")
    private fun near(a: Float, b: Float) = abs(a - b) < 1e-3f

    @Suppress("unused")
    private fun clampCard(c: CardState) = c.copy(lift = min(1f, max(0f, c.lift)))
}
