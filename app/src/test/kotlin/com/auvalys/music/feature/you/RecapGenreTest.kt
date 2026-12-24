package com.auvalys.music.feature.you

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The genres of a recap (b58): genre names fold into buckets, artists' listening is spread over their genres. */
class RecapGenreTest {
    @Test
    fun namesFoldIntoBuckets() {
        assertEquals(Genre.INDIE, RecapGenres.bucketOf("indie pop"))
        assertEquals(Genre.INDIE, RecapGenres.bucketOf("Indie rock"))
        assertEquals(Genre.INDIE, RecapGenres.bucketOf("bedroom pop"))
        assertEquals(Genre.ROCK, RecapGenres.bucketOf("alternative rock"))
        assertEquals(Genre.ROCK, RecapGenres.bucketOf("post-punk revival"))
        assertEquals(Genre.ROCK, RecapGenres.bucketOf("garage rock"))
        assertEquals(Genre.POP, RecapGenres.bucketOf("synth-pop"))
        assertEquals(Genre.POP, RecapGenres.bucketOf("electropop"))
        assertEquals(Genre.RNB, RecapGenres.bucketOf("contemporary R&B"))
        assertEquals(Genre.RNB, RecapGenres.bucketOf("soul"))
        assertEquals(Genre.HIPHOP, RecapGenres.bucketOf("hip hop music"))
        assertEquals(Genre.KPOP, RecapGenres.bucketOf("K-pop"))
        assertEquals(Genre.JPOP, RecapGenres.bucketOf("J-pop"))
        assertEquals(Genre.DANGDUT, RecapGenres.bucketOf("Pop koplo"))
        assertEquals(Genre.DANGDUT, RecapGenres.bucketOf("Jaranan dangdut"))
        assertEquals(Genre.POP_JAWA, RecapGenres.bucketOf("Java-pop"))
        assertEquals(Genre.CAMPURSARI, RecapGenres.bucketOf("campursari"))
        assertEquals(Genre.FOLK, RecapGenres.bucketOf("folk-pop"))
        assertEquals(Genre.FOLK, RecapGenres.bucketOf("singer-songwriter"))
        assertEquals(Genre.METAL, RecapGenres.bucketOf("black metal"))
        assertEquals(Genre.ELECTRONIC, RecapGenres.bucketOf("electronic dance music"))
        assertEquals(Genre.LOFI, RecapGenres.bucketOf("lo-fi music"))
        assertEquals(Genre.JAZZ, RecapGenres.bucketOf("jazz"))
        assertEquals(Genre.REGGAE, RecapGenres.bucketOf("reggae"))
        assertEquals(Genre.LATIN, RecapGenres.bucketOf("reggaeton"))
        assertEquals(Genre.RELIGI, RecapGenres.bucketOf("nasheed"))
        assertNull(RecapGenres.bucketOf("lounge music"))
        assertNull(RecapGenres.bucketOf("science fiction"))
        assertNull(RecapGenres.bucketOf("soundtrack"))
    }

    @Test
    fun popFollowsWhereTheArtistIsFrom() {
        assertEquals(Genre.POP_ID, RecapGenres.bucketOf("pop music", Origin.ID))
        assertEquals(Genre.KPOP, RecapGenres.bucketOf("pop music", Origin.KR))
        assertEquals(Genre.JPOP, RecapGenres.bucketOf("pop music", Origin.JP))
        assertEquals(Genre.POP, RecapGenres.bucketOf("pop music", Origin.OTHER))
        assertEquals(Genre.POP, RecapGenres.bucketOf("pop music"))
        // only pop changes: rock stays rock
        assertEquals(Genre.ROCK, RecapGenres.bucketOf("pop rock", Origin.ID))
    }

    @Test
    fun anArtistsGenresAreShares() {
        val happy = RecapGenres.artistShares(listOf("pop music", "dangdut", "campursari", "koplo", "Java-pop", "Jaranan dangdut", "Pop koplo"), Origin.ID)
        assertEquals(4f / 7f, happy.getValue(Genre.DANGDUT), 0.001f)
        assertEquals(1f, happy.values.sum(), 0.001f)
        assertTrue(RecapGenres.artistShares(listOf("lounge music"), Origin.OTHER).isEmpty())
    }

    @Test
    fun theRecapsGenres() {
        val indie = mapOf(Genre.INDIE to 1f)
        val rock = mapOf(Genre.ROCK to 1f)
        val mixed = mapOf(Genre.INDIE to 0.5f, Genre.POP to 0.5f)
        val r = RecapGenres.combine(listOf(900L to indie, 600L to rock, 400L to mixed, 300L to emptyMap()), 2200L)
        assertEquals(Genre.INDIE, r.lead)
        assertEquals(listOf(Genre.INDIE, Genre.ROCK, Genre.POP), r.top.map { it.genre })
        assertEquals(100, r.top.sumOf { it.percent })
        assertEquals(1900f / 2200f, r.knownShare, 0.001f)
        // a genre counts as one of "many" from 12 %: pop has 10
        assertEquals(2, r.distinct)
    }

    @Test
    fun tooLittleKnownShowsNothing() {
        val r = RecapGenres.combine(listOf(100L to mapOf(Genre.POP to 1f)), 1000L)
        assertTrue(r.top.isEmpty())
        assertEquals(-1, r.distinct)
        assertTrue(RecapGenres.combine(emptyList(), 1000L).top.isEmpty())
    }

    @Test
    fun smallSharesAreNotListedAndTiesGoByOrder() {
        val r = RecapGenres.combine(listOf(500L to mapOf(Genre.ROCK to 1f), 500L to mapOf(Genre.INDIE to 1f), 50L to mapOf(Genre.JAZZ to 1f)), 1050L)
        // equal: INDIE comes before ROCK in the list of buckets
        assertEquals(Genre.INDIE, r.lead)
        assertEquals(2, r.top.size)
    }
}
