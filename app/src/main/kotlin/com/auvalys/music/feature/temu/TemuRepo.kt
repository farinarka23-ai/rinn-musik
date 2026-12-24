package com.auvalys.music.feature.temu

import android.content.Context
import android.util.Log
import com.auvalys.engine.temu.TemuMatch
import com.auvalys.engine.temu.TemuMix
import com.auvalys.engine.temu.TemuResult
import com.auvalys.music.AppGraph
import com.auvalys.music.feature.social.SocialClient
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.feature.social.SocialProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The Titik Temu the user is in, as the screens see them: the list (from `files/temu/list.json` first, then the
 * server), the cards' match, each Titik Temu with its ETag cache, and the day's mix (built off the main thread by the
 * engine and kept per day). Every call that touches the network runs through [SocialClient] (IO dispatcher).
 */
internal object TemuRepo {
    private const val TAG = "AuvalysTemu"

    class ListState(val items: List<TemuInfo>?, val loading: Boolean = false, val problem: SocialProblem? = null)

    private val _list = MutableStateFlow(ListState(null))

    /** The list; [ListState.items] null = not known yet (nothing cached and not downloaded). */
    val list: StateFlow<ListState> = _list

    private val _summaries = MutableStateFlow<Map<String, TemuSummary>>(emptyMap())

    /** The group match of each Titik Temu downloaded once (for the list cards). */
    val summaries: StateFlow<Map<String, TemuSummary>> = _summaries

    private val cacheLock = Mutex()

    @Volatile private var cacheRead = false

    private val memo = HashMap<String, Pair<String, TemuResult>>()

    /** Reads the cached list once (off the main thread); without an identity there is nothing to show. */
    suspend fun loadCache(context: Context) {
        if (cacheRead) return
        cacheLock.withLock {
            if (cacheRead) return
            val user = SocialIdentity.current(context)
            val (items, sums) = withContext(Dispatchers.IO) { (if (user == null) emptyList() else TemuStore.readList(context)) to TemuStore.readSummaries(context) }
            if (_list.value.items == null) _list.value = ListState(items)
            if (_summaries.value.isEmpty()) _summaries.value = sums
            cacheRead = true
        }
    }

    fun warm(graph: AppGraph) {
        if (!cacheRead) graph.scope.launch { loadCache(graph.app) }
    }

    /** How many Titik Temu the user is in, as last known. */
    suspend fun groupCount(context: Context): Int {
        loadCache(context)
        return _list.value.items?.size ?: 0
    }

    /** Downloads the list (and the cards' matches that are out of date). Returns the problem, or null. */
    suspend fun refreshList(graph: AppGraph): SocialProblem? {
        val context = graph.app
        loadCache(context)
        if (SocialIdentity.current(context) == null) {
            _list.value = ListState(emptyList())
            return null
        }
        _list.update { ListState(it.items, loading = true) }
        return try {
            val answer = SocialClient.call(graph, "GET", "/v1/temu")
            val items = TemuJson.list(answer.body) ?: throw SocialException(SocialProblem.SERVER, answer.status)
            withContext(Dispatchers.IO) {
                TemuStore.writeList(context, items)
                TemuStore.prune(context, items.mapTo(HashSet()) { it.id })
            }
            _list.value = ListState(items)
            val ids = items.mapTo(HashSet()) { it.id }
            if (_summaries.value.keys.any { it !in ids }) setSummaries(context, _summaries.value.filterKeys { it in ids })
            synchronized(memo) { memo.keys.retainAll(ids) }
            refreshSummaries(graph, items)
            null
        } catch (e: SocialException) {
            _list.update { ListState(if (e.problem == SocialProblem.UNAUTHORIZED) emptyList() else it.items, problem = e.problem) }
            e.problem
        }
    }

    /** Fetches the Titik Temu whose card match is missing or older than its members' tastes (304s are cheap). */
    private suspend fun refreshSummaries(graph: AppGraph, items: List<TemuInfo>) {
        for (info in items) {
            if (info.members.size < 2 || info.members.count { it.tasteAt != null } < 2) continue
            if (_summaries.value[info.id]?.key == TemuJson.tasteKey(info)) continue
            try {
                fetchFull(graph, info.id)
            } catch (e: SocialException) {
                if (e.problem == SocialProblem.OFFLINE || e.problem == SocialProblem.UNREACHABLE || e.problem == SocialProblem.RATE_LIMITED) return
            }
        }
    }

    /** The Titik Temu as last downloaded, or null. */
    suspend fun cachedFull(context: Context, id: String): TemuFull? =
        withContext(Dispatchers.IO) { TemuStore.readFull(context, id)?.first }?.let { body -> withContext(Dispatchers.Default) { TemuJson.full(body) } }

