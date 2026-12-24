package com.auvalys.engine

import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Track
import com.auvalys.engine.parse.durationSeconds
import com.auvalys.engine.parse.parseAlbum
import com.auvalys.engine.parse.parseArtist
import com.auvalys.engine.parse.parseHome
import com.auvalys.engine.parse.parsePlaylist
import com.auvalys.engine.parse.parseQueue
import com.auvalys.engine.parse.parseSearch
import com.auvalys.engine.parse.parseSuggestions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Parsers against real YouTube Music answers saved on 24 Nov 2026 (Indonesian locale). */
class ParsersTest {
    private fun fixture(name: String): JsonElement =
        Json.parseToJsonElement(javaClass.getResource("/fixtures/$name.json")!!.readText())

    @Test
    fun durations() {
        assertEquals(242, durationSeconds("4.02"))
        assertEquals(242, durationSeconds("4:02"))
        assertEquals(3723, durationSeconds("1:02:03"))
        assertEquals(null, durationSeconds("2022"))
        assertEquals(null, durationSeconds("332 jt"))
    }

    @Test
    fun songSearch() {
        val page = parseSearch(fixture("search-songs"))
        val songs = page.shelves.single().items.filterIsInstance<Track>()
        assertEquals(20, songs.size)
        val first = songs.first()
        assertEquals("E7kHvjvU6JY", first.videoId)
        assertEquals("Hati-Hati di Jalan", first.title)
        assertEquals("Tulus", first.artists.single().name)
        assertEquals("UC_DHlXllTSMB8pTC38_leFg", first.artists.single().id)
        assertEquals("MPREb_7FNmIeIV9kf", first.album?.id)
        assertEquals(242, first.durationSec)
        assertTrue(!first.isVideo)
        assertTrue(first.thumbnails.isNotEmpty())
        assertNotNull(page.shelves.single().continuation)
    }

    @Test
    fun allSearch() {
        val page = parseSearch(fixture("search-all"))
        val top = page.top as Track
        assertEquals("9II3OGZETo4", top.videoId)
        assertTrue(top.isVideo)
        val items = page.shelves.flatMap { it.items }
        val song = items.filterIsInstance<Track>().first { it.videoId == "E7kHvjvU6JY" }
        assertEquals("Tulus", song.artists.single().name)
        val artist = items.filterIsInstance<Artist>().first()
        assertEquals("UC_DHlXllTSMB8pTC38_leFg", artist.browseId)
    }

    @Test
    fun albumAndArtistSearch() {
        val albums = parseSearch(fixture("search-albums")).shelves.flatMap { it.items }.filterIsInstance<Album>()
        assertTrue(albums.size >= 10)
        assertEquals("Monokrom", albums.first().title)
        assertEquals(2016, albums.first().year)
        assertEquals("Tulus", albums.first().artists.single().name)
        val artists = parseSearch(fixture("search-artists")).shelves.flatMap { it.items }.filterIsInstance<Artist>()
        assertEquals("Tulus", artists.first().title)
        val playlists = parseSearch(fixture("search-playlists")).shelves.flatMap { it.items }.filterIsInstance<Playlist>()
        assertTrue(playlists.isNotEmpty())
        assertTrue(playlists.all { !it.playlistId.startsWith("VL") })
    }

    @Test
    fun suggestions() {
        val s = parseSuggestions(fixture("suggestions"))
        assertEquals("tulus", s.queries.first())
        assertTrue(s.queries.size >= 3)
    }

    @Test
    fun home() {
        val page = parseHome(fixture("home"))
        // the first answer holds a few shelves, the rest come through the continuation
        assertTrue(page.shelves.size >= 2, "shelves: ${page.shelves.size}")
        assertNotNull(page.continuation)
        assertTrue(page.shelves.all { it.items.isNotEmpty() })
        assertNotNull(page.shelves.first().title)
    }

    @Test
    fun album() {
        val page = parseAlbum(fixture("album"), "MPREb_7FNmIeIV9kf")
        assertEquals("Manusia", page.album.title)
        assertEquals("Tulus", page.album.artists.single().name)
        assertEquals(2022, page.album.year)
        assertEquals(10, page.tracks.size)
        assertEquals("Tujuh Belas", page.tracks.first().title)
        assertEquals(255, page.tracks.first().durationSec)
        assertTrue(page.tracks.all { it.album?.id == "MPREb_7FNmIeIV9kf" && it.artists.isNotEmpty() })
        assertTrue(page.playlistId!!.startsWith("OLAK5uy_"))
        assertNotNull(page.summary)
    }

    @Test
    fun artist() {
        val page = parseArtist(fixture("artist"), "UC_DHlXllTSMB8pTC38_leFg")
        assertEquals("Tulus", page.artist.title)
        assertTrue(page.artist.thumbnails.isNotEmpty())
        val songs = page.shelves.first().items.filterIsInstance<Track>()
        assertTrue(songs.isNotEmpty())
        assertTrue(page.shelves.any { s -> s.items.any { it is Album } })
        assertNotNull(page.shelves.first().more?.browseId)
    }

    @Test
    fun playlist() {
        val page = parsePlaylist(fixture("playlist"), "PL6X4s0s-0KPRZ3k2NT8ZphE1YWA9xJCj6")
        assertTrue(page.playlist.title.isNotEmpty())
        assertTrue(page.tracks.size >= 2)
        assertEquals("QRXJ2eUCaNc", page.tracks[1].videoId)
        assertEquals("Mahalini", page.tracks[1].artists.single().name)
        assertEquals(246, page.tracks[1].durationSec)
    }

    @Test
    fun queue() {
        val q = parseQueue(fixture("next-radio"))
        assertEquals(50, q.tracks.size)
        assertEquals(0, q.current)
        assertEquals("E7kHvjvU6JY", q.tracks.first().videoId)
        assertEquals("Manusia", q.tracks.first().album?.title)
        assertNotNull(q.continuation)
        assertTrue(q.lyricsBrowseId!!.startsWith("MPLY"))
        assertTrue(q.relatedBrowseId!!.startsWith("MPTR"))
    }
}
