package com.auvalys.engine.temu

import com.auvalys.engine.mix.ArtistGraph
import com.auvalys.engine.mix.Lang
import com.auvalys.engine.mood.MoodText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TasteJsonTest {
    @Test
    fun codesBothWays() {
        assertEquals(listOf("jv", "su", "id", "en", "ko", "ja", "zh", "ar", "hi", "th", "es"), Codes.LANGS)
        assertEquals(listOf("slowed", "party", "lively", "calm"), Codes.KINDS)
        for (l in Lang.entries) assertEquals(l, Codes.lang(Codes.langCode(l)))
        for (k in MoodText.Kind.entries) assertEquals(k, Codes.kind(Codes.kindCode(k)))
        assertEquals(Lang.JAVANESE, Codes.lang("JV"))
        assertNull(Codes.lang("xx"))
        assertNull(Codes.lang(null))
        assertNull(Codes.kind("dangdut"))
    }

    @Test
    fun tidyKeepsWithinTheLimits() {
        val long = "Kartonyono ".repeat(40)
        val s =
            TasteSnapshot(
                songs =
                    listOf(
                        TasteSong(
                            "abcdefghijk", long, listOf("Denny Caknan", "DENNY CAKNAN - Topic", "Happy Asmara", "Guyon Waton", "Didi Kempot"),
                            d = -5, th = "http://i.ytimg.com/vi/x/hq.jpg", w = 5000, l = "xx", k = "party", e = 150,
                        ),
                        TasteSong("abcdefghijk", "second copy", w = 10),
                        TasteSong("a".repeat(33), "id too long"),
                        TasteSong("bad id!", "odd characters"),
                        TasteSong("   ", "blank id"),
                        TasteSong("lmnopqrstuv", "Ojo\u0000Dibandingke", listOf("x".repeat(150)), d = 245, th = "https://i.ytimg.com/vi/x/hq.jpg", w = 0, l = "JV", k = "nope", e = -3),
                        TasteSong("zzzzzzzzzzz", "cover too long", th = "https://" + "x".repeat(500)),
                    ) + List(200) { TasteSong("s$it", "Lagu $it") },
                artists =
                    listOf(
                        TasteArtist(
                            "Denny Caknan", 2000,
                            listOf(TasteLink("Denny Caknan", 50), TasteLink("Happy Asmara", 500), TasteLink("happy asmara", 3)) + List(10) { TasteLink("Artis $it", 0) },
                        ),
                        TasteArtist("DENNY CAKNAN", 5),
                        TasteArtist(" ", 5),
                    ) + List(100) { TasteArtist("Penyanyi $it") },
                langs = mapOf("jv" to 0.6f, "xx" to 0.3f, "ID" to 1.5f, "en" to Float.NaN, "ko" to -1f, "ar" to 0.1f),
            )
        val t = TasteJson.tidy(s)
        assertEquals(TasteJson.MAX_SONGS, t.songs.size)
        val first = t.songs[0]
        assertEquals("abcdefghijk", first.id)
        assertTrue(first.t.length <= TasteJson.MAX_TITLE && first.t.startsWith("Kartonyono"))
        // the same artist once, three at most
        assertEquals(listOf("Denny Caknan", "Happy Asmara", "Guyon Waton"), first.a)
        assertNull(first.d)
        assertNull(first.th)
        assertEquals(1000, first.w)
        assertNull(first.l)
        assertEquals("party", first.k)
        assertEquals(100, first.e)
        // the second copy of an id, bad ids gone
        assertEquals(1, t.songs.count { it.id == "abcdefghijk" })
        assertTrue(t.songs.none { it.t == "id too long" || it.t == "odd characters" || it.t == "blank id" })
        val second = t.songs[1]
        assertEquals("Ojo Dibandingke", second.t)
        assertEquals(TasteJson.MAX_NAME, second.a.single().length)
        assertEquals(245, second.d)
        assertEquals("https://i.ytimg.com/vi/x/hq.jpg", second.th)
        assertEquals(1, second.w)
        assertEquals("jv", second.l)
        assertNull(second.k)
        assertEquals(0, second.e)
        assertNull(t.songs.first { it.id == "zzzzzzzzzzz" }.th)
        // artists: each key once, links without the artist itself and its duplicates, 8 at most
        assertEquals(TasteJson.MAX_ARTISTS, t.artists.size)
        val denny = t.artists[0]
        assertEquals(1000, denny.w)
        assertEquals(TasteJson.MAX_LINKS, denny.nb.size)
        assertEquals(TasteLink("Happy Asmara", 100), denny.nb[0])
        assertTrue(denny.nb.all { it.w in 1..100 })
        assertEquals(1, t.artists.count { ArtistGraph.key(it.n) == "denny caknan" })
        assertTrue(t.artists.none { it.n.isBlank() })
        // languages: known codes only, 0..1, in language order
        assertEquals(listOf("jv" to 0.6f, "id" to 1f, "ar" to 0.1f), t.langs.entries.map { it.key to it.value })
    }

    @Test
    fun readAndWrite() {
        val s = World.jawaA
        val text = TasteJson.write(s)
        assertEquals(TasteJson.tidy(s), TasteJson.read(text))
        assertTrue(text.toByteArray().size < TasteJson.MAX_BYTES)
        // unknown fields are ignored, missing ones take their defaults
        val r = TasteJson.read("""{"v":1,"at":5,"songs":[{"id":"abcdefghijk","t":"Klebus","zz":1}],"future":{"x":2}}""")
        assertNotNull(r)
        assertEquals(5L, r.at)
        assertEquals("Klebus", r.songs.single().t)
        assertEquals(1, r.songs.single().w)
        assertNull(TasteJson.read("not json"))
        assertNull(TasteJson.read("[1,2]"))
        assertNull(TasteJson.read("""{"songs":[{"t":"no id"}]}"""))
        assertEquals(TasteSnapshot(), TasteJson.read("{}"))
    }
}

