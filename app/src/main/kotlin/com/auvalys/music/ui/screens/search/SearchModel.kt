package com.auvalys.music.ui.screens.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.SearchQueryEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.feature.account.Connectivity
import com.auvalys.music.feature.explore.ContentFilter
import com.auvalys.music.feature.explore.ContentPrefs
import com.auvalys.music.feature.you.YouPrefs
import com.auvalys.music.ui.screens.start.LinkTarget
import com.auvalys.music.ui.screens.start.YtLinks
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.SearchFilter
import com.auvalys.engine.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer

enum class SearchSource { YOUTUBE, DEVICE }

object SearchPrefs {
    val Source = Pref.enum("search_source", SearchSource.YOUTUBE)
}

/** Result chips (4.4); [filter] null = the All view. */
enum class ResultChip(val filter: SearchFilter?) {
    ALL(null), SONGS(SearchFilter.SONGS), VIDEOS(SearchFilter.VIDEOS), ALBUMS(SearchFilter.ALBUMS), ARTISTS(SearchFilter.ARTISTS),
    COMMUNITY(SearchFilter.COMMUNITY_PLAYLISTS), FEATURED(SearchFilter.FEATURED_PLAYLISTS), PODCASTS(SearchFilter.PODCASTS),
    EPISODES(null), PROFILES(SearchFilter.PROFILES),
}

/** Sections of the All view, in display order. */
enum class ResultKind { SONGS, VIDEOS, ALBUMS, ARTISTS, PLAYLISTS, PODCASTS, EPISODES, PROFILES }

class AllResults(val top: MusicItem?, val topArtist: Artist?, val sections: List<Pair<ResultKind, List<MusicItem>>>)

sealed interface ResultsView {
    data object Loading : ResultsView

    data class Failed(val error: Throwable) : ResultsView

    data class All(val results: AllResults) : ResultsView

    data class Flat(val items: List<MusicItem>, val continuation: String?, val loadingMore: Boolean = false) : ResultsView
}

class Suggest(val history: List<String>, val queries: List<String>, val items: List<MusicItem>, val linkItem: MusicItem? = null, val isLink: Boolean = false)

class DeviceResults(val songs: List<SongEntity>, val albums: List<AlbumEntity>, val artists: List<ArtistEntity>, val playlists: List<PlaylistEntity>) {
    val empty get() = songs.isEmpty() && albums.isEmpty() && artists.isEmpty() && playlists.isEmpty()
}

enum class DeviceChip { ALL, SONGS, ALBUMS, ARTISTS, PLAYLISTS }

/** The Search tab's state: text, suggestions, online results and device search (section 4). */
class SearchModel(private val scope: CoroutineScope, private val graph: AppGraph) {
    private val yt = graph.youtube
    private val prefs = graph.prefs

    var text by mutableStateOf("")
        private set
    var suggest by mutableStateOf(Suggest(emptyList(), emptyList(), emptyList()))
        private set

    /** The query shown as results (null = the input page). */
    var submitted by mutableStateOf<String?>(null)
        private set
    var chip by mutableStateOf(ResultChip.ALL)
        private set
    var results by mutableStateOf<ResultsView>(ResultsView.Loading)
        private set

    var deviceChip by mutableStateOf(DeviceChip.ALL)
    var device by mutableStateOf<DeviceResults?>(null)
        private set

    private var suggestJob: Job? = null
    private var deviceJob: Job? = null
    private var resultsJob: Job? = null
    private var allCache: AllResults? = null

    private val source: SearchSource get() = prefs.now(SearchPrefs.Source)

    fun type(value: String) {
        text = value
        refreshSuggestions()
        if (source == SearchSource.DEVICE) runDevice()
    }

