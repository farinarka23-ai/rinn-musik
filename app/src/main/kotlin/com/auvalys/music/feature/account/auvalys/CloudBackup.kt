package com.auvalys.music.feature.account.auvalys

import android.os.Process
import android.util.Log
import com.auvalys.music.AppGraph
import com.auvalys.music.BuildConfig
import com.auvalys.music.feature.account.Connectivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * The automatic account backup (AKUN-AUVALYS.md section 3, "When"): watches marks of the data while signed in, decides
 * with [CloudSchedule] and runs [backup] on its own low-priority thread, so building a backup of a big library never
 * slows the player or the screen. "Cadangkan sekarang" calls [backup] with `manual`.
 */
internal object CloudBackup {
    private const val TAG = "AuvalysBackup"

    sealed interface Outcome {
        data object Uploaded : Outcome

        /** Nothing changed since the last backup: nothing was sent. */
        data object Unchanged : Outcome

        data object NotSignedIn : Outcome

        data class Failed(val problem: AccountProblem) : Outcome
    }

    private val _running = MutableStateFlow(false)

    /** A backup is being built or sent. */
    val running: StateFlow<Boolean> = _running

    private val mutex = Mutex()

    /** One thread at background priority for building backups. */
    private val worker by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread({
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
                r.run()
            }, "auvalys-backup").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    }

    @Volatile private var marks: CloudMarks? = null

    @Volatile private var firstChangeAt = 0L

    @Volatile private var lastChangeAt = 0L

    @Volatile private var background = false

    private var timer: Job? = null
    private var started = false

    /** The marks of the data now (each re-read by Room when one of its tables changes). */
    private fun marksOf(graph: AppGraph): Flow<CloudMarks> {
        val dao = graph.db.cloud()
        val settings = graph.prefs.snapshot.filterNotNull().map { p -> CloudSchedule.settingsMark(p.asMap().mapKeys { it.key.name }) }.distinctUntilChanged()
        return combine(dao.libraryMark(), dao.playlistMark(), dao.savedMark(), settings, dao.playCount()) { a, b, c, d, e -> CloudMarks(a, b, c, d, e) }.distinctUntilChanged()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start(graph: AppGraph) {
        if (started) return
        started = true
        graph.scope.launch {
            // the marks are only read while signed in: a signed-out phone does no work after its plays
            AccountStore.state.map { it?.userId }.distinctUntilChanged().flatMapLatest { id -> if (id == null) flowOf(null) else marksOf(graph) }.collect { m ->
                val before = marks
                marks = m
                if (m == null) {
                    firstChangeAt = 0L
                    lastChangeAt = 0L
                } else if (before != m) {
                    val now = System.currentTimeMillis()
                    if (CloudSchedule.worth(AccountStore.state.value?.base, m)) {
                        if (firstChangeAt == 0L) firstChangeAt = now
                        lastChangeAt = now
                    }
                }
                evaluate(graph)
            }
        }
        graph.scope.launch {
            Connectivity.online.collect {
                if (it) {
                    evaluate(graph)
                    CloudRestoreFlow.startCheck(graph)
                }
            }
        }
    }

    /** Look again soon (signed in, a choice about the restore was made). */
    fun poke(graph: AppGraph) = evaluate(graph)

    fun onBackground(graph: AppGraph) {
        background = true
        evaluate(graph)
    }

    fun onForeground(graph: AppGraph) {
        background = false
        evaluate(graph)
    }

    private fun evaluate(graph: AppGraph) {
        synchronized(this) {
            val s = AccountStore.state.value
            val m = marks
            val now = System.currentTimeMillis()
            val dirty = s != null && m != null && CloudSchedule.worth(s.base, m)
            val input =
                CloudSchedule.Input(
                    now = now,
                    signedIn = AccountStore.signedIn(),
                    allowed = s?.decided == true,
                    online = Connectivity.online.value,
                    dirty = dirty,
                    firstChangeAt = firstChangeAt.takeIf { it > 0 } ?: now,
                    lastChangeAt = lastChangeAt.takeIf { it > 0 } ?: now,
                    lastUploadAt = s?.lastUploadAt ?: 0L,
                    failedAt = s?.failedAt ?: 0L,
                    quietUntil = maxOf(s?.quietUntil ?: 0L, AccountApi.quietUntil),
                    background = background,
                )
            if (dirty && firstChangeAt == 0L) {
                firstChangeAt = now
                lastChangeAt = now
            }
            timer?.cancel()
            timer =
                when (val d = CloudSchedule.decide(input)) {
                    CloudSchedule.Decision.Idle -> null
                    CloudSchedule.Decision.Run -> graph.scope.launch { if (!mutex.isLocked) backup(graph, manual = false) }
                    is CloudSchedule.Decision.Wait ->
                        graph.scope.launch {
                            delay((d.at - now).coerceIn(1_000L, 24 * 3_600_000L))
                            evaluate(graph)
                        }
                }
        }
    }

    /** Builds the backup and sends it unless nothing changed. Never throws. */
    suspend fun backup(graph: AppGraph, manual: Boolean): Outcome {
        if (!AccountStore.signedIn()) return Outcome.NotSignedIn
        val outcome =
            mutex.withLock {
                _running.value = true
                try {
                    withContext(worker) { buildAndSend(graph) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "backup failed: ${e.javaClass.simpleName}")
                    AccountStore.update(graph.app) { it.copy(failedAt = System.currentTimeMillis()) }
                    Outcome.Failed(AccountProblem.SERVER)
                } finally {
                    _running.value = false
                }
            }
        evaluate(graph)
        return outcome
    }

    private suspend fun buildAndSend(graph: AppGraph): Outcome {
        val app = graph.app
        val state = AccountStore.load(app) ?: return Outcome.NotSignedIn
        // the marks before building: a change while it runs makes the next backup due again
        val before = marks ?: marksOf(graph).first()
        val file = File(app.cacheDir, "account-backup.json.gz")
        try {
            val device = AccountStore.device(app)
            var built: CloudBuilt? = null
            val t0 = System.currentTimeMillis()
            for (months in CloudFormat.SHRINK_MONTHS) {
                val env = CloudBuildEnv(System.currentTimeMillis(), BuildConfig.VERSION_NAME, device, months)
                built = file.outputStream().buffered(64 * 1024).use { out -> CloudBuilder(RoomCloudSource(graph), env).build(out) }
                if (built.gzipBytes <= CloudFormat.MAX_BYTES) break
            }
            val b = built ?: throw AccountException(AccountProblem.SERVER)
            Log.i(TAG, "backup built: ${b.records} records, ${b.jsonBytes / 1024} KB JSON, ${b.gzipBytes / 1024} KB gzip, ${System.currentTimeMillis() - t0} ms")
            if (b.gzipBytes > CloudFormat.MAX_BYTES) throw AccountException(AccountProblem.TOO_LARGE)
            if (b.contentHash == state.lastHash) {
                AccountStore.update(app) { it.copy(base = before, failedAt = 0L) }
                settled(before)
                return Outcome.Unchanged
            }
            val info = AccountApi.upload(graph, file, b.gzipHash)
            val now = System.currentTimeMillis()
            AccountStore.update(app) {
                it.copy(
                    lastUploadAt = now,
                    lastBackupAt = maxOf(it.lastBackupAt, info.at.takeIf { at -> at > 0 } ?: now),
                    lastBackupId = info.id.ifBlank { it.lastBackupId.orEmpty() }.ifBlank { null },
                    lastHash = b.contentHash,
                    base = before,
                    failedAt = 0L,
                )
            }
            settled(before)
            return Outcome.Uploaded
        } catch (e: AccountException) {
            val now = System.currentTimeMillis()
            when (e.problem) {
                AccountProblem.RATE_LIMITED -> AccountStore.update(app) { it.copy(quietUntil = now + (e.retryAfterSec ?: 1800L).coerceIn(60L, 86_400L) * 1000L) }
                // a copy that is not recognised cannot reach the server either: it waits as long
                AccountProblem.STORAGE_FULL, AccountProblem.NEED_ACCOUNT, AccountProblem.UNKNOWN_COPY -> AccountStore.update(app) { it.copy(quietUntil = now + CloudSchedule.FULL_WAIT_MS) }
                // the identity is gone: the account on this phone went with it
                AccountProblem.UNAUTHORIZED -> {}
                else -> AccountStore.update(app) { it.copy(failedAt = now) }
            }
            return Outcome.Failed(e.problem)
        } finally {
            file.delete()
        }
    }

    /** Nothing changed since [backedUp] was read: the change times start again. */
    private fun settled(backedUp: CloudMarks) {
        if (marks == backedUp) {
            firstChangeAt = 0L
            lastChangeAt = 0L
        }
    }
}
