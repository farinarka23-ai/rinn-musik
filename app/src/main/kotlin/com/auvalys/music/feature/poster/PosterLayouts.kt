package com.auvalys.music.feature.poster

import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Card arrangements (FEATURES.md 22.5). Deterministic; later cards are drawn on top. */
object PosterLayouts {
    private const val GAP = 30f
    private const val MARGIN = 56f

    fun arrange(kind: Arrangement, n: Int, shape: PosterShape): List<CardState> {
        if (n <= 0) return emptyList()
        val raw =
            when (kind) {
                Arrangement.COLLAGE -> collage(n, shape)
                Arrangement.ONE_LARGE -> oneLarge(n, shape)
                else -> {
                    val tall = tallLayout(kind, n)
                    if (shape == PosterShape.R9x16) tall else mapFromTall(tall, shape)
                }
            }
        return raw.map { safety(it, shape) }
    }

    // ---- 9:16 layouts (1080 x 1920) -----------------------------------------------------------------------------

    private fun c(x: Float, y: Float, s: Float, turn: Float, tilt: Float) = CardState(x, y, s, turn, tilt)

    private fun tallLayout(kind: Arrangement, n: Int): List<CardState> =
        when (kind) {
            Arrangement.ORBIT -> orbit(n)
            Arrangement.STACK -> {
                val scale = listOf(0.9f, 0.85f, 0.8f, 0.74f, 0.68f)[n - 1]
                List(n) { i ->
                    val a = (i - (n - 1) / 2f) * 15f
                    val rad = Math.toRadians(a.toDouble())
                    c(540f + 580f * sin(rad).toFloat(), 1060f - 580f * cos(rad).toFloat(), scale, a, -a / 3f)
                }
            }
            Arrangement.ROW -> {
                val s = listOf(0.95f, 0.9f, 0.78f, 0.6f, 0.5f)[n - 1]
                val spacing = (1080f - 80f) / n
                List(n) { i ->
                    val outer = n >= 2 && (i == 0 || i == n - 1)
                    val left = i == 0
                    val y = 150f + CARD_H * s / 2f + (if (outer) 22f else 0f)
                    val turn = if (!outer) 0f else if (left) -3f else 3f
                    val tilt = if (!outer) 0f else if (left) 15f else -15f
                    c(40f + spacing * (i + 0.5f), y, s, turn, tilt)
                }
            }
            Arrangement.COLUMN -> {
                val s = listOf(0.8f, 0.66f, 0.58f, 0.5f, 0.47f)[n - 1]
                val x = if (n <= 2) 780f else 835f
                val step = 1.12f * CARD_H * s
                List(n) { i -> c(x, 960f + (i - (n - 1) / 2f) * step, s, 3f, -18f) }
            }
            else -> orbit(n)
        }

    private fun orbit(n: Int): List<CardState> =
        when (n) {
            1 -> listOf(c(330f, 720f, 0.98f, -5f, 24f))
            2 -> listOf(c(275f, 560f, 0.88f, -5f, 26f), c(805f, 480f, 0.88f, 5f, -26f))
            3 -> listOf(c(275f, 540f, 0.86f, -5f, 26f), c(810f, 455f, 0.86f, 5f, -26f), c(250f, 1350f, 0.86f, 4f, 28f))
            4 -> listOf(c(275f, 540f, 0.86f, -5f, 26f), c(810f, 455f, 0.86f, 5f, -26f), c(250f, 1350f, 0.86f, 4f, 28f), c(850f, 1285f, 0.86f, -4f, -28f))
            else ->
                listOf(
                    c(235f, 470f, 0.74f, -6f, 28f),
                    c(850f, 395f, 0.74f, 6f, -28f),
                    c(225f, 1400f, 0.76f, 4f, 30f),
                    c(860f, 1335f, 0.76f, -4f, -30f),
                    c(540f, 800f, 0.76f, 0f, 0f),
                )
        }

