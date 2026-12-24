package com.auvalys.music.ui.player.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The row after the playing song, found once for the whole list (it used to be a search of the order in every row). */
class QueueRowsTest {
    /** The old per-row rule: the row's place in the order, and the playing song right before it. */
    private fun oldRule(order: List<Int>, playing: Int, row: Int): Boolean {
        val pos = order.indexOf(row)
        return pos > 0 && order.getOrNull(pos - 1) == playing
    }

    @Test
    fun theNextSongInPlainOrder() {
        assertEquals(4, QueueRows.nextAfter(listOf(0, 1, 2, 3, 4, 5), 3))
    }

    @Test
    fun theNextSongInShuffledOrder() {
        assertEquals(0, QueueRows.nextAfter(listOf(5, 2, 0, 4, 1, 3), 2))
    }

    @Test
    fun nothingAfterTheLastSongOrForASongNotInTheOrder() {
        assertNull(QueueRows.nextAfter(listOf(0, 1, 2), 2))
        assertNull(QueueRows.nextAfter(listOf(0, 1, 2), 7))
        assertNull(QueueRows.nextAfter(emptyList(), 0))
    }

    @Test
    fun agreesWithTheOldPerRowRuleForEveryRowAndPlayingSong() {
        val orders = listOf(listOf(0), listOf(0, 1), listOf(3, 1, 0, 2), (0 until 50).toList(), (0 until 50).shuffled(java.util.Random(7)))
        for (order in orders) {
            for (playing in -1..order.size) {
                val next = QueueRows.nextAfter(order, playing)
                for (row in order) {
                    assertEquals("order $order, playing $playing, row $row", oldRule(order, playing, row), row == next)
                }
            }
        }
    }
}
