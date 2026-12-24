package com.auvalys.music.feature.backup

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.playlists.ProgressDialog
import com.auvalys.music.ui.components.AuSheet
import com.auvalys.music.ui.components.AuSwitch
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuDialog
import com.auvalys.music.ui.theme.DialogButton
import com.auvalys.music.ui.theme.IosPop
import com.auvalys.music.ui.theme.hairlineDp
import com.auvalys.music.ui.theme.popPress
import com.auvalys.music.ui.theme.pressScale

/** Shows the steps of the running "Pindahkan dari Auralys" ([AuralysMove]). Put it once on the page that starts it. */
@Composable
internal fun AuralysMoveHost(graph: AppGraph) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        onDispose {
            // the summary waits for the user and cannot stay without this page; reading and moving go on
            if (AuralysMove.step is AuralysMove.Step.Ready) AuralysMove.close()
        }
    }
    when (val s = AuralysMove.step) {
        AuralysMove.Step.Idle -> {}
        AuralysMove.Step.Checking -> ProgressDialog(stringResource(R.string.backup_checking), null, null)
        AuralysMove.Step.Reading -> ProgressDialog(stringResource(R.string.migrate_reading), null, null, onCancel = { AuralysMove.close() })
        is AuralysMove.Step.Ready ->
            MoveSheet(
                s,
                onToggle = { g, on -> AuralysMove.setChoice(g, on) },
                onMove = { AuralysMove.start(context, graph) },
                onDismiss = { AuralysMove.close() },
            )
        is AuralysMove.Step.Running ->
            ProgressDialog(stringResource(R.string.migrate_running), stringResource(stepLabel(s.step)), s.progress, onCancel = { AuralysMove.close() })
        is AuralysMove.Step.Done -> MoveResult(s.result, onRedownload = { AuralysMove.redownload(context, graph) }, onClose = { AuralysMove.close() })
    }
}

/**
 * The iOS sheet with what the backup holds: one grouped list, a row per kind of data with its count and a switch (all
 * on; groups moved from this backup before start off), then the "Pindahkan" button.
 */
@Composable
private fun MoveSheet(s: AuralysMove.Step.Ready, onToggle: (MigrateGroup, Boolean) -> Unit, onMove: () -> Unit, onDismiss: () -> Unit) {
    val c = Au.colors
    val groups = MigrateGroup.entries.filter { s.summary.count(it) > 0 }
    AuSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 20.dp)) {
            Text(stringResource(R.string.migrate_row), style = Au.type.title, color = c.text, modifier = Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.migrate_found), style = Au.type.caption, color = c.muted, modifier = Modifier.padding(start = 32.dp, end = 32.dp, bottom = 6.dp))
            Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.sheetGroup)) {
                val line = IosPop.hairline(c.dark)
                val px = hairlineDp()
                groups.forEachIndexed { i, g ->
                    if (i > 0) Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(px).background(line))
                    GroupRow(groupLabel(g, s.summary), g in s.choices) { onToggle(g, it) }
                }
            }
            if (s.movedBefore.isNotEmpty()) {
                Text(stringResource(R.string.migrate_moved_before), style = Au.type.small, color = c.muted, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp))
            }
            Spacer(Modifier.height(20.dp))
            MoveButton(stringResource(R.string.migrate_start), enabled = s.choices.isNotEmpty(), onClick = onMove)
        }
    }
}

@Composable
private fun GroupRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .popPress(interactions)
            .clickable(interactions, null, role = Role.Switch) { onChange(!on) }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Au.type.body, color = Au.colors.text, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        AuSwitch(on, onChange)
    }
}

/** The sheet's one action: a wide filled button. */
@Composable
private fun MoveButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(50.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .pressScale(interactions)
            .clip(shape)
            .background(c.accent)
            .clickable(interactions, null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Au.type.button.copy(fontSize = 17.sp), color = c.onAccent)
    }
}

