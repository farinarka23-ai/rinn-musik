package com.auvalys.music.ui.screens.start

import android.net.Uri
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.screens.common.problemText
import com.auvalys.music.ui.screens.common.say
import com.auvalys.music.R
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.SearchFilter
import com.auvalys.engine.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What a YouTube or YouTube Music address (or a bare video id) leads to. */
sealed interface LinkTarget {
    /** Play a video at once with YouTube's up-next ([playlistId] = inside that list). */
    data class Video(val videoId: String, val playlistId: String?) : LinkTarget

    /** Open a list's page (album page for album lists). */
    data class ListPage(val playlistId: String) : LinkTarget

    /** Play a list from its first item (a watch link with a list and no video). */
    data class PlayList(val playlistId: String) : LinkTarget

    data class Browse(val browseId: String) : LinkTarget

    data class Channel(val channelId: String) : LinkTarget

    data class Search(val query: String) : LinkTarget

    /** A name or handle address (/c/NAME, /user/NAME, /@handle) YouTube has to resolve. */
    data class Resolve(val url: String) : LinkTarget

    /** A list link without a usable id. */
    data object Unavailable : LinkTarget
}

object YtLinks {
    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val LINK_IN_TEXT = Regex("""(?:https?://|vnd\.youtube(?:\.launch)?:)\S+|(?:www\.|m\.|music\.)?(?:youtube\.com|youtu\.be)/\S+""", RegexOption.IGNORE_CASE)
    private val HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be")

    /** The first YouTube address inside shared text, or null. */
    fun findIn(text: String): String? = LINK_IN_TEXT.findAll(text).map { it.value.trimEnd('.', ',', ')', '!', '?') }.firstOrNull { parse(it, allowBareId = false) != null }

    /** Reads [raw]; [allowBareId] accepts an 11-character video id on its own (the search field). */
    fun parse(raw: String, allowBareId: Boolean = true): LinkTarget? {
        val text = raw.trim()
        if (text.isEmpty() || text.contains(' ')) return null
        if (allowBareId && VIDEO_ID.matches(text)) return LinkTarget.Video(text, null)
        val lower = text.lowercase()
        if (lower.startsWith("vnd.youtube")) {
            val id = text.substringAfter(':').removePrefix("//").substringBefore('?').substringBefore('&')
            return if (VIDEO_ID.matches(id)) LinkTarget.Video(id, null) else null
        }
        val uri = runCatching { Uri.parse(if (lower.startsWith("http")) text else "https://$text") }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host !in HOSTS) return null
        val segments = uri.pathSegments.orEmpty()
        val list = uri.getQueryParameter("list")?.takeIf { it.isNotBlank() && it != "null" }
        if (host == "youtu.be") {
            val id = segments.firstOrNull() ?: return null
            return if (VIDEO_ID.matches(id)) LinkTarget.Video(id, list) else null
        }
        val first = segments.firstOrNull().orEmpty()
        return when {
            first == "watch" -> {
                val v = uri.getQueryParameter("v")
                when {
                    v != null && VIDEO_ID.matches(v) -> LinkTarget.Video(v, list)
                    list != null -> LinkTarget.PlayList(list)
                    else -> null
                }
            }
            first in setOf("shorts", "embed", "v", "live") -> segments.getOrNull(1)?.takeIf { VIDEO_ID.matches(it) }?.let { LinkTarget.Video(it, list) }
            first == "playlist" -> if (list != null) LinkTarget.ListPage(list) else LinkTarget.Unavailable
            first == "browse" -> segments.getOrNull(1)?.let { LinkTarget.Browse(it) }
            first == "channel" -> segments.getOrNull(1)?.let { LinkTarget.Channel(it) }
            first == "search" || first == "results" ->
                (uri.getQueryParameter("q") ?: uri.getQueryParameter("search_query"))?.takeIf { it.isNotBlank() }?.let { LinkTarget.Search(it) }
            first == "c" || first == "user" || first.startsWith("@") -> LinkTarget.Resolve("https://www.youtube.com${uri.path}")
            else -> null
        }
    }

    /** Opens or plays [target]; failures become a short message. */
    fun open(target: LinkTarget, scope: ScreenScope) {
        val context = scope.graph.app
        val yt = scope.graph.youtube
        when (target) {
            is LinkTarget.Video ->
                scope.graph.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    try {
                        val q = yt.queue(target.videoId, target.playlistId)
                        if (q.tracks.isEmpty()) scope.player.playWithRadio(Track(target.videoId, "")) else scope.player.playList(q.tracks, q.current)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        scope.player.playWithRadio(Track(target.videoId, ""))
                    }
                }
            is LinkTarget.PlayList ->
                scope.graph.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    try {
                        val q = yt.queue(null, target.playlistId)
                        if (q.tracks.isNotEmpty()) scope.player.playList(q.tracks, 0) else context.say(R.string.start_list_unavailable)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        context.say(context.problemText(e))
                    }
                }
            is LinkTarget.ListPage -> openList(target.playlistId, scope)
            is LinkTarget.Browse -> scope.open(routeForBrowse(target.browseId))
            is LinkTarget.Channel -> scope.open(Route.Artist(target.channelId))
            is LinkTarget.Search -> scope.open(YtScreens.search(target.query))
            is LinkTarget.Resolve ->
                scope.graph.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    try {
                        val link = yt.resolveUrl(target.url)
                        val id = link?.browseId
                        if (id != null) {
                            scope.open(routeForBrowse(id))
                        } else {
                            // a handle YouTube Music cannot resolve: look the name up as an artist
                            val name = target.url.substringAfterLast('/').removePrefix("@")
                            val artist = withTimeoutOrNull(4000) {
                                yt.search(name, SearchFilter.ARTISTS, withLogin = false).shelves.flatMap { it.items }.filterIsInstance<Artist>().firstOrNull()
                            }
                            if (artist != null) scope.open(Route.Artist(artist.browseId)) else context.say(R.string.start_link_unknown)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        context.say(context.problemText(e))
                    }
                }
            LinkTarget.Unavailable -> context.say(R.string.start_list_unavailable)
        }
    }

    /** Album lists ("OLAK5uy_...") open their album page when every song is from one album, else the list page. */
    fun openList(playlistId: String, scope: ScreenScope) {
        val id = playlistId.removePrefix("VL")
        if (!id.startsWith("OLAK5uy_")) {
            scope.open(Route.Playlist(id))
            return
        }
        scope.graph.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            val album = runCatching { scope.graph.youtube.albumIdOf(id) }.getOrNull()
            scope.open(if (album != null) Route.Album(album) else Route.Playlist(id))
        }
    }

    fun routeForBrowse(id: String): Route =
        when {
            id.startsWith("MPREb_") || id.startsWith("FEmusic_library_privately_owned_release") -> Route.Album(id)
            id.startsWith("MPSP") -> YtScreens.podcast(id)
            id.startsWith("VL") -> Route.Playlist(id.removePrefix("VL"))
            id.startsWith("UC") || id.startsWith("FEmusic_library_privately_owned_artist") -> Route.Artist(id)
            else -> YtScreens.browse(id, null, null)
        }
}
