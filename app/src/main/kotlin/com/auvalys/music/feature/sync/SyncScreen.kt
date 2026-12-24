package com.auvalys.music.feature.sync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.ui.components.PillButton
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.BackBar
import com.auvalys.music.ui.settings.ActionRow
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.launch
import java.io.File

private val ErrorText = Color(0xFFE8877A)

private sealed interface Mode {
    data object Home : Mode

    data object Scanning : Mode

    /**
     * Every code (a link, the scanner or the pasted text) is shown first with its addresses: nothing is sent before Start
     * is tapped (SEC-01). [fromLink] = it came from a link that opened this page, so Cancel closes the page.
     */
    data class Confirm(val code: SyncCode, val fromLink: Boolean) : Mode
}

/** The row that opens the PC sync, for the Backup and restore page. */
@Composable
fun SyncEntryRow(highlight: Int?, open: (Route) -> Unit) {
    ActionRow(title = R.string.sync_title, icon = SyncIcons.PhonePc, highlight = highlight) { open(Route.Feature(SyncFeature.SCREEN)) }
}

/** The sync as a full screen (Route.Feature("pc_sync")). */
@Composable
internal fun SyncFeatureScreen(scope: ScreenScope) {
    Box(Modifier.fillMaxSize()) {
        SyncFlow(
            graph = scope.graph,
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
            showTitle = true,
            topPadding = true,
            contentPadding = scope.bottomPadding,
            onDone = scope.back,
        )
        BackBar(scope.back)
    }
}

/**
 * The whole PC sync: steps, scanner, paste dialog, progress, result. The session lives as long as this composable;
 * leaving it ends the session. A code from a link, the scanner or the paste box is only shown for confirmation (with its addresses).
 */
