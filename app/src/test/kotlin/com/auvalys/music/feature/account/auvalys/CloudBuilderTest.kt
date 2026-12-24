package com.auvalys.music.feature.account.auvalys

import com.auvalys.music.core.db.PlayEventEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.feature.account.auvalys.CloudFixtures.DAY
import com.auvalys.music.feature.account.auvalys.CloudFixtures.NOW
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import kotlin.random.Random

/** Format 1 of the account backup (AKUN-AUVALYS.md section 3): what goes in, what never does, sizes and hashes. */
class CloudBuilderTest {
    private fun kinds(records: List<JsonObject>) = records.map { it.s("k") }

    @Test
    fun secretsAreNeverInTheBackup() {
        val (gz, _) = CloudFixtures.build(CloudFixtures.smallLibrary())
        val text = CloudFixtures.json(gz)
        for (secret in listOf("very-secret-cookie", "SAPISID", "spdc-secret-value", "secret-account", "session-secret", "key-secret")) {
            assertFalse("secret value \"$secret\" left out", text.contains(secret))
        }
        for (key in listOf("youtube_cookie", "spotify_sp_dc", "account_name", "lastfm_session_key", "openrouter_api_key")) {
            assertFalse("secret key \"$key\" left out", text.contains(key))
        }
        val settings = CloudFixtures.records(gz).first { it.s("k") == CloudFormat.SETTINGS }
        val keys = (settings["prefs"] as JsonArray).map { ((it as JsonObject)["k"] as JsonPrimitive).content }
        assertEquals("only the user's own settings, in key order (no secret, nothing of this phone)", listOf("crossfade_seconds", "theme_mode"), keys)
        assertFalse("aliases are their own record, not a setting", keys.contains(CloudFormat.ALIASES_KEY))
        assertFalse("streak recoveries are their own record", keys.contains(CloudFormat.STREAK_KEY))
    }

    @Test
    fun theFileIsOneArrayWithTheHeadFirstAndTheEndLast() {
        val (gz, built) = CloudFixtures.build(CloudFixtures.smallLibrary())
        val records = CloudFixtures.records(gz)
        val head = CloudHead.of(records.first())
        assertNotNull("head first", head)
        assertEquals("format version", 1, head!!.version)
        assertEquals("install id", "device-A", head.device)
        assertEquals("app version", "5.0.0-test", head.app)
        assertEquals("end last", CloudFormat.END, records.last().s("k"))
        assertEquals("record count in the end record", records.size.toLong(), records.last().n("n"))
        assertEquals("records counted", records.size, built.records)
        val order = kinds(records).distinct()
        assertTrue("songs before playlists", order.indexOf(CloudFormat.SONG) < order.indexOf(CloudFormat.PLAYLIST))
        assertTrue("playlists before plays", order.indexOf(CloudFormat.PLAYLIST) < order.indexOf(CloudFormat.PLAYS))
        assertTrue("days after the condensed plays", order.indexOf(CloudFormat.OLD) < order.indexOf(CloudFormat.DAYS))
    }

