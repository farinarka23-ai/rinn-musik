package com.auvalys.music.feature.account.auvalys

import com.auvalys.engine.lyrics.SourceNames
import com.auvalys.music.core.db.LyricsEntity
import com.auvalys.music.core.db.PlayEventEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistSongEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.feature.account.auvalys.CloudFixtures.DAY
import com.auvalys.music.feature.account.auvalys.CloudFixtures.NOW
import com.auvalys.music.feature.backup.FakeTarget
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Restoring an account backup (AKUN-AUVALYS.md section 3): a merge that adds only what is missing, never twice. */
class CloudRestoreTest {
    /** This phone with the phone file "Rekaman Rumah" under its own id. */
    private fun phone(t: FakeCloudTarget = FakeCloudTarget()) =
        t.apply { base.songs["local:99"] = SongEntity(id = "local:99", title = "rekaman rumah", artistNames = "", durationSec = 95) }

    private fun snapshot(t: FakeCloudTarget) =
        listOf(
            t.base.songs.values.toList(),
            t.base.playlists.values.toList(),
            t.base.entries.mapValues { it.value.toList() },
            t.base.plays.map { it.songId + "@" + it.startedAt + "/" + it.playedMs },
            t.base.artists.values.toList(),
            t.base.albums.values.toList(),
            t.base.podcasts.values.toList(),
            t.base.lyrics.values.toList(),
            t.picks.values.toList(),
            t.pins.values.toList(),
            t.removals.toList(),
            t.base.aliasMap,
            t.streak,
        ).toString()

    @Test
    fun everythingComesBackOnAnEmptyPhone() {
        val t = phone()
        val r = CloudFixtures.restore(CloudFixtures.build(CloudFixtures.smallLibrary()).first, t, settings = true)

        val one = t.base.songs.getValue("song00001aa")
        assertEquals("title", "Lagu song00001aa", one.title)
        assertEquals("liked at", NOW - 10 * DAY, one.likedAt)
        assertEquals("library since", NOW - 11 * DAY, one.addedAt)
        assertTrue("blocked mark kept", t.base.songs.getValue("song00005ee").blocked)
        assertNull("a phone file of the old phone is never stored under its old id", t.base.songs["local:4711"])
        assertEquals("the phone file here got the like", NOW - 8 * DAY, t.base.songs.getValue("local:99").likedAt)

        val own = t.base.playlistByTitle("Santai").single()
        assertEquals("own list keeps its id", "local:pl-1", own.id)
        assertEquals("songs in order, the phone file matched", listOf("song00002bb", "song00001aa", "local:99"), t.base.songIdsOf(own.id))
        val remote = t.base.playlists.getValue("PLremote123")
        assertEquals("YouTube list saved by its id", "PLremote123", remote.remoteId)
        assertFalse("not editable", remote.editable)
        assertEquals("YouTube's count", 42, remote.remoteSongCount)
        assertNull("generated list not restored", t.base.playlists["auto:weekly"])

        assertEquals("recent plays one by one", 30, t.base.plays.count { it.songId == "song00001aa" })
        assertEquals("the phone file's play", 1, t.base.plays.count { it.songId == "local:99" })
        assertEquals("old plays as many as there were", 5, t.base.plays.count { it.songId == "song00002bb" })
        assertEquals("old plays keep their time", 1_000_000L, t.base.plays.filter { it.songId == "song00002bb" }.sumOf { it.playedMs })
        assertEquals("song totals grow with the plays", 30, t.base.songs.getValue("song00001aa").playCount)
        assertEquals("total play time", 30 * 180_000L, t.base.songs.getValue("song00001aa").totalPlayMs)
        assertEquals("plays counted", 36, r.plays)

        assertNotNull("followed artist", t.base.artists.getValue("UCfollowed").followedAt)
        assertNotNull("saved album", t.base.albums.getValue("MPREb_saved").savedAt)
        assertNotNull("saved podcast", t.base.podcasts.getValue("MPSPshow").savedAt)

        val hand = t.base.lyrics.getValue("song00001aa")
        assertTrue("hand-made lyrics", hand.pinned)
        assertEquals("their text", "[00:01.00]Baris satu", hand.synced)
        val offset = t.base.lyrics.getValue("song00002bb")
        assertEquals("a timing offset waits on a not-found row", SourceNames.NOT_FOUND, offset.source)
        assertEquals("the offset", 750, offset.offsetMs)
        assertFalse("romanization off kept", t.base.lyrics.getValue("song00003cc").romanize)
        assertEquals("the chosen source", "kugou", t.picks.getValue("song00002bb").source)
        assertEquals("speed dial pin", 1, t.pins.size)
        assertEquals("removed play remembered", 1, t.removals.size)
        assertEquals("alias", "Nama Lain", t.base.aliasMap!!["UCaaa"])
        assertEquals("streak recovery", setOf("20400:20399"), t.streak)
        assertEquals("settings written", 1, t.settingsWritten.size)
        assertFalse("never a secret among them", t.settingsWritten[0].contains("cookie"))
        assertEquals("equalizer merged with its curve", true, t.eqMerges.single().second)

        assertEquals("two playlists", 2, r.playlists)
        assertTrue("liked counted", r.liked >= 2)
        assertEquals("settings counted", 2, r.settings)
    }

