package com.auvalys.engine.video

import com.auvalys.engine.model.Track
import com.auvalys.engine.spotify.TextMatch
import kotlin.math.abs

/**
 * Finds the music video of an audio track among YouTube Music's video search results (FEATURES 14.9, "Counterpart
 * matching"): same cleaned title, same version words, at least one matching artist and a plausible length, ranked
 * by length difference, search position and whether it is the artist's own official video.
 */
object VideoMatch {
    /** A candidate that passed, with its score and how far the video runs ahead of the audio (ms). */
    data class Pick(val track: Track, val score: Int, val offsetMs: Long, val titleOnly: Boolean)

    /** Words that make a different recording (spec list); the take markers of [TextMatch.parts] count as well. */
    private val VERSION_WORDS =
        setOf(
            "live", "remix", "instrumental", "acoustic", "slowed", "reverb", "sped", "nightcore", "8d", "karaoke", "cover",
            "lofi", "unplugged", "demo", "mashup", "reprise", "bassboosted", "koplo", "dj", "extended",
        )

    private val LYRIC_WORDS = setOf("lyric", "lyrics", "lirik", "lyrical", "letra", "paroles")

    /** A video may be this much longer than the audio (s)... */
    const val MAX_VIDEO_LONGER = 45

    /** ...and this much shorter. */
    const val MAX_VIDEO_SHORTER = 15

    /** The search text for a song's music video: first artist and the title without decorations. */
    fun query(song: Track): String {
        val artist = song.artists.firstOrNull()?.name?.removeSuffix(" - Topic")?.let(TextMatch::primaryArtist).orEmpty()
        return "$artist ${TextMatch.cleanTitle(song.title)}".trim()
    }

    /** The best candidate, or null when none passes. */
    fun best(song: Track, results: List<Track>): Pick? = rank(song, results).firstOrNull()

    /** Every candidate that passes, best first. [results] are in search order. */
    fun rank(song: Track, results: List<Track>): List<Pick> {
        val songArtists = song.artists.map { it.name.removeSuffix(" - Topic") }.filter { it.isNotBlank() }
        if (songArtists.isEmpty()) return emptyList()
        val songParts = TextMatch.parts(song.title, songArtists)
        if (songParts.core.isEmpty()) return emptyList()
        val songVersion = versionWords(song.title, songArtists)
        val songIds = song.artists.mapNotNull { it.id }.toSet()
        val out = ArrayList<Pick>()
        results.forEachIndexed { position, v ->
            if (v.videoId == song.videoId || !v.isVideo || v.isEpisode) return@forEachIndexed
            val videoArtists = v.artists.map { it.name }.filter { it.isNotBlank() }
            val parts = TextMatch.parts(v.title, songArtists + videoArtists)
            if (parts.core != songParts.core) return@forEachIndexed
            if (versionWords(v.title, songArtists + videoArtists) != songVersion) return@forEachIndexed
            val sameId = v.artists.any { it.id != null && it.id in songIds }
            val artistOk = sameId || TextMatch.sameArtist(songArtists, videoArtists) || similarArtist(songArtists, videoArtists)
            val named = namesArtist(v.title, songArtists)
            if (!artistOk && !named) return@forEachIndexed
            val diff =
                if (song.durationSec != null && v.durationSec != null) v.durationSec - song.durationSec
                else if (artistOk) 0 else return@forEachIndexed
            if (diff > MAX_VIDEO_LONGER || diff < -MAX_VIDEO_SHORTER) return@forEachIndexed
            val words = TextMatch.words(TextMatch.fold(v.title)).toSet()
            // a lyric video only when its title names the artist and it is (almost) the same length
            if (words.any { it in LYRIC_WORDS } && (!named || abs(diff) > 4)) return@forEachIndexed
            val official = artistOk && (sameId || "official" in words || videoArtists.any { TextMatch.fold(it).replace(" ", "").endsWith("vevo") })
            var score = 1000 - 20 * abs(diff) - 5 * position
            if (official) score += 80
            if (!artistOk) score -= 300
            val offset = if (diff in 16..MAX_VIDEO_LONGER) diff * 1000L else 0L
            out += Pick(v, score, offset, titleOnly = !artistOk)
        }
        return out.sortedByDescending { it.score }
    }

    /** Version words of a title (artist names in it, such as "DJ Snake", do not count). */
    fun versionWords(title: String, artists: List<String>): Set<String> {
        val artistWords = artists.flatMap { TextMatch.words(TextMatch.fold(it)) }.toSet()
        val ws = TextMatch.words(TextMatch.fold(title)).filter { it !in artistWords }
        val out = HashSet<String>()
        for (i in ws.indices) {
            val w = ws[i]
            val next = ws.getOrNull(i + 1)
            when {
                w == "sped" || (w == "speed" && next == "up") -> out += "sped"
                w == "rmx" || w == "remixed" -> out += "remix"
                w == "bass" && (next == "boosted" || next == "boost") -> out += "bassboosted"
                w == "lo" && next == "fi" -> out += "lofi"
                w in VERSION_WORDS -> out += w
            }
        }
        // the take markers the strict canvas matcher knows (orchestral, part 2, "Soul Version"; a "Radio Edit" or
        // "Original Mix" is packaging there and adds nothing)
        out += TextMatch.parts(title, artists).markers
        return out
    }

    private fun similarArtist(a: List<String>, b: List<String>): Boolean =
        a.any { x ->
            val kx = TextMatch.artistKey(x)
            kx.length >= 3 && b.any { y -> TextMatch.letterPairs(kx, TextMatch.artistKey(y)) >= 0.8 }
        }

    private fun namesArtist(title: String, artists: List<String>): Boolean {
        val t = TextMatch.normalize(title)
        return artists.any { a -> TextMatch.normalize(TextMatch.primaryArtist(a)).let { it.length >= 2 && TextMatch.containsWords(t, it) } }
    }
}
