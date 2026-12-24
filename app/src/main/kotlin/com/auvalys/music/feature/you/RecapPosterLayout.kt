package com.auvalys.music.feature.you

import kotlin.math.max

/**
 * The faces of the recap picture (v6, b58): Plus Jakarta Sans for text and tracked capitals, Bricolage Grotesque
 * condensed for the display type ([DISPLAY], a static font: no axes); [tabular] faces use tabular digits.
 */
internal enum class PosterFace(val weight: Int, val tabular: Boolean, val file: String? = null) {
    BODY(500, false),
    BOLD(700, false),
    HEAVY(800, false),
    TAG(800, false),
    DISPLAY(800, true, "recap_bricolage"),
}

/** Text width on the platform that draws the picture ([tracking] in em, like Android's letter spacing). */
internal fun interface TextMeasure {
    fun width(text: String, face: PosterFace, size: Float, tracking: Float): Float
}

/** One drawing step of the recap picture, in picture pixels (1080 x 1920). */
internal sealed interface PosterOp {
    /** A flat rectangle. */
    class Box(val l: Float, val t: Float, val r: Float, val b: Float, val color: Int) : PosterOp

    /** A flat rounded rectangle. */
    class Round(val l: Float, val t: Float, val r: Float, val b: Float, val radius: Float, val color: Int) : PosterOp

    /** A flat disc. */
    class Disc(val cx: Float, val cy: Float, val r: Float, val color: Int) : PosterOp

    /** A circle's edge, [width] px. */
    class Ring(val cx: Float, val cy: Float, val r: Float, val width: Float, val color: Int) : PosterOp

    /** Picture [slot] cropped to fill the box with [radius] corners; [empty] with the mark in [emptyMark] when missing. */
    class Picture(val slot: Int, val l: Float, val t: Float, val r: Float, val b: Float, val radius: Float, val empty: Int, val emptyMark: Int) : PosterOp

    /** One line of text; [x] is its start, its end when [end], its middle when [centre]. */
    class Line(val text: String, val x: Float, val baseline: Float, val face: PosterFace, val size: Float, val color: Int, val tracking: Float = 0f, val end: Boolean = false, val centre: Boolean = false) : PosterOp

    /** The Auvalys mark, its box [height] tall, centred on ([cx], [cy]). */
    class Mark(val cx: Float, val cy: Float, val height: Float, val color: Int) : PosterOp

    /** A character's emblem in the square at ([l], [t]) of [side]: the mark in [ink], its cut parts in [cut]. */
    class Emblem(val character: RecapCharacter, val l: Float, val t: Float, val side: Float, val ink: Int, val cut: Int) : PosterOp
}

/** Where a [PosterOp.Line] starts, given its measured width [w]. */
internal fun PosterOp.Line.left(w: Float): Float = if (centre) x - w / 2f else if (end) x - w else x

internal class PosterModel(val width: Float, val height: Float, val ops: List<PosterOp>)

/** The picture's size and the slots of its pictures: the top cover, songs 2 to 5, five artists, the user's photo. */
internal object RecapPosterLayout {
    const val W = 1080f
    const val H = 1920f

    const val SLOT_COVER = 0

    /** Song i's cover is SLOT_SONG + i (song 0 is the top cover itself). */
    const val SLOT_SONG = 1
    const val SLOT_ARTIST = 6
    const val SLOT_ME = 11
    const val SLOTS = 12
}

/** Fitting text into a width: ellipsis, a size that fits, greedy wrapping. Pure, tested with a fake measure. */
internal object TextFit {
    const val ELLIPSIS = "…"

    /**
     * Where words break: ordinary spaces and line breaks only. Not "\s": on Android (ICU) it also matches the no-break
     * space that keeps "27 November" together (b57).
     */
    private val WordGap = Regex("[ \t\r\n]+")

    /** A fitted title: its [size], its [lines], and [cut] when even the smallest size needed an ellipsis or a broken word. */
    class Fit(val size: Float, val lines: List<String>, val cut: Boolean)

    /**
     * A title that never loses a word (b57, owner: "Berse" must be "Bersemangat"): the largest size from [maxSize] down to
     * [minSize] (in [step]s) at which [text] breaks between words into at most [lines] lines of [width], every word
     * whole; two lines are balanced (no lone word below a long line). Only when even [minSize] is not enough (a word
     * wider than the line, or far too many words) is the text [wrap]ped with an ellipsis, and [Fit.cut] says so.
     */
    fun title(text: String, face: PosterFace, maxSize: Float, minSize: Float, tracking: Float, width: Float, lines: Int, m: TextMeasure, step: Float = 2f): Fit {
        val words = text.trim().split(WordGap).filter { it.isNotEmpty() }
        if (words.isEmpty()) return Fit(maxSize, emptyList(), false)
        var s = maxSize
        while (true) {
            val broken = breakWords(words, face, s, tracking, width, lines, m)
            if (broken != null) return Fit(s, if (broken.size == 2) balanced(words, face, s, tracking, width, m) ?: broken else broken, false)
            if (s <= minSize) break
            s = max(minSize, s - step)
        }
        return Fit(minSize, wrap(text, face, minSize, tracking, width, lines, m), true)
    }

