package com.auvalys.music.feature.account.auvalys

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.backup.MigrateStep
import com.auvalys.music.feature.playlists.PlaylistRepo
import com.auvalys.music.feature.you.Days
import com.auvalys.music.ui.components.Toasts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * "Pulihkan data dari akun?" (AKUN-AUVALYS.md section 3, "Restore"). After signing in the account's newest backup is
 * looked at: a (nearly) empty phone with a backup of another install (a new install, a new phone) is restored at once,
 * with its settings, showing only the progress and the result; otherwise, when the phone is (nearly) empty or the backup
 * was made by another install, the offer shows its date and what it holds. From the menu ("Pulihkan dari akun") it is offered at any time. Restoring merges ([CloudRestorer]);
 * settings are written only on a (nearly) empty phone or when the user switches them on.
 */
internal object CloudRestoreFlow {
    private const val TAG = "AuvalysRestore"

    sealed interface Step {
        data object Idle : Step

        data object Checking : Step

        /** The backup is downloaded and read; [fresh] = the phone is (nearly) empty (settings come without asking). */
        data class Offer(val info: BackupInfo, val head: CloudHead, val fresh: Boolean, val manual: Boolean) : Step

        data class Running(val step: MigrateStep, val progress: Float) : Step

        data class Done(val result: CloudRestoreResult) : Step
    }

    var step by mutableStateOf<Step>(Step.Idle)
        private set

    /** The quiet look at the account's backup after a sign-in is running (nothing shows while it does). */
    var looking by mutableStateOf(false)
        private set

    private var job: Job? = null

    private fun file(graph: AppGraph) = File(graph.app.cacheDir, "account-restore.json.gz")

    /** Right after signing in (quietly: nothing shows unless there is something to offer). */
    fun afterSignIn(graph: AppGraph) {
        if (job?.isActive == true) {
            looking = false
            return
        }
        looking = true
        job =
            graph.scope.launch {
                try {
                    check(graph, manual = false)
                } finally {
                    looking = false
                }
            }
    }

    /** A sign-in is about to store the account: whoever waits for the restore waits from now on ([afterSignIn] follows). */
    fun expect() {
        looking = true
    }

    /**
     * Waits until the restore after a sign-in has ended (SATU-AKUN.md 3.1: the onboarding's next step waits for it): the
     * quiet look at the backup at most [quietMs] (a slow network never holds the user back longer), then whatever shows
     * (the offer, the progress, the result) until the user closed it.
     */
    suspend fun awaitEnded(quietMs: Long = 20_000L) {
        withTimeoutOrNull(quietMs) { snapshotFlow { looking || step != Step.Idle }.first { !it } }
        snapshotFlow { step }.first { it == Step.Idle }
    }

    @Volatile private var lastQuiet = 0L

    /**
     * After the start and when the phone is online again, while the choice about the account's backup is still open
     * (it was offline at the sign-in, say); at most every 10 minutes, so a flaky network never downloads it again and
     * again.
     */
    fun startCheck(graph: AppGraph) {
        val s = AccountStore.state.value ?: return
        if (s.decided || !AccountStore.signedIn() || step != Step.Idle) return
        val now = System.currentTimeMillis()
        if (now - lastQuiet < 10 * 60_000L) return
        lastQuiet = now
        afterSignIn(graph)
    }

    /** "Pulihkan dari akun". */
    fun fromMenu(graph: AppGraph) {
        if (step != Step.Idle || job?.isActive == true) return
        step = Step.Checking
        job = graph.scope.launch { check(graph, manual = true) }
    }

    private suspend fun decided(graph: AppGraph) {
        AccountStore.update(graph.app) { it.copy(decided = true) }
        CloudBackup.poke(graph)
    }

