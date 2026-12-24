package com.auvalys.engine.mix

import com.auvalys.engine.mood.MoodText
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LangGuessTest {
    @Test
    fun languagesFromTitles() {
        assertEquals(Lang.JAVANESE, LangGuess.guess("Kartonyono Medot Janji"))
        assertEquals(Lang.JAVANESE, LangGuess.guess("Ojo Dibandingke (Official Music Video)"))
        assertEquals(Lang.JAVANESE, LangGuess.guess("Mendung Tanpo Udan"))
        assertEquals(Lang.INDONESIAN, LangGuess.guess("Hati-Hati di Jalan"))
        assertEquals(Lang.INDONESIAN, LangGuess.guess("Untungnya, Hidup Harus Tetap Berjalan"))
        assertEquals(Lang.ENGLISH, LangGuess.guess("Someone You Loved"))
        assertEquals(Lang.ARABIC, LangGuess.guess("Ya Habibal Qolbi"))
        assertEquals(Lang.ARABIC, LangGuess.guess("Rahmatun Lil'Alameen"))
        assertEquals(Lang.KOREAN, LangGuess.guess("사랑은 늘 도망가"))
        assertEquals(Lang.JAPANESE, LangGuess.guess("夜に駆ける"))
    }

    @Test
    fun bracketsAndCreditsDoNotCount() {
        // "(Official Video)", "feat. ..." would otherwise vote English
        assertEquals(Lang.INDONESIAN, LangGuess.guess("Sampai Jadi Debu (Official Lyric Video) feat. The Lovers"))
        assertNull(LangGuess.guess("Komang"))
        assertNull(LangGuess.guess("(Official Video)"))
    }

    @Test
    fun artistNamesVoteByScriptOnly() {
        assertEquals(mapOf(Lang.KOREAN to 3f), LangGuess.nameVotes("BTS (방탄소년단)"))
        assertTrue(LangGuess.nameVotes("Denny Caknan").isEmpty())
    }
}

class ArtistGraphTest {
    @Test
    fun keysIgnoreBracketsTopicAndFeaturing() {
        assertEquals("bts", ArtistGraph.key("BTS (방탄소년단)"))
        assertEquals("denny caknan", ArtistGraph.key("Denny Caknan - Topic"))
        assertEquals("fourtwnty", ArtistGraph.key("Fourtwnty Featuring Charita Utami"))
        assertEquals("brunomars", ArtistGraph.key("BrunoMarsVEVO"))
    }

    @Test
    fun relatedListsLinkArtistsAndSurviveSaving() {
        val g = ArtistGraph()
        assertNull(g.rel("Denny Caknan", "Happy Asmara"))
        g.learnRadio("a", listOf("Denny Caknan"), listOf("Ojo Dibandingke" to listOf("Happy Asmara"), "Klebus" to listOf("Guyon Waton"), "Cidro" to listOf("Didi Kempot")))
        g.learnRadio("b", listOf("Happy Asmara"), listOf("Los Dol" to listOf("Denny Caknan"), "Satru" to listOf("Denny Caknan"), "Rungkad" to listOf("Yeni Inka")))
        g.learnRadio("c", listOf("Dua Lipa"), listOf("Blinding Lights" to listOf("The Weeknd"), "Perfect" to listOf("Ed Sheeran")))
        val close = g.rel("Denny Caknan", "Happy Asmara")!!
        val far = g.rel("Denny Caknan", "Dua Lipa") ?: 0f
        assertTrue(close > 0.6f, "denny-happy $close")
        assertTrue(far < 0.1f, "denny-dua $far")
        assertTrue(g.learned("a"))
        assertEquals(Lang.JAVANESE, g.langOf("Denny Caknan"))
        // the same graph after write + read
        val text = StringBuilder().also { g.write(it) }.toString()
        val h = ArtistGraph().apply { read(text.lineSequence()) }
        assertEquals(close, h.rel("Denny Caknan", "Happy Asmara")!!, 0.02f)
        assertTrue(h.learned("b"))
    }
}

class MixOrderTest {
    private fun song(artist: String, lang: Lang?, energy: Float = 0.35f, kind: MoodText.Kind? = null, religious: Boolean = false) =
        MixSong.of(null, listOf(artist), energy).let {
            val vec = lang?.let { l -> FloatArray(Lang.entries.size).also { v -> v[l.ordinal] = 1f } }
            MixSong(it.artists, lang, energy, kind, religious, vec)
        }