    @Test
    fun whatIsKeptAndWhatIsLeftOut() {
        val records = CloudFixtures.records(CloudFixtures.build(CloudFixtures.smallLibrary()).first)
        val songs = records.filter { it.s("k") == CloudFormat.SONG }
        assertEquals("every song, numbered in order", (0 until songs.size).map { it.toLong() }, songs.map { it.n("i") })
        val third = songs.first { it.s("id") == "song00003cc" }
        assertNull("a phone file cover is not kept", third.s("th"))
        assertTrue("web covers are kept", songs.first { it.s("id") == "song00001aa" }.s("th")!!.startsWith("https://"))
        assertTrue("blocked mark", songs.first { it.s("id") == "song00005ee" }.b("b"))
        assertNull("no play counts in a song (they come from the plays)", third["playCount"])
        val lists = records.filter { it.s("k") == CloudFormat.PLAYLIST }
        assertEquals("generated lists left out", listOf("PLremote123", "local:pl-1"), lists.map { it.s("id") })
        val own = lists.first { it.s("id") == "local:pl-1" }
        val idOf = songs.associate { it.n("i")!! to it.s("id") }
        assertEquals("own list songs in order, unknown ones dropped", listOf("song00002bb", "song00001aa", "local:4711"), own.longs("s")!!.map { idOf[it] })
        assertNull("custom cover file not kept", own.s("th"))
        assertEquals("one followed artist", 1, records.count { it.s("k") == CloudFormat.ARTIST })
        val lyrics = records.filter { it.s("k") == CloudFormat.LYRICS }
        assertEquals("hand-made, offset and romanization rows", 3, lyrics.size)
        assertEquals("hand-made text kept", "[00:01.00]Baris satu", lyrics.first { it.b("pin") }.s("sy"))
        assertNull("a found text is not kept, only the switch", lyrics.first { it.b("nr") }.s("sy"))
        assertEquals("one pick", 1, records.count { it.s("k") == CloudFormat.PICK })
        assertEquals("one pin", 1, records.count { it.s("k") == CloudFormat.PIN })
        assertEquals("aliases", "Nama Lain", (records.first { it.s("k") == CloudFormat.ALIASES }["m"] as JsonObject).s("UCaaa"))
        assertNotNull("equalizer", records.first { it.s("k") == CloudFormat.EQ }["data"] as? JsonObject)
    }

    @Test
    fun playsAreDeltaCodedAndOldOnesCondensedPerMonth() {
        val src = CloudFixtures.smallLibrary()
        val records = CloudFixtures.records(CloudFixtures.build(src).first)
        val songs = records.filter { it.s("k") == CloudFormat.SONG }.associate { it.s("id") to it.n("i")!! }
        val p = records.first { it.s("k") == CloudFormat.PLAYS && it.n("s") == songs["song00001aa"] }.longs("p")!!
        var at = 0L
        val starts = ArrayList<Long>()
        for (j in p.indices step 2) {
            at = if (j == 0) p[0] else at + p[j]
            starts += at
        }
        assertEquals("every recent play, oldest first", src.plays.filter { it.songId == "song00001aa" }.map { it.startedAt }.sorted(), starts)
        val old = records.filter { it.s("k") == CloudFormat.OLD }
        assertEquals("one song with old plays", listOf(songs["song00002bb"]), old.map { it.n("s") })
        val m = old[0].longs("m")!!
        assertEquals("all five old plays counted", 5L, (m.indices step 3).sumOf { m[it + 1] })
        assertEquals("their time", 1_000_000L, (m.indices step 3).sumOf { m[it + 2] })
        val d = records.first { it.s("k") == CloudFormat.DAYS }.longs("d")!!
        assertEquals("their five days", 5, d.size)
        assertFalse("no old play kept one by one", records.any { it.s("k") == CloudFormat.PLAYS && it.n("s") == songs["song00002bb"] })
    }

    @Test
    fun theSameLibraryGivesTheSameBytes() {
        val (a, ba) = CloudFixtures.build(CloudFixtures.smallLibrary())
        val (b, bb) = CloudFixtures.build(CloudFixtures.smallLibrary(), CloudFixtures.env(now = NOW + 3_600_000L))
        assertEquals("content hash", ba.contentHash, bb.contentHash)
        assertArrayEquals("gzip bytes", a, b)
        val changed = CloudFixtures.smallLibrary().apply { songs[1] = songs[1].copy(likedAt = NOW) }
        assertNotEquals("a like changes the hash", ba.contentHash, CloudFixtures.build(changed).second.contentHash)
    }

