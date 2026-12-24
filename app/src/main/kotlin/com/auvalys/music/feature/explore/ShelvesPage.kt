package com.auvalys.music.feature.explore

import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.ui.screens.BackBar
import com.auvalys.music.ui.screens.common.moreRoute

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.auvalys.music.R
import com.auvalys.music.ui.components.Artwork
import com.auvalys.music.ui.components.ItemActions
import com.auvalys.music.ui.components.LoadBox
import com.auvalys.music.ui.components.PillButton
import com.auvalys.music.ui.components.ShelfHeader
import com.auvalys.music.ui.components.ShelfView
import com.auvalys.music.ui.components.SongRow
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Entry
import com.auvalys.music.ui.nav.Loader
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.YouTubeMusic
import com.auvalys.engine.model.Track
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun ShelvesPage(entry: Entry, route: Route.Shelves, yt: YouTubeMusic, actions: ItemActions, open: (Route) -> Unit, onBack: () -> Unit, bottomPadding: PaddingValues, screen: ScreenScope?) {
    val loader = entry.keep("shelves") { Loader(it) { yt.shelves(route.browseId, route.params) } }
    Box(Modifier.fillMaxSize()) {
        LoadBox(loader.state, loader::reload) { shelves ->
            LazyColumn(contentPadding = bottomPadding, modifier = Modifier.statusBarsPadding().padding(top = 44.dp)) {
                route.title?.let { t -> item { Text(t, style = Au.type.display, color = Au.colors.text, modifier = Modifier.padding(horizontal = 16.dp)) } }
                items(shelves) { s -> ShelfView(s, actions, s.more?.browseId?.let { id -> { open(moreRoute(s, id)) } }) }
            }
        }
        BackBar(onBack)
    }
}
