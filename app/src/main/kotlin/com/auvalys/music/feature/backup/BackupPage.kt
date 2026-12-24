package com.auvalys.music.feature.backup

import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import com.auvalys.music.ui.settings.DialogAction
import com.auvalys.music.ui.settings.AuAlert
import com.auvalys.music.ui.icons.AuIcons
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.feature.library.LibIcons
import com.auvalys.music.feature.library.Msg
import com.auvalys.music.feature.playlists.ConfirmDialog
import com.auvalys.music.feature.playlists.ProgressDialog
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.settings.ActionRow
import com.auvalys.music.ui.settings.SettingsSection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Backup and restore work, kept outside the page so leaving it does not stop them. */
internal object BackupRun {
    enum class Work { NONE, BACKUP, CHECKING, RESTORING }

    var work by mutableStateOf(Work.NONE)
        private set

    fun backup(context: Context, graph: AppGraph, target: Uri) {
        if (work != Work.NONE) return
        work = Work.BACKUP
        graph.scope.launch {
            try {
                BackupWriter.write(context, graph, target)
                Msg.show(context, R.string.backup_done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AuvalysBackup", "backup failed", e)
                Msg.show(context, R.string.backup_failed)
            } finally {
                work = Work.NONE
            }
        }
    }

    fun restore(context: Context, graph: AppGraph, source: Uri, player: PlayerConnection?) {
        if (work != Work.NONE) return
        work = Work.CHECKING
        graph.scope.launch {
            try {
                val staged = Restorer.stage(context, graph, source)
                work = Work.RESTORING
                Restorer.apply(context, graph, staged, player)
            } catch (e: RestoreRefused) {
                if (e.reason == RestoreRefused.Reason.OLD_AURALYS) {
                    // a backup of the old Auralys app: its data is moved in instead (FEATURES 30.7)
                    work = Work.NONE
                    AuralysMove.open(context, graph, source)
                    return@launch
                }
                Msg.show(
                    context,
                    when (e.reason) {
                        RestoreRefused.Reason.NOT_A_BACKUP -> R.string.backup_restore_invalid
                        RestoreRefused.Reason.DB_UNREADABLE -> R.string.backup_restore_unreadable
                        RestoreRefused.Reason.DB_NEWER -> R.string.backup_restore_newer
                        RestoreRefused.Reason.DB_OLDER -> R.string.backup_restore_older
                        RestoreRefused.Reason.DB_DIFFERENT -> R.string.backup_restore_different
                        RestoreRefused.Reason.OLD_AURALYS -> R.string.migrate_not_old
                    },
                    long = true,
                )
                work = Work.NONE
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("AuvalysBackup", "restore failed", e)
                Msg.show(context, R.string.backup_restore_failed, long = true)
                work = Work.NONE
            }
        }
    }
}

private fun backupName(): String = "Rinn-Music_" + SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(Date()) + ".backup"

/** The "Cadangan dan impor" group of "Data": back up, restore, and the playlist imports. */
internal val BackupEntries =
    com.auvalys.music.core.feature.settingsEntries {
        group(R.string.settings_sec_backup) {
            row(R.string.backup_backup)
            row(R.string.backup_restore)
            row(R.string.migrate_row)
            row(R.string.backup_import_m3u)
            row(R.string.backup_import_csv)
            row(R.string.imports_from_spotify)
            row(R.string.imports_from_apple)
        }
    }

@Composable
internal fun BackupSections(scope: SettingsScope) {
    val screen = scope.screen
    val graph = screen.graph
    val context = LocalContext.current
    var restoreFrom by remember { mutableStateOf<Uri?>(null) }

    // a ZIP inside; the octet-stream type keeps the ".backup" name as it is
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> uri?.let { BackupRun.backup(context, graph, it) } }
    // an old Auralys backup picked here is offered for moving instead of restoring
    val restoreLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) AuralysMove.routeRestore(context, graph, uri) { restoreFrom = uri }
        }
    // ".backup" files have no type of their own: any file can be picked
    val moveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { AuralysMove.open(context, graph, it) } }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { ImportSession.startCsv(context, graph, it) } }
    val m3uLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { ImportSession.startM3u(context, graph, it) } }

    fun launch(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            // no app on the phone can pick files
            Msg.show(context, R.string.backup_no_picker)
        }
    }

    SettingsSection(R.string.settings_sec_backup) {
        ActionRow(R.string.backup_backup, icon = AuIcons.CloudUpload, enabled = BackupRun.work == BackupRun.Work.NONE) {
            launch { backupLauncher.launch(backupName()) }
        }
        ActionRow(R.string.backup_restore, icon = AuIcons.Restore, enabled = BackupRun.work == BackupRun.Work.NONE && !AuralysMove.busy) {
            launch { restoreLauncher.launch(arrayOf("application/octet-stream", "application/zip", "application/x-zip-compressed", "*/*")) }
        }
        ActionRow(R.string.migrate_row, icon = AuIcons.Database, enabled = BackupRun.work == BackupRun.Work.NONE && !AuralysMove.busy) {
            launch { moveLauncher.launch(arrayOf("*/*")) }
        }
        ActionRow(R.string.backup_import_m3u, icon = AuIcons.PlaylistAdd, enabled = !ImportSession.busy) {
            launch { m3uLauncher.launch(arrayOf("audio/x-mpegurl", "audio/mpegurl", "application/vnd.apple.mpegurl", "audio/*")) }
        }
        ActionRow(R.string.backup_import_csv, icon = AuIcons.PlaylistAdd, enabled = !ImportSession.busy) {
            launch { csvLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "application/csv", "text/plain")) }
        }
        com.auvalys.music.feature.imports.ImportLinkRows(null, screen.open)
    }

    restoreFrom?.let { uri ->
        // the old restore dialog: icon, "Pulihkan cadangan?", the account part between two dividers
        AuAlert(
            stringResource(R.string.backup_restore_title),
            stringResource(R.string.backup_restore_text),
            listOf(
                DialogAction(stringResource(R.string.look_cancel)) {},
                DialogAction(stringResource(R.string.backup_restore_confirm), main = true) { BackupRun.restore(context, graph, uri, screen.player) },
            ),
            onDismiss = { restoreFrom = null },
            icon = AuIcons.Restore,
        ) {
            val c = com.auvalys.music.ui.theme.Au.colors
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
            // backups of this app never carry the sign-in (DECISIONS 2), so there is never an account to keep
            Text(stringResource(R.string.backup_restore_no_account), style = com.auvalys.music.ui.theme.Au.type.small, color = c.muted, modifier = Modifier.padding(vertical = 12.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        }
    }

    when (BackupRun.work) {
        BackupRun.Work.NONE, BackupRun.Work.BACKUP -> {}
        BackupRun.Work.CHECKING -> ProgressDialog(stringResource(R.string.backup_checking), null, null)
        BackupRun.Work.RESTORING -> ProgressDialog(stringResource(R.string.backup_restoring), stringResource(R.string.backup_restoring_note), null)
    }

    ImportHost(graph)
    AuralysMoveHost(graph)
}
