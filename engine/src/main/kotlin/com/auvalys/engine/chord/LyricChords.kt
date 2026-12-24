package com.auvalys.engine.chord

import com.auvalys.engine.lyrics.LyricsDoc
import com.auvalys.engine.lyrics.LyricsTimeline

/**
 * Where the chords go in synced lyrics: each sung line owns the chords from its start until the next line starts.
 * The chord already sounding when the line starts sits over its first character; a chord that starts while the line
 * is sung sits over the word sung then (word timing), or over the word at the same share of the time until the next
 * line (line timing); chords after the last word follow the line ("trailing"). Chords before the first line are not
 * placed.
 */
object LyricChords {
    /** A chord over [char] of [line] (or after the line's text when [trailing]); [segment] indexes the segments. */
    data class Mark(val line: Int, val char: Int, val trailing: Boolean, val segment: Int)

    /** A chord counts for a line from 150 ms after its start (shorter overlaps belong to the line before). */
    private const val EDGE = 150L

    /** At most this many chords after a line's last word. */
    private const val MAX_TRAILING = 4

    /**
     * Marks per document line (empty lists for lines without a row). [offsetMs] is the lyrics timing offset: lyrics
     * time = audio time + offset. [cuts] are the starts (lyrics time) of instrumental stretches shown as rows of their
     * own (intro, interlude, outro): a line's chords stop there.
     */
    fun place(doc: LyricsDoc, timeline: LyricsTimeline, segments: List<ChordSegment>, offsetMs: Long, cuts: LongArray = LongArray(0)): List<List<Mark>> {
        val lines = doc.lines
        val out = List(lines.size) { ArrayList<Mark>() }
        val main = timeline.mainLines
        if (main.isEmpty() || segments.isEmpty()) return out
        for ((mi, i) in main.withIndex()) {
            val line = lines[i]
            val s = line.startMs
            var e = if (mi + 1 < main.size) lines[main[mi + 1]].startMs else Long.MAX_VALUE
            for (c in cuts) if (c > s + EDGE && c < e) e = c
            var trailing = 0
            for ((k, seg) in segments.withIndex()) {
                if (seg.chord == null) continue
                val a = seg.startMs + offsetMs
                val b = seg.endMs + offsetMs
                if (b <= s + EDGE || (e != Long.MAX_VALUE && a >= e - EDGE)) continue
                if (a <= s + EDGE) {
                    out[i] += Mark(i, 0, false, k)
                    continue
                }
                val at = charAt(doc, timeline, i, a)
                if (at < 0) {
                    if (trailing < MAX_TRAILING) out[i] += Mark(i, line.text.length, true, k)
                    trailing++
                } else {
                    out[i] += Mark(i, at, false, k)
                }
            }
        }
        return out
    }

    /**
     * The first line of every repeat of the chorus ("Reff"): the block of three to six sung lines whose text comes back
     * most often (at least twice, not overlapping, not all lines the same), compared without case and punctuation. Empty
     * when nothing repeats.
     */
    fun reffLines(doc: LyricsDoc): Set<Int> {
        val main = doc.lines.indices.filter { !doc.lines[it].background && doc.lines[it].text.isNotBlank() }
        val norm = main.map { i -> doc.lines[i].text.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), "").replace(Regex(" +"), " ").trim() }
        var best: List<Int> = emptyList()
        var bestCover = 0
        for (len in 6 downTo 3) {
            val starts = HashMap<List<String>, ArrayList<Int>>()
            for (i in 0..norm.size - len) {
                val block = norm.subList(i, i + len)
                if (block.any { it.isEmpty() } || block.toSet().size < 2) continue
                val list = starts.getOrPut(block) { ArrayList() }
                if (list.isEmpty() || i - list.last() >= len) list += i
            }
            for (list in starts.values) {
                val cover = list.size * len
                if (list.size >= 2 && cover > bestCover) {
                    bestCover = cover
                    best = list
                }
            }
        }
        return best.map { main[it] }.toSet()
    }

    /** The character of line [i] sung at lyrics time [t], or -1 after the line's last word. */
    fun charAt(doc: LyricsDoc, timeline: LyricsTimeline, i: Int, t: Long): Int {
        val line = doc.lines[i]
        val text = line.text
        if (line.hasPieces) {
            val ps = line.pieces
            if (t >= ps.last().endMs + 250) return -1
            for ((k, p) in ps.withIndex()) {
                if (p.endMs <= t) continue
                if (t < p.startMs) return p.charStart
                // inside a word: its start, or the next word when the chord comes late in a long word
                val late = t - p.startMs > 0.6 * (p.endMs - p.startMs)
                return if (late && k + 1 < ps.size) ps[k + 1].charStart else p.charStart
            }
            return ps.last().charStart
        }
        // line timing says nothing about when the singing stops: the line is taken to last until the next one (at most 8 s)
        val next = timeline.nextStart(i)
        val end = minOf(if (next > line.startMs) next else line.startMs + 6_000, line.startMs + 8_000)
        if (t >= end) return -1
        val share = ((t - line.startMs).toDouble() / (end - line.startMs).coerceAtLeast(1)).coerceIn(0.0, 1.0)
        val c = (share * text.length).toInt()
        // the nearest word start
        var best = 0
        for (j in text.indices) {
            val start = j == 0 || text[j - 1].isWhitespace() && !text[j].isWhitespace()
            if (start && kotlin.math.abs(j - c) < kotlin.math.abs(best - c)) best = j
        }
        return best
    }
}