class TasteBuilderTest {
    private val now = 1_764_400_000_000L

    private fun play(id: String, title: String, artists: List<String>, recentMs: Long, olderMs: Long = 0, liked: Boolean = false, energy: Float? = null) =
        TastePlay(id, title, artists, 200, "https://i.ytimg.com/vi/$id/hqdefault.jpg", recentMs, olderMs, liked, energy)

    @Test
    fun weightsFromRecentOlderAndLiked() {
        val s =
            TasteBuilder.build(
                listOf(
                    play("older000001", "Cidro", listOf("Didi Kempot"), 0, 1_200_000),
                    play("recent00001", "Kartonyono Medot Janji", listOf("Denny Caknan"), 600_000),
                    play("liked000001", "Ojo Dibandingke", listOf("Happy Asmara"), 300_000, liked = true),
                    play("short000001", "Klebus", listOf("Guyon Waton"), 20_000, 5_000),
                    play("barely00001", "Rungkad", listOf("Yeni Inka"), 0, 31_000),
                ),
                null, now,
            )
        assertEquals(now, s.at)
        assertEquals(listOf("recent00001", "liked000001", "older000001", "barely00001"), s.songs.map { it.id })
        // 600 000; 300 000 x 1.25 + 180 000 = 555 000; 0.35 x 1 200 000 = 420 000; 0.35 x 31 000 = 10 850
        assertEquals(listOf(1000, 925, 700, 18), s.songs.map { it.w })
        assertEquals(listOf("Denny Caknan", "Happy Asmara", "Didi Kempot", "Yeni Inka"), s.artists.map { it.n })
    }

    @Test
    fun bestHundredFiftySongsAndSixtyArtists() {
        val plays = (0 until 300).map { play("song${it.toString().padStart(7, '0')}", "Lagu $it", listOf("Penyanyi ${it % 90}"), 1_000_000L - it * 1000) }
        val s = TasteBuilder.build(plays.shuffled(kotlin.random.Random(3)), null, now)
        assertEquals(150, s.songs.size)
        assertEquals("song0000000", s.songs.first().id)
        assertEquals((0 until 150).map { "song${it.toString().padStart(7, '0')}" }, s.songs.map { it.id })
        assertEquals(60, s.artists.size)
        // the same plays in another order give the same snapshot
        assertEquals(s, TasteBuilder.build(plays, null, now))
        assertEquals(TasteSnapshot(at = now), TasteBuilder.build(emptyList(), null, now))
    }

