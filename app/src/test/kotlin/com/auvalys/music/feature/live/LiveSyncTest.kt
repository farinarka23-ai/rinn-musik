package com.auvalys.music.feature.live

import com.auvalys.music.core.seal.SealTestVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Following the host (DENGAR-BERSAMA.md section 4): the clock, the expected position and what the player does. */
class LiveSyncTest {
    @get:Rule val vault = SealTestVault.rule()

    private val song = LiveSong("v1", "Lagu", listOf("A"), null, 200)
    private val next = LiveSong("v2", "Berikutnya", listOf("B"), null, 180)

    private fun play(pos: Long, at: Long, playing: Boolean = true, s: LiveSong = song, queue: List<LiveSong> = listOf(next)) = LivePlay(s, pos, playing, queue, at, "u_host")

    private fun local(id: String?, pos: Long, playing: Boolean = true, buffering: Boolean = false) = LiveFollow.Local(id, pos, playing, buffering)

    @Test
    fun theOffsetComesFromTheFastestPing() {
        val slow = LiveClock.sample(clientSent = 1_000, server = 10_600, clientRecv = 1_800)!!
        val fast = LiveClock.sample(clientSent = 2_000, server = 11_050, clientRecv = 2_100)!!
        assertEquals("round trip", 100L, fast.rtt)
        assertEquals("offset at the middle", 9_000L, fast.offset)
        assertEquals("best of the samples", 9_000L, LiveClock.best(listOf(slow, fast))!!.offset)
        assertNull("time went backwards", LiveClock.sample(5_000, 1, 4_000))
        assertNull("no samples", LiveClock.best(emptyList()))
    }

    @Test
    fun theExpectedPositionMovesOnlyWhilePlaying() {
        assertEquals("playing: pos plus the time since at", 15_000L, LiveFollow.expected(play(10_000, at = 100_000), serverNow = 105_000))
        assertEquals("paused: the position as it is", 10_000L, LiveFollow.expected(play(10_000, at = 100_000, playing = false), serverNow = 190_000))
        assertEquals("never past the song's end", 200_000L, LiveFollow.expected(play(199_000, at = 0), serverNow = 50_000))
        assertEquals("a clock a little behind does not go back", 10_000L, LiveFollow.expected(play(10_000, at = 100_000), serverNow = 99_000))
    }

    @Test
    fun anotherSongIsLoadedAtTheRoomsPosition() {
        val a = LiveFollow.decide(local("old", 5_000), play(30_000, at = 1_000), serverNow = 3_000, sinceSeekMs = 99_999, unplayable = emptySet())
        assertEquals("load", LiveFollow.Action.Load(song, 32_000, true), a)
        val paused = LiveFollow.decide(local(null, 0, playing = false), play(30_000, at = 1_000, playing = false), 9_000, 99_999, emptySet())
        assertEquals("load paused", LiveFollow.Action.Load(song, 30_000, false), paused)
    }

    @Test
    fun theSameSongIsSeekedOnlyAboveTheDrift() {
        val small = LiveFollow.decide(local("v1", 30_650), play(30_000, at = 1_000), serverNow = 1_000, sinceSeekMs = 99_999, unplayable = emptySet())
        assertEquals("650 ms off: no seek (the speed nudge takes it)", LiveFollow.Action.None, small)
        val edge = LiveFollow.decide(local("v1", 30_750), play(30_000, at = 1_000), serverNow = 1_000, sinceSeekMs = 99_999, unplayable = emptySet())
        assertEquals("750 ms off: seek", LiveFollow.Action.Adjust(30_000, null), edge)
        val big = LiveFollow.decide(local("v1", 27_000), play(30_000, at = 1_000), serverNow = 1_000, sinceSeekMs = 99_999, unplayable = emptySet())
        assertEquals("3 s behind: seek", LiveFollow.Action.Adjust(30_000, null), big)
        val ahead = LiveFollow.decide(local("v1", 33_000), play(30_000, at = 1_000), serverNow = 1_000, sinceSeekMs = 99_999, unplayable = emptySet())
        assertEquals("3 s ahead: seek too", LiveFollow.Action.Adjust(30_000, null), ahead)
    }

    @Test
    fun noSecondSeekRightAfterOne() {
        val a = LiveFollow.decide(local("v1", 20_000, buffering = true), play(30_000, at = 1_000), 1_000, sinceSeekMs = 1_000, unplayable = emptySet())
        assertEquals("waits for the buffering", LiveFollow.Action.None, a)
        val later = LiveFollow.decide(local("v1", 20_000), play(30_000, at = 1_000), 1_000, sinceSeekMs = LiveFollow.SEEK_COOLDOWN_MS, unplayable = emptySet())
        assertEquals("seeks again after the cooldown", LiveFollow.Action.Adjust(30_000, null), later)
    }

