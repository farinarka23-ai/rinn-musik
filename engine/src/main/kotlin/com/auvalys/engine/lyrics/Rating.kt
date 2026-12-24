package com.auvalys.engine.lyrics

import kotlin.math.abs

/** How good an answer is, best first (16.2 step 3). */
enum class Rank {
    VERIFIED_WORD,
    VERIFIED_LINE,
    /** Timed, but the source's recording is 3-8 s off or it cannot confirm the version. */
    LOOSE,
    /** A music video much further off in length whose lyrics still fit inside it. */
    DISTANT,
    /** Timed but stops before half the song. */
    SHORT,
    /** No timing. */
    PLAIN,
    /** Another song, another version or timing past the end: never chosen automatically. */
    REJECTED,
    ;

    val usable: Boolean get() = this != REJECTED
    val verified: Boolean get() = this == VERIFIED_WORD || this == VERIFIED_LINE
}

enum class RejectReason { OTHER_SONG, OTHER_VERSION, PAST_END, LENGTH, EMPTY }

data class Rated(val candidate: Candidate, val rank: Rank, val reason: RejectReason? = null) {
    val source: SourceId get() = candidate.source
    val doc: LyricsDoc get() = candidate.doc
}

object Rating {
    fun rate(song: SongQuery, c: Candidate): Rated {
        val doc = c.doc
        if (doc.isEmpty) return Rated(c, Rank.REJECTED, RejectReason.EMPTY)
        var unmatchedGuest = false
        if (c.title != null) {
            val cmp = Titles.compare(song, c.title, c.artist)
            when (cmp.verdict) {
                Titles.Verdict.OTHER_SONG -> return Rated(c, Rank.REJECTED, RejectReason.OTHER_SONG)
                Titles.Verdict.OTHER_VERSION -> return Rated(c, Rank.REJECTED, RejectReason.OTHER_VERSION)
                Titles.Verdict.SAME -> unmatchedGuest = cmp.songHasUnmatchedGuest
            }
        }
        if (c.versionDropped) return Rated(c, Rank.REJECTED, RejectReason.OTHER_VERSION)
        if (!doc.synced) return Rated(c, Rank.PLAIN)
        val songMs = song.durationMs
        val last = doc.lastStampMs
        if (songMs > 0) {
            if (last > songMs + 8000) return Rated(c, Rank.REJECTED, RejectReason.PAST_END)
            if (last < songMs / 2) return Rated(c, Rank.SHORT)
        }
        var rank = if (doc.kind == SyncKind.WORD) Rank.VERIFIED_WORD else Rank.VERIFIED_LINE
        val hitMs = c.durationMs?.takeIf { it > 0 }
        val strict = if (c.source.keyedByVideo) 10_000L else 3_000L
        if (songMs > 0 && hitMs != null) {
            val gap = abs(hitMs - songMs)
            if (gap > strict) {
                if (unmatchedGuest) return Rated(c, Rank.REJECTED, RejectReason.LENGTH)
                rank =
                    when {
                        gap <= 8_000 -> Rank.LOOSE
                        song.isVideo && gap <= distantLimit(songMs) && last <= songMs + 8000 -> Rank.DISTANT
                        else -> return Rated(c, Rank.REJECTED, RejectReason.LENGTH)
                    }
            }
        } else if (unmatchedGuest) {
            rank = Rank.LOOSE
        }
        if (rank.verified && !c.reportsMatch && Titles.hasVersion(song.title)) rank = Rank.LOOSE
        return Rated(c, rank)
    }

    /** Music videos and uploads may be off by 15 % of the length, clamped to 30-45 s. */
    fun distantLimit(songMs: Long): Long = (songMs * 0.15).toLong().coerceIn(30_000L, 45_000L)

    /** The best rated candidate of an answer (ties keep the source's own order). */
    fun best(song: SongQuery, answer: SourceAnswer?): Rated? {
        if (answer !is SourceAnswer.Found) return null
        return answer.candidates.map { rate(song, it) }.withIndex().minWithOrNull(compareBy({ it.value.rank.ordinal }, { it.index }))?.value
    }

    /**
     * The outlier rule (16.2 step 6): with at least three usable timed answers, an answer whose first sung line and
     * last stamp are both more than 4 s from where two others agree (within 3 s) is set aside while anything else is
     * usable.
     */
    fun dropOutliers(answers: List<Rated>): List<Rated> {
        val timed = answers.filter { it.rank.usable && it.doc.synced }
        if (timed.size < 3) return answers
        fun first(r: Rated) = r.doc.firstSungMs
        fun last(r: Rated) = r.doc.lastStampMs
        val outliers = HashSet<Rated>()
        for (r in timed) {
            val others = timed.filter { it !== r }
            var agreeing: Pair<Rated, Rated>? = null
            loop@ for (i in others.indices) for (j in i + 1 until others.size) {
                val a = others[i]
                val b = others[j]
                if (abs(first(a) - first(b)) <= 3000 && abs(last(a) - last(b)) <= 3000) {
                    agreeing = a to b
                    break@loop
                }
            }
            val (a, b) = agreeing ?: continue
            val f = (first(a) + first(b)) / 2
            val l = (last(a) + last(b)) / 2
            if (abs(first(r) - f) > 4000 && abs(last(r) - l) > 4000) outliers += r
        }
        if (outliers.isEmpty()) return answers
        val rest = answers.filter { it !in outliers }
        return if (rest.any { it.rank.usable }) rest else answers
    }
}
