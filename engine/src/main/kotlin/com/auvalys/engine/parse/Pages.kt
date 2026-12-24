package com.auvalys.engine.parse

import com.auvalys.engine.json.at
import com.auvalys.engine.json.findAll
import com.auvalys.engine.json.findFirst
import com.auvalys.engine.json.flag
import com.auvalys.engine.json.items
import com.auvalys.engine.json.num
import com.auvalys.engine.json.runs
import com.auvalys.engine.json.str
import com.auvalys.engine.json.text
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.AlbumPage
import com.auvalys.engine.model.AlbumRef
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.ArtistPage
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.Chip
import com.auvalys.engine.model.Counterpart
import com.auvalys.engine.model.HomePage
import com.auvalys.engine.model.Link
import com.auvalys.engine.model.Lyrics
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.PlaylistPage
import com.auvalys.engine.model.Queue
import com.auvalys.engine.model.SearchPage
import com.auvalys.engine.model.Shelf
import com.auvalys.engine.model.Suggestions
import com.auvalys.engine.model.TimeSegment
import com.auvalys.engine.model.Track
import kotlinx.serialization.json.JsonElement

/** Token of the next page of a shelf or list, in any of the shapes YouTube uses. */
internal fun continuationOf(node: JsonElement?): String? =
    node.at("continuations", 0, "nextContinuationData", "continuation").str()
        ?: node.at("continuations", 0, "nextRadioContinuationData", "continuation").str()
        ?: node.at("contents").items().lastOrNull()
            ?.at("continuationItemRenderer", "continuationEndpoint", "continuationCommand", "token").str()
        ?: node.at("items").items().lastOrNull()
            ?.at("continuationItemRenderer", "continuationEndpoint", "continuationCommand", "token").str()

private fun shelfHeader(shelf: JsonElement?): JsonElement? =
    shelf.at("header", "musicCarouselShelfBasicHeaderRenderer")
        ?: shelf.at("header", "musicImmersiveCarouselShelfBasicHeaderRenderer")

private fun shelfTitle(shelf: JsonElement?): String? = shelfHeader(shelf).at("title").text() ?: shelf.at("title").text()

private fun shelfMore(shelf: JsonElement?): Link? =
    linkOf(shelf.at("header", "musicCarouselShelfBasicHeaderRenderer", "moreContentButton", "buttonRenderer", "navigationEndpoint"))
        ?: linkOf(shelf.at("header", "musicCarouselShelfBasicHeaderRenderer", "title", "runs", 0, "navigationEndpoint"))
        ?: linkOf(shelf.at("bottomEndpoint"))
        ?: linkOf(shelf.at("title", "runs", 0, "navigationEndpoint"))

/** Any shelf kind YouTube Music uses inside a section list. */
internal fun shelfOf(section: JsonElement): Shelf? {
    val shelf =
        section.at("musicCarouselShelfRenderer")
            ?: section.at("musicShelfRenderer")
            ?: section.at("musicPlaylistShelfRenderer")
            ?: section.at("gridRenderer")
            ?: section.at("musicImmersiveCarouselShelfRenderer")
            ?: return null
    val items = shelf.at("contents").items().ifEmpty { shelf.at("items").items() }.mapNotNull(::anyItem)
    if (items.isEmpty()) return null
    val header = shelfHeader(shelf)
    return Shelf(
        title = shelfTitle(shelf) ?: section.at("gridRenderer", "header", "gridHeaderRenderer", "title").text(),
        items = items,
        more = shelfMore(shelf),
        continuation = continuationOf(shelf),
        label = header.at("strapline").text(),
        thumbnails = thumbnailList(header.at("thumbnail", "musicThumbnailRenderer", "thumbnail", "thumbnails")),
    )
}

// ---- search -------------------------------------------------------------------------------------------------------

