package com.auvalys.music.feature.backup

import android.content.Context
import androidx.compose.runtime.Composable
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.SongEntity

/** Hooks of backup, restore and file imports, used by [com.auvalys.music.feature.library.LibraryFeature]; their rows are on "Data". */
object BackupModule {
    /**
     * Finishes or undoes a restore that was cut off (must run before anything opens the database), then writes the
     * settings of a restore that just finished (before any screen reads them).
     */
    fun onAppStart(context: Context, graph: AppGraph) {
        runCatching { Restorer.recoverIfInterrupted(context.applicationContext) }
        runCatching { Restorer.applyPendingSettings(context.applicationContext, graph) }
    }
}

/**
 * "Export playlist": CSV or M3U, saved to Documents/AuvalysExports or shared. [online] = the songs come from a
 * YouTube list (M3U then writes "#YTM:" lines).
 */
@Composable
fun ExportPlaylistDialog(graph: AppGraph, name: String, songs: List<SongEntity>, online: Boolean, onDismiss: () -> Unit) {
    ExportDialogImpl(graph, name, songs, online, onDismiss)
}
