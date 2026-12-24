package com.auvalys.engine.spotify

import com.auvalys.engine.json.at
import com.auvalys.engine.json.items
import com.auvalys.engine.json.num
import com.auvalys.engine.json.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/*
 * Readers for the answers of Spotify's web-player GraphQL endpoint (Pathfinder) and its public pages. Field names were
 * read from Spotify's own public web-player code and pages (24 Nov 2026). Every reader is null-safe; an answer
 * without the expected top object raises [SpotifyException.Changed] so the caller can relearn the query ids.
 */
internal object SpotifyJson {
    val json = Json { ignoreUnknownKeys = true; isLenient = true }
}

private class Img(val url: String, val width: Int)

private fun images(sources: JsonElement?): List<Img> =
    sources.items().mapNotNull { s ->
        val url = s.at("url").str() ?: return@mapNotNull null
        if (!url.startsWith("https://")) return@mapNotNull null
        Img(url, (s.at("width").num() ?: s.at("maxWidth").num() ?: 0L).toInt())
    }

/** Smallest picture at least [min] px wide, else the widest. */
private fun pickCover(sources: JsonElement?, min: Int = 300): String? {
    val all = images(sources)
    return (all.filter { it.width >= min }.minByOrNull { it.width } ?: all.maxByOrNull { it.width })?.url
}

private fun widestCover(sources: JsonElement?): String? = images(sources).maxByOrNull { it.width }?.url

private fun artistsOf(node: JsonElement?): List<String> =
    node.at("items").items().mapNotNull { it.at("profile", "name").str() ?: it.at("name").str() }.filter { it.isNotBlank() }

/** A Track object of Pathfinder (playlist items, liked songs and search results share it). */
private fun trackOf(data: JsonElement?): SpotifyTrack? {
    if (data.at("__typename").str()?.let { it != "Track" } == true) return null
    val name = data.at("name").str()?.takeIf { it.isNotBlank() } ?: return null
    val duration =
        data.at("trackDuration", "totalMilliseconds").num()
            ?: data.at("duration", "totalMilliseconds").num()
    val album = data.at("albumOfTrack")
    return SpotifyTrack(
        title = name,
        artists = artistsOf(data.at("artists")),
        album = album.at("name").str(),
        durationMs = duration,
        uri = data.at("uri").str() ?: data.at("_uri").str(),
        albumUri = album.at("uri").str(),
        coverUrl = pickCover(album.at("coverArt", "sources")),
    )
}

private fun requireData(root: JsonElement, vararg path: String): JsonElement {
    val node = root.at("data", *path)
    if (node == null || node !is JsonObject) {
        val err = root.at("errors", 0, "message").str()
        throw SpotifyException.Changed("unexpected answer: ${err ?: path.joinToString(".")}")
    }
    return node
}

/** True when a GraphQL answer says the persisted query identifier is unknown or retired. */
fun isRetiredQuery(text: String): Boolean =
    text.contains("PersistedQueryNotFound", ignoreCase = true) ||
        text.contains("persisted query", ignoreCase = true) ||
        text.contains("Invalid query hash", ignoreCase = true)

object SpotifyParsers {
    fun parse(text: String): JsonElement = SpotifyJson.json.parseToJsonElement(text)

    /** `libraryV3` with the Playlists filter: real playlists only (folders, artists, albums dropped). */
    fun playlists(root: JsonElement): SpotifyPlaylistsPage {
        val lib = requireData(root, "me", "libraryV3")
        val items = lib.at("items").items()
        val out =
            items.mapNotNull { e ->
                val wrapper = e.at("item")
                if (wrapper.at("__typename").str() != "PlaylistResponseWrapper") return@mapNotNull null
                val p = wrapper.at("data")
                if (p.at("__typename").str() != "Playlist") return@mapNotNull null
                val uri = p.at("uri").str() ?: wrapper.at("_uri").str() ?: return@mapNotNull null
                if (!uri.startsWith("spotify:playlist:")) return@mapNotNull null
                SpotifyPlaylistInfo(
                    uri = uri,
                    name = p.at("name").str().orEmpty(),
                    owner = p.at("ownerV2", "data", "name").str(),
                    coverUrl = pickCover(p.at("images", "items", 0, "sources")),
                )
            }
        return SpotifyPlaylistsPage(out, lib.at("totalCount").num()?.toInt(), items.size)
    }

    /** `fetchPlaylist`: header and one page of songs. */
    fun playlistPage(root: JsonElement): SpotifyTrackPage {
        val p = requireData(root, "playlistV2")
        val type = p.at("__typename").str()
        if (type == "NotFound" || type == "GenericError") throw SpotifyException.Failed("playlist not found")
        if (type != null && type != "Playlist") throw SpotifyException.Changed("unexpected playlist type")
        val items = p.at("content", "items").items()
        var skipped = 0
        val tracks =
            items.mapNotNull { e ->
                val w = e.at("itemV2")
                val t = if (w.at("__typename").str() == "TrackResponseWrapper") trackOf(w.at("data")) else null
                if (t == null) skipped++
                t
            }
        return SpotifyTrackPage(
            name = p.at("name").str(),
            owner = p.at("ownerV2", "data", "name").str(),
            coverUrl = widestCover(p.at("images", "items", 0, "sources")),
            total = p.at("content", "totalCount").num()?.toInt(),
            tracks = tracks,
            skipped = skipped,
            received = items.size,
        )
    }

