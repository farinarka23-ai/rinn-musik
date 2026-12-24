package com.auvalys.music.ui.screens.home

import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.feature.explore.ContentFilter
import com.auvalys.music.feature.explore.ContentPrefs
import com.auvalys.music.feature.explore.QuickPicksMode
import com.auvalys.music.ui.screens.common.artistRefs
import com.auvalys.music.ui.screens.common.bestUrl
import com.auvalys.music.ui.screens.common.isPhoneSong
import com.auvalys.music.ui.screens.common.thumbsOf
import com.auvalys.music.ui.screens.common.toAlbum
import com.auvalys.music.ui.screens.common.toArtist
import com.auvalys.music.ui.screens.common.toPlaylist
import com.auvalys.music.ui.screens.common.toTrack
import com.auvalys.engine.YouTubeMusic
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.ArtistPage
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.LibraryKind
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Shelf
import com.auvalys.engine.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** How Home's own sections are put together (3.3). Everything here runs off the main thread and never throws. */
object HomeCompute {
    private const val DAY = 86_400_000L

    /** Phase 1 sections that come from the phone alone (they work offline). */
    class LocalPicks(val quick: List<Track>, val forgotten: List<Track>, val keep: List<MusicItem>) {
        companion object {
            val EMPTY = LocalPicks(emptyList(), emptyList(), emptyList())
        }
    }

