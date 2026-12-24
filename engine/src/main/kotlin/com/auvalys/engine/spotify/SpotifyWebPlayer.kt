package com.auvalys.engine.spotify

import com.auvalys.engine.json.str
import kotlinx.serialization.json.JsonObject
import java.util.Base64

/**
 * What Auvalys reads from Spotify's public web-player page and script bundles: the client version (for the client
 * token) and the identifiers of the persisted GraphQL queries, which Spotify changes from time to time.
 */
object SpotifyWebPlayer {
    const val FRONT_URL = "https://open.spotify.com/"
    private const val DEFAULT_CHUNK_BASE = "https://open.spotifycdn.com/cdn/build/web-player/"

    /**
     * Identifiers read from the web player of 24 Nov 2026. They are used until Spotify says one is retired; then the
     * current ones are learned from the bundles again.
     */
    val BUILT_IN_QUERIES: Map<String, String> =
        mapOf(
            "libraryV3" to "390c78e5b951029bad359785e69b07b536a509c581cbcd0aded5e5067f187455",
            "fetchPlaylist" to "21ea11a6ac75a5f3e01fd365d29c18e0a4a8b7dc09f89bbb5d73910190c6acaf",
            "fetchLibraryTracks" to "087278b20b743578a6262c2b0b4bcd20d879c503cc359a2285baf083ef944240",
            "profileAttributes" to "08ffb4730af3746e04a8301396f20875dbbce10c75243803091a9274eacc8ac0",
            "searchDesktop" to "eef7cc54888d91bdd6802623477873caa3948ae173a0c34fd86827b267e94c03",
            "canvas" to "575138ab27cd5c1b3e54da54d0a7cc8d85485402de26340c2145f0f6bb5e7a9f",
        )

    data class FrontPage(val clientVersion: String?, val scripts: List<String>)

    private val SCRIPT = Regex("""src="(https://open\.spotifycdn\.com/cdn/build/web-player/[^"]+\.js)"""")
    private val CONFIG = Regex("""<script id="appServerConfig" type="text/plain">([A-Za-z0-9+/=_-]+)</script>""")
    private val PLAIN_VERSION = Regex(""""clientVersion":"([^"]+)"""")

    fun parseFront(html: String): FrontPage {
        val scripts = SCRIPT.findAll(html).map { it.groupValues[1] }.distinct().toList()
        var version: String? = null
        CONFIG.find(html)?.groupValues?.get(1)?.let { b64 ->
            val text = runCatching { String(Base64.getDecoder().decode(b64), Charsets.UTF_8) }.getOrNull()
                ?: runCatching { String(Base64.getUrlDecoder().decode(b64), Charsets.UTF_8) }.getOrNull()
            if (text != null) {
                version = (runCatching { SpotifyParsers.parse(text) }.getOrNull() as? JsonObject)?.get("clientVersion").str()
            }
        }
        if (version == null) version = PLAIN_VERSION.find(html)?.groupValues?.get(1)
        return FrontPage(version, scripts)
    }

    private val QUERY = Regex(""""([A-Za-z][A-Za-z0-9_]*)","(?:query|mutation)","([0-9a-f]{64})"""")

    /** Every persisted query defined in a script bundle: operation name to sha256 identifier. */
    fun queryIds(js: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (m in QUERY.findAll(js)) out.putIfAbsent(m.groupValues[1], m.groupValues[2])
        return out
    }

    // a webpack chunk map: X.u=e=>""+(({id:"name",...})[e]||e)+"."+({id:"hash",...})[e]+".js"
    private val CHUNK_MAP =
        Regex("""\.u=([A-Za-z_$][A-Za-z0-9_$]*)=>""\+\(\(\{([^\}]*)\}\)\[\1\]\|\|\1\)\+"\."\+\(\{([^\}]*)\}\)\[\1\]\+"\.js"""")
    private val PAIR = Regex("""(\d+):"([^"]+)"""")
    private val BASE = Regex("""\.p="(https://open\.spotifycdn\.com/[^"]+/)"""")

    /** Lazily loaded bundles named in the main bundle's chunk map, as (chunk name, address). */
    fun chunks(mainBundle: String): List<Pair<String, String>> {
        val m = CHUNK_MAP.find(mainBundle) ?: return emptyList()
        val names = PAIR.findAll(m.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2] }
        val hashes = PAIR.findAll(m.groupValues[3]).associate { it.groupValues[1] to it.groupValues[2] }
        val base = BASE.find(mainBundle)?.groupValues?.get(1) ?: DEFAULT_CHUNK_BASE
        return hashes.mapNotNull { (id, hash) ->
            val name = names[id] ?: id
            if (!hash.all { it.isLetterOrDigit() }) return@mapNotNull null
            name to "$base$name.$hash.js"
        }
    }

    /**
     * The bundles worth reading to learn the queries Auvalys uses, best first: the main web-player bundle, then the
     * search, playlist and library chunks. At most [max].
     */
    fun bundlesToRead(front: FrontPage, mainBundle: String?, max: Int = 8): List<String> {
        val out = ArrayList<String>()
        front.scripts.firstOrNull { it.contains("/web-player.") }?.let(out::add)
        if (mainBundle != null) {
            val chunks = chunks(mainBundle)
            val wanted = listOf("search", "playlist", "collection", "your-library", "library", "track")
            for (w in wanted) {
                for ((name, url) in chunks) {
                    if (out.size >= max) break
                    if (name.contains(w) && url !in out) out += url
                }
            }
        }
        for (s in front.scripts) if (out.size < max && s !in out && !s.contains("/vendor~")) out += s
        return out.take(max)
    }
}
