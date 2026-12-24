package com.auvalys.engine.parse

import com.auvalys.engine.json.at
import com.auvalys.engine.json.items
import com.auvalys.engine.json.num
import com.auvalys.engine.json.runs
import com.auvalys.engine.json.str
import com.auvalys.engine.json.text
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.BrowsePage
import com.auvalys.engine.model.ItemsPage
import com.auvalys.engine.model.Mood
import com.auvalys.engine.model.MoodGroup
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.PodcastPage
import com.auvalys.engine.model.Track
import kotlinx.serialization.json.JsonElement

/** Title of a browse page from whichever header it has. */
internal fun pageTitle(root: JsonElement): String? =
    root.at("header", "musicHeaderRenderer", "title").text()
        ?: root.at("header", "musicImmersiveHeaderRenderer", "title").text()
        ?: root.at("header", "musicVisualHeaderRenderer", "title").text()
        ?: root.at("header", "musicDetailHeaderRenderer", "title").text()
        ?: root.at("contents", "twoColumnBrowseResultsRenderer", "tabs", 0, "tabRenderer", "content", "sectionListRenderer", "contents", 0, "musicResponsiveHeaderRenderer", "title").text()
        ?: root.at("microformat", "microformatDataRenderer", "title").str()

/** The moods and genres page: titled groups of tiles. */
internal fun parseMoods(root: JsonElement): List<MoodGroup> =
    browseSectionList(root).at("contents").items().mapNotNull { section ->
        val grid = section.at("gridRenderer") ?: section.at("musicCarouselShelfRenderer") ?: return@mapNotNull null
        val title =
            grid.at("header", "gridHeaderRenderer", "title").text()
                ?: grid.at("header", "musicCarouselShelfBasicHeaderRenderer", "title").text()
                ?: ""
        val moods =
            grid.at("items").items().ifEmpty { grid.at("contents").items() }.mapNotNull { item ->
                val b = item.at("musicNavigationButtonRenderer") ?: return@mapNotNull null
                val name = b.at("buttonText").text() ?: return@mapNotNull null
                val link = linkOf(b.at("clickCommand")) ?: return@mapNotNull null
                Mood(name, link, b.at("solid", "leftStripeColor").num())
            }
        if (moods.isEmpty()) null else MoodGroup(title, moods)
    }

/** A page of shelves with its title (mood or genre pages, charts, new releases). */
internal fun parseBrowsePage(root: JsonElement): BrowsePage {
    val list = browseSectionList(root)
    return BrowsePage(pageTitle(root), list.at("contents").items().mapNotNull(::shelfOf), continuationOf(list))
}

/** Next page of shelves of a browse page. */
internal fun parseBrowseMore(root: JsonElement): BrowsePage {
    val list = root.at("continuationContents", "sectionListContinuation")
    return BrowsePage(null, list.at("contents").items().mapNotNull(::shelfOf), continuationOf(list))
}

/** The albums of the new-releases page. */
internal fun parseNewReleases(root: JsonElement): List<Album> =
    parseShelves(root).flatMap { it.items }.filterIsInstance<Album>().distinctBy { it.browseId }

/** A flat list page: an artist's "more" page, a library list, a "see all" grid. */
internal fun parseItemsPage(root: JsonElement): ItemsPage {
    val list = browseSectionList(root) ?: root.at("contents", "sectionListRenderer")
    val shelves = list.at("contents").items()
    val items = ArrayList<MusicItem>()
    var token: String? = null
    for (section in shelves) {
        val shelf =
            section.at("gridRenderer") ?: section.at("musicShelfRenderer") ?: section.at("musicPlaylistShelfRenderer")
                ?: section.at("musicCarouselShelfRenderer") ?: continue
        items += shelf.at("items").items().ifEmpty { shelf.at("contents").items() }.mapNotNull(::anyItem)
        token = token ?: continuationOf(shelf)
    }
    return ItemsPage(pageTitle(root), items, token ?: continuationOf(list))
}

