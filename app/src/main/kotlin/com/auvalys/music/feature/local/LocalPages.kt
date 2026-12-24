package com.auvalys.music.feature.local

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.library.CoverImage
import com.auvalys.music.feature.library.DlState
import com.auvalys.music.feature.library.DraggableScrollbar
import com.auvalys.music.feature.library.EmptyMessage
import com.auvalys.music.feature.library.GridTile
import com.auvalys.music.feature.library.HeaderButtons
import com.auvalys.music.feature.library.LibTopBar
import com.auvalys.music.feature.library.LocalIds
import com.auvalys.music.feature.library.PlayerOps
import com.auvalys.music.feature.library.SongItemRow
import com.auvalys.music.feature.library.Text as LibText
import com.auvalys.music.feature.library.rememberDownloadStates
import com.auvalys.music.feature.library.toTrack
import com.auvalys.music.feature.library.totalLength
import com.auvalys.music.feature.menus.Menus
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/* Pages of a phone album and a phone artist. They read only the database and never go online. */

private val byTitle = Comparator<SongEntity> { a, b -> LibText.byName.compare(a.title, b.title) }

class LocalAlbumState(scope: CoroutineScope, graph: AppGraph, id: String) {
    val list = LazyListState()
    val album: StateFlow<AlbumEntity?> = graph.db.albums().observe(id).stateIn(scope, SharingStarted.Eagerly, null)
    val songs: StateFlow<List<SongEntity>?> =
        combine(graph.db.songs().byAlbum(id), graph.db.localFiles().hiddenIds()) { songs, hidden ->
            val gone = hidden.toHashSet()
            songs.filter { it.id !in gone }.sortedWith(byTitle)
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, null)
}

class LocalArtistState(scope: CoroutineScope, graph: AppGraph, id: String) {
    val list = LazyListState()
    val artist: StateFlow<ArtistEntity?> = graph.db.artists().observe(id).stateIn(scope, SharingStarted.Eagerly, null)
    val songs: StateFlow<List<SongEntity>?> =
        combine(graph.db.songs().byArtist(id), graph.db.localFiles().hiddenIds()) { songs, hidden ->
            val gone = hidden.toHashSet()
            songs.filter { it.id !in gone }.sortedWith(byTitle)
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, null)
}

/** One album of an artist page, made from its songs. */
private class AlbumTile(val id: String, val title: String, val cover: String?, val count: Int)

@Composable
private fun PageHeader(cover: String?, seed: String, round: Boolean, title: String, lines: List<String>) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CoverImage(cover, Modifier.size(200.dp), RoundedCornerShape(16.dp), seed = seed, round = round)
        Text(
            title,
            style = Au.type.display,
            color = Au.colors.text,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp),
        )
        lines.filter { it.isNotBlank() }.forEach {
            Text(it, style = Au.type.body, color = Au.colors.muted, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp))
        }
    }
}

@Composable
fun LocalAlbumScreen(scope: ScreenScope) {
    val id = scope.args["id"].orEmpty()
    val graph = scope.graph
    val context = LocalContext.current
    val coroutines = rememberCoroutineScope()
    val state = scope.entry.keep("local_album:$id") { LocalAlbumState(it, graph, id) }
    val album by state.album.collectAsState()
    val songs by state.songs.collectAsState()
    val list = songs.orEmpty()
    val tracks = remember(list) { list.map { it.toTrack() } }
    val ids = remember(list) { list.mapTo(HashSet()) { it.id } }
    val player = scope.player
    val playingHere = player.current?.mediaId?.let { it in ids } == true
    val title = album?.title ?: list.firstOrNull()?.albumTitle.orEmpty()
    val totalSec = list.sumOf { (it.durationSec ?: 0).toLong() }

    Column(Modifier.fillMaxSize()) {
        LibTopBar(title = null, onBack = scope.back)
        Box(Modifier.fillMaxSize()) {
            LazyColumn(state = state.list, contentPadding = scope.bottomPadding, modifier = Modifier.fillMaxSize()) {
                item(key = "header") {
                    PageHeader(
                        cover = album?.thumbnailUrl ?: list.firstOrNull()?.thumbnailUrl,
                        seed = id,
                        round = false,
                        title = title,
                        lines =
                            listOf(
                                listOfNotNull(album?.artistNames?.takeIf { it.isNotBlank() }, album?.year?.toString()).joinToString(" • "),
                                pluralStringResource(R.plurals.library_n_songs, list.size, list.size) + " • " + totalLength(totalSec),
                            ),
                    )
                }
                item(key = "buttons") {
                    HeaderButtons(
                        playing = playingHere && player.isPlaying,
                        enabled = list.isNotEmpty(),
                        onPlay = { if (playingHere) player.toggle() else PlayerOps.play(context, coroutines, player, tracks, 0, false, title) },
                        onShuffle = { PlayerOps.play(context, coroutines, player, tracks, 0, true, title) },
                        onMore = null,
                    )
                }
                if (songs != null && list.isEmpty()) item(key = "empty") { EmptyMessage(stringResource(R.string.local_empty)) }
                itemsIndexed(list, key = { _, s -> s.id }) { i, song ->
                    SongItemRow(
                        song = song,
                        playing = player.current?.mediaId == song.id,
                        isPlaying = player.isPlaying,
                        showDownload = false,
                        index = i + 1,
                        onClick = { PlayerOps.playOrToggle(context, coroutines, player, tracks, i, title) },
                        onMore = { Menus.openSong(song) },
                    )
                }
            }
            DraggableScrollbar(state.list)
        }
    }
}