    /**
     * Downloads a Titik Temu with its ETag (a 304 keeps the cached copy) and keeps the list entry and the card's match
     * in step. Not a member any more (403 / 404): it is forgotten here and the exception is passed on.
     */
    suspend fun fetchFull(graph: AppGraph, id: String): TemuFull {
        val context = graph.app
        if (!TemuJson.safeId(id)) throw SocialException(SocialProblem.NOT_FOUND)
        val cached = withContext(Dispatchers.IO) { TemuStore.readFull(context, id) }
        val answer =
            try {
                SocialClient.call(graph, "GET", "/v1/temu/$id", ifNoneMatch = cached?.second)
            } catch (e: SocialException) {
                if (e.problem == SocialProblem.NOT_FOUND || e.problem == SocialProblem.FORBIDDEN) forget(context, id)
                throw e
            }
        val fresh = !(answer.status == 304 && cached != null)
        val body = if (fresh) answer.body else cached.first
        val full = withContext(Dispatchers.Default) { TemuJson.full(body) } ?: throw SocialException(SocialProblem.SERVER, answer.status)
        if (fresh) withContext(Dispatchers.IO) { TemuStore.writeFull(context, id, body, answer.etag) }
        noteInfo(context, full.info)
        val key = TemuJson.tasteKey(full.info)
        if (_summaries.value[id]?.key != key) {
            val match = withContext(Dispatchers.Default) { runCatching { TemuMatch.group(full.members().mapNotNull { it.taste }) }.getOrNull() }
            setSummaries(context, _summaries.value + (id to TemuSummary(key, match)))
        }
        return full
    }

    /** The day's mix of [full] (Asia/Jakarta day), built once per day and per state of the members' tastes. */
    suspend fun mix(full: TemuFull, now: Long): TemuResult =
        withContext(Dispatchers.Default) {
            val id = full.info.id
            val day = TemuMix.day(now)
            val key = day + "|" + TemuJson.tasteKey(full.info) + "|" + full.tastes.keys.sorted().joinToString(",")
            synchronized(memo) { memo[id]?.takeIf { it.first == key }?.second }
                ?: TemuMix.build(full.members(), TemuMix.seed(id, day)).also { r -> synchronized(memo) { memo[id] = key to r } }
        }

    suspend fun create(graph: AppGraph): TemuInfo {
        val answer = SocialClient.call(graph, "POST", "/v1/temu", "{}")
        val info = TemuJson.info(answer.body) ?: throw SocialException(SocialProblem.SERVER, answer.status)
        noteInfo(graph.app, info)
        return info
    }

    /** Who invites to [code] (for the confirm sheet). */
    suspend fun invite(graph: AppGraph, code: String): TemuInvite {
        val answer = SocialClient.call(graph, "GET", "/v1/invites/$code")
        return TemuJson.invite(answer.body) ?: throw SocialException(SocialProblem.SERVER, answer.status)
    }

    suspend fun join(graph: AppGraph, code: String): TemuInfo {
        val body = buildJsonObject { put("code", code) }.toString()
        val answer = SocialClient.call(graph, "POST", "/v1/temu/join", body)
        val info = TemuJson.info(answer.body) ?: throw SocialException(SocialProblem.SERVER, answer.status)
        noteInfo(graph.app, info)
        return info
    }

    /** Leaves [id] (the last member leaving deletes it on the server). Already gone there counts as done. */
    suspend fun leave(graph: AppGraph, id: String) {
        try {
            SocialClient.call(graph, "POST", "/v1/temu/$id/leave")
        } catch (e: SocialException) {
            if (e.problem != SocialProblem.NOT_FOUND && e.problem != SocialProblem.FORBIDDEN) throw e
        }
        forget(graph.app, id)
    }

    /** A Titik Temu the user is in (new, joined or downloaded): put into the list and its cache file. */
    private suspend fun noteInfo(context: Context, info: TemuInfo) {
        loadCache(context)
        val items = _list.value.items.orEmpty()
        val i = items.indexOfFirst { it.id == info.id }
        if (i >= 0 && items[i] == info) return
        val next = if (i >= 0) items.toMutableList().also { it[i] = info } else listOf(info) + items
        _list.update { ListState(next, it.loading, it.problem) }
        withContext(Dispatchers.IO) { runCatching { TemuStore.writeList(context, next) } }
    }

    private suspend fun forget(context: Context, id: String) {
        val items = _list.value.items
        if (items != null && items.any { it.id == id }) {
            val next = items.filter { it.id != id }
            _list.update { ListState(next, it.loading, it.problem) }
            withContext(Dispatchers.IO) { runCatching { TemuStore.writeList(context, next) } }
        }
        withContext(Dispatchers.IO) { TemuStore.deleteFull(context, id) }
        if (id in _summaries.value) setSummaries(context, _summaries.value - id)
        synchronized(memo) { memo.remove(id) }
    }

    private suspend fun setSummaries(context: Context, map: Map<String, TemuSummary>) {
        _summaries.value = map
        withContext(Dispatchers.IO) { runCatching { TemuStore.writeSummaries(context, map) }.onFailure { Log.w(TAG, "summary not saved: ${it.javaClass.simpleName}") } }
    }

    /** The identity is gone (deleted, or unknown to the server): every Titik Temu file and state here goes too. */
    suspend fun clearLocal(context: Context) {
        withContext(Dispatchers.IO) { TemuStore.wipe(context) }
        _list.value = ListState(emptyList())
        _summaries.value = emptyMap()
        synchronized(memo) { memo.clear() }
        cacheRead = true
    }
}
