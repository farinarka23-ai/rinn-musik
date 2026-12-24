package com.auvalys.engine.applemusic

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Apple Music links, public pages (saved 24 Nov 2026), HLS motion playlists and the title rules. */
class AppleMusicTest {
    private fun fixture(name: String): String = javaClass.getResource("/fixtures/connect/$name")!!.readText()

    @Test
    fun links() {
        assertEquals(
            AppleRef(AppleKind.PLAYLIST, "pl.f4d106fed2bd41149aaacabb233eb5eb", "us"),
            AppleLinks.parse("https://music.apple.com/us/playlist/todays-hits/pl.f4d106fed2bd41149aaacabb233eb5eb"),
        )
        assertEquals(AppleRef(AppleKind.ALBUM, "1889992111", "id"), AppleLinks.parse("https://music.apple.com/id/album/name/1889992111?i=1889992115"))
        assertEquals(AppleRef(AppleKind.ALBUM, "1889992111", "us"), AppleLinks.parse("https://geo.music.apple.com/album/1889992111"))
        assertEquals("pl.u-AbCd123", AppleLinks.parse("https://embed.music.apple.com/gb/playlist/mine/pl.u-AbCd123")?.id)
        assertNull(AppleLinks.parse("https://user:pw@music.apple.com/us/album/x/1"))
        assertNull(AppleLinks.parse("https://music.apple.com.evil.example/us/album/x/1"))
        assertNull(AppleLinks.parse("https://music.apple.com/us/artist/olivia/979458609"))
    }

    @Test
    fun playlistPage() {
        val page = ApplePages.parse(fixture("apple-playlist.html"))
        assertNotNull(page)
        assertEquals("Today’s Hits", page.title)
        assertEquals(50, page.declaredCount)
        assertEquals(4, page.tracks.size)
        val t = page.tracks.first()
        assertEquals("stupid song", t.title)
        assertEquals(listOf("Olivia Rodrigo"), t.artists)
        assertEquals(209680L, t.durationMs)
        assertEquals("you seem pretty sad for a girl so in love", t.album)
        assertTrue(page.coverUrl!!.endsWith("/600x600bb.jpg"))
    }

    @Test
    fun albumPage() {
        val page = ApplePages.parse(fixture("apple-album.html"))
        assertNotNull(page)
        assertEquals("you seem pretty sad for a girl so in love", page.title)
        assertEquals(14, page.declaredCount)
        val t = page.tracks.first()
        assertEquals("drop dead", t.title)
        assertEquals(listOf("Olivia Rodrigo"), t.artists)
        assertEquals(page.title, t.album)
    }

    @Test
    fun hls() {
        val master =
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=2400000,AVERAGE-BANDWIDTH=2000000,CODECS="avc1.640028",RESOLUTION=1080x1080
            1080/master.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1300000,CODECS="avc1.64001f",RESOLUTION=720x720
            720/media.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=700000,CODECS="avc1.64001e",RESOLUTION=480x480
            480/media.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=900000,CODECS="hvc1.2.4.L123.B0",RESOLUTION=720x720
            hevc/media.m3u8
            """.trimIndent()
        val vs = Hls.variants(master, "https://mvod.itunes.apple.com/itunes-assets/x/master.m3u8")
        assertEquals(4, vs.size)
        val pick = Hls.choose(vs)
        assertEquals("https://mvod.itunes.apple.com/itunes-assets/x/720/media.m3u8", pick?.uri)
        val media =
            """
            #EXTM3U
            #EXT-X-MAP:URI="clip.mp4",BYTERANGE="1200@0"
            #EXTINF:6.0,
            #EXT-X-BYTERANGE:500000@1200
            clip.mp4
            #EXTINF:6.0,
            #EXT-X-BYTERANGE:480000@501200
            clip.mp4
            #EXT-X-ENDLIST
            """.trimIndent()
        assertEquals("https://mvod.itunes.apple.com/itunes-assets/x/720/clip.mp4", Hls.singleFile(media, pick!!.uri))
        assertNull(Hls.singleFile("#EXTM3U\n#EXTINF:6,\na.m4s\n#EXTINF:6,\nb.m4s\n", pick.uri))
    }

    @Test
    fun titleRules() {
        assertTrue(AppleMusicClient.titleMatches("Manusia", "Manusia"))
        assertTrue(AppleMusicClient.titleMatches("Hati-Hati di Jalan", "Hati-Hati di Jalan - Live at Jakarta"))
        assertTrue(AppleMusicClient.titleMatches("1989", "1989 (Deluxe)"))
        assertFalse(AppleMusicClient.titleMatches("Red", "Red Light"))
        assertTrue(AppleMusicClient.artistMatches("Taylor Swift", "Taylor Swift"))
        assertTrue(AppleMusicClient.artistMatches("Daft Punk & Pharrell Williams", "Daft Punk"))
        assertFalse(AppleMusicClient.artistMatches("Drake Bell", "Drake Belly"))
        assertNull(AppleMusicClient.jwtExpiry("not.a.jwt"))
    }
}
