package com.auvalys.engine

import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Track
import com.auvalys.engine.parse.albumOfPlaylist
import com.auvalys.engine.parse.countOf
import com.auvalys.engine.parse.linkOf
import com.auvalys.engine.parse.parseArtist
import com.auvalys.engine.parse.parseBrowsePage
import com.auvalys.engine.parse.parseItemsPage
import com.auvalys.engine.parse.parseMoods
import com.auvalys.engine.parse.parseNewReleases
import com.auvalys.engine.parse.parsePodcast
import com.auvalys.engine.parse.parsePodcastMore
import com.auvalys.engine.parse.parseSearch
import com.auvalys.engine.parse.wordDurationSeconds
import com.auvalys.engine.json.at
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Explore, charts, podcasts and link parsers against real answers saved on 24 Nov 2026 (Indonesian locale, signed out). */
class ExploreParsersTest {
    private fun fixture(name: String): JsonElement =
        Json.parseToJsonElement(javaClass.getResource("/fixtures/$name.json")!!.readText())

    @Test
    fun spelledOutLengths() {
        assertEquals(32 * 60, wordDurationSeconds("32 mnt"))
        assertEquals(3600 + 5 * 60, wordDurationSeconds("1 jam 5 mnt"))
        assertEquals(3600 + 5 * 60, wordDurationSeconds("1 hr 5 min"))
        assertEquals(45, wordDurationSeconds("45 dtk"))
        assertNull(wordDurationSeconds("26 Okt"))
        assertEquals(12, countOf("12 lagu"))
        assertEquals(1234, countOf("1.234 songs"))
    }

    @Test
    fun moods() {
        val groups = parseMoods(fixture("moods"))
        assertEquals(2, groups.size)
        assertEquals("Mood & momen", groups[0].title)
        assertEquals(12, groups[0].moods.size)
        val first = groups[0].moods.first()
        assertEquals("Bepergian", first.title)
        assertEquals("FEmusic_moods_and_genres_category", first.link.browseId)
        assertNotNull(first.link.params)
        assertNotNull(first.color)
        assertTrue(groups[1].moods.size >= 20)
    }

    @Test
    fun moodCategory() {
        val page = parseBrowsePage(fixture("mood-category"))
        assertEquals("Bepergian", page.title)
        assertTrue(page.shelves.size >= 3)
        assertTrue(page.shelves.all { it.items.isNotEmpty() && it.title != null })
    }

    @Test
    fun charts() {
        val page = parseBrowsePage(fixture("charts"))
        assertEquals("Tangga lagu", page.title)
        val playlists = page.shelves.flatMap { it.items }.filterIsInstance<Playlist>()
        assertTrue(playlists.isNotEmpty())
        assertTrue(playlists.all { !it.playlistId.startsWith("VL") })
        val artists = page.shelves.flatMap { it.items }.filterIsInstance<Artist>()
        assertTrue(artists.size >= 5)
        assertEquals("Denny Caknan", artists.first().title)
    }

    @Test
    fun newReleases() {
        val albums = parseNewReleases(fixture("new-releases-albums"))
        assertTrue(albums.size >= 10)
        assertTrue(albums.all { it.browseId.startsWith("MPREb_") })
        assertTrue(albums.first().artists.isNotEmpty())
        val page = parseBrowsePage(fixture("new-releases"))
        assertTrue(page.shelves.any { s -> s.items.any { it is Album } })
    }

