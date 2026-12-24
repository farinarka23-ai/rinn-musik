package com.auvalys.music.feature.lyrics

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextAlign
import com.auvalys.engine.lyrics.LyricLine
import com.auvalys.engine.lyrics.LyricsTimeline
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** One word of a line for per-word and per-letter drawing: characters [start, end), its time, and its cut points. */
internal class LetterWord(
    val start: Int,
    val end: Int,
    val startMs: Long,
    val endMs: Long,
    /** A word held over hyphenated syllables ("Oh-oh-oh"): cut after each hyphen, each piece an equal share of the time. */
    val held: Boolean,
    /** Ends of the pieces (exclusive char positions), the last one = [end]. */
    val cuts: IntArray,
)

/** How a line is drawn instead of the plain sweep (7D.5). */
internal enum class LetterKind {
    /** Right-to-left or joining Indic script: whole words light up, no soft edge. */
    WORDS,

    /** A word held over hyphenated syllables: every letter on its own, with wobble, nudge, crescendo and wave. */
    LETTERS,
}

internal class LetterLine(val kind: LetterKind, val words: List<LetterWord>)

private fun isRtl(ch: Char): Boolean {
    val d = Character.getDirectionality(ch)
    return d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
}

/**
 * The per-word / per-letter plan of [line] shown as [text], or null when the plain sweep is right: (a) right-to-left
 * lines and (b) Indic scripts that join glyphs (U+0900..U+0DFF) light up word by word; (c) lines with a word held over
 * hyphenated syllables (pieces ending in "-" with no space before the next) are drawn letter by letter. Lines without
 * word times get made-up word times spread over the line by word length (+1 per word).
 */
internal fun letterLineOf(line: LyricLine, text: String, timeline: LyricsTimeline, index: Int): LetterLine? {
    if (text != line.text || line.startMs < 0 || text.isBlank()) return null
    val rtl = text.any(::isRtl)
    val indic = text.any { it.code in 0x0900..0x0DFF }
    val words = ArrayList<LetterWord>()
    if (line.hasPieces) {
        var i = 0
        val ps = line.pieces
        while (i < ps.size) {
            var j = i
            // pieces joined without whitespace form one word
            while (j + 1 < ps.size) {
                val gapStart = ps[j].charEnd.coerceIn(0, text.length)
                val gapEnd = ps[j + 1].charStart.coerceIn(0, text.length)
                val between = if (gapEnd > gapStart) text.substring(gapStart, gapEnd) else ""
                val lastChar = text.getOrNull(ps[j].charEnd - 1)
                if (between.any { it.isWhitespace() } || lastChar?.isWhitespace() == true) break
                j++
            }
            var end = ps[j].charEnd.coerceIn(0, text.length)
            while (end > ps[i].charStart && text[end - 1].isWhitespace()) end--
            val start = ps[i].charStart.coerceIn(0, end)
            val word = text.substring(start, end)
            val held = j > i && (i until j).any { k -> text.getOrNull(ps[k].charEnd - 1) == '-' }
            val cuts = if (held) cutsAfterHyphens(word, start) else intArrayOf(end)
            if (end > start) words += LetterWord(start, end, ps[i].startMs, ps[j].endMs, held, cuts)
            i = j + 1
        }
    } else {
        // made-up word times over the line, by word length + 1
        val span = (timeline.sweepEnd.getOrElse(index) { line.startMs + 4000 }.takeIf { it > line.startMs } ?: (line.startMs + 4000)) - line.startMs
        val tokens = Regex("\\S+").findAll(text).toList()
        val weight = tokens.sumOf { it.value.length + 1 }.coerceAtLeast(1)
        var acc = 0
        for (m in tokens) {
            val s = line.startMs + span * acc / weight
            acc += m.value.length + 1
            val e = line.startMs + span * acc / weight
            val held = m.value.trimEnd('-').contains('-')
            words += LetterWord(m.range.first, m.range.last + 1, s, e, held, if (held) cutsAfterHyphens(m.value, m.range.first) else intArrayOf(m.range.last + 1))
        }
    }
    if (words.isEmpty()) return null
    val kind =
        when {
            rtl || indic -> LetterKind.WORDS
            words.any { it.held } -> LetterKind.LETTERS
            else -> return null
        }
    return LetterLine(kind, words)
}

private fun cutsAfterHyphens(word: String, offset: Int): IntArray {
    val out = ArrayList<Int>()
    for (i in word.indices) if (word[i] == '-' && i < word.length - 1) out += offset + i + 1
    out += offset + word.length
    return out.toIntArray()
}

private val layerPaint = Paint()

/**
 * (a) / (b): the whole line at the unsung alpha (40 %); every finished word in full ink, clipped to the word; the word
 * being sung at an alpha from 40 % to 100 % by its progress (no soft edge).
 */
