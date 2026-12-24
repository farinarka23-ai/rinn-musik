package com.auvalys.engine.mix

import com.auvalys.engine.YouTubeMusic
import com.auvalys.engine.model.SearchFilter
import com.auvalys.engine.model.Track
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import java.io.File
import kotlin.random.Random
import kotlin.test.Test

/**
 * Shuffle on a real mixed library (owner, 29 Nov 2026: "abis lagu jawa ya lagu jawa ... kalo dj ya dj"). Runs only
 * with `-Plive=true`. Builds a library of about 40 songs in six kinds from YouTube Music, then orders it like the app:
 * (1) a fresh install that knows only the titles, (2) after the radios of 20 songs of different artists were learned
 * (the Wi-Fi warm-up), (3) after every song's radio was learned (a while of normal use). For each it prints how often
 * the kind changes per pass (a uniform shuffle for comparison; 5 is the least possible with six kinds) and one pass.
 */
class MixLiveCompare {
    private val yt = YouTubeMusic()

    @Before
    fun onlyWhenAsked() = assumeTrue(System.getProperty("auvalys.live") == "true")

    private val dir = File(System.getProperty("java.io.tmpdir"), "auvalys-mixtest").apply { mkdirs() }

    private val library =
        mapOf(
            "JAWA" to listOf(
                "denny caknan kartonyono medot janji", "denny caknan los dol", "guyon waton klebus", "ndarboy genk mendung tanpo udan",
                "happy asmara ojo dibandingke", "didi kempot cidro", "yeni inka rungkad", "denny caknan satru",
            ),
            "INDO" to listOf(
                "nadhif basalamah penjaga hati", "aftershine aku ikhlas", "tulus hati hati di jalan", "mahalini sial",
                "bernadya untungnya hidup harus tetap berjalan", "raim laode komang", "juicy luicy lantas", "fourtwnty mangu",
                "sheila on 7 dan", "noah separuh aku",
            ),
            "DJ" to listOf("v:dj jedag jedug full bass", "v:dj tiktok viral terbaru", "v:dj angklung", "v:dj penjaga hati remix", "v:dj funkot", "v:dj breakbeat melody"),
            "BARAT" to listOf(
                "bruno mars uptown funk", "lewis capaldi someone you loved", "dua lipa levitating", "ed sheeran perfect",
                "the weeknd blinding lights", "pharrell williams happy", "alan walker faded",
            ),
            "KPOP" to listOf("newjeans hype boy", "bts dynamite", "blackpink how you like that", "iu love wins all"),
            "RELIGI" to listOf("maher zain rahmatun lil alamin", "sabyan ya habibal qolbi", "opick tombo ati", "haddad alwi ya thoybah"),
        )

    private class Entry(val kind: String, val track: Track)

    @Test
    fun compare() =
        runBlocking {
            val entries = ArrayList<Entry>()
            for ((kind, queries) in library) {
                for (q0 in queries) {
                    val videos = q0.startsWith("v:")
                    val q = q0.removePrefix("v:")
                    val t =
                        runCatching {
                            yt.search(q, if (videos) SearchFilter.VIDEOS else SearchFilter.SONGS).shelves.firstOrNull()?.items?.filterIsInstance<Track>()
                                ?.firstOrNull { (it.durationSec ?: 0) in 90..600 }
                        }.getOrNull()
                    if (t == null) println("mix-live: nothing for $q") else entries += Entry(kind, t)
                }
            }
            val report = StringBuilder()
            fun say(s: String) {
                println(s)
                report.appendLine(s)
            }
            say("library: ${entries.size} songs")
            for (e in entries) say("  ${e.kind.padEnd(6)} ${e.track.title} - ${e.track.artists.joinToString { it.name }}  lang=${LangGuess.guess(e.track.title)}")

            val graph = ArtistGraph()
            for (e in entries) e.track.artists.firstOrNull()?.let { graph.noteTitle(it.name, e.track.title) }
            run("1 fresh install (titles only)", entries, graph, ::say)

            // warm-up: the radios of 20 songs of different artists
            val learnedArtists = HashSet<String>()
            var learned = 0
            for (e in entries.shuffled(Random(5))) {
                if (learned >= 20) break
                val a = e.track.artists.firstOrNull()?.name?.let(ArtistGraph::key) ?: continue
                if (!learnedArtists.add(a)) continue
                if (learn(graph, e.track)) learned++
            }
            run("2 after the Wi-Fi warm-up (20 radios)", entries, graph, ::say)

            for (e in entries) if (!graph.learned(e.track.videoId)) learn(graph, e.track)
            run("3 after every song's radio", entries, graph, ::say)
            // how the pop artists relate (K-pop should sit apart from Western pop)
            val pop = entries.filter { it.kind == "KPOP" || it.kind == "BARAT" }.mapNotNull { e -> e.track.artists.firstOrNull()?.name?.let { e.kind to it } }.distinctBy { it.second }
            say("==== pop artists: relation (rows/cols as listed)")
            for ((k, a) in pop) say("  ${(k + " " + a).take(22).padEnd(22)} " + pop.joinToString(" ") { (_, b) -> graph.rel(a, b)?.let { "%.2f".format(it) } ?: "  - " })
            for ((k, a) in pop.filter { it.first == "KPOP" }) say("  $a langs=${graph.langVotesOf(a)}")
            File(dir, "report.txt").writeText(report.toString())
        }