/** Next page of an items page, in any continuation shape. */
internal fun parseItemsMore(root: JsonElement): ItemsPage {
    val c = root.at("continuationContents")
    val shelf =
        c.at("gridContinuation") ?: c.at("musicShelfContinuation") ?: c.at("musicPlaylistShelfContinuation")
            ?: c.at("sectionListContinuation")
    if (shelf != null) {
        val raw = shelf.at("items").items().ifEmpty { shelf.at("contents").items() }
        val items =
            raw.flatMap { node ->
                anyItem(node)?.let { listOf(it) } ?: shelfOf(node)?.items ?: emptyList()
            }
        return ItemsPage(null, items, continuationOf(shelf))
    }
    val appended = root.at("onResponseReceivedActions", 0, "appendContinuationItemsAction", "continuationItems").items()
    return ItemsPage(
        null,
        appended.mapNotNull(::anyItem),
        appended.lastOrNull()?.at("continuationItemRenderer", "continuationEndpoint", "continuationCommand", "token").str(),
    )
}

// ---- podcasts -------------------------------------------------------------------------------------------------------

internal fun parsePodcast(root: JsonElement, browseId: String): PodcastPage {
    val header =
        root.at("contents", "twoColumnBrowseResultsRenderer", "tabs", 0, "tabRenderer", "content", "sectionListRenderer", "contents", 0, "musicResponsiveHeaderRenderer")
    val title = header.at("title").text() ?: root.at("microformat", "microformatDataRenderer", "title").str() ?: ""
    val author = readLine(header.at("straplineTextOne").runs()).artists.firstOrNull()
        ?: header.at("straplineTextOne").text()?.let { com.auvalys.engine.model.ArtistRef(it) }
    val thumbs = thumbnailsOf(header).ifEmpty { thumbnailList(root.at("microformat", "microformatDataRenderer", "thumbnail", "thumbnails")) }
    val secondary = root.at("contents", "twoColumnBrowseResultsRenderer", "secondaryContents", "sectionListRenderer")
    val shelf = secondary.at("contents").items().firstNotNullOfOrNull { it.at("musicShelfRenderer") }
    val ref = com.auvalys.engine.model.AlbumRef(title, browseId)
    val episodes =
        shelf.at("contents").items().mapNotNull { anyItem(it) as? Track }.map { e ->
            e.copy(
                isEpisode = true,
                album = e.album ?: ref,
                artists = e.artists.ifEmpty { listOfNotNull(author) },
                thumbnails = e.thumbnails.ifEmpty { thumbs },
            )
        }
    val saved =
        header.at("buttons").items().firstNotNullOfOrNull { b ->
            val t = b.at("toggleButtonRenderer") ?: return@firstNotNullOfOrNull null
            if (t.at("defaultIcon", "iconType").str()?.startsWith("BOOKMARK") == true) t.at("isToggled").toString() == "true" else null
        }
    val subtitle = header.at("subtitle").text() ?: header.at("secondSubtitle").text()
    return PodcastPage(
        podcast =
            Playlist(
                playlistId = browseId,
                title = title,
                author = author,
                thumbnails = thumbs,
                subtitle = subtitle,
                isPodcast = true,
                count = countOf(header.at("secondSubtitle").text()) ?: countOf(subtitle),
            ),
        description = header.at("description", "musicDescriptionShelfRenderer", "description").text(),
        episodes = episodes,
        continuation = continuationOf(shelf),
        saved = saved,
    )
}

/** Next page of a podcast's episodes. */
internal fun parsePodcastMore(root: JsonElement): Pair<List<Track>, String?> {
    val shelf = root.at("continuationContents", "musicShelfContinuation")
    val raw = shelf.at("contents").items()
    val tracks = raw.mapNotNull { anyItem(it) as? Track }.map { it.copy(isEpisode = true) }
    return tracks to continuationOf(shelf)
}

/**
 * The album behind an album playlist ("OLAK5uy_..."): YouTube answers such a list like a playlist whose rows all
 * point to the same album. Charts and other lists also use OLAK ids, but their rows come from many albums.
 */
internal fun albumOfPlaylist(root: JsonElement): String? {
    val tracks = parsePlaylist(root, "").tracks
    if (tracks.isEmpty()) return null
    val ids = tracks.mapNotNull { it.album?.id?.takeIf { id -> id.startsWith("MPREb_") } }
    if (ids.size < tracks.size * 0.8) return null
    val best = ids.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return null
    return best.key.takeIf { best.value >= tracks.size * 0.8 }
}
