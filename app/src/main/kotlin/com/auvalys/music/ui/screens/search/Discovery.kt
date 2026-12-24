package com.auvalys.music.ui.screens.search

import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.feature.explore.ContentPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Search discovery (4.3): local data only, works offline. */
class DiscoveryData(val recent: List<SongEntity>, val mostPlayed: List<SongEntity>, val artists: List<ArtistEntity>)

object Discovery {
    /** The 14 genre and mood tiles and the search each runs (Indonesian market). */
    val TILES =
        listOf(
            "Pop" to "lagu pop terbaru", "Dangdut" to "dangdut terbaru", "Hip Hop" to "hip hop indonesia", "Rock" to "rock indonesia",
            "Indie" to "indie indonesia", "Santai" to "lagu santai", "Semangat" to "lagu semangat", "Galau" to "lagu galau",
            "Akustik" to "akustik cover", "K-Pop" to "kpop", "Jazz" to "jazz santai", "Koplo" to "koplo terbaru",
            "Fokus" to "musik fokus belajar", "Tidur" to "musik tidur",
        )

    /** Colours of the tiles (ARGB), one per tile. */
    val COLORS =
        longArrayOf(
            0xFFE0607E, 0xFFDB8B2E, 0xFF7E57C2, 0xFFB5462F, 0xFF4F9A7E, 0xFF3F88C5, 0xFFE2743A,
            0xFF5C6BC0, 0xFF8D6E63, 0xFFD45A9C, 0xFF2E8B9A, 0xFFC0703A, 0xFF557A46, 0xFF3D4A7A,
        )

    suspend fun load(graph: AppGraph): DiscoveryData =
        withContext(Dispatchers.IO) {
            runCatching {
                val home = graph.db.ytHome()
                val hideVideo = graph.prefs.now(ContentPrefs.HideVideoSongs)
                val now = System.currentTimeMillis()
                val recentIds = home.recentSongIds(60).distinct().take(14)
                val recentRows = home.songsByIds(recentIds).associateBy { it.id }
                val recent = recentIds.mapNotNull { recentRows[it] }.filter { !(hideVideo && it.isVideo) }
                val top = home.songTimes(now - 45L * 86_400_000, 12)
                val topRows = home.songsByIds(top.map { it.songId }).associateBy { it.id }
                val most = top.mapNotNull { topRows[it.songId] }.filter { !(hideVideo && it.isVideo) }.take(6)
                // favourite artists: listening time of their songs over 90 days
                val times = home.songTimes(now - 90L * 86_400_000, 300)
                val songs = home.songsByIds(times.map { it.songId }).associateBy { it.id }
                val perArtist = HashMap<String, Long>()
                val names = HashMap<String, String>()
                for (t in times) {
                    val s = songs[t.songId] ?: continue
                    val ids = s.artistIds.split(",")
                    val ns = s.artistNames.split(", ")
                    ids.forEachIndexed { i, id ->
                        if (id.startsWith("UC")) {
                            perArtist[id] = (perArtist[id] ?: 0L) + t.ms
                            ns.getOrNull(i)?.let { names.putIfAbsent(id, it) }
                        }
                    }
                }
                val topArtists = perArtist.entries.sortedByDescending { it.value }.take(10).map { it.key }
                val stored = home.artistsByIds(topArtists).associateBy { it.id }
                val artists = topArtists.map { id -> stored[id] ?: ArtistEntity(id = id, name = names[id].orEmpty()) }
                DiscoveryData(recent, most, artists)
            }.getOrDefault(DiscoveryData(emptyList(), emptyList(), emptyList()))
        }
}