    private suspend fun check(graph: AppGraph, manual: Boolean) {
        val app = graph.app
        try {
            val newest = AccountApi.backups(graph).firstOrNull()
            if (newest == null) {
                decided(graph)
                if (manual) Toasts.show(app.getString(R.string.account_auvalys_no_backup), failure = true)
                step = Step.Idle
                return
            }
            AccountStore.update(app) { it.copy(lastBackupAt = maxOf(it.lastBackupAt, newest.at)) }
            val f = file(graph)
            AccountApi.download(graph, newest, f)
            val head = withContext(Dispatchers.IO) { runCatching { GZIPInputStream(f.inputStream().buffered()).use { CloudReader.head(it) } }.getOrNull() }
            if (head == null || head.version > CloudFormat.VERSION) {
                f.delete()
                // a backup this app cannot read is never pushed out unasked: the choice stays open for an update
                if (manual) Toasts.show(app.getString(if (head != null) R.string.account_auvalys_restore_newer else R.string.account_auvalys_restore_broken), failure = true)
                step = Step.Idle
                return
            }
            val fresh = CloudRules.nearlyEmpty(graph.db.cloud().localCounts())
            val own = head.device != null && head.device == AccountStore.device(app)
            if (!manual && own && !fresh) {
                f.delete()
                decided(graph)
                step = Step.Idle
                return
            }
            step = Step.Offer(newest, head, fresh, manual)
            // a new install (or a new phone) that is still empty gets the account's data back without a question (the
            // owner, 29 Nov 2026: "masuk dengan akun yang sama tuh otomatis datanya masih sama"); a phone with its own
            // data, or this install's own backup, still asks
            if (!manual && fresh && !own) accept(graph, settings = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AccountException) {
            if (manual) Toasts.show(app.getString(AccountMessages.of(e.problem)), failure = true)
            step = Step.Idle
        } catch (e: Exception) {
            Log.w(TAG, "checking the backup failed: ${e.javaClass.simpleName}")
            if (manual) Toasts.show(app.getString(R.string.account_auvalys_restore_broken), failure = true)
            step = Step.Idle
        }
    }

    /** "Pulihkan" on the offer; [settings] = the switch (always on for a fresh phone). */
    fun accept(graph: AppGraph, settings: Boolean) {
        val o = step as? Step.Offer ?: return
        step = Step.Running(MigrateStep.PREPARING, 0f)
        job =
            graph.scope.launch(Dispatchers.IO) {
                val f = file(graph)
                try {
                    val env = CloudRestoreEnv(System.currentTimeMillis(), { Days.dayOf(it) }, PlaylistRepo::newLocalId, graph.app.getString(R.string.migrate_untitled))
                    var shown = -1
                    var shownStep = MigrateStep.PREPARING
                    val restorer =
                        CloudRestorer(RoomCloudTarget(graph), env, applySettings = settings || o.fresh) { s, p ->
                            val pct = (p * 100).toInt()
                            if (pct != shown || s != shownStep) {
                                shown = pct
                                shownStep = s
                                step = Step.Running(s, p)
                            }
                        }
                    val result = GZIPInputStream(f.inputStream().buffered(64 * 1024), 64 * 1024).use { restorer.run(CloudReader.records(it)) }
                    decided(graph)
                    step = Step.Done(result)
                } catch (e: CancellationException) {
                    step = Step.Idle
                    Toasts.show(graph.app.getString(R.string.account_auvalys_restore_stopped))
                    throw e
                } catch (e: CloudBrokenException) {
                    step = Step.Idle
                    Toasts.show(graph.app.getString(if (e.newer) R.string.account_auvalys_restore_newer else R.string.account_auvalys_restore_broken), failure = true)
                } catch (e: Exception) {
                    Log.w(TAG, "restore failed: ${e.javaClass.simpleName}")
                    step = Step.Idle
                    Toasts.show(graph.app.getString(R.string.account_auvalys_restore_failed), failure = true)
                } finally {
                    f.delete()
                }
            }
    }

    /** "Nanti", or the offer closed: automatic backups may start. */
    fun later(graph: AppGraph) {
        if (step !is Step.Offer) return
        step = Step.Idle
        graph.scope.launch {
            file(graph).delete()
            decided(graph)
        }
    }

    /** Stops a check or a restore (what was restored stays). */
    fun cancel() {
        job?.cancel()
        if (step is Step.Checking) step = Step.Idle
    }

    fun close() {
        if (step is Step.Done) step = Step.Idle
    }

    /** Signed out or the account is gone. */
    fun reset() {
        job?.cancel()
        step = Step.Idle
        looking = false
    }
}
