package com.auvalys.music.feature.profile

import com.auvalys.music.feature.profile.ProfileStatsBuilder.ArtistInfo
import com.auvalys.music.feature.profile.ProfileStatsBuilder.Input
import com.auvalys.music.feature.profile.ProfileStatsBuilder.SongPlay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shared stats of a profile (DENGAR-BERSAMA-2.md 2.2, 3.1): what goes out, and what never does. */
class ProfileStatsBuilderTest {
    private fun song(
        id: String,
        ms: Long,
        vararg artists: Pair<String, String>,
        title: String = "Lagu $id",
        thumb: String? = "https://i.ytimg.com/vi/$id/hq.jpg",
        dur: Int? = 200,
    ) = SongPlay(id, title, artists.toList(), thumb, dur, ms)

    private fun input(songs: List<SongPlay>, artists: List<ArtistInfo> = emptyList(), streak: Int = 4, best: Int = 9) =
        Input(streak = streak, best = best, msWeek = 0, msMonth = 0, msTotal = 0, plays = 0, songs = songs, artists = artists)

    private fun parse(body: String): JsonObject = Json.parseToJsonElement(body).jsonObject

    @Test
    fun songsAndArtistsOnlyOnThePhoneNeverLeaveIt() {
        val s =
            ProfileStatsBuilder.summary(
                input(
                    listOf(
                        song("local:123", 9_000_000, "name:kucing" to "Kucing Rumah"),
                        song("dQw4w9WgXcQ", 100_000, "UCa" to "Rick"),
                    ),
                    listOf(ArtistInfo("name:kucing", "Kucing Rumah", null), ArtistInfo("UCa", "Rick Astley", "https://lh3.googleusercontent.com/a")),
                ),
            )
        assertEquals(listOf("dQw4w9WgXcQ"), s.topSongs.map { it.id })
        assertEquals("the artist's own name and picture", listOf(ProfileArtist("Rick Astley", "https://lh3.googleusercontent.com/a")), s.topArtists)
    }

    @Test
    fun topFiveByListeningTimeEachSongOnce() {
        val songs = (1..8).map { song("id_$it", it * 1000L, "UC$it" to "Artis $it") } + song("id_8", 50L, "UC8" to "Artis 8")
        val s = ProfileStatsBuilder.summary(input(songs))
        assertEquals(listOf("id_8", "id_7", "id_6", "id_5", "id_4"), s.topSongs.map { it.id })
        assertEquals(listOf("Artis 8", "Artis 7", "Artis 6", "Artis 5", "Artis 4"), s.topArtists.map { it.name })
    }

    @Test
    fun anArtistAddsUpTheirSongs() {
        val songs =
            listOf(
                song("aaaaaaaaaaa", 150_000, "UCb" to "Banda"),
                song("bbbbbbbbbbb", 100_000, "UCa" to "Alin", "UCc" to "Cita"),
                song("ccccccccccc", 100_000, "UCa" to "Alin"),
            )
        val s = ProfileStatsBuilder.summary(input(songs))
        assertEquals(listOf("Alin", "Banda", "Cita"), s.topArtists.map { it.name })
        // a song with no listening is left out
        assertTrue(ProfileStatsBuilder.summary(input(listOf(song("zzzzzzzzzzz", 0, "UCz" to "Z")))).topSongs.isEmpty())
    }

    @Test
    fun textsAreCappedLikeTheServersSong() {
        val long = "x".repeat(400)
        val p =
            song(
                "eeeeeeeeeee",
                1000,
                "k1" to "a".repeat(150),
                "k2" to "Dua - Topic",
                "k3" to " ",
                "k4" to "Empat",
                "k5" to "Lima",
                title = long,
                thumb = "https://" + "c".repeat(600),
                dur = 0,
            )
        val out = ProfileStatsBuilder.summary(input(listOf(p))).topSongs.single()
        assertEquals(200, out.title.length)
        assertEquals("three artists at most, blanks left out, the Topic mark taken off", listOf("a".repeat(100), "Dua", "Empat"), out.artists)
        assertNull("a cover longer than 500 characters is dropped", out.thumb)
        assertNull("no length of 0 s", out.dur)
        assertNull("http covers never go", ProfileStatsBuilder.summary(input(listOf(song("fffffffffff", 1, "k" to "A", thumb = "http://x/y.jpg")))).topSongs.single().thumb)
        assertEquals("an empty title becomes the id", "ggggggggggg", ProfileStatsBuilder.summary(input(listOf(song("ggggggggggg", 1, title = "  ")))).topSongs.single().title)
    }

