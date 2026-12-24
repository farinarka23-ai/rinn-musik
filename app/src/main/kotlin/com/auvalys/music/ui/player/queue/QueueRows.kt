package com.auvalys.music.ui.player.queue

/** Small facts about the queue list, worked out once for the whole list instead of in every row; free of Compose. */
internal object QueueRows {
    /**
     * The queue index that comes right after [playing] in [order] (the play order, each index once), or null when
     * [playing] is not in it or is the last one: the row whose swipe says "already next".
     */
    fun nextAfter(order: List<Int>, playing: Int): Int? {
        val at = order.indexOf(playing)
        return if (at < 0) null else order.getOrNull(at + 1)
    }
}
