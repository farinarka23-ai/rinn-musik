package com.auvalys.music.feature.live

import com.auvalys.music.playback.InsertHint
import com.auvalys.music.playback.QueueShuffle
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tester round b56: songs added in a room go into a block right after the playing song ([LiveRoomQueue.spot]), the room's
 * queue keeps this phone's marks and the host's own songs ([LiveRoomQueue.marks], [LiveRoomQueue.hostNext]), and the
 * host's notice tells each new suggestion once ([UsulanWatch]).
 */
class LiveRoomQueueTest {
    private fun ids(n: Int, prefix: String = "s") = List(n) { "$prefix$it" }

    /** What the queue looks like after adding [new] at [spot] (shuffle off: the play order is the queue's order). */
    private fun insert(queue: List<String>, spot: LiveRoomQueue.Spot, new: String): List<String> = queue.toMutableList().apply { add(spot.index, new) }

    /** The play order after the player added one song at [spot] with the shuffle order the app uses. */
    private fun shuffledInsert(order: List<Int>, spot: LiveRoomQueue.Spot): List<Int> =
        (InsertHint.with(InsertHint.AtPosition(spot.position)) { QueueShuffle.fromPlayOrder(order).cloneAndInsert(spot.index, 1) } as QueueShuffle).indices().toList()

    // ---------------------------------------------------------------- where an added song goes

    @Test
    fun aSongAddedInTheRoomComesRightAfterThePlayingOne() {
        val order = (0 until 10).toList()
        assertEquals("Tambah lagu, nothing added before", LiveRoomQueue.Spot(4, 4), LiveRoomQueue.spot(order, 3, { false }, next = false))
        assertEquals("Putar berikutnya", LiveRoomQueue.Spot(4, 4), LiveRoomQueue.spot(order, 3, { false }, next = true))
    }

    @Test
    fun theRoomsSongsPlayInTheOrderTheyWereAdded() {
        val order = (0 until 10).toList()
        val added = setOf(4, 5)
        assertEquals("after the two added before (first added plays first)", LiveRoomQueue.Spot(6, 6), LiveRoomQueue.spot(order, 3, { it in added }, next = false))
        assertEquals("Putar berikutnya: before them", LiveRoomQueue.Spot(4, 4), LiveRoomQueue.spot(order, 3, { it in added }, next = true))
        // a room song moved further down is no longer part of the block
        val apart = setOf(4, 6)
        assertEquals("only the songs right after the playing one count", LiveRoomQueue.Spot(5, 5), LiveRoomQueue.spot(order, 3, { it in apart }, next = false))
        // three adds one after the other keep their order
        var queue = ids(6)
        val room = HashSet<String>()
        for (song in listOf("a", "b", "c")) {
            val spot = LiveRoomQueue.spot(queue.indices.toList(), 1, { queue[it] in room }, next = false)!!
            queue = insert(queue, spot, song)
            room += song
        }
        assertEquals(listOf("s0", "s1", "a", "b", "c", "s2", "s3", "s4", "s5"), queue)
    }

    @Test
    fun withShuffleOnTheAddedSongStillComesNext() {
        // queue indices in play order; index 8 plays, 0 and 3 were added in the room after it
        val order = listOf(5, 2, 8, 0, 3, 9, 1, 7, 4, 6)
        val added = setOf(0, 3)
        val spot = LiveRoomQueue.spot(order, 8, { it in added }, next = false)!!
        assertEquals("after the block in play order", 5, spot.position)
        assertEquals("in the queue right after the block's last song", 4, spot.index)
        val after = shuffledInsert(order, spot)
        // the new song has index 4; the old 4..9 moved up by one
        assertEquals(listOf(6, 2, 9, 0, 3, 4, 10, 1, 8, 5, 7), after)
        val playing = after.indexOf(9)
        assertEquals("plays third after the playing song (after the two added before)", 4, after[playing + 3])
        val next = LiveRoomQueue.spot(order, 8, { it in added }, next = true)!!
        assertEquals(LiveRoomQueue.Spot(9, 3), next)
        val afterNext = shuffledInsert(order, next)
        assertEquals("Putar berikutnya while shuffled: right after the playing song", 9, afterNext[afterNext.indexOf(8) + 1])
    }

    @Test
    fun anEmptyPlayerStartsWithTheSong() {
        assertNull(LiveRoomQueue.spot(emptyList(), -1, { false }, next = false))
        assertNull(LiveRoomQueue.spot(emptyList(), 0, { false }, next = true))
    }