    @Test
    fun aSecondRestoreAddsNothing() {
        val gz = CloudFixtures.build(CloudFixtures.smallLibrary()).first
        val t = phone()
        CloudFixtures.restore(gz, t, settings = false)
        val before = snapshot(t)
        val again = CloudFixtures.restore(gz, t, settings = false)
        assertEquals("nothing changed", before, snapshot(t))
        assertTrue("nothing new reported: $again", again.nothingNew)
    }

    @Test
    fun settingsAreWrittenOnlyWhenAsked() {
        val gz = CloudFixtures.build(CloudFixtures.smallLibrary()).first
        val t = FakeCloudTarget()
        val r = CloudFixtures.restore(gz, t, settings = false)
        assertTrue("no settings written", t.settingsWritten.isEmpty())
        assertEquals("none counted", 0, r.settings)
        assertEquals("equalizer presets still added, the curve not", false, t.eqMerges.single().second)
    }

    @Test
    fun nothingTheUserHasIsReplaced() {
        val gz = CloudFixtures.build(CloudFixtures.smallLibrary()).first
        val t = FakeCloudTarget()
        // the user already has song 1 (liked earlier, own title), a list "Santai" with other songs, lyrics for song 1
        t.base.songs["song00001aa"] = SongEntity(id = "song00001aa", title = "Judul Saya", artistNames = "Saya", likedAt = NOW - 100 * DAY, playCount = 3)
        t.base.playlists["local:mine"] = PlaylistEntity("local:mine", "Santai")
        t.base.entries["local:mine"] = mutableListOf(PlaylistSongEntity("local:mine", 0, "other000000"))
        t.base.lyrics["song00001aa"] = LyricsEntity("song00001aa", "lrclib", synced = "[00:02.00]punya saya", offsetMs = 300)
        t.base.aliasMap = linkedMapOf("UCaaa" to "Nama Saya")
        CloudFixtures.restore(gz, t)

        val one = t.base.songs.getValue("song00001aa")
        assertEquals("title kept", "Judul Saya", one.title)
        assertEquals("the earliest like", NOW - 100 * DAY, one.likedAt)
        assertEquals("own count plus the restored plays", 33, one.playCount)
        assertEquals("the user's list is untouched", listOf("other000000"), t.base.songIdsOf("local:mine"))
        assertEquals("the restored list next to it under a new name", listOf("Santai", "Santai (2)"), t.base.playlists.values.map { it.title }.filter { it.startsWith("Santai") }.sorted())
        assertEquals("the user's lyrics stay", "[00:02.00]punya saya", t.base.lyrics.getValue("song00001aa").synced)
        assertEquals("their offset stays", 300, t.base.lyrics.getValue("song00001aa").offsetMs)
        assertEquals("the user's alias wins", "Nama Saya", t.base.aliasMap!!["UCaaa"])
    }

    @Test
    fun theSamePhoneWithItsRealPlaysGetsNothingDoubled() {
        val src = CloudFixtures.smallLibrary()
        val gz = CloudFixtures.build(src).first
        val t = FakeCloudTarget()
        // the phone still has every song and every real play (old ones too)
        for (s in src.songs) if (!s.id.startsWith("local:")) t.base.songs[s.id] = s
        for (p in src.plays) if (!p.songId.startsWith("local:")) t.base.plays += p
        val playsBefore = t.base.plays.size
        CloudFixtures.restore(gz, t)
        assertEquals("no play added (old ones counted per month)", playsBefore, t.base.plays.size)
    }

    @Test
    fun aRestoreThatStoppedIsCompletedByTheNextOne() {
        val gz = CloudFixtures.build(CloudBuilderTest.bigLibrary(plays = 3000)).first
        val full = FakeCloudTarget()
        CloudFixtures.restore(gz, full)
        val t = FakeCloudTarget(FakeTarget().apply { failAt = 4 })
        try {
            CloudFixtures.restore(gz, t)
            fail("the fifth transaction fails")
        } catch (e: IllegalStateException) {
            // stopped half way
        }
        assertTrue("some was written", t.base.songs.isNotEmpty())
        t.base.failAt = Int.MAX_VALUE
        CloudFixtures.restore(gz, t)
        assertEquals("songs complete", full.base.songs.keys, t.base.songs.keys)
        assertEquals("plays complete, none twice", full.base.plays.map { it.songId + "@" + it.startedAt }.sorted(), t.base.plays.map { it.songId + "@" + it.startedAt }.sorted())
        assertEquals("playlists complete", full.base.playlists.keys, t.base.playlists.keys)
    }

