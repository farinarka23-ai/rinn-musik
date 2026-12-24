package com.auvalys.engine.lyrics

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Which sources to use, in the user's order. */
data class FinderSettings(
    /** Priority order (best first), as [SourceId.normalizeOrder] gives it. */
    val order: List<SourceId> = SourceId.DEFAULT_ORDER,
    /** Switched-on sources; the two YouTube sources are always on. */
    val enabled: Set<SourceId> = SourceId.entries.filter { it.defaultOn }.toSet(),
) {
    fun asked(song: SongQuery): List<SourceId> = order.filter { (it in enabled || it.alwaysOn) && it.canServe(song) }
}

sealed interface FindResult {
    data class Found(val lyrics: Rated, val fromPick: Boolean) : FindResult

    /** Enough sources answered and none had usable lyrics. [pickForgotten]: the user's pick had nothing. */
    data class NotFound(val pickForgotten: Boolean = false) : FindResult

    /** Too few sources could be reached: try again later, store nothing. */
    data object NoConnection : FindResult
}

/**
 * The automatic lyrics lookup (16.2): asks every source at once, rates the answers and picks the best one, with the
 * stop rules, the outlier rule, shared lookups and small memory caches. One instance per app.
 */
class LyricsFinder(
    sources: List<LyricsSource>,
    /** Lookups run here so that several callers can share one; it should outlive screens. */
    private val scope: CoroutineScope,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val sources: Map<SourceId, LyricsSource> = sources.associateBy { it.id }

    private val lock = Any()

    /** Each source's answer for the last 20 songs (only real answers; unreachable ones are asked again). */
    private val answers = object : LinkedHashMap<String, MutableMap<SourceId, SourceAnswer>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MutableMap<SourceId, SourceAnswer>>?) = size > 20
    }

    /** Lyrics found for the last 20 songs. */
    private val found = object : LinkedHashMap<String, Rated>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Rated>?) = size > 20
    }

    private class Shared(val deferred: Deferred<FindResult>) {
        var waiters = 0
    }

    private val running = HashMap<String, Shared>()

    fun has(id: SourceId): Boolean = id in sources

    /** Known answers for [song] (for the source picker). */
    fun knownAnswers(song: SongQuery): Map<SourceId, SourceAnswer> = synchronized(lock) { answers[song.key]?.toMap().orEmpty() }

    /** Forgets everything known about [song] (Refetch). */
    fun forget(song: SongQuery) {
        synchronized(lock) {
            answers.remove(song.key)
            found.remove(song.key)
        }
    }

    /**
     * Finds lyrics for [song]. Callers asking for the same song share one lookup, which is cancelled when the last
     * caller stops waiting. [pick] is the source the user chose for this song; [ignorePick] skips it (Automatic).
     */
    suspend fun find(song: SongQuery, settings: FinderSettings, pick: SourceId? = null, ignorePick: Boolean = false): FindResult {
        if (pick == null || ignorePick) synchronized(lock) { found[song.key] }?.let { return FindResult.Found(it, false) }
        val key = song.key + "|" + (if (ignorePick) "-" else pick?.key.orEmpty()) + "|" + settings.hashCode()
        val shared =
            synchronized(lock) {
                val s = running[key]?.takeIf { !it.deferred.isCompleted } ?: Shared(scope.async { safeRace(song, settings, if (ignorePick) null else pick) }).also { running[key] = it }
                s.waiters++
                s
            }
        try {
            return shared.deferred.await()
        } finally {
            synchronized(lock) {
                shared.waiters--
                if (shared.waiters <= 0) {
                    if (!shared.deferred.isCompleted) shared.deferred.cancel()
                    if (running[key] === shared) running.remove(key)
                }
            }
        }
    }

    private suspend fun safeRace(song: SongQuery, settings: FinderSettings, pick: SourceId?): FindResult =
        try {
            race(song, settings, pick)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            FindResult.NoConnection
        }

    /** Asks one source, reusing a known answer; real answers are remembered for the song. */
    suspend fun ask(song: SongQuery, id: SourceId, timeoutMs: Long = 7_000, reuse: Boolean = true): SourceAnswer {
        if (reuse) synchronized(lock) { answers[song.key]?.get(id) }?.let { return it }
        val source = sources[id] ?: return SourceAnswer.Nothing
        if (!id.canServe(song)) return SourceAnswer.Nothing
        val answer =
            withTimeoutOrNull(timeoutMs) {
                try {
                    source.fetch(song)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    SourceAnswer.Unreachable(e.javaClass.simpleName)
                }
            } ?: SourceAnswer.Unreachable("timeout")
        if (answer !is SourceAnswer.Unreachable) {
            synchronized(lock) { answers.getOrPut(song.key) { HashMap() }[id] = answer }
        }
        return answer
    }

    private suspend fun race(song: SongQuery, settings: FinderSettings, pick: SourceId?): FindResult =
        coroutineScope {
            var pickForgotten = false
            if (pick != null && sources.containsKey(pick) && pick.canServe(song)) {
                when (val a = ask(song, pick, 7_000)) {
                    is SourceAnswer.Found -> {
                        // the user's own choice is used even when it is another version
                        val best = Rating.best(song, a)
                        if (best != null) return@coroutineScope FindResult.Found(best, fromPick = true)
                    }
                    SourceAnswer.Nothing -> pickForgotten = true
                    is SourceAnswer.Unreachable -> {}
                }
            }
            val asked = settings.asked(song).filter { sources.containsKey(it) }
            if (asked.isEmpty()) return@coroutineScope FindResult.NotFound(pickForgotten)
            val n = asked.size
            val results = arrayOfNulls<SourceAnswer>(n)
            val rated = arrayOfNulls<Rated>(n)
            val done = Channel<Int>(n)
            val jobs =
                asked.mapIndexed { i, id ->
                    launch {
                        val a = ask(song, id, 7_000)
                        rated[i] = Rating.best(song, a)
                        results[i] = a
                        done.send(i)
                    }
                }
            val start = clock()
            var firstVerifiedAt = -1L
            var answered = 0
            while (answered < n) {
                val now = clock()
                var deadline = start + 10_000
                if (firstVerifiedAt >= 0) deadline = minOf(deadline, firstVerifiedAt + 2_500)
                if (now >= deadline) break
                withTimeoutOrNull(deadline - now) { done.receive() } ?: break
                answered++
                if (firstVerifiedAt < 0 && rated.any { it?.rank?.verified == true }) firstVerifiedAt = clock()
                // a verified word-timed answer wins once every source above it has answered
                val wordAt = rated.indexOfFirst { it?.rank == Rank.VERIFIED_WORD }
                if (wordAt >= 0 && (0 until wordAt).all { results[it] != null }) break
            }
            jobs.forEach { it.cancel() }
            val usable = rated.withIndex().filter { it.value?.rank?.usable == true }.map { it.index to it.value!! }
            val kept = Rating.dropOutliers(usable.map { it.second }).toSet()
            val best = usable.filter { it.second in kept }.minWithOrNull(compareBy({ it.second.rank.ordinal }, { it.first }))?.second
            if (best != null) {
                synchronized(lock) { found[song.key] = best }
                return@coroutineScope FindResult.Found(best, fromPick = false)
            }
            val reached = results.count { it is SourceAnswer.Found || it == SourceAnswer.Nothing }
            if (reached * 2 >= n) FindResult.NotFound(pickForgotten) else FindResult.NoConnection
        }

    /**
     * Manual search (16.6): every enabled source is asked with the user's title and artist and all candidates are
     * listed, rated. LyricsPlus only when the others gave two or fewer. Results for the last 20 queries are kept.
     */
    suspend fun search(query: SongQuery, settings: FinderSettings): List<Rated> {
        val key = Titles.normalize(query.artist) + "|" + Titles.normalize(query.title)
        synchronized(lock) { searches[key] }?.let { return it }
        val order = settings.asked(query).filter { sources.containsKey(it) && it != SourceId.LYRICS_PLUS }
        val lists =
            coroutineScope {
                order.map { id ->
                    async {
                        val a =
                            withTimeoutOrNull(9_000) {
                                try {
                                    sources.getValue(id).search(query)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    null
                                }
                            }
                        (a as? SourceAnswer.Found)?.candidates.orEmpty().map { Rating.rate(query, it) }
                    }
                }.map { it.await() }
            }
        var all = lists.flatten()
        if (all.size <= 2 && sources.containsKey(SourceId.LYRICS_PLUS) && SourceId.LYRICS_PLUS.canServe(query)) {
            val extra = withTimeoutOrNull(9_000) { runCatching { sources.getValue(SourceId.LYRICS_PLUS).search(query) }.getOrNull() }
            all = all + (extra as? SourceAnswer.Found)?.candidates.orEmpty().map { Rating.rate(query, it) }
        }
        val out = all.filter { !it.doc.isEmpty }
        if (out.isNotEmpty()) synchronized(lock) { searches[key] = out }
        return out
    }

    private val searches = object : LinkedHashMap<String, List<Rated>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Rated>>?) = size > 20
    }

    /** Starts [block] in the finder's scope (used by the picker to ask sources in the background). */
    fun launchInBackground(block: suspend CoroutineScope.() -> Unit) = scope.launch(block = block)
}
