package com.auvalys.music.feature.spotify

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.core.feature.SettingsGroup
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.music.feature.library.LibraryExtensions
import com.auvalys.music.ui.nav.Route
import kotlinx.coroutines.flow.StateFlow

/**
 * Spotify (FEATURES.md section 19): sign-in with the user's own Spotify web session, the Spotify library (playlists
 * and Liked Songs) matched to YouTube Music, and saving them as Auvalys playlists. Spotify audio is never played.
 *
 * Ways in for other features:
 * - `Route.Feature(SpotifyFeature.PAGE)`: the Spotify page (connect / connected account).
 * - `Route.Feature(SpotifyFeature.LIBRARY)`: the Spotify library list (Library > Collections > Spotify).
 * - [SpotifyAccountTile] for the account block, [SpotifyCollectionRow] for Library > Collections, [connected].
 */
object SpotifyFeature : Feature {
    override val id: String = "spotify"

    const val PAGE = "spotify"
    const val SIGN_IN = "spotify_signin"
    const val LIBRARY = "spotify_library"
    const val PLAYLIST = "spotify_playlist"

    @Volatile private var _api: SpotifyApi? = null

    /** Set at app start. */
    val api: SpotifyApi get() = _api ?: error("Spotify not started")

    /** A Spotify account is connected (known at start without network). */
    val connected: StateFlow<Boolean> get() = api.session.connected

    override fun onAppStart(context: Context, graph: AppGraph) {
        _api = SpotifyApi(context.applicationContext, graph).also { it.onAccountChange.add { SpotifyMatchCache.clear() } }
        // Library > Collections: "Spotify" first while an account is connected
        LibraryExtensions.collectionsTop = { scope -> SpotifyCollectionRow(onClick = { scope.open(Route.Feature(LIBRARY)) }) }
    }

    override fun settingsPages(): List<SettingsPage> =
        listOf(
            SettingsPage(
                id = PAGE,
                group = SettingsGroup.ACCOUNT,
                title = R.string.spotify_title,
                icon = ConnectIcons.SpotifyLine,
                order = 20,
                rows = listOf(R.string.spotify_title, R.string.spotify_connect_title, R.string.spotify_disconnect),
            ) { s -> SpotifyConnectContent(s.screen, s.screen.bottomPadding) },
        )

    override fun screens(): Map<String, FeatureScreen> =
        buildMap {
            put(PAGE, FeatureScreen { SpotifyConnectScreen(it) })
            putAll(SpotifyScreens.all)
        }
}

internal object SpotifyScreens {
    val all: Map<String, FeatureScreen> =
        mapOf(
            SpotifyFeature.SIGN_IN to FeatureScreen { SpotifyLoginScreen(it) },
            SpotifyFeature.LIBRARY to FeatureScreen { SpotifyLibraryScreen(it) },
            SpotifyFeature.PLAYLIST to FeatureScreen { SpotifyPlaylistScreen(it) },
        )
}
