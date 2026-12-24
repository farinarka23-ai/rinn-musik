package com.auvalys.music.feature.account

import androidx.room.withTransaction
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.ArtistExtraEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistRemoteEntity
import com.auvalys.music.core.db.PlaylistSongEntity
import com.auvalys.music.core.db.SongRemoteEntity
import com.auvalys.music.core.feature.SyncList
import com.auvalys.music.ui.screens.common.YtStore
import com.auvalys.music.ui.screens.common.bestUrl
import com.auvalys.music.ui.screens.common.isPhoneSong
import com.auvalys.music.ui.screens.common.toAlbumEntity
import com.auvalys.music.ui.screens.common.toArtistEntity
import com.auvalys.music.ui.screens.common.toPodcastEntity
import com.auvalys.engine.YouTubeMusic
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.LibraryKind
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Track
import com.auvalys.engine.net.YtException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Pulling the account's library into the phone (12.3). Each list follows its own merge rule; a failed or incomplete
 * read never removes anything. Called only from the sync queue, one job at a time.
 */
internal object SyncWork {
    /** Lists synced within this time are not read again by a non-forced playlist sync. */
    private const val TRACKS_FRESH_MS = 5 * 60_000L

    suspend fun full(graph: AppGraph, force: Boolean) {
        val steps: List<Pair<String, suspend () -> Unit>> =
            listOf(
                "liked songs" to { liked(graph) },
                "library songs" to { librarySongs(graph) },
                "uploads" to { uploads(graph) },
                "saved albums" to { savedAlbums(graph) },
                "uploaded albums" to { uploadedAlbums(graph) },
                "artists" to { artists(graph) },
                "podcasts" to { podcasts(graph) },
                "episodes for later" to { episodesForLater(graph) },
                "playlists" to { playlists(graph, withTracks = true, force = force) },
            )
        for ((i, step) in steps.withIndex()) {
            if (!graph.youtube.signedIn) return
            if (i > 0) delay(50)
            step(step.first, step.second)
        }
    }

    suspend fun list(graph: AppGraph, list: SyncList, force: Boolean) {
        step(list.name) {
            when (list) {
                SyncList.LIKED_SONGS -> liked(graph)
                SyncList.LIBRARY_SONGS -> librarySongs(graph)
                SyncList.UPLOADED_SONGS -> uploads(graph)
                SyncList.SAVED_ALBUMS -> savedAlbums(graph)
                SyncList.UPLOADED_ALBUMS -> uploadedAlbums(graph)
                SyncList.ARTISTS -> artists(graph)
                SyncList.PODCASTS -> podcasts(graph)
                SyncList.EPISODES_FOR_LATER -> episodesForLater(graph)
                SyncList.PLAYLISTS -> playlists(graph, withTracks = true, force = force)
            }
        }
    }

    /** One linked playlist (its local row id). */
    suspend fun playlist(graph: AppGraph, localId: String) {
        step("playlist") {
            val row = graph.db.ytAccount().playlist(localId) ?: return@step
            if (row.remoteId == null) return@step
            playlistTracks(graph, row, force = true)
        }
    }