@Composable
fun SyncFlow(
    graph: AppGraph,
    modifier: Modifier = Modifier,
    initialCode: String? = null,
    showTitle: Boolean = false,
    topPadding: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(),
    onDone: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember(graph) { SyncSession(graph, scope) }
    DisposableEffect(session) { onDispose { session.close() } }
    val state by session.state.collectAsState()
    var mode by remember { mutableStateOf<Mode>(Mode.Home) }
    var message by remember { mutableStateOf<Int?>(null) }
    var showPaste by remember { mutableStateOf(false) }

    LaunchedEffect(initialCode) {
        val code = initialCode ?: return@LaunchedEffect
        when (val r = SyncCodes.parse(code)) {
            is SyncCodeResult.Ok -> {
                message = null
                mode = Mode.Confirm(r.code, fromLink = true)
            }
            SyncCodeResult.WrongVersion -> message = R.string.sync_wrong_version
            SyncCodeResult.NotLocal -> message = R.string.sync_not_local
            SyncCodeResult.Invalid -> message = R.string.sync_not_a_code
        }
    }

    KeepScreenOn(state is SyncState.Running)
    BackHandler(enabled = state is SyncState.Idle && mode != Mode.Home) { mode = Mode.Home }

    val askCamera =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                message = null
                mode = Mode.Scanning
            } else {
                Toast.makeText(context, R.string.sync_camera_denied, Toast.LENGTH_LONG).show()
            }
        }

    fun scan() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            message = null
            mode = Mode.Scanning
        } else {
            askCamera.launch(Manifest.permission.CAMERA)
        }
    }

    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(top = if (topPadding) 48.dp else 0.dp),
    ) {
        if (showTitle) {
            Text(stringResource(R.string.sync_title), style = Au.type.display, color = Au.colors.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            when (val s = state) {
                SyncState.Idle ->
                    when (val m = mode) {
                        Mode.Home -> IdleContent(message, onScan = ::scan, onPaste = { showPaste = true })
                        Mode.Scanning ->
                            ScanContent(
                                onCode = { text ->
                                    when (val r = SyncCodes.parse(text)) {
                                        // the scanner only reads the code: the confirm page shows where it points before anything is sent
                                        is SyncCodeResult.Ok -> {
                                            message = null
                                            mode = Mode.Confirm(r.code, fromLink = false)
                                            true
                                        }
                                        SyncCodeResult.WrongVersion -> {
                                            mode = Mode.Home
                                            message = R.string.sync_wrong_version
                                            true
                                        }
                                        SyncCodeResult.NotLocal -> {
                                            mode = Mode.Home
                                            message = R.string.sync_not_local
                                            true
                                        }
                                        SyncCodeResult.Invalid -> false
                                    }
                                },
                                onCameraError = {
                                    mode = Mode.Home
                                    message = R.string.sync_camera_failed
                                },
                                onCancel = { mode = Mode.Home },
                            )
                        is Mode.Confirm ->
                            ConfirmContent(
                                m.code,
                                onStart = {
                                    mode = Mode.Home
                                    session.start(m.code)
                                },
                                onCancel = {
                                    if (onDone != null && m.fromLink) {
                                        onDone()
                                    } else {
                                        mode = Mode.Home
                                    }
                                },
                            )
                    }
                is SyncState.Running -> RunningContent(s, onCancel = session::cancel)
                is SyncState.Finished ->
                    FinishedContent(s, onDone = {
                        session.reset()
                        onDone?.invoke()
                    })
                is SyncState.Declined -> {
                    Card { Text(stringResource(R.string.sync_declined_text), style = Au.type.body, color = Au.colors.text) }
                    Spacer(Modifier.height(16.dp))
                    WideButton(stringResource(R.string.sync_done_button), filled = true) {
                        session.reset()
                        onDone?.invoke()
                    }
                }
                is SyncState.Failed -> FailedContent(s, onAgain = session::reset)
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (showPaste) {
        PasteDialog(
            onDismiss = { showPaste = false },
            onCode = { code ->
                showPaste = false
                message = null
                mode = Mode.Confirm(code, fromLink = false)
            },
        )
    }
}

@Composable
private fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(on) {
        if (on) view.keepScreenOn = true
        onDispose { if (on) view.keepScreenOn = false }
    }
}

@Composable
private fun IdleContent(message: Int?, onScan: () -> Unit, onPaste: () -> Unit) {
    val c = Au.colors
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface).padding(16.dp)) {
        listOf(R.string.sync_step_1, R.string.sync_step_2, R.string.sync_step_3).forEachIndexed { i, step ->
            if (i > 0) Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.Top) {
                Text((i + 1).toString(), style = Au.type.body.copy(fontWeight = FontWeight.SemiBold), color = c.accent)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(step), style = Au.type.body, color = c.text, modifier = Modifier.weight(1f))
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    WideButton(stringResource(R.string.sync_scan), filled = true, onClick = onScan)
    Spacer(Modifier.height(16.dp))
    WideButton(stringResource(R.string.sync_paste), filled = false, onClick = onPaste)
    if (message != null) {
        Spacer(Modifier.height(14.dp))
        Text(stringResource(message), style = Au.type.body, color = ErrorText)
    }
}

/** The old full-width buttons: filled in ink, or outlined. */
@Composable
private fun WideButton(text: String, filled: Boolean, onClick: () -> Unit) {
    val c = Au.colors
    Box(
        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(26.dp))
            .then(if (filled) Modifier.background(c.accent) else Modifier.border(1.dp, c.faint, RoundedCornerShape(26.dp)))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Au.type.button, color = if (filled) c.onAccent else c.text) }
}

@Composable
private fun ScanContent(onCode: (String) -> Boolean, onCameraError: () -> Unit, onCancel: () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onCancel,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
            QrScanner(
                // anything that is not a sync code is ignored and the scanner keeps looking
                onResult = { text -> onCode(text) },
                onCameraError = onCameraError,
                modifier = Modifier.fillMaxSize(),
            )
            // viewfinder
            Box(
                Modifier.align(Alignment.Center).size(260.dp).border(2.dp, androidx.compose.ui.graphics.Color.White, RoundedCornerShape(16.dp)),
            )
            Text(
                stringResource(R.string.sync_scan_prompt),
                style = Au.type.body,
                color = androidx.compose.ui.graphics.Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 24.dp, vertical = 64.dp),
            )
        }
    }
}

@Composable
private fun ConfirmContent(code: SyncCode, onStart: () -> Unit, onCancel: () -> Unit) {
    Icon(SyncIcons.PhonePc, null, tint = Au.colors.accent, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp).size(44.dp))
    Text(stringResource(R.string.sync_confirm_title, code.pcName), style = Au.type.title, color = Au.colors.text)
    Spacer(Modifier.height(8.dp))
    // where the code points: the name is only what the code says, the addresses are what is connected to
    Text(stringResource(R.string.sync_confirm_hosts, code.hosts.joinToString(", ")), style = Au.type.body, color = Au.colors.text)
    Spacer(Modifier.height(8.dp))
    Text(stringResource(R.string.sync_confirm_text), style = Au.type.body, color = Au.colors.muted)
    Spacer(Modifier.height(18.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton(stringResource(R.string.sync_start), onClick = onStart)
        PillButton(stringResource(R.string.sync_cancel), filled = false, onClick = onCancel)
    }
}

