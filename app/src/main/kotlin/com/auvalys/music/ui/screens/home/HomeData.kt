package com.auvalys.music.ui.screens.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.PinEntity
import com.auvalys.music.feature.account.AccountSync
import com.auvalys.music.feature.account.Connectivity
import com.auvalys.music.feature.account.YtSession
import com.auvalys.music.feature.explore.ContentPrefs
import com.auvalys.music.ui.screens.common.toTrack
import com.auvalys.engine.model.Chip
import com.auvalys.engine.model.HomePage
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Shelf
import com.auvalys.engine.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/**
 * Home's data for the whole process (2.1 "Home data loads once per process"): it survives leaving the tab, loads in
 * two phases (3.2) in [AppGraph.scope] and is refreshed by pull-to-refresh, by the network coming back and by a
 * sign-in change. Public state is Compose state, written on the main thread only; call the functions from the main
 * thread.
 */
object HomeData {
    /** Phase 1 shows the page after at most this long, even when YouTube has not answered yet. */
    private const val PHASE1_WAIT_MS = 7_000L

    var content: HomeContent by mutableStateOf(HomeContent())
        private set

    /** Phase 1 finished once (the page shows its sections instead of placeholders). */
    var phase1Done by mutableStateOf(false)
        private set

    /** Pull-to-refresh is running. */
    var refreshing by mutableStateOf(false)
        private set

    /** Why the YouTube home feed could not be loaded (null = it loaded). */
    var feedError: Throwable? by mutableStateOf(null)
        private set

    var chips: List<Chip> by mutableStateOf(emptyList())
        private set

    var chip: Chip? by mutableStateOf(null)
        private set

    var chipFeed: ChipFeed? by mutableStateOf(null)
        private set

    var loadingMore by mutableStateOf(false)
        private set

    /** Seed of "Randomize home screen order"; redrawn on pull-to-refresh. */
    var orderSeed by mutableLongStateOf(Random.nextLong())
        private set

    // empty until [start] runs; never lateinit, because the first frame of Home may read them before start()
    var playAgain: StateFlow<List<Track>> = kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        private set
    var pins: StateFlow<List<PinEntity>> = kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        private set
    var badges: StateFlow<Badges> = kotlinx.coroutines.flow.MutableStateFlow(Badges.NONE)
        private set

    private var started = false
    private var gen = 0
    private var loadJob: Job? = null
    private var chipJob: Job? = null
    private var moreJob: Job? = null
    private var pagingStopped = false

    private enum class Mode { FIRST, PULL, SILENT }

    /** Starts the live lists and the first load; later calls do nothing. */
    fun start(graph: AppGraph) {
        if (started) return
        started = true
        val dao = graph.db.ytHome()
        val share = SharingStarted.WhileSubscribed(5_000)
        playAgain =
            dao.playAgain(12).map { rows -> rows.take(6).map { it.toTrack() } }
                .catch { emit(emptyList()) }.flowOn(Dispatchers.Default).stateIn(graph.scope, share, emptyList())
        pins = graph.db.pins().all().catch { emit(emptyList()) }.stateIn(graph.scope, share, emptyList())
        badges =
            combine(dao.likedIds(), dao.libraryIds(), dao.downloadedIds()) { l, a, d -> Badges(l.toHashSet(), a.toHashSet(), d.toHashSet()) }
                .catch { emit(Badges.NONE) }.flowOn(Dispatchers.Default).stateIn(graph.scope, share, Badges.NONE)

        // the network came back after being offline: refresh by itself (3.2)
        graph.scope.launch {
            var was = Connectivity.online.value
            Connectivity.online.collect { now ->
                if (!was && now) withContext(Dispatchers.Main) { if (phase1Done) reload(graph) }
                was = now
            }
        }
        // signing in or out changes the YouTube feed and the account sections
        graph.scope.launch {
            YtSession.state.map { it?.signedIn == true }.distinctUntilChanged().drop(1).collect {
                withContext(Dispatchers.Main) { reload(graph) }
            }
        }
        // "Set quick picks" changed
        graph.scope.launch {
            graph.prefs.flow(ContentPrefs.QuickPicks).drop(1).collect {
                val quick = attempt { HomeCompute.quick(graph) } ?: return@collect
                withContext(Dispatchers.Main) { content = content.copy(quick = quick) }
            }
        }
        load(graph, Mode.FIRST)
    }

