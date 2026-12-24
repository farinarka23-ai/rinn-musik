package com.auvalys.engine

import com.auvalys.engine.model.Track
import com.auvalys.engine.net.InnerTube
import com.auvalys.engine.parse.parseAccountInfo
import com.auvalys.engine.parse.parseChannels
import com.auvalys.engine.parse.parseEditResult
import com.auvalys.engine.parse.parseFeedback
import com.auvalys.engine.parse.parseHistory
import com.auvalys.engine.parse.responsiveItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Signed-in answers. No account was used to write this code, so these are small samples written by hand in the shape
 * YouTube Music's web client receives; the parsers are written to search for their keys rather than follow one path,
 * and these tests pin that behaviour (missing parts give null or empty, never an exception).
 */
class AccountParsersTest {
    private fun json(s: String): JsonElement = Json.parseToJsonElement(s)

    @Test
    fun accountMenu() {
        val info =
            parseAccountInfo(
                json(
                    """{"actions":[{"openPopupAction":{"popup":{"multiPageMenuRenderer":{"header":{"activeAccountHeaderRenderer":{
                    "accountName":{"runs":[{"text":"Dapz"}]},"email":{"runs":[{"text":"dapz@example.com"}]},
                    "channelHandle":{"runs":[{"text":"@dapz"}]},
                    "accountPhoto":{"thumbnails":[{"url":"https://yt3.ggpht.com/abc=s88","width":88,"height":88}]}}}}}}}]}""",
                ),
            )
        assertNotNull(info)
        assertEquals("Dapz", info.name)
        assertEquals("dapz@example.com", info.email)
        assertEquals("@dapz", info.handle)
        assertEquals(1, info.thumbnails.size)
        assertNull(parseAccountInfo(json("""{"responseContext":{}}""")))
    }

    @Test
    fun channels() {
        val list =
            parseChannels(
                json(
                    """{"contents":[{"accountSectionListRenderer":{"contents":[{"accountItemSectionRenderer":{"contents":[
                    {"accountItem":{"accountName":{"simpleText":"Dapz"},"isSelected":true,"hasChannel":true,
                      "channelHandle":{"simpleText":"@dapz"},"accountByline":{"simpleText":"12 subscriber"},
                      "serviceEndpoint":{"selectActiveIdentityEndpoint":{"supportedTokens":[
                        {"accountStateToken":{"hasChannel":true}},{"datasyncIdToken":{"datasyncIdToken":"111||"}}]}}}},
                    {"accountItem":{"accountName":{"simpleText":"Auvalys Music"},"isSelected":false,
                      "serviceEndpoint":{"selectActiveIdentityEndpoint":{"supportedTokens":[
                        {"pageIdToken":{"pageId":"222"}},{"datasyncIdToken":{"datasyncIdToken":"222||111"}},
                        {"accountSigninToken":{"signinUrl":"https://www.youtube.com/signin?pageid=222"}}]}}}}
                    ]}}]}}]}""",
                ),
            )
        assertEquals(2, list.size)
        assertTrue(list[0].selected)
        assertNull(list[0].pageId)
        assertEquals("111||", list[0].dataSyncId)
        assertEquals("222", list[1].pageId)
        assertEquals("222||111", list[1].dataSyncId)
        assertEquals("https://www.youtube.com/signin?pageid=222", list[1].signInUrl)
    }

    private val historyRow =
        """{"musicResponsiveListItemRenderer":{
          "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Hati-Hati di Jalan"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Tulus","navigationEndpoint":{"browseEndpoint":{"browseId":"UC_DHlXllTSMB8pTC38_leFg"}}}]}}}],
          "playlistItemData":{"videoId":"E7kHvjvU6JY"},
          "menu":{"menuRenderer":{"items":[
            {"menuServiceItemRenderer":{"text":{"runs":[{"text":"Hapus dari histori"}]},"icon":{"iconType":"DELETE"},
              "serviceEndpoint":{"feedbackEndpoint":{"feedbackToken":"HIST-TOKEN"}}}},
            {"toggleMenuServiceItemRenderer":{"defaultIcon":{"iconType":"LIBRARY_ADD"},
              "defaultServiceEndpoint":{"feedbackEndpoint":{"feedbackToken":"ADD-TOKEN"}},
              "toggledServiceEndpoint":{"feedbackEndpoint":{"feedbackToken":"REMOVE-TOKEN"}}}}]}}}}"""

    @Test
    fun menuTokens() {
        val t = responsiveItem(json(historyRow).let { (it as kotlinx.serialization.json.JsonObject)["musicResponsiveListItemRenderer"]!! }) as Track
        assertEquals("HIST-TOKEN", t.historyRemoveToken)
        assertEquals("ADD-TOKEN", t.libraryAddToken)
        assertEquals("REMOVE-TOKEN", t.libraryRemoveToken)
        assertNull(t.inLibrary)
    }

    @Test
    fun history() {
        val page =
            parseHistory(
                json(
                    """{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
                    {"musicShelfRenderer":{"title":{"runs":[{"text":"Today"}]},"contents":[$historyRow]}},
                    {"musicShelfRenderer":{"title":{"runs":[{"text":"Yesterday"}]},"contents":[$historyRow,$historyRow]}}],
                    "continuations":[{"nextContinuationData":{"continuation":"NEXT"}}]}}}}]}}}""",
                ),
            )
        assertEquals(listOf("Today", "Yesterday"), page.sections.map { it.title })
        assertEquals(2, page.sections[1].tracks.size)
        assertEquals("NEXT", page.continuation)
    }

    @Test
    fun editsAndFeedback() {
        val r =
            parseEditResult(
                json("""{"status":"STATUS_SUCCEEDED","playlistEditResults":[{"playlistEditVideoAddedResultData":{"videoId":"E7kHvjvU6JY","setVideoId":"SET1"}}]}"""),
            )
        assertTrue(r.ok)
        assertEquals(listOf("E7kHvjvU6JY" to "SET1"), r.added)
        assertTrue(!parseEditResult(json("""{"status":"STATUS_FAILED"}""")).ok)
        assertTrue(parseFeedback(json("""{"feedbackResponses":[{"isProcessed":true}]}""")))
        assertTrue(!parseFeedback(json("""{"feedbackResponses":[{"isProcessed":false}]}""")))
    }

    @Test
    fun authorizationHeader() {
        val a = InnerTube.authorization("SID=1; SAPISID=abc; __Secure-3PAPISID=def", "https://music.youtube.com", nowSeconds = 1000)
        assertNotNull(a)
        assertTrue(a.startsWith("SAPISIDHASH 1000_"))
        assertTrue(a.contains("SAPISID3PHASH 1000_"))
        assertNull(InnerTube.authorization("SID=1", "https://music.youtube.com"))
    }
}
