package com.auvalys.music.feature.playlists

import com.auvalys.music.core.feature.FeatureScreen

/** Screen ids of playlists and collections. */
object PlaylistScreens {
    /** A playlist stored in the app; args: id. */
    const val LOCAL = "playlist"

    /** Liked, Downloaded, Uploaded or Episodes for later; args: kind = liked | downloaded | uploaded | later. */
    const val AUTO = "auto_playlist"

    const val CACHED = "cached"

    const val TOP = "my_top"

    /** A YouTube playlist page (9.3); args: id (YouTube playlist id). */
    const val ONLINE = "online_playlist"

    /** A playlist someone shared with an Auvalys link (FEATURES 44); args: code. Opens without Akun Auvalys. */
    const val SHARED = "shared_playlist"

    fun sharedRoute(code: String): com.auvalys.music.ui.nav.Route = com.auvalys.music.ui.nav.Route.Feature(SHARED, mapOf("code" to code))

    /** Opens a stored playlist the way the library does: the online page for a saved, empty, non-editable list. */
    fun routeFor(p: com.auvalys.music.core.db.PlaylistEntity, storedCount: Int): com.auvalys.music.ui.nav.Route {
        val remote = p.remoteId
        return if (!p.editable && storedCount == 0 && remote != null) {
            com.auvalys.music.ui.nav.Route.Feature(ONLINE, mapOf("id" to remote))
        } else {
            com.auvalys.music.ui.nav.Route.Feature(LOCAL, mapOf("id" to p.id))
        }
    }

    fun all(): Map<String, FeatureScreen> =
        mapOf(
            LOCAL to FeatureScreen { LocalPlaylistScreen(it) },
            AUTO to FeatureScreen { AutoPlaylistScreen(it) },
            CACHED to FeatureScreen { CachedScreen(it) },
            TOP to FeatureScreen { TopScreen(it) },
            ONLINE to FeatureScreen { OnlinePlaylistScreen(it) },
            SHARED to FeatureScreen { SharedPlaylistScreen(it) },
        )
}