    /** `fetchLibraryTracks`: one page of Liked Songs. */
    fun likedPage(root: JsonElement): SpotifyTrackPage {
        val page = requireData(root, "me", "library", "tracks")
        val items = page.at("items").items()
        var skipped = 0
        val tracks =
            items.mapNotNull { e ->
                val track = e.at("track")
                val t = trackOf(track.at("data"))?.let { if (it.uri == null) it.copy(uri = track.at("_uri").str()) else it }
                if (t == null) skipped++
                t
            }
        return SpotifyTrackPage(total = page.at("totalCount").num()?.toInt(), tracks = tracks, skipped = skipped, received = items.size)
    }

    /** `profileAttributes`. */
    fun profile(root: JsonElement): SpotifyProfile {
        val p = requireData(root, "me", "profile")
        return SpotifyProfile(
            name = p.at("name").str(),
            username = p.at("username").str(),
            avatarUrl = pickCover(p.at("avatar", "sources"), 160),
        )
    }

    /** `searchDesktop`: the song results. */
    fun searchTracks(root: JsonElement): List<SpotifyTrack> {
        val s = requireData(root, "searchV2")
        return s.at("tracksV2", "items").items().mapNotNull { e ->
            trackOf(e.at("item", "data") ?: e.at("item") ?: e.at("track"))
        }
    }

    /** `canvas`: the clip address, or null when the song has none. */
    fun canvasUrl(root: JsonElement): String? {
        val t = requireData(root, "trackUnion")
        if (t.at("__typename").str()?.let { it != "Track" } == true) return null
        return t.at("canvas", "url").str()
    }

    /**
     * The answer of open.spotify.com/api/token. Returns null for an unusable answer; [anonymous] tells a signed-out
     * token apart (it is never used).
     */
    fun tokenAnswer(text: String, nowMs: Long = System.currentTimeMillis()): TokenAnswer? {
        val o = runCatching { parse(text) }.getOrNull() as? JsonObject ?: return null
        val access = o["accessToken"].str()?.takeIf { it.isNotBlank() }
        val client = o["clientId"].str()?.takeIf { it.isNotBlank() }
        val anonymous = o["isAnonymous"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content == "true" } ?: false
        if (access == null || client == null) return TokenAnswer(null, anonymous)
        val expires = o["accessTokenExpirationTimestampMs"].num()?.takeIf { it > nowMs } ?: (nowMs + 3_600_000L)
        return TokenAnswer(SpotifyToken(access, client, expires), anonymous)
    }

    class TokenAnswer(val token: SpotifyToken?, val anonymous: Boolean)

    // ---------------------------------------------------------------- public embed page (link import)

    /** Reads the data block of open.spotify.com/embed/{playlist|album}/{id}. */
    fun embed(html: String): SpotifyEmbedPage? {
        val start = html.indexOf("id=\"__NEXT_DATA__\"")
        if (start < 0) return null
        val open = html.indexOf('>', start)
        val close = html.indexOf("</script>", open)
        if (open < 0 || close < 0) return null
        val root = runCatching { parse(html.substring(open + 1, close)) }.getOrNull() ?: return null
        val entity = root.at("props", "pageProps", "state", "data", "entity") ?: return null
        var skipped = 0
        val tracks =
            entity.at("trackList").items().mapNotNull { t ->
                val uri = t.at("uri").str()
                val kind = t.at("entityType").str()
                val title = t.at("title").str()?.takeIf { it.isNotBlank() }
                if (title == null || (kind != null && kind != "track") || (uri != null && !uri.startsWith("spotify:track:"))) {
                    skipped++
                    return@mapNotNull null
                }
                SpotifyTrack(
                    title = title,
                    artists = splitEmbedArtists(t.at("subtitle").str().orEmpty()),
                    durationMs = t.at("duration").num()?.takeIf { it > 0 },
                    uri = uri,
                )
            }
        val cover = widestCover(entity.at("coverArt", "sources")) ?: widestCover(entity.at("visualIdentity", "image"))
        return SpotifyEmbedPage(
            title = entity.at("name").str() ?: entity.at("title").str(),
            coverUrl = cover,
            tracks = tracks,
            skipped = skipped,
        )
    }

    /** The embed page joins artists with a comma and a no-break space ("A, B"); plain commas stay in names. */
    internal fun splitEmbedArtists(s: String): List<String> {
        val parts = if (s.contains(", ")) s.split(", ") else listOf(s)
        return parts.map { it.replace(' ', ' ').trim() }.filter { it.isNotEmpty() }
    }
}
