package com.auvalys.music.feature.imports

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.shadow
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import com.auvalys.music.ui.theme.overlaySurface
import com.auvalys.music.R
import com.auvalys.music.feature.spotify.ConnectIcons
import com.auvalys.music.graph
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private sealed interface Stage {
    data object Idle : Stage

    data class Busy(val progress: ImportProgress) : Stage

    data class Done(val result: ImportResult) : Stage
}

internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** The "Import from Spotify / Apple Music" dialog (30.3). */
@Composable
fun ImportLinkDialog(service: ImportService, open: (Route) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val importer = remember { LinkImporter(graph) }
    val coroutines = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var stage by remember { mutableStateOf<Stage>(Stage.Idle) }
    var error by remember { mutableStateOf<Int?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val busy = stage is Stage.Busy
    val defaultName = stringResource(if (service == ImportService.SPOTIFY) R.string.imports_name_spotify else R.string.imports_name_apple)

    fun start() {
        if (text.isBlank() || busy) return
        if (!importer.recognises(service, text)) {
            error = R.string.imports_error_link
            return
        }
        error = null
        stage = Stage.Busy(ImportProgress.Reading)
        job =
            coroutines.launch {
                try {
                    val result =
                        importer.run(
                            service,
                            text,
                            defaultName,
                            onProgress = { p -> coroutines.launch { if (stage is Stage.Busy) stage = Stage.Busy(p) } },
                            readLong = { ref, progress ->
                                val activity = context.findActivity()
                                if (activity == null) null else LongPlaylistReader.read(activity, ref) { r, t -> coroutines.launch { progress(r, t) } }
                            },
                        )
                    stage = Stage.Done(result)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ImportProblem) {
                    stage = Stage.Idle
                    error =
                        when (e.kind) {
                            ImportProblem.Kind.NOT_RECOGNISED -> R.string.imports_error_link
                            ImportProblem.Kind.UNREADABLE -> R.string.imports_error_read
                            ImportProblem.Kind.EMPTY -> R.string.imports_error_empty
                            ImportProblem.Kind.NONE_FOUND -> R.string.imports_error_none
                            ImportProblem.Kind.SAVE_FAILED -> R.string.imports_error_save
                        }
                } catch (e: Exception) {
                    stage = Stage.Idle
                    error = R.string.imports_error_read
                }
            }
    }

    fun cancel() {
        if (busy) {
            job?.cancel()
            job = null
            stage = Stage.Idle
            Toast.makeText(context, R.string.imports_cancelled, Toast.LENGTH_SHORT).show()
        } else {
            onClose()
        }
    }

    // the iOS alert: the link glyph and the title, the stage below it, the buttons of the stage (side by side)
    val buttons: List<Pair<String, (() -> Unit)?>> =
        when (val st = stage) {
            Stage.Idle -> listOf(stringResource(R.string.imports_cancel) to ::cancel, stringResource(R.string.imports_import) to (if (text.isNotBlank()) ::start else null))
            is Stage.Busy -> listOf(stringResource(R.string.imports_cancel) to ::cancel)
            is Stage.Done ->
                listOf(
                    stringResource(R.string.imports_close) to onClose,
                    stringResource(R.string.imports_open_playlist) to {
                        onClose()
                        open(ImportsHooks.localPlaylistRoute(st.result.playlistId))
                    },
                )
        }
    com.auvalys.music.ui.theme.IosAlert(
        stringResource(if (service == ImportService.SPOTIFY) R.string.imports_from_spotify else R.string.imports_from_apple),
        null,
        buttons.mapIndexed { n, (label, action) ->
            com.auvalys.music.ui.theme.PopAction(label, preferred = n == 1, cancel = n == 0 && buttons.size > 1, enabled = action != null, closes = false) { action?.invoke() }
        },
        onDismiss = onClose,
        icon = com.auvalys.music.ui.icons.AuIcons.Link,
        dismissible = !busy,
        bodyPadded = false,
    ) {
        val c = Au.colors
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                    when (val s = stage) {
                        Stage.Idle -> {
                            Text(stringResource(R.string.imports_description), style = Au.type.small.copy(fontWeight = FontWeight.Normal), color = c.muted)
                            Spacer(Modifier.height(24.dp))
                            OutlinedTextField(
                                value = text,
                                onValueChange = {
                                    text = it
                                    error = null
                                },
                                label = { Text(stringResource(R.string.imports_link_hint)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { start() }),
                                colors =
                                    OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = c.text,
                                        unfocusedBorderColor = c.faint,
                                        focusedLabelColor = c.text,
                                        unfocusedLabelColor = c.muted,
                                        cursorColor = c.text,
                                        focusedTextColor = c.text,
                                        unfocusedTextColor = c.text,
                                    ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = {
                                    val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.primaryClip
                                    val pasted = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                                    if (pasted.isNullOrEmpty()) {
                                        Toast.makeText(context, R.string.imports_clipboard_empty, Toast.LENGTH_SHORT).show()
                                    } else {
                                        text = pasted
                                        error = null
                                    }
                                }) { Text(stringResource(R.string.imports_paste), style = Au.type.button, color = c.text) }
                            }
                            error?.let {
                                Text(stringResource(it), style = Au.type.small, color = Color(0xFFE5675C))
                                Spacer(Modifier.height(8.dp))
                            }
                            if (service == ImportService.SPOTIFY) {
                                Spacer(Modifier.height(8.dp))
                                Text(stringResource(R.string.imports_spotify_note), style = Au.type.caption.copy(fontFeatureSettings = null), color = c.muted)
                            }
                            Spacer(Modifier.height(20.dp))
                        }
                        is Stage.Busy -> {
                            val p = s.progress
                            val (line, fraction) =
                                when (p) {
                                    ImportProgress.Reading -> stringResource(R.string.imports_reading) to null
                                    is ImportProgress.ReadingWhole ->
                                        (
                                            if (p.total != null) stringResource(R.string.imports_reading_whole, p.read, p.total)
                                            else stringResource(R.string.imports_reading_whole_count, p.read)
                                        ) to p.total?.takeIf { it > 0 }?.let { p.read.toFloat() / it }
                                    is ImportProgress.Finding -> stringResource(R.string.imports_finding) to (if (p.total > 0) p.checked.toFloat() / p.total else 0f)
                                    ImportProgress.Saving -> stringResource(R.string.imports_saving) to null
                                }
                            Spacer(Modifier.height(10.dp))
                            Text(line, style = Au.type.small.copy(fontWeight = FontWeight.Normal), color = c.text)
                            Spacer(Modifier.height(12.dp))
                            if (fraction != null) {
                                LinearProgressIndicator(progress = { fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = c.accent, trackColor = c.surfaceHigh)
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = c.accent, trackColor = c.surfaceHigh)
                            }
                            if (p is ImportProgress.Finding) {
                                Spacer(Modifier.height(8.dp))
                                Text(stringResource(R.string.imports_found_checked, p.found, p.checked, p.total), style = Au.type.small, color = c.muted)
                            }
                            Spacer(Modifier.height(20.dp))
                        }
                        is Stage.Done -> {
                            Spacer(Modifier.height(10.dp))
                            DoneView(s.result)
                            Spacer(Modifier.height(20.dp))
                        }
                    }
                }
    }
}

