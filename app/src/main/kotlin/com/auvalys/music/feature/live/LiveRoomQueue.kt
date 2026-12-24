package com.auvalys.music.feature.live

/**
 * The queue extra that marks a song added in a Dengar Bersama room ("Tambah lagu", an accepted suggestion, "Putar
 * berikutnya" in the room): its value is the room's id, so songs added in an earlier room do not count. Only this phone
 * knows its own marks (the protocol's songs carry none); [LiveRoomQueue.marks] carries them over when the room's queue
 * comes in and recognises songs others put in between.
 */
internal const val EXTRA_LIVE_ROOM = "live_room"

/** The queue extra with who requested a song (an accepted request), as [LiveRequester.encode] writes it. */
internal const val EXTRA_LIVE_BY = "live_by"

/**
 * Who requested a song (contract b56 3.5: "Diminta @username" on the room's songs). The server 0.7.0 sends it with the
 * room's songs ([LiveSong.by]); the host keeps it in the queue item when it accepts a request, so its own view shows it
 * on an older server too. One JSON string in the item's extras. Pure, tested.
 */
object LiveRequester {
    fun encode(by: LiveSuggestionBy): String = LiveFrames.json.encodeToString(LiveSuggestionBy.serializer(), by)

    /** Null for nothing, a broken text or a person without id, username and name. */
    fun decode(raw: String?): LiveSuggestionBy? {
        val text = raw?.takeIf { it.isNotBlank() && it.length <= 4_000 } ?: return null
        val by = runCatching { LiveFrames.json.decodeFromString(LiveSuggestionBy.serializer(), text) }.getOrNull() ?: return null
        return by.takeIf { it.id.isNotBlank() || !it.username.isNullOrBlank() || it.name.isNotBlank() }
    }

    /** The name people know (round b57: names, not @usernames), else "@username". */
    fun label(by: LiveSuggestionBy): String = by.name.trim().ifBlank { by.username?.takeIf { it.isNotBlank() }?.let { "@$it" }.orEmpty() }
}

/**
 * Where songs added in a room go (tester round b56: a host's pick went to the end of a long queue, past the 20 songs the
 * room sees, so it never showed up in "Berikutnya"). The songs added in the room form a block right after the playing
 * song: "Tambah lagu" / "Tambah ke antrean" go after the songs already in that block (first added plays first) and
 * before the rest of the host's own queue; "Putar berikutnya" goes right after the playing song. Pure, tested.
 */
object LiveRoomQueue {
    /** New songs go to [index] in the player's queue and to [position] in its play order (the shuffle order reads it). */
    data class Spot(val index: Int, val position: Int)

    /**
     * The spot for songs added in the room. [order] = the queue's indices in play order (shuffle respected, as the
     * player's timeline gives them), [current] = the playing index, [added] = whether queue index i is a song added in
     * this room, [next] = "Putar berikutnya". Null when nothing is loaded (the first song starts the queue). With shuffle
     * on the songs still come next in play order: [Spot.position] is a play-order position, and [Spot.index] is right
     * after the block's last song (or the playing one) in the queue, where they belong when shuffle goes off again.
     */
    fun spot(order: List<Int>, current: Int, added: (Int) -> Boolean, next: Boolean): Spot? {
        if (order.isEmpty()) return null
        val cur = order.indexOf(current)
        // the playing song is not in the order (never seen): at the end, like "Tambah ke antrean"
        if (cur < 0) return Spot(order.size, order.size)
        var end = cur + 1
        if (!next) while (end < order.size && added(order[end])) end++
        return Spot(index = order[end - 1] + 1, position = end)
    }

    /**
     * The songs of [after] (a room queue that came in) that someone put in between: not in [before] (what this phone
     * had after the playing song) and placed before a song [before] already had. Songs that only slid in at the end (the
     * next song started, the host's longer queue moved up) do not count, and neither does anything when the songs both
     * lists share changed their order (a new shuffle or a new list: not an addition). Indices into [after].
     */
    fun insertedBetween(before: List<String>, after: List<String>): Set<Int> {
        if (before.isEmpty() || after.isEmpty()) return emptySet()
        val had = before.toHashSet()
        val lastKnown = after.indexOfLast { it in had }
        if (lastKnown <= 0) return emptySet()
        // the shared songs keep their order (a subsequence of before): else it is a reorder, not an addition
        var j = 0
        for (id in after) {
            if (id !in had) continue
            while (j < before.size && before[j] != id) j++
            if (j == before.size) return emptySet()
            j++
        }
        val out = HashSet<Int>()
        for (i in 0 until lastKnown) if (after[i] !in had) out += i
        return out
    }

