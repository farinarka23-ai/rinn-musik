package com.auvalys.music.feature.library

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.ScreenScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/* What the Library tab shows, computed from the database off the main thread. */

sealed interface LibEntry {
    val key: String
}

data class PlaylistEntry(val p: PlaylistEntity, val count: Int) : LibEntry {
    override val key get() = "p:" + p.id
}

data class AlbumEntry(
    val id: String,
    val title: String,
    val artists: String,
    val cover: String?,
    val year: Int?,
    val count: Int,
    val totalSec: Long,
    val playMs: Long,
    val explicit: Boolean,
    val saved: Boolean,
    val added: Long,
    val updated: Long,
    val dl: DlState,
) : LibEntry {
    override val key get() = "a:$id"
}

data class ArtistEntry(
    val id: String,
    val name: String,
    val picture: String?,
    val songs: Int,
    val playMs: Long,
    val subscribed: Boolean,
    val added: Long,
    val updated: Long,
) : LibEntry {
    override val key get() = "r:$id"
}

data class SongEntry(val song: SongEntity) : LibEntry {
    override val key get() = "s:" + song.id
}

data class PodcastEntry(val podcast: PodcastEntity) : LibEntry {
    override val key get() = "c:" + podcast.id
}

/** A heading inside a list (search groups). */
data class HeadingEntry(val textRes: Int) : LibEntry {
    override val key get() = "h:$textRes"
}

/** The Collections block. */
data object CollectionsEntry : LibEntry {
    override val key get() = "collections"
}

/** Re-tapping the Library tab asks for the top of the list (the tab bar can call [toTop]). */
object LibraryScroll {
    val requests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun toTop() {
        requests.tryEmit(Unit)
    }
}

/** Places other features can add to the Library (the Spotify collection row of engineer connect). */
object LibraryExtensions {
    /** Drawn as the first Collections row when set (e.g. Spotify while an account is connected). */
    @Volatile var collectionsTop: (@Composable (ScreenScope) -> Unit)? = null
}

/** Which tab is open, remembered for the life of the process (the setting decides the first one). */
internal object LibraryMemory {
    var tab: LibTab? = null
}

internal fun playlistsForLibrary(all: List<PlaylistEntity>, hideShorts: Boolean): List<PlaylistEntity> =
    all.asSequence()
        .filter { !AutoPlaylists.isAuto(it.id) }
        .filter { !(hideShorts && ((it.remoteId ?: it.id).startsWith("SS"))) }
        .distinctBy { it.remoteId ?: it.id }
        .toList()

internal fun sortPlaylists(list: List<PlaylistEntry>, sort: PlaylistSort, desc: Boolean): List<PlaylistEntry> {
    val cmp: Comparator<PlaylistEntry> =
        when (sort) {
            PlaylistSort.ADDED -> compareBy { it.p.createdAt }
            PlaylistSort.NAME -> Comparator { a, b -> Text.byName.compare(a.p.title, b.p.title) }
            PlaylistSort.COUNT -> compareBy { it.count }
            PlaylistSort.UPDATED -> compareBy { it.p.updatedAt }
        }
    return list.sortedWith(if (desc) cmp.reversed() else cmp)
}

/** YouTube channel artists and phone artists are the only ones the library lists. */
internal fun listableArtist(id: String) = id.startsWith("UC") || id.startsWith(LocalIds.PREFIX)

/** Library songs per artist: count, play time and the latest library date. */
internal class ArtistStats(var songs: Int = 0, var playMs: Long = 0, var lastAdded: Long = 0, var name: String? = null)

internal fun artistStats(library: List<SongEntity>): Map<String, ArtistStats> {
    val out = HashMap<String, ArtistStats>()
    for (s in library) {
        val refs = s.artistRefs()
        for (r in refs) {
            val id = r.id ?: continue
            val st = out.getOrPut(id) { ArtistStats(name = r.name) }
            st.songs++
            st.playMs += s.totalPlayMs
            st.lastAdded = maxOf(st.lastAdded, s.addedAt ?: 0L)
        }
    }
    return out
}

