package com.auvalys.music.feature.temu

import com.auvalys.engine.temu.TasteSnapshot
import com.auvalys.engine.temu.TasteSong
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.feature.you.SongStat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the taste is uploaded, and how the phone's rows become the engine's plays. */
class TemuRulesTest {
    private val h = UploadRules.HOUR
    private val now = 1_764_400_000_000L

    @Test
    fun joiningAlwaysBuildsTheTaste() {
        assertTrue("never uploaded", UploadRules.due(UploadReason.JOINED, now, null, 0))
        assertTrue("just uploaded", UploadRules.due(UploadReason.JOINED, now, now - 1000, 1))
    }

    @Test
    fun theStartUploadNeedsAMembershipAnd20Hours() {
        assertFalse("not in any Titik Temu", UploadRules.due(UploadReason.START, now, null, 0))
        assertTrue("member, never uploaded", UploadRules.due(UploadReason.START, now, null, 1))
        assertFalse("19 hours ago", UploadRules.due(UploadReason.START, now, now - 19 * h, 2))
        assertFalse("exactly 20 hours ago", UploadRules.due(UploadReason.START, now, now - 20 * h, 2))
        assertTrue("21 hours ago", UploadRules.due(UploadReason.START, now, now - 21 * h, 2))
    }

    @Test
    fun aPageUploadsAtMostEverySixHours() {
        assertTrue("never", UploadRules.due(UploadReason.PAGE, now, null, 1))
        assertFalse("5 hours ago", UploadRules.due(UploadReason.PAGE, now, now - 5 * h, 1))
        assertTrue("7 hours ago", UploadRules.due(UploadReason.PAGE, now, now - 7 * h, 1))
    }

    @Test
    fun aTimeInTheFutureCountsAsOld() {
        assertTrue("clock moved back by a day", UploadRules.due(UploadReason.PAGE, now, now + 24 * h, 1))
        assertFalse("a few minutes of clock drift", UploadRules.due(UploadReason.PAGE, now, now + 60_000, 1))
    }

    @Test
    fun anUnchangedTasteIsNotSentAgain() {
        val a = TasteSnapshot(at = now, songs = listOf(TasteSong("x", "T", listOf("A"), w = 1000)))
        val b = a.copy(at = now + 7 * h)
        val c = a.copy(songs = a.songs + TasteSong("y", "U", listOf("B"), w = 400))
        assertEquals("the build time is not part of the hash", UploadRules.hash(a), UploadRules.hash(b))
        assertNotEquals("a new song changes it", UploadRules.hash(a), UploadRules.hash(c))
        assertFalse("same hash: not sent", UploadRules.send(UploadRules.hash(a), UploadRules.hash(b)))
        assertTrue("new hash: sent", UploadRules.send(UploadRules.hash(c), UploadRules.hash(a)))
        assertTrue("first upload", UploadRules.send(UploadRules.hash(a), null))
        assertEquals("sha-256 hex", 64, UploadRules.hash(a).length)
    }

    private fun song(id: String, title: String = "Song $id", artists: String = "Artist", liked: Boolean = false, thumb: String? = "https://lh3.googleusercontent.com/x=w544-h544", dur: Int? = 200, episode: Boolean = false, uploaded: Boolean = false, blocked: Boolean = false) =
        SongEntity(id = id, title = title, artistNames = artists, durationSec = dur, thumbnailUrl = thumb, likedAt = if (liked) 5L else null, episode = episode, uploaded = uploaded, blocked = blocked)

    private fun stat(s: SongEntity, ms: Long) = SongStat(s, plays = 1, ms = ms)

    @Test
    fun theTwoWindowsAreMergedPerSong() {
        val a = song("aaaaaaaaaaa", liked = true)
        val b = song("bbbbbbbbbbb")
        val plays = TastePlays.assemble(listOf(stat(a, 90_000)), listOf(stat(a, 40_000), stat(b, 60_000))) { if (it == "aaaaaaaaaaa") 0.7f else null }
        assertEquals("two songs", listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), plays.map { it.id })
        val pa = plays[0]
        assertEquals("recent window", 90_000L, pa.recentMs)
        assertEquals("older window", 40_000L, pa.olderMs)
        assertTrue("liked", pa.liked)
        assertEquals("energy", 0.7f, pa.energy!!, 0.0001f)
        val pb = plays[1]
        assertEquals("only older", 0L, pb.recentMs)
        assertEquals("older", 60_000L, pb.olderMs)
        assertFalse("not liked", pb.liked)
        assertNull("no energy", pb.energy)
    }

    @Test
    fun songsOthersCannotPlayAreLeftOut() {
        val rows =
            listOf(
                stat(song("local:42"), 100_000),
                stat(song("epepepepepe", episode = true), 100_000),
                stat(song("upupupupupu", uploaded = true), 100_000),
                stat(song("blblblblblb", blocked = true), 100_000),
                stat(song("nonamenonam", title = "  "), 100_000),
                stat(song("okokokokoko"), 100_000),
            )
        assertEquals("only the playable YouTube song", listOf("okokokokoko"), TastePlays.assemble(rows, emptyList()) { null }.map { it.id })
    }

    @Test
    fun rowsAreTidiedForTheSnapshot() {
        val p =
            TastePlays.assemble(
                listOf(stat(song("aaaaaaaaaaa", title = " Judul ", artists = "Denny Caknan - Topic, Happy Asmara, ", thumb = "file:///data/cover.jpg", dur = 0), -5)),
                emptyList(),
            ) { Float.NaN }.single()
        assertEquals("title trimmed", "Judul", p.title)
        assertEquals("artists split, Topic dropped", listOf("Denny Caknan", "Happy Asmara"), p.artists)
        assertNull("a phone file is not a cover others can load", p.thumbnail)
        assertNull("no length", p.durationSec)
        assertEquals("negative time counts as none", 0L, p.recentMs)
        assertNull("NaN energy is none", p.energy)
    }

    @Test
    fun theWindowsAreThirtyAndOneHundredEightyDays() {
        val w = TastePlays.windows(now)
        assertEquals("recent", now - 30 * TastePlays.DAY, w.recentFrom)
        assertEquals("older", now - 180 * TastePlays.DAY, w.olderFrom)
        assertEquals("to", now, w.to)
    }

    @Test
    fun namesAreJoinedLikeTheContract() {
        val two = { a: String, b: String -> "$a dan $b" }
        val more = { a: String, b: String, n: Int -> "$a, $b, +$n" }
        assertEquals("none", "", TemuNames.join(emptyList(), two, more))
        assertEquals("one", "Rizal", TemuNames.join(listOf("Rizal"), two, more))
        assertEquals("two", "Rizal dan Dapz", TemuNames.join(listOf("Rizal", "Dapz"), two, more))
        assertEquals("four", "Rizal, Dapz, +2", TemuNames.join(listOf("Rizal", "Dapz", "Ayu", "Bima"), two, more))
    }

    @Test
    fun theInitialIsTheFirstLetter() {
        assertEquals("lower case", "D", TemuNames.initial("dapz"))
        assertEquals("leading signs", "R", TemuNames.initial("  @rizal"))
        assertEquals("digits", "7", TemuNames.initial("7even"))
        assertEquals("nothing", "?", TemuNames.initial("!!!"))
        assertEquals("Hangul", "지", TemuNames.initial("지민"))
    }
}
