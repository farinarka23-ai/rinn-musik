package com.auvalys.music.feature.account

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.webkit.CookieManager
import androidx.room.withTransaction
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.core.feature.SettingsGroup
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.feature.explore.ContentFilter
import com.auvalys.music.ui.components.Chip
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.common.PageTopBar
import com.auvalys.music.ui.screens.common.ShimmerBox
import com.auvalys.music.ui.screens.common.YtIcons
import com.auvalys.music.ui.screens.common.YtLoadBox
import com.auvalys.music.ui.screens.common.YtLoader
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.screens.common.openIfExists
import com.auvalys.music.ui.screens.common.say
import com.auvalys.music.ui.screens.common.thumbsOf
import com.auvalys.music.ui.screens.pages.GridCard
import com.auvalys.music.ui.settings.ActionRow
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.settings.SwitchRow
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.LibraryKind
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object AccountScreens {
    val all: Map<String, FeatureScreen> =
        mapOf(
            YtScreens.SIGN_IN to FeatureScreen { SignInScreen(it) },
            YtScreens.TOKEN_LOGIN to FeatureScreen { TokenLoginScreen(it) },
            YtScreens.ACCOUNT to FeatureScreen { AccountPage(it) },
        )
}

/**
 * The account block of the You tab and Settings (12.2): the YouTube Music tile and the Spotify tile side by side,
 * [underTiles] (the settings hub puts its Auvalys PC row there), and, while signed in, the "Auto-sync with account"
 * switch and "Log out". Other features only call this.
 */
@Composable
fun AccountBlock(scope: ScreenScope, modifier: Modifier = Modifier, underTiles: @Composable () -> Unit = {}) {
    val session by YtSession.state.collectAsState()
    var logout by remember { mutableStateOf(false) }
    val spotify = YtScreens.exists(YtScreens.SPOTIFY)
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(androidx.compose.foundation.layout.IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val s = session
            val open = { scope.open(Route.Feature(if (session != null) YtScreens.ACCOUNT else YtScreens.SIGN_IN)) }
            // the tile title is always the service name; the grey line says who is connected
            com.auvalys.music.ui.components.AccountTile(
                brand = YouTubeRed,
                title = stringResource(R.string.account_youtube_music),
                subtitle =
                    if (s == null) stringResource(R.string.account_pitch)
                    else s.name?.let { stringResource(R.string.account_connected_as, it) } ?: stringResource(R.string.polish_connected),
                pill = stringResource(if (s == null) R.string.account_sign_in else R.string.polish_manage),
                pillIsInk = s == null,
                connected = s != null,
                modifier = Modifier.weight(1f).fillMaxHeight(),
                mark = {
                    if (s == null) YouTubeMusicMark(Modifier.size(44.dp))
                    else com.auvalys.music.ui.components.AvatarWithBadge(s.avatarUrl, s.name ?: s.email) { m -> YouTubeMusicMark(m) }
                },
                onClick = open,
            )
            if (spotify) {
                com.auvalys.music.feature.spotify.SpotifyAccountTile(onClick = { scope.openIfExists(YtScreens.SPOTIFY) }, modifier = Modifier.weight(1f).fillMaxHeight())
            }
        }
        underTiles()
        if (session != null) {
            SettingsSection(stringResource(R.string.parity_group_youtube_music)) {
                SwitchRow(scope.graph.prefs, AccountPrefs.AutoSync, R.string.account_auto_sync, icon = com.auvalys.music.ui.icons.AuIcons.Sync)
                ActionRow(R.string.account_log_out, icon = com.auvalys.music.ui.icons.AuIcons.Logout) { logout = true }
            }
        }
    }
    if (logout) LogoutDialog(scope.graph) { logout = false }
}

/** The YouTube Music brand red of the account tile. */
internal val YouTubeRed = Color(0xFFFF0000)

/** The YouTube Music mark (red disc, white ring, white play triangle), to name the service on its account tile. */
@Composable
internal fun YouTubeMusicMark(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.graphicsLayer(compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen)) {
        val r = size.minDimension / 2f
        val c = center
        drawCircle(YouTubeRed, radius = r, center = c)
        drawCircle(Color.Black, radius = r * 0.62f, center = c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = r * 0.09f), blendMode = androidx.compose.ui.graphics.BlendMode.Clear)
        val path =
            androidx.compose.ui.graphics.Path().apply {
                moveTo(c.x - r * 0.20f, c.y - r * 0.30f)
                lineTo(c.x + r * 0.32f, c.y)
                lineTo(c.x - r * 0.20f, c.y + r * 0.30f)
                close()
            }
        drawPath(path, Color.Black, blendMode = androidx.compose.ui.graphics.BlendMode.Clear)
    }
}

