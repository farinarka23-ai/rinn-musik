package com.auvalys.engine.parse

import com.auvalys.engine.json.at
import com.auvalys.engine.json.findAll
import com.auvalys.engine.json.findFirst
import com.auvalys.engine.json.items
import com.auvalys.engine.json.num
import com.auvalys.engine.json.runs
import com.auvalys.engine.json.str
import com.auvalys.engine.json.text
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.AlbumRef
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.Link
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Thumbnail
import com.auvalys.engine.model.Track
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Where a link in a YouTube answer leads. */
internal sealed interface Target {
    data class Watch(val videoId: String?, val playlistId: String?, val videoType: String?, val params: String?) : Target

    data class Browse(val browseId: String, val pageType: String?, val params: String?) : Target

    data class WatchPlaylist(val playlistId: String, val params: String?) : Target
}

internal fun targetOf(endpoint: JsonElement?): Target? {
    if (endpoint == null) return null
    endpoint.at("watchEndpoint")?.let { w ->
        return Target.Watch(
            videoId = w.at("videoId").str(),
            playlistId = w.at("playlistId").str(),
            videoType = w.at("watchEndpointMusicSupportedConfigs", "watchEndpointMusicConfig", "musicVideoType").str(),
            params = w.at("params").str(),
        )
    }
    endpoint.at("browseEndpoint")?.let { b ->
        val id = b.at("browseId").str() ?: return null
        return Target.Browse(
            browseId = id,
            pageType = b.at("browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig", "pageType").str(),
            params = b.at("params").str(),
        )
    }
    endpoint.at("watchPlaylistEndpoint")?.let { w ->
        val id = w.at("playlistId").str() ?: return null
        return Target.WatchPlaylist(id, w.at("params").str())
    }
    return null
}

internal fun linkOf(endpoint: JsonElement?): Link? =
    when (val t = targetOf(endpoint)) {
        is Target.Watch -> Link(videoId = t.videoId, playlistId = t.playlistId, params = t.params)
        is Target.Browse -> Link(browseId = t.browseId, params = t.params, pageType = t.pageType)
        is Target.WatchPlaylist -> Link(playlistId = t.playlistId, params = t.params)
        null -> null
    }

private const val PAGE_ARTIST = "MUSIC_PAGE_TYPE_ARTIST"
private const val PAGE_CHANNEL = "MUSIC_PAGE_TYPE_USER_CHANNEL"
private const val PAGE_LIBRARY_ARTIST = "MUSIC_PAGE_TYPE_LIBRARY_ARTIST"
private const val PAGE_ALBUM = "MUSIC_PAGE_TYPE_ALBUM"
private const val PAGE_PLAYLIST = "MUSIC_PAGE_TYPE_PLAYLIST"
private const val PAGE_AUDIOBOOK = "MUSIC_PAGE_TYPE_AUDIOBOOK"
private const val PAGE_PODCAST = "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE"
private const val PAGE_EPISODE = "MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE"
private const val VIDEO_ATV = "MUSIC_VIDEO_TYPE_ATV"
private const val VIDEO_EPISODE = "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"
private const val VIDEO_UPLOAD = "MUSIC_VIDEO_TYPE_PRIVATELY_OWNED_TRACK"

internal fun Target.Browse.isArtist() =
    pageType == PAGE_ARTIST || pageType == PAGE_CHANNEL || pageType == PAGE_LIBRARY_ARTIST ||
        (pageType == null && browseId.startsWith("UC")) || browseId.startsWith("FEmusic_library_privately_owned_artist")

internal fun Target.Browse.isAlbum() =
    pageType == PAGE_ALBUM || pageType == PAGE_AUDIOBOOK || (pageType == null && browseId.startsWith("MPREb_")) ||
        browseId.startsWith("FEmusic_library_privately_owned_release")

internal fun Target.Browse.isPlaylist() = pageType == PAGE_PLAYLIST || (pageType == null && browseId.startsWith("VL"))