    @Test
    fun sameIdTwiceAddsUp() {
        val s = TasteBuilder.build(listOf(play("dup00000001", "Satru", listOf("Denny Caknan"), 20_000), play("dup00000001", "Satru", listOf("Denny Caknan"), 20_000, liked = true)), null, now)
        assertEquals(1, s.songs.size)
    }

    @Test
    fun languagesKindsEnergyAndReligious() {
        val g = World.graph(listOf("Denny Caknan", "Tulus", "BTS", "Sabyan", "Happy Asmara"))
        val s =
            TasteBuilder.build(
                listOf(
                    play("jawa0000001", "Kartonyono Medot Janji (Official Music Video)", listOf("Denny Caknan"), 900_000),
                    play("indo0000001", "Hati-Hati di Jalan", listOf("Tulus"), 800_000),
                    play("kpop0000001", "봄날 (Spring Day)", listOf("BTS"), 700_000),
                    play("reli0000001", "Ya Habibal Qolbi", listOf("Sabyan"), 600_000),
                    play("slow0000001", "DJ Kartonyono Medot Janji Slowed Reverb", listOf("Denny Caknan"), 500_000),
                    play("meas0000001", "Ojo Dibandingke", listOf("Happy Asmara"), 400_000, energy = 0.62f),
                    play("scen0000001", "Komang", listOf("Tulus"), 300_000),
                    play("none0000001", "Komang", listOf("Penyanyi Baru"), 200_000),
                ),
                g, now,
            )
        val by = s.songs.associateBy { it.id }
        assertEquals("jv", by.getValue("jawa0000001").l)
        assertEquals("id", by.getValue("indo0000001").l)
        assertEquals("ko", by.getValue("kpop0000001").l)
        val religi = by.getValue("reli0000001")
        assertEquals("ar", religi.l)
        assertTrue(religi.r)
        assertFalse(by.getValue("jawa0000001").r)
        val slowed = by.getValue("slow0000001")
        assertEquals("slowed", slowed.k)
        assertEquals(10, slowed.e)
        // measured energy wins; a plain title gives no guess
        assertEquals(62, by.getValue("meas0000001").e)
        assertNull(by.getValue("jawa0000001").e)
        // a title that says nothing: the language around the artist when it clearly leads, else nothing
        assertEquals("id", by.getValue("scen0000001").l)
        assertNull(by.getValue("none0000001").l)
        // shares of the scores per language, summing to about 1
        assertEquals(1.0, s.langs.values.sum().toDouble(), 0.01)
        assertTrue(s.langs.getValue("jv") > s.langs.getValue("ko"), "${s.langs}")
        assertEquals(Codes.LANGS.filter { it in s.langs }, s.langs.keys.toList())
    }

    @Test
    fun artistsByKeyFirstArtistCountsMost() {
        val g = World.graph(listOf("Denny Caknan"))
        // a radio of Denny Caknan full of Happy Asmara: she is one of his neighbours
        g.learnRadio("duet-radio", listOf("Denny Caknan"), List(6) { "Tak Ikhlasno" to listOf("Happy Asmara") })
        val s =
            TasteBuilder.build(
                listOf(
                    play("duet0000001", "Satru 2", listOf("Denny Caknan", "Happy Asmara"), 600_000),
                    play("solo0000001", "Tak Ikhlasno", listOf("Happy Asmara"), 300_000),
                    play("topi0000001", "Los Dol", listOf("Denny Caknan - Topic"), 100_000),
                ),
                g, now,
            )
        // Denny 600 000 + 100 000; Happy 0.4 x 600 000 + 300 000 = 540 000
        assertEquals(listOf("Denny Caknan" to 1000, "Happy Asmara" to 771), s.artists.map { it.n to it.w })
        val nb = s.artists[0].nb
        assertTrue(nb.isNotEmpty() && nb.size <= 8)
        assertEquals(nb.sortedByDescending { it.w }, nb)
        assertTrue(nb.all { it.w in 1..100 && ArtistGraph.key(it.n) != "denny caknan" })
        // a neighbour the user also plays keeps the user's spelling
        assertTrue(nb.any { it.n == "Happy Asmara" }, "$nb")
        assertTrue(s.artists[1].nb.isEmpty() || s.artists[1].nb.all { it.w in 1..100 })
    }

