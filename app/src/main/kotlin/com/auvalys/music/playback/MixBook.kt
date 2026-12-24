package com.auvalys.music.playback

import android.content.Context
import android.util.Log
import com.auvalys.engine.mix.ArtistGraph
import com.auvalys.engine.mix.MixOrder
import com.auvalys.engine.mix.MixSong
import com.auvalys.engine.model.Track
import com.auvalys.music.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * What shuffle knows (FEATURES 14.10, beta 31): the [ArtistGraph] learned from YouTube's related lists, the ones the
 * app already fetches and stores the first time a song is played (so learning costs no extra data), kept in
 * `files/mix_graph.tsv`; on its first run it learns every related list already in the database, so the user's own
 * history counts from the first shuffle. Also when each song was last played (14 days), for "fewer repeats".
 * Thread-safe; the ordering itself runs off the main thread ([order]).
 */
internal object MixBook {
    private const val TAG = "MixBook"
    private const val FILE = "mix_graph.tsv"
    private const val IMPORTED = "mix_graph.imported"
    private const val DAY = 24L * 60 * 60 * 1000

    private val lock = Any()
    private val graph = ArtistGraph()
    private val played = HashMap<String, Long>()
    private var file: File? = null
    private var saving: ScheduledFuture<*>? = null
    private val writer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "mix").apply { priority = Thread.MIN_PRIORITY } }

    /** Bumped whenever the graph learned something: a planned order may be improved. */
    @Volatile var version = 0
        private set

    /** Loads the stored graph and the recent plays; the first time also learns the related lists in the database. */
    fun init(context: Context, app: AppGraph) {
        if (file != null) return
        val f = File(context.filesDir, FILE)
        file = f
        app.scope.launch(Dispatchers.IO) {
            runCatching { if (f.exists()) f.bufferedReader().useLines { lines -> synchronized(lock) { graph.read(lines) } } }
                .onFailure { Log.w(TAG, "graph file unreadable", it) }
            runCatching {
                val rows = app.db.ytHome().playedSince(System.currentTimeMillis() - 14 * DAY)
                synchronized(lock) { for (r in rows) played[r.id] = maxOf(played[r.id] ?: 0L, r.lastPlayedAt) }
            }
            val marker = File(context.filesDir, IMPORTED)
            if (!marker.exists()) {
                runCatching { importStored(app) }.onFailure { Log.w(TAG, "related import failed", it) }
                runCatching { marker.writeText("1") }
                saveSoon()
            }
            version++
        }
    }

    /** Learns every related list already stored (one list at a time, so the lock is never held long). */
    private suspend fun importStored(app: AppGraph) {
        val pairs = app.db.ytHome().allRelatedPairs()
        if (pairs.isEmpty()) return
        val bySeed = LinkedHashMap<String, MutableList<String>>()
        for (p in pairs) bySeed.getOrPut(p.songId) { ArrayList() } += p.relatedId
        val ids = (bySeed.keys + pairs.map { it.relatedId }).distinct()
        val songs = HashMap<String, Pair<String, List<String>>>(ids.size * 2)
        for (chunk in ids.chunked(500)) for (s in app.db.songs().getMany(chunk)) songs[s.id] = s.title to names(s.artistNames)
        var n = 0
        for ((seed, related) in bySeed) {
            val items = related.mapNotNull { songs[it] }
            if (items.isEmpty()) continue
            synchronized(lock) { graph.learnRadio(seed, songs[seed]?.second.orEmpty(), items) }
            n++
        }
        Log.i(TAG, "learned $n stored related lists, ${synchronized(lock) { graph.size }} artists")
    }

    /** A related list just fetched for [songId] (RelatedSongs): learned with the song's artists from the database. */
    suspend fun learnRelated(app: AppGraph, songId: String, related: List<Track>) {
        if (related.isEmpty()) return
        if (synchronized(lock) { graph.learned(songId) }) return
        val seed = runCatching { app.db.songs().get(songId) }.getOrNull()
        val items = related.map { t -> t.title to t.artists.map { it.name } }
        synchronized(lock) { graph.learnRadio(songId, seed?.let { names(it.artistNames) }.orEmpty(), items) }
        version++
        saveSoon()
    }

    /**
     * A private copy of the artist map (Titik Temu builds the shared taste from it off the main thread without holding
     * the lock while it works); null while the map is still empty.
     */
    fun graphCopy(): ArtistGraph? {
        val text = synchronized(lock) { if (graph.size == 0) null else StringBuilder(64 * 1024).also { graph.write(it) }.toString() } ?: return null
        return ArtistGraph().also { it.read(text.lineSequence()) }
    }

    /** The language most of [artist]'s titles are in, as the map learned it (the recap's genre guess, b58); null when unknown. */
    fun langOf(artist: String): com.auvalys.engine.mix.Lang? = synchronized(lock) { graph.langOf(artist) }

    /** A song started playing now (for "fewer repeats"). */
    fun notePlayed(id: String) {
        synchronized(lock) { played[id] = System.currentTimeMillis() }
    }

    /** How recently a song was played: 1 right now, falling to 0 after 3 days (and for songs never played). */
    private fun recency(id: String, now: Long): Float {
        val at = played[id] ?: return 0f
        return (1f - (now - at).toFloat() / (3 * DAY)).coerceIn(0f, 1f)
    }

    /** One queue entry as the main thread saw it. */
    class Entry(val id: String, val title: String?, val artists: List<String>, val inList: Boolean)

    /**
     * The play order for [entries] (indices): [fixed] stays in front as given, then every other entry in mix order,
     * starting from the last fixed one; with [listFirst] the list's own songs come before the added ones; [last] (the
     * song playing at a repeat-all pass change) goes to the very end. Runs anywhere but the main thread.
     */
    fun order(entries: List<Entry>, fixed: List<Int>, listFirst: Boolean, last: Int?, random: Random): List<Int> {
        val now = System.currentTimeMillis()
        val songs = arrayOfNulls<MixSong>(entries.size)
        val fresh = FloatArray(entries.size)
        synchronized(lock) {
            for ((i, e) in entries.withIndex()) {
                val main = e.artists.firstOrNull()
                songs[i] =
                    MixSong.of(
                        e.title,
                        e.artists,
                        MoodBook.measuredEnergy(e.id),
                        main?.let(graph::langVotesOf).orEmpty(),
                        main?.let(graph::sceneVotesOf).orEmpty(),
                    )
                fresh[i] = recency(e.id, now)
            }
        }
        val cache = HashMap<Long, Float?>()
        val keys = HashMap<String, Int>()
        val rel = { a: String, b: String ->
            val ka = keys.getOrPut(a) { keys.size }
            val kb = keys.getOrPut(b) { keys.size }
            cache.getOrPut(ka.toLong() shl 32 or kb.toLong()) { synchronized(lock) { graph.rel(a, b) } }
        }
        val song = { i: Int -> songs[i]!! }
        val skip = HashSet(fixed).apply { last?.let { add(it) } }
        val rest = entries.indices.filter { it !in skip }
        var from = fixed.lastOrNull()?.let(song) ?: last?.let(song)
        val out = ArrayList<Int>(entries.size)
        out += fixed
        val parts = if (listFirst) listOf(rest.filter { entries[it].inList }, rest.filterNot { entries[it].inList }) else listOf(rest)
        for (part in parts) {
            if (part.isEmpty()) continue
            val o = MixOrder.order(part, song, from, rel, random) { fresh[it] }
            out += o
            from = song(o.last())
        }
        last?.let { out += it }
        return out
    }

    /** A pass's first song when the Shuffle button started it: a random one, songs heard lately much less likely. */
    fun freshStart(ids: List<String>, random: Random): Int {
        if (ids.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val w = synchronized(lock) { DoubleArray(ids.size) { i -> val r = recency(ids[i], now); (1.0 - r) * (1.0 - r) + 0.02 } }
        var t = random.nextDouble() * w.sum()
        for (i in w.indices) {
            t -= w[i]
            if (t <= 0) return i
        }
        return ids.size - 1
    }

    private fun names(joined: String): List<String> = joined.split(", ").map { it.trim() }.filter { it.isNotEmpty() }

    private fun saveSoon() {
        if (saving?.isDone == false) return
        saving = writer.schedule({ save() }, 10, TimeUnit.SECONDS)
    }

    private fun save() {
        val f = file ?: return
        val text = synchronized(lock) { StringBuilder(64 * 1024).also { graph.write(it) }.toString() }
        runCatching {
            val tmp = File(f.parentFile, "$FILE.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        }.onFailure { Log.w(TAG, "graph not saved", it) }
    }
}
