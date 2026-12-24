package com.auvalys.engine.video

import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.Counterpart
import com.auvalys.engine.model.TimeSegment
import com.auvalys.engine.model.Track
import com.auvalys.engine.parse.parseQueue
import com.auvalys.engine.parse.parseSearch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Video mode's counterparts: YouTube Music's own audio/video pairs in a "next" answer, and the music video found by a
 * video search. The search fixtures are real answers of 25 Nov 2026 (Videos filter, Indonesian locale). The counterpart
 * fixture is a real signed-out "next" answer whose first entry was wrapped in the `playlistPanelVideoWrapperRenderer`
 * shape signed-in answers use, with the real queue entry of the official video as its counterpart (signed-out answers
 * carry no pairs, and there is no test account).
 */
class VideoMatchTest {
    private fun fixture(name: String): JsonElement = Json.parseToJsonElement(javaClass.getResource("/fixtures/$name.json")!!.readText())

    private fun videos(name: String): List<Track> = parseSearch(fixture(name)).shelves.flatMap { it.items }.filterIsInstance<Track>()

    private val tulus = Track("E7kHvjvU6JY", "Hati-Hati di Jalan", listOf(ArtistRef("Tulus", "UC_DHlXllTSMB8pTC38_leFg")), durationSec = 242)

    private val rick = Track("lYBUbBu4W08", "Never Gonna Give You Up", listOf(ArtistRef("Rick Astley", "UCwZEU0wAwIyZb4x5G_KJp2w")), durationSec = 213)

    @Test
    fun counterpartFromNext() {
        val q = parseQueue(fixture("next-counterpart"))
        assertEquals("lYBUbBu4W08", q.tracks.first().videoId)
        val c = assertNotNull(q.counterparts["lYBUbBu4W08"])
        assertEquals("dQw4w9WgXcQ", c.track.videoId)
        assertTrue(c.track.isVideo)
        assertEquals(1, c.segments.size)
        assertEquals(0L, c.startOffsetMs)
        assertEquals(60_000L, c.counterpartTimeMs(60_000L))
        // the other entries are plain
        assertEquals(1, q.counterparts.size)
    }

    @Test
    fun segmentMap() {
        val c =
            Counterpart(
                rick,
                listOf(TimeSegment(0, 4_000, 100_000), TimeSegment(100_000, 110_000, 100_000)),
            )
        assertEquals(4_000L, c.startOffsetMs)
        assertEquals(54_000L, c.counterpartTimeMs(50_000))
        assertEquals(115_000L, c.counterpartTimeMs(105_000))
        // past the last piece the last offset holds
        assertEquals(260_000L, c.counterpartTimeMs(250_000))
        assertEquals(30_000L, Counterpart(rick).counterpartTimeMs(30_000))
    }

    @Test
    fun searchResultsAreVideos() {
        val list = videos("search-videos-tulus")
        assertTrue(list.size >= 10)
        assertTrue(list.all { it.isVideo }, "every result of the Videos filter is a video")
        assertEquals("_N6vSc_mT6I", list.first().videoId)
        assertEquals(243, list.first().durationSec)
    }

    @Test
    fun picksTheOfficialVideo() {
        val pick = assertNotNull(VideoMatch.best(tulus, videos("search-videos-tulus")))
        assertEquals("_N6vSc_mT6I", pick.track.videoId)
        assertEquals(0L, pick.offsetMs)
        assertTrue(!pick.titleOnly)
        val all = VideoMatch.rank(tulus, videos("search-videos-tulus")).map { it.track.title }
        // covers, karaoke, live and medleys never pass
        assertTrue(all.none { it.contains("cover", true) || it.contains("Karaoke", true) || it.contains("LIVEPROJECT") || it.contains("Komang") }, all.toString())
        assertTrue(all.none { it.contains("Orchestra", true) }, all.toString())

        val r = assertNotNull(VideoMatch.best(rick, videos("search-videos-rick")))
        assertEquals("dQw4w9WgXcQ", r.track.videoId)
        val names = VideoMatch.rank(rick, videos("search-videos-rick")).map { it.track.title }
        assertTrue(names.none { it.contains("Remix", true) || it.contains("Tutorial") || it.contains("Soul Version") }, names.toString())
    }

