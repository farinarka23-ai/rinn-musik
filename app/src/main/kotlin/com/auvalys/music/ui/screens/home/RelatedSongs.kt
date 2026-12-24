package com.auvalys.music.ui.screens.home

import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.RelatedSongEntity
import com.auvalys.music.feature.account.Connectivity
import com.auvalys.music.ui.screens.common.YtStore
import com.auvalys.music.ui.screens.common.isPhoneSong
import com.auvalys.engine.model.Shelf
import com.auvalys.engine.model.Track
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import java.util.Collections

/**
 * Related songs of played songs (3.3 "Related lists are fetched and stored the first time a song is played"). Watches
 * new plays and, one song at a time, stores YouTube's related songs of each played song that has none yet.
 */
object RelatedSongs {
    /** Songs already asked for in this process (also the ones YouTube had nothing for). */
    private val tried: MutableSet<String> = Collections.synchronizedSet(HashSet())

    fun start(graph: AppGraph) {
        graph.scope.launch {
            // leave the first seconds of the app to the screen and the player
            delay(5_000)
            combine(graph.db.ytHome().newestPlayId(), Connectivity.online) { id, online -> if (online) (id ?: 0L) else null }
                .filterNotNull()
                .distinctUntilChanged()
                .conflate()
                .collect { attempt { fillRecent(graph) } }
        }
    }

    private suspend fun fillRecent(graph: AppGraph) {
        val dao = graph.db.ytHome()
        for (id in dao.recentSongIds(20)) {
            if (isPhoneSong(id) || id in tried) continue
            if (dao.hasRelated(id)) {
                tried += id
                continue
            }
            if (!Connectivity.online.value) return
            fetch(graph, id)
            delay(400)
        }
    }

    /** Fetches and stores the related songs of one song; returns them in YouTube's order (empty on failure). */
    suspend fun fetch(graph: AppGraph, songId: String): List<Track> {
        tried += songId
        val shelves = attempt { graph.youtube.related(songId) } ?: return emptyList()
        return store(graph, songId, shelves)
    }

    /** Stores the songs of a related page of [songId] (the page may come from elsewhere, e.g. "More like" rows). */
    suspend fun store(graph: AppGraph, songId: String, shelves: List<Shelf>): List<Track> {
        if (isPhoneSong(songId)) return emptyList()
        val songs =
            shelves.asSequence().flatMap { it.items.asSequence() }.filterIsInstance<Track>()
                .filter { !it.isEpisode && it.videoId != songId && !isPhoneSong(it.videoId) }
                .distinctBy { it.videoId }
                .toList()
        if (songs.isEmpty()) return songs
        attempt {
            YtStore.saveTracks(graph, songs)
            graph.db.ytHome().insertRelated(songs.mapIndexed { i, t -> RelatedSongEntity(songId = songId, relatedId = t.videoId, position = i) })
        }
        // shuffle learns which artists belong together from the same list (no extra request)
        runCatching { com.auvalys.music.playback.MixBook.learnRelated(graph, songId, songs) }
        tried += songId
        return songs
    }
}
