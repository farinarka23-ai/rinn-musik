package com.auvalys.music.feature.lyrics.share

import com.auvalys.engine.lyrics.LyricsDoc
import com.auvalys.engine.lyrics.SyncKind
import kotlin.math.abs

/** A timed word (or syllable) of a [VideoLine]: [charStart] until [charEnd] in the line's text, times in ms. */
data class VideoWord(val charStart: Int, val charEnd: Int, val startMs: Long, val endMs: Long)

/**
 * A selected lyric line as the share video uses it. Times are in SONG time (the lyrics offset already applied), or
 * relative to the clip start after [VideoClip.relative]; -1 for plain lyrics.
 */
data class VideoLine(val text: String, val startMs: Long = -1, val endMs: Long = -1, val words: List<VideoWord> = emptyList())

/** The part of the song a video plays, in song time (ms). */
data class ClipRange(val startMs: Long, val endMs: Long) {
    val lengthMs: Long get() = endMs - startMs
}

/**
 * The maths of the share video's clip (no Android parts, unit-tested): which document lines the user picked, their
 * times in the song, and the part of the song the video plays.
 *
 * - Synced lines: from the first line's start minus [LEAD_IN_MS] to the end of the last line plus [TAIL_MS] (the audio
 *   fades out there), at most [MAX_MS], at least [MIN_MS] (made longer at the end first, then at the start).
 * - The user may move the start by up to [NUDGE_LIMIT_MS] either way; the end stays where it was (caps applied again).
 * - Plain lyrics and the player card without lines: [FREE_DEFAULT_MS] from the song's current position.
 * - Everything stays inside the song (0 until its length, when known).
 */
object VideoClip {
    const val LEAD_IN_MS = 800L
    const val TAIL_MS = 600L
    const val MIN_MS = 5_000L
    const val MAX_MS = 30_000L
    const val NUDGE_LIMIT_MS = 10_000L
    const val FREE_DEFAULT_MS = 15_000L

    /** A line-timed line ends where the next one starts, but never later than this after its own start. */
    const val LINE_MAX_MS = 8_000L

    /**
     * Finds the document lines the user picked: [selected] are line texts in document order (the lyrics view hands
     * texts, not positions). When a run of lines repeats (a chorus), the occurrence whose first line is closest to
     * [nearLyricMs] (the playing position in lyrics time) wins; for plain lyrics the first one. Background vocals are
     * never picked (the view does not let them be selected; a chorus often has its own words as a backing line). Null
     * when the texts are not all found in this document (the lyrics changed meanwhile).
     */
    fun match(doc: LyricsDoc, selected: List<String>, nearLyricMs: Long): List<Int>? {
        if (selected.isEmpty()) return null
        val lines = doc.lines
        var best: List<Int>? = null
        var bestDistance = Long.MAX_VALUE
        for (s in lines.indices) {
            if (lines[s].background || lines[s].text != selected[0]) continue
            val found = ArrayList<Int>(selected.size)
            found += s
            var at = s + 1
            for (k in 1 until selected.size) {
                while (at < lines.size && (lines[at].background || lines[at].text != selected[k])) at++
                if (at >= lines.size) break
                found += at
                at++
            }
            if (found.size != selected.size) continue
            val start = lines[s].startMs
            val distance = if (start < 0 || nearLyricMs < 0) 0L else abs(start - nearLyricMs)
            if (distance < bestDistance) {
                best = found
                bestDistance = distance
            }
        }
        return best
    }

    /**
     * The picked lines with their times in song time: a lyric time minus [offsetMs] (the lyrics offset is added to the
     * playing position before lines are looked up). Word-timed lines end with their last word; line-timed lines end
     * where the next line starts, at most [LINE_MAX_MS] later (an instrumental break after the last line does not end
     * up in the clip), and the last line of the song gets an estimate from its length.
     */
    fun timedLines(doc: LyricsDoc, indices: List<Int>, offsetMs: Long): List<VideoLine> {
        val synced = doc.kind != SyncKind.NONE
        return indices.mapNotNull { i ->
            val line = doc.lines.getOrNull(i) ?: return@mapNotNull null
            if (!synced || line.startMs < 0) return@mapNotNull VideoLine(line.text)
            val start = line.startMs
            val end =
                when {
                    line.hasPieces -> maxOf(line.endMs, line.pieces.maxOf { it.endMs })
                    line.endMs > start -> line.endMs
                    else -> {
                        val next = doc.lines.drop(i + 1).firstOrNull { it.startMs > start }?.startMs
                        val estimate = start + estimateMs(line.text)
                        minOf(next ?: estimate, start + LINE_MAX_MS)
                    }
                }
            VideoLine(
                line.text,
                start - offsetMs,
                end - offsetMs,
                line.pieces.map { VideoWord(it.charStart, it.charEnd, it.startMs - offsetMs, it.endMs - offsetMs) },
            )
        }
    }