    fun refreshSuggestions() {
        suggestJob?.cancel()
        val q = text
        suggestJob =
            scope.launch {
                val history = graph.db.searches().recent("", 10_000).first().map { it.query }
                if (q.isBlank()) {
                    suggest = Suggest(history, emptyList(), emptyList())
                    return@launch
                }
                val starts = history.filter { it.startsWith(q.trim(), ignoreCase = true) && !it.equals(q.trim(), ignoreCase = true) }.take(3)
                val link = YtLinks.parse(q.trim())
                if (link != null) {
                    suggest = Suggest(starts, emptyList(), emptyList(), isLink = true)
                    val item = runCatching { resolveLinkItem(link) }.getOrNull()
                    suggest = Suggest(starts, emptyList(), emptyList(), item, isLink = true)
                    return@launch
                }
                suggest = Suggest(starts, suggest.queries.takeIf { suggest.history == starts }.orEmpty(), suggest.items.takeIf { suggest.history == starts }.orEmpty())
                if (source == SearchSource.DEVICE || !Connectivity.online.value) {
                    suggest = Suggest(starts, emptyList(), emptyList())
                    return@launch
                }
                // suggestions are asked for after a 300 ms pause in typing (spec 3.4)
                delay(300)
                val answer =
                    try {
                        yt.suggestions(q.trim())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                if (answer == null) return@launch
                val shown = starts.map { it.lowercase() }.toSet()
                val filter = ContentFilter.now(prefs)
                val hideVideos = prefs.now(ContentPrefs.HideSearchVideos)
                val items = answer.items.filter { filter.keep(it) && !(hideVideos && looksLikeVideo(it)) }.distinctBy { keyOf(it) }
                suggest = Suggest(starts, answer.queries.filter { it.lowercase() !in shown }, items)
            }
    }

    private suspend fun resolveLinkItem(link: LinkTarget): MusicItem? =
        when (link) {
            is LinkTarget.Video -> yt.song(link.videoId)
            is LinkTarget.ListPage, is LinkTarget.PlayList -> {
                val id = (link as? LinkTarget.ListPage)?.playlistId ?: (link as LinkTarget.PlayList).playlistId
                val album = if (id.startsWith("OLAK5uy_")) runCatching { yt.albumIdOf(id) }.getOrNull() else null
                if (album != null) yt.album(album).album else yt.playlist(id).playlist
            }
            is LinkTarget.Channel -> yt.artist(link.channelId).artist
            is LinkTarget.Browse -> if (link.browseId.startsWith("MPREb_")) yt.album(link.browseId).album else null
            else -> null
        }

    /** Saves [q] in the search history unless that is paused. */
    fun remember(q: String) {
        val t = q.trim()
        if (t.isEmpty() || prefs.now(YouPrefs.PauseSearchHistory)) return
        scope.launch(Dispatchers.IO) { runCatching { graph.db.searches().remember(SearchQueryEntity(t, System.currentTimeMillis())) } }
    }

    fun forget(q: String) {
        scope.launch(Dispatchers.IO) { runCatching { graph.db.searches().forget(q) } }
        suggest = Suggest(suggest.history - q, suggest.queries, suggest.items, suggest.linkItem, suggest.isLink)
    }

    /** Shows online results for [q] (a new search replaces the page; the chip resets to All). */
    fun search(q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        text = t
        submitted = t
        chip = ResultChip.ALL
        allCache = null
        load()
    }

    fun choose(c: ResultChip) {
        if (c == chip) return
        chip = c
        load()
    }

    fun closeResults() {
        submitted = null
        resultsJob?.cancel()
    }

    fun retry() = load()

    private fun load() {
        val q = submitted ?: return
        val c = chip
        resultsJob?.cancel()
        val filter = ContentFilter.now(prefs)
        val hideVideos = prefs.now(ContentPrefs.HideSearchVideos)
        val withLogin = !prefs.now(YouPrefs.PauseSearchHistory)
        val key = "$q|$c|$filter|$hideVideos"
        Cache.get(key)?.let {
            results = it
            if (it is ResultsView.All) allCache = it.results
            return
        }
        results = ResultsView.Loading
        resultsJob =
            scope.launch {
                results =
                    try {
                        if (c == ResultChip.ALL || c == ResultChip.EPISODES) {
                            val all = allCache ?: buildAll(q, filter, hideVideos, withLogin).also { allCache = it }
                            if (c == ResultChip.ALL) {
                                ResultsView.All(all)
                            } else {
                                ResultsView.Flat(all.sections.firstOrNull { it.first == ResultKind.EPISODES }?.second.orEmpty(), null)
                            }
                        } else {
                            val page = yt.search(q, c.filter!!, withLogin)
                            val shelf = page.shelves.firstOrNull()
                            ResultsView.Flat(cleanFlat(shelf?.items.orEmpty(), c, filter, hideVideos), shelf?.continuation)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        ResultsView.Failed(e)
                    }
                (results as? ResultsView.All)?.let { Cache.put(key, it) }
                (results as? ResultsView.Flat)?.takeIf { it.continuation == null || c != ResultChip.EPISODES }?.let { Cache.put(key, it) }
            }
    }

    /** Next page of a single-chip view (infinite scroll). */
    fun more() {
        val view = results as? ResultsView.Flat ?: return
        val token = view.continuation ?: return
        if (view.loadingMore) return
        val c = chip
        results = view.copy(loadingMore = true)
        val filter = ContentFilter.now(prefs)
        val hideVideos = prefs.now(ContentPrefs.HideSearchVideos)
        scope.launch {
            val next = runCatching { yt.searchMore(token, !prefs.now(YouPrefs.PauseSearchHistory)) }.getOrNull()
            if (chip != c) return@launch
            results =
                if (next == null) {
                    view.copy(loadingMore = false, continuation = null)
                } else {
                    val known = view.items.map(::keyOf).toHashSet()
                    view.copy(items = view.items + cleanFlat(next.items, c, filter, hideVideos).filter { keyOf(it) !in known }, continuation = next.continuation, loadingMore = false)
                }
        }
    }

    private fun cleanFlat(items: List<MusicItem>, c: ResultChip, filter: ContentFilter, hideVideos: Boolean): List<MusicItem> =
        items.filter { filter.keep(it) && (c == ResultChip.VIDEOS || !(hideVideos && c == ResultChip.SONGS && looksLikeVideo(it))) }.distinctBy(::keyOf)

    private suspend fun buildAll(q: String, filter: ContentFilter, hideVideos: Boolean, withLogin: Boolean): AllResults {
        val page = yt.search(q, SearchFilter.ALL, withLogin)
        val everything = page.shelves.flatMap { it.items }.filter(filter::keep).distinctBy(::keyOf)
        val grouped = LinkedHashMap<ResultKind, MutableList<MusicItem>>()
        for (item in everything) grouped.getOrPut(kindOf(item)) { ArrayList() } += item
        if (hideVideos) {
            grouped.remove(ResultKind.VIDEOS)
            grouped[ResultKind.SONGS]?.removeAll(::looksLikeVideo)
        }
        val songs = grouped[ResultKind.SONGS].orEmpty().filterIsInstance<Track>()
        var top = page.top?.takeIf(filter::keep)
        if (top is Track && !top.isEpisode) {
            if (hideVideos && looksLikeVideo(top)) top = matchingSong(top, songs) ?: songs.firstOrNull()
            if (top is Track && !queryAllowsMedley(q) && isMedley(top, songs)) top = songs.firstOrNull { it.videoId != (top as Track).videoId && !isMedley(it, songs) } ?: top
        }
        (top as? Track)?.let { t -> grouped[ResultKind.SONGS]?.removeAll { (it as? Track)?.videoId == t.videoId } }
        var topArtist: Artist? = null
        val firstArtist = (top as? Track)?.artists?.firstOrNull { it.id != null }
        if (firstArtist != null) {
            val list = grouped[ResultKind.ARTISTS]
            topArtist = list?.filterIsInstance<Artist>()?.firstOrNull { it.browseId == firstArtist.id }
            if (topArtist != null) {
                list?.remove(topArtist)
            } else {
                topArtist =
                    withTimeoutOrNull(4000) {
                        runCatching { yt.search(firstArtist.name, SearchFilter.ARTISTS, withLogin = false) }.getOrNull()
                            ?.shelves?.flatMap { it.items }?.filterIsInstance<Artist>()
                            ?.firstOrNull { it.browseId == firstArtist.id || norm(it.title) == norm(firstArtist.name) }
                    }
            }
        }
        if (top is Artist) grouped[ResultKind.ARTISTS]?.removeAll { (it as? Artist)?.browseId == (top as Artist).browseId }
        val sections = ResultKind.entries.mapNotNull { k -> grouped[k]?.takeIf { it.isNotEmpty() }?.let { k to it.toList() } }
        return AllResults(top, topArtist, sections)
    }

    // ---- device search --------------------------------------------------------------------------------------------

    fun runDevice() {
        deviceJob?.cancel()
        val q = text.trim()
        if (q.isEmpty()) {
            device = null
            return
        }
        deviceJob =
            scope.launch {
                delay(200)
                val like = q.replace("!", "!!").replace("%", "!%").replace("_", "!_")
                val dao = graph.db.ytPages()
                val hideVideo = prefs.now(ContentPrefs.HideVideoSongs)
                device =
                    withContext(Dispatchers.IO) {
                        runCatching {
                            DeviceResults(
                                dao.deviceSongs(like, 500).filter { !(hideVideo && it.isVideo) },
                                dao.deviceAlbums(like, 200),
                                dao.deviceArtists(like, 200),
                                dao.devicePlaylists(like, 200),
                            )
                        }.getOrDefault(DeviceResults(emptyList(), emptyList(), emptyList(), emptyList()))
                    }
            }
    }

    companion object {
        /** In-memory results for 5 minutes: the last 8 "All" pages and the last 12 single-chip pages. */
        private object Cache {
            private class Hit(val view: ResultsView, val at: Long)

            private val all = LinkedHashMap<String, Hit>()
            private val flat = LinkedHashMap<String, Hit>()

            @Synchronized
            fun get(key: String): ResultsView? {
                val now = System.currentTimeMillis()
                val map = if (key.contains("|ALL|")) all else flat
                val hit = map[key] ?: return null
                if (now - hit.at > 5 * 60_000) {
                    map.remove(key)
                    return null
                }
                return hit.view
            }

            @Synchronized
            fun put(key: String, view: ResultsView) {
                val map = if (view is ResultsView.All) all else flat
                map.remove(key)
                map[key] = Hit(view, System.currentTimeMillis())
                val cap = if (view is ResultsView.All) 8 else 12
                while (map.size > cap) map.remove(map.keys.first())
            }
        }

        fun keyOf(item: MusicItem): String =
            when (item) {
                is Track -> "t:" + item.videoId
                is Album -> "a:" + item.browseId
                is Artist -> "r:" + item.browseId
                is Playlist -> "p:" + item.playlistId
            }

        fun kindOf(item: MusicItem): ResultKind =
            when (item) {
                is Track -> when {
                    item.isEpisode -> ResultKind.EPISODES
                    item.isVideo -> ResultKind.VIDEOS
                    else -> ResultKind.SONGS
                }
                is Album -> ResultKind.ALBUMS
                is Artist -> if (item.isChannel) ResultKind.PROFILES else ResultKind.ARTISTS
                is Playlist -> if (item.isPodcast) ResultKind.PODCASTS else ResultKind.PLAYLISTS
            }

        /** A video upload or music video: marked as video, or with a non-square picture. */
        fun looksLikeVideo(item: MusicItem): Boolean {
            if (item !is Track || item.isEpisode) return false
            if (item.isVideo) return true
            val t = item.thumbnails.maxByOrNull { it.width } ?: return false
            return t.width > 0 && t.height > 0 && t.width != t.height
        }

        fun norm(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

        private val BRACKETS = Regex("""[(\[][^)\]]*[)\]]""")
        private val VIDEO_WORDS = Regex("""\b(official|video|music|mv|lyrics?|audio|hd|4k|visualizer)\b""")

        private fun versionWords(title: String): String =
            BRACKETS.findAll(title).map { norm(it.value).replace(VIDEO_WORDS, "").trim() }.filter { it.isNotEmpty() }.joinToString(" ")

        private fun baseTitle(title: String): String = norm(title.replace(BRACKETS, " ").substringBefore(" - "))

        /** The catalogue song that matches a music video: same title, version and artist (length ignored). */
        fun matchingSong(video: Track, songs: List<Track>): Track? {
            val title = baseTitle(video.title)
            val version = versionWords(video.title)
            val artist = video.artists.firstOrNull()?.let { norm(it.name) }
            fun sameArtist(s: Track) = artist == null || s.artists.any { norm(it.name) == artist }
            return songs.firstOrNull { baseTitle(it.title) == title && versionWords(it.title) == version && sameArtist(it) }
                ?: songs.firstOrNull { baseTitle(it.title) == title && sameArtist(it) }
        }

        private val MEDLEY_QUERY = listOf("medley", "mashup", "mix", "nonstop", "non stop", "kompilasi", "compilation", "full", "album", "/")

        fun queryAllowsMedley(q: String): Boolean = MEDLEY_QUERY.any { q.lowercase().contains(it) }

        /** 4.4 medley guard: 3+ titles split by " / ", medley words, or far longer than the matching songs. */
        fun isMedley(t: Track, songs: List<Track>): Boolean {
            val title = t.title.lowercase()
            if (title.split(" / ").size >= 3) return true
            if (listOf("medley", "mashup", "non-stop", "nonstop").any { title.contains(it) }) return true
            val len = t.durationSec ?: return false
            val lengths = songs.mapNotNull { it.durationSec }.sorted()
            if (lengths.size < 3) return false
            val median = lengths[lengths.size / 2]
            return len >= 360 && len > median * 2.5
        }
    }
}
