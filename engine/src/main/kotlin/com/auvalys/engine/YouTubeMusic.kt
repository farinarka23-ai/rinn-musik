package com.auvalys.engine

import com.auvalys.engine.json.at
import com.auvalys.engine.json.str
import com.auvalys.engine.model.AccountChannel
import com.auvalys.engine.model.AccountInfo
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.AlbumPage
import com.auvalys.engine.model.Counterpart
import com.auvalys.engine.model.ArtistPage
import com.auvalys.engine.model.BrowsePage
import com.auvalys.engine.model.EditResult
import com.auvalys.engine.model.HistoryPage
import com.auvalys.engine.model.HomePage
import com.auvalys.engine.model.ItemsPage
import com.auvalys.engine.model.LibraryKind
import com.auvalys.engine.model.Link
import com.auvalys.engine.model.Lyrics
import com.auvalys.engine.model.MoodGroup
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.PlaylistEdit
import com.auvalys.engine.model.PlaylistPage
import com.auvalys.engine.model.PodcastPage
import com.auvalys.engine.model.Queue
import com.auvalys.engine.model.SearchFilter
import com.auvalys.engine.model.SearchPage
import com.auvalys.engine.model.Shelf
import com.auvalys.engine.model.SongDetails
import com.auvalys.engine.model.StreamSet
import com.auvalys.engine.model.Suggestions
import com.auvalys.engine.model.Track
import com.auvalys.engine.net.Clients
import com.auvalys.engine.net.InnerTube
import com.auvalys.engine.net.YtException
import com.auvalys.engine.net.YtLocale
import com.auvalys.engine.parse.albumOfPlaylist
import com.auvalys.engine.parse.linkOf
import com.auvalys.engine.parse.parseAccountInfo
import com.auvalys.engine.parse.parseAlbum
import com.auvalys.engine.parse.parseArtist
import com.auvalys.engine.parse.parseBrowseMore
import com.auvalys.engine.parse.parseBrowsePage
import com.auvalys.engine.parse.parseChannels
import com.auvalys.engine.parse.parseEditResult
import com.auvalys.engine.parse.parseFeedback
import com.auvalys.engine.parse.parseHistory
import com.auvalys.engine.parse.parseHistoryMore
import com.auvalys.engine.parse.parseHome
import com.auvalys.engine.parse.parseHomeMore
import com.auvalys.engine.parse.parseItemsMore
import com.auvalys.engine.parse.parseItemsPage
import com.auvalys.engine.parse.parseLyrics
import com.auvalys.engine.parse.parseMoods
import com.auvalys.engine.parse.parseNewReleases
import com.auvalys.engine.parse.parsePlaylist
import com.auvalys.engine.parse.parsePlaylistMore
import com.auvalys.engine.parse.parsePodcast
import com.auvalys.engine.parse.parsePodcastMore
import com.auvalys.engine.parse.parseQueue
import com.auvalys.engine.parse.parseQueueItems
import com.auvalys.engine.parse.parseQueueMore
import com.auvalys.engine.parse.parseSongDetails
import com.auvalys.engine.parse.parseSearch
import com.auvalys.engine.parse.parseSearchMore
import com.auvalys.engine.parse.parseShelves
import com.auvalys.engine.parse.parseSuggestions
import com.auvalys.engine.parse.playbackTrackingUrl
import com.auvalys.engine.stream.StreamResolver
import com.auvalys.engine.stream.chooseVideo
import com.auvalys.engine.video.VideoMatch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.InputStream