    private suspend fun step(name: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w(TAG, "account sync: $name failed", e)
        }
    }

    // ---- songs -------------------------------------------------------------------------------------------------

    /**
     * Liked songs: new remote likes get dates that keep YouTube's order (newest = now, each next 1 s earlier); a local
     * like is removed only when it was in the previous complete list and is gone from this complete one.
     */
    suspend fun liked(graph: AppGraph) {
        val read = retried { readWholePlaylist(graph, YouTubeMusic.LIKED_MUSIC) }
        val tracks = read.tracks.filter { !isPhoneSong(it.videoId) }.distinctBy { it.videoId }
        YtStore.saveTracks(graph, tracks)
        val dao = graph.db.ytAccount()
        val snaps = Snapshots.of(graph.app)
        val previous = snaps.read(Snapshots.LIKED)
        val now = System.currentTimeMillis()
        val remote = tracks.mapTo(HashSet()) { it.videoId }
        graph.db.withTransaction {
            var n = 0
            for (t in tracks) {
                val song = dao.song(t.videoId) ?: continue
                if (song.likedAt == null) {
                    dao.setLikedAt(t.videoId, now - 1000L * n)
                    n++
                }
            }
            if (read.complete && previous != null) {
                previous.filter { it !in remote }.chunked(500).forEach { dao.unlike(it) }
            }
        }
        if (read.complete) snaps.write(Snapshots.LIKED, remote)
    }

    /** Library songs: the liked rule; an empty answer counts as a failure; new songs 1 s apart. */
    suspend fun librarySongs(graph: AppGraph) {
        val read =
            retried {
                val r = graph.youtube.libraryAll(LibraryKind.SONGS)
                if (r.items.isEmpty()) throw YtException(0, "library songs answered empty")
                r
            }
        val tracks = read.items.filterIsInstance<Track>().filter { !isPhoneSong(it.videoId) }.distinctBy { it.videoId }
        YtStore.saveTracks(graph, tracks)
        val dao = graph.db.ytAccount()
        val snaps = Snapshots.of(graph.app)
        val previous = snaps.read(Snapshots.LIBRARY)
        val now = System.currentTimeMillis()
        val remote = tracks.mapTo(HashSet()) { it.videoId }
        val complete = read.complete && tracks.isNotEmpty()
        graph.db.withTransaction {
            var n = 0
            for (t in tracks) {
                val song = dao.song(t.videoId) ?: continue
                if (song.addedAt == null) {
                    dao.setAddedAt(t.videoId, now - 1000L * n)
                    n++
                }
            }
            if (complete && previous != null) {
                previous.filter { it !in remote }.chunked(500).forEach { dao.removeFromLibrary(it) }
            }
        }
        if (complete) snaps.write(Snapshots.LIBRARY, remote)
    }

    /** Uploaded songs: marked as uploads; a song missing from a complete answer loses the mark at once. */
    suspend fun uploads(graph: AppGraph) {
        val read = retried { graph.youtube.libraryAll(LibraryKind.UPLOADED_SONGS) }
        val tracks = read.items.filterIsInstance<Track>().distinctBy { it.videoId }
        YtStore.saveTracks(graph, tracks)
        val dao = graph.db.ytAccount()
        val now = System.currentTimeMillis()
        val remote = tracks.mapTo(HashSet()) { it.videoId }
        graph.db.withTransaction {
            var n = 0
            for (t in tracks) {
                val old = dao.remote(t.videoId) ?: SongRemoteEntity(songId = t.videoId)
                var uploadedAt = old.uploadedAt
                if (uploadedAt == null) {
                    uploadedAt = now - 1000L * n
                    n++
                }
                val fresh = old.copy(uploadEntityId = t.uploadEntityId ?: old.uploadEntityId, uploadedAt = uploadedAt)
                if (fresh != old) dao.upsertRemote(fresh)
            }
            if (read.complete) {
                for (r in dao.uploads()) {
                    if (r.songId !in remote) dao.upsertRemote(r.copy(uploadedAt = null, uploadEntityId = null))
                }
            }
        }
    }

    // ---- albums ------------------------------------------------------------------------------------------------

    /** Saved albums: snapshot rule (only with a non-empty answer); albums not stored yet are fetched and stored. */
    suspend fun savedAlbums(graph: AppGraph) {
        val read = retried { graph.youtube.libraryAll(LibraryKind.ALBUMS) }
        val albums = read.items.filterIsInstance<Album>().distinctBy { it.browseId }
        val dao = graph.db.ytAccount()
        val snaps = Snapshots.of(graph.app)
        val previous = snaps.read(Snapshots.ALBUMS)
        val now = System.currentTimeMillis()
        val remote = albums.mapTo(HashSet()) { it.browseId }
        val complete = read.complete && albums.isNotEmpty()
        val toFetch = ArrayList<String>()
        graph.db.withTransaction {
            var n = 0
            for (a in albums) {
                val old = dao.album(a.browseId)
                var savedAt = old?.savedAt
                if (savedAt == null) {
                    savedAt = now - 1000L * n
                    n++
                }
                val row = a.toAlbumEntity(old).copy(savedAt = savedAt)
                if (row != old) dao.upsertAlbum(row)
                if (old == null || old.songCount == null) toFetch += a.browseId
            }
            if (complete && previous != null) {
                for (id in previous) if (id !in remote) dao.setAlbumSaved(id, null)
            }
        }
        if (complete) snaps.write(Snapshots.ALBUMS, remote)
        for (id in toFetch.take(MAX_ALBUM_FETCHES)) {
            if (!graph.youtube.signedIn) return
            delay(50)
            try {
                YtStore.saveAlbum(graph, retried { graph.youtube.album(id) }, saved = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w(TAG, "account sync: album $id failed", e)
            }
        }
    }

    /** Uploaded albums (rows whose id starts with the uploads prefix): added and dropped at once. */
    suspend fun uploadedAlbums(graph: AppGraph) {
        val read = retried { graph.youtube.libraryAll(LibraryKind.UPLOADED_ALBUMS) }
        val albums = read.items.filterIsInstance<Album>().distinctBy { it.browseId }
        val dao = graph.db.ytAccount()
        val remote = albums.mapTo(HashSet()) { it.browseId }
        graph.db.withTransaction {
            for (a in albums) {
                val old = dao.album(a.browseId)
                val row = a.toAlbumEntity(old).copy(updatedAt = old?.updatedAt ?: System.currentTimeMillis())
                if (row != old) dao.upsertAlbum(row)
            }
            if (read.complete) {
                for (id in dao.uploadedAlbumIds()) {
                    if (id !in remote) {
                        dao.deleteAlbumSongs(id)
                        dao.deleteAlbum(id)
                    }
                }
            }
        }
    }

    // ---- artists and podcasts ----------------------------------------------------------------------------------

    /** Artist subscriptions: remote ones added or refreshed; local ones missing from a complete answer unsubscribed. */
    suspend fun artists(graph: AppGraph) {
        val read = retried { graph.youtube.libraryAll(LibraryKind.SUBSCRIPTIONS) }
        val artists = read.items.filterIsInstance<Artist>().distinctBy { it.browseId }
        val dao = graph.db.ytAccount()
        val now = System.currentTimeMillis()
        val remote = artists.mapTo(HashSet()) { it.browseId }
        graph.db.withTransaction {
            var n = 0
            val aliases = com.auvalys.music.ui.screens.pages.ArtistAliases.read(graph.prefs)
            for (a in artists) {
                val old = dao.artist(a.browseId)
                var followedAt = old?.followedAt
                if (followedAt == null) {
                    followedAt = now - 1000L * n
                    n++
                }
                // a local alias wins over YouTube's name (6.3)
                val shown = com.auvalys.music.ui.screens.pages.ArtistAliases.nameOf(aliases, a.browseId, a.title)
                dao.upsertArtist(a.toArtistEntity(old).copy(name = shown, followedAt = followedAt, updatedAt = now))
            }
            if (read.complete && artists.isNotEmpty()) {
                // podcast channels are handled by the podcast sync; phone artists are never on YouTube
                val podcastChannels = dao.podcastChannelIds().toHashSet()
                for (local in dao.followedArtists()) {
                    if (local.id !in remote && local.id !in podcastChannels && local.id.startsWith("UC")) dao.setFollowed(local.id, null)
                }
            }
        }
    }

    /**
     * Podcasts: saved shows and subscribed podcast channels. A show the user unsaved here is not re-added; local saves
     * missing from the remote lists are dropped only when both reads succeeded completely.
     */
    suspend fun podcasts(graph: AppGraph) {
        val shows = runCatching { retried { graph.youtube.libraryAll(LibraryKind.PODCASTS) } }.getOrNull()
        delay(50)
        val channels = runCatching { retried { graph.youtube.libraryAll(LibraryKind.PODCAST_CHANNELS) } }.getOrNull()
        if (shows == null && channels == null) throw YtException(0, "podcast lists could not be read")
        val dao = graph.db.ytAccount()
        val snaps = Snapshots.of(graph.app)
        val unsaved = snaps.read(Snapshots.PODCAST_UNSAVED).orEmpty()
        val now = System.currentTimeMillis()
        val remoteShows = shows?.items?.filterIsInstance<Playlist>()?.map { it.copy(playlistId = podcastIdOf(it.playlistId)) }?.distinctBy { it.playlistId }.orEmpty()
        val remoteChannels = channels?.items?.filterIsInstance<Artist>()?.distinctBy { it.browseId }.orEmpty()
        val showIds = remoteShows.mapTo(HashSet()) { it.playlistId }
        val channelIds = remoteChannels.mapTo(HashSet()) { it.browseId }
        graph.db.withTransaction {
            var n = 0
            for (p in remoteShows) {
                if (p.playlistId in unsaved) continue
                val old = dao.podcast(p.playlistId)
                var savedAt = old?.savedAt
                if (savedAt == null) {
                    savedAt = now - 1000L * n
                    n++
                }
                dao.upsertPodcast(p.toPodcastEntity(old).copy(savedAt = savedAt))
            }
            for (a in remoteChannels) {
                val old = dao.artist(a.browseId)
                var followedAt = old?.followedAt
                if (followedAt == null) {
                    followedAt = now - 1000L * n
                    n++
                }
                dao.upsertArtist(a.toArtistEntity(old).copy(followedAt = followedAt, updatedAt = now))
                val extra = dao.artistExtra(a.browseId) ?: ArtistExtraEntity(artistId = a.browseId)
                if (!extra.podcastChannel) dao.upsertArtistExtra(extra.copy(podcastChannel = true))
            }
            if (shows?.complete == true && channels?.complete == true) {
                for (p in dao.savedPodcasts()) if (p.id !in showIds) dao.setPodcastSaved(p.id, null)
                for (id in dao.podcastChannelIds()) {
                    if (id in channelIds) continue
                    if (dao.artist(id)?.followedAt != null) dao.setFollowed(id, null)
                }
            }
        }
        // forget local unsaves once YouTube no longer lists the show
        if (shows?.complete == true && unsaved.isNotEmpty()) {
            val keep = unsaved.filter { it in showIds }
            if (keep.size != unsaved.size) snaps.write(Snapshots.PODCAST_UNSAVED, keep)
        }
    }

    /** Episodes for later: stored as saved episodes with their entry id; local ones missing remotely are removed. */
    suspend fun episodesForLater(graph: AppGraph) {
        val read = retried { readWholePlaylist(graph, YouTubeMusic.SAVED_EPISODES) }
        val tracks = read.tracks.distinctBy { it.videoId }
        YtStore.saveTracks(graph, tracks)
        val dao = graph.db.ytAccount()
        val now = System.currentTimeMillis()
        val remote = tracks.mapTo(HashSet()) { it.videoId }
        graph.db.withTransaction {
            var n = 0
            for (t in tracks) {
                val old = dao.remote(t.videoId) ?: SongRemoteEntity(songId = t.videoId)
                var laterAt = old.laterAt
                if (laterAt == null) {
                    laterAt = now - 1000L * n
                    n++
                }
                val fresh = old.copy(episode = true, laterAt = laterAt, laterSetVideoId = t.setVideoId ?: old.laterSetVideoId)
                if (fresh != old) dao.upsertRemote(fresh)
            }
            if (read.complete) {
                for (r in dao.savedEpisodes()) {
                    if (r.songId !in remote) dao.upsertRemote(r.copy(laterAt = null, laterSetVideoId = null))
                }
            }
        }
    }

    // ---- playlists ---------------------------------------------------------------------------------------------

    /**
     * Saved playlists: duplicates linked to one YouTube list are merged, lists gone from YouTube are unsaved (only
     * those seen in the previous complete list, so a list created a moment ago is not lost), new ones are created,
     * then the tracks of each linked list are synced.
     */
    suspend fun playlists(graph: AppGraph, withTracks: Boolean, force: Boolean) {
        val read =
            retried {
                val r = graph.youtube.libraryAll(LibraryKind.PLAYLISTS)
                if (r.items.isEmpty()) throw YtException(0, "playlists answered empty")
                r
            }
        val remote =
            read.items.filterIsInstance<Playlist>()
                .filter { !it.isPodcast && !it.playlistId.startsWith("MPSP") && it.playlistId !in SPECIAL_LISTS }
                .distinctBy { it.playlistId }
        val dao = graph.db.ytAccount()
        val snaps = Snapshots.of(graph.app)
        val previous = snaps.read(Snapshots.PLAYLISTS)
        val remoteIds = remote.mapTo(HashSet()) { it.playlistId }
        val now = System.currentTimeMillis()
        graph.db.withTransaction {
            // local duplicates linked to the same YouTube list: keep the one with the most songs
            for ((_, rows) in dao.linkedPlaylists().groupBy { it.remoteId }) {
                if (rows.size < 2) continue
                val keep = rows.maxBy { dao.playlistSongCount(it.id) }
                for (r in rows) if (r.id != keep.id) dropPlaylist(dao, r.id)
            }
            if (read.complete && previous != null) {
                for (row in dao.linkedPlaylists()) {
                    val rid = row.remoteId ?: continue
                    if (rid in remoteIds || rid !in previous || rid in SPECIAL_LISTS) continue
                    if (row.id == rid) {
                        dropPlaylist(dao, row.id)
                    } else {
                        // a playlist made in the app keeps its songs; only the link to YouTube goes
                        dao.unlinkPlaylist(row.id)
                        dao.deletePlaylistRemote(row.id)
                    }
                }
            }
            for ((i, p) in remote.withIndex()) {
                val rows = dao.playlistsByRemote(p.playlistId)
                if (rows.isEmpty()) {
                    val existing = dao.playlist(p.playlistId)
                    val row =
                        existing?.copy(remoteId = p.playlistId, title = p.title.ifEmpty { existing.title }, thumbnailUrl = p.thumbnails.bestUrl() ?: existing.thumbnailUrl)
                            ?: PlaylistEntity(
                                id = p.playlistId,
                                title = p.title,
                                author = p.author?.name,
                                thumbnailUrl = p.thumbnails.bestUrl(),
                                remoteId = p.playlistId,
                                editable = false,
                                createdAt = now - 1000L * i,
                                updatedAt = now - 1000L * i,
                            )
                    dao.upsertPlaylist(row)
                    dao.upsertPlaylistRemote((dao.playlistRemote(row.id) ?: PlaylistRemoteEntity(playlistId = row.id)).copy(remoteCount = p.count))
                } else {
                    for (row in rows) {
                        if (row.id == p.playlistId) {
                            val fresh = row.copy(title = p.title.ifEmpty { row.title }, thumbnailUrl = p.thumbnails.bestUrl() ?: row.thumbnailUrl, author = p.author?.name ?: row.author)
                            if (fresh != row) dao.upsertPlaylist(fresh)
                        }
                        val count = p.count ?: continue
                        val rem = dao.playlistRemote(row.id) ?: PlaylistRemoteEntity(playlistId = row.id)
                        if (rem.remoteCount != count) dao.upsertPlaylistRemote(rem.copy(remoteCount = count))
                    }
                }
            }
        }
        if (read.complete) snaps.write(Snapshots.PLAYLISTS, remoteIds)
        if (!withTracks) return
        for (row in dao.linkedPlaylists()) {
            if (!graph.youtube.signedIn) return
            if (row.remoteId in SPECIAL_LISTS) continue
            delay(50)
            step("playlist ${row.id}") { playlistTracks(graph, row, force) }
        }
    }

    private suspend fun dropPlaylist(dao: AccountDao, id: String) {
        dao.deletePlaylistSongs(id)
        dao.deletePlaylistRemote(id)
        dao.deletePlaylist(id)
    }

    /**
     * The tracks of one linked list: an empty answer is ignored when YouTube says the list has songs; the same order
     * only fills in details and entry ids; otherwise the list is rewritten in YouTube's order (duplicates kept) and
     * local additions YouTube has not confirmed yet stay at the end. A list being edited is skipped.
     */
    suspend fun playlistTracks(graph: AppGraph, row: PlaylistEntity, force: Boolean) {
        val rid = row.remoteId ?: return
        val dao = graph.db.ytAccount()
        val before = dao.playlistRemote(row.id)
        val now = System.currentTimeMillis()
        if (before != null && before.editingUntil > now) return
        if (com.auvalys.music.feature.playlists.PlaylistRepo.isBeingEdited(row.id)) return
        if (!force && before != null && now - before.syncedAt in 0 until TRACKS_FRESH_MS) return
        val read = retried { readWholePlaylist(graph, rid) }
        if (read.tracks.isEmpty() && (read.page.count ?: 0) > 0) return
        if ((dao.playlistRemote(row.id)?.editingUntil ?: 0L) > System.currentTimeMillis()) return
        if (com.auvalys.music.feature.playlists.PlaylistRepo.isBeingEdited(row.id)) return
        YtStore.saveTracks(graph, read.tracks)
        val lists = graph.db.playlists()
        graph.db.withTransaction {
            val current = dao.playlist(row.id) ?: return@withTransaction
            val local = lists.entries(row.id).sortedBy { it.position }
            val remoteIds = read.tracks.map { it.videoId }
            if (local.map { it.songId } == remoteIds) {
                local.forEachIndexed { i, e ->
                    val set = read.tracks[i].setVideoId
                    if (set != null && set != e.setVideoId) dao.setEntryId(row.id, e.position, set)
                }
            } else if (read.complete) {
                val addedAt = HashMap<String, Long>()
                for (e in local) addedAt.putIfAbsent(e.songId, e.addedAt)
                val remoteSet = remoteIds.toHashSet()
                val pending = local.filter { it.setVideoId == null && it.songId !in remoteSet }
                val rows = ArrayList<PlaylistSongEntity>(read.tracks.size + pending.size)
                read.tracks.forEachIndexed { i, t ->
                    rows += PlaylistSongEntity(playlistId = row.id, position = i, songId = t.videoId, setVideoId = t.setVideoId, addedAt = addedAt[t.videoId] ?: now)
                }
                for (e in pending) rows += e.copy(position = rows.size)
                lists.clearEntries(row.id)
                if (rows.isNotEmpty()) lists.insertEntries(rows)
            }
            val rem = dao.playlistRemote(row.id) ?: PlaylistRemoteEntity(playlistId = row.id)
            dao.upsertPlaylistRemote(rem.copy(remoteCount = read.page.count ?: read.tracks.size, syncedAt = System.currentTimeMillis()))
            if (current.id == rid) {
                val p = read.page.playlist
                val fresh =
                    current.copy(
                        editable = read.page.editable,
                        title = p.title.ifEmpty { current.title },
                        thumbnailUrl = p.thumbnails.bestUrl() ?: current.thumbnailUrl,
                        author = p.author?.name ?: current.author,
                    )
                if (fresh != current) dao.upsertPlaylist(fresh)
            }
        }
    }

    /** The "MPSP..." id of a podcast show, whatever form the list gave. */
    fun podcastIdOf(id: String): String = if (id.startsWith("MPSP")) id else "MPSP" + id.removePrefix("VL")

    private const val MAX_ALBUM_FETCHES = 300
}