    /**
     * The song's lines around the picked ones, for the "Fokus" look: up to [before] sung lines before the first pick and
     * up to [after] after the last one (blank lines and background vocals skipped), with their times like [timedLines].
     */
    fun around(doc: LyricsDoc, indices: List<Int>, offsetMs: Long, before: Int = 2, after: Int = 3): Pair<List<VideoLine>, List<VideoLine>> {
        if (indices.isEmpty()) return emptyList<VideoLine>() to emptyList()
        fun sung(i: Int) = !doc.lines[i].background && doc.lines[i].text.isNotBlank()
        val first = indices.first()
        val last = indices.last()
        val earlier = (first - 1 downTo 0).filter { sung(it) }.take(before).reversed()
        val later = (last + 1 until doc.lines.size).filter { sung(it) }.take(after)
        return timedLines(doc, earlier, offsetMs) to timedLines(doc, later, offsetMs)
    }

    /** How long a line without an end is sung, from its words: 1.2 s plus 0.45 s per word, 2.5 s to [LINE_MAX_MS]. */
    fun estimateMs(text: String): Long {
        val words = text.split(' ').count { it.isNotBlank() }
        return (1_200L + words * 450L).coerceIn(2_500L, LINE_MAX_MS)
    }

    /** True when every line has a time (the video can follow the song). */
    fun synced(lines: List<VideoLine>): Boolean = lines.isNotEmpty() && lines.all { it.startMs >= 0 }

    /** The clip of synced [lines] (song time), with the user's start shift [nudgeMs]. */
    fun forLines(lines: List<VideoLine>, songMs: Long, nudgeMs: Long = 0): ClipRange {
        require(synced(lines)) { "lines without times" }
        val first = lines.minOf { it.startMs }
        val last = lines.maxOf { maxOf(it.endMs, it.startMs) }
        val start = first - LEAD_IN_MS + nudgeMs.coerceIn(-NUDGE_LIMIT_MS, NUDGE_LIMIT_MS)
        return fit(start, last + TAIL_MS, songMs)
    }

    /**
     * A clip of [lengthMs] from [startMs] (plain lyrics, the player card without lines); near the song's end the start
     * moves back so the clip keeps its length.
     */
    fun forFree(startMs: Long, lengthMs: Long, songMs: Long): ClipRange {
        val length = lengthMs.coerceIn(MIN_MS, MAX_MS)
        val start = if (songMs > 0 && startMs + length > songMs) songMs - length else startMs
        return fit(start, start + length, songMs)
    }

    /**
     * Applies the limits: start not before 0, at most [MAX_MS] (the end moves), at least [MIN_MS] (the end moves
     * later, then the start earlier when the song ends first), never past the song's end ([songMs] <= 0 = unknown).
     */
    fun fit(startMs: Long, endMs: Long, songMs: Long): ClipRange {
        var start = startMs.coerceAtLeast(0)
        var end = maxOf(endMs, start)
        if (songMs > 0) {
            start = start.coerceAtMost(maxOf(0, songMs - MIN_MS))
            end = end.coerceAtMost(songMs)
        }
        if (end - start > MAX_MS) end = start + MAX_MS
        if (end - start < MIN_MS) {
            end = start + MIN_MS
            if (songMs > 0 && end > songMs) {
                end = songMs
                start = maxOf(0, end - MIN_MS)
            }
        }
        return ClipRange(start, end)
    }

    /** [lines] with times relative to the clip start (what the renderer draws with). */
    fun relative(lines: List<VideoLine>, clip: ClipRange): List<VideoLine> =
        lines.map { l ->
            if (l.startMs < 0) l else l.copy(startMs = l.startMs - clip.startMs, endMs = l.endMs - clip.startMs, words = l.words.map { it.copy(startMs = it.startMs - clip.startMs, endMs = it.endMs - clip.startMs) })
        }

    /** Gain of the audio at [tMs] of a clip of [lengthMs]: 0.35 s fade in, 0.8 s fade out (both eased). */
    fun gain(tMs: Double, lengthMs: Double): Double {
        val fadeIn = (tMs / FADE_IN_MS).coerceIn(0.0, 1.0)
        val fadeOut = ((lengthMs - tMs) / FADE_OUT_MS).coerceIn(0.0, 1.0)
        val g = minOf(fadeIn, fadeOut)
        return g * g * (3 - 2 * g)
    }

    const val FADE_IN_MS = 350.0
    const val FADE_OUT_MS = 800.0
}
