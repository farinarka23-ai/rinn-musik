package com.auvalys.engine.lyrics

/**
 * Display timing of synced lyrics (16.9, 16.11, 18.10), computed once per document so that per-frame questions are
 * cheap and allocation free.
 */
class LyricsTimeline(val doc: LyricsDoc) {
    val lines: List<LyricLine> = doc.lines
    private val n = lines.size

    /** Start of the next main line with a later start, per line (Long.MAX_VALUE when none). */
    private val nextMainStart = LongArray(n)

    /** When each line stops being active. */
    val activeEnd = LongArray(n)

    /** When the sweep of each line is complete. */
    val sweepEnd = LongArray(n)

    /** Indices of main (not background) lines with text, in order. */
    val mainLines: IntArray

    init {
        var next = Long.MAX_VALUE
        for (i in n - 1 downTo 0) {
            nextMainStart[i] = next
            val l = lines[i]
            if (!l.background && l.startMs >= 0) next = l.startMs
        }
        for (i in 0 until n) {
            val l = lines[i]
            val nm = nextMainStart[i]
            activeEnd[i] =
                when {
                    l.startMs < 0 -> -1
                    l.background -> {
                        // backing vocals stay while their own pieces run, at least until their main line ends
                        val own = if (l.endMs > 0) l.endMs else l.startMs + 2000
                        own
                    }
                    l.hasPieces -> maxOf(l.endMs, l.startMs + 1)
                    else -> if (nm == Long.MAX_VALUE) l.startMs + 4000 else nm
                }
            sweepEnd[i] =
                when {
                    l.startMs < 0 -> -1
                    l.hasPieces -> l.endMs
                    else -> {
                        // line timing: up to the next line (the last line: start + 4 s), at most start + max(1.6 s, 95 ms per char)
                        val natural = l.startMs + maxOf(1600L, 95L * l.text.length)
                        minOf(if (nm == Long.MAX_VALUE) l.startMs + 4000 else nm, natural)
                    }
                }
        }
        mainLines = (0 until n).filter { !lines[it].background && lines[it].text.isNotBlank() && lines[it].startMs >= 0 }.toIntArray()
    }

    /**
     * Filled part of line [i] at [t], in characters (fractional): word by word when the line has pieces (waiting
     * between words), otherwise linear over [sweepEnd].
     */
    fun filledChars(i: Int, t: Long): Float {
        val l = lines[i]
        val len = l.text.length
        if (l.startMs < 0 || t <= l.startMs && !l.hasPieces) return 0f
        if (l.hasPieces) {
            val ps = l.pieces
            if (t <= ps[0].startMs) return ps[0].charStart.toFloat().coerceAtMost(0f)
            // binary search for the last piece that started
            var lo = 0
            var hi = ps.size - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) ushr 1
                if (ps[mid].startMs <= t) lo = mid else hi = mid - 1
            }
            val p = ps[lo]
            if (t >= p.endMs) {
                // between words: everything up to this piece (and the space after it) is sung
                return if (lo == ps.size - 1) len.toFloat() else p.charEnd.toFloat()
            }
            val f = (t - p.startMs).toFloat() / (p.endMs - p.startMs).coerceAtLeast(1)
            return p.charStart + (p.charEnd - p.charStart) * f
        }
        val end = sweepEnd[i]
        if (t >= end) return len.toFloat()
        return len * ((t - l.startMs).toFloat() / (end - l.startMs).coerceAtLeast(1))
    }

    /** Share of line [i] that is sung at [t], 0..1. */
    fun progress(i: Int, t: Long): Float {
        val len = lines[i].text.length
        return if (len == 0) 0f else (filledChars(i, t) / len).coerceIn(0f, 1f)
    }

    /**
     * The main line shown in a one-line view (small player line, island) at [t]: a line shows [leadMs] before its
     * stamp and ends at its last word (word timing) or at the next line, or after max(1.6 s, 95 ms per character),
     * whichever is first; the last line lasts 4 s. -1 when no line is due.
     */
    fun singleLineAt(t: Long, leadMs: Long = 120): Int {
        val m = mainLines
        if (m.isEmpty()) return -1
        val tt = t + leadMs
        var lo = 0
        var hi = m.size - 1
        if (lines[m[0]].startMs > tt) return -1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (lines[m[mid]].startMs <= tt) lo = mid else hi = mid - 1
        }
        val i = m[lo]
        return if (t <= singleLineEnd(i)) i else -1
    }

    /** When line [i] stops showing in a one-line view (see [singleLineAt]). */
    fun singleLineEnd(i: Int): Long {
        val l = lines[i]
        val nm = nextMainStart[i]
        return when {
            l.hasPieces -> l.endMs
            nm == Long.MAX_VALUE -> l.startMs + 4000
            else -> minOf(nm, l.startMs + maxOf(1600L, 95L * l.text.length))
        }
    }

    /** Index of the newest main line that has started at [t] (for scrolling), or -1 before the first line. */
    fun latestStarted(t: Long): Int {
        val m = mainLines
        if (m.isEmpty() || lines[m[0]].startMs > t) return -1
        var lo = 0
        var hi = m.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (lines[m[mid]].startMs <= t) lo = mid else hi = mid - 1
        }
        return m[lo]
    }

    /** True while line [i] is active at [t] (duets may have several active lines). */
    fun isActive(i: Int, t: Long): Boolean {
        val l = lines[i]
        return l.startMs in 0..t && t < activeEnd[i]
    }

    /** Start of the next main line after line [i], or -1. */
    fun nextStart(i: Int): Long = nextMainStart[i].let { if (it == Long.MAX_VALUE) -1 else it }
}
