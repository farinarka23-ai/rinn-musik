package com.auvalys.engine.temu

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TemuMatchTest {
    private fun line(label: String, a: TasteSnapshot, b: TasteSnapshot): Int {
        val p = TemuMatch.parts(a, b)
        println("%-44s %3d   artists %.2f  languages %.2f  energy %.2f  shared %.2f".format(java.util.Locale.ROOT, label, p.score, p.artists, p.languages, p.energy, p.shared))
        return p.score
    }

    @Test
    fun calibrationBands() {
        with(World) {
            println("Titik Temu calibration (pair, score, parts):")
            val same = line("same person (identical)", jawaA, jawaA)
            val later = line("same person a week later", jawaA, later(jawaA, 15, 7))
            val laterK = line("same person a week later (K-pop)", kpopA, later(kpopA, 15, 8))
            val jawa = line("Javanese fans, different artists", jawaA, jawaB)
            val jawaSome = line("Javanese fans, some artists shared", jawaA, jawaC)
            val jawaIndo = line("Javanese vs Indonesian pop", jawaA, indoA)
            val jawaIndo2 = line("Javanese (2) vs Indonesian pop (2)", jawaB, indoB)
            val jawaKpop = line("Javanese vs K-pop", jawaA, kpopA)
            val jawaKpop2 = line("Javanese (2) vs K-pop (2)", jawaB, kpopB)
            line("Javanese vs Western", jawaA, baratA)
            line("Javanese vs religious", jawaA, religiA)
            val bare = { t: TasteSnapshot -> t.copy(artists = t.artists.map { it.copy(nb = emptyList()) }) }
            val fresh = line("Javanese fans, different artists, no links", bare(jawaA), bare(jawaB))
            line("Indonesian pop fans, different artists", indoA, indoC)
            line("Indonesian pop fans, some artists shared", indoA, indoB)
            line("K-pop fans, different artists", kpopA, kpopC)
            line("K-pop fans, some artists shared", kpopA, kpopB)
            line("K-pop vs Western", kpopA, baratA)
            line("Indonesian pop vs Western", indoA, baratA)
            line("Indonesian pop vs religious", indoA, religiA)
            line("Javanese + Indonesian vs Javanese", campurA, jawaA)
            line("Javanese + Indonesian vs Indonesian", campurA, indoA)
            line("Western + K-pop vs K-pop", campurB, kpopA)
            line("Western + K-pop vs Javanese", campurB, jawaA)
            assertEquals(100, same)
            assertTrue(later >= 95 && laterK >= 95, "same person later $later / $laterK")
            assertTrue(jawa in 65..85, "Javanese fans $jawa")
            assertTrue(jawaSome in 70..95, "Javanese fans sharing artists $jawaSome")
            assertTrue(jawaIndo in 35..60 && jawaIndo2 in 35..60, "Javanese vs Indonesian $jawaIndo / $jawaIndo2")
            assertTrue(jawaKpop <= 25 && jawaKpop2 <= 25, "Javanese vs K-pop $jawaKpop / $jawaKpop2")
            assertTrue(jawaSome > jawa && jawa > jawaIndo && jawaIndo > jawaKpop)
            // phones that have not learned artist links yet still see the scene through the languages
            assertTrue(fresh in 60..jawa, "Javanese fans without links $fresh")
        }
    }

    @Test
    fun symmetricAndOrderFree() {
        val all = with(World) { listOf(jawaA, jawaB, jawaC, indoA, indoB, kpopA, kpopB, baratA, religiA, campurA, campurB) }
        val r = Random(5)
        for (a in all) for (b in all) {
            val ab = TemuMatch.parts(a, b)
            val ba = TemuMatch.parts(b, a)
            assertEquals(ab.score, ba.score)
            // to the bit
            assertEquals(ab.artists, ba.artists)
            assertEquals(ab.languages, ba.languages)
            assertEquals(ab.shared, ba.shared)
            // lists in another order give the same
            val shuffled = b.copy(songs = b.songs.shuffled(r), artists = b.artists.shuffled(r).map { it.copy(nb = it.nb.shuffled(r)) }, langs = b.langs.entries.shuffled(r).associate { it.key to it.value })
            assertEquals(ab.score, TemuMatch.score(a, shuffled))
            assertEquals(ab.artists, TemuMatch.parts(a, shuffled).artists)
        }
    }

    @Test
    fun groupIsTheRoundedMeanOfAllPairs() {
        val t = with(World) { listOf(jawaA, jawaB, indoA, kpopA) }
        var sum = 0
        var n = 0
        for (i in t.indices) for (j in i + 1 until t.size) {
            sum += TemuMatch.score(t[i], t[j])
            n++
        }
        assertEquals(Math.round(sum.toDouble() / n).toInt(), TemuMatch.group(t))
        assertEquals(TemuMatch.group(t), TemuMatch.group(t.reversed()))
        assertNull(TemuMatch.group(listOf(World.jawaA)))
        assertNull(TemuMatch.group(emptyList()))
    }

    @Test
    fun emptyAndThinTastes() {
        val empty = TasteSnapshot()
        assertEquals(0, TemuMatch.score(empty, World.jawaA))
        assertEquals(0, TemuMatch.score(empty, empty))
        // songs only (an older app without artists): artists come from the songs
        val songsOnly = World.jawaA.copy(artists = emptyList(), langs = emptyMap())
        assertTrue(TemuMatch.score(songsOnly, World.jawaA) >= 90, "songs only ${TemuMatch.score(songsOnly, World.jawaA)}")
        assertEquals(TemuMatch.score(songsOnly, World.jawaA), TemuMatch.score(World.jawaA, songsOnly))
    }

    @Test
    fun anotherUploadOfTheSameSongCountsAsShared() {
        val a = TasteSnapshot(songs = listOf(TasteSong("aaaaaaaaaa1", "Kartonyono Medot Janji (Official Music Video)", listOf("Denny Caknan"), w = 1000)), artists = listOf(TasteArtist("Denny Caknan", 1000)))
        val b = TasteSnapshot(songs = listOf(TasteSong("bbbbbbbbbb2", "Kartonyono Medot Janji", listOf("Denny Caknan - Topic"), w = 1000)), artists = listOf(TasteArtist("Denny Caknan", 1000)))
        val p = TemuMatch.parts(a, b)
        assertEquals(1.0, p.shared, 1e-9)
        assertTrue(p.score >= 95, "${p.score}")
    }
}
