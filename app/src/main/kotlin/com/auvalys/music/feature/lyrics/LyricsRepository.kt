package com.auvalys.music.feature.lyrics

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import android.util.LruCache
import androidx.media3.common.MediaItem
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.LyricsEntity
import com.auvalys.music.core.db.LyricsPickEntity
import com.auvalys.music.core.db.LyricsPreviousEntity
import com.auvalys.music.playback.EXTRA_DURATION
import com.auvalys.engine.lyrics.FindResult
import com.auvalys.engine.lyrics.LrcFormat
import com.auvalys.engine.lyrics.LyricsDoc
import com.auvalys.engine.lyrics.LyricsFinder
import com.auvalys.engine.lyrics.LyricsHttp
import com.auvalys.engine.lyrics.LyricsTimeline
import com.auvalys.engine.lyrics.Rated
import com.auvalys.engine.lyrics.SongQuery
import com.auvalys.engine.lyrics.SourceAnswer
import com.auvalys.engine.lyrics.SourceId
import com.auvalys.engine.lyrics.SourceNames
import com.auvalys.engine.lyrics.sources.LyricsSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/** Lyrics of one song, ready for the views. */
data class SongLyrics(
    val songId: String,
    val doc: LyricsDoc,
    val timeline: LyricsTimeline,
    /** Source key ([SourceId.key]), "manual" or "previous". */
    val source: String,
    /** Added to the playing position before lines are looked up (+ = lyrics earlier). */
    val offsetMs: Long,
    val handMade: Boolean,
    val romanize: Boolean,
    /** Translation per line of [doc] (null = none stored). */
    val translation: List<String>?,
    val translationLang: String?,
    val translationMode: String?,
    /** The stored text (for editing). */
    val text: String,
) {
    val sourceId: SourceId? get() = SourceId.ofKey(source)
    val synced: Boolean get() = doc.synced
}

sealed interface LyricsState {
    data object Loading : LyricsState

    data class Ready(val lyrics: SongLyrics) : LyricsState

    /** Looked up and nothing found, or the stored text holds nothing to show. */
    data object NotFound : LyricsState

    /** No lyrics yet and no connection; the lookup retries by itself. */
    data object Offline : LyricsState
}

/** What a manual action (refetch, automatic, a picker row) did, for the message the user sees. */
enum class LookupMessage { DONE, NOTHING_BETTER, NOT_FOUND, OFFLINE, NO_OTHER_MATCH }

/**
 * The app's lyrics store: reads and writes the database by the rules of 16.4, runs lookups through the shared
 * [LyricsFinder], and keeps the per-song picks, previous lyrics and hand-made marks. One per process ([get]).
 */
class LyricsRepository private constructor(private val graph: AppGraph) {
    val http = LyricsHttp(graph.http, LyricsHttp.ANDROID_UA)
    val finder = LyricsFinder(LyricsSources.all(http, graph.youtube), graph.scope)
    private val dao get() = graph.db.lyrics()

    private val _online = MutableStateFlow(true)

    /** True while the phone has a validated internet connection. */
    val online: StateFlow<Boolean> = _online

    /** Songs stored as "not found" that were looked up again in this run. */
    private val rechecked = ConcurrentHashMap.newKeySet<String>()

    /** Parsed documents of recently shown songs, by song and text. */
    private val parsed = LruCache<String, Pair<LyricsDoc, LyricsTimeline>>(16)

    init {
        watchNetwork(graph.app)
    }