internal fun Target.Browse.isPodcast() = pageType == PAGE_PODCAST || browseId.startsWith("MPSP")

internal fun Target.Browse.isEpisodePage() = pageType == PAGE_EPISODE || browseId.startsWith("MPED")

/** A song is a video when YouTube marks it as one; songs ("ATV"), uploads and episodes are not. */
private fun videoTypeIsVideo(type: String?) = type != null && type != VIDEO_ATV && type != VIDEO_EPISODE && type != VIDEO_UPLOAD

/** Every thumbnail list below [node] (first match), in the order YouTube sent them. */
internal fun thumbnailsOf(node: JsonElement?): List<Thumbnail> {
    val list =
        node.at("thumbnail", "musicThumbnailRenderer", "thumbnail", "thumbnails")
            ?: node.at("thumbnailRenderer", "musicThumbnailRenderer", "thumbnail", "thumbnails")
            ?: node.at("thumbnail", "thumbnails")
            ?: node.at("thumbnail", "croppedSquareThumbnailRenderer", "thumbnail", "thumbnails")
            ?: node.at("thumbnailRenderer", "croppedSquareThumbnailRenderer", "thumbnail", "thumbnails")
            ?: node.findFirst("thumbnails")
    return thumbnailList(list)
}

internal fun thumbnailList(list: JsonElement?): List<Thumbnail> =
    list.items().mapNotNull { t ->
        val url = t.at("url").str() ?: return@mapNotNull null
        Thumbnail(url = if (url.startsWith("//")) "https:$url" else url, width = t.at("width").num()?.toInt() ?: 0, height = t.at("height").num()?.toInt() ?: 0)
    }

private val DURATION = Regex("""^\d{1,2}[:.]\d{2}(?:[:.]\d{2})?$""")
private val YEAR = Regex("""^(19|20)\d{2}$""")

/** "4.02", "4:02", "1:02:03" in seconds; null when [s] is not a duration. */
internal fun durationSeconds(s: String?): Int? {
    val t = s?.trim() ?: return null
    if (!DURATION.matches(t)) return null
    return t.split(':', '.').fold(0) { acc, part -> acc * 60 + part.toInt() }
}

private val WORD_DURATION = Regex("""(\d+)\s*(jam|j|hr|hrs|hour|hours|h|mnt|menit|min|mins|minute|minutes|m|dtk|detik|sec|secs|second|seconds|s)\b""", RegexOption.IGNORE_CASE)

/** Spelled-out lengths of episodes: "32 mnt", "1 jam 5 mnt", "1 hr 5 min"; null when nothing matched. */
internal fun wordDurationSeconds(s: String?): Int? {
    if (s.isNullOrBlank()) return null
    var total = 0
    var any = false
    for (m in WORD_DURATION.findAll(s)) {
        val n = m.groupValues[1].toIntOrNull() ?: continue
        val unit = m.groupValues[2].lowercase()
        total +=
            when {
                unit.startsWith("j") || unit.startsWith("h") -> n * 3600
                unit.startsWith("d") || unit.startsWith("s") -> n
                else -> n * 60
            }
        any = true
    }
    return if (any) total else null
}

/** Type words YouTube puts in front of a result ("Lagu • Tulus"); never artist names. */
private val TYPE_WORDS =
    setOf(
        "lagu", "song", "video", "album", "single", "ep", "artis", "artist", "playlist", "episode", "episod", "podcast",
        "profil", "profile", "audiobook", "buku audio", "acara", "show",
    )

private fun looksLikeStats(s: String) = s.any(Char::isDigit)

/** What the runs of a subtitle line say, after splitting it at " • ". */
internal class LineInfo(
    val artists: List<ArtistRef>,
    val album: AlbumRef?,
    val durationSec: Int?,
    val year: Int?,
    /** Segments that are neither links, durations nor years ("Album", "332 jt pemutaran"). */
    val plain: List<String>,
    /** A linked podcast show (episodes), as an album reference with an "MPSP" id. */
    val podcast: AlbumRef? = null,
)

