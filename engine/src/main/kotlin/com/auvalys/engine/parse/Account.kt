package com.auvalys.engine.parse

import com.auvalys.engine.json.at
import com.auvalys.engine.json.findAll
import com.auvalys.engine.json.findFirst
import com.auvalys.engine.json.flag
import com.auvalys.engine.json.items
import com.auvalys.engine.json.str
import com.auvalys.engine.json.text
import com.auvalys.engine.model.AccountChannel
import com.auvalys.engine.model.AccountInfo
import com.auvalys.engine.model.EditResult
import com.auvalys.engine.model.HistoryPage
import com.auvalys.engine.model.HistorySection
import com.auvalys.engine.model.SongDetails
import com.auvalys.engine.model.Track
import kotlinx.serialization.json.JsonElement

/*
 * Answers that only exist for a signed-in user. They could not be saved without an account, so these parsers search
 * for the few keys they need wherever they sit instead of following one fixed path.
 */

/** The account menu ("account/account_menu"): who is signed in. */
internal fun parseAccountInfo(root: JsonElement): AccountInfo? {
    val header = root.findAll("activeAccountHeaderRenderer").firstOrNull() ?: return null
    val name = header.at("accountName").text() ?: return null
    return AccountInfo(
        name = name,
        email = header.at("email").text(),
        handle = header.at("channelHandle").text(),
        thumbnails = thumbnailList(header.at("accountPhoto", "thumbnails")),
    )
}

/** The channels of the Google account ("account/accounts_list"). */
internal fun parseChannels(root: JsonElement): List<AccountChannel> =
    root.findAll("accountItem").mapNotNull { item ->
        val name = item.at("accountName").text() ?: return@mapNotNull null
        val tokens = item.at("serviceEndpoint", "selectActiveIdentityEndpoint", "supportedTokens").items()
        val pageId = tokens.firstNotNullOfOrNull { it.at("pageIdToken", "pageId").str() }
        val dataSync =
            tokens.firstNotNullOfOrNull { it.at("datasyncIdToken", "datasyncIdToken").str() }
                ?: item.findFirst("datasyncIdToken").let { it.str() ?: it.at("datasyncIdToken").str() }
        val signIn =
            tokens.firstNotNullOfOrNull { it.at("accountSigninToken", "signinUrl").str() }
                ?: item.findFirst("signinUrl").str()
        AccountChannel(
            name = name,
            handle = item.at("channelHandle").text(),
            byline = item.at("accountByline").text(),
            thumbnails = thumbnailList(item.at("accountPhoto", "thumbnails")),
            selected = item.at("isSelected").flag() ?: false,
            hasChannel = item.at("hasChannel").flag() ?: true,
            pageId = pageId,
            dataSyncId = dataSync,
            signInUrl = signIn,
        )
    }.distinctBy { it.pageId ?: it.dataSyncId ?: it.name }

/** The account's listening history ("FEmusic_history"): one section per day group. */
internal fun parseHistory(root: JsonElement): HistoryPage {
    val list = browseSectionList(root)
    return HistoryPage(historySections(list.at("contents")), continuationOf(list))
}

internal fun parseHistoryMore(root: JsonElement): HistoryPage {
    val list = root.at("continuationContents", "sectionListContinuation")
    return HistoryPage(historySections(list.at("contents")), continuationOf(list))
}

private fun historySections(contents: JsonElement?): List<HistorySection> =
    contents.items().mapNotNull { s ->
        val shelf = s.at("musicShelfRenderer") ?: return@mapNotNull null
        val title = shelf.at("title").text() ?: ""
        val tracks = shelf.at("contents").items().mapNotNull { anyItem(it) as? Track }
        if (tracks.isEmpty()) null else HistorySection(title, tracks)
    }

/** "browse/edit_playlist": success and the entry ids of added songs. */
internal fun parseEditResult(root: JsonElement): EditResult {
    val ok = root.at("status").str()?.let { it == "STATUS_SUCCEEDED" } ?: true
    val added =
        root.at("playlistEditResults").items().mapNotNull { r ->
            val d = r.at("playlistEditVideoAddedResultData") ?: return@mapNotNull null
            val v = d.at("videoId").str() ?: return@mapNotNull null
            val s = d.at("setVideoId").str() ?: return@mapNotNull null
            v to s
        }
    return EditResult(ok, added)
}

/** "feedback": true when YouTube processed every token. */
internal fun parseFeedback(root: JsonElement): Boolean {
    val answers = root.at("feedbackResponses").items()
    if (answers.isEmpty()) return root.at("error") == null
    return answers.all { it.at("isProcessed").flag() != false }
}

/** The address YouTube wants a play reported to, from a "player" answer (signed in). */
internal fun playbackTrackingUrl(root: JsonElement): String? =
    root.at("playbackTracking", "videostatsPlaybackUrl", "baseUrl").str()

/** "music/get_queue": the songs of many video ids at once, in the order asked. */
internal fun parseQueueItems(root: JsonElement): List<Track> =
    root.at("queueDatas").items().mapNotNull { q -> q.at("content")?.let { anyItem(it) as? Track } }

/** Song details from a website "player" answer (also present when that client may not stream the song). */
internal fun parseSongDetails(root: JsonElement, videoId: String): SongDetails? {
    val vd = root.at("videoDetails") ?: return null
    return SongDetails(
        videoId = vd.at("videoId").str() ?: videoId,
        title = vd.at("title").str(),
        author = vd.at("author").str(),
        channelId = vd.at("channelId").str(),
        durationSec = vd.at("lengthSeconds").str()?.toIntOrNull(),
        views = vd.at("viewCount").str()?.toLongOrNull(),
        description = vd.at("shortDescription").str(),
    )
}