    /** The usable area for cards: 56 px margins, the bottom 14 px above the mark band; wide shapes leave the left side to the person. */
    fun usable(shape: PosterShape, besidePerson: Boolean = shape.aspect > 1.2f): RectF {
        val left = if (besidePerson) shape.w * 0.40f else MARGIN
        return RectF(left, MARGIN, shape.w - MARGIN, shape.h - shape.markBand - 14f)
    }

    private fun mapFromTall(tall: List<CardState>, shape: PosterShape): List<CardState> {
        val u = usable(shape)
        val refW = 1080f
        val refH = 1920f - 260f
        val k = min(u.width() / refW, u.height() / refH)
        return tall.map { t ->
            t.copy(x = u.left + t.x / refW * u.width(), y = u.top + t.y / refH * u.height(), scale = t.scale * k)
        }
    }

    private fun collage(n: Int, shape: PosterShape): List<CardState> {
        val u = usable(shape, besidePerson = false)
        val wide = shape.aspect > 1.2f
        val maxScale = if (wide) 1f else 0.95f
        var bestCols = 1
        var bestScale = 0f
        for (cols in 1..n) {
            val rows = ceil(n / cols.toFloat()).toInt()
            val s = min(min((u.width() - (cols - 1) * GAP) / (cols * CARD_W), (u.height() - (rows - 1) * GAP) / (rows * CARD_H)), maxScale)
            if (s > bestScale) {
                bestScale = s
                bestCols = cols
            }
        }
        val cols = bestCols
        val rows = ceil(n / cols.toFloat()).toInt()
        val cw = CARD_W * bestScale
        val ch = CARD_H * bestScale
        val totalH = rows * ch + (rows - 1) * GAP
        val top = u.top + (u.height() - totalH) / 2f
        return List(n) { i ->
            val r = i / cols
            val inRow = if (r == rows - 1) n - r * cols else cols
            val col = i - r * cols
            val rowW = inRow * cw + (inRow - 1) * GAP
            val left = u.left + (u.width() - rowW) / 2f
            val x = left + col * (cw + GAP) + cw / 2f
            val y = top + r * (ch + GAP) + ch / 2f
            val mid = (inRow - 1) / 2f
            val tilt = if (inRow <= 1) 0f else -14f * (col - mid) / mid
            CardState(x, y, bestScale, if (i % 2 == 0) -1.5f else 1.5f, tilt)
        }
    }

    private fun oneLarge(n: Int, shape: PosterShape): List<CardState> {
        val u = usable(shape, besidePerson = false)
        val wide = shape.aspect > 1.2f
        if (n == 1) {
            val s = min(1.2f, min(u.height() * 0.95f / CARD_H, u.width() * 0.95f / CARD_W))
            return listOf(CardState(u.centerX(), u.centerY(), s))
        }
        val rest = n - 1
        return if (!wide) {
            val big = min(min(1.2f, 0.56f * shape.h / CARD_H), u.width() / CARD_W)
            val bigH = CARD_H * big
            val first = CardState(u.centerX(), u.top + bigH / 2f, big)
            val area = RectF(u.left, u.top + bigH + GAP, u.right, u.bottom)
            listOf(first) + grid(rest, area, 0.62f * big)
        } else {
            val big = min(1.2f, u.height() / CARD_H)
            val bigW = CARD_W * big
            val first = CardState(u.left + bigW / 2f, u.centerY(), big)
            val area = RectF(u.left + bigW + GAP, u.top, u.right, u.bottom)
            listOf(first) + grid(rest, area, 0.7f * big)
        }
    }