    /** 8 Javanese songs (4 artists), 10 Indonesian (5 artists), 5 DJ tracks, 6 Western (3 artists). */
    private val library: List<Pair<String, MixSong>> =
        List(8) { "JAWA" to song("jawa${it % 4}", Lang.JAVANESE) } +
            List(10) { "INDO" to song("indo${it % 5}", Lang.INDONESIAN) } +
            List(5) { "DJ" to song("dj$it", null, 0.82f, MoodText.Kind.PARTY) } +
            List(6) { "BARAT" to song("barat${it % 3}", Lang.ENGLISH) }

    private val sameScene = mapOf("jawa" to "jawa", "indo" to "indo", "barat" to "barat")

    /** Artists of one scene are related (0.7), others not (0). */
    private val rel = { a: String, b: String ->
        val sa = sameScene.keys.firstOrNull { a.startsWith(it) }
        val sb = sameScene.keys.firstOrNull { b.startsWith(it) }
        if (a.startsWith("dj") || b.startsWith("dj")) null else if (sa == sb) 0.7f else 0f
    }

    private fun changes(order: List<Int>) = order.zipWithNext().count { (a, b) -> library[a].first != library[b].first }

    @Test
    fun everySongOnceInADifferentOrderEachTime() {
        val idx = library.indices.toList()
        val a = MixOrder.order(idx, { library[it].second }, null, rel, Random(1))
        val b = MixOrder.order(idx, { library[it].second }, null, rel, Random(2))
        assertEquals(idx.toSet(), a.toSet())
        assertEquals(idx.size, a.size)
        assertTrue(a != b)
    }

    @Test
    fun kindsPlayAsRuns() {
        val idx = library.indices.toList()
        var total = 0
        var uniform = 0
        repeat(100) { seed ->
            total += changes(MixOrder.order(idx, { library[it].second }, null, rel, Random(seed)))
            uniform += changes(idx.shuffled(Random(seed)))
        }
        // four kinds: three changes at least; a uniform shuffle makes about 20
        assertTrue(total / 100.0 <= 5.0, "changes per pass ${total / 100.0} (uniform ${uniform / 100.0})")
    }

    @Test
    fun artistsTakeTurns() {
        val idx = library.indices.toList()
        var sameInARow = 0
        repeat(100) { seed ->
            val o = MixOrder.order(idx, { library[it].second }, null, rel, Random(seed))
            sameInARow += o.zipWithNext().count { (a, b) -> library[a].second.artists == library[b].second.artists }
        }
        assertTrue(sameInARow / 100.0 <= 1.5, "same artist twice in a row ${sameInARow / 100.0} times per pass")
    }

    @Test
    fun songsHeardLatelyComeLater() {
        val idx = library.indices.toList()
        val recent = setOf(0, 8, 18, 23)
        var opening = 0
        var recentPos = 0.0
        var otherPos = 0.0
        repeat(200) { seed ->
            val o = MixOrder.order(idx, { library[it].second }, null, rel, Random(seed)) { if (it in recent) 1f else 0f }
            opening += o.take(3).count { it in recent }
            recentPos += o.withIndex().filter { it.value in recent }.map { it.index }.average()
            otherPos += o.withIndex().filter { it.value !in recent }.map { it.index }.average()
        }
        // uniformly 3 x 4 / 29 = 0.41 of them would open the pass, and they would sit in the middle like the rest
        assertTrue(opening / 200.0 <= 0.2, "recent songs among the first three ${opening / 200.0} per pass")
        assertTrue(recentPos / 200 > otherPos / 200 + 2, "recent songs at ${recentPos / 200}, others at ${otherPos / 200}")
    }

    @Test
    fun aSadSongIsNotFollowedByADjTrack() {
        val sad = song("indo0", Lang.INDONESIAN, 0.2f)
        val dj = song("dj9", null, 0.82f, MoodText.Kind.PARTY)
        val sad2 = song("indo1", Lang.INDONESIAN, 0.25f)
        assertTrue(MixOrder.similarity(sad, sad2, rel) > MixOrder.similarity(sad, dj, rel) + 0.4f)
    }
}
