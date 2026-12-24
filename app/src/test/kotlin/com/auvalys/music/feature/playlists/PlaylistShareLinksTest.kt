package com.auvalys.music.feature.playlists

import com.auvalys.music.core.seal.SealTestVault
import com.auvalys.music.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** Shared playlist links `<server>/p/<CODE>` (contract b56 3.3): tolerant reading, nothing else accepted. */
class PlaylistShareLinksTest {
    @get:Rule val vault = SealTestVault.rule()

    @Test
    fun theLinkGivesItsCode() {
        assertEquals("K7P2QX9M", PlaylistCodes.fromLink("https://srv.auvalys.id/p/K7P2QX9M"))
        assertEquals("lower case code", "K7P2QX9M", PlaylistCodes.fromLink("https://srv.auvalys.id/p/k7p2qx9m"))
        assertEquals("host in capitals", "K7P2QX9M", PlaylistCodes.fromLink("HTTPS://SRV.AUVALYS.ID/p/K7P2QX9M"))
        assertEquals("trailing slash", "K7P2QX9M", PlaylistCodes.fromLink("https://srv.auvalys.id/p/K7P2QX9M/"))
        assertEquals("query", "K7P2QX9M", PlaylistCodes.fromLink("https://srv.auvalys.id/p/K7P2QX9M?utm_source=wa"))
        assertEquals("fragment", "K7P2QX9M", PlaylistCodes.fromLink("https://srv.auvalys.id/p/K7P2QX9M#top"))
        assertEquals("http", "K7P2QX9M", PlaylistCodes.fromLink("http://srv.auvalys.id/p/K7P2QX9M"))
        assertEquals("without scheme", "K7P2QX9M", PlaylistCodes.fromLink("srv.auvalys.id/p/K7P2QX9M"))
        assertEquals("spaces around", "K7P2QX9M", PlaylistCodes.fromLink("  https://srv.auvalys.id/p/K7P2QX9M \n"))
    }

    @Test
    fun invalidCodesAndOtherLinksAreRefused() {
        assertNull("too short", PlaylistCodes.fromLink("https://srv.auvalys.id/p/K7P2QX9"))
        assertNull("too long", PlaylistCodes.fromLink("https://srv.auvalys.id/p/K7P2QX9MM"))
        assertNull("O is not in the alphabet", PlaylistCodes.fromLink("https://srv.auvalys.id/p/K7P2QX9O"))
        assertNull("no code", PlaylistCodes.fromLink("https://srv.auvalys.id/p/"))
        assertNull("a room link", PlaylistCodes.fromLink("https://srv.auvalys.id/r/K7P2QX9M"))
        assertNull("a Titik Temu link", PlaylistCodes.fromLink("https://srv.auvalys.id/t/K7P2QX9M"))
        assertNull("other host", PlaylistCodes.fromLink("https://evil.example/p/K7P2QX9M"))
        assertNull("look-alike host", PlaylistCodes.fromLink("https://srv.auvalys.id.evil.example/p/K7P2QX9M"))
        assertNull("deeper path", PlaylistCodes.fromLink("https://srv.auvalys.id/px/K7P2QX9M"))
        assertNull("a YouTube playlist", PlaylistCodes.fromLink("https://music.youtube.com/playlist?list=PL123"))
        assertNull(PlaylistCodes.fromLink(null))
        assertNull(PlaylistCodes.fromLink("https://srv.auvalys.id/p/" + "A".repeat(600)))
    }

    @Test
    fun theLinkIsFoundInsideSharedText() {
        assertEquals("K7P2QX9M", PlaylistCodes.findIn("Dengar playlist Pagi di Auvalys: https://srv.auvalys.id/p/K7P2QX9M"))
        assertEquals("with a query, mid-sentence", "K7P2QX9M", PlaylistCodes.findIn("cek srv.auvalys.id/p/k7p2qx9m?x=1 ya"))
        assertNull("a room invite is not a playlist", PlaylistCodes.findIn("Dengar bersama aku di Auvalys: https://srv.auvalys.id/r/K7P2QX9M"))
        assertNull("no link", PlaylistCodes.findIn("Playlist Pagi, kodenya K7P2QX9M"))
        assertNull(PlaylistCodes.findIn(null))
    }

    @Test
    fun theLinkOfACodeAndItsRoute() {
        assertEquals("https://srv.auvalys.id/p/K7P2QX9M", PlaylistCodes.link("K7P2QX9M"))
        assertEquals(Route.Feature(PlaylistScreens.SHARED, mapOf("code" to "K7P2QX9M")), PlaylistLinks.routeFor("https://srv.auvalys.id/p/k7p2qx9m/"))
        assertEquals(Route.Feature(PlaylistScreens.SHARED, mapOf("code" to "K7P2QX9M")), PlaylistLinks.routeForText("Dengar playlist Pagi di Auvalys: https://srv.auvalys.id/p/K7P2QX9M"))
        assertNull(PlaylistLinks.routeFor("https://srv.auvalys.id/r/K7P2QX9M"))
    }

    @Test
    fun aClosedVaultReadsAndWritesNoLink() {
        SealTestVault.closed()
        assertNull(PlaylistCodes.link("K7P2QX9M"))
        assertNull(PlaylistCodes.fromLink("https://srv.auvalys.id/p/K7P2QX9M"))
        assertNull(PlaylistCodes.findIn("https://srv.auvalys.id/p/K7P2QX9M"))
    }
}