    /** Pull-to-refresh: everything (or only the selected chip's feed), a library sync and a new random order. */
    fun refresh(graph: AppGraph) {
        AccountSync.maybeAutoSync(graph)
        val c = chip
        if (c != null) {
            loadChip(graph, c, pull = true)
            return
        }
        orderSeed = Random.nextLong()
        load(graph, Mode.PULL)
    }

    /** A quiet reload (network back, account changed); a selected chip reloads its feed too. */
    private fun reload(graph: AppGraph) {
        chip?.let { loadChip(graph, it, pull = false) }
        load(graph, Mode.SILENT)
    }

    private suspend inline fun onMain(g: Int, crossinline block: () -> Unit) {
        withContext(Dispatchers.Main) { if (g == gen) block() }
    }

    private fun load(graph: AppGraph, mode: Mode) {
        val g = ++gen
        loadJob?.cancel()
        if (chip == null) {
            moreJob?.cancel()
            loadingMore = false
        }
        pagingStopped = false
        if (mode == Mode.PULL) refreshing = true
        if (mode == Mode.FIRST) AccountSync.maybeAutoSync(graph)
        loadJob =
            graph.scope.launch {
                val yt = graph.youtube
                val signedIn = yt.signedIn
                val homeD = async { attemptResult { yt.home() } }
                val mixesD = async { if (signedIn) attempt { HomeCompute.accountPlaylists(yt) } ?: emptyList() else emptyList<Playlist>() }
                val local = attempt { HomeCompute.phase1(graph) } ?: HomeCompute.LocalPicks.EMPTY
                val home = withTimeoutOrNull(PHASE1_WAIT_MS) { homeD.await() }
                val mixes = withTimeoutOrNull(1_000) { mixesD.await() }
                onMain(g) {
                    var c = content.copy(quick = local.quick, forgotten = local.forgotten, keepGoing = local.keep)
                    if (mixes != null) c = c.copy(mixes = mixes)
                    if (home != null) c = applyHome(c, home)
                    content = c
                    if (!phase1Done && mode == Mode.FIRST) {
                        val ms = android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()
                        android.util.Log.i("AuvalysPerf", "home first content $ms ms after process start (feed ${if (home != null) "ready" else "late"})")
                    }
                    phase1Done = true
                    refreshing = false
                }
                if (home == null) {
                    val late = homeD.await()
                    onMain(g) { content = applyHome(content, late) }
                }
                if (mixes == null) {
                    val late = mixesD.await()
                    onMain(g) { content = content.copy(mixes = late) }
                }
                phase2(graph, g)
            }
    }

    /** Puts a YouTube home answer into [c]; a failure keeps what was there and remembers the error. */
    private fun applyHome(c: HomeContent, result: Result<HomePage>): HomeContent {
        val page = result.getOrElse {
            feedError = it
            return c
        }
        feedError = null
        if (page.chips.isNotEmpty() || chips.isEmpty()) chips = page.chips
        return c.copy(youtube = page.shelves.mapIndexed { i, s -> YtShelf("yt:$i", s, i, paged = false) }, continuation = page.continuation)
    }