    @Test
    fun afterTheLastSongItGoesToTheEnd() {
        val order = (0 until 5).toList()
        assertEquals(LiveRoomQueue.Spot(5, 5), LiveRoomQueue.spot(order, 4, { false }, next = false))
        assertEquals(LiveRoomQueue.Spot(5, 5), LiveRoomQueue.spot(order, 4, { false }, next = true))
        // a playing song the order does not know: the end
        assertEquals(LiveRoomQueue.Spot(5, 5), LiveRoomQueue.spot(order, 9, { false }, next = false))
    }

    @Test
    fun inALongQueueTheRoomSeesTheAddedSongAtOnce() {
        // the tester's case: a radio of 50 songs; before, the pick went to place 50 and the room only sees 20
        val queue = ids(50)
        val spot = LiveRoomQueue.spot(queue.indices.toList(), 0, { false }, next = false)!!
        val after = insert(queue, spot, "new")
        val rows = LiveQueueRows.of(after, after.indices.toList(), 0)
        assertEquals("the room's list is 20 songs", LiveLimits.DEFAULT_QUEUE_MAX, rows.size)
        assertEquals("the added song is first in Berikutnya", "new", rows.first().id)
        // with five room songs waiting it is sixth
        val room = setOf(1, 2, 3, 4, 5)
        val later = LiveRoomQueue.spot(queue.indices.toList(), 0, { it in room }, next = false)!!
        assertEquals(6, later.position)
        assertTrue("within the 20 the room sees", later.position - 1 < LiveLimits.DEFAULT_QUEUE_MAX)
        // shuffled, 50 songs: still within the room's 20
        val shuffled = (0 until 50).shuffled(kotlin.random.Random(7))
        val cur = shuffled[10]
        val s = LiveRoomQueue.spot(shuffled, cur, { false }, next = false)!!
        val order = shuffledInsert(shuffled, s)
        val curAfter = if (cur >= s.index) cur + 1 else cur
        val rowsShuffled = LiveQueueRows.of(List(51) { if (it == s.index) "neww0000000" else "x%010d".format(it) }, order, curAfter)
        assertEquals("shuffled: first in Berikutnya", s.index, rowsShuffled.first().index)
    }

    // ---------------------------------------------------------------- the room's queue on this phone

    @Test
    fun songsSomeonePutInBetweenAreRecognised() {
        val before = listOf("a", "b", "c")
        assertEquals("added in front", setOf(0), LiveRoomQueue.insertedBetween(before, listOf("x", "a", "b", "c")))
        assertEquals("added in the middle", setOf(1), LiveRoomQueue.insertedBetween(before, listOf("a", "x", "b", "c")))
        assertEquals("slid in at the end: not an addition", emptySet<Int>(), LiveRoomQueue.insertedBetween(before, listOf("a", "b", "c", "d")))
        assertEquals("the next song started", emptySet<Int>(), LiveRoomQueue.insertedBetween(before, listOf("b", "c", "d")))
        assertEquals("a new order (shuffle): not an addition", emptySet<Int>(), LiveRoomQueue.insertedBetween(before, listOf("c", "x", "a", "b")))
        assertEquals("a whole new list", emptySet<Int>(), LiveRoomQueue.insertedBetween(before, listOf("x", "y", "z")))
        assertEquals("nothing before", emptySet<Int>(), LiveRoomQueue.insertedBetween(emptyList(), listOf("x", "a")))
    }

    @Test
    fun marksStayWithTheirSongs() {
        val marks = LiveRoomQueue.marks(listOf("a", "b"), setOf("a"), listOf("a", "x", "b", "y"))
        assertArrayEquals(booleanArrayOf(true, true, false, false), marks)
    }

