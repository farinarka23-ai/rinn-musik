package com.auvalys.engine.spotify

import kotlin.math.abs

/** The song playing in Auvalys, as the animated-cover lookups see it. */
data class PlayingSong(
    val title: String,
    /** Credits as shown ("A, B" or "A & B" are both fine). */
    val artists: List<String>,
    val album: String?,
    val durationSec: Int?,
    /** A music video rather than an audio track (longer intros and outros are allowed). */
    val isVideo: Boolean = false,
) {
    val primaryArtist: String get() = artists.firstOrNull()?.let(TextMatch::primaryArtist).orEmpty()
}

/**
 * The strict Spotify Canvas match (FEATURES 20): no clip is better than a clip of another song. A candidate must have
 * the same title core, the same take markers (both directions), no extra remarks the playing title lacks, a credited
 * artist of the same whole name, and a length within 30 s (90 s for music videos).
 */
object CanvasMatch {
    fun searchQuery(song: PlayingSong): String {
        val p = TextMatch.parts(song.title, song.artists)
        val words = (listOf(p.core) + p.markers.filterNot { it.startsWith("part") } + listOf(TextMatch.fold(song.primaryArtist)))
            .filter { it.isNotBlank() }
        return words.joinToString(" ").replace(Regex("\\s+"), " ").trim().take(200)
    }

    /** Cache key: (primary artist, title core, take markers). */
    fun cacheKey(song: PlayingSong): String {
        val p = TextMatch.parts(song.title, song.artists)
        return TextMatch.artistKey(song.primaryArtist) + "|" + p.core + "|" + p.markers.sorted().joinToString(",")
    }

    fun accepts(song: PlayingSong, candidate: SpotifyTrack): Boolean {
        val mine = TextMatch.parts(song.title, song.artists)
        val theirs = TextMatch.parts(candidate.title, candidate.artists)
        if (mine.core.isEmpty() || mine.core != theirs.core) return false
        if (mine.markers != theirs.markers) return false
        if (!mine.extras.containsAll(theirs.extras)) return false
        if (!TextMatch.sameArtist(song.artists, candidate.artists)) return false
        val a = song.durationSec
        val b = candidate.durationMs?.let { (it / 1000).toInt() }
        if (a != null && a > 0 && b != null && b > 0) {
            val limit = if (song.isVideo) 90 else 30
            if (abs(a - b) > limit) return false
        }
        return true
    }

    /** Accepted candidates, best first: the same album first, then the closest length. */
    fun rank(song: PlayingSong, candidates: List<SpotifyTrack>): List<SpotifyTrack> {
        val album = song.album?.let(TextMatch::normalize)?.takeIf { it.isNotEmpty() }
        return candidates
            .filter { accepts(song, it) }
            .sortedWith(
                compareBy<SpotifyTrack>(
                    { if (album != null && it.album?.let(TextMatch::normalize) == album) 0 else 1 },
                    {
                        val a = song.durationSec
                        val b = it.durationMs?.let { ms -> (ms / 1000).toInt() }
                        if (a != null && b != null) abs(a - b) else Int.MAX_VALUE
                    },
                ),
            )
    }
}