internal fun parseSearch(root: JsonElement): SearchPage {
    val sections =
        root.at("contents", "tabbedSearchResultsRenderer", "tabs", 0, "tabRenderer", "content", "sectionListRenderer", "contents").items()
    var top: MusicItem? = null
    val shelves = ArrayList<Shelf>()
    // since 2026 the unfiltered search answers one item per itemSectionRenderer, without shelf titles
    val loose = ArrayList<MusicItem>()
    for (section in sections) {
        val card = section.at("musicCardShelfRenderer")
        if (card != null) {
            top = cardItem(card)
            val inside = card.at("contents").items().mapNotNull(::anyItem)
            if (inside.isNotEmpty()) shelves += Shelf(card.at("header", "musicCardShelfHeaderBasicRenderer", "title").text(), inside)
            continue
        }
        val itemSection = section.at("itemSectionRenderer")
        if (itemSection != null) {
            loose += itemSection.at("contents").items().mapNotNull(::anyItem)
            continue
        }
        shelfOf(section)?.let(shelves::add)
    }
    if (loose.isNotEmpty()) shelves += Shelf(null, loose)
    return SearchPage(top, shelves)
}

/** The top result card of a search. */
private fun cardItem(card: JsonElement): MusicItem? {
    val titleRun = card.at("title", "runs", 0)
    val title = card.at("title").text() ?: return null
    val info = readLine(card.at("subtitle").runs())
    val thumbs = thumbnailsOf(card)
    return when (val t = targetOf(titleRun.at("navigationEndpoint")) ?: targetOf(card.at("onTap"))) {
        is Target.Watch ->
            t.videoId?.let {
                Track(
                    videoId = it,
                    title = title,
                    artists = info.artists,
                    album = info.album ?: info.podcast,
                    durationSec = info.durationSec,
                    thumbnails = thumbs,
                    isVideo = t.videoType != null && t.videoType != "MUSIC_VIDEO_TYPE_ATV" && t.videoType != "MUSIC_VIDEO_TYPE_PODCAST_EPISODE",
                    plays = info.plain.firstOrNull { p -> p.any(Char::isDigit) },
                    isEpisode = t.videoType == "MUSIC_VIDEO_TYPE_PODCAST_EPISODE",
                )
            }
        is Target.Browse ->
            when {
                t.isPodcast() -> Playlist(t.browseId, title, info.artists.firstOrNull(), thumbs, isPodcast = true)
                t.isAlbum() -> Album(t.browseId, title, info.artists, info.year, thumbs)
                t.isArtist() -> Artist(t.browseId, title, thumbs, card.at("subtitle").text(), isChannel = t.pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL")
                t.browseId.startsWith("VL") -> Playlist(t.browseId.removePrefix("VL"), title, info.artists.firstOrNull(), thumbs)
                else -> null
            }
        is Target.WatchPlaylist -> Playlist(t.playlistId, title, info.artists.firstOrNull(), thumbs)
        null -> null
    }
}

/** Next page of a filtered search. */
internal fun parseSearchMore(root: JsonElement): Shelf {
    val shelf = root.at("continuationContents", "musicShelfContinuation")
    return Shelf(null, shelf.at("contents").items().mapNotNull(::anyItem), continuation = continuationOf(shelf))
}

internal fun parseSuggestions(root: JsonElement): Suggestions {
    val sections = root.at("contents").items()
    val queries =
        sections.flatMap { s -> s.at("searchSuggestionsSectionRenderer", "contents").items() }
            .mapNotNull { it.at("searchSuggestionRenderer", "suggestion").text() }
    val items =
        sections.flatMap { s -> s.at("searchSuggestionsSectionRenderer", "contents").items() }
            .mapNotNull { it.at("musicResponsiveListItemRenderer")?.let(::responsiveItem) }
    return Suggestions(queries, items)
}

// ---- home, explore, moods -------------------------------------------------------------------------------------------

internal fun browseSectionList(root: JsonElement): JsonElement? =
    root.at("contents", "singleColumnBrowseResultsRenderer", "tabs", 0, "tabRenderer", "content", "sectionListRenderer")
        ?: root.at("contents", "twoColumnBrowseResultsRenderer", "secondaryContents", "sectionListRenderer")

internal fun parseHome(root: JsonElement): HomePage {
    val list = browseSectionList(root)
    val chips =
        list.at("header", "chipCloudRenderer", "chips").items().mapNotNull { c ->
            val chip = c.at("chipCloudChipRenderer")
            val title = chip.at("text").text() ?: return@mapNotNull null
            val link = linkOf(chip.at("navigationEndpoint")) ?: return@mapNotNull null
            Chip(title, link)
        }
    return HomePage(list.at("contents").items().mapNotNull(::shelfOf), chips, continuationOf(list))
}

internal fun parseHomeMore(root: JsonElement): HomePage {
    val list = root.at("continuationContents", "sectionListContinuation")
    return HomePage(list.at("contents").items().mapNotNull(::shelfOf), emptyList(), continuationOf(list))
}

// ---- album --------------------------------------------------------------------------------------------------------

private val OTHER_VERSIONS = listOf("versi lain", "other version")

internal fun parseAlbum(root: JsonElement, browseId: String): AlbumPage {
    val header =
        root.at("contents", "twoColumnBrowseResultsRenderer", "tabs", 0, "tabRenderer", "content", "sectionListRenderer", "contents", 0, "musicResponsiveHeaderRenderer")
    val title = header.at("title").text() ?: root.at("microformat", "microformatDataRenderer", "title").str() ?: ""
    val artists = readLine(header.at("straplineTextOne").runs()).artists.ifEmpty {
        header.at("straplineTextOne").text()?.let { listOf(ArtistRef(it)) } ?: emptyList()
    }
    val sub = readLine(header.at("subtitle").runs())
    val playlistId =
        header.at("buttons").items().firstNotNullOfOrNull { b ->
            b.at("musicPlayButtonRenderer", "playNavigationEndpoint", "watchPlaylistEndpoint", "playlistId").str()
                ?: b.at("musicPlayButtonRenderer", "playNavigationEndpoint", "watchEndpoint", "playlistId").str()
        } ?: root.at("microformat", "microformatDataRenderer", "urlCanonical").str()?.substringAfter("list=", "")?.takeIf { it.isNotEmpty() }
    val album =
        Album(
            browseId = browseId,
            title = title,
            artists = artists,
            year = sub.year,
            thumbnails = thumbnailsOf(header),
            explicit = header.at("subtitleBadge").items().any { it.findFirst("iconType").str() == "MUSIC_EXPLICIT_BADGE" },
            kind = sub.plain.firstOrNull(),
            playlistId = playlistId,
        )
    val secondary = root.at("contents", "twoColumnBrowseResultsRenderer", "secondaryContents", "sectionListRenderer", "contents").items()
    val trackShelf = secondary.firstNotNullOfOrNull { it.at("musicShelfRenderer") }
    val ref = AlbumRef(title, browseId)
    val tracks =
        trackShelf.at("contents").items().mapNotNull { it.at("musicResponsiveListItemRenderer")?.let(::responsiveItem) as? Track }
            .map { t ->
                t.copy(
                    artists = t.artists.ifEmpty { artists },
                    album = t.album ?: ref,
                    thumbnails = t.thumbnails.ifEmpty { album.thumbnails },
                )
            }
    val shelves = secondary.drop(1).mapNotNull(::shelfOf)
    val versions =
        shelves.firstOrNull { s -> OTHER_VERSIONS.any { s.title?.lowercase()?.contains(it) == true } }
            ?.items?.filterIsInstance<Album>()?.filter { it.browseId != browseId }.orEmpty()
    return AlbumPage(
        album = album,
        playlistId = playlistId,
        tracks = tracks,
        description = header.at("description", "musicDescriptionShelfRenderer", "description").text(),
        summary = header.at("secondSubtitle").text(),
        shelves = shelves,
        otherVersions = versions,
    )
}

/** Whether the album or playlist header says it is saved in the account's library (null = it did not say). */
internal fun savedIn(header: JsonElement?): Boolean? =
    header.at("buttons").items().firstNotNullOfOrNull { b ->
        val t = b.at("toggleButtonRenderer") ?: return@firstNotNullOfOrNull null
        val icon = t.at("defaultIcon", "iconType").str().orEmpty()
        if (icon.startsWith("BOOKMARK") || icon.contains("LIBRARY")) t.at("isToggled").flag() else null
    }

// ---- artist -------------------------------------------------------------------------------------------------------

internal fun parseArtist(root: JsonElement, browseId: String): ArtistPage {
    val header =
        root.at("header", "musicImmersiveHeaderRenderer")
            ?: root.at("header", "musicVisualHeaderRenderer")
            ?: root.at("header", "musicHeaderRenderer")
    val name = header.at("title").text() ?: root.at("microformat", "microformatDataRenderer", "title").str() ?: ""
    val button = header.at("subscriptionButton", "subscribeButtonRenderer")
    val subscribersLong = button.at("longSubscriberCountText").text() ?: button.at("subscriberCountText").text()
    val thumbs = thumbnailsOf(header).ifEmpty { thumbnailsOf(header.at("foregroundThumbnail")) }
    val sections = browseSectionList(root).at("contents").items()
    val shelves =
        sections.mapNotNull(::shelfOf).map { s ->
            s.copy(
                items =
                    s.items.map { item ->
                        when (item) {
                            is Track -> if (item.artists.isEmpty()) item.copy(artists = listOf(ArtistRef(name, browseId))) else item
                            is Album -> if (item.artists.isEmpty()) item.copy(artists = listOf(ArtistRef(name, browseId))) else item
                            else -> item
                        }
                    },
            )
        }
    val description =
        header.at("description").text()
            ?: sections.firstNotNullOfOrNull { it.at("musicDescriptionShelfRenderer", "description").text() }
    return ArtistPage(
        artist = Artist(browseId, name, thumbs, subscribersLong),
        description = description,
        shelves = shelves,
        shuffle = linkOf(header.at("playButton", "buttonRenderer", "navigationEndpoint")),
        radio = linkOf(header.at("startRadioButton", "buttonRenderer", "navigationEndpoint")),
        channelId = button.at("channelId").str() ?: browseId.takeIf { it.startsWith("UC") },
        subscribed = button.at("subscribed").flag() ?: false,
        subscribers = button.at("shortSubscriberCountText").text() ?: button.at("subscriberCountText").text(),
        monthlyListeners = header.at("monthlyListenerCount").text(),
    )
}

// ---- playlist -----------------------------------------------------------------------------------------------------

internal fun parsePlaylist(root: JsonElement, playlistId: String): PlaylistPage {
    val headerSection =
        root.at("contents", "twoColumnBrowseResultsRenderer", "tabs", 0, "tabRenderer", "content", "sectionListRenderer", "contents", 0)
    val editableHeader = headerSection.at("musicEditablePlaylistDetailHeaderRenderer")
    val header =
        headerSection.at("musicResponsiveHeaderRenderer")
            ?: editableHeader.at("header", "musicResponsiveHeaderRenderer")
            ?: root.at("header", "musicDetailHeaderRenderer")
    val title = header.at("title").text() ?: root.at("microformat", "microformatDataRenderer", "title").str() ?: ""
    val author = readLine(header.at("straplineTextOne").runs()).artists.firstOrNull()
        ?: header.at("straplineTextOne").text()?.let { ArtistRef(it) }
    val secondary = root.at("contents", "twoColumnBrowseResultsRenderer", "secondaryContents", "sectionListRenderer", "contents").items()
    val shelf = secondary.firstNotNullOfOrNull { it.at("musicPlaylistShelfRenderer") ?: it.at("musicShelfRenderer") }
    val tracks = shelf.at("contents").items().mapNotNull { (anyItem(it) as? Track) }
    val summary = header.at("secondSubtitle").text()
    return PlaylistPage(
        playlist = Playlist(playlistId, title, author, thumbnailsOf(header), header.at("subtitle").text(), count = countOf(summary)),
        description = header.at("description", "musicDescriptionShelfRenderer", "description").text(),
        summary = summary,
        tracks = tracks,
        continuation = continuationOf(shelf) ?: continuationOf(secondary.firstOrNull()),
        editable = editableHeader != null,
        count = countOf(summary) ?: shelf.at("collapsedItemCount").str()?.toIntOrNull(),
    )
}

/** Next page of a playlist: (tracks, next token). */
internal fun parsePlaylistMore(root: JsonElement): Pair<List<Track>, String?> {
    val items =
        root.at("onResponseReceivedActions", 0, "appendContinuationItemsAction", "continuationItems").items().ifEmpty {
            root.at("continuationContents", "musicPlaylistShelfContinuation", "contents").items()
        }.ifEmpty { root.at("continuationContents", "musicShelfContinuation", "contents").items() }
    val tracks = items.mapNotNull { anyItem(it) as? Track }
    val next =
        items.lastOrNull()?.at("continuationItemRenderer", "continuationEndpoint", "continuationCommand", "token").str()
            ?: continuationOf(root.at("continuationContents", "musicPlaylistShelfContinuation"))
            ?: continuationOf(root.at("continuationContents", "musicShelfContinuation"))
    return tracks to next
}

// ---- queue and lyrics -----------------------------------------------------------------------------------------------

internal fun parseQueue(root: JsonElement): Queue {
    val tabs = root.at("contents", "singleColumnMusicWatchNextResultsRenderer", "tabbedRenderer", "watchNextTabbedResultsRenderer", "tabs").items()
    val panel = tabs.firstOrNull().at("tabRenderer", "content", "musicQueueRenderer", "content", "playlistPanelRenderer")
    val items = panel.at("contents").items()
    val tracks = items.mapNotNull { anyItem(it) as? Track }
    val selected = items.indexOfFirst { (it.at("playlistPanelVideoRenderer") ?: it.at("playlistPanelVideoWrapperRenderer", "primaryRenderer", "playlistPanelVideoRenderer")).at("selected")?.toString() == "true" }
    fun tabBrowse(i: Int) = (targetOf(tabs.getOrNull(i).at("tabRenderer", "endpoint")) as? Target.Browse)?.browseId
    val lyricsId = tabs.indices.firstNotNullOfOrNull { i -> tabBrowse(i)?.takeIf { it.startsWith("MPLY") } }
    val relatedId = tabs.indices.firstNotNullOfOrNull { i -> tabBrowse(i)?.takeIf { it.startsWith("MPTR") } }
    return Queue(
        tracks = tracks,
        current = selected.coerceAtLeast(0),
        playlistId = panel.at("playlistId").str(),
        continuation = continuationOf(panel),
        lyricsBrowseId = lyricsId,
        relatedBrowseId = relatedId,
        counterparts = parseCounterparts(items),
    )
}

/**
 * The audio/video pairs of queue entries: each `playlistPanelVideoWrapperRenderer` holds the entry itself
 * (`primaryRenderer`) and its `counterpart` list (`counterpartRenderer` + `segmentMap.segment[]` with
 * primaryVideoStartTimeMilliseconds / counterpartVideoStartTimeMilliseconds / durationMilliseconds).
 */
internal fun parseCounterparts(items: List<JsonElement>): Map<String, Counterpart> {
    val out = LinkedHashMap<String, Counterpart>()
    for (item in items) {
        val wrapper = item.at("playlistPanelVideoWrapperRenderer") ?: continue
        val primary = wrapper.at("primaryRenderer", "playlistPanelVideoRenderer")?.let(::panelTrack) ?: continue
        for (c in wrapper.at("counterpart").items()) {
            val other = c.at("counterpartRenderer", "playlistPanelVideoRenderer")?.let(::panelTrack) ?: continue
            if (other.videoId == primary.videoId) continue
            val segments =
                c.at("segmentMap", "segment").items().mapNotNull { s ->
                    val p = s.at("primaryVideoStartTimeMilliseconds").num() ?: return@mapNotNull null
                    val q = s.at("counterpartVideoStartTimeMilliseconds").num() ?: return@mapNotNull null
                    val d = s.at("durationMilliseconds").num() ?: return@mapNotNull null
                    TimeSegment(p, q, d).takeIf { d > 0 }
                }.sortedBy { it.primaryStartMs }
            out[primary.videoId] = Counterpart(other, segments)
            break
        }
    }
    return out
}

internal fun parseQueueMore(root: JsonElement): Pair<List<Track>, String?> {
    val panel = root.at("continuationContents", "playlistPanelContinuation")
    return panel.at("contents").items().mapNotNull { anyItem(it) as? Track } to continuationOf(panel)
}

internal fun parseLyrics(root: JsonElement): Lyrics? {
    val shelf = root.findAll("musicDescriptionShelfRenderer").firstOrNull() ?: return null
    val text = shelf.at("description").text() ?: return null
    return Lyrics(text, shelf.at("footer").text())
}

/** Shelves of a "related" tab or a "see all" page. */
internal fun parseShelves(root: JsonElement): List<Shelf> {
    val list = browseSectionList(root) ?: root.at("contents", "sectionListRenderer")
    return list.at("contents").items().mapNotNull(::shelfOf)
}