    @Test
    fun theHostKeepsItsSongsAfterTheTwentyTheRoomSees() {
        val local = ids(50)
        val window = local.take(LiveLimits.DEFAULT_QUEUE_MAX)
        // a member who may control added "x" in front: the 20-song list pushed s19 out
        val added = (listOf("x") + window).take(LiveLimits.DEFAULT_QUEUE_MAX)
        val merged = LiveRoomQueue.hostNext(local, added, LiveLimits.DEFAULT_QUEUE_MAX)
        assertEquals(51, merged.size)
        assertEquals(listOf("x") + local, merged)
        // a member removed s5: gone, the rest stays
        val removed = window.filter { it != "s5" }
        assertEquals(local.filter { it != "s5" }, LiveRoomQueue.hostNext(local, removed, LiveLimits.DEFAULT_QUEUE_MAX))
        // a member moved songs: the new order, then the host's own
        val moved = window.reversed()
        assertEquals(moved + local.drop(LiveLimits.DEFAULT_QUEUE_MAX), LiveRoomQueue.hostNext(local, moved, LiveLimits.DEFAULT_QUEUE_MAX))
        // a short queue: the room saw all of it
        val short = ids(5)
        assertEquals(listOf("s0", "x") + short.drop(1), LiveRoomQueue.hostNext(short, listOf("s0", "x") + short.drop(1), LiveLimits.DEFAULT_QUEUE_MAX))
        // exactly 20 and one added: the 20th is not lost
        val twenty = ids(20)
        assertEquals(listOf("x") + twenty, LiveRoomQueue.hostNext(twenty, (listOf("x") + twenty).take(20), LiveLimits.DEFAULT_QUEUE_MAX))
    }

    @Test
    fun turningShuffleOnKeepsTheRoomsSongsNext() {
        // shuffle's new pass scattered the room's songs 1, 2, 3 (added in that order) among the others
        val scattered = listOf(0, 5, 2, 6, 1, 4, 3)
        val room = setOf(1, 2, 3)
        assertEquals(listOf(0, 1, 2, 3, 5, 6, 4), LiveRoomQueue.roomFirst(scattered, 0) { it in room })
        assertNull("already in front", LiveRoomQueue.roomFirst(listOf(0, 1, 2, 3, 5, 6, 4), 0) { it in room })
        assertNull("no room songs", LiveRoomQueue.roomFirst(scattered, 0) { false })
        // songs before the playing one stay where they are
        assertEquals(listOf(5, 0, 1, 6), LiveRoomQueue.roomFirst(listOf(5, 0, 6, 1), 0) { it == 1 })
        assertNull("the playing song is not in the order", LiveRoomQueue.roomFirst(scattered, 9) { it in room })
    }

    @Test
    fun theSharedStartStays() {
        assertEquals(2, LiveRoomQueue.commonPrefix(listOf("a", "b", "c"), listOf("a", "b", "x", "c")))
        assertEquals(0, LiveRoomQueue.commonPrefix(emptyList(), listOf("a")))
        assertEquals(3, LiveRoomQueue.commonPrefix(listOf("a", "b", "c"), listOf("a", "b", "c")))
    }

    // ---------------------------------------------------------------- who requested a song (contract b56 3.5)

    private fun playOf(text: String): LivePlay = (LiveFrames.parse(text) as LiveFrame.Play).play

    @Test
    fun theRequesterComesWithTheRoomsSongs() {
        val by = """{"id":"u_1","username":"rizal","name":"Rizal","avatar":"https://srv.example/a.jpg?v=2"}"""
        val play = playOf("""{"t":"play.state","song":{"id":"aaaaaaaaaaa","title":"A","artists":["X"],"thumb":null,"dur":200,"by":$by},"pos":0,"playing":true,"queue":[{"id":"bbbbbbbbbbb","title":"B","artists":[],"by":{"id":"u_2","username":"nadia","name":"Nadia","avatar":null}},{"id":"ccccccccccc","title":"C"}],"at":1,"by":"u_host"}""")
        assertEquals(LiveSuggestionBy("u_1", "rizal", "Rizal", "https://srv.example/a.jpg?v=2"), play.song?.by)
        assertEquals("null photo", LiveSuggestionBy("u_2", "nadia", "Nadia", null), play.queue[0].by)
        assertNull("no requester (a server before 0.7.0, or the host's own pick)", play.queue[1].by)
        assertEquals("the sender stays the sender", "u_host", play.by)
        // a server before 0.7.0: nothing about requesters, everything else as before
        val old = playOf("""{"t":"play.state","song":{"id":"aaaaaaaaaaa","title":"A","artists":["X"],"thumb":null,"dur":200},"pos":5,"playing":false,"queue":[],"at":1,"by":"u_host"}""")
        assertNull(old.song?.by)
        assertEquals(5L, old.pos)
        // "by": null
        assertNull(playOf("""{"t":"play.state","song":{"id":"aaaaaaaaaaa","by":null},"queue":[],"at":1}""").song?.by)
    }

