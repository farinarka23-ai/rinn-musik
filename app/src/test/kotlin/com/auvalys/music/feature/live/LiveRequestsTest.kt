package com.auvalys.music.feature.live

import com.auvalys.music.playback.QueueShuffle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round b57 (the owner's feedback on beta 56): at most 5 waiting requests per member and no song after song
 * ([RequestGate]), the welcome's limits with server 0.7.0's values as defaults ([LiveLimits]), a room queue of 50 that
 * still fits in one frame ([LiveOut.play]), the room's block cap ([LiveRoomQueue.freeSlots]), "Putar playlist ini"
 * ([LiveRoomQueue.playlistStart]) and the queue jump that lost the songs before the tapped one ([LiveRoomQueue.playNowOrder]).
 */
class LiveRequestsTest {
    // ---------------------------------------------------------------- the welcome's limits

    private fun welcome(limits: String): LiveFrame.Welcome =
        LiveFrames.parse("""{"t":"welcome","v":1,"time":5,"me":{"id":"u_1","name":"A","username":"a","role":"user"},"limits":$limits}""") as LiveFrame.Welcome

    @Test
    fun server070KeepsItsLimitsAndTheAppCapsRequestsItself() {
        // what server 0.7.0 sends today (no suggestPerUser)
        val l = welcome("""{"frameBytes":8192,"queueMax":20,"suggestEveryMs":5000,"suggestionsMax":30,"chat_edit_min":60}""").limits
        assertEquals(20, l.queueMax)
        assertEquals(8192, l.frameBytes)
        assertEquals(5000L, l.suggestEveryMs)
        assertNull("the server does not count a member's requests", l.suggestPerUser)
        assertEquals("the app keeps each member to 5 by itself", 5, l.perUser)
        assertEquals("the old frame margin", LiveOut.MAX_BYTES, l.sendBytes)
        assertEquals("the old send guard", 8_000, l.refuseBytes)
        assertEquals("the chat part stays", 60, welcome("""{"chat_edit_min":60}""").chatEditMin)
    }

    @Test
    fun server071AnnouncesFiftySongsBiggerFramesAndFiveRequests() {
        val l = welcome("""{"frameBytes":32768,"queueMax":50,"suggestEveryMs":5000,"suggestionsMax":30,"suggestPerUser":5}""").limits
        assertEquals(50, l.queueMax)
        assertEquals(32_768, l.frameBytes)
        assertEquals(5, l.suggestPerUser)
        assertEquals(5, l.perUser)
        assertTrue(l.sendBytes in 30_000..32_768)
    }

    @Test
    fun missingOrBrokenLimitsAreTheDefaults() {
        assertEquals(LiveLimits.DEFAULT, welcome("""{"x":1}""").limits)
        assertEquals(LiveLimits.DEFAULT, (LiveFrames.parse("""{"t":"welcome","time":1}""") as LiveFrame.Welcome).limits)
        val junk = welcome("""{"queueMax":"50","frameBytes":-1,"suggestEveryMs":99999999,"suggestPerUser":0,"suggestionsMax":null}""").limits
        assertEquals("a string is not a number", 20, junk.queueMax)
        assertEquals(8192, junk.frameBytes)
        assertEquals(5000L, junk.suggestEveryMs)
        assertNull("0 per member counts as absent", junk.suggestPerUser)
        assertEquals(30, junk.suggestionsMax)
        assertEquals("a cap above 100 songs is not taken", 20, welcome("""{"queueMax":500}""").limits.queueMax)
    }

    // ---------------------------------------------------------------- the room's queue in one frame

    private val big = LiveOut.song("vid", "Judul lagu yang cukup panjang", listOf("Penyanyi satu", "Penyanyi dua"), "https://lh3.googleusercontent.com/" + "a".repeat(150) + "=w544-h544", 240)!!

    private fun queue(n: Int) = List(n) { big.copy(id = "v%010d".format(it)) }

    @Test
    fun fiftySongsFitInOneFrameOfServer071() {
        val l = welcome("""{"frameBytes":32768,"queueMax":50}""").limits
        val frame = LiveOut.play(big, 1_000, true, queue(80), l.queueMax, l.sendBytes)
        assertTrue("under the server's read limit: ${frame.length}", frame.toByteArray().size <= l.sendBytes)
        val play = (LiveFrames.parse(frame) as LiveFrame.Play).play
        assertEquals("all 50 with their covers", 50, play.queue.size)
        assertEquals("in order", "v0000000049", play.queue.last().id)
        assertTrue("covers kept", play.queue.all { it.thumb != null })
    }

    @Test
    fun server070StillGetsAtMostTwentySongsInEightKilobytes() {
        val frame = LiveOut.play(big, 1_000, true, queue(80), LiveLimits.DEFAULT.queueMax, LiveLimits.DEFAULT.sendBytes)
        assertTrue(frame.toByteArray().size <= LiveOut.MAX_BYTES)
        val play = (LiveFrames.parse(frame) as LiveFrame.Play).play
        assertTrue("never more than 20 (0.7.0 refuses more)", play.queue.size in 1..20)
    }

    @Test
    fun aFrameIsFilledToTheLastSongThatFits() {
        // long titles and artists: fewer than 50 fit; the frame takes as many as fit, never one too many
        val long = LiveOut.song("vid", "x".repeat(200), List(3) { "y".repeat(100) }, "https://lh3.googleusercontent.com/" + "z".repeat(400), 240)!!
        val songs = List(50) { long.copy(id = "w%010d".format(it)) }
        val max = 32_768 - 392
        val frame = LiveOut.play(long, 0, false, songs, 50, max)
        val size = frame.toByteArray().size
        assertTrue("fits: $size", size <= max)
        val n = (LiveFrames.parse(frame) as LiveFrame.Play).play.queue.size
        assertTrue("cut: $n", n in 1 until 50)
        val oneMore = LiveOut.play(long, 0, false, songs.take(n + 1), 50, Int.MAX_VALUE).toByteArray().size
        assertTrue("one more would not fit", oneMore > max)
    }

    // ---------------------------------------------------------------- a member's requests: 5 at most, one per 5 s

    private fun req(id: String, by: String) = LiveSuggestion(id, LiveSong("vid$id", "Lagu $id"), LiveSuggestionBy(by, by.removePrefix("u_"), by))

    @Test
    fun aMemberCountsOnlyTheirOwnWaitingRequests() {
        val list = listOf(req("1", "u_me"), req("2", "u_rizal"), req("3", "u_me"))
        assertEquals(2, RequestGate.mine(list, "u_me"))
        assertEquals(0, RequestGate.mine(list, null))
        assertEquals(0, RequestGate.mine(emptyList(), "u_me"))
    }

    @Test
    fun atFiveTheMemberWaitsForTheHost() {
        assertEquals(RequestGate.State.Open(5), RequestGate.state(pending = 0, perUser = 5, now = 1_000, until = 0))
        assertEquals(RequestGate.State.Open(1), RequestGate.state(4, 5, 1_000, 0))
        assertEquals("the cap comes before the pace", RequestGate.State.Full(5), RequestGate.state(5, 5, 1_000, 9_000))
        assertEquals(RequestGate.State.Full(5), RequestGate.state(7, 5, 1_000, 0))
        // the host took one: a place is free again
        assertEquals(RequestGate.State.Open(1), RequestGate.state(4, 5, 20_000, 0))
    }

    @Test
    fun tapTapTapWaitsFiveSeconds() {
        // one request answered at t = 10 s: the next waits until 15 s, with a countdown 5, 4, ... 1
        val until = RequestGate.nextAt(10_000, LiveResult.Done, 5_000)
        assertEquals(15_000L, until)
        assertEquals(RequestGate.State.Wait(left = 3, ms = 5_000), RequestGate.state(2, 5, 10_000, until))
        assertEquals(5, RequestGate.seconds(5_000))
        assertEquals("4.2 s shows 5", 5, RequestGate.seconds(4_200))
        assertEquals(1, RequestGate.seconds(1))
        assertEquals(0, RequestGate.seconds(0))
        assertEquals(RequestGate.State.Open(3), RequestGate.state(2, 5, 15_000, until))
    }

    @Test
    fun theWaitFollowsTheServersAnswer() {
        assertEquals("no answer: it may have arrived", 13_000L, RequestGate.nextAt(8_000, LiveResult.Failed(LiveRequests.NO_ANSWER), 5_000))
        assertEquals("the server's own wait", 10_500L, RequestGate.nextAt(8_000, LiveResult.Failed("rate_limited", 2_500), 5_000))
        assertEquals("rate_limited without a wait: the pace", 13_000L, RequestGate.nextAt(8_000, LiveResult.Failed("rate_limited"), 5_000))
        assertEquals("the cap: no wait (the cap shows)", 0L, RequestGate.nextAt(8_000, LiveResult.Failed(LiveRequests.USER_FULL), 5_000))
        assertEquals("requests off", 0L, RequestGate.nextAt(8_000, LiveResult.Failed("forbidden"), 5_000))
        assertEquals("offline", 0L, RequestGate.nextAt(8_000, LiveResult.Failed(LiveConnection.OFFLINE), 5_000))
    }

    // ---------------------------------------------------------------- the room's block holds what the room sees

    @Test
    fun theBlockIsFullAtTheRoomsQueueSize() {
        val order = (0 until 60).toList()
        val added = (1..50).toSet()
        assertEquals(50, LiveRoomQueue.blockSize(order, 0, { it in added }))
        assertEquals(0, LiveRoomQueue.freeSlots(50, 50))
        assertEquals("0.7.0 sees 20", 0, LiveRoomQueue.freeSlots(LiveRoomQueue.blockSize(order, 0, { it in added }), 20))
        assertEquals(46, LiveRoomQueue.freeSlots(LiveRoomQueue.blockSize(order, 0, { it in setOf(1, 2, 3, 4, 9) }), 50))
        assertEquals("nothing playing", 0, LiveRoomQueue.blockSize(order, 99, { true }))
    }

    @Test
    fun aPlaylistPlaysNowAndTheRequestsStayNext() {
        assertEquals(listOf("p1", "r1", "r2", "p2", "p3"), LiveRoomQueue.playlistStart(listOf("p1", "p2", "p3"), listOf("r1", "r2")))
        assertEquals(listOf("p1", "p2"), LiveRoomQueue.playlistStart(listOf("p1", "p2"), emptyList<String>()))
        assertEquals(listOf("r1"), LiveRoomQueue.playlistStart(emptyList(), listOf("r1")))
    }

    // ---------------------------------------------------------------- the queue jump (the owner's bug)

    /** The player's queue after moveMediaItem(from, to). */
    private fun <T> moved(list: List<T>, from: Int, to: Int): List<T> = list.toMutableList().apply { add(to, removeAt(from)) }

    /**
     * The owner's case: someone requested 4 songs, the host took all of them (they are the room's block right after the
     * playing song), then tapped the LAST of them in "Berikutnya". Before the fix the 3 songs above it vanished.
     */
    @Test
    fun tappingTheLastRequestedSongKeepsTheOnesAboveIt() {
        // the playing song, the 4 requests taken in order, then the host's own songs
        val queue = listOf("now0000000a", "req0000001", "req0000002", "req0000003", "req0000004", "own0000001", "own0000002")
        val requester = mapOf("req0000001" to "Rizal", "req0000002" to "Rizal", "req0000003" to "Nadia", "req0000004" to "Rizal")
        val order = queue.indices.toList()
        val tapped = 4

        // the bug: a plain jump leaves req1..req3 behind the playing song, and the room only sees what comes after it
        val oldRows = LiveQueueRows.of(queue, order, tapped).map { it.id }
        assertEquals(listOf("own0000001", "own0000002"), oldRows)

        // the fix: the tapped song moves to right after the playing one and plays; the others stay after it, in order
        val want = LiveRoomQueue.playNowOrder(order, current = 0, target = tapped)!!
        assertEquals(listOf(0, 4, 1, 2, 3, 5, 6), want)
        val after = moved(queue, from = tapped, to = 1)
        assertEquals("shuffle off: the queue's order is the new play order", want.map { queue[it] }, after)
        val rows = LiveQueueRows.of(after, after.indices.toList(), current = 1)
        assertEquals(listOf("req0000001", "req0000002", "req0000003", "own0000001", "own0000002"), rows.map { it.id })
        // who asked for them goes with the songs (the markers live in each song's queue item)
        assertEquals(listOf("Rizal", "Rizal", "Nadia", null, null), rows.map { requester[it.id] })
        // and they are still the room's block: the next added song goes after them
        val roomSongs = requester.keys
        val spot = LiveRoomQueue.spot(after.indices.toList(), 1, { after[it] in roomSongs }, next = false)!!
        assertEquals("after the three waiting requests", 5, spot.index)
    }

    @Test
    fun tappingASongWithShuffleOnKeepsTheSongsBeforeItToo() {
        // queue indices in play order; 7 plays; the user taps 3, the fourth song after it
        val order = listOf(2, 7, 5, 0, 6, 3, 1, 4)
        val want = LiveRoomQueue.playNowOrder(order, current = 7, target = 3)!!
        assertEquals(listOf(2, 7, 3, 5, 0, 6, 1, 4), want)
        // the shuffle order the app sets keeps exactly this play order
        val shuffle = QueueShuffle.fromPlayOrder(want)
        assertEquals(want, shuffle.indices().toList())
        val ids = List(8) { "song%07d".format(it) }
        val rows = LiveQueueRows.of(ids, want, current = 3).map { it.index }
        assertEquals("the three that were before it come right after it", listOf(5, 0, 6, 1, 4), rows)
    }

    @Test
    fun theNextSongOrOneBeforeNeedsNoMove() {
        val order = (0 until 6).toList()
        assertNull("already next: a plain jump loses nothing", LiveRoomQueue.playNowOrder(order, 2, 3))
        assertNull("the playing one", LiveRoomQueue.playNowOrder(order, 2, 2))
        assertNull("before the playing one", LiveRoomQueue.playNowOrder(order, 2, 0))
        assertNull("unknown", LiveRoomQueue.playNowOrder(order, 2, 9))
        assertNull("nothing playing", LiveRoomQueue.playNowOrder(order, 9, 3))
        assertFalse(LiveRoomQueue.playNowOrder(order, 0, 5).isNullOrEmpty())
    }

    @Test
    fun fiftySongsShowInTheRoomsList() {
        val ids = List(70) { "x%010d".format(it) }
        assertEquals(50, LiveQueueRows.of(ids, ids.indices.toList(), 0, max = 50).size)
        assertEquals("server 0.7.0", 20, LiveQueueRows.of(ids, ids.indices.toList(), 0).size)
    }
}