    @Test
    fun minutesRoundDownAndTheBestStreakIsNeverBelowTheCurrentOne() {
        val s =
            ProfileStatsBuilder.summary(
                Input(streak = 12, best = 7, msWeek = 119_999, msMonth = 60_000L * 90 + 59_999, msTotal = -5, plays = 345, songs = emptyList(), artists = emptyList()),
            )
        assertEquals(1L, s.minutesWeek)
        assertEquals(90L, s.minutesMonth)
        assertEquals(0L, s.minutesTotal)
        assertEquals(12, s.best)
        assertEquals(345L, s.plays)
        assertEquals(0, ProfileStatsBuilder.summary(input(emptyList(), streak = -3, best = -1)).streak)
    }

    @Test
    fun notSharedSendsNothingButTheFlag() {
        val stats = ProfileStatsBuilder.summary(input(listOf(song("dQw4w9WgXcQ", 600_000, "UCa" to "Rick")), streak = 30, best = 40))
        val o = parse(ProfileStatsBuilder.body(stats, public = false, at = 1234L))
        assertFalse(o["public"]!!.jsonPrimitive.boolean)
        for (k in listOf("streak", "best", "minutesWeek", "minutesMonth", "minutesTotal", "plays")) assertEquals(k, 0L, o[k]!!.jsonPrimitive.long)
        assertTrue((o["topSongs"] as JsonArray).isEmpty())
        assertTrue((o["topArtists"] as JsonArray).isEmpty())
        assertEquals(1234L, o["at"]!!.jsonPrimitive.long)
        // shared: everything, in the contract's names
        val shared = parse(ProfileStatsBuilder.body(stats, public = true, at = 99L))
        assertTrue(shared["public"]!!.jsonPrimitive.boolean)
        assertEquals(30L, shared["streak"]!!.jsonPrimitive.long)
        assertEquals(40L, shared["best"]!!.jsonPrimitive.long)
        val first = shared["topSongs"]!!.jsonArray.first().jsonObject
        assertEquals(setOf("id", "title", "artists", "thumb", "dur"), first.keys)
        assertEquals(setOf("name"), shared["topArtists"]!!.jsonArray.first().jsonObject.keys)
    }

    @Test
    fun theBodyStaysUnderTheServersLimit() {
        val wide = "é".repeat(200)
        val songs =
            (1..5).map { i ->
                song("id_long_$i", 1000L * i, "k$i" to "ü".repeat(100), "j$i" to "ö".repeat(100), "m$i" to "ä".repeat(100), title = wide, thumb = "https://" + "t".repeat(480))
            }
        val artists = (1..5).map { i -> ArtistInfo("k$i", "ü".repeat(99) + i, "https://" + "p".repeat(480)) }
        val s = ProfileStatsBuilder.summary(input(songs, artists))
        val body = ProfileStatsBuilder.body(s, public = true, at = System.currentTimeMillis())
        val size = body.toByteArray(Charsets.UTF_8).size
        assertTrue("$size bytes", size <= ProfileStatsBuilder.MAX_BYTES)
        // the songs stay; only pictures had to go
        assertEquals(5, parse(body)["topSongs"]!!.jsonArray.size)
    }

    @Test
    fun theHashIgnoresTheTimeButNotTheFlagOrTheData() {
        val a = ProfileStatsBuilder.summary(input(listOf(song("dQw4w9WgXcQ", 600_000, "UCa" to "Rick"))))
        val b = ProfileStatsBuilder.summary(input(listOf(song("dQw4w9WgXcQ", 660_000, "UCa" to "Rick")), streak = 5))
        assertEquals(ProfileStatsBuilder.hash(a, true), ProfileStatsBuilder.hash(a.copy(at = 5), true))
        assertNotEquals(ProfileStatsBuilder.hash(a, true), ProfileStatsBuilder.hash(a, false))
        assertNotEquals(ProfileStatsBuilder.hash(a, true), ProfileStatsBuilder.hash(b, true))
        assertEquals("not shared: the data does not matter", ProfileStatsBuilder.hash(a, false), ProfileStatsBuilder.hash(b, false))
    }
}