internal fun readLine(runs: List<JsonObject>): LineInfo {
    val segments = ArrayList<MutableList<JsonObject>>()
    var current = ArrayList<JsonObject>()
    for (r in runs) {
        val t = r.at("text").str().orEmpty()
        if (t.trim() == "•") {
            if (current.isNotEmpty()) segments += current
            current = ArrayList()
        } else {
            current += r
        }
    }
    if (current.isNotEmpty()) segments += current

    val artists = ArrayList<ArtistRef>()
    var album: AlbumRef? = null
    var podcast: AlbumRef? = null
    var duration: Int? = null
    var year: Int? = null
    val plain = ArrayList<String>()
    for (seg in segments) {
        val segText = seg.joinToString("") { it.at("text").str().orEmpty() }.trim()
        val linked = seg.mapNotNull { r -> (targetOf(r.at("navigationEndpoint")) as? Target.Browse)?.let { r to it } }
        when {
            linked.any { it.second.isArtist() } ->
                for ((r, t) in linked) if (t.isArtist()) artists += ArtistRef(r.at("text").str().orEmpty().trim(), t.browseId)
            linked.any { it.second.isAlbum() } -> {
                val (r, t) = linked.first { it.second.isAlbum() }
                album = AlbumRef(r.at("text").str().orEmpty().trim(), t.browseId)
            }
            linked.any { it.second.isPodcast() } -> {
                val (r, t) = linked.first { it.second.isPodcast() }
                podcast = AlbumRef(cleanShowName(r.at("text").str().orEmpty()), t.browseId)
            }
            durationSeconds(segText) != null -> duration = durationSeconds(segText)
            YEAR.matches(segText) -> year = segText.toInt()
            segText.isNotEmpty() -> plain += segText
        }
    }
    return LineInfo(artists, album, duration, year, plain, podcast)
}

/** "Podcast  Raditya Dika" (type word in front of the show's name) becomes "Raditya Dika". */
private fun cleanShowName(s: String): String {
    val t = s.trim()
    val first = t.substringBefore(' ')
    return if (first.lowercase() in TYPE_WORDS && t.length > first.length) t.substring(first.length).trim() else t
}

/** Artist names from a plain segment like "Tulus & Bunga Citra Lestari" when YouTube gave no links. */
private fun guessArtists(info: LineInfo): List<ArtistRef> {
    val candidate = info.plain.firstOrNull { it.lowercase() !in TYPE_WORDS && !looksLikeStats(it) } ?: return emptyList()
    return listOf(ArtistRef(candidate))
}

private fun explicitOf(node: JsonElement?): Boolean =
    node.at("badges").items().any { it.at("musicInlineBadgeRenderer", "icon", "iconType").str() == "MUSIC_EXPLICIT_BADGE" } ||
        node.at("subtitleBadges").items().any { it.at("musicInlineBadgeRenderer", "icon", "iconType").str() == "MUSIC_EXPLICIT_BADGE" }

/** Tokens hidden in an item's menu (signed in only). */
internal class MenuTokens(
    val libraryAdd: String? = null,
    val libraryRemove: String? = null,
    val historyRemove: String? = null,
    val uploadEntityId: String? = null,
)

private fun feedbackToken(endpoint: JsonElement?): String? = endpoint.at("feedbackEndpoint", "feedbackToken").str()

