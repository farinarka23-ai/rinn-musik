package com.auvalys.engine.chord

/**
 * A chord the user set by hand for the stretch [startMs]..[endMs] of the song (audio time, before transposition;
 * [chord] null = no chord). Edits are kept apart from the analysis, so they survive when the analyser runs again.
 */
data class ChordEdit(val startMs: Long, val endMs: Long, val chord: Chord?)

object ChordEdits {
    /** [segments] with every edit laid over them; neighbours with the same chord become one. */
    fun apply(segments: List<ChordSegment>, edits: List<ChordEdit>): List<ChordSegment> {
        if (edits.isEmpty()) return segments
        var out = segments
        for (e in edits.sortedBy { it.startMs }) {
            if (e.endMs <= e.startMs) continue
            out = cut(out, e.startMs, e.endMs) + ChordSegment(e.startMs, e.endMs, e.chord)
        }
        return merge(out.sortedBy { it.startMs })
    }

    /** The edits after the user set [edit]: older edits under it are cut away, the new one added. */
    fun add(edits: List<ChordEdit>, edit: ChordEdit): List<ChordEdit> = remove(edits, edit.startMs, edit.endMs) + edit

    /** The edits with nothing left between [startMs] and [endMs] (back to the analysis there). */
    fun remove(edits: List<ChordEdit>, startMs: Long, endMs: Long): List<ChordEdit> {
        val out = ArrayList<ChordEdit>()
        for (e in edits) {
            if (e.endMs <= startMs || e.startMs >= endMs) {
                out += e
                continue
            }
            if (e.startMs < startMs) out += e.copy(endMs = startMs)
            if (e.endMs > endMs) out += e.copy(startMs = endMs)
        }
        return out.sortedBy { it.startMs }
    }

    /** True when an edit covers [ms]. */
    fun editedAt(edits: List<ChordEdit>, ms: Long): Boolean = edits.any { ms >= it.startMs && ms < it.endMs }

    private fun cut(segs: List<ChordSegment>, a: Long, b: Long): List<ChordSegment> {
        val out = ArrayList<ChordSegment>()
        for (s in segs) {
            if (s.endMs <= a || s.startMs >= b) {
                out += s
                continue
            }
            if (s.startMs < a) out += s.copy(endMs = a)
            if (s.endMs > b) out += s.copy(startMs = b)
        }
        return out
    }

    private fun merge(segs: List<ChordSegment>): List<ChordSegment> {
        val out = ArrayList<ChordSegment>()
        for (s in segs) {
            val last = out.lastOrNull()
            if (last != null && last.chord == s.chord && last.endMs >= s.startMs) {
                out[out.size - 1] = last.copy(endMs = maxOf(last.endMs, s.endMs))
            } else {
                out += s
            }
        }
        return out
    }
}
