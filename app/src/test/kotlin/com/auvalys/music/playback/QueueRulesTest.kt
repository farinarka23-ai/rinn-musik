package com.auvalys.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class QueueRulesTest {
    private fun QueueShuffle.order(): List<Int> = indices().toList()

    private fun isPermutation(o: List<Int>, n: Int) = o.sorted() == (0 until n).toList()

    @Test
    fun aPassStartsWithTheCurrentSongAndPlaysEveryOtherOnce() {
        repeat(50) { seed ->
            val s = QueueShuffle.firstAt(20, 7, Random(seed))
            val o = s.order()
            assertEquals(7, o.first())
            assertTrue(isPermutation(o, 20))
        }
    }

    @Test
    fun insertHintsPlaceSongsAsAsked() {
        val base = QueueShuffle.fromPlayOrder(listOf(3, 0, 4, 1, 2))
        // add to queue: end of the play order
        val end = InsertHint.with(InsertHint.End) { base.cloneAndInsert(5, 2) } as QueueShuffle
        assertEquals(listOf(3, 0, 4, 1, 2, 5, 6), end.order())
        // play next after the playing index 0 (play position 1): inserted at index 1, old 1.. shift by one
        val next = InsertHint.with(InsertHint.AfterCurrent(0)) { base.cloneAndInsert(1, 1) } as QueueShuffle
        assertEquals(listOf(4, 0, 1, 5, 2, 3), next.order())
        // mixed into the waiting songs: the next song (index 4) stays next
        val mixed = InsertHint.with(InsertHint.AmongWaiting(0)) { base.cloneAndInsert(5, 3) } as QueueShuffle
        val m = mixed.order()
        assertEquals(listOf(3, 0, 4), m.take(3))
        assertTrue(isPermutation(m, 8))
    }

    @Test
    fun removeAndMoveKeepThePlayOrder() {
        val base = QueueShuffle.fromPlayOrder(listOf(3, 0, 4, 1, 2))
        val removed = base.cloneAndRemove(1, 2) as QueueShuffle
        assertEquals(listOf(2, 0, 3, 1), removed.order())
        // move index 0 to index 4: the same songs keep their places in the play order
        val moved = base.cloneAndMove(0, 1, 4) as QueueShuffle
        // old indices 1,2,3,4 become 0,1,2,3 and old 0 becomes 4
        assertEquals(listOf(2, 4, 3, 0, 1), moved.order())
    }

    @Test
    fun aNewPassAvoidsThePreviousOpener() {
        repeat(100) { seed ->
            val p = QueueShuffle.newPass(6, current = 2, previousFirst = 4, random = Random(seed))
            val o = p.order()
            assertEquals(2, o.last())
            assertNotEquals(4, o.first())
            assertTrue(isPermutation(o, 6))
        }
    }

    @Test
    fun listSongsComeFirst() {
        val s = QueueShuffle.listFirst(8, 0, { it < 5 }, Random(1))
        val o = s.order()
        assertEquals(0, o.first())
        assertTrue(o.subList(1, 5).all { it < 5 })
        assertTrue(o.subList(5, 8).all { it >= 5 })
    }

    @Test
    fun retrySchedulesFollowTheSpec() {
        fun delays(kind: ErrorKind) = generateSequence(0) { it + 1 }.map { RecoveryRules.step(kind, it) }.takeWhile { it != null }.take(20).map { it!!.delayMs }.toList()
        assertEquals(listOf(1_500L, 4_000L, 8_000L, 15_000L), delays(ErrorKind.SLOW_NETWORK))
        assertEquals(listOf(800L, 2_000L, 4_000L), delays(ErrorKind.STREAM_REFUSED))
        assertEquals(listOf(600L, 2_000L), delays(ErrorKind.CACHE_MISMATCH))
        assertEquals(listOf(500L), delays(ErrorKind.DECODER))
        assertEquals(listOf(1_500L, 3_000L), delays(ErrorKind.AUDIO_OUTPUT))
        assertEquals(10, delays(ErrorKind.NO_NETWORK).size)
        assertNull(RecoveryRules.step(ErrorKind.UNAVAILABLE, 0))
        // connection errors keep trying (the 5-minute limit is a clock, not a count)
        assertEquals(90_000L, RecoveryRules.step(ErrorKind.CONNECTION, 8)!!.delayMs)
        assertTrue(RecoveryRules.step(ErrorKind.STREAM_REFUSED, 1)!!.clearCache)
        assertTrue(RecoveryRules.step(ErrorKind.SLOW_NETWORK, 2)!!.freshStream)
    }

    @Test
    fun recordingKeysIgnoreVideoWordsButKeepVersions() {
        val a = SessionMemory.recordingKey("Hati-Hati di Jalan (Official Music Video)", "Tulus")
        val b = SessionMemory.recordingKey("Hati-Hati di Jalan", "Tulus - Topic")
        val c = SessionMemory.recordingKey("Hati-Hati di Jalan [4K]", "Tulus")
        val remix = SessionMemory.recordingKey("Hati-Hati di Jalan (Remix)", "Tulus")
        val live = SessionMemory.recordingKey("Hati-Hati di Jalan (Live)", "Tulus")
        assertEquals(b, a)
        assertEquals(b, c)
        assertNotEquals(b, remix)
        assertNotEquals(b, live)
    }

    @Test
    fun longQueuesKeepAWindowAroundTheCurrentSong() {
        val order = IntArray(8000) { it }
        val kept = QueueStore.window(order, 3000)
        assertEquals(5000, kept.size)
        assertEquals(2500, kept.first())
        assertTrue(3000 in kept)
        assertEquals(4000, QueueStore.window(IntArray(4000) { it }, 10).size)
    }
}
