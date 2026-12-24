package com.auvalys.engine.temu

import com.auvalys.engine.mix.ArtistGraph
import java.time.Instant
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TemuMixTest {
    private val day0 = Instant.parse("2026-11-29T03:00:00Z").toEpochMilli()
    private val seed = TemuMix.seed("t_3kXq9Lw2Zt8PmN4vR7sYb1", TemuMix.day(day0))

    private fun members(vararg m: Pair<String, TasteSnapshot?>) = m.map { (id, t) -> TemuMember(id, id.removePrefix("u_"), t) }

    private fun rec(s: TasteSong) = recordingKey(s, s.a.firstOrNull()?.let(ArtistGraph::key))

    private fun mainKey(s: TasteSong) = ArtistGraph.key(s.a.first())

    @Test
    fun dayIsJakartasDate() {
        val beforeMidnight = Instant.parse("2026-11-29T16:59:59Z").toEpochMilli()
        assertEquals("2026-11-29", TemuMix.day(beforeMidnight))
        assertEquals("2026-11-30", TemuMix.day(beforeMidnight + 1000))
        assertEquals(TemuMix.seed("t_a", "2026-11-29"), TemuMix.seed("t_a", "2026-11-29"))
        assertNotEquals(TemuMix.seed("t_a", "2026-11-29"), TemuMix.seed("t_a", "2026-11-30"))
        assertNotEquals(TemuMix.seed("t_a", "2026-11-29"), TemuMix.seed("t_b", "2026-11-29"))
    }

    @Test
    fun twoFriendsWhoShareSomeArtists() {
        val r = TemuMix.build(members("u_rizal" to World.jawaA, "u_sari" to World.jawaC), seed)
        assertEquals(50, r.songs.size)
        assertTrue(r.enough)
        assertEquals(TemuMatch.score(World.jawaA, World.jawaC), r.match)
        // the shared songs come first in the choice and stay under about 40 %
        val shared = r.songs.filter { it.from.size >= 2 }
        assertTrue(shared.size in 5..20, "shared ${shared.size}")
        assertTrue(shared.all { it.from == listOf("u_rizal", "u_sari") })
        // the rest is fair
        val a = r.songs.count { it.from == listOf("u_rizal") }
        val b = r.songs.count { it.from == listOf("u_sari") }
        assertTrue(kotlin.math.abs(a - b) <= 1, "rizal $a, sari $b")
        // at most 3 songs per artist, each recording once, each song really from its members
        r.songs.groupBy { mainKey(it.song) }.forEach { (k, v) -> assertTrue(v.size <= 3, "$k ${v.size}") }
        assertEquals(r.songs.size, r.songs.map { rec(it.song) }.toSet().size)
        val tastes = mapOf("u_rizal" to World.jawaA, "u_sari" to World.jawaC)
        for (s in r.songs) {
            for ((id, t) in tastes) assertEquals(id in s.from, t.songs.any { rec(it) == rec(s.song) }, "${s.song.t} $id")
        }
        // the bridge: the shared song with the highest lowest weight, and it is in the mix
        val bridge = assertNotNull(r.bridge)
        val lowest = { s: TasteSong -> tastes.values.minOf { t -> t.songs.filter { rec(it) == rec(s) }.maxOfOrNull { it.w } ?: 0 } }
        val best = World.jawaA.songs.filter { s -> World.jawaC.songs.any { rec(it) == rec(s) } }.maxOf(lowest)
        assertEquals(best, lowest(bridge))
        assertTrue(r.songs.any { rec(it.song) == rec(bridge) })
    }

    @Test
    fun threeScenesWithoutSharedSongs() {
        val r = TemuMix.build(members("u_c" to World.kpopA, "u_a" to World.jawaA, "u_b" to World.indoA), seed)
        assertEquals(50, r.songs.size)
        assertTrue(r.songs.all { it.from.size == 1 })
        val counts = r.songs.groupingBy { it.from.single() }.eachCount()
        assertEquals(setOf("u_a", "u_b", "u_c"), counts.keys)
        assertTrue(counts.values.all { it in 16..17 }, "$counts")
        assertEquals(TemuMatch.group(listOf(World.jawaA, World.indoA, World.kpopA)), r.match)
        // nothing shared: the bridge is the song that fits everyone best, and it is in the mix
        val bridge = assertNotNull(r.bridge)
        assertTrue(r.songs.any { it.song.id == bridge.id })
    }

    @Test
    fun theOrderFlowsLikeShuffle() {
        // Javanese and K-pop: in the mix they come in runs, a uniform order changes kind about every other song
        val r = TemuMix.build(members("u_a" to World.jawaA, "u_b" to World.kpopA), seed)
        fun changes(list: List<TemuSong>) = list.zipWithNext().count { (x, y) -> World.sceneOf(x.song.a.first()) != World.sceneOf(y.song.a.first()) }
        val mix = changes(r.songs)
        val uniform = (0 until 50).map { changes(r.songs.shuffled(Random(it))) }.average()
        println("scene changes: mix $mix, uniform $uniform")
        assertTrue(mix <= uniform / 4, "mix $mix, uniform $uniform")
        val sameArtistInARow = r.songs.zipWithNext().count { (x, y) -> mainKey(x.song) == mainKey(y.song) }
        println("same artist twice in a row: $sameArtistInARow")
        assertTrue(sameArtistInARow <= 5, "same artist in a row $sameArtistInARow")
    }

    @Test
    fun atMostThreeSongsPerArtist() {
        val one = TasteSnapshot(songs = World.titles("Denny Caknan", 40).mapIndexed { i, t -> TasteSong(World.idOf("Denny Caknan", t), t, listOf("Denny Caknan"), w = 1000 - i * 10, l = "jv") })
        val r = TemuMix.build(members("u_a" to one, "u_b" to World.indoA), seed)
        assertEquals(3, r.songs.count { mainKey(it.song) == "denny caknan" })
        // Nadia's 14 artists give 3 songs each
        assertEquals(3 + 14 * 3, r.songs.size)
        r.songs.groupBy { mainKey(it.song) }.values.forEach { assertTrue(it.size <= 3) }
        val alone = TemuMix.build(members("u_a" to one), seed)
        assertEquals(3, alone.songs.size)
        assertFalse(alone.enough)
    }

    @Test
    fun anotherUploadIsTheSameSong() {
        val a =
            TasteSnapshot(
                songs =
                    listOf(
                        TasteSong("kartonyonoA", "Kartonyono Medot Janji (Official Music Video)", listOf("Denny Caknan"), w = 1000, l = "jv"),
                        TasteSong("kartonyonoL", "Kartonyono Medot Janji [Lirik]", listOf("Denny Caknan"), w = 400, l = "jv"),
                        TasteSong("losdol00001", "Los Dol", listOf("Denny Caknan"), w = 300, l = "jv"),
                    ),
            )
        val b =
            TasteSnapshot(
                songs =
                    listOf(
                        TasteSong("kartonyonoT", "Kartonyono Medot Janji", listOf("Denny Caknan - Topic"), w = 700, l = "jv"),
                        TasteSong("ojo00000001", "Ojo Dibandingke", listOf("Happy Asmara"), w = 900, l = "jv"),
                    ),
            )
        val r = TemuMix.build(members("u_b" to b, "u_a" to a), seed)
        val k = r.songs.filter { it.song.t.startsWith("Kartonyono") }
        assertEquals(1, k.size)
        assertEquals(listOf("u_a", "u_b"), k.single().from)
        // the copy shown is the one with the highest weight
        assertEquals("kartonyonoA", k.single().song.id)
        assertEquals("kartonyonoA", r.bridge?.id)
        assertEquals(3, r.songs.size)
        assertFalse(r.enough)
    }

    @Test
    fun membersWithoutTasteAreLeftOut() {
        val r = TemuMix.build(members("u_a" to World.jawaA, "u_b" to null, "u_c" to TasteSnapshot()), seed)
        assertNull(r.match)
        assertNull(r.bridge)
        assertTrue(r.songs.all { it.from == listOf("u_a") })
        // alone: 12 artists, 3 songs each
        assertEquals(36, r.songs.size)
        val none = TemuMix.build(members("u_b" to null), seed)
        assertTrue(none.songs.isEmpty())
        assertNull(none.match)
        assertFalse(none.enough)
        assertTrue(TemuMix.build(emptyList(), seed).songs.isEmpty())
        assertEquals(10, TemuMix.build(members("u_a" to World.jawaA, "u_b" to World.indoA), seed, 10).songs.size)
        assertTrue(TemuMix.build(members("u_a" to World.jawaA), seed, 0).songs.isEmpty())
    }

    private fun fingerprint(r: TemuResult): String =
        r.songs.joinToString(",") { it.song.id + "<" + it.from.joinToString("+") } + "|" + r.match + "|" + r.bridge?.id + "|" + r.enough

    @Test
    fun sameOnEveryPhone() {
        val ms = members("u_9" to World.kpopB, "u_2" to World.jawaA, "u_5" to World.jawaC, "u_7" to World.indoA)
        val r1 = TemuMix.build(ms, seed)
        repeat(5) { n ->
            val rnd = Random(n)
            // another phone: members in another order, every list in another order
            val other =
                ms.shuffled(rnd).map { m ->
                    val t = m.taste!!
                    TemuMember(m.id, m.name, t.copy(songs = t.songs.shuffled(rnd), artists = t.artists.shuffled(rnd).map { it.copy(nb = it.nb.shuffled(rnd)) }, langs = t.langs.entries.shuffled(rnd).associate { it.key to it.value }))
                }
            assertEquals(fingerprint(r1), fingerprint(TemuMix.build(other, seed)))
        }
        // and after the snapshots went through the server as JSON
        val viaJson = ms.map { TemuMember(it.id, it.name, TasteJson.read(TasteJson.write(it.taste!!))) }
        assertEquals(fingerprint(r1), fingerprint(TemuMix.build(viaJson, seed)))
    }

    @Test
    fun goldenMix() {
        val r = TemuMix.build(members("u_rizal" to World.jawaA, "u_nadia" to World.indoA, "u_citra" to World.kpopB), TemuMix.seed("t_golden00000000000000000", "2026-11-29"))
        val ids = r.songs.map { it.song.id }
        println("golden: ${ids.take(8)} match ${r.match} bridge ${r.bridge?.id} fnv ${java.lang.Long.toHexString(fnv64(fingerprint(r)))}")
        assertEquals(GOLDEN_FIRST, ids.take(8))
        assertEquals(50, ids.size)
        assertEquals(20, r.match)
        assertEquals("63aF-ctu6wj", r.bridge?.id)
        assertEquals(GOLDEN_FNV, java.lang.Long.toHexString(fnv64(fingerprint(r))))
    }

    @Test
    fun aboutAThirdChangesEachDayTheSharedCoreStays() {
        val pairs = listOf("shared" to members("u_a" to World.jawaA, "u_b" to World.jawaC), "apart" to members("u_a" to World.jawaA, "u_b" to World.indoA), "four" to members("u_a" to World.jawaA, "u_b" to World.jawaB, "u_c" to World.indoA, "u_d" to World.kpopA))
        for ((name, ms) in pairs) {
            val days = (0 until 8).map { d -> TemuMix.build(ms, TemuMix.seed("t_rotation", TemuMix.day(day0 + d * 86_400_000L))) }
            val changed = days.zipWithNext().map { (x, y) -> 1.0 - x.songs.map { it.song.id }.intersect(y.songs.map { it.song.id }.toSet()).size / x.songs.size.toDouble() }
            val core =
                days.zipWithNext().mapNotNull { (x, y) ->
                    val sx = x.songs.filter { it.from.size >= 2 }.map { it.song.id }
                    if (sx.isEmpty()) null else sx.count { id -> y.songs.any { it.song.id == id } } / sx.size.toDouble()
                }
            println("$name: changed per day ${changed.map { "%.2f".format(java.util.Locale.ROOT, it) }}, shared kept ${core.map { "%.2f".format(java.util.Locale.ROOT, it) }}")
            assertTrue(changed.average() in 0.22..0.45, "$name changes ${changed.average()}")
            assertTrue(changed.all { it in 0.1..0.6 }, "$name $changed")
            assertTrue(core.all { it >= 0.8 }, "$name shared kept $core")
            // the bridge does not rotate
            assertEquals(1, days.map { it.bridge?.id }.distinct().size, name)
        }
    }

    @Test
    fun tenMembersAreQuick() {
        with(World) {
            val tastes =
                listOf(
                    listener("m0", pick(JAWA, 0, 1, 15, 10)), listener("m1", pick(JAWA, 9, 1, 15, 10)), listener("m2", pick(INDO, 0, 1, 15, 10)),
                    listener("m3", pick(INDO, 9, 1, 15, 10)), listener("m4", pick(KPOP, 0, 1, 15, 10)), listener("m5", pick(KPOP, 5, 1, 15, 10)),
                    listener("m6", pick(BARAT, 0, 1, 15, 10)), listener("m7", pick(BARAT, 5, 1, 15, 10)), listener("m8", pick(RELIGI, 0, 1, 12, 10) + pick(INDO, 3, 1, 3, 10)),
                    listener("m9", pick(JAWA, 3, 2, 8, 10) + pick(INDO, 2, 2, 7, 10)),
                )
            assertTrue(tastes.all { it.songs.size == 150 }, tastes.map { it.songs.size }.toString())
            val ms = tastes.mapIndexed { i, t -> TemuMember("u_member$i", "M$i", t) }
            val cold = System.nanoTime()
            val first = TemuMix.build(ms, seed)
            val coldMs = (System.nanoTime() - cold) / 1e6
            repeat(5) { TemuMix.build(ms, seed + it) }
            val warm =
                (0 until 7).map {
                    val t = System.nanoTime()
                    TemuMix.build(ms, seed + it)
                    (System.nanoTime() - t) / 1e6
                }.sorted()
            println("10 members x 150 songs: first build %.1f ms, warm median %.1f ms (min %.1f)".format(java.util.Locale.ROOT, coldMs, warm[3], warm[0]))
            assertEquals(50, first.songs.size)
            assertNotNull(first.match)
            assertTrue(warm[3] < 500, "warm median ${warm[3]} ms")
            assertTrue(coldMs < 3000, "first build $coldMs ms")
            // every member gets a turn
            assertEquals(10, first.songs.flatMap { it.from }.toSet().size)
        }
    }

    companion object {
        /** Pinned on the desktop JVM, 29 Nov 2026: any phone must give exactly this mix for these snapshots and seed. */
        val GOLDEN_FIRST = listOf("HX_xn6YHoX2", "wVxM71_H4oE", "iCFlDBFx6Rl", "K_ol_P6ejqp", "2QsLbk9rXmh", "43liH-fDcEF", "df4mwIelD8b", "P1Je0qB2kK_")
        const val GOLDEN_FNV = "9e18a774ff208e9b"
    }
}