/** Log out (12.4): "Simpan data pustaka?" with "Hapus" then "Simpan"; downloads are always kept. */
@Composable
internal fun LogoutDialog(graph: AppGraph, onDismiss: () -> Unit) {
    // the app scope: the dialog leaves the screen before logging out has finished
    val ui = graph.scope
    com.auvalys.music.ui.settings.AuAlert(
        stringResource(R.string.account_log_out_title),
        stringResource(R.string.account_log_out_question),
        listOf(
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.account_clear)) { ui.launch(Dispatchers.Main) { logOut(graph, clear = true) } },
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.account_keep), main = true) { ui.launch(Dispatchers.Main) { logOut(graph, clear = false) } },
        ),
        onDismiss,
    )
}

internal suspend fun logOut(graph: AppGraph, clear: Boolean) {
    YtSession.clear(graph.app, graph)
    runCatching {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }
    HistoryMerge.reset(graph)
    withContext(Dispatchers.IO) {
        runCatching { Snapshots.of(graph.app).clearAll() }
        if (!clear) return@withContext
        runCatching {
            val db = graph.db
            val d = db.ytAccount()
            db.withTransaction {
                d.wipePlays()
                d.wipeRemovals()
                d.wipeSearches()
                d.wipePlaylistSongs()
                d.wipePlaylistRemotes()
                d.wipePlaylists()
                d.wipeAlbumSongs()
                d.wipeAlbums()
                d.wipeLyrics()
                d.wipeFormats()
                d.wipeRelated()
                d.wipeSpeedDial()
                d.wipePodcasts()
                d.wipeOnlineSongs()
                d.resetPlayCounts()
                d.resetOnlineLibrary()
                d.wipeOrphanRemotes()
                d.resetRemotes()
                d.resetSubscriptions()
                d.wipeArtistsWithoutSongs()
                d.wipeOrphanArtistExtras()
            }
        }.onFailure { android.util.Log.w(TAG, "clearing after log out failed", it) }
    }
    graph.app.say(R.string.account_logged_out)
}

private enum class AccountChip { PLAYLISTS, ALBUMS, ARTISTS, PODCASTS }

/** The Account page (12.2): the account's library on YouTube, fetched live. */
@Composable
private fun AccountPage(scope: ScreenScope) {
    // no screenshot, screen recording or recents picture while this page is on show (security audit SEC-15)
    com.auvalys.music.ui.components.SecureScreen()
    val graph = scope.graph
    var chip by remember { mutableStateOf(AccountChip.PLAYLISTS) }
    var podcastCount by remember { mutableStateOf(0) }
    val gridBig = graph.prefs.state(com.auvalys.music.feature.library.LibraryPrefs.Grid).value == com.auvalys.music.feature.library.GridSize.BIG
    val filter = ContentFilter.current(graph.prefs)
    val loader =
        remember(chip) {
            YtLoader(scope.entry.scope) {
                val yt = graph.youtube
                when (chip) {
                    AccountChip.PLAYLISTS -> yt.library(LibraryKind.PLAYLISTS).items.filter { (it as? Playlist)?.playlistId != "SE" }
                    AccountChip.ALBUMS -> yt.library(LibraryKind.ALBUMS).items
                    AccountChip.ARTISTS -> yt.library(LibraryKind.SUBSCRIPTIONS).items
                    AccountChip.PODCASTS -> {
                        val podcasts = yt.library(LibraryKind.PODCASTS).items
                        podcastCount = podcasts.size
                        podcasts + runCatching { yt.library(LibraryKind.PODCAST_CHANNELS).items }.getOrDefault(emptyList())
                    }
                }
            }
        }
    val session by YtSession.state.collectAsState()
    Column(Modifier.fillMaxSize().background(Au.colors.background)) {
        // the old page: back arrow and "Akun", no actions
        PageTopBar(stringResource(R.string.account_page_title), scope.back)
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val labels = listOf(R.string.account_chip_playlists, R.string.account_chip_albums, R.string.account_chip_artists, R.string.account_chip_podcasts)
            items(AccountChip.entries, key = { it.name }) { c -> Chip(stringResource(labels[c.ordinal]), c == chip) { chip = c } }
        }
        YtLoadBox(loader.state, { loader.reload() }, loading = { ShimmerGrid() }) { items ->
            val shown = remember(items, filter) { filter.apply(items) }
            if (chip == AccountChip.PODCASTS) {
                PodcastTab(scope, items.take(podcastCount), items.drop(podcastCount))
                return@YtLoadBox
            }
            LazyVerticalGrid(
                // the card size follows the library grid-size setting
                columns = GridCells.Adaptive(if (gridBig) 150.dp else 110.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = scope.bottomPadding.calculateBottomPadding() + 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                itemsIndexed(shown, key = { i, it -> it.title + ":" + i }) { _, item: MusicItem ->
                    GridCard(item, onClick = { scope.actions.onOpen(item) }, onLongClick = { ItemMenus.open(item) })
                }
            }
        }
    }
}