    /** Phase 2 runs in the background; each part shows up when it is ready and keeps the old one when it fails. */
    private suspend fun phase2(graph: AppGraph, g: Int) =
        coroutineScope {
            val net = HomeCompute.Net(graph, this)
            launch {
                val moods = attempt { graph.youtube.moods().flatMap { it.moods } }
                if (!moods.isNullOrEmpty()) onMain(g) { content = content.copy(moods = moods) }
            }
            launch {
                val fresh = attempt { HomeCompute.fresh(graph, net) }
                if (fresh != null) onMain(g) { content = content.copy(fresh = fresh) }
            }
            launch {
                val community = attempt { HomeCompute.community(graph, net) }
                if (community != null) onMain(g) { content = content.copy(community = community) }
            }
            launch {
                val rows = attempt { HomeCompute.moreLike(graph, net) }
                if (rows != null) onMain(g) { content = content.copy(moreLike = rows) }
            }
        }

    // ---- chips ---------------------------------------------------------------------------------------------------

    /** Tapping a chip shows its feed; tapping the selected chip again (or [c] = null) restores normal Home. */
    fun selectChip(graph: AppGraph, c: Chip?) {
        chipJob?.cancel()
        moreJob?.cancel()
        loadingMore = false
        pagingStopped = false
        refreshing = false
        if (c == null || c == chip) {
            chip = null
            chipFeed = null
            return
        }
        chip = c
        chipFeed = ChipFeed(c, loading = true)
        loadChip(graph, c, pull = false)
    }

    private fun loadChip(graph: AppGraph, c: Chip, pull: Boolean) {
        chipJob?.cancel()
        if (pull) refreshing = true
        chipJob =
            graph.scope.launch {
                val result = attemptResult { graph.youtube.home(c.link) }
                val page = result.getOrNull()
                val podcast = c.title.contains("podcast", ignoreCase = true)
                val extras = if (podcast) attempt { HomeCompute.podcastExtras(graph, page?.shelves.orEmpty()) } else null
                val shelves = page?.shelves?.let { if (extras != null) HomeCompute.withoutPodcastRepeats(graph, it) else it }
                withContext(Dispatchers.Main) {
                    if (chip != c) return@withContext
                    refreshing = false
                    val old = chipFeed
                    chipFeed =
                        if (shelves == null) {
                            (old ?: ChipFeed(c, loading = false)).copy(loading = false, error = result.exceptionOrNull(), podcast = extras ?: old?.podcast)
                        } else {
                            ChipFeed(c, loading = false, error = null, shelves = chipShelves(shelves, 0), continuation = page?.continuation, podcast = extras)
                        }
                }
            }
    }

    private fun chipShelves(shelves: List<Shelf>, start: Int) = shelves.mapIndexed { i, s -> YtShelf("chip:${start + i}", s, start + i, paged = start > 0) }

    // ---- infinite scroll -----------------------------------------------------------------------------------------

    /** Appends the next YouTube page (normal Home or the selected chip). */
    fun loadMore(graph: AppGraph) {
        if (loadingMore || pagingStopped) return
        val c = chip
        val feed = chipFeed
        val token = (if (c != null) feed?.continuation else content.continuation) ?: return
        loadingMore = true
        val g = gen
        moreJob =
            graph.scope.launch {
                val page = attempt { graph.youtube.homeMore(token) }
                withContext(Dispatchers.Main) {
                    loadingMore = false
                    if (page == null) {
                        // stop asking until the next refresh; the end of the list shows what loaded
                        pagingStopped = true
                        return@withContext
                    }
                    if (c != null) {
                        val now = chipFeed
                        if (chip == c && now != null) {
                            val more = page.shelves.let { if (now.podcast != null) HomeCompute.withoutPodcastRepeats(graph, it) else it }
                            chipFeed = now.copy(shelves = now.shelves + chipShelves(more, now.shelves.size), continuation = page.continuation)
                        }
                    } else if (g == gen && chip == null) {
                        val size = content.youtube.size
                        val more = page.shelves.mapIndexed { i, s -> YtShelf("yt:${size + i}", s, size + i, paged = true) }
                        content = content.copy(youtube = content.youtube + more, continuation = page.continuation)
                    }
                }
            }
    }
}
