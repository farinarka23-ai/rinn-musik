package com.auvalys.engine.spotify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Spotify links, public pages (saved 24 Nov 2026) and the matching rules. */
class SpotifyTest {
    private fun fixture(name: String): String = javaClass.getResource("/fixtures/connect/$name")!!.readText()

    @Test
    fun links() {
        assertEquals(
            "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc",
            firstLinkIn("Dengar di Spotify: https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc)."),
        )
        val p = SpotifyLinks.parse("https://open.spotify.com/intl-id/playlist/37i9dQZF1DXcBWIGoYBM5M?si=x")
        assertEquals(SpotifyRef(SpotifyKind.PLAYLIST, "37i9dQZF1DXcBWIGoYBM5M"), p)
        assertEquals(SpotifyKind.ALBUM, SpotifyLinks.parse("https://play.spotify.com/album/4aawyAB9vmqN3uQ7FjRGTy")?.kind)
        assertEquals(SpotifyKind.ALBUM, SpotifyLinks.parse("spotify:album:4aawyAB9vmqN3uQ7FjRGTy")?.kind)
        assertEquals("37i9dQZF1DXcBWIGoYBM5M", SpotifyLinks.parse("spotify:user:spotify:playlist:37i9dQZF1DXcBWIGoYBM5M")?.id)
        assertNull(SpotifyLinks.parse("https://open.spotify.com/track/4aawyAB9vmqN3uQ7FjRGTy"))
        assertNull(SpotifyLinks.parse("https://evil.example/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertNull(SpotifyLinks.parse("https://user@open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertTrue(SpotifyLinks.isShortLink("https://spotify.link/AbCdEf"))
        assertTrue(SpotifyLinks.isShortLink("https://spotify.app.link/AbCdEf"))
        assertTrue(SpotifyLinks.isShortLink("https://spoti.fi/3xyz"))
        assertFalse(SpotifyLinks.isShortLink("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertEquals("37i9dQZF1DXcBWIGoYBM5M", SpotifyLinks.findInPage("<a href=\"https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M\">")?.id)
    }

    @Test
    fun embedPage() {
        val page = SpotifyParsers.embed(fixture("spotify-embed-playlist.html"))
        assertNotNull(page)
        assertEquals("Today’s Top Hits", page.title)
        assertEquals(6, page.tracks.size)
        val first = page.tracks.first()
        assertTrue(first.title.startsWith("Flower In A Hurricane"))
        assertEquals("Justice", first.artists.first())
        assertTrue(first.artists.size >= 3)
        assertEquals(224877L, first.durationMs)
        assertTrue(page.coverUrl!!.startsWith("https://"))
    }

    @Test
    fun frontPageAndBundles() {
        val front = SpotifyWebPlayer.parseFront(fixture("spotify-front.html"))
        assertEquals("1.3.12.1358.g6cc48bdf3f3f", front.clientVersion)
        assertTrue(front.scripts.any { it.contains("/web-player.") })
        val js = fixture("spotify-web-player-excerpt.js")
        val ids = SpotifyWebPlayer.queryIds(js)
        assertEquals(SpotifyWebPlayer.BUILT_IN_QUERIES["libraryV3"], ids["libraryV3"])
        assertEquals(SpotifyWebPlayer.BUILT_IN_QUERIES["canvas"], ids["canvas"])
        val chunks = SpotifyWebPlayer.chunks(js)
        val search = chunks.firstOrNull { it.first == "xpui-routes-search" }
        assertNotNull(search)
        assertEquals("https://open.spotifycdn.com/cdn/build/web-player/xpui-routes-search.ab4e4c63.js", search.second)
        val read = SpotifyWebPlayer.bundlesToRead(front, js)
        assertTrue(read.first().contains("/web-player."))
        assertTrue(read.size <= 8)
        assertTrue(read.any { it.contains("xpui-routes-search") })
    }

    @Test
    fun pathfinderAnswers() {
        val lib =
            SpotifyParsers.playlists(
                SpotifyParsers.parse(
                    """{"data":{"me":{"libraryV3":{"__typename":"LibraryPage","totalCount":2,"items":[
                    {"item":{"__typename":"PlaylistResponseWrapper","_uri":"spotify:playlist:1111111111111111111111","data":{"__typename":"Playlist","uri":"spotify:playlist:1111111111111111111111","name":"Jalan","ownerV2":{"data":{"name":"Dapz"}},"images":{"items":[{"sources":[{"url":"https://i.scdn.co/image/a","width":640},{"url":"https://i.scdn.co/image/b","width":300},{"url":"https://i.scdn.co/image/c","width":60}]}]}}}},
                    {"item":{"__typename":"FolderResponseWrapper","_uri":"spotify:user:x:folder:1","data":{"__typename":"Folder"}}}]}}}}""",
                ),
            )
        assertEquals(1, lib.items.size)
        assertEquals("Jalan", lib.items.single().name)
        assertEquals("Dapz", lib.items.single().owner)
        assertEquals("https://i.scdn.co/image/b", lib.items.single().coverUrl)
        assertEquals(2, lib.received)

        val page =
            SpotifyParsers.playlistPage(
                SpotifyParsers.parse(
                    """{"data":{"playlistV2":{"__typename":"Playlist","name":"Jalan","content":{"totalCount":3,"items":[
                    {"itemV2":{"__typename":"TrackResponseWrapper","data":{"__typename":"Track","uri":"spotify:track:a","name":"Hati-Hati di Jalan","trackDuration":{"totalMilliseconds":242000},"artists":{"items":[{"profile":{"name":"Tulus"}}]},"albumOfTrack":{"name":"Manusia","uri":"spotify:album:m","coverArt":{"sources":[{"url":"https://i.scdn.co/image/x","width":300}]}}}}},
                    {"itemV2":{"__typename":"EpisodeOrChapterResponseWrapper","data":{"__typename":"Episode"}}},
                    {"itemV2":{"__typename":"TrackResponseWrapper","data":{"__typename":"RestrictedContent"}}}]}}}}""",
                ),
            )
        assertEquals(1, page.tracks.size)
        assertEquals(2, page.skipped)
        assertEquals(3, page.received)
        assertEquals(242000L, page.tracks.single().durationMs)
        assertEquals("Manusia", page.tracks.single().album)

        val liked =
            SpotifyParsers.likedPage(
                SpotifyParsers.parse(
                    """{"data":{"me":{"library":{"tracks":{"__typename":"UserLibraryTrackPage","totalCount":1,"items":[
                    {"addedAt":{"isoString":"2026-01-01T00:00:00Z"},"track":{"_uri":"spotify:track:b","data":{"__typename":"Track","name":"Monokrom","duration":{"totalMilliseconds":213000},"artists":{"items":[{"profile":{"name":"Tulus"}}]}}}}]}}}}}""",
                ),
            )
        assertEquals("spotify:track:b", liked.tracks.single().uri)
        assertEquals(213000L, liked.tracks.single().durationMs)

        assertEquals(
            "https://canvaz.scdn.co/upload/artist/x/video/y.cnvs.mp4",
            SpotifyParsers.canvasUrl(SpotifyParsers.parse("""{"data":{"trackUnion":{"__typename":"Track","canvas":{"url":"https://canvaz.scdn.co/upload/artist/x/video/y.cnvs.mp4","type":"VIDEO_LOOPING"}}}}""")),
        )
        val token = SpotifyParsers.tokenAnswer("""{"clientId":"abc","accessToken":"BQX","accessTokenExpirationTimestampMs":4102444800000,"isAnonymous":false}""", 1_000L)
        assertNotNull(token?.token)
        assertFalse(token.anonymous)
        assertTrue(SpotifyParsers.tokenAnswer("""{"clientId":"abc","accessToken":"BQX","isAnonymous":true}""")!!.anonymous)
        assertTrue(isRetiredQuery("""{"errors":[{"message":"PersistedQueryNotFound"}]}"""))
    }

    @Test
    fun foldingAndTitleParts() {
        assertEquals("beyonce", TextMatch.normalize("Beyoncé"))
        assertEquals("simon and garfunkel", TextMatch.normalize("Simon & Garfunkel"))
        assertEquals("(live)", TextMatch.fold("【Live】"))
        val a = TextMatch.parts("Shake It Off (Taylor's Version)")
        val b = TextMatch.parts("Shake It Off (Taylor’s Version)")
        assertEquals(a, b)
        assertEquals("shake it off", a.core)
        assertEquals(setOf("version"), a.markers)
        val r = TextMatch.parts("Song - Remastered 2011")
        assertEquals("song", r.core)
        assertTrue(r.markers.isEmpty())
        assertTrue(TextMatch.parts("Song (Radio Edit)").markers.isEmpty())
        assertEquals(setOf("remix"), TextMatch.parts("Song (Remix)").markers)
        assertEquals(setOf("acoustic"), TextMatch.parts("Song - Acoustic Version").markers)
        assertEquals(setOf("live"), TextMatch.parts("Song (ライブ)").markers)
        assertEquals(setOf("sped", "part2"), TextMatch.parts("Song (Sped Up) [Part 2]").markers)
        assertEquals("song", TextMatch.parts("Tulus - Song (Official Music Video)", listOf("Tulus")).core)
        assertEquals("song", TextMatch.parts("Song (feat. Someone)").core)
        assertEquals("song", TextMatch.parts("Song feat. Someone").core)
    }

    @Test
    fun cleanTitle() {
        assertEquals("Yesterday", TextMatch.cleanTitle("Yesterday - Remastered 2009"))
        assertEquals("Hey Jude", TextMatch.cleanTitle("Hey Jude [Remastered 2015]"))
        assertEquals("Song", TextMatch.cleanTitle("Song (feat. X)"))
        assertEquals("Song", TextMatch.cleanTitle("Song feat. X"))
        assertEquals("Song (Remix)", TextMatch.cleanTitle("Song (Remix)"))
        assertEquals("Bohemian Rhapsody", TextMatch.cleanTitle("Bohemian Rhapsody - 2011 Remaster"))
    }

    @Test
    fun canvasMatchIsStrict() {
        val song = PlayingSong("Shake It Off", listOf("Taylor Swift"), "1989", 219)
        fun t(title: String, artist: String, sec: Int, album: String? = null) = SpotifyTrack(title, listOf(artist), album, sec * 1000L)
        assertTrue(CanvasMatch.accepts(song, t("Shake It Off", "Taylor Swift", 219)))
        assertFalse(CanvasMatch.accepts(song, t("Shake It Off (Taylor's Version)", "Taylor Swift", 219)))
        assertFalse(CanvasMatch.accepts(song, t("Shake It Off - Piano Version", "Taylor Swift", 219)))
        assertFalse(CanvasMatch.accepts(song, t("Shake It Off", "Taylor Swift Tribute", 219)))
        assertFalse(CanvasMatch.accepts(song, t("Shake It Off", "Taylor Swift", 260)))
        assertTrue(CanvasMatch.accepts(song, t("Shake It Off - Remastered", "Taylor Swift", 230)))
        val drake = PlayingSong("Hotline Bling", listOf("Drake"), null, 267)
        assertFalse(CanvasMatch.accepts(drake, t("Hotline Bling", "Drake Bell", 267)))
        assertTrue(CanvasMatch.accepts(PlayingSong("Mrs Robinson", listOf("Simon & Garfunkel"), null, 244), t("Mrs. Robinson", "Simon & Garfunkel", 244)))
        assertTrue(CanvasMatch.accepts(PlayingSong("Paint It Black", listOf("Rolling Stones"), null, 224), t("Paint It, Black", "The Rolling Stones", 224)))
        val ranked = CanvasMatch.rank(song, listOf(t("Shake It Off", "Taylor Swift", 230, "Other"), t("Shake It Off", "Taylor Swift", 219, "1989"), t("Shake It Off", "Taylor Swift", 220)))
        assertEquals("1989", ranked.first().album)
        assertEquals("shake it off taylor swift", CanvasMatch.searchQuery(song))
    }

    @Test
    fun similarity() {
        assertEquals(1.0, TextMatch.wordOverlap("a b c", "a b c"))
        assertTrue(TextMatch.letterPairs("monokrom", "monocrom") > 0.6)
        assertTrue(TextMatch.isWordPrefix("hati hati", "hati hati di jalan"))
        assertFalse(TextMatch.isWordPrefix("hat", "hat trick"))
        assertTrue(TextMatch.sameArtist(listOf("Tulus"), listOf("TULUS - Topic")))
        assertTrue(TextMatch.sameArtist(listOf("The Weeknd"), listOf("Weeknd")))
        assertTrue(TextMatch.sameArtist(listOf("Daft Punk, Pharrell Williams"), listOf("Pharrell Williams")))
        assertFalse(TextMatch.sameArtist(listOf("Drake"), listOf("Drake Bell")))
    }
}
