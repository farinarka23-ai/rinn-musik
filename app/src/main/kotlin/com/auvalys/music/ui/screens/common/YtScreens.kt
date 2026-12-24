package com.auvalys.music.ui.screens.common

import com.auvalys.music.core.feature.Features
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.ui.nav.Route

/**
 * Ids of the screens of the YouTube area, opened with `Route.Feature(id, args)`. Album, artist and online playlist
 * pages keep their own routes (`Route.Album`, `Route.Artist`, `Route.Playlist`).
 */
object YtScreens {
    // You tab and listening data (feature/you)
    const val YOU = "you"
    const val HISTORY = "you.history"
    const val STATS = "you.stats"
    const val RECAP = "you.recap"
    const val RECAP_STORY = "you.recap.story"
    const val FLAMES = "you.flames"

    // account (feature/account); SIGN_IN takes ARG_MODE = MODE_SWITCH to switch channel
    const val SIGN_IN = "account.signin"
    const val TOKEN_LOGIN = "account.token"
    const val ACCOUNT = "account.page"

    // explore (feature/explore); BROWSE and PLAIN_BROWSE take ARG_ID, ARG_PARAMS, ARG_TITLE
    const val MOODS = "explore.moods"
    const val BROWSE = "explore.browse"
    const val PLAIN_BROWSE = "explore.plain"
    const val CHARTS = "explore.charts"
    const val NEW_RELEASES = "explore.new"

    /** Online search results for ARG_QUERY, as a page of its own (links, recognition results). */
    const val SEARCH_RESULTS = "search.results"

    // pages (ui/screens/pages); ARTIST_ITEMS takes ARG_ID, ARG_PARAMS, ARG_TITLE; the others ARG_ID (artist id)
    const val ARTIST_ITEMS = "artist.items"
    const val ARTIST_SONGS = "artist.songs"
    const val ARTIST_ALBUMS = "artist.albums"

    /** A podcast show (ARG_ID = "MPSP..." id); also reached through Route.Playlist / Route.Album with an MPSP id. */
    const val PODCAST = "podcasts.show"

    /** "New episodes" and "Episodes for later" lists (ARG_ID = "RDPN" or "SE"). */
    const val EPISODES = "podcasts.episodes"

    // screens of other features (best known ids; rows that lead there hide themselves when the id is not registered)
    const val RECOGNITION = "recognition"
    const val EQUALIZER = "equalizer"
    const val SPOTIFY = "spotify"
    const val ABOUT = "about"

    const val ARG_ID = "id"
    const val ARG_PARAMS = "params"
    const val ARG_TITLE = "title"
    const val ARG_QUERY = "q"
    const val ARG_MODE = "mode"
    const val MODE_SWITCH = "switch"

    fun exists(id: String): Boolean = Features.screen(id) != null

    fun browse(browseId: String, params: String?, title: String?): Route.Feature =
        Route.Feature(
            if (params != null) BROWSE else PLAIN_BROWSE,
            buildMap {
                put(ARG_ID, browseId)
                params?.let { put(ARG_PARAMS, it) }
                title?.let { put(ARG_TITLE, it) }
            },
        )

    fun podcast(id: String): Route.Feature = Route.Feature(PODCAST, mapOf(ARG_ID to id))

    fun search(query: String): Route.Feature = Route.Feature(SEARCH_RESULTS, mapOf(ARG_QUERY to query))

}

/** Opens a screen of another feature when it exists; returns false when it does not. */
fun ScreenScope.openIfExists(id: String, args: Map<String, String> = emptyMap()): Boolean {
    if (!YtScreens.exists(id)) return false
    open(Route.Feature(id, args))
    return true
}
