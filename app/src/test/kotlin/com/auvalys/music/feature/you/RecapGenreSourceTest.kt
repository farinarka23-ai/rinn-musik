package com.auvalys.music.feature.you

import com.auvalys.engine.mix.Lang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading Wikidata's answers and the local guess (b58). The answers below have the shape Wikidata sends. */
class RecapGenreSourceTest {
    private val search =
        """
        {"searchinfo":{"search":"Tulus"},"search":[
          {"id":"Q19744463","label":"Tulus","description":"Indonesian singer-songwriter","match":{"type":"label","language":"en","text":"Tulus"}},
          {"id":"Q2459591","label":"Tulus","description":"Norwegian black metal band","match":{"type":"label","language":"en","text":"Tulus"}},
          {"id":"Q99","label":"Tulus Rusydi","match":{"type":"label","language":"en","text":"Tulus Rusydi"}}
        ],"success":1}
        """.trimIndent()

    private fun row(item: String, kind: String?, country: String?, genre: String): String =
        buildString {
            append("{\"item\":{\"type\":\"uri\",\"value\":\"http://www.wikidata.org/entity/$item\"}")
            if (kind != null) append(",\"kind\":{\"type\":\"uri\",\"value\":\"http://www.wikidata.org/entity/$kind\"}")
            if (country != null) append(",\"country\":{\"type\":\"uri\",\"value\":\"http://www.wikidata.org/entity/$country\"}")
            append(",\"genreLabel\":{\"xml:lang\":\"en\",\"type\":\"literal\",\"value\":\"$genre\"}}")
        }

    private val answer =
        "{\"head\":{\"vars\":[\"item\",\"kind\",\"country\",\"genreLabel\"]},\"results\":{\"bindings\":[" +
            listOf(
                row("Q19744463", "Q5", "Q252", "pop music"),
                row("Q19744463", "Q5", "Q252", "jazz"),
                row("Q2459591", "Q215380", "Q20", "black metal"),
                row("Q16241417", "Q482994", null, "new wave"),
            ).joinToString(",") + "]}}"

    @Test
    fun searchKeepsOnlyExactNames() {
        assertEquals(listOf("Q19744463", "Q2459591"), RecapGenreSource.searchMatches(search, "tulus"))
        assertTrue(RecapGenreSource.searchMatches("{\"search\":[]}", "x").isEmpty())
    }

    @Test
    fun theQueryAnswer() {
        val f = RecapGenreSource.parseQuery(answer)
        val tulus = f.getValue("Q19744463")
        assertTrue(tulus.musician)
        assertEquals(Origin.ID, tulus.origin)
        assertEquals(listOf("pop music", "jazz"), tulus.genres)
        assertEquals(Origin.OTHER, f.getValue("Q2459591").origin)
        // an album is not an artist
        assertTrue(!f.getValue("Q16241417").musician)
    }

    @Test
    fun theRightOneOfTwoNamesakes() {
        val f = RecapGenreSource.parseQuery(answer)
        val ids = listOf("Q2459591", "Q19744463")
        // the shuffle knows the artist sings in Indonesian: the Indonesian singer, not the Norwegian band
        assertEquals(Origin.ID, RecapGenreSource.choose(ids, f, Origin.ID)?.origin)
        // nothing known: Wikidata's order
        assertEquals(listOf("black metal"), RecapGenreSource.choose(ids, f, Origin.UNKNOWN)?.genres)
        assertNull(RecapGenreSource.choose(listOf("Q16241417"), f, Origin.UNKNOWN))
        val shares = RecapGenres.artistShares(RecapGenreSource.choose(ids, f, Origin.ID)!!.genres, Origin.ID)
        assertEquals(0.5f, shares.getValue(Genre.POP_ID), 0.001f)
        assertEquals(0.5f, shares.getValue(Genre.JAZZ), 0.001f)
    }

    @Test
    fun theLocalGuess() {
        assertEquals(Genre.DANGDUT, RecapGenreSource.localFromTitles(listOf("Kartonyono Medot Janji (Koplo Version)", "Satru Koplo", "Ojo Dibandingke")))
        assertEquals(Genre.RELIGI, RecapGenreSource.localFromTitles(listOf("Sholawat Nabi", "Ya Habibal Qolbi")))
        assertEquals(Genre.DJ, RecapGenreSource.localFromTitles(listOf("DJ Kalah Cepat Jedag Jedug", "DJ Tiktok Remix Breakbeat")))
        assertNull(RecapGenreSource.localFromTitles(listOf("About You", "Robbers")))
        assertNull(RecapGenreSource.localFromTitles(emptyList()))
        assertEquals(Genre.KPOP, RecapGenreSource.langGenre(Lang.KOREAN))
        assertEquals(Genre.POP_JAWA, RecapGenreSource.langGenre(Lang.JAVANESE))
        assertEquals(Genre.POP_ID, RecapGenreSource.langGenre(Lang.INDONESIAN))
        assertNull(RecapGenreSource.langGenre(Lang.ENGLISH))
        assertNull(RecapGenreSource.langGenre(null))
    }
}
