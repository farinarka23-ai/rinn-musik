package com.auvalys.engine.lyrics

/*
 * Lyrics as Auvalys holds them in memory. Every source is turned into a [LyricsDoc]; the app stores the doc as text in
 * the internal LRC-like form ([LrcFormat]) and reads it back with the same parser.
 */

/** Who sings a line. GROUP is "everyone" (v1000 in the stored text). */
enum class Agent(val tag: String) {
    V1("v1"),
    V2("v2"),
    GROUP("v1000"),
    ;

    companion object {
        fun ofTag(tag: String): Agent? = entries.firstOrNull { it.tag.equals(tag, ignoreCase = true) }
    }
}

/** How precisely the lyrics are timed. */
enum class SyncKind { WORD, LINE, NONE }

/**
 * A timed piece of a line: a word or a syllable. [charStart] until [charEnd] is its range in [LyricLine.text] (without
 * the space that may follow it).
 */
data class Piece(
    val charStart: Int,
    val charEnd: Int,
    val startMs: Long,
    val endMs: Long,
)

/**
 * One line. [startMs] is -1 for unsynced lyrics. [endMs] is known for word-timed lines (the end of the last piece),
 * otherwise -1 and the next line's start decides.
 */
data class LyricLine(
    val text: String,
    val startMs: Long = -1,
    val endMs: Long = -1,
    val pieces: List<Piece> = emptyList(),
    val agent: Agent? = null,
    /** Backing vocals that belong to the main line before them. */
    val background: Boolean = false,
) {
    val hasPieces: Boolean get() = pieces.isNotEmpty()
}

data class LyricsDoc(val lines: List<LyricLine>) {
    val kind: SyncKind =
        when {
            lines.any { it.hasPieces } -> SyncKind.WORD
            lines.any { it.startMs >= 0 } -> SyncKind.LINE
            else -> SyncKind.NONE
        }

    val synced: Boolean get() = kind != SyncKind.NONE

    /** True when nothing would be shown (no line with visible text). */
    val isEmpty: Boolean get() = lines.none { it.text.isNotBlank() }

    /** Time of the last stamp (end of the last piece or start of the last line), or -1 for unsynced lyrics. */
    val lastStampMs: Long
        get() = lines.maxOfOrNull { maxOf(it.startMs, it.endMs, it.pieces.lastOrNull()?.endMs ?: -1) } ?: -1

    /** Start of the first sung (non-empty, main) line, or -1. */
    val firstSungMs: Long get() = lines.firstOrNull { !it.background && it.text.isNotBlank() && it.startMs >= 0 }?.startMs ?: -1

    /** Plain text of the lines, one per row, without any timing (for copying and sharing). */
    fun plainText(): String = lines.filter { !it.background }.joinToString("\n") { it.text }

    companion object {
        val EMPTY = LyricsDoc(emptyList())
    }
}

/** The song lyrics are looked up for. */
data class SongQuery(
    /** The title as YouTube shows it. */
    val title: String,
    /** Artist names, " - Topic" already removed. */
    val artists: List<String>,
    val album: String? = null,
    /** Length in seconds; null or 0 when unknown. */
    val durationSec: Int? = null,
    /** 11-character YouTube id; null for music files on the phone. */
    val videoId: String? = null,
    /** A music video or a user upload (its length may differ much more from the album recording). */
    val isVideo: Boolean = false,
) {
    val artist: String get() = artists.joinToString(", ") { it.removeSuffix(" - Topic").trim() }

    val primaryArtist: String get() = artists.firstOrNull()?.removeSuffix(" - Topic")?.trim().orEmpty()

    val durationMs: Long get() = (durationSec ?: 0) * 1000L

    val hasYouTubeId: Boolean get() = videoId != null && videoId.length == 11

    /** Key for memory caches and shared lookups. */
    val key: String get() = videoId ?: "q:" + Titles.normalize(title) + "|" + Titles.normalize(artist)
}

/**
 * The lyrics sources. [key] is what the database stores (never change it); [displayName] is shown in the app.
 */
enum class SourceId(val key: String, val displayName: String, val keyedByVideo: Boolean, val defaultOn: Boolean = true, val alwaysOn: Boolean = false) {
    BETTER_LYRICS("betterlyrics", "BetterLyrics", false),
    BINI_LYRICS("binilyrics", "BiniLyrics", false),
    LRC_RED("lrcred", "lrc.red", false),
    LRCLIB("lrclib", "LrcLib", false),
    SIMPMUSIC("simpmusic", "SimpMusic", true),
    UNISON("unison", "Unison", false),
    KUGOU("kugou", "KuGou", false),
    PAXSENIX("paxsenix", "Paxsenix", false),
    LYRICS_PLUS("lyricsplus", "LyricsPlus", false, defaultOn = false),
    ZEMER("zemer", "Zemer", true),
    YT_SUBTITLES("yt_subtitles", "YouTube", true, alwaysOn = true),
    YT_MUSIC("yt_music", "YouTube Music", true, alwaysOn = true),
    ;

    companion object {
        /** The default priority order (16.1). */
        val DEFAULT_ORDER: List<SourceId> = entries.toList()

        fun ofKey(key: String?): SourceId? = entries.firstOrNull { it.key == key }

        /**
         * Brings a saved order up to date: unknown names dropped, duplicates removed, missing sources added. A source
         * that is missing is put just before the first saved source that follows it in the default order, but never
         * above the user's first source; when nothing follows it, at the end.
         */
        fun normalizeOrder(saved: List<String>): List<SourceId> {
            val out = ArrayList<SourceId>()
            for (k in saved) {
                val s = ofKey(k) ?: continue
                if (s !in out) out += s
            }
            if (out.isEmpty()) return DEFAULT_ORDER
            for (s in DEFAULT_ORDER) {
                if (s in out) continue
                val after = DEFAULT_ORDER.drop(DEFAULT_ORDER.indexOf(s) + 1)
                val anchor = out.indexOfFirst { it in after }
                when {
                    anchor < 0 -> out += s
                    anchor == 0 -> out.add(1.coerceAtMost(out.size), s)
                    else -> out.add(anchor, s)
                }
            }
            // the two YouTube sources always come last, in this order
            out.remove(SourceId.YT_SUBTITLES)
            out.remove(SourceId.YT_MUSIC)
            out += SourceId.YT_SUBTITLES
            out += SourceId.YT_MUSIC
            return out
        }
    }
}

/** Special source names the app stores besides [SourceId.key]. */
object SourceNames {
    const val MANUAL = "manual"
    const val PREVIOUS = "previous"
    const val NOT_FOUND = "none"
}