internal fun DrawScope.drawWords(layout: TextLayoutResult, plan: LetterLine, t: Long, ink: Color) {
    val canvas = drawContext.canvas
    canvas.saveLayer(Rect(0f, 0f, size.width, layout.size.height.toFloat()), layerPaint)
    drawText(layout, color = ink.copy(alpha = ink.alpha * 0.4f))
    for (w in plan.words) {
        if (t < w.startMs) continue
        val p = if (t >= w.endMs) 1f else ((t - w.startMs).toFloat() / (w.endMs - w.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
        val path = layout.getPathForRange(w.start, w.end)
        clipPath(path) {
            drawRect(Color.Black, blendMode = BlendMode.Clear)
            drawText(layout, color = ink.copy(alpha = ink.alpha * (0.4f + 0.6f * p)))
        }
    }
    canvas.restore()
}

/** Wobble of a word that starts: up over 125 ms, back down over 625 ms. */
private fun wobble(t: Long, start: Long): Float {
    val d = t - start
    return when {
        d < 0 -> 0f
        d < 125 -> d / 125f
        d < 750 -> 1f - (d - 125) / 625f
        else -> 0f
    }
}

/**
 * (c): every letter on its own (7D.5): the letter at the unsung alpha, filled in full ink to (filled width - 45 % of
 * the letter) with a 12-slice gradient over the next 45 %; a word that starts wobbles (+2.5 % x / +1.5 % y); a filling
 * letter nudges (0.038 sin(pi p) e^-3p); in a held word piece k is 1.2 % x k larger, the sung piece 2 % x (1 - p) more,
 * the last piece springs up to +6 % and everything settles over 600 ms after the word; letters of a held word wave by
 * 3.24 px; later letters on the visual line move aside by the extra width (centred lines by half of it).
 */
internal fun DrawScope.drawLetters(layout: TextLayoutResult, plan: LetterLine, t: Long, ink: Color, align: TextAlign) {
    val text = layout.layoutInput.text.text
    val n = text.length
    if (n == 0) return
    // per-letter scale and lift first, so the line's extra width is known before drawing
    val sx = FloatArray(n) { 1f }
    val sy = FloatArray(n) { 1f }
    val dy = FloatArray(n)
    val fill = FloatArray(n)
    val dimAlpha = FloatArray(n) { 0.4f }
    for (w in plan.words) {
        val dur = (w.endMs - w.startMs).coerceAtLeast(1)
        val wp = ((t - w.startMs).toFloat() / dur).coerceIn(0f, 1f)
        val wob = wobble(t, w.startMs)
        val pieces = w.cuts.size
        var pieceStart = w.start
        for (k in 0 until pieces) {
            val pieceEnd = w.cuts[k]
            val ps = w.startMs + dur * k / pieces
            val pe = w.startMs + dur * (k + 1) / pieces
            val pp = ((t - ps).toFloat() / (pe - ps).coerceAtLeast(1)).coerceIn(0f, 1f)
            val len = (pieceEnd - pieceStart).coerceAtLeast(1)
            var extra = 0f
            if (w.held) {
                extra += 0.012f * k
                if (t in ps until pe) extra += 0.02f * (1f - pp)
                if (k == pieces - 1 && t >= ps && t < w.endMs) extra += 0.06f * (1f - exp(-3.5f * pp) * cos(5f * PI.toFloat() * pp) * (1f - pp))
                if (t >= w.endMs) {
                    val q = ((t - w.endMs) / 600f).coerceIn(0f, 1f)
                    extra = (0.012f * k + 0.06f) * exp(-3.5f * q) * cos(5f * PI.toFloat() * q) * (1f - q)
                }
            }
            for (i in pieceStart until pieceEnd.coerceAtMost(n)) {
                val lp = (pp * len - (i - pieceStart)).coerceIn(0f, 1f)
                fill[i] = lp
                dimAlpha[i] = 0.4f + 0.2f * wp
                val nudge = if (lp > 0f && lp < 1f) 0.038f * sin(PI.toFloat() * lp) * exp(-3f * lp) else 0f
                sx[i] = 1f + 0.025f * wob + 0.3f * nudge + extra
                sy[i] = 1f + 0.015f * wob + nudge + extra
                if (w.held) {
                    val fadeIn = ((t - w.startMs) / 200f).coerceIn(0f, 1f)
                    val fadeOut = ((w.endMs - t) / 200f).coerceIn(0f, 1f)
                    dy[i] = sin(t * 0.006f + i * 0.4f) * 3.24f * minOf(fadeIn, fadeOut)
                }
            }
            pieceStart = pieceEnd
        }
    }
    for (line in 0 until layout.lineCount) {
        val a = layout.getLineStart(line)
        val b = layout.getLineEnd(line, visibleEnd = true)
        var total = 0f
        for (i in a until b) total += layout.getBoundingBox(i).width * (sx[i] - 1f)
        var shift =
            when (align) {
                TextAlign.Center -> -total / 2f
                TextAlign.End, TextAlign.Right -> -total
                else -> 0f
            }
        for (i in a until b) {
            val ch = text[i]
            val box = layout.getBoundingBox(i)
            val grow = box.width * (sx[i] - 1f)
            if (ch.isWhitespace() || box.width <= 0f) {
                shift += grow
                continue
            }
            val dx = shift + grow / 2f
            withTransform({
                translate(left = dx, top = dy[i])
                scale(sx[i], sy[i], pivot = androidx.compose.ui.geometry.Offset(box.center.x, box.bottom))
            }) {
                val f = fill[i]
                if (f >= 1f) {
                    clipRect(box.left, box.top, box.right, box.bottom) { drawText(layout, color = ink) }
                } else {
                    clipRect(box.left, box.top, box.right, box.bottom) { drawText(layout, color = ink.copy(alpha = ink.alpha * dimAlpha[i])) }
                    if (f > 0f) {
                        val wdt = box.width
                        val fillX = box.left + f * 1.45f * wdt
                        val solid = fillX - 0.45f * wdt
                        if (solid > box.left) clipRect(box.left, box.top, solid.coerceAtMost(box.right), box.bottom) { drawText(layout, color = ink) }
                        val slice = 0.45f * wdt / 12f
                        for (s in 0 until 12) {
                            val x0 = solid + s * slice
                            if (x0 >= box.right) break
                            if (x0 + slice <= box.left) continue
                            val alpha = 0.96f - s * (0.92f / 11f)
                            clipRect(x0.coerceAtLeast(box.left), box.top, (x0 + slice).coerceAtMost(box.right), box.bottom) { drawText(layout, color = ink.copy(alpha = ink.alpha * alpha)) }
                        }
                    }
                }
            }
            shift += grow
        }
    }
}