    @Test
    fun podcastPage() {
        val page = parsePodcast(fixture("podcast"), "MPSPPL46tkHPQTUkPICjkl6lWxOOSj6i1nlawh")
        assertEquals("Canadian Army Podcast", page.podcast.title)
        assertTrue(page.podcast.isPodcast)
        assertEquals("PL46tkHPQTUkPICjkl6lWxOOSj6i1nlawh", page.podcast.realPlaylistId)
        assertEquals("Canadian Army", page.podcast.author?.name)
        assertEquals("UCuOC2Lux7ptUp-Wg9HTI13A", page.podcast.author?.id)
        assertEquals(8, page.episodes.size)
        val first = page.episodes.first()
        assertEquals("hDe8dQO0ELY", first.videoId)
        assertTrue(first.isEpisode)
        assertEquals(32 * 60, first.durationSec)
        assertNotNull(first.description)
        assertEquals("MPSPPL46tkHPQTUkPICjkl6lWxOOSj6i1nlawh", first.album?.id)
        assertNotNull(page.continuation)
        assertNotNull(page.description)
        assertEquals(false, page.saved)
        val (more, _) = parsePodcastMore(fixture("podcast-more"))
        assertTrue(more.isNotEmpty())
        assertTrue(more.all { it.isEpisode })
    }

    @Test
    fun podcastAndEpisodeSearch() {
        val shows = parseSearch(fixture("search-podcasts")).shelves.flatMap { it.items }
        assertEquals(8, shows.size)
        assertTrue(shows.all { it is Playlist && it.isPodcast && it.playlistId.startsWith("MPSP") })
        assertEquals("Channel 4 News", (shows.first() as Playlist).author?.name)
        val episodes = parseSearch(fixture("search-episodes")).shelves.flatMap { it.items }.filterIsInstance<Track>()
        assertEquals(8, episodes.size)
        assertTrue(episodes.all { it.isEpisode && !it.isVideo })
        assertEquals("6QyRGE6Cg8E", episodes.first().videoId)
        assertTrue(episodes.first().album!!.id!!.startsWith("MPSP"))
        assertEquals("Raditya Dika", episodes.first().album?.title)
    }

    @Test
    fun artistMorePage() {
        val page = parseItemsPage(fixture("artist-more"))
        assertEquals("Tulus", page.title)
        assertEquals(12, page.items.size)
        assertTrue(page.items.all { it is Album })
        assertEquals("Teh Hijau", page.items.first().title)
    }

    @Test
    fun artistSubscribeDetails() {
        val page = parseArtist(fixture("artist"), "UC_DHlXllTSMB8pTC38_leFg")
        assertEquals(false, page.subscribed)
        assertEquals("UCRggxhdYIz0zSvUgJmCWMGg", page.channelId)
        assertTrue(page.monthlyListeners!!.contains("jt"))
        assertNotNull(page.subscribers)
    }

    @Test
    fun albumPlaylistsResolveToTheirAlbum() {
        assertEquals("MPREb_7FNmIeIV9kf", albumOfPlaylist(fixture("album-playlist")))
        // a chart list also uses an OLAK id, but its songs come from many albums
        assertNull(albumOfPlaylist(fixture("chart-playlist")))
    }

    @Test
    fun resolvedLinks() {
        val link = linkOf(fixture("resolve-channel").at("endpoint"))
        assertEquals("UC_DHlXllTSMB8pTC38_leFg", link?.browseId)
        assertEquals("MUSIC_PAGE_TYPE_ARTIST", link?.pageType)
    }

    @Test
    fun manySongsInOneRequest() {
        val tracks = com.auvalys.engine.parse.parseQueueItems(fixture("get-queue"))
        assertEquals(listOf("E7kHvjvU6JY", "QRXJ2eUCaNc", "kJQP7kiw5Fk"), tracks.map { it.videoId })
        assertEquals("Hati-Hati di Jalan", tracks.first().title)
        assertTrue(tracks.all { it.artists.isNotEmpty() && it.durationSec != null })
    }

    @Test
    fun songDetails() {
        val d = com.auvalys.engine.parse.parseSongDetails(fixture("player-details"), "E7kHvjvU6JY")!!
        assertEquals("Hati-Hati di Jalan", d.title)
        assertTrue(d.description!!.contains("TulusCompany"))
        assertTrue(d.views!! > 1_000_000)
        assertEquals(242, d.durationSec)
    }
}