/** Holder of one Library tab: search text, selected state and the list position survive tab switches. */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal class LibraryState(scope: CoroutineScope, private val graph: AppGraph) {
    private val db = graph.db
    private val prefs = graph.prefs

    var searching by mutableStateOf(false)
    val query = MutableStateFlow("")
    val grids = HashMap<LibTab, LazyGridState>()
    val songList = LazyListState()
    val podcastList = LazyListState()

    fun grid(tab: LibTab): LazyGridState = grids.getOrPut(tab) { LazyGridState() }

    private val playlists = combine(db.playlists().all(), db.playlists().stats(), prefs.flow(LibraryPrefs.HideShorts)) { all, stats, shorts ->
        val counts = stats.associate { it.playlistId to it.count }
        playlistsForLibrary(all, shorts).map { PlaylistEntry(it, counts[it.id] ?: it.remoteSongCount ?: 0) }
    }

    /** The search text: live for the All tab, 300 ms after typing elsewhere. */
    private val liveQuery = query.map { it.trim() }
    private val slowQuery = query.debounce { if (it.isBlank()) 0L else 300L }.map { it.trim() }

    // ---------------------------------------------------------------- All

    class AllData(val playlists: List<PlaylistEntry>, val rest: List<LibEntry>, val songs: List<SongEntity>, val query: String)

    val all: StateFlow<AllData?> =
        combine(
            playlists,
            combine(db.albums().saved(), db.artists().followed()) { a, r -> a to r },
            combine(prefs.flow(LibraryPrefs.AllSortBy), prefs.flow(LibraryPrefs.AllDesc)) { s, d -> s to d },
            liveQuery.flatMapLatest { q ->
                if (q.isEmpty()) flowOf(q to emptyList()) else combine(db.songs().library(), db.songs().inPlaylists()) { a, b -> q to (a + b).distinctBy { it.id } }
            },
            combine(prefs.flow(LibraryPrefs.HideExplicit), prefs.flow(LibraryPrefs.HideVideoSongs)) { e, v -> e to v },
        ) { pls, (albums, artists), (sort, desc), (q, songPool), (hideExplicit, hideVideo) ->
            val albumEntries = albums.map { albumEntryOf(it) }
            val artistEntries = artists.filter { listableArtist(it.id) }.map { artistEntryOf(it) }
            if (q.isEmpty()) {
                val sortedPl = sortPlaylists(pls, allToPlaylistSort(sort), desc)
                val cmp: Comparator<LibEntry> =
                    when (sort) {
                        AllSort.ADDED -> compareBy { addedOf(it) }
                        AllSort.NAME -> Comparator { a, b -> Text.byName.compare(nameOf(a), nameOf(b)) }
                        AllSort.UPDATED -> compareBy { updatedOf(it) }
                    }
                val rest = (albumEntries + artistEntries).sortedWith(if (desc) cmp.reversed() else cmp)
                AllData(sortedPl, rest, emptyList(), q)
            } else {
                val f = Text.fold(q)
                val byName = Comparator<String> { a, b -> Text.byName.compare(a, b) }
                val pl = pls.filter { Text.matches(it.p.title, f) }.sortedWith(compareBy(byName) { it.p.title })
                val songs =
                    songPool.filter { s ->
                        !(hideVideo && s.isVideo) && !(hideExplicit && s.explicit) &&
                            (Text.matches(s.title, f) || Text.matches(s.artistNames, f) || Text.matches(s.albumTitle, f))
                    }.sortedWith(compareBy(byName) { it.title })
                val ar = artistEntries.filter { Text.matches(it.name, f) }.sortedWith(compareBy(byName) { it.name })
                val al = albumEntries.filter { Text.matches(it.title, f) || Text.matches(it.artists, f) }.sortedWith(compareBy(byName) { it.title })
                AllData(pl, ar + al, songs, q)
            }
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    private fun allToPlaylistSort(s: AllSort) = when (s) {
        AllSort.ADDED -> PlaylistSort.ADDED
        AllSort.NAME -> PlaylistSort.NAME
        AllSort.UPDATED -> PlaylistSort.UPDATED
    }

    private fun addedOf(e: LibEntry): Long = when (e) {
        is AlbumEntry -> e.added
        is ArtistEntry -> e.added
        else -> 0L
    }

    private fun updatedOf(e: LibEntry): Long = when (e) {
        is AlbumEntry -> e.updated
        is ArtistEntry -> e.updated
        else -> 0L
    }

    private fun nameOf(e: LibEntry): String = when (e) {
        is AlbumEntry -> e.title
        is ArtistEntry -> e.name
        else -> ""
    }

    private fun albumEntryOf(a: AlbumEntity) =
        AlbumEntry(a.id, a.title, a.artistNames, a.thumbnailUrl, a.year, a.songCount ?: 0, 0, 0, false, a.savedAt != null, a.savedAt ?: 0L, a.updatedAt, DlState.NONE)

    private fun artistEntryOf(a: ArtistEntity) =
        ArtistEntry(a.id, a.name, a.thumbnailUrl, 0, 0, a.followedAt != null, a.followedAt ?: 0L, a.updatedAt)

    // ---------------------------------------------------------------- Playlists

    class PlaylistsData(val playlists: List<PlaylistEntry>, val query: String)

    val playlistsTab: StateFlow<PlaylistsData?> =
        combine(playlists, prefs.flow(LibraryPrefs.PlaylistSortBy), prefs.flow(LibraryPrefs.PlaylistDesc), slowQuery) { pls, sort, desc, q ->
            val f = Text.fold(q)
            val list = if (q.isEmpty()) pls else pls.filter { Text.matches(it.p.title, f) }
            PlaylistsData(sortPlaylists(list, sort, desc), q)
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    // ---------------------------------------------------------------- Songs

    class SongsData(val songs: List<SongEntity>, val query: String, val filter: SongFilter)

    val songs: StateFlow<SongsData?> =
        prefs.flow(LibraryPrefs.SongFilterBy).flatMapLatest { filter ->
            val source: Flow<List<Pair<SongEntity, Long?>>> =
                when (filter) {
                    SongFilter.LIKED -> db.songs().liked().map { l -> l.map { it to it.likedAt } }
                    SongFilter.LIBRARY -> db.songs().library().map { l -> l.map { it to it.addedAt } }
                    SongFilter.UPLOADED -> db.songs().uploaded().map { l -> l.map { it to it.addedAt } }
                    SongFilter.DOWNLOADED ->
                        combine(db.songs().downloaded(), db.downloads().all()) { l, d ->
                            val done = d.associate { it.songId to (it.doneAt ?: it.createdAt) }
                            l.filter { !it.episode }.map { it to done[it.id] }
                        }
                }
            combine(
                source,
                combine(prefs.flow(LibraryPrefs.SongSortBy), prefs.flow(LibraryPrefs.SongDesc)) { s, d -> s to d },
                combine(prefs.flow(LibraryPrefs.HideExplicit), prefs.flow(LibraryPrefs.HideVideoSongs)) { e, v -> e to v },
                slowQuery,
            ) { pairs, (sort, desc), (hideExplicit, hideVideo), q ->
                val dates = pairs.associate { (s, d) -> s.id to d }
                val f = Text.fold(q)
                val list =
                    pairs.map { it.first }.filter { s ->
                        !(hideExplicit && s.explicit) && !(hideVideo && s.isVideo) &&
                            (q.isEmpty() || Text.matches(s.title, f) || Text.matches(s.artistNames, f) || Text.matches(s.albumTitle, f))
                    }
                val byAlbum = filter == SongFilter.LIKED || filter == SongFilter.LIBRARY
                SongsData(com.auvalys.music.feature.playlists.sortSongs(list, sort, desc, byAlbum) { dates[it.id] }, q, filter)
            }
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    // ---------------------------------------------------------------- Albums

    class AlbumsData(val albums: List<AlbumEntry>, val query: String, val filter: AlbumFilter)

    val albums: StateFlow<AlbumsData?> =
        combine(
            combine(db.albums().all(), db.songs().albumStats()) { a, s -> a to s },
            prefs.flow(LibraryPrefs.AlbumFilterBy),
            combine(prefs.flow(LibraryPrefs.AlbumSortBy), prefs.flow(LibraryPrefs.AlbumDesc)) { s, d -> s to d },
            prefs.flow(LibraryPrefs.HideExplicit),
            slowQuery,
        ) { (entities, stats), filter, (sort, desc), hideExplicit, q ->
            val byId = entities.associateBy { it.id }
            val statById = stats.associateBy { it.albumId }
            val ids: List<String> =
                when (filter) {
                    AlbumFilter.LIKED -> entities.filter { it.savedAt != null }.map { it.id }
                    AlbumFilter.LIBRARY -> stats.filter { it.libraryCount > 0 }.map { it.albumId }
                    AlbumFilter.UPLOADED -> entities.filter { it.uploaded }.map { it.id }
                }
            val f = Text.fold(q)
            val list =
                ids.mapNotNull { id ->
                    val e = byId[id]
                    val st = statById[id]
                    val title = e?.title ?: st?.title ?: return@mapNotNull null
                    val count = maxOf(e?.songCount ?: 0, st?.count ?: 0)
                    val dl =
                        when {
                            st == null || st.count == 0 -> DlState.NONE
                            st.workingCount > 0 -> DlState.WORKING
                            st.doneCount >= st.count -> DlState.DONE
                            else -> DlState.NONE
                        }
                    val added =
                        when (filter) {
                            AlbumFilter.LIBRARY -> st?.lastAdded ?: 0L
                            else -> e?.savedAt ?: e?.updatedAt ?: 0L
                        }
                    AlbumEntry(
                        id = id,
                        title = title,
                        artists = e?.artistNames?.takeIf { it.isNotBlank() } ?: st?.artistNames.orEmpty(),
                        cover = e?.thumbnailUrl ?: st?.thumbnailUrl,
                        year = e?.year,
                        count = count,
                        totalSec = st?.totalSec ?: 0,
                        playMs = st?.playMs ?: 0,
                        explicit = st?.explicit == true,
                        saved = e?.savedAt != null,
                        added = added,
                        updated = e?.updatedAt ?: 0L,
                        dl = dl,
                    )
                }.filter { a -> !(hideExplicit && a.explicit) && (q.isEmpty() || Text.matches(a.title, f) || Text.matches(a.artists, f)) }
            val cmp: Comparator<AlbumEntry> =
                when (sort) {
                    AlbumSort.ADDED -> compareBy { it.added }
                    AlbumSort.NAME -> Comparator { a, b -> Text.byName.compare(a.title, b.title) }
                    AlbumSort.ARTIST -> Comparator<AlbumEntry> { a, b -> Text.byName.compare(a.artists, b.artists) }.then { a, b -> Text.byName.compare(a.title, b.title) }
                    AlbumSort.YEAR -> compareBy { it.year ?: 0 }
                    AlbumSort.COUNT -> compareBy { it.count }
                    AlbumSort.LENGTH -> compareBy { it.totalSec }
                    AlbumSort.PLAY_TIME -> compareBy { it.playMs }
                }
            AlbumsData(list.sortedWith(if (desc) cmp.reversed() else cmp), q, filter)
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    // ---------------------------------------------------------------- Artists

    class ArtistsData(val artists: List<ArtistEntry>, val query: String, val filter: ArtistFilter)

    val artists: StateFlow<ArtistsData?> =
        combine(
            combine(db.artists().all(), db.songs().library()) { a, l -> a to artistStats(l) },
            prefs.flow(LibraryPrefs.ArtistFilterBy),
            combine(prefs.flow(LibraryPrefs.ArtistSortBy), prefs.flow(LibraryPrefs.ArtistDesc)) { s, d -> s to d },
            slowQuery,
        ) { (entities, stats), filter, (sort, desc), q ->
            val byId = entities.associateBy { it.id }
            val ids =
                when (filter) {
                    ArtistFilter.LIKED -> entities.filter { it.followedAt != null }.map { it.id }
                    ArtistFilter.LIBRARY -> stats.filter { it.value.songs > 0 }.keys.toList()
                }.filter { listableArtist(it) }
            val f = Text.fold(q)
            val list =
                ids.mapNotNull { id ->
                    val e = byId[id]
                    val st = stats[id]
                    val name = e?.name ?: st?.name ?: return@mapNotNull null
                    ArtistEntry(
                        id = id,
                        name = name,
                        picture = e?.thumbnailUrl,
                        songs = st?.songs ?: 0,
                        playMs = st?.playMs ?: 0,
                        subscribed = e?.followedAt != null,
                        added = if (filter == ArtistFilter.LIKED) e?.followedAt ?: 0L else st?.lastAdded ?: 0L,
                        updated = e?.updatedAt ?: 0L,
                    )
                }.filter { q.isEmpty() || Text.matches(it.name, f) }
            val cmp: Comparator<ArtistEntry> =
                when (sort) {
                    ArtistSort.ADDED -> compareBy { it.added }
                    ArtistSort.NAME -> Comparator { a, b -> Text.byName.compare(a.name, b.name) }
                    ArtistSort.COUNT -> compareBy { it.songs }
                    ArtistSort.PLAY_TIME -> compareBy { it.playMs }
                }
            ArtistsData(list.sortedWith(if (desc) cmp.reversed() else cmp), q, filter)
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    // ---------------------------------------------------------------- Podcasts

    class PodcastsData(val filter: PodcastFilter, val shows: List<PodcastEntity>, val channels: List<ArtistEntity>, val episodes: List<SongEntity>, val laterCount: Int)

    val podcasts: StateFlow<PodcastsData?> =
        combine(
            prefs.flow(LibraryPrefs.PodcastFilterBy),
            db.podcasts().saved(),
            db.artists().podcastChannels(),
            combine(db.songs().downloaded(), db.songs().episodesForLater(), prefs.flow(LibraryPrefs.HideExplicit)) { d, l, e -> Triple(d, l, e) },
            combine(prefs.flow(LibraryPrefs.SongSortBy), prefs.flow(LibraryPrefs.SongDesc), db.downloads().all()) { s, d, dl -> Triple(s, d, dl) },
        ) { filter, shows, channels, (downloaded, later, hideExplicit), (sort, desc, dl) ->
            val done = dl.associate { it.songId to (it.doneAt ?: it.createdAt) }
            val eps = downloaded.filter { it.episode && !(hideExplicit && it.explicit) }
            PodcastsData(filter, shows, channels, com.auvalys.music.feature.playlists.sortSongs(eps, sort, desc) { done[it.id] }, later.size)
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)
}
