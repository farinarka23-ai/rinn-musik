package com.auvalys.engine.lyrics

/** Lyrics a source offers for a song, with what the source says it matched. */
data class Candidate(
    val source: SourceId,
    val doc: LyricsDoc,
    /** The title the source matched; null when it does not say. */
    val title: String? = null,
    val artist: String? = null,
    /** Length of the recording the source has, when it says. */
    val durationMs: Long? = null,
    /** False when the server does not report what it matched (a full-title hit then carries no title). */
    val reportsMatch: Boolean = title != null,
    /** Found only after a version word was dropped from the title: another version of the song. */
    val versionDropped: Boolean = false,
    /** A short extra note for the manual search list (album, "synced", ...). */
    val note: String? = null,
) {
    val text: String get() = LrcFormat.write(doc)
}

/** What asking one source gave. */
sealed interface SourceAnswer {
    /** Lyrics; [candidates] are in the source's own order of preference. */
    data class Found(val candidates: List<Candidate>) : SourceAnswer

    /** The source answered and has nothing for this song (HTTP 4xx, empty answer, no match). */
    data object Nothing : SourceAnswer

    /** The source could not be reached (offline, DNS, TLS, timeout, HTTP 5xx or 429). */
    data class Unreachable(val reason: String) : SourceAnswer

    companion object {
        fun of(candidates: List<Candidate>): SourceAnswer =
            candidates.filter { !it.doc.isEmpty }.let { if (it.isEmpty()) Nothing else Found(it) }
    }
}

/** One lyrics service. Implementations never throw (except for cancellation): failures are answers too. */
interface LyricsSource {
    val id: SourceId

    /** Lyrics for the playing song, best candidates first. */
    suspend fun fetch(song: SongQuery): SourceAnswer

    /** Every candidate for a manual search (16.6); by default the same as [fetch]. */
    suspend fun search(song: SongQuery): SourceAnswer = fetch(song)
}

/** Can [source] be asked for [song]? Video-keyed sources need a YouTube id (phone files have none). */
fun SourceId.canServe(song: SongQuery): Boolean = !keyedByVideo || song.hasYouTubeId
