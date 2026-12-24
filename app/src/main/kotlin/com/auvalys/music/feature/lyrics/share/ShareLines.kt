package com.auvalys.music.feature.lyrics.share

import android.util.Log
import com.auvalys.music.AppGraph
import com.auvalys.music.feature.lyrics.LyricsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The user's lines as both share studios use them: [selected] with their times in SONG time when the stored lyrics have
 * them (plain otherwise), and for the "Fokus" look a few lines of the song [before] and [after] them.
 */
data class ShareLines(val selected: List<VideoLine>, val before: List<VideoLine> = emptyList(), val after: List<VideoLine> = emptyList()) {
    /** Every user's line has a time (the video can follow the song, "Fokus" can play). */
    val synced: Boolean get() = VideoClip.synced(selected)

    /** All lines of the "Fokus" look in order, and where the user's lines are among them. */
    val rows: List<VideoLine> get() = before + selected + after
    val selectedRows: IntRange get() = before.size until before.size + selected.size

    companion object {
        fun plain(texts: List<String>) = ShareLines(texts.map { VideoLine(it) })

        /**
         * Finds [texts] in the song's stored lyrics (the occurrence nearest [positionMs], the playing position in song
         * time, when a chorus repeats); plain lines when there are none or they changed.
         */
        suspend fun load(graph: AppGraph, songId: String, texts: List<String>, positionMs: Long): ShareLines {
            if (texts.isEmpty()) return plain(texts)
            val stored = withTimeoutOrNull(3_000) { LyricsRepository.get(graph).observe(songId).first() } ?: return plain(texts)
            val indices = VideoClip.match(stored.doc, texts, positionMs + stored.offsetMs)
            if (indices == null) {
                Log.i("AuvalysVideo", "lines not found (${stored.doc.kind})")
                return plain(texts)
            }
            val selected = VideoClip.timedLines(stored.doc, indices, stored.offsetMs)
            val (before, after) = VideoClip.around(stored.doc, indices, stored.offsetMs)
            Log.i("AuvalysVideo", "lines $indices (${stored.doc.kind}, offset ${stored.offsetMs} ms): " + selected.joinToString { "${it.startMs}-${it.endMs}" })
            return ShareLines(selected, before, after)
        }
    }
}