    private fun watchNetwork(context: Context) {
        try {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
            val current = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            _online.value = current?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ?: false
            cm.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                        _online.value = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    }

                    override fun onLost(network: Network) {
                        _online.value = false
                    }
                },
            )
        } catch (e: RuntimeException) {
            Log.w(TAG, "network watch failed", e)
        }
    }

    /** The song as the lyrics sources see it. */
    suspend fun query(item: MediaItem): SongQuery {
        val id = item.mediaId
        val meta = item.mediaMetadata
        val song = withContext(Dispatchers.IO) { runCatching { graph.db.songs().get(id) }.getOrNull() }
        val title = meta.title?.toString() ?: song?.title.orEmpty()
        val artists = (meta.artist?.toString() ?: song?.artistNames.orEmpty()).split(", ").map { it.trim() }.filter { it.isNotEmpty() }
        val duration = meta.extras?.getInt(EXTRA_DURATION)?.takeIf { it > 0 } ?: song?.durationSec
        val videoId = id.takeIf { !it.startsWith("local:") && it.length == 11 }
        return SongQuery(title, artists, meta.albumTitle?.toString() ?: song?.albumTitle, duration, videoId, song?.isVideo == true)
    }

    // ---- reading ---------------------------------------------------------------------------------------------------

    private fun textOf(e: LyricsEntity): String? = e.synced ?: e.plain

    private fun toLyrics(e: LyricsEntity): SongLyrics? {
        if (e.source == SourceNames.NOT_FOUND) return null
        val text = textOf(e) ?: return null
        val key = e.songId + "#" + text.length + "#" + text.hashCode()
        val (doc, timeline) =
            parsed.get(key) ?: run {
                val d =
                    try {
                        LrcFormat.parse(text)
                    } catch (ex: RuntimeException) {
                        Log.w(TAG, "lyrics of ${e.songId} could not be read", ex)
                        LyricsDoc.EMPTY
                    }
                (d to LyricsTimeline(d)).also { parsed.put(key, it) }
            }
        val translation = e.translation?.split('\n')?.takeIf { it.size == doc.lines.size }
        return SongLyrics(
            e.songId, doc, timeline, e.source, e.offsetMs.toLong(), e.pinned, e.romanize, translation, e.translationLang,
            e.translationMode, text,
        )
    }

    /** The stored lyrics of [songId] (null while none or "not found"). Never looks anything up. */
    fun observe(songId: String): Flow<SongLyrics?> =
        dao.observe(songId).map { e -> e?.let(::toLyrics) }.flowOn(Dispatchers.Default)

    private enum class Status { IDLE, SEARCHING, OFFLINE, DONE }

    /**
     * The lookup status of each song, shared by every view of it (the small lyric line and the lyrics view see the same
     * "searching" / "offline"), and one lookup at a time per song: a second view that wants one waits for the first and
     * then finds the lyrics stored. Kept for the last songs only.
     */
    private val statuses =
        object : LinkedHashMap<String, MutableStateFlow<Status>>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MutableStateFlow<Status>>?): Boolean = size > 24
        }
    private val lookupLocks =
        object : LinkedHashMap<String, Mutex>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Mutex>?): Boolean = size > 24
        }

    private fun statusOf(id: String): MutableStateFlow<Status> = synchronized(statuses) { statuses.getOrPut(id) { MutableStateFlow(Status.IDLE) } }

    private fun lockOf(id: String): Mutex = synchronized(lookupLocks) { lookupLocks.getOrPut(id) { Mutex() } }

    /**
     * Lyrics of [item] for a view. While collected and [lookUp] is set, a song without lyrics is looked up (see
     * [keepLookingUp]).
     */
    fun state(item: MediaItem, lookUp: Boolean = true): Flow<LyricsState> =
        channelFlow {
            val status = statusOf(item.mediaId)
            if (lookUp) launch { keepLookingUp(item) }
            combine(dao.observe(item.mediaId), status) { e, s ->
                when {
                    e == null -> if (s == Status.OFFLINE) LyricsState.Offline else LyricsState.Loading
                    e.source == SourceNames.NOT_FOUND -> if (s == Status.SEARCHING) LyricsState.Loading else LyricsState.NotFound
                    else -> {
                        val l = toLyrics(e)
                        if (l == null || l.doc.isEmpty) LyricsState.NotFound else LyricsState.Ready(l)
                    }
                }
            }.distinctUntilChanged().flowOn(Dispatchers.Default).collect { send(it) }
        }

    /**
     * Looks [item] up while the caller waits, when it has no lyrics yet: after 500 ms; offline it retries after 10 s,
     * 10 s, then every 30 s, and at once when the network returns. Songs stored as "not found" are looked up again once
     * per app run when online. One lookup per song at a time (a second caller waits, then finds them stored).
     */
    suspend fun keepLookingUp(item: MediaItem) {
        val status = statusOf(item.mediaId)
        lockOf(item.mediaId).withLock {
            try {
                lookupLoop(item, status)
            } finally {
                // a lookup that was stopped leaves no "searching" or "offline" behind for the next view
                if (status.value != Status.DONE) status.value = Status.IDLE
            }
        }
    }

    private suspend fun lookupLoop(item: MediaItem, status: MutableStateFlow<Status>) {
        val id = item.mediaId
        val row = dao.get(id)
        if (row != null && row.source != SourceNames.NOT_FOUND) return
        if (row != null) {
            if (!online.value || !rechecked.add(id)) return
        }
        delay(500)
        val waits = longArrayOf(10_000, 10_000)
        var attempt = 0
        while (true) {
            status.value = Status.SEARCHING
            val r = lookUp(item, Mode.AUTO)
            if (r != FindResult.NoConnection) {
                status.value = Status.DONE
                return
            }
            status.value = Status.OFFLINE
            val wait = waits.getOrElse(attempt) { 30_000L }
            attempt++
            // a returning network retries at once
            withTimeoutOrNull(wait) { online.dropWhile { it }.first { it } }
        }
    }

    /** Looks up [item] in the background when it has no lyrics yet (next-song prefetch, island, lock screen). */
    fun prefetch(item: MediaItem) {
        graph.scope.launch {
            try {
                val row = dao.get(item.mediaId)
                if (row == null) lookUp(item, Mode.AUTO)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "prefetch failed", e)
            }
        }
    }

    // ---- lookups and writing ---------------------------------------------------------------------------------------

    enum class Mode { AUTO, REFETCH, AUTOMATIC_PICK }

    /** Runs a lookup and stores the result by the write rules. */
    suspend fun lookUp(item: MediaItem, mode: Mode): FindResult {
        val id = item.mediaId
        val song = query(item)
        val settings = LyricsPrefs.finderSettings(graph.prefs)
        if (mode == Mode.REFETCH) {
            finder.forget(song)
            dao.deletePick(id)
        }
        val pickKey = if (mode == Mode.AUTO) dao.pick(id)?.source else null
        val pick = SourceId.ofKey(pickKey)
        if (pickKey == SourceNames.PREVIOUS) return FindResult.NotFound()
        val before = dao.get(id)
        val r =
            try {
                finder.find(song, settings, pick, ignorePick = mode != Mode.AUTO)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "lookup failed", e)
                FindResult.NoConnection
            }
        when (r) {
            is FindResult.Found -> {
                if (pick != null && !r.fromPick && finder.knownAnswers(song)[pick] == SourceAnswer.Nothing) dao.deletePick(id)
                if (mode == Mode.AUTOMATIC_PICK) dao.deletePick(id)
                store(id, r.lyrics, before, automatic = mode == Mode.AUTO)
            }
            is FindResult.NotFound -> {
                if (r.pickForgotten) dao.deletePick(id)
                if (before == null && dao.get(id) == null) dao.upsert(LyricsEntity(id, SourceNames.NOT_FOUND, fetchedAt = now()))
            }
            FindResult.NoConnection -> {}
        }
        return r
    }

    /** What a manual lookup means for the user (Refetch, Automatic in the picker). */
    suspend fun manualLookup(item: MediaItem, mode: Mode): LookupMessage {
        val before = dao.get(item.mediaId)?.let(::textOf)
        return when (val r = lookUp(item, mode)) {
            is FindResult.Found -> if (LrcFormat.write(r.lyrics.doc) == before) LookupMessage.NOTHING_BETTER else LookupMessage.DONE
            is FindResult.NotFound -> if (mode == Mode.AUTOMATIC_PICK) LookupMessage.NO_OTHER_MATCH else LookupMessage.NOT_FOUND
            FindResult.NoConnection -> LookupMessage.OFFLINE
        }
    }

    private suspend fun store(id: String, rated: Rated, before: LyricsEntity?, automatic: Boolean) {
        val current = dao.get(id)
        if (automatic && current != null && current.source != SourceNames.NOT_FOUND) {
            // an automatic fill never overwrites lyrics stored meanwhile, and never hand-made ones
            val changedMeanwhile = before == null || before.source == SourceNames.NOT_FOUND || before.fetchedAt != current.fetchedAt
            if (changedMeanwhile || current.pinned) return
        }
        writeText(id, LrcFormat.write(rated.doc), rated.source.key, handMade = false, current = current)
    }

    /** Stores [text] as the song's lyrics, keeping the old text as previous lyrics. */
    private suspend fun writeText(id: String, text: String, source: String, handMade: Boolean, current: LyricsEntity?) {
        if (current != null && current.source != SourceNames.NOT_FOUND && textOf(current) == text && current.source == source) {
            if (handMade && !current.pinned) dao.upsert(current.copy(pinned = true, fetchedAt = now()))
            return
        }
        keepPrevious(id, current)
        val synced = LrcFormat.parse(text).synced
        dao.upsert(
            LyricsEntity(
                songId = id,
                source = source,
                synced = if (synced) text else null,
                plain = if (synced) null else text,
                offsetMs = current?.offsetMs ?: 0,
                pinned = handMade,
                fetchedAt = now(),
                romanize = current?.romanize ?: true,
            ),
        )
        if (handMade) dao.trimHandMade(MAX_HAND_MADE)
    }

    /** Keeps the replaced text: only the first text a song had, unless a later one was hand-made (16.4). */
    private suspend fun keepPrevious(id: String, old: LyricsEntity?) {
        if (old == null || old.source == SourceNames.NOT_FOUND) return
        val text = textOf(old) ?: return
        if (text.isBlank() || text.length > MAX_PREVIOUS_CHARS_EACH) return
        val existing = dao.previous(id)
        if (existing != null && !old.pinned) return
        if (existing != null && existing.text == text) return
        dao.upsertPrevious(LyricsPreviousEntity(id, text, old.source, now(), old.pinned))
        val count = dao.previousCount()
        if (count > MAX_PREVIOUS_SONGS) dao.deleteOldestPrevious(count - MAX_PREVIOUS_SONGS)
        var guard = 0
        while (dao.previousChars() > MAX_PREVIOUS_CHARS_TOTAL && guard++ < 50) dao.deleteOldestPrevious(1)
    }

    /** Stores lyrics the user made or chose by hand (edit, search result). */
    suspend fun saveHandMade(songId: String, text: String, source: String) {
        writeText(songId, text, source.ifBlank { SourceNames.MANUAL }, handMade = true, current = dao.get(songId))
    }

    /** Applies a source's lyrics chosen in the picker and remembers the pick. */
    suspend fun applyPicked(songId: String, rated: Rated) {
        writeText(songId, LrcFormat.write(rated.doc), rated.source.key, handMade = false, current = dao.get(songId))
        setPick(songId, rated.source.key)
    }

    /** Takes the previous lyrics back (hand-made, remembered as the pick). */
    suspend fun restorePrevious(songId: String) {
        val p = dao.previous(songId) ?: return
        val current = dao.get(songId)
        writeText(songId, p.text, p.source, handMade = true, current = current)
        setPick(songId, SourceNames.PREVIOUS)
    }

    private suspend fun setPick(songId: String, source: String) {
        dao.upsertPick(LyricsPickEntity(songId, source, now()))
        dao.trimPicks(MAX_PICKS)
    }

    fun observePick(songId: String): Flow<String?> = dao.observePick(songId).map { it?.source }

    fun observePrevious(songId: String): Flow<LyricsPreviousEntity?> = dao.observePrevious(songId)

    suspend fun setOffset(songId: String, ms: Long) = dao.setOffset(songId, ms.coerceIn(-15_000, 15_000).toInt())

    suspend fun setRomanize(songId: String, on: Boolean) = dao.setRomanize(songId, on)

    suspend fun setTranslation(songId: String, lines: List<String>?, lang: String?, mode: String?) =
        dao.setTranslation(songId, lines?.joinToString("\n") { it.replace('\n', ' ') }, lang, mode)

    private fun now() = System.currentTimeMillis()

    companion object {
        private const val TAG = "AuvalysLyrics"
        const val MAX_HAND_MADE = 450
        const val MAX_PICKS = 400
        const val MAX_PREVIOUS_SONGS = 400
        const val MAX_PREVIOUS_CHARS_EACH = 200_000

        /** About 8 MB of text. */
        const val MAX_PREVIOUS_CHARS_TOTAL = 4_000_000L

        @Volatile private var instance: LyricsRepository? = null

        fun get(graph: AppGraph): LyricsRepository =
            instance ?: synchronized(this) { instance ?: LyricsRepository(graph).also { instance = it } }
    }
}