    @Test
    fun playAndPauseFollow() {
        assertEquals("host paused", LiveFollow.Action.Adjust(null, false), LiveFollow.decide(local("v1", 30_000), play(30_000, at = 1_000, playing = false), 1_000, 99_999, emptySet()))
        assertEquals("host plays", LiveFollow.Action.Adjust(null, true), LiveFollow.decide(local("v1", 30_000, playing = false), play(30_000, at = 1_000), 1_000, 99_999, emptySet()))
        assertEquals("paused, far off: seek and pause", LiveFollow.Action.Adjust(60_000, false), LiveFollow.decide(local("v1", 30_000), play(60_000, at = 1_000, playing = false), 1_000, 99_999, emptySet()))
        // a paused room: a seek cannot be heard, so it lines up from 40 ms
        assertEquals("paused, 100 ms off: lined up", LiveFollow.Action.Adjust(30_000, null), LiveFollow.decide(local("v1", 30_100, playing = false), play(30_000, at = 1_000, playing = false), 1_000, 99_999, emptySet()))
        assertEquals("paused, 30 ms off: nothing", LiveFollow.Action.None, LiveFollow.decide(local("v1", 30_030, playing = false), play(30_000, at = 1_000, playing = false), 1_000, 99_999, emptySet()))
    }

    @Test
    fun aSongThatFailsHereIsNotForced() {
        val set = setOf("v1")
        assertEquals("pauses instead", LiveFollow.Action.Adjust(null, false), LiveFollow.decide(local("v2", 1_000), play(30_000, at = 1_000), 1_000, 99_999, set))
        assertEquals("already paused: nothing", LiveFollow.Action.None, LiveFollow.decide(local("v2", 1_000, playing = false), play(30_000, at = 1_000), 1_000, 99_999, set))
    }

    @Test
    fun aListenerAlreadyOnTheNextSongIsLeftAloneAtTheEnd() {
        val ending = LiveFollow.decide(local("v2", 500), play(198_500, at = 1_000), serverNow = 1_000, sinceSeekMs = 99_999, unplayable = emptySet())
        assertEquals("the host is about to move on too", LiveFollow.Action.None, ending)
        val notNext = LiveFollow.decide(local("v9", 500), play(198_500, at = 1_000), 1_000, 99_999, emptySet())
        assertTrue("another song: loads", notNext is LiveFollow.Action.Load)
        val noSong = LiveFollow.decide(local("v1", 0), LivePlay(null), 0, 0, emptySet())
        assertEquals("no song in the room: the listener waits paused", LiveFollow.Action.Adjust(null, false), noSong)
        assertEquals("already paused", LiveFollow.Action.None, LiveFollow.decide(local("v1", 0, playing = false), LivePlay(null), 0, 0, emptySet()))
    }

    @Test
    fun theQueueChangesOnlyWhenItDiffers() {
        val p = play(0, 0, queue = listOf(next, song.copy(id = "v3")))
        assertNull("same", LiveFollow.queueChange(listOf("v2", "v3"), p))
        assertEquals("different", listOf("v2", "v3"), LiveFollow.queueChange(listOf("v2"), p)?.map { it.id })
    }

    @Test
    fun reconnectingWaitsLongerEachTime() {
        assertEquals("steps", listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 30_000L, 30_000L, 30_000L), (0..7).map { LiveBackoff.delayMs(it) })
        assertEquals("negative attempt", 1_000L, LiveBackoff.delayMs(-3))
        assertEquals("a full server waits longer", 15_000L, LiveBackoff.delayMs(LiveBackoff.BUSY_ATTEMPT))
    }

    @Test
    fun theControllerSendsEvery10SecondsWhilePlaying() {
        assertTrue("10 s", LiveHostRules.periodicDue(playing = true, lastSentAt = 0, now = 10_000))
        assertFalse("9.9 s", LiveHostRules.periodicDue(true, 0, 9_999))
        assertFalse("paused", LiveHostRules.periodicDue(false, 0, 60_000))
    }

    @Test
    fun roomCodesAndLinksAreRead() {
        assertEquals("https", "K7P2QX9M", RoomCodes.fromLink("https://srv.auvalys.id/r/k7p2qx9m"))
        assertEquals("app link", "K7P2QX9M", RoomCodes.fromLink("auvalys://room/K7P2QX9M?x=1"))
        assertNull("a Titik Temu link is not a room", RoomCodes.fromLink("https://srv.auvalys.id/t/K7P2QX9M"))
        assertNull("other host", RoomCodes.fromLink("https://srv.auvalys.id.evil/r/K7P2QX9M"))
        assertEquals("bare code", "K7P2QX9M", RoomCodes.parse("k7p2 qx9m"))
        assertEquals("in shared text", "K7P2QX9M", RoomCodes.findIn("Dengar bersama aku di Auvalys: https://srv.auvalys.id/r/K7P2QX9M"))
        assertEquals("link", "https://srv.auvalys.id/r/K7P2QX9M", RoomCodes.link("K7P2QX9M"))
    }
}
