package com.auvalys.music.feature.backup

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.library.FilterChip
import com.auvalys.music.feature.playlists.ChooseTargetDialog
import com.auvalys.music.feature.playlists.LibDialog
import com.auvalys.music.feature.playlists.ProgressDialog
import com.auvalys.music.ui.theme.Au

/** Shows the dialogs of the running import ([ImportSession]). Put it once on the page that starts imports. */
@Composable
internal fun ImportHost(graph: AppGraph) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        onDispose {
            // steps that wait for the user cannot continue without this page
            val s = ImportSession.step
            if (s is ImportSession.Step.Mapping || s is ImportSession.Step.Choosing) ImportSession.cancel()
        }
    }
    when (val s = ImportSession.step) {
        ImportSession.Step.Idle -> {}
        ImportSession.Step.Reading -> ProgressDialog(stringResource(R.string.backup_reading), null, null)
        is ImportSession.Step.Mapping ->
            CsvMappingDialog(s.table, s.mapping, onCancel = { ImportSession.cancel() }) { m -> ImportSession.mappingChosen(context, graph, m) }
        is ImportSession.Step.Converting -> ProgressDialog(stringResource(R.string.backup_converting), null, s.progress, lines = s.lines)
        is ImportSession.Step.Choosing ->
            ChooseTargetDialog(
                graph = graph,
                includeLiked = true,
                note = stringResource(R.string.backup_import_found_rows, s.rows.size),
                onPick = { target -> ImportSession.targetChosen(context, graph, target) },
                onDismiss = { ImportSession.cancel() },
            )
        is ImportSession.Step.Resolving ->
            ProgressDialog(stringResource(R.string.backup_finding), s.current.ifBlank { null }, s.progress, onCancel = { ImportSession.cancel() })
    }
}

/**
 * "Map CSV columns": a preview of the first 5 rows with each column's role, the header checkbox and three column
 * selectors (artist, title, optional YouTube URL).
 */
@Composable
internal fun CsvMappingDialog(table: CsvTable, detected: CsvMapping, onCancel: () -> Unit, onContinue: (CsvMapping) -> Unit) {
    var artist by remember { mutableStateOf(detected.artist) }
    var title by remember { mutableStateOf(detected.title) }
    var url by remember { mutableStateOf(detected.url) }
    var header by remember { mutableStateOf(detected.header) }
    val cols = table.columns
    LibDialog(
        title = stringResource(R.string.backup_csv_map_title),
        onDismiss = onCancel,
        confirmText = stringResource(R.string.backup_continue),
        confirmEnabled = cols > 0,
        onConfirm = { onContinue(CsvMapping(artist, title, url, header)) },
        dismissText = stringResource(R.string.library_cancel),
        dismissable = false,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            // preview
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                for (c in 0 until cols) {
                    val role =
                        when (c) {
                            title -> stringResource(R.string.backup_role_title)
                            artist -> stringResource(R.string.backup_role_artist)
                            url -> stringResource(R.string.backup_role_url)
                            else -> stringResource(R.string.backup_csv_column, c + 1)
                        }
                    val tone =
                        when (c) {
                            title -> Au.colors.text
                            artist -> Au.colors.muted
                            url -> Au.colors.faint
                            else -> Au.colors.faint.copy(alpha = 0.6f)
                        }
                    Column(
                        Modifier
                            .width(120.dp)
                            .padding(end = 4.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .then(if (c == url) Modifier.border(1.dp, Au.colors.accent, RoundedCornerShape(6.dp)) else Modifier)
                            .background(Au.colors.surfaceHigh.copy(alpha = if (c == title || c == artist) 1f else 0.5f))
                            .padding(6.dp),
                    ) {
                        Text(role, style = Au.type.label, color = tone, maxLines = 1)
                        Spacer(Modifier.height(4.dp))
                        for (r in 0 until minOf(5, table.rows.size)) {
                            val text = table.cell(r, c).let { if (it.length > 18) it.take(18) + "…" else it }
                            Text(
                                text.ifEmpty { " " },
                                style = Au.type.small.copy(fontFamily = FontFamily.Monospace),
                                color = if (r == 0 && header) Au.colors.faint else tone,
                                fontWeight = if (r == 0 && header) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { header = !header }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(header, { header = it }, colors = CheckboxDefaults.colors(checkedColor = Au.colors.accent))
                Text(stringResource(R.string.backup_csv_header), style = Au.type.body, color = Au.colors.text)
            }
            ColumnPicker(stringResource(R.string.backup_csv_artist_col), cols, artist, allowNone = false) { artist = it ?: artist }
            ColumnPicker(stringResource(R.string.backup_csv_title_col), cols, title, allowNone = false) { title = it ?: title }
            ColumnPicker(stringResource(R.string.backup_csv_url_col), cols, url, allowNone = true) { url = it }
        }
    }
}

@Composable
private fun ColumnPicker(label: String, cols: Int, selected: Int?, allowNone: Boolean, onSelect: (Int?) -> Unit) {
    Text(label, style = Au.type.label, color = Au.colors.muted, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (allowNone) FilterChip(stringResource(R.string.backup_csv_none), selected == null) { onSelect(null) }
        for (c in 0 until cols) FilterChip(stringResource(R.string.backup_csv_column, c + 1), selected == c) { onSelect(c) }
    }
}