@Composable
private fun RunningContent(state: SyncState.Running, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = Au.colors.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(20.dp))
        val text =
            when (state.step) {
                SyncStep.CONNECTING -> stringResource(R.string.sync_step_connecting, state.pcName)
                SyncStep.CONTACTING -> stringResource(R.string.sync_step_contacting, state.pcName)
                SyncStep.READING -> stringResource(R.string.sync_step_reading)
                SyncStep.SENDING -> stringResource(R.string.sync_step_sending)
                SyncStep.WAITING -> stringResource(R.string.sync_step_waiting)
                SyncStep.BACKUP -> stringResource(R.string.sync_step_backup)
                SyncStep.MERGING -> stringResource(R.string.sync_step_merging)
                SyncStep.FINISHING -> stringResource(R.string.sync_step_finishing)
            }
        Text(text, style = Au.type.item, color = Au.colors.text, textAlign = TextAlign.Center)
        if (state.step.cancellable) {
            Spacer(Modifier.height(24.dp))
            PillButton(stringResource(R.string.sync_cancel), filled = false, onClick = onCancel)
        }
    }
}

@Composable
private fun FinishedContent(state: SyncState.Finished, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val save =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri != null) {
                scope.launch {
                    val ok = SafetyBackups.copyTo(context, state.backup, uri)
                    Toast.makeText(context, if (ok) R.string.sync_backup_saved else R.string.sync_backup_save_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    val s = state.summary
    val bullets =
        if (s.nothingNew) {
            emptyList()
        } else {
            buildList {
                if (s.playlistsCreated > 0) add(pluralStringResource(R.plurals.sync_line_playlists_new, s.playlistsCreated, s.playlistsCreated))
                if (s.playlistsExtended > 0) add(pluralStringResource(R.plurals.sync_line_playlists_extended, s.playlistsExtended, s.playlistsExtended, s.playlistSongsAdded))
                if (s.likedAdded > 0) add(pluralStringResource(R.plurals.sync_line_liked, s.likedAdded, s.likedAdded))
                if (s.savedAdded > 0) add(pluralStringResource(R.plurals.sync_line_saved, s.savedAdded, s.savedAdded))
                if (s.savedSkipped > 0) add(pluralStringResource(R.plurals.sync_line_saved_skipped, s.savedSkipped, s.savedSkipped))
                if (s.eventsAdded > 0) add(pluralStringResource(R.plurals.sync_line_plays, s.eventsAdded, s.eventsAdded))
                if (s.searchesAdded > 0) add(pluralStringResource(R.plurals.sync_line_searches, s.searchesAdded, s.searchesAdded))
                if (s.songsAdded > 0) add(pluralStringResource(R.plurals.sync_line_songs, s.songsAdded, s.songsAdded))
                if (s.missingInfo > 0) add(pluralStringResource(R.plurals.sync_line_missing, s.missingInfo, s.missingInfo))
            }
        }
    Text(stringResource(R.string.sync_done_title), style = Au.type.title, color = Au.colors.text, modifier = Modifier.padding(top = 8.dp))
    Spacer(Modifier.height(6.dp))
    Text(stringResource(R.string.sync_done_with, state.pcName), style = Au.type.body, color = Au.colors.muted)
    Spacer(Modifier.height(14.dp))
    if (bullets.isEmpty()) {
        Text(stringResource(R.string.sync_no_new_data), style = Au.type.body, color = Au.colors.text)
    } else {
        Bullets(bullets)
    }
    Spacer(Modifier.height(16.dp))
    Card {
        Text(stringResource(R.string.sync_backup_where, state.backup.name), style = Au.type.small, color = Au.colors.muted)
        Spacer(Modifier.height(12.dp))
        WideButton(stringResource(R.string.sync_backup_save_copy), filled = false) { runCatching { save.launch(state.backup.name) } }
    }
    Spacer(Modifier.height(16.dp))
    WideButton(stringResource(R.string.sync_done_button), filled = true, onClick = onDone)
}

@Composable
private fun FailedContent(state: SyncState.Failed, onAgain: () -> Unit) {
    val reason =
        when (state.reason) {
            SyncFailure.CONNECT -> stringResource(R.string.sync_fail_connect)
            SyncFailure.CLOSED -> stringResource(R.string.sync_fail_closed)
            SyncFailure.TIMEOUT -> stringResource(R.string.sync_fail_timeout)
            SyncFailure.VERSION -> stringResource(R.string.sync_wrong_version)
            SyncFailure.PC_ERROR -> state.pcMessage?.let { stringResource(R.string.sync_fail_pc, it) } ?: stringResource(R.string.sync_fail_pc_unknown)
            SyncFailure.UNEXPECTED -> stringResource(R.string.sync_fail_unexpected)
            SyncFailure.PHONE -> stringResource(R.string.sync_fail_phone)
            SyncFailure.BACKUP -> stringResource(R.string.sync_fail_backup)
            SyncFailure.LOST -> stringResource(R.string.sync_fail_lost)
        }
    val checklist =
        if (state.reason == SyncFailure.CONNECT) {
            listOf(R.string.sync_check_wifi, R.string.sync_check_window, R.string.sync_check_firewall, R.string.sync_check_vpn).map { stringResource(it) }
        } else {
            emptyList()
        }
    ResultMessage(stringResource(R.string.sync_failed_title), listOf(reason), checklist, stringResource(R.string.sync_again), onAgain)
}

@Composable
private fun ResultMessage(title: String, lines: List<String>, bullets: List<String>, button: String, onButton: () -> Unit) {
    Card {
        Text(title, style = Au.type.title, color = Au.colors.text)
        val text = (lines + bullets).joinToString(" ")
        Spacer(Modifier.height(8.dp))
        Text(text, style = Au.type.body, color = Au.colors.muted)
    }
    Spacer(Modifier.height(16.dp))
    WideButton(button, filled = true, onClick = onButton)
}

/** A rounded surface card of the sync page. */
@Composable
private fun Card(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Au.colors.surface).padding(16.dp), content = content)
}

