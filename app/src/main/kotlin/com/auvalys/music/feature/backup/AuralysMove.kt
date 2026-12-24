package com.auvalys.music.feature.backup

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.downloads.Downloads
import com.auvalys.music.feature.library.Msg
import com.auvalys.music.feature.playlists.PlaylistRepo
import com.auvalys.music.feature.you.Days
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private const val TAG = "AuvalysMove"

/**
 * One "Pindahkan dari Auralys" at a time (FEATURES 30.7): read the old backup, show what it holds, move the chosen
 * groups, show the result. The state survives leaving the page; the work runs in the app scope, off the main thread.
 * The staged copy of the old database lives in the cache only while this runs and is deleted afterwards.
 */
internal object AuralysMove {
    sealed interface Step {
        data object Idle : Step

        /** A file picked under "Pulihkan" is being looked at. */
        data object Checking : Step

        data object Reading : Step

        data class Ready(val summary: OldSummary, val choices: Set<MigrateGroup>, val movedBefore: Set<MigrateGroup>) : Step

        data class Running(val step: MigrateStep, val progress: Float) : Step

        data class Done(val result: MigrateResult) : Step
    }

    var step: Step by mutableStateOf(Step.Idle)
        private set

    val busy: Boolean get() = step != Step.Idle

    private class Opened(val staged: OldBackupZip.Staged, val db: AndroidOldDb) {
        val reader = AuralysReader(db)

        fun close() {
            db.close()
            staged.dir.deleteRecursively()
        }
    }

    private var opened: Opened? = null
    private var job: Job? = null

    /** The user picked a file under "Pulihkan": an old Auralys backup is offered for moving, anything else restores. */
    fun routeRestore(context: Context, graph: AppGraph, uri: Uri, restore: () -> Unit) {
        if (busy) return
        step = Step.Checking
        graph.scope.launch {
            val kind = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)?.use { OldBackupZip.peek(it) } }.getOrNull() }
            withContext(Dispatchers.Main) {
                step = Step.Idle
                if (kind == BackupKind.OLD_AURALYS) open(context, graph, uri) else restore()
            }
        }
    }

    /** Reads an old backup and shows what it holds. */
    fun open(context: Context, graph: AppGraph, uri: Uri) {
        if (busy) return
        step = Step.Reading
        job =
            graph.scope.launch(Dispatchers.IO) {
                var dir: File? = null
                var db: AndroidOldDb? = null
                try {
                    // copies left behind by a run the system ended
                    context.cacheDir.listFiles { f -> f.name.startsWith(STAGING) }?.forEach { it.deleteRecursively() }
                    val d = File(context.cacheDir, STAGING + UUID.randomUUID()).also { dir = it }
                    val staged = context.contentResolver.openInputStream(uri)?.use { OldBackupZip.stage(it, d) }
                    if (staged == null) return@launch fail(context, R.string.migrate_not_old, dir, null)
                    val opened = runCatching { AndroidOldDb.open(staged.db) }.getOrNull() ?: return@launch fail(context, R.string.migrate_unreadable, dir, null)
                    db = opened
                    val reader = AuralysReader(opened)
                    if (!reader.isOldAuralys()) return@launch fail(context, R.string.migrate_not_old, dir, db)
                    val summary = reader.summary()
                    if (summary.isEmpty) return@launch fail(context, R.string.migrate_nothing, dir, db)
                    val before = MigrateLedger.of(context.filesDir).done(staged.hash)
                    val offered = MigrateGroup.entries.filter { summary.count(it) > 0 }
                    this@AuralysMove.opened = Opened(staged, opened)
                    Log.i(TAG, "old backup read: schema ${reader.userVersion()}, $summary")
                    step = Step.Ready(summary, offered.filter { it !in before }.toSet(), offered.filter { it in before }.toSet())
                } catch (e: CancellationException) {
                    db?.close()
                    dir?.deleteRecursively()
                    step = Step.Idle
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "reading the old backup failed", e)
                    fail(context, R.string.migrate_unreadable, dir, db)
                }
            }
    }

    private fun fail(context: Context, message: Int, dir: File?, db: AndroidOldDb?) {
        db?.close()
        dir?.deleteRecursively()
        Msg.show(context, message, long = true)
        step = Step.Idle
    }

    fun setChoice(group: MigrateGroup, on: Boolean) {
        val s = step as? Step.Ready ?: return
        step = s.copy(choices = if (on) s.choices + group else s.choices - group)
    }

    /** Moves the chosen groups. */
    fun start(context: Context, graph: AppGraph) {
        val s = step as? Step.Ready ?: return
        val o = opened ?: return
        if (s.choices.isEmpty()) return
        step = Step.Running(MigrateStep.PREPARING, 0f)
        job =
            graph.scope.launch(Dispatchers.IO) {
                val ledger = MigrateLedger.of(context.filesDir)
                var shown = -1f
                var shownStep = MigrateStep.PREPARING
                try {
                    val env = MigrateEnv(System.currentTimeMillis(), { Days.dayOf(it) }, PlaylistRepo::newLocalId, context.getString(R.string.migrate_untitled))
                    val result =
                        AuralysMigrator(
                            reader = o.reader,
                            target = RoomMigrateTarget(graph),
                            groups = s.choices,
                            aliases = o.staged.aliases,
                            env = env,
                            onProgress = { st, f ->
                                // a few redraws are enough on a slow phone
                                if (st != shownStep || f - shown >= 0.01f || f >= 1f) {
                                    shown = f
                                    shownStep = st
                                    step = Step.Running(st, f)
                                }
                            },
                            onGroupDone = { ledger.mark(o.staged.hash, it) },
                        ).run()
                    Log.i(TAG, "moved: $result".take(400))
                    step = Step.Done(result)
                } catch (e: CancellationException) {
                    Msg.show(context, R.string.migrate_stopped)
                    step = Step.Idle
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "moving failed", e)
                    Msg.show(context, R.string.migrate_failed, long = true)
                    step = Step.Idle
                } finally {
                    o.close()
                    if (opened === o) opened = null
                }
            }
    }

    /** Queues the songs the old app had downloaded, through the normal downloads (they follow its Wi-Fi rules). */
    fun redownload(context: Context, graph: AppGraph) {
        val d = step as? Step.Done ?: return
        val songs = d.result.redownload
        step = Step.Idle
        if (songs.isEmpty()) return
        graph.scope.launch(Dispatchers.IO) {
            try {
                RoomMigrateTarget(graph).insertSongsIfAbsent(songs)
                Downloads.enqueue(context, graph, songs.map { it.id })
                Msg.show(context, context.resources.getQuantityString(R.plurals.migrate_queued, songs.size, songs.size))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "queueing downloads failed", e)
                Msg.show(context, R.string.migrate_failed)
            }
        }
    }

    /** Closes the summary or the result; stops reading or moving. Data already moved stays. */
    fun close() {
        when (step) {
            Step.Reading, is Step.Running -> job?.cancel()
            is Step.Ready -> {
                opened?.close()
                opened = null
                step = Step.Idle
            }
            is Step.Done -> step = Step.Idle
            Step.Idle, Step.Checking -> {}
        }
    }

    private const val STAGING = "migrate-"
}
