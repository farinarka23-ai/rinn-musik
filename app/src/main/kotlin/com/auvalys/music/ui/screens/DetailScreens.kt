package com.auvalys.music.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.explore.ShelvesPage
import com.auvalys.music.ui.components.ItemActions
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Entry
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.pages.AlbumPageScreen
import com.auvalys.music.ui.screens.pages.ArtistPageScreen
import com.auvalys.music.ui.screens.pages.PlaylistPageScreen
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.YouTubeMusic
import com.auvalys.engine.model.Track

/*
 * Entry points AppRoot calls for the album, artist, playlist and "see all" routes. The pages themselves live in
 * ui/screens/pages and feature/explore; [screen] gives them the player and navigation (null keeps them working with
 * the plain actions only).
 */

/** Back arrow over the top of a detail page. */
@Composable
fun BackBar(onBack: () -> Unit) {
    Box(Modifier.statusBarsPadding().padding(start = 4.dp, top = 4.dp)) {
        IconButton(onClick = onBack) { Icon(AuIcons.Back, null, tint = Au.colors.text) }
    }
}

@Composable
fun AlbumScreen(entry: Entry, route: Route.Album, yt: YouTubeMusic, actions: ItemActions, onShuffle: (List<Track>) -> Unit, open: (Route) -> Unit, onBack: () -> Unit, bottomPadding: PaddingValues, nowPlaying: String?, screen: ScreenScope? = null) =
    AlbumPageScreen(entry, route, yt, actions, onShuffle, open, onBack, bottomPadding, nowPlaying, screen)

@Composable
fun ArtistScreen(entry: Entry, route: Route.Artist, yt: YouTubeMusic, actions: ItemActions, onRadio: (Track) -> Unit, open: (Route) -> Unit, onBack: () -> Unit, bottomPadding: PaddingValues, screen: ScreenScope? = null) =
    ArtistPageScreen(entry, route, yt, actions, onRadio, open, onBack, bottomPadding, screen)

@Composable
fun PlaylistScreen(entry: Entry, route: Route.Playlist, yt: YouTubeMusic, actions: ItemActions, onShuffle: (List<Track>) -> Unit, onBack: () -> Unit, bottomPadding: PaddingValues, nowPlaying: String?, screen: ScreenScope? = null) =
    PlaylistPageScreen(entry, route, yt, actions, onShuffle, onBack, bottomPadding, nowPlaying, screen)

@Composable
fun ShelvesScreen(entry: Entry, route: Route.Shelves, yt: YouTubeMusic, actions: ItemActions, open: (Route) -> Unit, onBack: () -> Unit, bottomPadding: PaddingValues, screen: ScreenScope? = null) =
    ShelvesPage(entry, route, yt, actions, open, onBack, bottomPadding, screen)

@Composable
fun LibraryScreen() {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text(stringResource(R.string.tab_library), style = Au.type.display, color = Au.colors.text, modifier = Modifier.padding(start = 16.dp, top = 18.dp))
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.coming_soon), style = Au.type.body, color = Au.colors.muted)
        }
    }
}