internal fun menuTokens(node: JsonElement?): MenuTokens {
    val items = node.at("menu", "menuRenderer", "items").items()
    if (items.isEmpty()) return MenuTokens()
    var add: String? = null
    var remove: String? = null
    var history: String? = null
    var entity: String? = null
    for (item in items) {
        item.at("toggleMenuServiceItemRenderer")?.let { t ->
            val icon = t.at("defaultIcon", "iconType").str().orEmpty()
            val def = feedbackToken(t.at("defaultServiceEndpoint"))
            val toggled = feedbackToken(t.at("toggledServiceEndpoint"))
            if (def != null || toggled != null) {
                when {
                    icon.contains("LIBRARY_ADD") || icon == "BOOKMARK_BORDER" -> {
                        add = def
                        remove = toggled
                    }
                    icon.contains("LIBRARY_SAVED") || icon.contains("LIBRARY_REMOVE") || icon == "BOOKMARK" -> {
                        remove = def
                        add = toggled
                    }
                }
            }
        }
        item.at("menuServiceItemRenderer")?.let { s ->
            val icon = s.at("icon", "iconType").str().orEmpty()
            val token = feedbackToken(s.at("serviceEndpoint"))
            if (token != null && (icon == "DELETE" || icon.contains("REMOVE_FROM_HISTORY"))) history = token
        }
        if (entity == null) {
            item.findAll("musicDeletePrivatelyOwnedEntityCommand").firstOrNull()?.let { c -> entity = c.at("entityId").str() }
        }
    }
    return MenuTokens(add, remove, history, entity)
}

private fun Track.withTokens(t: MenuTokens): Track =
    if (t.libraryAdd == null && t.libraryRemove == null && t.historyRemove == null && t.uploadEntityId == null) {
        this
    } else {
        copy(libraryAddToken = t.libraryAdd, libraryRemoveToken = t.libraryRemove, historyRemoveToken = t.historyRemove, uploadEntityId = t.uploadEntityId)
    }

private val COUNT = Regex("""(\d[\d.,]*)\s*(lagu|songs?|episode|episod|video|tracks?)""", RegexOption.IGNORE_CASE)

/** "12 lagu", "1.234 songs", "40 episode" -> the number. */
internal fun countOf(s: String?): Int? =
    s?.let { COUNT.find(it) }?.groupValues?.get(1)?.replace(".", "")?.replace(",", "")?.toIntOrNull()

