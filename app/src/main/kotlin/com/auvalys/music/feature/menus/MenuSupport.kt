package com.auvalys.music.feature.menus

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistSongEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.Account
import com.auvalys.music.core.feature.Features
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.library.LocalIds
import com.auvalys.music.feature.library.Msg
import com.auvalys.music.feature.library.PlayerOps
import com.auvalys.music.feature.library.SongRepo
import com.auvalys.music.feature.library.toTrack
import com.auvalys.music.feature.local.LocalScreens
import com.auvalys.music.ui.nav.Route
import com.auvalys.engine.model.AlbumPage
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.Link
import com.auvalys.engine.model.Track
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Work started from a menu that must outlive the menu (it closes right away). Main thread: the player lives there. */
internal object MenuRuntime {
    val main: CoroutineScope = MainScope()

    const val TAG = "AuvalysMenus"
}

/** Helpers shared by every menu. */
internal object MenuActions {
    /** The poster maker with these songs, when that feature exists (engineer create reads the "songs" argument). */
    fun posterRoute(ids: List<String>): Route? {
        if (ids.isEmpty() || Features.screen("poster") == null) return null
        return Route.Feature("poster", mapOf("songs" to ids.joinToString(",")))
    }

    fun artistRoute(id: String): Route = if (LocalIds.isLocal(id)) Route.Feature(LocalScreens.ARTIST, mapOf("id" to id)) else Route.Artist(id)

    fun albumRoute(id: String): Route = if (LocalIds.isLocal(id)) Route.Feature(LocalScreens.ALBUM, mapOf("id" to id)) else Route.Album(id)

    /** A podcast page: the podcast screen when one exists, else its playlist (podcast ids are "MPSP" + playlist id). */
    fun podcastRoute(id: String): Route =
        if (Features.screen("podcast") != null) Route.Feature("podcast", mapOf("id" to id)) else Route.Playlist(id.removePrefix("MPSP"))

    /** Artists of a song that can be opened. */
    fun openableArtists(artists: List<ArtistRef>): List<ArtistRef> = artists.filter { !it.id.isNullOrBlank() }

    /** Plays [tracks] once the songs are known, on the main thread. */
    fun play(context: Context, scope: ScreenScope, load: suspend () -> List<Track>, shuffle: Boolean, title: String?) {
        MenuRuntime.main.launch {
            val list = runCatching { withContext(Dispatchers.IO) { load() } }.getOrElse { emptyList() }
            if (list.isEmpty()) {
                Msg.show(context, R.string.menus_msg_no_songs)
                return@launch
            }
            PlayerOps.play(context, MenuRuntime.main, scope.player, list, 0, shuffle, title)
        }
    }

    fun playNext(context: Context, scope: ScreenScope, load: suspend () -> List<Track>) {
        MenuRuntime.main.launch {
            val list = runCatching { withContext(Dispatchers.IO) { load() } }.getOrElse { emptyList() }
            if (list.isEmpty()) return@launch Msg.show(context, R.string.menus_msg_no_songs)
            PlayerOps.playNext(context, MenuRuntime.main, scope.player, list)
        }
    }

    fun addToQueue(context: Context, scope: ScreenScope, load: suspend () -> List<Track>) {
        MenuRuntime.main.launch {
            val list = runCatching { withContext(Dispatchers.IO) { load() } }.getOrElse { emptyList() }
            if (list.isEmpty()) return@launch Msg.show(context, R.string.menus_msg_no_songs)
            PlayerOps.addToQueue(context, MenuRuntime.main, scope.player, list)
        }
    }

    /** Starts a YouTube radio/mix from a link (artist radio, playlist radio). */
    fun playLink(context: Context, scope: ScreenScope, graph: AppGraph, link: Link, title: String?) {
        play(context, scope, { graph.youtube.queue(link.videoId, link.playlistId, link.params).tracks }, shuffle = false, title = title)
    }

    /** Starts a song's radio, waiting for the player. */
    fun startRadio(context: Context, scope: ScreenScope, track: Track) {
        MenuRuntime.main.launch {
            if (PlayerOps.controller(scope.player) == null) return@launch Msg.show(context, R.string.library_msg_player_not_ready)
            scope.player.playWithRadio(track)
        }
    }