    @Test
    fun playsOfAClearedHistoryOrInTheFutureStayOut() {
        val src = FakeSource().apply {
            songs += CloudFixtures.song("song0000001")
            plays += PlayEventEntity(songId = "song0000001", startedAt = NOW - 10 * DAY, playedMs = 60_000)
            plays += PlayEventEntity(songId = "song0000001", startedAt = NOW - 2 * DAY, playedMs = 60_000)
            plays += PlayEventEntity(songId = "song0000001", startedAt = NOW + 5 * DAY, playedMs = 60_000)
        }
        val t = FakeCloudTarget().apply { cleared = (NOW - 5 * DAY) / DAY }
        CloudFixtures.restore(CloudFixtures.build(src).first, t)
        assertEquals("only the play after the clearing", listOf(NOW - 2 * DAY), t.base.plays.map { it.startedAt })
    }

    @Test
    fun brokenOrNewerBackupsAreRefused() {
        val gz = CloudFixtures.build(CloudFixtures.smallLibrary()).first
        val json = CloudFixtures.json(gz)
        // cut off before the end record
        val cut = json.substring(0, json.lastIndexOf(",\n{\"k\":\"end\"")) + "\n]"
        try {
            runBlocking { CloudRestorer(FakeCloudTarget(), CloudFixtures.restoreEnv(), false).run(CloudReader.records(ByteArrayInputStream(cut.toByteArray()))) }
            fail("a backup without its end is refused")
        } catch (e: CloudBrokenException) {
            assertFalse("broken, not newer", e.newer)
        }
        val newer = json.replaceFirst("\"v\":1", "\"v\":2")
        try {
            runBlocking { CloudRestorer(FakeCloudTarget(), CloudFixtures.restoreEnv(), false).run(CloudReader.records(ByteArrayInputStream(newer.toByteArray()))) }
            fail("a newer format is refused")
        } catch (e: CloudBrokenException) {
            assertTrue("newer", e.newer)
        }
        try {
            runBlocking { CloudRestorer(FakeCloudTarget(), CloudFixtures.restoreEnv(), false).run(CloudReader.records(ByteArrayInputStream("[{\"k\":\"song\"}]".toByteArray()))) }
            fail("no head")
        } catch (e: CloudBrokenException) {
            // not a backup
        }
        assertNull("the head of something else", CloudReader.head(ByteArrayInputStream("{\"x\":1}".toByteArray())))
    }

    @Test
    fun unknownRecordsOfALaterFormatAreSkipped() {
        val json = CloudFixtures.json(CloudFixtures.build(CloudFixtures.smallLibrary()).first)
        val later = json.replaceFirst(",\n{\"k\":\"song\"", ",\n{\"k\":\"future_thing\",\"x\":[1,2,3]},\n{\"k\":\"song\"")
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(later.toByteArray()) }
        val t = FakeCloudTarget()
        CloudFixtures.restore(out.toByteArray(), t)
        assertTrue("songs restored", "song00001aa" in t.base.songs)
        assertNotNull("the head reads", GZIPInputStream(ByteArrayInputStream(out.toByteArray())).use { CloudReader.head(it) })
    }

    @Test
    fun condensedTimesAreStableAndInsideTheMonth() {
        val month = CloudTime.month(NOW - 1000 * DAY)
        val days = listOf(CloudTime.day(CloudTime.monthStart(month)) + 3, CloudTime.day(CloudTime.monthStart(month)) + 9)
        val a = CloudRules.condensedTimes("song0000001", month, 7, days)
        val b = CloudRules.condensedTimes("song0000001", month, 7, days)
        assertEquals("the same every time", a.toList(), b.toList())
        assertEquals("all different", 7, a.distinct().size)
        assertTrue("inside the month", a.all { it >= CloudTime.monthStart(month) && it < CloudTime.monthStart(month + 1) })
        assertTrue("on the days played", a.all { CloudTime.day(it) in days })
        assertTrue("a month without days uses its first day", CloudRules.condensedTimes("x", month, 2, emptyList()).all { CloudTime.day(it) == CloudTime.day(CloudTime.monthStart(month)) })
    }

    @Test
    fun aPhoneIsNearlyEmptyOnlyWithAlmostNothing() {
        assertTrue("fresh install", CloudRules.nearlyEmpty(LocalCounts(0, 0, 0, 0)))
        assertTrue("a few minutes of use", CloudRules.nearlyEmpty(LocalCounts(2, 3, 1, 20)))
        assertFalse("a real library", CloudRules.nearlyEmpty(LocalCounts(40, 3, 0, 20)))
        assertFalse("a real history", CloudRules.nearlyEmpty(LocalCounts(0, 0, 0, 400)))
        assertFalse("own playlists", CloudRules.nearlyEmpty(LocalCounts(0, 0, 3, 0)))
    }
}