/** A 1 px line, then the actions side by side in the middle of a 60 dp row (16 sp SemiBold; disabled ones grey). */
@Composable
private fun CentredButtons(buttons: List<Pair<String, (() -> Unit)?>>) {
    val c = Au.colors
    Box(Modifier.fillMaxWidth().height(1.dp / LocalDensity.current.density).background(c.text.copy(alpha = 0.14f)))
    Row(Modifier.fillMaxWidth().height(60.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        buttons.forEachIndexed { i, (label, action) ->
            if (i > 0) Spacer(Modifier.width(10.dp))
            Box(Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(50)).clickable(enabled = action != null) { action?.invoke() }.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(label, style = Au.type.item, color = if (action != null) c.text else c.faint, maxLines = 1)
            }
        }
    }
}

@Composable
private fun DoneView(r: ImportResult) {
    val context = LocalContext.current
    var details by remember { mutableStateOf(false) }
    Text(stringResource(R.string.imports_done_line, r.name, r.saved), style = Au.type.item, color = Au.colors.text)
    Spacer(Modifier.height(10.dp))
    if (r.missing.isEmpty()) {
        Text(stringResource(R.string.imports_all_found), style = Au.type.body, color = Au.colors.text)
    } else {
        Text(stringResource(R.string.imports_not_found, r.missing.size), style = Au.type.body, color = Au.colors.text)
        Spacer(Modifier.height(6.dp))
        Column(Modifier.fillMaxWidth().heightIn(max = 180.dp).clip(RoundedCornerShape(12.dp)).background(Au.colors.surfaceHigh).verticalScroll(rememberScrollState()).padding(10.dp)) {
            r.missing.take(30).forEach { Text(it, style = Au.type.small, color = Au.colors.muted) }
            if (r.missing.size > 30) Text(stringResource(R.string.imports_and_more, r.missing.size - 30), style = Au.type.small, color = Au.colors.faint)
        }
    }
    val declared = r.declared
    if (r.longReadFailure == null && declared != null && declared > r.read) {
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.imports_truncated, declared, r.read), style = Au.type.small, color = Au.colors.faint)
    }
    r.longReadFailure?.let { failure ->
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.imports_only_first, r.read), style = Au.type.small, color = Au.colors.text)
        Text(
            stringResource(R.string.imports_details),
            style = Au.type.label,
            color = Au.colors.accent,
            modifier = Modifier.padding(top = 4.dp).clickable { details = !details }.padding(vertical = 4.dp),
        )
        if (details) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Au.colors.surfaceHigh).padding(10.dp)) {
                SelectionContainer { Text(failure, style = Au.type.small.copy(fontFamily = FontFamily.Monospace), color = Au.colors.muted) }
                Text(
                    stringResource(R.string.imports_copy),
                    style = Au.type.label,
                    color = Au.colors.accent,
                    modifier = Modifier.padding(top = 6.dp).clickable {
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("Auvalys", failure))
                        Toast.makeText(context, R.string.imports_copied, Toast.LENGTH_SHORT).show()
                    }.padding(vertical = 4.dp),
                )
            }
        }
    }
}