    /** Stores an album page (not saved) with its songs; returns the stored songs in album order. */
    suspend fun storeAlbum(graph: AppGraph, browseId: String, page: AlbumPage): List<SongEntity> {
        val dao = graph.db.albums()
        val old = dao.get(browseId)
        val a = page.album
        val album =
            AlbumEntity(
                id = browseId,
                title = a.title,
                artistNames = a.artists.joinToString(", ") { it.name },
                artistIds = a.artists.joinToString(",") { it.id.orEmpty() }.trimEnd(','),
                year = a.year ?: old?.year,
                thumbnailUrl = a.thumbnails.pick(300)?.sized(544) ?: old?.thumbnailUrl,
                playlistId = page.playlistId ?: old?.playlistId,
                songCount = page.tracks.size.takeIf { it > 0 } ?: old?.songCount,
                savedAt = old?.savedAt,
                updatedAt = System.currentTimeMillis(),
                uploaded = old?.uploaded ?: false,
            )
        dao.upsert(album)
        val tracks = page.tracks.map { t -> if (t.album?.id == null) t.copy(album = com.auvalys.engine.model.AlbumRef(a.title, browseId)) else t }
        return SongRepo.store(graph, tracks)
    }

    /** The songs of an album in order: fetched from YouTube (and stored) when possible, else the stored ones. */
    suspend fun albumSongs(graph: AppGraph, browseId: String): List<SongEntity> {
        if (!LocalIds.isLocal(browseId)) {
            val page = runCatching { graph.youtube.album(browseId) }.getOrNull()
            if (page != null && page.tracks.isNotEmpty()) return storeAlbum(graph, browseId, page)
        }
        return graph.db.songs().byAlbumNow(browseId).sortedBy { it.title.lowercase() }
    }

    /** Every song of a YouTube playlist (all pages, duplicates dropped). */
    suspend fun fetchPlaylistTracks(graph: AppGraph, playlistId: String): List<Track> {
        val first = graph.youtube.playlist(playlistId)
        val out = LinkedHashMap<String, Track>()
        first.tracks.forEach { out.putIfAbsent(it.videoId, it) }
        var token = first.continuation
        var pages = 0
        while (token != null && pages < 60) {
            val (more, next) = runCatching { graph.youtube.playlistMore(token) }.getOrElse { break }
            more.forEach { out.putIfAbsent(it.videoId, it) }
            token = next
            pages++
        }
        return out.values.toList()
    }

    /**
     * Saves a YouTube playlist to the library: a local copy (not editable) with all its songs, then on the account.
     */
    suspend fun saveOnlinePlaylist(graph: AppGraph, playlistId: String, title: String, author: String?, thumbnail: String?, tracks: List<Track>?) {
        val list = tracks ?: runCatching { fetchPlaylistTracks(graph, playlistId) }.getOrElse { emptyList() }
        val songs = SongRepo.store(graph, list)
        val now = System.currentTimeMillis()
        val dao = graph.db.playlists()
        val existing = dao.get(playlistId) ?: dao.byRemoteId(playlistId)
        val id = existing?.id ?: playlistId
        graph.db.withTransaction {
            dao.upsert(
                (existing ?: PlaylistEntity(id = id, title = title, createdAt = now))
                    .copy(
                        title = existing?.title ?: title,
                        author = author ?: existing?.author,
                        thumbnailUrl = existing?.thumbnailUrl ?: thumbnail,
                        remoteId = playlistId,
                        editable = existing?.editable ?: false,
                        updatedAt = now,
                        remoteSongCount = list.size.takeIf { it > 0 } ?: existing?.remoteSongCount,
                    ),
            )
            if (songs.isNotEmpty()) {
                dao.clearEntries(id)
                dao.insertEntries(songs.mapIndexed { i, s -> PlaylistSongEntity(id, i, s.id, list.getOrNull(i)?.setVideoId, now) })
            }
        }
        graph.scope.launch {
            runCatching { Account.active?.setSaved(playlistId, true) }.onFailure { Log.w(MenuRuntime.TAG, "saving $playlistId on YouTube failed", it) }
        }
    }

    /** Subscribes to / unsubscribes from an artist (stored first when new). Phone artists stay local. */
    suspend fun setSubscribed(graph: AppGraph, id: String, name: String, thumbnail: String?, isChannel: Boolean, subscribed: Boolean) {
        val dao = graph.db.artists()
        if (dao.get(id) == null) dao.upsert(ArtistEntity(id = id, name = name, thumbnailUrl = thumbnail, isChannel = isChannel, updatedAt = System.currentTimeMillis()))
        dao.setFollowed(id, if (subscribed) System.currentTimeMillis() else null)
        if (LocalIds.isLocal(id)) return
        graph.scope.launch {
            runCatching { Account.active?.setSubscribed(id, subscribed) }.onFailure { Log.w(MenuRuntime.TAG, "subscribe $id on YouTube failed", it) }
        }
    }

    /** The share text of a list without a YouTube link: one song title per line. */
    fun titlesText(name: String, songs: List<SongEntity>): String =
        buildString {
            append(name)
            for (s in songs) {
                append('\n')
                append(if (s.artistNames.isNotBlank()) "${s.artistNames} - ${s.title}" else s.title)
            }
        }

    fun tracksOf(songs: List<SongEntity>): List<Track> = songs.map { it.toTrack() }
}