    /** [words] greedily on lines of [width] at [size]; null when a word is wider than a line or more than [lines] are needed. */
    private fun breakWords(words: List<String>, face: PosterFace, size: Float, tracking: Float, width: Float, lines: Int, m: TextMeasure): List<String>? {
        val out = ArrayList<String>()
        var line = ""
        for (w in words) {
            if (m.width(w, face, size, tracking) > width) return null
            val tryLine = if (line.isEmpty()) w else "$line $w"
            if (m.width(tryLine, face, size, tracking) <= width) {
                line = tryLine
            } else {
                out += line
                line = w
                if (out.size >= lines) return null
            }
        }
        if (line.isNotEmpty()) out += line
        return if (out.size <= lines) out else null
    }

    /** The two-line break of [words] whose longer line is shortest, both lines within [width]; null when none fits. */
    private fun balanced(words: List<String>, face: PosterFace, size: Float, tracking: Float, width: Float, m: TextMeasure): List<String>? {
        var best: List<String>? = null
        var bestWidth = Float.MAX_VALUE
        for (i in 1 until words.size) {
            val a = words.subList(0, i).joinToString(" ")
            val b = words.subList(i, words.size).joinToString(" ")
            val wa = m.width(a, face, size, tracking)
            val wb = m.width(b, face, size, tracking)
            if (wa <= width && wb <= width && kotlin.math.max(wa, wb) < bestWidth) {
                bestWidth = kotlin.math.max(wa, wb)
                best = listOf(a, b)
            }
        }
        return best
    }

    /** [text] cut at the end with an ellipsis so it fits [max] (whole text when it fits; never splits a surrogate pair). */
    fun ellipsize(text: String, face: PosterFace, size: Float, tracking: Float, max: Float, m: TextMeasure): String {
        if (text.isEmpty() || m.width(text, face, size, tracking) <= max) return text
        var lo = 0
        var hi = text.length
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (m.width(cut(text, mid) + ELLIPSIS, face, size, tracking) <= max) lo = mid else hi = mid - 1
        }
        val head = cut(text, lo)
        return if (head.isEmpty()) "" else head + ELLIPSIS
    }

    private fun cut(text: String, n: Int): String {
        var k = n.coerceIn(0, text.length)
        if (k in 1 until text.length && Character.isHighSurrogate(text[k - 1])) k--
        return text.substring(0, k).trimEnd()
    }

    /** The largest size from [maxSize] down to [minSize] (2 px steps) at which [text] fits [max]. */
    fun fitSize(text: String, face: PosterFace, maxSize: Float, minSize: Float, tracking: Float, max: Float, m: TextMeasure): Float {
        var s = maxSize
        while (s > minSize && m.width(text, face, s, tracking) > max) s -= 2f
        return max(s, minSize)
    }

    /**
     * [text] on one line when it fits, else on two lines of [max] width broken where the longer line is shortest (a
     * title never leaves one word alone on its second line); when two lines are not enough, [wrap] into two.
     */
    fun wrapBalanced(text: String, face: PosterFace, size: Float, tracking: Float, max: Float, m: TextMeasure): List<String> {
        val words = text.trim().split(WordGap).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val whole = words.joinToString(" ")
        if (m.width(whole, face, size, tracking) <= max) return listOf(whole)
        var best: List<String>? = null
        var bestWidth = Float.MAX_VALUE
        for (i in 1 until words.size) {
            val a = words.subList(0, i).joinToString(" ")
            val b = words.subList(i, words.size).joinToString(" ")
            val wa = m.width(a, face, size, tracking)
            val wb = m.width(b, face, size, tracking)
            if (wa <= max && wb <= max && kotlin.math.max(wa, wb) < bestWidth) {
                bestWidth = kotlin.math.max(wa, wb)
                best = listOf(a, b)
            }
        }
        return best ?: wrap(text, face, size, tracking, max, 2, m)
    }

    /**
     * [text] wrapped greedily into at most [lines] lines of [max] width; a word wider than a line is broken between
     * characters (titles without spaces), and the last line is cut with an ellipsis when text is left over.
     */
    fun wrap(text: String, face: PosterFace, size: Float, tracking: Float, max: Float, lines: Int, m: TextMeasure): List<String> {
        val words = ArrayDeque(text.trim().split(WordGap).filter { it.isNotEmpty() })
        if (words.isEmpty() || lines <= 0) return emptyList()
        fun fits(s: String) = m.width(s, face, size, tracking) <= max
        val out = ArrayList<String>()
        while (words.isNotEmpty() && out.size < lines) {
            if (out.size == lines - 1) {
                // the last line takes everything left, cut with an ellipsis
                out += ellipsize(words.joinToString(" "), face, size, tracking, max, m)
                break
            }
            var line = ""
            while (words.isNotEmpty()) {
                val w = words.first()
                val tryLine = if (line.isEmpty()) w else "$line $w"
                if (fits(tryLine)) {
                    line = tryLine
                    words.removeFirst()
                } else {
                    if (line.isEmpty()) {
                        // one word wider than the line: as many characters as fit, the rest goes on
                        var n = w.length - 1
                        while (n > 1 && !fits(w.substring(0, n))) n--
                        if (n in 1 until w.length && Character.isHighSurrogate(w[n - 1])) n = if (n >= 2) n - 1 else n + 1
                        n = n.coerceIn(1, w.length)
                        line = w.substring(0, n)
                        if (n >= w.length) words.removeFirst() else words[0] = w.substring(n)
                    }
                    break
                }
            }
            out += line
        }
        return out
    }
}

/** The proportions of the Auvalys mark's box (AuvalysMark: 402 x 373 grid units). */
internal object AuvalysMarkBox {
    const val ASPECT = 402f / 373f
}