/** "Selesai": what was moved, and the re-download offer when the old app had downloaded songs. */
@Composable
private fun MoveResult(r: MigrateResult, onRedownload: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val again = r.redownload.size
    val buttons =
        buildList {
            if (again > 0) add(DialogButton(pluralStringResource(R.plurals.migrate_redownload, again, again), main = true, onClick = onRedownload))
            add(DialogButton(stringResource(R.string.library_close), main = again == 0, cancel = again > 0) {})
        }
    val note: (@Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit)? =
        if (again > 0) {
            {
                Text(
                    stringResource(R.string.migrate_files_note),
                    style = Au.type.small,
                    color = Au.colors.muted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                )
            }
        } else {
            null
        }
    AuDialog(title = stringResource(R.string.migrate_done_title), message = resultText(context, r), buttons = buttons, onDismiss = onClose, content = note)
}

/** "23 playlist, 512 lagu disukai dan 1200 riwayat putar dipindahkan." */
internal fun resultText(context: Context, r: MigrateResult): String {
    val res = context.resources
    fun n(id: Int, count: Int) = res.getQuantityString(id, count, count)
    val parts =
        buildList {
            if (r.playlists > 0) add(n(R.plurals.migrate_n_playlists, r.playlists))
            if (r.liked > 0) add(n(R.plurals.migrate_n_liked, r.liked))
            if (r.library > 0) add(n(R.plurals.migrate_n_library, r.library))
            if (r.plays > 0) add(n(R.plurals.migrate_n_history, r.plays))
            if (r.albums > 0) add(n(R.plurals.migrate_r_albums, r.albums))
            if (r.artists > 0) add(n(R.plurals.migrate_r_artists, r.artists))
            if (r.podcasts > 0) add(n(R.plurals.migrate_r_podcasts, r.podcasts))
            if (r.lyrics > 0) add(n(R.plurals.migrate_n_lyrics, r.lyrics))
            if (r.searches > 0) add(n(R.plurals.migrate_n_searches, r.searches))
            if (r.recognized > 0) add(n(R.plurals.migrate_n_recognized, r.recognized))
        }
    if (parts.isEmpty()) return context.getString(R.string.migrate_nothing_new)
    val list = if (parts.size == 1) parts[0] else context.getString(R.string.migrate_list_and, parts.dropLast(1).joinToString(", "), parts.last())
    return context.getString(R.string.migrate_done_text, list)
}

@Composable
private fun groupLabel(g: MigrateGroup, s: OldSummary): String {
    val n = s.count(g)
    val id =
        when (g) {
            MigrateGroup.PLAYLISTS -> R.plurals.migrate_n_playlists
            MigrateGroup.LIKED -> R.plurals.migrate_n_liked
            MigrateGroup.LIBRARY -> R.plurals.migrate_n_library
            MigrateGroup.HISTORY -> R.plurals.migrate_n_history
            MigrateGroup.SAVED -> if (s.podcasts > 0) R.plurals.migrate_n_saved_podcasts else R.plurals.migrate_n_saved
            MigrateGroup.LYRICS -> R.plurals.migrate_n_lyrics
            MigrateGroup.SEARCHES -> R.plurals.migrate_n_searches
            MigrateGroup.RECOGNIZED -> R.plurals.migrate_n_recognized
        }
    return pluralStringResource(id, n, n)
}

private fun stepLabel(step: MigrateStep): Int =
    when (step) {
        MigrateStep.PREPARING -> R.string.migrate_step_preparing
        MigrateStep.SONGS -> R.string.migrate_step_songs
        MigrateStep.PLAYLISTS -> R.string.migrate_step_playlists
        MigrateStep.SAVED -> R.string.migrate_step_saved
        MigrateStep.HISTORY -> R.string.migrate_step_history
        MigrateStep.LYRICS -> R.string.migrate_step_lyrics
        MigrateStep.SEARCHES -> R.string.migrate_step_searches
        MigrateStep.RECOGNIZED -> R.string.migrate_step_recognized
    }
