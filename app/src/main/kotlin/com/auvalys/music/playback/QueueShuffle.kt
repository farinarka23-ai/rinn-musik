package com.auvalys.music.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.ShuffleOrder
import kotlin.random.Random

/** Where newly added songs go in the shuffled play order (set right before adding, used once). */
internal sealed interface InsertHint {
    /** At the end of the play order (default: "Add to queue", radio pages). */
    data object End : InsertHint

    /** Right after the playing song (Play next, a player-started radio). [current] = its index before the insert. */
    data class AfterCurrent(val current: Int) : InsertHint

    /** Mixed randomly into the waiting songs; the next song stays next (new pages of a shuffled playlist). */
    data class AmongWaiting(val current: Int) : InsertHint

    /** At a play-order position (undo of a removal). */
    data class AtPosition(val position: Int) : InsertHint

    companion object {
        @Volatile private var pending: InsertHint? = null

        fun <T> with(hint: InsertHint, block: () -> T): T {
            pending = hint
            try {
                return block()
            } finally {
                pending = null
            }
        }

        fun take(): InsertHint = pending ?: End
    }
}

/**
 * The play order when shuffle is on (FEATURES 14.10): a pass starts with the current song, then every other song once
 * in a uniform random order; added songs go to the end of the play order unless an [InsertHint] says otherwise; moved
 * songs keep their place in the play order.
 */
@OptIn(UnstableApi::class)
internal class QueueShuffle private constructor(private val order: IntArray, private val random: Random) : ShuffleOrder {
    private val position = IntArray(order.size).also { p -> for (i in order.indices) p[order[i]] = i }

    constructor(length: Int, random: Random = Random.Default) : this(IntArray(length) { it }, random)

    /** The play order as indices, first to last. */
    fun indices(): IntArray = order.copyOf()

    fun playPosition(index: Int): Int = if (index in position.indices) position[index] else -1

    override fun getLength(): Int = order.size

    override fun getNextIndex(index: Int): Int {
        val p = position.getOrNull(index) ?: return C.INDEX_UNSET
        return if (p + 1 < order.size) order[p + 1] else C.INDEX_UNSET
    }

    override fun getPreviousIndex(index: Int): Int {
        val p = position.getOrNull(index) ?: return C.INDEX_UNSET
        return if (p - 1 >= 0) order[p - 1] else C.INDEX_UNSET
    }

    override fun getLastIndex(): Int = if (order.isEmpty()) C.INDEX_UNSET else order[order.size - 1]

    override fun getFirstIndex(): Int = if (order.isEmpty()) C.INDEX_UNSET else order[0]

    override fun cloneAndInsert(insertionIndex: Int, insertionCount: Int): ShuffleOrder {
        if (insertionCount == 0) return this
        val hint = InsertHint.take()
        val shifted = ArrayList<Int>(order.size + insertionCount)
        for (i in order) shifted += if (i >= insertionIndex) i + insertionCount else i
        val added = (insertionIndex until insertionIndex + insertionCount).toList()
        fun shiftedIndexOf(old: Int): Int = shifted.indexOf(if (old >= insertionIndex) old + insertionCount else old)
        when (hint) {
            is InsertHint.AfterCurrent -> {
                val p = shiftedIndexOf(hint.current)
                if (p < 0) shifted.addAll(added) else shifted.addAll(p + 1, added)
            }
            is InsertHint.AmongWaiting -> {
                val p = shiftedIndexOf(hint.current)
                // keep the next song next: new songs go somewhere after it
                val from = if (p < 0) 0 else minOf(shifted.size, p + 2)
                for (a in added) shifted.add(from + random.nextInt(shifted.size - from + 1), a)
            }
            is InsertHint.AtPosition -> shifted.addAll(hint.position.coerceIn(0, shifted.size), added)
            InsertHint.End -> shifted.addAll(added)
        }
        return QueueShuffle(shifted.toIntArray(), random)
    }

    override fun cloneAndRemove(indexFrom: Int, indexToExclusive: Int): ShuffleOrder {
        val n = indexToExclusive - indexFrom
        if (n <= 0) return this
        val out = IntArray(order.size - n)
        var k = 0
        for (i in order) {
            if (i in indexFrom until indexToExclusive) continue
            out[k++] = if (i >= indexToExclusive) i - n else i
        }
        return QueueShuffle(out, random)
    }

    /** Moved songs keep their play-order places; only their indices change. */
    override fun cloneAndMove(indexFrom: Int, indexToExclusive: Int, newIndexFrom: Int): ShuffleOrder {
        val count = indexToExclusive - indexFrom
        if (count <= 0 || indexFrom == newIndexFrom) return this
        val list = MutableList(order.size) { it }
        val moved = ArrayList(list.subList(indexFrom, indexToExclusive))
        repeat(count) { list.removeAt(indexFrom) }
        list.addAll(newIndexFrom, moved)
        val newIndexOf = IntArray(order.size)
        for (newPos in list.indices) newIndexOf[list[newPos]] = newPos
        return QueueShuffle(IntArray(order.size) { newIndexOf[order[it]] }, random)
    }

    /** A new list: [startIndex] first, then the rest in a uniform random order. */
    override fun cloneAndSet(insertionCount: Int, startIndex: Int): ShuffleOrder = firstAt(insertionCount, startIndex, random)

    override fun cloneAndClear(): ShuffleOrder = QueueShuffle(IntArray(0), random)

    companion object {
        /** [first] first, every other index once in a uniform random order. */
        fun firstAt(length: Int, first: Int, random: Random = Random.Default): QueueShuffle {
            if (length <= 0) return QueueShuffle(IntArray(0), random)
            val start = first.coerceIn(0, length - 1)
            val rest = (0 until length).filter { it != start }.toMutableList()
            rest.shuffle(random)
            return QueueShuffle((listOf(start) + rest).toIntArray(), random)
        }

        /** A given play order (restored from the saved queue); falls back to identity when it does not fit. */
        fun of(order: IntArray, length: Int): QueueShuffle {
            val valid = order.size == length && order.sorted() == (0 until length).toList()
            return QueueShuffle(if (valid) order else IntArray(length) { it }, Random.Default)
        }

        /**
         * The list's own songs first (shuffled, [first] leading), then the songs added later (shuffled):
         * "Finish the playlist or album first when shuffling".
         */
        fun listFirst(length: Int, first: Int, isListSong: (Int) -> Boolean, random: Random = Random.Default): QueueShuffle {
            val own = (0 until length).filter { it != first && isListSong(it) }.shuffled(random)
            val later = (0 until length).filter { it != first && !isListSong(it) }.shuffled(random)
            return QueueShuffle((listOf(first) + own + later).toIntArray(), random)
        }

        /** A new pass for repeat-all: [current] stays last (it is playing), the next opener differs from [previousFirst]. */
        fun newPass(length: Int, current: Int, previousFirst: Int, random: Random = Random.Default): QueueShuffle {
            val rest = (0 until length).filter { it != current }.toMutableList()
            rest.shuffle(random)
            if (rest.size >= 2 && rest[0] == previousFirst) {
                val j = 1 + random.nextInt(rest.size - 1)
                rest[0] = rest[j].also { rest[j] = rest[0] }
            }
            return QueueShuffle((rest + current).toIntArray(), random)
        }

        /** An order whose play order is [playOrder] (indices). */
        fun fromPlayOrder(playOrder: List<Int>): QueueShuffle = QueueShuffle(playOrder.toIntArray(), Random.Default)
    }
}