/** A row (`musicResponsiveListItemRenderer`) as a song, album, artist or playlist. */
internal fun responsiveItem(r: JsonElement): MusicItem? {
    val columns = r.at("flexColumns").items().map { it.at("musicResponsiveListItemFlexColumnRenderer", "text") }
    val fixed = r.at("fixedColumns").items().map { it.at("musicResponsiveListItemFixedColumnRenderer", "text") }
    val titleRuns = columns.firstOrNull().runs()
    val title = columns.firstOrNull().text()?.trim() ?: return null
    val detailRuns = columns.drop(1).flatMapIndexed { i, c -> (if (i > 0) listOf(SEPARATOR) else emptyList()) + c.runs() } +
        fixed.flatMap { listOf(SEPARATOR) + it.runs() }
    val info = readLine(detailRuns)
    val thumbs = thumbnailsOf(r)
    val overlayWatch = targetOf(r.at("overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer", "playNavigationEndpoint")) as? Target.Watch

    val videoId =
        r.at("playlistItemData", "videoId").str()
            ?: (titleRuns.firstNotNullOfOrNull { targetOf(it.at("navigationEndpoint")) as? Target.Watch })?.videoId
            ?: overlayWatch?.videoId
    val self = targetOf(r.at("navigationEndpoint")) ?: titleRuns.firstNotNullOfOrNull { targetOf(it.at("navigationEndpoint")) as? Target.Browse }

    if (videoId != null && (self !is Target.Browse || self.isEpisodePage())) {
        val watch = titleRuns.firstNotNullOfOrNull { targetOf(it.at("navigationEndpoint")) as? Target.Watch } ?: overlayWatch
        val episode = watch?.videoType == VIDEO_EPISODE || overlayWatch?.videoType == VIDEO_EPISODE || (self as? Target.Browse)?.isEpisodePage() == true
        return Track(
            videoId = videoId,
            title = title,
            artists = info.artists.ifEmpty { if (episode) emptyList() else guessArtists(info) },
            album = info.album ?: info.podcast,
            durationSec = info.durationSec,
            thumbnails = thumbs,
            explicit = explicitOf(r),
            isVideo = videoTypeIsVideo(watch?.videoType),
            setVideoId = r.at("playlistItemData", "playlistSetVideoId").str(),
            plays = info.plain.firstOrNull { looksLikeStats(it) && !episode },
            isEpisode = episode,
            published = if (episode) info.plain.firstOrNull() else null,
        ).withTokens(menuTokens(r))
    }
    val browse = self as? Target.Browse ?: return null
    return when {
        browse.isPodcast() ->
            Playlist(
                playlistId = browse.browseId,
                title = title,
                author = info.artists.firstOrNull() ?: guessArtists(info).firstOrNull(),
                thumbnails = thumbs,
                subtitle = info.plain.lastOrNull(),
                isPodcast = true,
            )
        browse.isAlbum() ->
            Album(
                browseId = browse.browseId,
                title = title,
                artists = info.artists.ifEmpty { guessArtists(info) },
                year = info.year,
                thumbnails = thumbs,
                explicit = explicitOf(r),
                kind = info.plain.firstOrNull { it.lowercase() in TYPE_WORDS },
                playlistId = (overlayWatch?.playlistId ?: (targetOf(r.at("overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer", "playNavigationEndpoint")) as? Target.WatchPlaylist)?.playlistId),
            )
        browse.isArtist() ->
            Artist(
                browseId = browse.browseId,
                title = title,
                thumbnails = thumbs,
                subtitle = info.plain.firstOrNull { looksLikeStats(it) },
                isChannel = browse.pageType == PAGE_CHANNEL,
            )
        browse.isPlaylist() ->
            Playlist(
                playlistId = browse.browseId.removePrefix("VL"),
                title = title,
                author = info.artists.firstOrNull() ?: guessArtists(info).firstOrNull(),
                thumbnails = thumbs,
                subtitle = info.plain.lastOrNull(),
                count = info.plain.firstNotNullOfOrNull(::countOf),
            )
        else -> null
    }
}

private val SEPARATOR = JsonObject(mapOf("text" to kotlinx.serialization.json.JsonPrimitive(" • ")))

/** A card (`musicTwoRowItemRenderer`) of a carousel. */
internal fun twoRowItem(r: JsonElement): MusicItem? {
    val title = r.at("title").text()?.trim() ?: return null
    val info = readLine(r.at("subtitle").runs())
    val thumbs = thumbnailsOf(r)
    val self = targetOf(r.at("navigationEndpoint")) ?: r.at("title").runs().firstNotNullOfOrNull { targetOf(it.at("navigationEndpoint")) }
    val play = targetOf(r.at("thumbnailOverlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer", "playNavigationEndpoint"))
    return when (self) {
        is Target.Watch -> {
            val id = self.videoId ?: return null
            val episode = self.videoType == VIDEO_EPISODE
            Track(
                videoId = id,
                title = title,
                artists = info.artists.ifEmpty { if (episode) emptyList() else guessArtists(info) },
                album = info.album ?: info.podcast,
                durationSec = info.durationSec,
                thumbnails = thumbs,
                explicit = explicitOf(r),
                isVideo = videoTypeIsVideo(self.videoType),
                plays = info.plain.firstOrNull { looksLikeStats(it) && !episode },
                isEpisode = episode,
                published = if (episode) info.plain.firstOrNull() else null,
            ).withTokens(menuTokens(r))
        }
        is Target.Browse ->
            when {
                self.isEpisodePage() -> {
                    val w = play as? Target.Watch ?: return null
                    Track(
                        videoId = w.videoId ?: return null,
                        title = title,
                        artists = info.artists,
                        album = info.podcast,
                        thumbnails = thumbs,
                        isEpisode = true,
                        published = info.plain.firstOrNull(),
                    )
                }
                self.isPodcast() ->
                    Playlist(self.browseId, title, info.artists.firstOrNull(), thumbs, r.at("subtitle").text(), isPodcast = true)
                self.isAlbum() ->
                    Album(
                        browseId = self.browseId,
                        title = title,
                        artists = info.artists,
                        year = info.year,
                        thumbnails = thumbs,
                        explicit = explicitOf(r),
                        kind = info.plain.firstOrNull { it.lowercase() in TYPE_WORDS },
                        playlistId = (play as? Target.WatchPlaylist)?.playlistId ?: (play as? Target.Watch)?.playlistId,
                    )
                self.isArtist() ->
                    Artist(self.browseId, title, thumbs, subtitle = r.at("subtitle").text(), isChannel = self.pageType == PAGE_CHANNEL)
                self.isPlaylist() ->
                    Playlist(
                        playlistId = self.browseId.removePrefix("VL"),
                        title = title,
                        author = info.artists.firstOrNull(),
                        thumbnails = thumbs,
                        subtitle = r.at("subtitle").text(),
                        count = countOf(r.at("subtitle").text()),
                    )
                else -> null
            }
        is Target.WatchPlaylist ->
            Playlist(self.playlistId, title, info.artists.firstOrNull(), thumbs, r.at("subtitle").text())
        null -> null
    }
}