    @Test
    fun lengthRules() {
        val v = { sec: Int -> Track("v$sec", "Never Gonna Give You Up (Official Video)", listOf(ArtistRef("Rick Astley")), durationSec = sec, isVideo = true) }
        // up to 45 s longer: the difference is an intro, the video runs ahead
        val intro = assertNotNull(VideoMatch.best(rick, listOf(v(213 + 30))))
        assertEquals(30_000L, intro.offsetMs)
        assertEquals(0L, assertNotNull(VideoMatch.best(rick, listOf(v(213 + 15)))).offsetMs)
        assertNull(VideoMatch.best(rick, listOf(v(213 + 46))))
        assertNotNull(VideoMatch.best(rick, listOf(v(213 - 15))))
        assertNull(VideoMatch.best(rick, listOf(v(213 - 16))))
    }

    @Test
    fun versionWordsMustMatch() {
        val live = Track("x1", "Never Gonna Give You Up (Live)", listOf(ArtistRef("Rick Astley")), durationSec = 214, isVideo = true)
        assertNull(VideoMatch.best(rick, listOf(live)))
        val liveSong = rick.copy(title = "Never Gonna Give You Up (Live)")
        assertNotNull(VideoMatch.best(liveSong, listOf(live)))
        // an artist name with a version word in it does not count as one
        val dj = Track("s", "Taki Taki", listOf(ArtistRef("DJ Snake")), durationSec = 213)
        val djVideo = Track("v", "DJ Snake - Taki Taki (Official Music Video)", listOf(ArtistRef("DJ Snake")), durationSec = 230, isVideo = true)
        assertNotNull(VideoMatch.best(dj, listOf(djVideo)))
        assertEquals(setOf("sped"), VideoMatch.versionWords("Song (Sped Up)", emptyList()))
        assertEquals(setOf("bassboosted"), VideoMatch.versionWords("Song [Bass Boosted]", emptyList()))
    }

    @Test
    fun fanUploadsRankLow() {
        val fan = Track("f", "Rick Astley - Never Gonna Give You Up", listOf(ArtistRef("Some Fan Channel")), durationSec = 213, isVideo = true)
        val official = Track("o", "Never Gonna Give You Up (Official Music Video)", listOf(ArtistRef("Rick Astley")), durationSec = 214, isVideo = true)
        val ranked = VideoMatch.rank(rick, listOf(fan, official))
        assertEquals(listOf("o", "f"), ranked.map { it.track.videoId })
        assertTrue(ranked.last().titleOnly)
        // a channel that neither is the artist nor names it never passes
        val other = Track("n", "Never Gonna Give You Up", listOf(ArtistRef("Someone Else")), durationSec = 213, isVideo = true)
        assertNull(VideoMatch.best(rick, listOf(other)))
        // a lyric video only within 4 s and naming the artist
        val lyric = Track("l", "Rick Astley - Never Gonna Give You Up (Lyrics)", listOf(ArtistRef("LyricLandia")), durationSec = 220, isVideo = true)
        assertNull(VideoMatch.best(rick, listOf(lyric)))
        assertNotNull(VideoMatch.best(rick, listOf(lyric.copy(durationSec = 215))))
    }

    @Test
    fun query() {
        assertEquals("Tulus Hati-Hati di Jalan", VideoMatch.query(tulus))
        assertEquals("Queen Bohemian Rhapsody", VideoMatch.query(Track("q", "Bohemian Rhapsody (Remastered 2011)", listOf(ArtistRef("Queen - Topic")))))
    }
}