/** The old Podcast tab: the two automatic playlists, then "Podcast" and "Saluran" as headed lists of rows. */
@Composable
private fun PodcastTab(scope: ScreenScope, podcasts: List<MusicItem>, channels: List<MusicItem>) {
    androidx.compose.foundation.lazy.LazyColumn(contentPadding = PaddingValues(bottom = scope.bottomPadding.calculateBottomPadding() + 8.dp)) {
        item {
            com.auvalys.music.ui.settings.SettingsRow(stringResource(R.string.account_new_episodes), stringResource(R.string.account_auto_playlist), onClick = {
                scope.open(Route.Feature(YtScreens.EPISODES, mapOf(YtScreens.ARG_ID to "RDPN")))
            })
            com.auvalys.music.ui.settings.SettingsRow(stringResource(R.string.account_episodes_later), stringResource(R.string.account_auto_playlist), onClick = {
                scope.open(Route.Feature(YtScreens.EPISODES, mapOf(YtScreens.ARG_ID to "SE")))
            })
        }
        if (podcasts.isNotEmpty()) {
            item { Text(stringResource(R.string.account_chip_podcasts), style = Au.type.title, color = Au.colors.text, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) }
            items(podcasts.size) { i -> com.auvalys.music.ui.components.ItemRow(podcasts[i], scope.actions) }
        }
        if (channels.isNotEmpty()) {
            item { Text(stringResource(R.string.account_channels), style = Au.type.title, color = Au.colors.text, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) }
            items(channels.size) { i -> com.auvalys.music.ui.components.ItemRow(channels[i], scope.actions) }
        }
    }
}

@Composable
private fun ShimmerGrid() {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        repeat(4) { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { repeat(2) { ShimmerBox(150.dp, 150.dp) } } }
    }
}

/**
 * The history merge card of "Cadangan dan pemulihan" (spec 6.3): "Gabungkan riwayat dari akun" (switch, greyed while
 * signed out) and "Gabungkan sekarang" with its status line and a spinner while running.
 */
@Composable
fun HistoryMergeRows(graph: AppGraph) {
    val session by YtSession.state.collectAsState()
    val status by HistoryMerge.status.collectAsState()
    val lastSuccess by graph.prefs.state(MergePrefs.LastSuccess)
    val lastAdded by graph.prefs.state(MergePrefs.LastAdded)
    val signedIn = session != null
    val running = status is HistoryMerge.Status.Running
    SwitchRow(graph.prefs, AccountPrefs.MergeHistory, R.string.account_merge_history, icon = com.auvalys.music.ui.icons.AuIcons.History, enabled = signedIn)
    val line =
        when {
            !signedIn -> stringResource(R.string.account_merge_sign_in_first)
            running -> stringResource(R.string.account_merge_running)
            status is HistoryMerge.Status.Paused -> stringResource(R.string.account_merge_paused)
            status is HistoryMerge.Status.Failed -> stringResource(R.string.account_merge_failed)
            lastSuccess <= 0 -> stringResource(R.string.account_merge_never)
            else -> stringResource(R.string.account_merge_last, java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(lastSuccess)), lastAdded)
        }
    com.auvalys.music.ui.settings.SettingsRow(
        stringResource(R.string.account_merge_now),
        line,
        com.auvalys.music.ui.icons.AuIcons.Sync,
        enabled = signedIn && !running,
        onClick = {
            graph.scope.launch(Dispatchers.Main) {
                val n = HistoryMerge.run(graph, manual = true)
                if (n != null && n > 0) graph.app.say(graph.app.resources.getQuantityString(R.plurals.account_merged, n, n))
            }
        },
        trailing =
            if (running) ({ com.auvalys.music.ui.components.BrandLoader(size = 20.dp) }) else null,
    )
}
