package com.auvalys.music.feature.spotify

import com.auvalys.engine.model.Track
import com.auvalys.engine.spotify.SpotifyTrack

/**
 * Matches of Spotify songs to YouTube Music for this session: up to 4,000 songs (least recently used dropped);
 * "not found" is remembered for 10 minutes only; everything is dropped when the account changes.
 */
object SpotifyMatchCache {
    private const val MAX = 4000
    private const val MISS_MS = 10 * 60_000L

    private val hits = object : LinkedHashMap<String, Track>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Track>?): Boolean = size > MAX
    }
    private val misses = HashMap<String, Long>()

    fun keyOf(t: SpotifyTrack): String = t.uri ?: "${t.title}|${t.artistLine}|${t.durationMs ?: 0}"

    /** A remembered match, [MISS] for a recent miss, or null when unknown. */
    @Synchronized
    fun get(key: String): Any? {
        hits[key]?.let { return it }
        val at = misses[key] ?: return null
        if (System.currentTimeMillis() - at < MISS_MS) return MISS
        misses.remove(key)
        return null
    }

    @Synchronized
    fun put(key: String, track: Track?) {
        if (track != null) {
            hits[key] = track
            misses.remove(key)
        } else {
            misses[key] = System.currentTimeMillis()
        }
    }

    @Synchronized
    fun forgetMisses(keys: Collection<String>) {
        keys.forEach(misses::remove)
    }

    @Synchronized
    fun clear() {
        hits.clear()
        misses.clear()
    }

    val MISS = Any()
}