    @Test
    fun theAppNeverSendsARequester() {
        val text = LiveOut.play(LiveSong("aaaaaaaaaaa", "A", by = LiveSuggestionBy("u_1", "rizal", "Rizal")), 0, true, listOf(LiveSong("bbbbbbbbbbb", "B", by = LiveSuggestionBy("u_2"))))
        assertTrue("no \"by\" inside the songs: $text", !text.contains("u_1") && !text.contains("u_2"))
    }

    @Test
    fun theRequesterSurvivesTheQueueItem() {
        val by = LiveSuggestionBy("u_1", "rizal", "Rizal", "https://srv.example/a.jpg")
        assertEquals(by, LiveRequester.decode(LiveRequester.encode(by)))
        val noPhoto = LiveSuggestionBy("u_2", null, "Nadia", null)
        assertEquals(noPhoto, LiveRequester.decode(LiveRequester.encode(noPhoto)))
        assertNull("nothing", LiveRequester.decode(null))
        assertNull("empty", LiveRequester.decode(""))
        assertNull("broken", LiveRequester.decode("{not json"))
        assertNull("nobody", LiveRequester.decode(LiveRequester.encode(LiveSuggestionBy())))
        // round b57: the name people know, the @username only without a name
        assertEquals("Rizal", LiveRequester.label(by))
        assertEquals("Nadia", LiveRequester.label(noPhoto))
        assertEquals("@dapz", LiveRequester.label(LiveSuggestionBy("u_3", "dapz", " ")))
    }

    // ---------------------------------------------------------------- the host's notice

    private fun s(id: String, by: String = "u_rizal") = LiveSuggestion(id, LiveSong("vid$id", "Song $id"), LiveSuggestionBy(by, "rizal", "Rizal"))

    @Test
    fun theListThatComesWithTheRoomIsNotTold() {
        val w = UsulanWatch()
        assertTrue("join: the waiting list is not new", w.update("r1", listOf(s("a"), s("b")), decide = true, me = "u_me").isEmpty())
        assertEquals("a new one", listOf("c"), w.update("r1", listOf(s("a"), s("b"), s("c")), true, "u_me").map { it.id })
        // a reconnect brings the same room's list again
        assertTrue(w.update("r1", listOf(s("a"), s("b"), s("c")), true, "u_me").isEmpty())
    }

    @Test
    fun oneSuggestionIsToldOnce() {
        val w = UsulanWatch()
        w.update("r1", emptyList(), true, "u_me")
        assertEquals(1, w.update("r1", listOf(s("a")), true, "u_me").size)
        assertTrue("the same list again", w.update("r1", listOf(s("a")), true, "u_me").isEmpty())
        assertTrue("taken, then the list without it", w.update("r1", emptyList(), true, "u_me").isEmpty())
        assertTrue("the same id back (never told twice)", w.update("r1", listOf(s("a")), true, "u_me").isEmpty())
        assertEquals("two at once", listOf("b", "c"), w.update("r1", listOf(s("a"), s("b"), s("c")), true, "u_me").map { it.id })
    }

    @Test
    fun ownSuggestionsAndListenersAreNotTold() {
        val w = UsulanWatch()
        w.update("r1", emptyList(), true, "u_me")
        assertTrue("the user's own", w.update("r1", listOf(s("a", by = "u_me")), true, "u_me").isEmpty())
        assertTrue("a listener cannot decide", w.update("r1", listOf(s("a", by = "u_me"), s("b")), decide = false, me = "u_me").isEmpty())
        // the listener becomes host: what waited before is not told now
        assertTrue(w.update("r1", listOf(s("a", by = "u_me"), s("b")), decide = true, me = "u_me").isEmpty())
        assertEquals(listOf("c"), w.update("r1", listOf(s("b"), s("c")), true, "u_me").map { it.id })
    }

    @Test
    fun anotherRoomStartsFresh() {
        val w = UsulanWatch()
        w.update("r1", listOf(s("a")), true, "u_me")
        assertTrue("another room's list", w.update("r2", listOf(s("x"), s("y")), true, "u_me").isEmpty())
        assertEquals(listOf("z"), w.update("r2", listOf(s("x"), s("y"), s("z")), true, "u_me").map { it.id })
        w.update(null, emptyList(), false, null)
        assertTrue("back in after leaving: the list again is not new", w.update("r2", listOf(s("x"), s("y"), s("z")), true, "u_me").isEmpty())
        // an old server: local ids count up, each is told once
        assertEquals(listOf("local:1"), w.update("r2", listOf(s("x"), s("y"), s("z"), s("local:1")), true, "u_me").map { it.id })
    }
}