/** An episode row of a podcast page (`musicMultiRowListItemRenderer`). */
internal fun multiRowItem(r: JsonElement): Track? {
    val title = r.at("title").text()?.trim() ?: return null
    val watch = targetOf(r.at("onTap")) as? Target.Watch
        ?: targetOf(r.at("overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer", "playNavigationEndpoint")) as? Target.Watch
    val videoId = watch?.videoId ?: return null
    val info = readLine(r.at("subtitle").runs())
    val progress = r.at("playbackProgress", "musicPlaybackProgressRenderer")
    val length = wordDurationSeconds(progress.at("durationText").text()) ?: info.durationSec
    return Track(
        videoId = videoId,
        title = title,
        artists = info.artists,
        album = info.podcast,
        durationSec = length,
        thumbnails = thumbnailsOf(r),
        isEpisode = watch.videoType == VIDEO_EPISODE || watch.videoType == null,
        published = info.plain.lastOrNull { !it.contains("x ") && !it.contains("views", ignoreCase = true) } ?: info.plain.lastOrNull(),
        description = r.at("description").text(),
    ).withTokens(menuTokens(r))
}

/** A song of a play queue (`playlistPanelVideoRenderer`). */
internal fun panelTrack(r: JsonElement): Track? {
    val videoId = r.at("videoId").str() ?: return null
    val info = readLine(r.at("longBylineText").runs())
    val watch = targetOf(r.at("navigationEndpoint")) as? Target.Watch
    val episode = watch?.videoType == VIDEO_EPISODE
    return Track(
        videoId = videoId,
        title = r.at("title").text()?.trim() ?: return null,
        artists = info.artists.ifEmpty { if (episode) emptyList() else guessArtists(info) },
        album = info.album ?: info.podcast,
        durationSec = durationSeconds(r.at("lengthText").text()) ?: info.durationSec,
        thumbnails = thumbnailsOf(r),
        explicit = explicitOf(r),
        isVideo = videoTypeIsVideo(watch?.videoType),
        isEpisode = episode,
    )
}

/** The item inside any supported renderer wrapper, or null. */
internal fun anyItem(node: JsonElement): MusicItem? {
    node.at("musicResponsiveListItemRenderer")?.let { return responsiveItem(it) }
    node.at("musicTwoRowItemRenderer")?.let { return twoRowItem(it) }
    node.at("musicMultiRowListItemRenderer")?.let { return multiRowItem(it) }
    node.at("playlistPanelVideoRenderer")?.let { return panelTrack(it) }
    node.at("playlistPanelVideoWrapperRenderer", "primaryRenderer", "playlistPanelVideoRenderer")?.let { return panelTrack(it) }
    return null
}
