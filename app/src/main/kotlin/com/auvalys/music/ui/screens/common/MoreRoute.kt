package com.auvalys.music.ui.screens.common

import com.auvalys.music.ui.nav.Route
import com.auvalys.engine.model.Shelf

/** Where a shelf's "see all" leads: an album or playlist page when it names one, else a page of shelves. */
fun moreRoute(shelf: Shelf, browseId: String): Route =
    when {
        browseId.startsWith("VL") -> Route.Playlist(browseId.removePrefix("VL"))
        browseId.startsWith("MPREb_") -> Route.Album(browseId)
        browseId.startsWith("UC") -> Route.Artist(browseId)
        else -> Route.Shelves(shelf.title, browseId, shelf.more?.params)
    }
