package com.auvalys.music.ui.screens.home

import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.Link
import com.auvalys.engine.model.Mood
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Shelf
import com.auvalys.engine.model.Track
import com.auvalys.music.feature.explore.ContentFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The order and the card styles of Beranda's sections (FEATURES 3.3, 3.4; visual spec 2.14). */
class HomeSectionsOrderTest {
    private fun song(id: String, video: Boolean = false) = Track(id, "Lagu $id", isVideo = video)

    private fun songs(prefix: String, n: Int, video: Boolean = false) = List(n) { song("$prefix$it", video) }

    private fun shelf(key: String, items: List<MusicItem>, i: Int) = YtShelf(key, Shelf("Rak $key", items), i, paged = false)

    private val full =
        HomeContent(
            quick = songs("q", 20),
            forgotten = songs("f", 10),
            keepGoing = listOf<MusicItem>(song("k0"), Album("MPREb_a", "Album"), Artist("UCa", "Artis"), song("k1")),
            fresh = List(3) { FreshPick(song("n$it"), song("s$it"), reason = it, plays = 0) },
            community = listOf(CommunityPick(Playlist("PLc", "Komunitas"), songs("c", 4))),
            mixes = listOf(Playlist("PLm", "Mix")),
            moreLike = List(5) { MoreLikeRow("m$it", Artist("UCm$it", "Seed $it"), listOf(Album("MPREb_m$it", "A"), Playlist("PLm$it", "P"))) },
            youtube =
                List(12) { i ->
                    when (i % 3) {
                        0 -> shelf("y$i", songs("ys$i", 6), i)
                        1 -> shelf("y$i", listOf(Album("MPREb_y$i", "A"), Playlist("PLy$i", "P"), Artist("UCy$i", "R")), i)
                        else -> shelf("y$i", songs("yv$i", 4, video = true), i)
                    }
                },
            moods = listOf(Mood("Santai", Link("FEmood"))),
        )

    private fun build(content: HomeContent = full) = HomeSections.build(content, emptyList(), ContentFilter.NONE, randomOrder = false, seed = 1L)

    @Test
    fun yoursFirstThenDiscoveryThenMoods() {
        val kinds = build().map { it.kind }.distinct()
        assertEquals(
            listOf(SecKind.KEEP, SecKind.QUICK, SecKind.DIAL, SecKind.MIXES, SecKind.FORGOTTEN, SecKind.FRESH, SecKind.MORE_LIKE, SecKind.COMMUNITY, SecKind.YT_SONGS, SecKind.YT_CARDS, SecKind.MOODS),
            kinds,
        )
    }

    @Test
    fun communityBreaksTheRunOfMoreLikeRowsAfterTheThird() {
        val keys = build().map { it.key }
        val community = keys.indexOf("community")
        assertEquals(listOf("more:m0", "more:m1", "more:m2"), keys.subList(community - 3, community))
        assertEquals("more:m3", keys[community + 1])
    }

    @Test
    fun youtubeShelvesKeepTheirOrderAndLaterPagesComeAfterMoods() {
        val keys = build().map { it.key }
        val yt = keys.filter { it.startsWith("y") }
        assertEquals((0 until 12).map { "y$it" }, yt)
        val moods = keys.indexOf("moods")
        // shelves 0..10 weigh 20..10 and come before the moods (a tie keeps the shelf first), 11 comes after
        assertTrue(keys.indexOf("y10") < moods)
        assertTrue(keys.indexOf("y11") > moods)
    }

    @Test
    fun onlyLanjutkanIsAFeaturedBigCardRow() {
        val secs = build()
        assertEquals(listOf("keep"), secs.filter { it.bigCards }.map { it.key })
        assertTrue(secs.filter { it.kind == SecKind.YT_CARDS || it.kind == SecKind.MORE_LIKE }.none { it.bigCards })
        // fewer than three items: plain tiles
        val few = build(full.copy(keepGoing = listOf(song("k0"), song("k1"))))
        assertFalse(few.first { it.kind == SecKind.KEEP }.bigCards)
    }

    @Test
    fun musicVideoShelvesBecomeWideCardsSongShelvesSongGrids() {
        val secs = build().associateBy { it.key }
        assertEquals(SecKind.YT_SONGS, secs.getValue("y0").kind)
        assertEquals(SecKind.YT_CARDS, secs.getValue("y1").kind)
        assertFalse(secs.getValue("y1").wide)
        assertEquals(SecKind.YT_CARDS, secs.getValue("y2").kind)
        assertTrue(secs.getValue("y2").wide)
    }

    @Test
    fun emptySectionsAreDropped() {
        val kinds = build(HomeContent(quick = songs("q", 3))).map { it.kind }
        // the dial is built from the quick picks, so both show
        assertEquals(listOf(SecKind.QUICK, SecKind.DIAL), kinds)
    }

    @Test
    fun randomOrderStillShowsEverySection() {
        val fixed = build().map { it.key }.toSet()
        val random = HomeSections.build(full, emptyList(), ContentFilter.NONE, randomOrder = true, seed = 7L).map { it.key }.toSet()
        assertEquals(fixed, random)
    }

    @Test
    fun weightsFollowTheNarrative() {
        val order = listOf(SecKind.KEEP, SecKind.QUICK, SecKind.DIAL, SecKind.MIXES, SecKind.FORGOTTEN, SecKind.FRESH, SecKind.MORE_LIKE, SecKind.YT_SONGS, SecKind.MOODS)
        val weights = order.map { HomeLayout.weight(it) }
        assertEquals(weights.sortedDescending(), weights)
    }
}