/** YouTube Music for Auvalys: everything the app reads from YouTube goes through here. */
class YouTubeMusic(
    val innerTube: InnerTube = InnerTube(),
    private val streams: StreamResolver = StreamResolver(innerTube),
) {
    private val web = Clients.WEB_MUSIC

    /** Video mode only needs the picture: no probing of every audio address first (the player reports refusals). */
    private val videoStreams = StreamResolver(innerTube, verify = false)

    /** A session cookie with SAPISID is stored. */
    val signedIn: Boolean get() = innerTube.signedIn

    // ---- search -------------------------------------------------------------------------------------------------

    /** [withLogin] false keeps the search out of the account's YouTube search history. */
    suspend fun search(query: String, filter: SearchFilter = SearchFilter.ALL, withLogin: Boolean = true): SearchPage =
        parseSearch(
            innerTube.call(web, "search", withLogin = withLogin) {
                put("query", query)
                filter.params?.let { put("params", it) }
            },
        )

    /** Next page of one shelf of a filtered search. */
    suspend fun searchMore(continuation: String, withLogin: Boolean = true): Shelf =
        parseSearchMore(
            innerTube.call(web, "search", query = mapOf("continuation" to continuation, "ctoken" to continuation, "type" to "next"), withLogin = withLogin),
        )

    /** Suggestions are asked for without the account (they would otherwise come from its search history). */
    suspend fun suggestions(input: String): Suggestions =
        parseSuggestions(innerTube.call(web, "music/get_search_suggestions", withLogin = false) { put("input", input) })

    // ---- home and browse pages ----------------------------------------------------------------------------------

    suspend fun home(chip: Link? = null): HomePage =
        parseHome(
            innerTube.call(web, "browse", withLogin = innerTube.browseWithLogin) {
                put("browseId", chip?.browseId ?: "FEmusic_home")
                chip?.params?.let { put("params", it) }
            },
        )

    suspend fun homeMore(continuation: String): HomePage =
        parseHomeMore(
            innerTube.call(web, "browse", query = mapOf("continuation" to continuation, "ctoken" to continuation, "type" to "next"), withLogin = innerTube.browseWithLogin),
        )

    suspend fun album(browseId: String): AlbumPage = parseAlbum(browse(browseId), browseId)

    suspend fun artist(browseId: String): ArtistPage = parseArtist(browse(browseId), browseId)

    /** Playlists always go with the session when there is one: private lists, "LM" and "SE" need it. */
    suspend fun playlist(playlistId: String): PlaylistPage {
        val id = playlistId.removePrefix("VL")
        return parsePlaylist(innerTube.call(web, "browse", withLogin = true) { put("browseId", "VL$id") }, id)
    }

    suspend fun playlistMore(continuation: String): Pair<List<Track>, String?> =
        parsePlaylistMore(innerTube.call(web, "browse", withLogin = true) { put("continuation", continuation) })

    /** A whole playlist: the first page and every following one (at most [maxPages]); duplicates kept as YouTube has them. */
    suspend fun playlistAll(playlistId: String, maxPages: Int = 60): Pair<PlaylistPage, List<Track>> {
        val first = playlist(playlistId)
        val all = ArrayList(first.tracks)
        var token = first.continuation
        var pages = 0
        while (token != null && pages < maxPages) {
            val (more, next) = playlistMore(token)
            if (more.isEmpty()) break
            all += more
            token = next
            pages++
        }
        return first to all
    }

    /** Shelves behind a "see all" link, the explore page, moods and genres, or a song's related tab. */
    suspend fun shelves(browseId: String, params: String? = null): List<Shelf> = parseShelves(browse(browseId, params))

    /** A titled page of shelves (a mood or genre, a Home section's page...). */
    suspend fun browsePage(browseId: String, params: String? = null): BrowsePage = parseBrowsePage(browse(browseId, params))

    suspend fun browsePageMore(continuation: String): BrowsePage =
        parseBrowseMore(innerTube.call(web, "browse", query = mapOf("continuation" to continuation, "ctoken" to continuation, "type" to "next"), withLogin = innerTube.browseWithLogin))

    /** A flat list page: an artist section's "more" page, or a library list. */
    suspend fun items(browseId: String, params: String? = null): ItemsPage = parseItemsPage(browse(browseId, params))

    suspend fun itemsMore(continuation: String): ItemsPage =
        parseItemsMore(innerTube.call(web, "browse", query = mapOf("continuation" to continuation, "ctoken" to continuation, "type" to "next"), withLogin = true))

    /** YouTube Music's moods and genres page. */
    suspend fun moods(): List<MoodGroup> = parseMoods(browse("FEmusic_moods_and_genres"))

    /** The charts page for the content country (or [country], a two-letter code). */
    suspend fun charts(country: String? = null): BrowsePage =
        parseBrowsePage(
            innerTube.call(web, "browse", withLogin = innerTube.browseWithLogin) {
                put("browseId", "FEmusic_charts")
                if (country != null) putJsonObject("formData") { putJsonArray("selectedValues") { add(country) } }
            },
        )

    /** Newly released albums and singles. */
    suspend fun newReleases(): List<Album> = parseNewReleases(browse("FEmusic_new_releases_albums"))

    /** The explore page (new releases, moods, trending...). */
    suspend fun explore(): List<Shelf> = shelves("FEmusic_explore")

    // ---- podcasts -----------------------------------------------------------------------------------------------

    /** A podcast show; [id] is its "MPSP..." browse id or its plain playlist id. */
    suspend fun podcast(id: String): PodcastPage {
        val browseId = if (id.startsWith("MPSP")) id else "MPSP${id.removePrefix("VL")}"
        return parsePodcast(browse(browseId), browseId)
    }

    suspend fun podcastMore(continuation: String): Pair<List<Track>, String?> =
        parsePodcastMore(innerTube.call(web, "browse", query = mapOf("continuation" to continuation, "ctoken" to continuation, "type" to "next"), withLogin = true))

    /** The account's "Episodes for later" list. */
    suspend fun savedEpisodes(): Pair<PlaylistPage, List<Track>> = playlistAll(SAVED_EPISODES)

    /** YouTube's "New episodes" list of the subscribed shows. */
    suspend fun newEpisodes(): Pair<PlaylistPage, List<Track>> = playlistAll("RDPN", maxPages = 5)

    // ---- queue, lyrics, streams ---------------------------------------------------------------------------------

    /** The play queue YouTube builds for a song (its radio unless [playlistId] is given). */
    suspend fun queue(videoId: String?, playlistId: String? = null, params: String? = null, index: Int? = null): Queue =
        parseQueue(
            innerTube.call(web, "next") {
                videoId?.let { put("videoId", it) }
                playlistId?.let { put("playlistId", it) }
                params?.let { put("params", it) }
                index?.let { put("index", it) }
                put("isAudioOnly", true)
                put("enablePersistentPlaylistPanel", true)
            },
        )

    /** A song's radio: the song followed by similar songs. */
    suspend fun radio(videoId: String): Queue = queue(videoId, playlistId = "RDAMVM$videoId")

    suspend fun queueMore(continuation: String, playlistId: String?): Pair<List<Track>, String?> =
        parseQueueMore(
            innerTube.call(web, "next") {
                put("continuation", continuation)
                playlistId?.let { put("playlistId", it) }
                put("isAudioOnly", true)
                put("enablePersistentPlaylistPanel", true)
            },
        )

    /** One song's details as YouTube Music lists it (title, artists with links, album, length), or null. */
    suspend fun song(videoId: String): Track? = queue(videoId).tracks.firstOrNull { it.videoId == videoId }

    /**
     * Details of many songs in few requests (CSV import, library repairs): up to 100 ids per request. Unknown or
     * removed ids are left out; the rest keep the asked order.
     */
    suspend fun songs(videoIds: List<String>): List<Track> {
        val out = ArrayList<Track>(videoIds.size)
        for (chunk in videoIds.distinct().chunked(100)) {
            val root =
                innerTube.call(web, "music/get_queue", withLogin = false) {
                    putJsonArray("videoIds") { chunk.forEach { add(it) } }
                }
            out += parseQueueItems(root)
        }
        return out
    }

    /** Description, views and length of a song for the Details sheet (10.14), or null when YouTube gave none. */
    suspend fun songDetails(videoId: String): SongDetails? =
        parseSongDetails(
            innerTube.call(Clients.WEB, "player", withLogin = false) {
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            },
            videoId,
        )

    /** A song's "related" tab: similar songs, albums, artists and playlists. */
    suspend fun related(videoId: String): List<Shelf> {
        val id = queue(videoId).relatedBrowseId ?: return emptyList()
        return shelves(id)
    }

    /** YouTube's own (unsynced) lyrics; [browseId] comes from [Queue.lyricsBrowseId]. */
    suspend fun lyrics(browseId: String): Lyrics? = parseLyrics(browse(browseId))

    /** Playable audio URLs for a song. */
    suspend fun stream(videoId: String): StreamSet = streams.resolve(videoId)

    /**
     * The video-only stream of a video for the player's video mode (largest up to [maxHeight]), with the user agent its
     * bytes need; null when there is none.
     */
    suspend fun videoStream(videoId: String, maxHeight: Int = 720): Pair<com.auvalys.engine.model.VideoFormat, String>? {
        val set = videoStreams.resolve(videoId)
        val video = set.chooseVideo(maxHeight) ?: return null
        return video to set.userAgent
    }

    /**
     * YouTube Music's own audio/video pairing of a song (the music video of an audio track, or the reverse). YouTube
     * only sends it to signed-in accounts; null when there is none. Pairs whose start differs by more than 180 s are
     * ignored.
     */
    suspend fun counterpart(videoId: String): Counterpart? {
        val c = queue(videoId).counterparts[videoId] ?: return null
        return c.takeIf { kotlin.math.abs(it.startOffsetMs) <= 180_000 }
    }

    /**
     * The music video of an audio track found by a video search (not kept in the account's search history), or null.
     * [query] defaults to [VideoMatch.query].
     */
    suspend fun findMusicVideo(song: Track, query: String = VideoMatch.query(song)): VideoMatch.Pick? {
        val page = search(query, SearchFilter.VIDEOS, withLogin = false)
        val results = page.shelves.flatMap { it.items }.filterIsInstance<Track>()
        return VideoMatch.best(song, results)
    }

    // ---- links --------------------------------------------------------------------------------------------------

    /** What a youtube.com / music.youtube.com address leads to (channel handles, /c/ names...), or null. */
    suspend fun resolveUrl(url: String): Link? {
        val root = innerTube.call(web, "navigation/resolve_url", withLogin = false) { put("url", url) }
        return linkOf(root.at("endpoint"))
    }

    /** The album an album playlist ("OLAK5uy_...") belongs to, or null when the list is not one album. */
    suspend fun albumIdOf(playlistId: String): String? = albumOfPlaylist(browse("VL${playlistId.removePrefix("VL")}"))

    // ---- account ------------------------------------------------------------------------------------------------

    /** Name, e-mail and handle of the signed-in account; null when the answer had none (not signed in). */
    suspend fun accountInfo(): AccountInfo? = parseAccountInfo(call("account/account_menu"))

    /** Every channel (personal and brand accounts) the signed-in Google account can use. */
    suspend fun channels(): List<AccountChannel> = parseChannels(call("account/accounts_list"))

    /** First page of a library list. */
    suspend fun library(kind: LibraryKind): ItemsPage = parseItemsPage(call("browse") { put("browseId", kind.browseId) })

    /**
     * A whole library list, page by page. [complete] is false when a page failed, so callers know not to remove
     * anything that is missing.
     */
    suspend fun libraryAll(kind: LibraryKind, maxPages: Int = 100): LibraryRead {
        val first = library(kind)
        val all = ArrayList<MusicItem>(first.items)
        var token = first.continuation
        var pages = 0
        var complete = true
        while (token != null && pages < maxPages) {
            val more =
                try {
                    itemsMore(token)
                } catch (e: YtException) {
                    complete = false
                    break
                }
            all += more.items
            token = more.continuation
            pages++
        }
        if (token != null) complete = false
        return LibraryRead(all, complete)
    }

    class LibraryRead(val items: List<MusicItem>, val complete: Boolean)

    /** The account's listening history; [language] lets the history merge read it in English. */
    suspend fun history(language: YtLocale? = null): HistoryPage =
        parseHistory(innerTube.call(web, "browse", language = language) { put("browseId", "FEmusic_history") })

    suspend fun historyMore(continuation: String, language: YtLocale? = null): HistoryPage =
        parseHistoryMore(
            innerTube.call(web, "browse", query = mapOf("continuation" to continuation, "ctoken" to continuation, "type" to "next"), language = language),
        )

    /** Likes a song ([liked] true), removes the like (false) or dislikes it (null). */
    suspend fun rate(videoId: String, liked: Boolean?): Boolean {
        val endpoint = when (liked) { true -> "like/like"; false -> "like/removelike"; null -> "like/dislike" }
        call(endpoint) { putJsonObject("target") { put("videoId", videoId) } }
        return true
    }

    /** Saves an album playlist, playlist or podcast in the library ([saved] true) or removes it. */
    suspend fun ratePlaylist(playlistId: String, saved: Boolean): Boolean {
        val id = playlistId.removePrefix("VL").removePrefix("MPSP")
        call(if (saved) "like/like" else "like/removelike") { putJsonObject("target") { put("playlistId", id) } }
        return true
    }

    suspend fun subscribe(channelIds: List<String>, subscribed: Boolean): Boolean {
        call(if (subscribed) "subscription/subscribe" else "subscription/unsubscribe") {
            putJsonArray("channelIds") { channelIds.forEach { add(it) } }
        }
        return true
    }

    /** Creates a playlist; returns its id. [privacy] is "PUBLIC", "UNLISTED" or "PRIVATE". */
    suspend fun createPlaylist(title: String, description: String? = null, privacy: String = "PRIVATE", videoIds: List<String> = emptyList()): String? {
        val root =
            call("playlist/create") {
                put("title", title)
                description?.let { put("description", it) }
                put("privacyStatus", privacy)
                if (videoIds.isNotEmpty()) putJsonArray("videoIds") { videoIds.forEach { add(it) } }
            }
        return root.at("playlistId").str()
    }

    suspend fun editPlaylist(playlistId: String, edits: List<PlaylistEdit>): EditResult {
        if (edits.isEmpty()) return EditResult(true)
        val root =
            call("browse/edit_playlist") {
                put("playlistId", playlistId.removePrefix("VL"))
                putJsonArray("actions") {
                    for (e in edits) {
                        addJsonObject {
                            when (e) {
                                is PlaylistEdit.Add -> {
                                    put("action", "ACTION_ADD_VIDEO")
                                    put("addedVideoId", e.videoId)
                                }
                                is PlaylistEdit.Remove -> {
                                    put("action", "ACTION_REMOVE_VIDEO")
                                    put("removedVideoId", e.videoId)
                                    put("setVideoId", e.setVideoId)
                                }
                                is PlaylistEdit.Move -> {
                                    put("action", "ACTION_MOVE_VIDEO_BEFORE")
                                    put("setVideoId", e.setVideoId)
                                    e.beforeSetVideoId?.let { put("movedSetVideoIdSuccessor", it) }
                                }
                                is PlaylistEdit.Rename -> {
                                    put("action", "ACTION_SET_PLAYLIST_NAME")
                                    put("playlistName", e.title)
                                }
                                is PlaylistEdit.Describe -> {
                                    put("action", "ACTION_SET_PLAYLIST_DESCRIPTION")
                                    put("playlistDescription", e.description)
                                }
                                is PlaylistEdit.Privacy -> {
                                    put("action", "ACTION_SET_PLAYLIST_PRIVACY")
                                    put("playlistPrivacy", e.status)
                                }
                            }
                        }
                    }
                }
            }
        return parseEditResult(root)
    }

    suspend fun deletePlaylist(playlistId: String): Boolean {
        call("playlist/delete") { put("playlistId", playlistId.removePrefix("VL")) }
        return true
    }

    /** Sends feedback tokens (add to / remove from library, remove from history). */
    suspend fun feedback(tokens: List<String>): Boolean {
        if (tokens.isEmpty()) return true
        return parseFeedback(call("feedback") { putJsonArray("feedbackTokens") { tokens.forEach { add(it) } } })
    }

    /** Saves an episode in "Episodes for later" or removes it ([setVideoId] is its entry id in that list). */
    suspend fun setEpisodeSaved(videoId: String, saved: Boolean, setVideoId: String? = null): Boolean {
        val result =
            if (saved) {
                editPlaylist(SAVED_EPISODES, listOf(PlaylistEdit.Add(videoId)))
            } else {
                val entry = setVideoId ?: savedEpisodes().second.firstOrNull { it.videoId == videoId }?.setVideoId ?: return false
                editPlaylist(SAVED_EPISODES, listOf(PlaylistEdit.Remove(videoId, entry)))
            }
        return result.ok
    }

    /** Deletes one of the user's uploaded songs or albums. */
    suspend fun deleteUpload(entityId: String): Boolean {
        call("music/delete_privately_owned_entity") { put("entityId", entityId) }
        return true
    }

    /** Uploads a music file to the account; see [InnerTube.uploadMusic]. */
    suspend fun upload(fileName: String, size: Long, open: () -> InputStream, onProgress: (Float) -> Unit = {}): Boolean =
        innerTube.uploadMusic(fileName, size, open, onProgress)

    /**
     * Tells YouTube the signed-in user played a song, so it lands in the account's history. Returns false when YouTube
     * gave no address to report to.
     */
    suspend fun reportPlayback(videoId: String): Boolean {
        if (!signedIn) return false
        val root =
            innerTube.call(web, "player") {
                put("videoId", videoId)
                putJsonObject("playbackContext") {
                    putJsonObject("contentPlaybackContext") { put("html5Preference", "HTML5_PREF_WANTS") }
                }
            }
        val base = playbackTrackingUrl(root) ?: return false
        val cpn = (1..16).map { CPN_ALPHABET.random() }.joinToString("")
        val sep = if (base.contains('?')) "&" else "?"
        return innerTube.ping("$base${sep}ver=2&c=WEB_REMIX&cpn=$cpn")
    }

    private suspend fun browse(browseId: String, params: String? = null) =
        innerTube.call(web, "browse", withLogin = innerTube.browseWithLogin) {
            put("browseId", browseId)
            params?.let { put("params", it) }
        }

    /** A signed-in call; fails fast when nobody is signed in. */
    private suspend fun call(endpoint: String, body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}): JsonObject {
        if (!signedIn) throw YtException(401, "$endpoint needs a signed-in account")
        return innerTube.call(web, endpoint, withLogin = true, body = body)
    }

    companion object {
        /** The account's "Episodes for later" playlist id. */
        const val SAVED_EPISODES = "SE"

        /** The account's "Liked music" playlist id. */
        const val LIKED_MUSIC = "LM"

        private const val CPN_ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"
    }
}
