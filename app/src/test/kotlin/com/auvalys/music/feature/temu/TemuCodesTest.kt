package com.auvalys.music.feature.temu

import com.auvalys.music.core.seal.SealTestVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** Invite codes and links (TITIK-TEMU.md 3 and 6): tolerant reading, nothing but the 31 code characters accepted. */
class TemuCodesTest {
    @get:Rule val vault = SealTestVault.rule()

    @Test
    fun aCodeIsReadWithoutCaseSpacesAndDashes() {
        assertEquals("plain code", "K7P2QX9M", TemuCodes.normalize("K7P2QX9M"))
        assertEquals("lower case", "K7P2QX9M", TemuCodes.normalize("k7p2qx9m"))
        assertEquals("spaces and dashes", "K7P2QX9M", TemuCodes.normalize("  k7p2 - qx9m "))
        assertEquals("the shown form", "K7P2QX9M", TemuCodes.normalize(TemuCodes.pretty("K7P2QX9M")))
        assertEquals("en dash from a keyboard", "K7P2QX9M", TemuCodes.normalize("K7P2–QX9M"))
    }

    @Test
    fun anythingElseIsNotACode() {
        assertNull("too short", TemuCodes.normalize("K7P2QX9"))
        assertNull("too long", TemuCodes.normalize("K7P2QX9MM"))
        assertNull("letter O is not in the alphabet", TemuCodes.normalize("K7P2QX9O"))
        assertNull("digit 1 is not in the alphabet", TemuCodes.normalize("K7P2QX91"))
        assertNull("letters I and L are not in the alphabet", TemuCodes.normalize("KIPLQX9M"))
        assertNull("other signs", TemuCodes.normalize("K7P2_QX9M"))
        assertNull("empty", TemuCodes.normalize(""))
        assertNull("null", TemuCodes.normalize(null))
    }

    @Test
    fun theHttpsLinkGivesItsCode() {
        assertEquals("link", "K7P2QX9M", TemuCodes.fromLink("https://srv.auvalys.id/t/K7P2QX9M"))
        assertEquals("host in capitals", "K7P2QX9M", TemuCodes.fromLink("HTTPS://SRV.AUVALYS.ID/t/k7p2qx9m"))
        assertEquals("trailing slash", "K7P2QX9M", TemuCodes.fromLink("https://srv.auvalys.id/t/K7P2QX9M/"))
        assertEquals("query and fragment", "K7P2QX9M", TemuCodes.fromLink("https://srv.auvalys.id/t/K7P2QX9M?utm=wa#x"))
        assertEquals("without scheme", "K7P2QX9M", TemuCodes.fromLink("srv.auvalys.id/t/K7P2QX9M"))
    }

    @Test
    fun theAppLinkGivesItsCode() {
        assertEquals("auvalys://temu", "K7P2QX9M", TemuCodes.fromLink("auvalys://temu/K7P2QX9M"))
        assertEquals("auvalys://temu lower case", "K7P2QX9M", TemuCodes.fromLink("auvalys://temu/k7p2qx9m"))
    }

    @Test
    fun otherLinksAreRefused() {
        assertNull("other host", TemuCodes.fromLink("https://evil.example/t/K7P2QX9M"))
        assertNull("look-alike host", TemuCodes.fromLink("https://srv.auvalys.id.evil.example/t/K7P2QX9M"))
        assertNull("other path", TemuCodes.fromLink("https://srv.auvalys.id/x/K7P2QX9M"))
        assertNull("sync link", TemuCodes.fromLink("auvalys://sync?v=1"))
        assertNull("bad code in a link", TemuCodes.fromLink("https://srv.auvalys.id/t/K7P2"))
    }

    @Test
    fun parseTakesALinkOrABareCode() {
        assertEquals("bare", "K7P2QX9M", TemuCodes.parse("k7p2-qx9m"))
        assertEquals("link", "K7P2QX9M", TemuCodes.parse(" https://srv.auvalys.id/t/K7P2QX9M "))
        assertNull("junk", TemuCodes.parse("hello"))
    }

    @Test
    fun theLinkIsFoundInsideSharedText() {
        val text = "Gabung ke Titik Temu aku di Auvalys: https://srv.auvalys.id/t/K7P2QX9M"
        assertEquals("share text", "K7P2QX9M", TemuCodes.findIn(text))
        assertEquals("app link in text", "K7P2QX9M", TemuCodes.findIn("buka auvalys://temu/K7P2QX9M ya"))
        assertNull("no link", TemuCodes.findIn("Gabung ke Titik Temu aku, kodenya rahasia"))
        assertNull("youtube link", TemuCodes.findIn("https://music.youtube.com/watch?v=abc"))
    }

    @Test
    fun theLinkAndThePrettyFormAreAsTheContractSays() {
        assertEquals("link", "https://srv.auvalys.id/t/K7P2QX9M", TemuCodes.link("K7P2QX9M"))
        assertEquals("pretty", "K7P2 QX9M", TemuCodes.pretty("K7P2QX9M"))
        assertEquals("alphabet size", 31, TemuCodes.ALPHABET.length)
    }
}