    suspend fun phase1(graph: AppGraph): LocalPicks =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val forgottenAll = attempt { forgottenSongs(graph, now) }.orEmpty()
            LocalPicks(
                quick = attempt { quickPicks(graph, now, forgottenAll) }.orEmpty(),
                forgotten = forgottenAll.shuffled().take(20).map { it.toTrack() },
                keep = attempt { keepGoing(graph, now) }.orEmpty(),
            )
        }

    /** "Picked for you" alone (the "Set quick picks" setting changed). */
    suspend fun quick(graph: AppGraph): List<Track> =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            quickPicks(graph, now, attempt { forgottenSongs(graph, now) }.orEmpty())
        }

    // ---- helpers ---------------------------------------------------------------------------------------------------

    /** Song rows for [ids] in the same order; blocked and unknown songs are left out. */
    private suspend fun songs(graph: AppGraph, ids: Collection<String>): List<SongEntity> {
        if (ids.isEmpty()) return emptyList()
        val byId = ids.chunked(500).flatMap { graph.db.ytHome().songsByIds(it) }.associateBy { it.id }
        return ids.mapNotNull { byId[it]?.takeIf { s -> !s.blocked } }
    }

    /** Songs of the window starting at [from], ranked by listening time, with that time. */
    private suspend fun window(graph: AppGraph, from: Long, limit: Int = 300): List<Pair<SongEntity, Long>> {
        val times = graph.db.ytHome().songTimes(from, limit)
        val rows = songs(graph, times.map { it.songId }).associateBy { it.id }
        return times.mapNotNull { t -> rows[t.songId]?.let { it to t.ms } }
    }

    private class ArtistTime(val ref: ArtistRef, val ms: Long)

    /** YouTube artists of [ranked] songs ranked by their listening time (phone songs left out). */
    private fun artistTimes(ranked: List<Pair<SongEntity, Long>>): List<ArtistTime> {
        val names = HashMap<String, String>()
        val time = LinkedHashMap<String, Long>()
        for ((song, ms) in ranked) {
            if (isPhoneSong(song.id)) continue
            for (ref in song.artistRefs()) {
                val id = ref.id ?: continue
                if (!id.startsWith("UC")) continue
                names.putIfAbsent(id, ref.name)
                time[id] = (time[id] ?: 0L) + ms
            }
        }
        return time.entries.sortedByDescending { it.value }.map { ArtistTime(ArtistRef(names[it.key].orEmpty(), it.key), it.value) }
    }

    /** Albums ranked by listening time since [from] that have a cover, as engine albums. */
    private suspend fun rankedAlbums(graph: AppGraph, from: Long, limit: Int, ranked: List<Pair<SongEntity, Long>>): List<Album> {
        val dao = graph.db.ytHome()
        val times = dao.albumTimes(from, limit)
        if (times.isEmpty()) return emptyList()
        val rows = dao.albumsByIds(times.map { it.albumId }).associateBy { it.id }
        return times.mapNotNull { t ->
            val row = rows[t.albumId]
            val song = ranked.firstOrNull { it.first.albumId == t.albumId }?.first ?: dao.anySongOfAlbum(t.albumId)
            val title = row?.title?.takeIf { it.isNotBlank() } ?: song?.albumTitle?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val cover = row?.thumbnailUrl?.takeIf { it.isNotBlank() } ?: song?.thumbnailUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val base = row?.toAlbum()
            Album(
                browseId = t.albumId,
                title = title,
                artists = base?.artists?.takeIf { it.isNotEmpty() } ?: song?.artistRefs().orEmpty(),
                year = base?.year,
                thumbnails = thumbsOf(cover),
                playlistId = base?.playlistId,
            )
        }
    }

    // ---- phase 1 -------------------------------------------------------------------------------------------------

    /** "Almost forgotten" candidates: at most 100. */
    private suspend fun forgottenSongs(graph: AppGraph, now: Long): List<SongEntity> =
        songs(graph, graph.db.ytHome().forgotten(now - 30 * DAY, 100).map { it.songId })

    private suspend fun quickPicks(graph: AppGraph, now: Long, forgottenAll: List<SongEntity>): List<Track> {
        val dao = graph.db.ytHome()
        val mode = attempt { graph.prefs.now(ContentPrefs.QuickPicks) } ?: QuickPicksMode.QUICK_PICKS
        val latest = dao.recentSongIds(10).firstOrNull { !isPhoneSong(it) }
        if (mode == QuickPicksMode.LAST_SONG) {
            latest ?: return emptyList()
            return songs(graph, dao.relatedIds(latest)).shuffled().take(20).map { it.toTrack() }
        }
        val seeds = LinkedHashSet<String>()
        seeds += dao.recentSongIds(15).filterNot(::isPhoneSong).take(5)
        seeds += dao.songTimes(now - 7 * DAY, 20).map { it.songId }.filterNot(::isPhoneSong).take(5)
        seeds += dao.topSongIds(10)
        val ids = LinkedHashSet<String>()
        if (seeds.isNotEmpty()) ids += dao.relatedCounts(seeds.toList(), 100).map { it.relatedId }
        forgottenAll.shuffled().take(8).forEach { ids += it.id }
        if (latest != null) ids += dao.relatedIds(latest).take(10)
        return songs(graph, ids).shuffled().take(20).map { it.toTrack() }
    }

    private suspend fun keepGoing(graph: AppGraph, now: Long): List<MusicItem> {
        val from = now - 14 * DAY
        val ranked = window(graph, from)
        val songs = ranked.drop(5).take(15).shuffled().take(10).map { it.first.toTrack() }
        val albums = attempt { rankedAlbums(graph, from, 10, ranked) }.orEmpty().drop(2).take(8).shuffled().take(5)
        val top = artistTimes(ranked)
        val rows = if (top.isEmpty()) emptyMap() else graph.db.ytHome().artistsByIds(top.take(60).map { it.ref.id!! }).associateBy { it.id }
        val artists =
            top.mapNotNull { a -> rows[a.ref.id]?.takeIf { !it.thumbnailUrl.isNullOrBlank() }?.let { row -> row.toArtist().copy(title = row.name.ifBlank { a.ref.name }) } }
                .take(6).shuffled().take(5)
        val mixed = ArrayList<MusicItem>(songs.size + albums.size + artists.size)
        mixed.addAll(songs)
        mixed.addAll(albums)
        mixed.addAll(artists)
        mixed.shuffle()
        return mixed
    }

    // ---- phase 2 (network) ---------------------------------------------------------------------------------------

    /** Network calls of phase 2: at most four at a time, artist pages and related pages asked for only once. */
    class Net(private val graph: AppGraph, private val scope: CoroutineScope) {
        private val gate = Semaphore(4)
        private val artists = HashMap<String, Deferred<ArtistPage?>>()
        private val related = HashMap<String, Deferred<List<Shelf>?>>()

        suspend fun <T> call(block: suspend () -> T): T? = gate.withPermit { attempt { block() } }

        fun artist(id: String): Deferred<ArtistPage?> =
            synchronized(artists) {
                artists.getOrPut(id) {
                    scope.async {
                        val page = call { graph.youtube.artist(id) }
                        if (page != null) storePicture(graph, id, page)
                        page
                    }
                }
            }

        fun related(videoId: String): Deferred<List<Shelf>?> =
            synchronized(related) {
                related.getOrPut(videoId) {
                    scope.async {
                        val shelves = call { graph.youtube.related(videoId) }
                        if (shelves != null && attempt { graph.db.ytHome().hasRelated(videoId) } == false) RelatedSongs.store(graph, videoId, shelves)
                        shelves
                    }
                }
            }
    }

    /** Keeps an artist's picture so "Keep going" can show the artist next time. */
    private suspend fun storePicture(graph: AppGraph, id: String, page: ArtistPage) {
        val url = page.artist.thumbnails.bestUrl() ?: return
        attempt {
            val dao = graph.db.ytHome()
            dao.insertArtistIfAbsent(ArtistEntity(id = id, name = page.artist.title, thumbnailUrl = url))
            dao.fillArtistPicture(id, url)
        }
    }

    /** "Fresh today": one related song for each of 5 random liked songs. */
    suspend fun fresh(graph: AppGraph, net: Net): List<FreshPick> =
        coroutineScope {
            val dao = graph.db.ytHome()
            val hideVideo = attempt { ContentFilter.now(graph.prefs).hideVideo } ?: false
            val seeds = dao.randomLiked(5)
            seeds.map { seed ->
                async {
                    if (attempt { dao.hasRelated(seed.id) } != true) net.related(seed.id).await()
                    val rows = songs(graph, dao.relatedIds(seed.id)).filter { !it.explicit && !(hideVideo && it.isVideo) && it.id != seed.id }
                    val pick = rows.randomOrNull() ?: return@async null
                    FreshPick(pick.toTrack(), seed.toTrack(), Random.nextInt(FRESH_REASONS), pick.playCount)
                }
            }.awaitAll().filterNotNull().distinctBy { it.track.videoId }.filter { p -> seeds.none { it.id == p.track.videoId } }.shuffled()
        }

    const val FRESH_REASONS = 5

    private val NOT_COMMUNITY = setOf("youtube music", "youtube", "playlist")

    private fun communityOk(p: Playlist, artistNames: Collection<String>): Boolean {
        if (p.isPodcast || p.playlistId.isEmpty()) return false
        val id = p.playlistId.removePrefix("VL")
        if (id.startsWith("RD") || id.startsWith("OLAK")) return false
        val author = p.author?.name?.trim()?.lowercase() ?: return true
        return author !in NOT_COMMUNITY && artistNames.none { it.trim().lowercase() == author }
    }

    /** "Picks from listeners": community playlists around the user's top artists and songs of the last 4 weeks. */
    suspend fun community(graph: AppGraph, net: Net): List<CommunityPick> =
        coroutineScope {
            val ranked = window(graph, System.currentTimeMillis() - 28 * DAY)
            val artists = artistTimes(ranked).take(10).shuffled().take(3)
            val songs = ranked.filter { !isPhoneSong(it.first.id) }.take(5).shuffled().take(2).map { it.first }
            val candidates = LinkedHashMap<String, Playlist>()
            val fromArtists = artists.map { a -> async { a to net.artist(a.ref.id!!).await() } }
            val fromSongs = songs.map { s -> async { s to net.related(s.id).await() } }
            for ((a, page) in fromArtists.awaitAll()) {
                val name = page?.artist?.title?.ifBlank { null } ?: a.ref.name
                page?.shelves?.flatMap { it.items }?.filterIsInstance<Playlist>()?.forEach { p ->
                    if (communityOk(p, listOf(name, a.ref.name))) candidates.putIfAbsent(p.playlistId.removePrefix("VL"), p)
                }
            }
            for ((s, shelves) in fromSongs.awaitAll()) {
                val names = s.artistRefs().map { it.name }
                shelves?.flatMap { it.items }?.filterIsInstance<Playlist>()?.forEach { p ->
                    if (communityOk(p, names)) candidates.putIfAbsent(p.playlistId.removePrefix("VL"), p)
                }
            }
            candidates.values.shuffled().take(5).map { p ->
                async {
                    val page = net.call { graph.youtube.playlist(p.playlistId) } ?: return@async null
                    val tracks = page.tracks.filter { !it.isEpisode }
                    if (tracks.isEmpty()) return@async null
                    CommunityPick(
                        p.copy(
                            title = p.title.ifBlank { page.playlist.title },
                            author = p.author ?: page.playlist.author,
                            thumbnails = p.thumbnails.ifEmpty { page.playlist.thumbnails },
                            count = page.count ?: p.count,
                        ),
                        tracks.take(10),
                    )
                }
            }.awaitAll().filterNotNull()
        }

    /** The "More like ..." rows: around top artists, top songs and top albums of the recent window. */
    suspend fun moreLike(graph: AppGraph, net: Net): List<MoreLikeRow> =
        coroutineScope {
            val from = System.currentTimeMillis() - 14 * DAY
            val ranked = window(graph, from)
            val artists = artistTimes(ranked).take(15).shuffled().take(4)
            val songs =
                ranked.map { it.first }
                    .filter { !isPhoneSong(it.id) && !it.albumId.isNullOrEmpty() && !it.albumId.startsWith("MPSP") }
                    .take(15).shuffled().take(3)
            val albums = attempt { rankedAlbums(graph, from, 10, ranked) }.orEmpty().shuffled().take(2)

            val artistRows =
                artists.map { a ->
                    async {
                        val id = a.ref.id!!
                        val page = net.artist(id).await() ?: return@async null
                        val items =
                            page.shelves.takeLast(3).flatMap { it.items }
                                .filter { !(it is Artist && it.browseId == id) }
                                .distinctBy(::itemId).shuffled().take(12)
                        val seed = Artist(id, page.artist.title.ifBlank { a.ref.name }, page.artist.thumbnails)
                        MoreLikeRow("more:artist:$id", seed, items)
                    }
                }
            val songRows =
                songs.map { s ->
                    async {
                        val shelves = net.related(s.id).await() ?: return@async null
                        val all = shelves.flatMap { it.items }
                        val items = ArrayList<MusicItem>()
                        items.addAll(all.filterIsInstance<Track>().filter { !it.isEpisode && it.videoId != s.id }.distinctBy { it.videoId }.take(10))
                        items.addAll(all.filterIsInstance<Album>().distinctBy { it.browseId }.take(5))
                        items.addAll(all.filterIsInstance<Artist>().distinctBy { it.browseId }.take(3))
                        items.addAll(all.filterIsInstance<Playlist>().filter { !it.isPodcast }.distinctBy { it.playlistId }.take(3))
                        items.shuffle()
                        MoreLikeRow("more:song:${s.id}", s.toTrack(), items)
                    }
                }
            val albumRows =
                albums.map { al ->
                    async {
                        val page = net.call { graph.youtube.album(al.browseId) } ?: return@async null
                        val firstArtist = (page.album.artists.ifEmpty { al.artists }).firstOrNull { it.id?.startsWith("UC") == true }?.id
                        val tail = firstArtist?.let { net.artist(it).await() }?.shelves?.lastOrNull()?.items.orEmpty()
                        val pool = ArrayList<MusicItem>(page.otherVersions.size + tail.size)
                        pool.addAll(page.otherVersions)
                        pool.addAll(tail)
                        val items =
                            pool.filter { !(it is Album && it.browseId == al.browseId) }
                                .distinctBy(::itemId).shuffled().take(10)
                        val seed =
                            page.album.copy(
                                title = page.album.title.ifBlank { al.title },
                                thumbnails = page.album.thumbnails.ifEmpty { al.thumbnails },
                                artists = page.album.artists.ifEmpty { al.artists },
                            )
                        MoreLikeRow("more:album:${al.browseId}", seed, items)
                    }
                }
            (artistRows + songRows + albumRows).awaitAll().filterNotNull().filter { it.items.isNotEmpty() }.shuffled()
        }

    // ---- account and podcasts --------------------------------------------------------------------------------------

    /** The account's saved and liked playlists for "Mixes for you", without "Episodes for later". */
    suspend fun accountPlaylists(yt: YouTubeMusic): List<Playlist> =
        yt.library(LibraryKind.PLAYLISTS).items.filterIsInstance<Playlist>()
            .filter { !it.isPodcast && it.playlistId.isNotEmpty() && it.playlistId.removePrefix("VL") != YouTubeMusic.SAVED_EPISODES }
            .distinctBy { it.playlistId }

    /** "Your shows", "Episodes for later" and "Podcast channels" of the Podcasts chip. */
    suspend fun podcastExtras(graph: AppGraph, shelves: List<Shelf>): PodcastExtras =
        coroutineScope {
            val yt = graph.youtube
            val dao = graph.db.ytHome()
            val signedIn = yt.signedIn
            val remoteShows = async { if (signedIn) attempt { yt.library(LibraryKind.PODCASTS).items.filterIsInstance<Playlist>() } else null }
            val remoteLater = async { if (signedIn) attempt { yt.playlist(YouTubeMusic.SAVED_EPISODES).tracks } else null }
            val localShows = attempt { dao.savedPodcasts(30).map { it.toPlaylist() } }.orEmpty()
            val localLater = attempt { dao.laterEpisodes(50).map { it.toTrack().copy(isEpisode = true) } }.orEmpty()
            val shows =
                (localShows + remoteShows.await().orEmpty().map { if (it.isPodcast) it else it.copy(isPodcast = true) })
                    .distinctBy { it.playlistId.removePrefix("VL").removePrefix("MPSP") }
            val later = (remoteLater.await()?.takeIf { it.isNotEmpty() } ?: localLater).distinctBy { it.videoId }
            val channels =
                if (shows.isNotEmpty()) {
                    emptyList()
                } else {
                    shelves.asSequence().flatMap { it.items.asSequence() }.filterIsInstance<Track>().filter { it.isEpisode }
                        .mapNotNull { t ->
                            val show = t.album ?: return@mapNotNull null
                            val id = show.id ?: return@mapNotNull null
                            Playlist(
                                playlistId = if (id.startsWith("MPSP")) id else "MPSP${id.removePrefix("VL")}",
                                title = show.title,
                                author = t.artists.firstOrNull(),
                                thumbnails = t.thumbnails,
                                isPodcast = true,
                            )
                        }
                        .distinctBy { it.playlistId }.take(10).toList()
                }
            PodcastExtras(shows, later, channels)
        }

    /** The chip's own sections without the ones the Podcasts extras already show. */
    fun withoutPodcastRepeats(graph: AppGraph, shelves: List<Shelf>): List<Shelf> {
        val app = graph.app
        val own = listOf(R.string.home_your_shows, R.string.home_episodes_later, R.string.home_podcast_channels).map { app.getString(it).trim().lowercase() }
        return shelves.filterNot { s ->
            val more = s.more
            (s.title?.trim()?.lowercase() ?: "") in own ||
                more?.browseId?.startsWith("FEmusic_library_non_music_audio") == true ||
                more?.browseId == "VL" + YouTubeMusic.SAVED_EPISODES ||
                more?.playlistId == YouTubeMusic.SAVED_EPISODES
        }
    }
}
