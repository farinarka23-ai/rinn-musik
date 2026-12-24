package com.auvalys.music.ui.screens.pages

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.podcasts.EpisodesPage
import com.auvalys.music.feature.podcasts.PodcastPage
import com.auvalys.music.ui.components.ItemActions
import com.auvalys.music.ui.nav.Entry
import com.auvalys.music.ui.nav.Route
import com.auvalys.engine.YouTubeMusic
import com.auvalys.engine.model.Track

/*
 * The three entry points ui/screens/DetailScreens.kt calls. Podcast ids ("MPSP...") can arrive through the album and
 * playlist routes (episode "album" links, saved shows); "RDPN" and "SE" are YouTube's episode lists.
 */

@Composable
fun AlbumPageScreen(entry: Entry, route: Route.Album, yt: YouTubeMusic, actions: ItemActions, onShuffle: (List<Track>) -> Unit, open: (Route) -> Unit, onBack: () -> Unit, bottomPadding: PaddingValues, nowPlaying: String?, screen: ScreenScope?) {
    if (route.browseId.startsWith("MPSP")) {
        PodcastPage(entry, route.browseId, actions, open, onBack, bottomPadding, screen)
    } else {
        AlbumPage(entry, route.browseId, actions, onShuffle, open, onBack, bottomPadding, nowPlaying, screen)
    }
}

@Composable
fun ArtistPageScreen(entry: Entry, route: Route.Artist, yt: YouTubeMusic, actions: ItemActions, onRadio: (Track) -> Unit, open: (Route) -> Unit, onBack: () -> Unit, bottomPadding: PaddingValues, screen: ScreenScope?) =
    ArtistPageView(entry, route.browseId, actions, open, onBack, bottomPadding, screen)

@Composable
fun PlaylistPageScreen(entry: Entry, route: Route.Playlist, yt: YouTubeMusic, actions: ItemActions, onShuffle: (List<Track>) -> Unit, onBack: () -> Unit, bottomPadding: PaddingValues, nowPlaying: String?, screen: ScreenScope?) {
    val id = route.playlistId.removePrefix("VL")
    when {
        id.startsWith("MPSP") -> PodcastPage(entry, id, actions, { screen?.open?.invoke(it) }, onBack, bottomPadding, screen)
        id == "RDPN" || id == "SE" -> EpisodesPage(entry, id, actions, onBack, bottomPadding, screen)
        else -> OnlinePlaylistPage(entry, id, actions, onShuffle, onBack, bottomPadding, nowPlaying, screen)
    }
}