@Composable
private fun Bullets(lines: List<String>) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Au.colors.surface).padding(horizontal = 16.dp, vertical = 12.dp)) {
        lines.forEach { line ->
            Row(Modifier.padding(vertical = 4.dp)) {
                Text("•", style = Au.type.body, color = Au.colors.accent, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(10.dp))
                Text(line, style = Au.type.body, color = Au.colors.text)
            }
        }
    }
}

@Composable
private fun PasteDialog(onDismiss: () -> Unit, onCode: (SyncCode) -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    fun submit() {
        when (val r = SyncCodes.parse(text)) {
            is SyncCodeResult.Ok -> onCode(r.code)
            SyncCodeResult.WrongVersion -> error = R.string.sync_wrong_version
            SyncCodeResult.NotLocal -> error = R.string.sync_not_local
            SyncCodeResult.Invalid -> error = R.string.sync_not_a_code
        }
    }
    // an iOS alert with the code field and "Tempel dari papan klip" under it
    com.auvalys.music.ui.settings.AuAlert(
        stringResource(R.string.sync_paste_title),
        null,
        listOf(
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.sync_cancel), cancel = true) {},
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.sync_start), main = true, enabled = text.isNotBlank(), closes = false) { submit() },
        ),
        onDismiss,
    ) {
        com.auvalys.music.ui.settings.AuTextField(
            text,
            {
                text = it
                error = null
            },
            hint = stringResource(R.string.sync_paste_hint),
            keyboard = KeyboardOptions(imeAction = ImeAction.Done),
        )
        TextButton(onClick = {
            val clip = readClipboard(context)
            if (clip.isNullOrBlank()) {
                Toast.makeText(context, R.string.sync_clipboard_empty, Toast.LENGTH_SHORT).show()
            } else {
                text = clip.trim()
                error = null
            }
        }) { Text(stringResource(R.string.sync_paste_from_clipboard), color = Au.colors.accent) }
        error?.let { Text(stringResource(it), style = Au.type.small, color = ErrorText) }
    }
}

private fun readClipboard(context: Context): String? =
    runCatching {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount == 0) null else clip.getItemAt(0).coerceToText(context)?.toString()
    }.getOrNull()

/** Where safety backups live (for other screens that want to list them). */
internal fun safetyBackupFolder(context: Context): File = SafetyBackups.folder(context)