    @Test
    fun graphNeighboursAreItsStrongestRelations() {
        val g = World.graph(listOf("Denny Caknan", "Happy Asmara"))
        val nb = g.neighbours("Denny Caknan", 5)
        assertEquals(5, nb.size)
        for ((k, r) in nb) assertEquals(g.rel("Denny Caknan", k)!!, r, 1e-6f)
        assertEquals(nb.sortedByDescending { it.second }, nb)
        assertTrue(g.neighbours("Denny Caknan", 100).size > 5)
        assertTrue(g.neighbours("Nobody Here").isEmpty())
        assertTrue(g.neighbours("Denny Caknan", 0).isEmpty())
    }

    /** A full phone: 100 artists of five scenes, 300 songs, long YouTube Music cover links. */
    private fun fullPhone(titleSuffix: String, thumb: (Int) -> String, names: (String) -> List<String> = { listOf(it) }): Pair<List<TastePlay>, ArtistGraph> {
        val artists = World.SCENES.flatMap { it.artists }
        val plays =
            artists.flatMapIndexed { i, a ->
                World.titles(a, 3).mapIndexed { j, t ->
                    val n = i * 3 + j
                    TastePlay(World.idOf(a, t), t + titleSuffix, names(a), 200 + j, thumb(n), 2_000_000L - n * 5000, 1_000_000L, n % 7 == 0, if (n % 3 == 0) null else 0.5f)
                }
            }
        return plays to World.graph(artists)
    }

    @Test
    fun aFullSnapshotStaysUnder64Kb() {
        val (plays, graph) = fullPhone(" (Official Music Video)", { n -> "https://lh3.googleusercontent.com/" + World.idOf("cover", "$n").repeat(7) + "=w544-h544-l90-rj" }) { if (it.length % 4 == 0) listOf(it, "Orkes Melayu Sera") else listOf(it) }
        val s = TasteBuilder.build(plays, graph, now)
        val bytes = TasteJson.write(s).toByteArray(Charsets.UTF_8).size
        println("full snapshot: ${s.songs.size} songs, ${s.artists.size} artists, ${s.artists.sumOf { it.nb.size }} links, $bytes bytes")
        assertEquals(150, s.songs.size)
        assertEquals(60, s.artists.size)
        assertTrue(s.artists.count { it.nb.size == 8 } >= 50)
        assertTrue(bytes < TasteJson.MAX_BYTES, "$bytes bytes")
        assertEquals(s, TasteJson.read(TasteJson.write(s)))
    }

    @Test
    fun longTextsAreCutToFit() {
        val (plays, graph) = fullPhone(" " + "Versi Panjang ".repeat(20), { "https://" + "c".repeat(480) }) { a -> listOf(a + " " + "x".repeat(120), "Orkes " + "y".repeat(120), "Grup " + "z".repeat(120)) }
        val s = TasteBuilder.build(plays, graph, now)
        val bytes = TasteJson.write(s).toByteArray(Charsets.UTF_8).size
        println("snapshot of long texts: ${s.songs.size} songs, ${s.artists.size} artists, $bytes bytes")
        assertTrue(bytes < TasteJson.MAX_BYTES, "$bytes bytes")
        assertTrue(s.songs.size in 20 until 150)
        // the best songs stay
        val best = plays.sortedWith(compareByDescending<TastePlay> { TasteBuilder.score(it) }.thenBy { it.id }).first()
        assertEquals(best.id, s.songs.first().id)
        assertTrue(s.songs.all { it.t.length <= TasteJson.MAX_TITLE && it.a.all { n -> n.length <= TasteJson.MAX_NAME } })
    }
}
