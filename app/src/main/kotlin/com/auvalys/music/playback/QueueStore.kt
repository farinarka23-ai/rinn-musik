package com.auvalys.music.playback

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** What feeds the queue with more songs, saved with it so a restored radio keeps going. */
@Serializable
internal data class SavedFeed(
    val kind: String,
    val seedId: String? = null,
    val playlistId: String? = null,
    val continuation: String? = null,
)

@Serializable
internal data class SavedQueue(
    val items: List<SavedItem>,
    /** Shuffle play order (indices into [items]); null = identity. */
    val order: List<Int>? = null,
    val title: String? = null,
    val feed: SavedFeed? = null,
    val savedAt: Long = System.currentTimeMillis(),
)

@Serializable
internal data class SavedState(
    val index: Int,
    val mediaId: String?,
    val positionMs: Long,
    val repeatMode: Int,
    val shuffle: Boolean,
    val speed: Float = 1f,
    val pitch: Float = 1f,
    val savedAt: Long = System.currentTimeMillis(),
)

@Serializable
internal data class SavedSimilar(val items: List<SavedItem>)

/**
 * Files the player saves: the queue (files/queue/queue.json, state.json, similar.json and leftover *.tmp files) and
 * podcast episode positions (shared preferences "episode_positions"). A backup restore deletes them through
 * [clearAll]; the playback service writes them again from the queue it holds.
 */
object SavedPlayback {
    fun queueDir(context: android.content.Context): File = File(context.filesDir, "queue")

    fun clearAll(context: android.content.Context) {
        queueDir(context).listFiles()?.forEach { it.delete() }
        context.getSharedPreferences("episode_positions", android.content.Context.MODE_PRIVATE).edit().clear().apply()
    }
}

/**
 * The persistent queue (FEATURES 14.13): three files that each stand alone (queue, player state, similar content),
 * written atomically; a broken file is dropped by itself; leftover temporary files older than 60 s are swept at start.
 */
internal class QueueStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val queueFile = File(dir, "queue.json")
    private val stateFile = File(dir, "state.json")
    private val similarFile = File(dir, "similar.json")

    fun sweep() = AtomicFiles.sweep(dir)

    fun saveQueue(q: SavedQueue) = runCatching { AtomicFiles.write(queueFile, json.encodeToString(SavedQueue.serializer(), q)) }

    fun saveState(s: SavedState) = runCatching { AtomicFiles.write(stateFile, json.encodeToString(SavedState.serializer(), s)) }

    fun saveSimilar(s: SavedSimilar) = runCatching { AtomicFiles.write(similarFile, json.encodeToString(SavedSimilar.serializer(), s)) }

    fun loadQueue(): SavedQueue? = read(queueFile) { json.decodeFromString(SavedQueue.serializer(), it) }

    fun loadState(): SavedState? = read(stateFile) { json.decodeFromString(SavedState.serializer(), it) }

    fun loadSimilar(): SavedSimilar? = read(similarFile) { json.decodeFromString(SavedSimilar.serializer(), it) }

    fun clear() {
        queueFile.delete()
        stateFile.delete()
        similarFile.delete()
    }

    private fun <T> read(f: File, parse: (String) -> T): T? {
        val text = AtomicFiles.read(f) ?: return null
        return runCatching { parse(text) }.getOrElse {
            // a broken file is dropped by itself
            f.delete()
            null
        }
    }

    companion object {
        const val MAX_ITEMS = 5000
        const val MAX_HEARD = 500

        /**
         * The part of a long queue that is saved: everything up to 5,000 songs; beyond that the songs around the current
         * one in play order (at most 500 already heard, the rest still to come). Returns the kept indices in play order.
         */
        fun window(playOrder: IntArray, currentIndex: Int): IntArray {
            if (playOrder.size <= MAX_ITEMS) return playOrder
            val p = playOrder.indexOf(currentIndex).coerceAtLeast(0)
            val from = maxOf(0, p - MAX_HEARD)
            val to = minOf(playOrder.size, from + MAX_ITEMS)
            return playOrder.copyOfRange(from, to)
        }
    }
}
