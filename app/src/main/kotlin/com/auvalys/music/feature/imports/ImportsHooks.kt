package com.auvalys.music.feature.imports

import com.auvalys.music.feature.playlists.PlaylistScreens
import com.auvalys.music.ui.nav.Route

/** Seams the Library feature can set; the defaults work on their own. */
object ImportsHooks {
    /** The page of a local playlist made by an import or by "Save to Library" (the Library's playlist page). */
    @Volatile var localPlaylistRoute: (playlistId: String) -> Route = { Route.Feature(PlaylistScreens.LOCAL, mapOf("id" to it)) }
}