    /** [n] cards in the biggest grid that fits [area], at most [maxScale]. */
    private fun grid(n: Int, area: RectF, maxScale: Float): List<CardState> {
        var bestCols = 1
        var bestScale = 0f
        for (cols in 1..n) {
            val rows = ceil(n / cols.toFloat()).toInt()
            val s = min(min((area.width() - (cols - 1) * GAP) / (cols * CARD_W), (area.height() - (rows - 1) * GAP) / (rows * CARD_H)), maxScale)
            if (s > bestScale) {
                bestScale = s
                bestCols = cols
            }
        }
        val s = max(0.2f, bestScale)
        val cols = bestCols
        val rows = ceil(n / cols.toFloat()).toInt()
        val cw = CARD_W * s
        val ch = CARD_H * s
        val totalW = cols * cw + (cols - 1) * GAP
        val totalH = rows * ch + (rows - 1) * GAP
        val left = area.left + (area.width() - totalW) / 2f
        val top = area.top + (area.height() - totalH) / 2f
        return List(n) { i ->
            val r = i / cols
            val col = i % cols
            CardState(left + col * (cw + GAP) + cw / 2f, top + r * (ch + GAP) + ch / 2f, s, if (i % 2 == 0) 1.5f else -1.5f, 0f)
        }
    }

    // ---- safety net -----------------------------------------------------------------------------------------------

    /** The card's outline on the poster, ignoring tilt (turn included). */
    fun bounds(card: CardState): RectF {
        val w = CARD_W * card.scale
        val h = CARD_H * card.scale
        val a = Math.toRadians(card.turn.toDouble())
        val ca = abs(cos(a)).toFloat()
        val sa = abs(sin(a)).toFloat()
        val bw = w * ca + h * sa
        val bh = w * sa + h * ca
        return RectF(card.x - bw / 2f, card.y - bh / 2f, card.x + bw / 2f, card.y + bh / 2f)
    }

    /** A card poking out of the poster (more than 4 px) or into the mark band is moved back in, never resized. */
    fun safety(card: CardState, shape: PosterShape): CardState {
        val b = bounds(card)
        var dx = 0f
        var dy = 0f
        val bottom = shape.h - shape.markBand.toFloat()
        if (b.left < -4f) dx = -4f - b.left else if (b.right > shape.w + 4f) dx = shape.w + 4f - b.right
        if (b.bottom > bottom) dy = bottom - b.bottom
        if (b.top + dy < -4f) dy = -4f - b.top
        return if (dx == 0f && dy == 0f) card else card.copy(x = card.x + dx, y = card.y + dy)
    }

    // ---- shape changes --------------------------------------------------------------------------------------------

    /**
     * Moves the document to another shape: untouched cards take the new layout; moved cards keep their relative place
     * and grow or shrink with the square root of the area ratio (0.5..1.6); stickers, texts and the photo pan follow.
     */
    fun changeShape(doc: PosterDoc, to: PosterShape): PosterDoc {
        if (doc.shape == to) return doc
        val from = doc.shape
        val fx = to.w.toFloat() / from.w
        val fy = to.h.toFloat() / from.h
        val k = sqrt((to.w.toFloat() * to.h) / (from.w.toFloat() * from.h)).coerceIn(0.5f, 1.6f)
        val fresh = arrange(doc.arrangement, doc.cards.size, to)
        val cards = doc.cards.mapIndexed { i, card -> if (!card.moved) fresh[i].copy(lift = card.lift) else card.copy(x = card.x * fx, y = card.y * fy, scale = (card.scale * k).coerceIn(0.3f, 1.8f)) }
        val stickers = doc.stickers.map { it.copy(x = (it.x * fx).coerceIn(0f, to.w.toFloat()), y = (it.y * fy).coerceIn(0f, to.h.toFloat()), size = (it.size * k).coerceIn(0.25f, 4f)) }
        val texts = doc.texts.map { it.copy(x = (it.x * fx).coerceIn(0f, to.w.toFloat()), y = (it.y * fy).coerceIn(0f, to.h.toFloat()), size = (it.size * k).coerceIn(0.3f, 4f)) }
        return doc.copy(shape = to, cards = cards, stickers = stickers, texts = texts, photo = doc.photo.copy(panX = doc.photo.panX * fx, panY = doc.photo.panY * fy))
    }
}