@Composable
fun LocalArtistScreen(scope: ScreenScope) {
    val id = scope.args["id"].orEmpty()
    val graph = scope.graph
    val context = LocalContext.current
    val coroutines = rememberCoroutineScope()
    val state = scope.entry.keep("local_artist:$id") { LocalArtistState(it, graph, id) }
    val artist by state.artist.collectAsState()
    val songs by state.songs.collectAsState()
    val downloads by rememberDownloadStates(graph)
    val list = songs.orEmpty()
    val tracks = remember(list) { list.map { it.toTrack() } }
    val ids = remember(list) { list.mapTo(HashSet()) { it.id } }
    val albums =
        remember(list) {
            list.filter { it.albumId != null }.groupBy { it.albumId!! }.map { (aid, s) ->
                AlbumTile(aid, s.first().albumTitle.orEmpty(), s.first().thumbnailUrl, s.size)
            }.sortedWith { a, b -> LibText.byName.compare(a.title, b.title) }
        }
    val player = scope.player
    val playingHere = player.current?.mediaId?.let { it in ids } == true
    val name = artist?.name ?: list.firstOrNull()?.artistNames.orEmpty()

    Column(Modifier.fillMaxSize()) {
        LibTopBar(title = null, onBack = scope.back)
        Box(Modifier.fillMaxSize()) {
            LazyColumn(state = state.list, contentPadding = scope.bottomPadding, modifier = Modifier.fillMaxSize()) {
                item(key = "header") {
                    PageHeader(
                        cover = artist?.thumbnailUrl,
                        seed = id,
                        round = true,
                        title = name,
                        lines = listOf(pluralStringResource(R.plurals.library_n_songs, list.size, list.size)),
                    )
                }
                item(key = "buttons") {
                    HeaderButtons(
                        playing = playingHere && player.isPlaying,
                        enabled = list.isNotEmpty(),
                        onPlay = { if (playingHere) player.toggle() else PlayerOps.play(context, coroutines, player, tracks, 0, false, name) },
                        onShuffle = { PlayerOps.play(context, coroutines, player, tracks, 0, true, name) },
                        onMore = null,
                    )
                }
                if (albums.isNotEmpty()) {
                    item(key = "albums_title") { SectionTitle(stringResource(R.string.library_tab_albums)) }
                    item(key = "albums") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            items(albums, key = { it.id }) { a ->
                                GridTile(
                                    title = a.title,
                                    subtitle = pluralStringResource(R.plurals.library_n_songs, a.count, a.count),
                                    cover = { m -> CoverImage(a.cover, m, RoundedCornerShape(10.dp), seed = a.id) },
                                    modifier = Modifier.width(148.dp),
                                    onClick = {
                                        scope.open(if (LocalIds.isLocal(a.id)) Route.Feature(LocalScreens.ALBUM, mapOf("id" to a.id)) else Route.Album(a.id))
                                    },
                                )
                            }
                        }
                    }
                }
                if (list.isNotEmpty()) item(key = "songs_title") { SectionTitle(stringResource(R.string.library_tab_songs)) }
                if (songs != null && list.isEmpty()) item(key = "empty") { EmptyMessage(stringResource(R.string.local_empty)) }
                itemsIndexed(list, key = { _, s -> s.id }) { i, song ->
                    SongItemRow(
                        song = song,
                        playing = player.current?.mediaId == song.id,
                        isPlaying = player.isPlaying,
                        download = downloads[song.id] ?: DlState.NONE,
                        showDownload = !LocalIds.isLocal(song.id),
                        onClick = { PlayerOps.playOrToggle(context, coroutines, player, tracks, i, name) },
                        onMore = { Menus.openSong(song) },
                    )
                }
            }
            DraggableScrollbar(state.list)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = Au.type.title, color = Au.colors.text, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp))
}
