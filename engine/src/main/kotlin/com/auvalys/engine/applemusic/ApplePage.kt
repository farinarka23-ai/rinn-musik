package com.auvalys.engine.applemusic

import com.auvalys.engine.json.at
import com.auvalys.engine.json.items
import com.auvalys.engine.json.num
import com.auvalys.engine.json.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** A song listed on an Apple Music page. */
data class AppleTrack(val title: String, val artists: List<String>, val album: String?, val durationMs: Long?)

/** What the public page of a playlist or album says (no sign-in). */
data class ApplePage(
    val title: String?,
    /** 600 x 600 cover. */
    val coverUrl: String?,
    /** How many songs the page says the list has. */
    val declaredCount: Int?,
    val tracks: List<AppleTrack>,
    /** Entries that are not songs (music videos and the like). */
    val skipped: Int,
)

/**
 * Reads the data block (`serialized-server-data`) of music.apple.com's public playlist and album pages (layout of
 * 24 Nov 2026).
 */
object ApplePages {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(html: String): ApplePage? {
        val marker = html.indexOf("id=\"serialized-server-data\"")
        if (marker < 0) return null
        val open = html.indexOf('>', marker)
        val close = html.indexOf("</script>", open)
        if (open < 0 || close < 0) return null
        val root = runCatching { json.parseToJsonElement(html.substring(open + 1, close)) }.getOrNull() ?: return null
        val page = root.at("data", 0, "data") ?: root.at(0, "data") ?: return null
        val sections = page.at("sections").items()
        val header = sections.firstOrNull { it.at("itemKind").str() == "containerDetailHeaderLockup" }?.at("items", 0)
        val headerArtists = header.at("subtitleLinks").items().mapNotNull { it.at("title").str() }.filter { it.isNotBlank() }
        val title = header.at("title").str()
        val isAlbum = page.at("pageMetrics", "pageFields", "pageType").str() == "Album" ||
            header.at("contentDescriptor", "kind").str() == "album"
        var skipped = 0
        val tracks = ArrayList<AppleTrack>()
        for (s in sections) {
            if (s.at("itemKind").str() != "trackLockup") continue
            for (it in s.at("items").items()) {
                val kind = it.at("contentDescriptor", "kind").str()
                val name = it.at("title").str()?.takeIf { t -> t.isNotBlank() }
                if (name == null || (kind != null && kind != "song")) {
                    skipped++
                    continue
                }
                val linked = it.at("subtitleLinks").items().mapNotNull { l -> l.at("title").str() }.filter { a -> a.isNotBlank() }
                val artists =
                    when {
                        linked.isNotEmpty() -> linked
                        it.at("artistName").str()?.isNotBlank() == true -> listOf(it.at("artistName").str()!!)
                        isAlbum -> headerArtists
                        else -> emptyList()
                    }
                val album = it.at("tertiaryLinks", 0, "title").str() ?: if (isAlbum) title else null
                tracks += AppleTrack(name, artists, album, it.at("duration").num()?.takeIf { d -> d > 0 })
            }
        }
        return ApplePage(
            title = title ?: page.at("seoData", "pageTitle").str(),
            coverUrl = artwork(header.at("artwork", "dictionary", "url").str(), 600),
            declaredCount = header.at("trackCount").num()?.toInt(),
            tracks = tracks,
            skipped = skipped,
        )
    }

    /** Apple artwork templates end in "{w}x{h}bb.{f}". */
    fun artwork(template: String?, size: Int): String? {
        if (template.isNullOrBlank()) return null
        return template.replace("{w}", size.toString()).replace("{h}", size.toString()).replace("{c}", "bb").replace("{f}", "jpg")
    }

    internal fun element(text: String): JsonElement = json.parseToJsonElement(text)
}