    /** Learns a song's related list, the one the app stores the first time a song is played. */
    private suspend fun learn(graph: ArtistGraph, t: Track): Boolean {
        val related = runCatching { yt.related(t.videoId).flatMap { it.items }.filterIsInstance<Track>() }.getOrNull() ?: return false
        if (related.isEmpty()) return false
        graph.learnRadio(t.videoId, t.artists.map { it.name }, related.map { it.title to it.artists.map { a -> a.name } })
        return true
    }

    private fun songOf(e: Entry, graph: ArtistGraph): MixSong {
        val artists = e.track.artists.map { it.name }
        val main = artists.firstOrNull()
        return MixSong.of(e.track.title, artists, null, main?.let(graph::langVotesOf).orEmpty(), main?.let(graph::sceneVotesOf).orEmpty())
    }

    private fun run(name: String, entries: List<Entry>, graph: ArtistGraph, say: (String) -> Unit) {
        val songs = entries.map { songOf(it, graph) }
        val relCache = HashMap<Pair<String, String>, Float?>()
        val rel = { a: String, b: String -> relCache.getOrPut(a to b) { graph.rel(a, b) } }
        val idx = entries.indices.toList()
        var changes = 0
        var uniform = 0
        var sample: List<Int> = emptyList()
        repeat(50) { seed ->
            val r = Random(seed)
            val start = idx[r.nextInt(idx.size)]
            val order = listOf(start) + MixOrder.order(idx - start, { songs[it] }, songs[start], rel, r)
            if (seed == 0) sample = order
            changes += order.zipWithNext().count { (a, b) -> entries[a].kind != entries[b].kind }
            val u = idx.shuffled(r)
            uniform += u.zipWithNext().count { (a, b) -> entries[a].kind != entries[b].kind }
        }
        // how alike the kinds are on average (rows: from, columns: to)
        val kinds = entries.map { it.kind }.distinct()
        say("==== $name: mean similarity between kinds")
        say("        " + kinds.joinToString(" ") { it.take(6).padStart(6) })
        for (a in kinds) {
            val row = kinds.map { b ->
                val pairs = idx.flatMap { i -> idx.filter { j -> j != i && entries[i].kind == a && entries[j].kind == b }.map { j -> i to j } }
                if (pairs.isEmpty()) 0.0 else pairs.map { (i, j) -> MixOrder.similarity(songs[i], songs[j], rel).toDouble() }.average()
            }
            say("  ${a.take(6).padEnd(6)}" + row.joinToString(" ") { "%6.2f".format(it) })
        }
        say("==== $name: kind changes per pass ${"%.1f".format(changes / 50.0)} (uniform shuffle ${"%.1f".format(uniform / 50.0)}, least possible ${entries.map { it.kind }.toSet().size - 1}); graph knows ${graph.size} artists")
        for (i in sample) {
            val e = entries[i]
            val s = songs[i]
            say("  ${e.kind.padEnd(6)} ${(e.track.title + " - " + e.track.artists.firstOrNull()?.name).take(60).padEnd(60)} ${s.lang ?: "-"} e=${"%.2f".format(s.energy)}${if (s.religious) " religi" else ""}")
        }
    }
}
