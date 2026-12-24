package com.auvalys.music.feature.imports

import com.auvalys.engine.YouTubeMusic
import com.auvalys.engine.model.SearchFilter
import com.auvalys.engine.model.SearchPage
import com.auvalys.engine.model.Track
import com.auvalys.engine.spotify.TextMatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max

/** A song from another service that should be found on YouTube Music. */
data class WantedSong(
    val title: String,
    val artists: List<String>,
    val durationSec: Int?,
    val album: String? = null,
) {
    val label: String get() = if (artists.isEmpty()) title else "$title - ${artists.joinToString(", ")}"
}

/**
 * Finds a song on YouTube Music (FEATURES 30.3; also used by the Spotify library, 19.7). Searches go through the app's
 * YouTube Music search, each tried twice 600 ms apart, with 120 ms between searches. Rounds: the songs filter (three
 * queries), the videos filter, the mixed results of the first query, and a last resort (same title and artist, closest
 * length). Translated titles: a song (not a video) by the same artist within 2 s is accepted with another title.
 */
class SongMatcher(private val yt: YouTubeMusic) {
    private class Scored(val track: Track, val sim: Double, val artistAgrees: Boolean, val score: Double, val accepted: Boolean, val delta: Int?)

    suspend fun match(song: WantedSong): Track? {
        val cleaned = TextMatch.cleanTitle(song.title)
        val main = song.artists.firstOrNull()?.let(TextMatch::primaryArtist).orEmpty()
        val q1 = listOf(cleaned, song.artists.take(2).joinToString(" ")).joinToString(" ").trim()
        val q2 = "$cleaned $main".trim()
        val q3 = "${song.title} $main".trim()
        val seen = LinkedHashMap<String, Scored>()
        var first = true

        suspend fun round(query: String, filter: SearchFilter): Track? {
            if (!first) delay(120)
            first = false
            val page = search(query, filter) ?: return null
            val candidates = tracksOf(page, filter).take(10)
            var best: Scored? = null
            for (c in candidates) {
                val s = score(song, cleaned, c)
                seen.putIfAbsent(c.videoId, s)
                if (s.accepted && (best == null || s.score > best.score)) best = s
            }
            return best?.track
        }

        for (q in listOf(q1, q2, q3).distinct()) round(q, SearchFilter.SONGS)?.let { return it }
        for (q in listOf(q1, q2).distinct()) round(q, SearchFilter.VIDEOS)?.let { return it }
        round(q1, SearchFilter.ALL)?.let { return it }
        // last resort: same title and artist, closest length wins, songs before videos
        return seen.values
            .filter { it.artistAgrees && it.sim >= 0.75 }
            .sortedWith(compareBy<Scored>({ it.delta ?: Int.MAX_VALUE }, { if (it.track.isVideo) 1 else 0 }))
            .firstOrNull()?.track
    }

    private suspend fun search(query: String, filter: SearchFilter): SearchPage? {
        repeat(2) { attempt ->
            try {
                return yt.search(query, filter)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == 0) delay(600)
            }
        }
        return null
    }

    private fun tracksOf(page: SearchPage, filter: SearchFilter): List<Track> {
        val out = ArrayList<Track>()
        (page.top as? Track)?.let(out::add)
        for (shelf in page.shelves) for (i in shelf.items) if (i is Track) out += i
        val distinct = out.distinctBy { it.videoId }
        return when (filter) {
            SearchFilter.SONGS -> distinct.filter { !it.isVideo }.ifEmpty { distinct }
            else -> distinct
        }
    }

    private fun score(song: WantedSong, cleaned: String, c: Track): Scored {
        val candArtists = c.artists.map { it.name }
        val wantTitle = titleKey(cleaned, song.artists)
        val candTitle = titleKey(c.title, candArtists + song.artists)
        var sim = similarity(wantTitle, candTitle)
        val artistAgrees = artistAgrees(song.artists, candArtists, if (c.isVideo) c.title else null)
        if (artistAgrees) {
            val words = wantTitle.split(' ').filter { it.isNotEmpty() }
            val cw = candTitle.split(' ').toSet()
            if (words.isNotEmpty() && cw.containsAll(words)) sim = max(sim, 0.75)
        }
        val a = song.durationSec?.takeIf { it > 0 }
        val b = c.durationSec?.takeIf { it > 0 }
        val delta = if (a != null && b != null) abs(a - b) else null
        val limit = if (c.isVideo) 15 else 10
        val durationOk = delta == null || delta <= limit
        val translated = !c.isVideo && artistAgrees && delta != null && delta <= 2
        val accepted = (sim >= 0.6 && (artistAgrees || sim >= 0.85) && durationOk) || translated
        val closeness = if (delta == null) 0.5 else 1.0 - (delta.toDouble() / limit).coerceAtMost(1.0)
        val score = 0.5 * sim + (if (artistAgrees) 0.3 else 0.0) + 0.2 * closeness + (if (!c.isVideo) 0.05 else 0.0)
        return Scored(c, sim, artistAgrees, score, accepted, delta)
    }

    companion object {
        /** A title reduced for comparing: accents, case, punctuation, packaging and an "Artist - " prefix removed. */
        internal fun titleKey(title: String, artists: List<String>): String {
            val p = TextMatch.parts(title, artists)
            val core = p.core.ifEmpty { TextMatch.normalize(title) }
            return (listOf(core) + p.markers.sorted()).joinToString(" ").trim()
        }

        internal fun similarity(a: String, b: String): Double {
            if (a.isEmpty() || b.isEmpty()) return 0.0
            if (a == b) return 1.0
            var s = max(TextMatch.wordOverlap(a, b), TextMatch.letterPairs(a, b))
            if (TextMatch.isWordPrefix(a, b)) s = max(s, 0.75)
            return s
        }

        /** Whole-word containment, or 0.8 letter-pair similarity, or the artist written in a video's title. */
        internal fun artistAgrees(wanted: List<String>, candidate: List<String>, videoTitle: String?): Boolean {
            val ws = wanted.flatMap { listOf(it) + TextMatch.splitCredit(it) }.map(TextMatch::normalize).filter { it.isNotEmpty() }.distinct()
            if (ws.isEmpty()) return false
            val cs = candidate.flatMap { listOf(it) + TextMatch.splitCredit(it) }.map { TextMatch.normalize(it).removeSuffix(" topic").removeSuffix(" vevo").trim() }.filter { it.isNotEmpty() }
            for (w in ws) {
                for (c in cs) {
                    if (TextMatch.containsWords(c, w) || TextMatch.containsWords(w, c)) return true
                    if (TextMatch.letterPairs(w, c) >= 0.8) return true
                }
                if (videoTitle != null && TextMatch.containsWords(TextMatch.normalize(videoTitle), w)) return true
            }
            return false
        }
    }
}