    @Test
    fun hashesAndSizesMatchTheBytes() {
        val (gz, built) = CloudFixtures.build(CloudFixtures.smallLibrary())
        fun hex(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
        assertEquals("gzip size", gz.size.toLong(), built.gzipBytes)
        assertEquals("gzip hash (X-Backup-Sha256)", hex(gz), built.gzipHash)
        val json = CloudFixtures.json(gz).toByteArray(Charsets.UTF_8)
        assertEquals("JSON size", json.size.toLong(), built.jsonBytes)
        assertEquals("content hash", hex(json), built.contentHash)
        assertEquals("gzip magic", 0x1f, gz[0].toInt() and 0xff)
        assertEquals("gzip magic 2", 0x8b, gz[1].toInt() and 0xff)
    }

    @Test
    fun stringsSurviveEscaping() {
        val odd = "Kutip \" garis \\ baris\nbaru\ttab \u0001   emoji 🎵 é"
        val src = FakeSource().apply { songs += CloudFixtures.song("oddsong0001", title = odd) }
        val records = CloudFixtures.records(CloudFixtures.build(src).first)
        assertEquals("title read back", odd, records.first { it.s("k") == CloudFormat.SONG }.s("t"))
        // the whole file is valid JSON for any reader
        Json.parseToJsonElement(CloudFixtures.json(CloudFixtures.build(src).first))
    }

    @Test
    fun anEmptyPhoneGivesAHeadAndAnEnd() {
        val records = CloudFixtures.records(CloudFixtures.build(FakeSource()).first)
        assertEquals("head and end only", listOf(CloudFormat.HEAD, CloudFormat.END), kinds(records))
    }

    @Test
    fun aBigLibraryStaysWellUnderTheLimit() {
        val src = bigLibrary(plays = 100_000)
        val t0 = System.nanoTime()
        val (gz, built) = CloudFixtures.build(src)
        val ms = (System.nanoTime() - t0) / 1_000_000
        println(
            "big library: ${src.songs.size} songs, ${src.playlists.size} playlists, ${src.plays.size} plays -> " +
                "${built.records} records, ${built.jsonBytes / 1024} KB JSON, ${built.gzipBytes / 1024} KB gzip, $ms ms",
        )
        assertTrue("under the server's 4 MB", gz.size < CloudFormat.MAX_BYTES)
        assertEquals("every play counted", 100_000, built.counts.plays)
        val small = CloudFixtures.build(src, CloudFixtures.env(months = 0)).second
        println("same library, every play condensed: ${small.gzipBytes / 1024} KB gzip")
        assertTrue("condensing makes it smaller", small.gzipBytes < built.gzipBytes)
    }

    companion object {
        /** A heavy listener: 6000 songs, 40 playlists, [plays] plays over 30 months. */
        internal fun bigLibrary(plays: Int, seed: Int = 7): FakeSource {
            val r = Random(seed)
            val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"
            fun id() = (1..11).map { chars[r.nextInt(chars.length)] }.joinToString("")
            val words = listOf("cinta", "hati", "malam", "rindu", "kamu", "pergi", "pulang", "sayang", "dunia", "bintang", "hujan", "lagu", "kisah", "janji", "luka")
            fun title() = (1..r.nextInt(2, 5)).joinToString(" ") { words[r.nextInt(words.size)] }.replaceFirstChar { it.uppercase() }
            val artists = (0 until 900).map { "Artis ${title()}" to "UC" + id() + id() }
            return FakeSource().apply {
                repeat(6000) { i ->
                    val a = artists[r.nextInt(artists.size)]
                    songs +=
                        com.auvalys.music.core.db.SongEntity(
                            id = id(),
                            title = title(),
                            artistNames = a.first,
                            artistIds = a.second,
                            albumId = "MPREb_" + id(),
                            albumTitle = title(),
                            durationSec = r.nextInt(120, 360),
                            thumbnailUrl = "https://lh3.googleusercontent.com/" + (1..90).map { chars[r.nextInt(chars.length)] }.joinToString("") + "=w544-h544-l90-rj",
                            likedAt = if (i % 2 == 0) NOW - r.nextLong(1, 900) * DAY else null,
                            addedAt = if (i % 3 != 2) NOW - r.nextLong(1, 900) * DAY else null,
                        )
                }
                repeat(40) { p ->
                    playlists += PlaylistEntity("local:pl-$p", title(), createdAt = NOW - 300 * DAY, updatedAt = NOW - p * DAY) to (0 until 120).map { songs[r.nextInt(songs.size)].id }
                }
                // a long tail: a few favourites take most plays
                repeat(plays) {
                    val s = songs[minOf(songs.size - 1, (r.nextDouble() * r.nextDouble() * songs.size).toInt())]
                    this.plays += PlayEventEntity(songId = s.id, startedAt = NOW - r.nextLong(0, 900L * DAY), playedMs = r.nextLong(30_000, 360_000))
                }
            }
        }
    }
}