    /**
     * Which songs of the room queue [after] are the room's own once this phone takes it: the ones it had marked
     * ([marked] = their ids) and the ones someone put in between ([insertedBetween] against [before]).
     */
    fun marks(before: List<String>, marked: Set<String>, after: List<String>): BooleanArray {
        val between = insertedBetween(before, after)
        return BooleanArray(after.size) { i -> after[i] in marked || i in between }
    }

    /**
     * The host's songs after the playing one when someone else who may control sent the room's list [want]. The room
     * only ever sees the host's first [max] songs, so the host's songs after those stay; songs that an addition pushed
     * out of the [max]-song list stay too, right after it (else adding one song in a room where everyone may control lost
     * the host's 20th song, and every change cut a long queue down to 20). [local] = the host's songs now, in play order.
     */
    fun hostNext(local: List<String>, want: List<String>, max: Int): List<String> {
        val window = local.take(max)
        val tail = local.drop(max)
        val inWindow = window.toHashSet()
        val inWant = want.toHashSet()
        val added = want.any { it !in inWindow }
        val pushed = if (added && want.size >= max) window.filter { it !in inWant } else emptyList()
        return want + pushed + tail
    }

    /**
     * Shuffle was turned on: the new pass scattered the room's waiting songs. They go back right after the playing song,
     * in their queue order (the order they were added), the rest keeps its new order. Null when nothing has to move.
     */
    fun roomFirst(order: List<Int>, current: Int, added: (Int) -> Boolean): List<Int>? {
        val cur = order.indexOf(current)
        if (cur < 0) return null
        val after = order.subList(cur + 1, order.size)
        val room = after.filter(added).sorted()
        if (room.isEmpty()) return null
        val rest = after.filterNot(added)
        val want = order.subList(0, cur + 1) + room + rest
        return if (want == order) null else want
    }

    /**
     * How many of the room's songs wait right after the playing one in play order ([order], [current], [added] as in
     * [spot]): the block that "Tambah lagu", accepted requests and "Tambah semua" fill. The room sees at most the
     * welcome's `queueMax` songs (50 on server 0.7.1), so the block is full at that many ([freeSlots]).
     */
    fun blockSize(order: List<Int>, current: Int, added: (Int) -> Boolean): Int {
        val cur = order.indexOf(current)
        if (cur < 0) return 0
        var n = 0
        while (cur + 1 + n < order.size && added(order[cur + 1 + n])) n++
        return n
    }

    /** How many more songs fit into the room's block ([blockSize]) while the room still sees all of them. */
    fun freeSlots(block: Int, max: Int): Int = (max - block).coerceAtLeast(0)

    /**
     * A tap on a song in the room's "Berikutnya" (round b57, the owner: "a user requested 4 songs, I added them all, then I
     * tapped the LAST of them in the queue, and all the ones above it disappeared"). A plain jump to [target] left the
     * songs between behind the playing song, and the room only sees what comes after it, so they vanished. Here [target]
     * moves to right after [current] and the jump goes there: the songs that were between stay, in their order, right
     * after it. Returns the new play order ([order] = queue indices in play order); null when there is nothing to move
     * ([target] already plays next, or it is not after the playing song).
     */
    fun playNowOrder(order: List<Int>, current: Int, target: Int): List<Int>? {
        val cur = order.indexOf(current)
        val at = order.indexOf(target)
        if (cur < 0 || at <= cur + 1) return null
        val out = ArrayList<Int>(order.size)
        for (pos in 0..cur) out += order[pos]
        out += target
        for (pos in cur + 1 until order.size) if (pos != at) out += order[pos]
        return out
    }

    /**
     * "Putar playlist ini" in a room (round b57): the playlist's first song plays now, the room's songs that were still
     * waiting ([block]: requests already added) stay next, then the rest of the playlist. Nothing of the room is lost.
     */
    fun <T> playlistStart(playlist: List<T>, block: List<T>): List<T> =
        if (playlist.isEmpty()) block else listOf(playlist.first()) + block + playlist.drop(1)

    /** How many songs from the start [a] and [b] share (the songs before the first difference stay as they are). */
    fun commonPrefix(a: List<String>, b: List<String>): Int {
        val n = minOf(a.size, b.size)
        var i = 0
        while (i < n && a[i] == b[i]) i++
        return i
    }
}
