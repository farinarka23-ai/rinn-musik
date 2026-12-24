package com.auvalys.music.feature.about

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.social.SocialClient
import com.auvalys.music.feature.social.SocialErrors
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.feature.social.SocialProblem
import androidx.core.content.FileProvider
import com.auvalys.music.ui.components.BarAction
import com.auvalys.music.ui.components.ContainedLoader
import com.auvalys.music.ui.components.GlassPillButton
import com.auvalys.music.ui.components.PushedTopBar
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.clickableWithLong
import com.auvalys.music.ui.components.topRoom
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.AuProgressAlert
import com.auvalys.music.ui.settings.ConfirmDialog
import com.auvalys.music.ui.settings.DialogAction
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuActionSheet
import com.auvalys.music.ui.theme.SheetAction
import com.auvalys.music.ui.theme.pressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

/** The admin calls of the crash reports (contract 1.3), through the identity's Bearer session like every server call. */
internal object CrashAdminApi {
    suspend fun page(graph: AppGraph, before: Long?, limit: Int = CrashAdminData.PAGE): CrashPage {
        val path = CrashAdminData.listPath(before, limit) ?: throw SocialException(SocialProblem.UNKNOWN_COPY)
        val answer = SocialClient.call(graph, "GET", path)
        return CrashAdminData.parse(answer.body) ?: throw SocialException(SocialProblem.SERVER, answer.status)
    }

    suspend fun delete(graph: AppGraph, id: Long) {
        SocialClient.call(graph, "DELETE", CrashAdminData.deletePath(id) ?: throw SocialException(SocialProblem.UNKNOWN_COPY))
    }

    /** The short message for a failed call. */
    fun message(e: SocialException): Int =
        when (e.problem) {
            SocialProblem.FORBIDDEN -> R.string.crash_admin_forbidden
            else -> SocialErrors.message(e.problem)
        }
}

/** The loaded list, kept while the admin screens are open (the detail screen reads its report from here). */
internal object CrashAdminStore {
    var items by mutableStateOf<List<CrashItem>?>(null)
    var next by mutableStateOf<Long?>(null)

    fun find(id: Long): CrashItem? = items?.firstOrNull { it.id == id }

    fun remove(id: Long) {
        items = items?.filter { it.id != id }
    }
}

/** "Laporan crash" (admins): the reports newest first with their count; a tap opens one. */
@Composable
internal fun CrashListScreen(scope: ScreenScope) {
    val graph = scope.graph
    val c = Au.colors
    val ui = rememberCoroutineScope()
    val me by SocialIdentity.state.collectAsState()
    var failed by remember { mutableStateOf<Int?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    var exportMenu by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var exported by remember { mutableIntStateOf(0) }
    var exportJob by remember { mutableStateOf<Job?>(null) }
    val context = LocalContext.current
    val items = CrashAdminStore.items
    // reads every page, writes the file and opens the share sheet; leaving the screen cancels it (the scope is the screen's)
    fun startExport(json: Boolean) {
        if (exporting) return
        exporting = true
        exported = 0
        exportJob =
            ui.launch {
                try {
                    when (val r = CrashExport.fetchAll({ before -> CrashAdminApi.page(graph, before, CrashExport.PAGE_SIZE) }, { exported = it })) {
                        is CrashFetch.Failed ->
                            Toasts.show(context.getString(if ((r.cause as? SocialException)?.problem == SocialProblem.FORBIDDEN) R.string.crash_admin_forbidden else R.string.crash_admin_export_failed))
                        is CrashFetch.Done ->
                            if (r.items.isEmpty()) {
                                Toasts.show(context.getString(R.string.crash_admin_empty))
                            } else if (!exportAndShare(context, r.items, json, r.partial)) {
                                Toasts.show(context.getString(R.string.crash_admin_export_failed))
                            }
                    }
                } finally {
                    exporting = false
                }
            }
    }
    LaunchedEffect(me?.admin) {
        if (me?.admin != true) return@LaunchedEffect
        try {
            val page = CrashAdminApi.page(graph, null)
            CrashAdminStore.items = page.items
            CrashAdminStore.next = page.next
            failed = null
        } catch (e: SocialException) {
            failed = CrashAdminApi.message(e)
        }
    }
    Box(Modifier.fillMaxSize().background(c.background)) {
        when {
            me?.admin != true -> CrashCenter(stringResource(R.string.crash_admin_forbidden))
            items == null && failed != null -> CrashCenter(stringResource(failed!!))
            items == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ContainedLoader() }
            items.isEmpty() -> CrashCenter(stringResource(R.string.crash_admin_empty))
            else ->
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topRoom() + 8.dp, bottom = scope.bottomPadding.calculateBottomPadding() + 16.dp)) {
                    items(items, key = { it.id }) { item ->
                        CrashRow(item) { scope.open(Route.Feature(CrashFeature.DETAIL, mapOf("id" to item.id.toString()))) }
                    }
                    val next = CrashAdminStore.next
                    if (next != null) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                                if (loadingMore) {
                                    ContainedLoader()
                                } else {
                                    GlassPillButton(stringResource(R.string.crash_admin_more)) {
                                        loadingMore = true
                                        ui.launch {
                                            try {
                                                val page = CrashAdminApi.page(graph, next)
                                                CrashAdminStore.items = CrashAdminData.merge(CrashAdminStore.items.orEmpty(), page)
                                                CrashAdminStore.next = page.next
                                            } catch (e: SocialException) {
                                                Toasts.show(graph.app.getString(CrashAdminApi.message(e)))
                                            } finally {
                                                loadingMore = false
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
        }
        PushedTopBar(stringResource(R.string.crash_admin_title), onBack = scope.back, scrim = { 1f }) {
            if (me?.admin == true) BarAction(AuIcons.Share, stringResource(R.string.crash_admin_export), tint = c.text) { if (!exporting) exportMenu = true }
        }
    }
    if (exportMenu) {
        AuActionSheet(
            stringResource(R.string.crash_admin_export),
            null,
            listOf(
                SheetAction(stringResource(R.string.crash_admin_export_txt)) { startExport(json = false) },
                SheetAction(stringResource(R.string.crash_admin_export_json)) { startExport(json = true) },
            ),
            onDismiss = { exportMenu = false },
        )
    }
    if (exporting) {
        AuProgressAlert(
            title = stringResource(R.string.crash_admin_export_preparing),
            progress = null,
            actions = listOf(DialogAction(stringResource(R.string.look_cancel), cancel = true) { exportJob?.cancel() }),
            onDismiss = {},
            detail = pluralStringResource(R.plurals.crash_admin_export_progress, exported, exported),
        )
    }
}

/**
 * Writes the export of [items] to `cacheDir/shared` (the folder the crash share uses; exports older than a day are
 * deleted first) and opens the system share sheet on it (ACTION_SEND with the file through the FileProvider). A text
 * export falls back to the plain text when the file route fails. False when nothing could be shared.
 */
private suspend fun exportAndShare(context: Context, items: List<CrashItem>, json: Boolean, partial: Boolean): Boolean {
    val now = System.currentTimeMillis()
    val file =
        withContext(Dispatchers.IO) {
            runCatching {
                val parts = if (json) CrashAdminData.exportJsonParts(items, now, partial) else CrashAdminData.exportTextParts(items, now, partial = partial)
                CrashExport.write(File(context.cacheDir, "shared"), CrashExport.fileName(now, json), parts, now)
            }.getOrNull()
        }
    fun chooser(send: Intent): Intent = Intent.createChooser(send, context.getString(R.string.look_crash_chooser)).also { if (context !is Activity) it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    val subject = context.getString(R.string.look_crash_subject)
    if (file != null) {
        val shared =
            runCatching {
                val uri = FileProvider.getUriForFile(context, LookFileProvider.authority(context), file)
                val send =
                    Intent(Intent.ACTION_SEND).setType(if (json) "application/json" else "text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                        .putExtra(Intent.EXTRA_SUBJECT, subject).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(chooser(send))
            }.isSuccess
        if (shared) return true
    }
    if (json) return false
    // the file route failed: the text itself (cut, so the share sheet is not given more than it can carry)
    return runCatching {
        val text = CrashAdminData.exportText(items, now, partial = partial).take(200_000)
        context.startActivity(chooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, subject)))
    }.isSuccess
}

@Composable
private fun CrashRow(item: CrashItem, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Column(
        Modifier
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .fillMaxWidth()
            .pressScale(interactions)
            .clip(RoundedCornerShape(16.dp))
            .background(c.surface)
            .clickableWithLong(interactions, onClick, null)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.name.ifEmpty { item.code.toString() }, style = Ts.rowTitleSmall, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(pluralStringResource(R.plurals.crash_admin_times, item.count, item.count), style = Ts.caption, color = c.accent)
        }
        val more = (item.devices.size - 1).coerceAtLeast(0)
        Text(item.device + if (more > 0) " +$more" else "", style = Ts.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        Text(relative(item.lastAt), style = Ts.caption, color = c.muted)
        Text(
            item.headline,
            style = Ts.caption.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp),
            color = c.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/** One report in full: its facts, the whole trace in a monospace box, "Salin" and "Hapus". */
@Composable
internal fun CrashDetailScreen(scope: ScreenScope) {
    val c = Au.colors
    val context = LocalContext.current
    val ui = rememberCoroutineScope()
    val id = scope.args["id"]?.toLongOrNull()
    val item = id?.let { CrashAdminStore.find(it) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(c.background)) {
        if (item == null) {
            CrashCenter(stringResource(R.string.crash_admin_gone))
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = topRoom() + 8.dp, bottom = scope.bottomPadding.calculateBottomPadding() + 16.dp, start = 20.dp, end = 20.dp),
            ) {
                Text(item.name.ifEmpty { item.code.toString() } + " (" + item.code + ")", style = Ts.section, color = c.text)
                Text(pluralStringResource(R.plurals.crash_admin_times, item.count, item.count), style = Ts.secondary, color = c.accent, modifier = Modifier.padding(top = 2.dp))
                Spacer(Modifier.height(12.dp))
                Fact(stringResource(R.string.crash_admin_devices), item.devices.ifEmpty { listOf(item.device + "|" + item.sdk) }.joinToString("\n") { CrashAdminData.deviceLine(it) })
                if (item.thread.isNotEmpty()) Fact(stringResource(R.string.crash_admin_thread), item.thread)
                Fact(stringResource(R.string.crash_admin_first), absolute(item.firstAt))
                Fact(stringResource(R.string.crash_admin_last), absolute(item.lastAt))
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface).horizontalScroll(rememberScrollState()).padding(12.dp)) {
                    Text(
                        CrashAdminData.wrapLines(item.trace),
                        style = Ts.caption.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp),
                        color = c.text,
                        softWrap = false,
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row {
                    GlassPillButton(stringResource(R.string.crash_admin_copy)) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Auvalys", CrashAdminData.copyText(item)))
                        Toasts.show(context.getString(R.string.crash_admin_copied))
                    }
                    Spacer(Modifier.width(8.dp))
                    GlassPillButton(stringResource(R.string.crash_admin_delete)) { if (!busy) confirm = true }
                }
            }
        }
        PushedTopBar(stringResource(R.string.crash_admin_title), onBack = scope.back, scrim = { 1f })
    }
    if (confirm && item != null) {
        ConfirmDialog(
            null,
            stringResource(R.string.crash_admin_delete_question),
            onConfirm = {
                busy = true
                ui.launch {
                    try {
                        CrashAdminApi.delete(scope.graph, item.id)
                        CrashAdminStore.remove(item.id)
                        Toasts.show(context.getString(R.string.crash_admin_deleted))
                        scope.back()
                    } catch (e: SocialException) {
                        Toasts.show(context.getString(CrashAdminApi.message(e)))
                    } finally {
                        busy = false
                    }
                }
            },
            onDismiss = { confirm = false },
            confirm = stringResource(R.string.crash_admin_delete),
            destructive = true,
        )
    }
}

@Composable
private fun Fact(label: String, value: String) {
    val c = Au.colors
    Row(Modifier.padding(vertical = 2.dp)) {
        Text(label, style = Ts.caption, color = c.muted, modifier = Modifier.width(72.dp))
        Text(value, style = Ts.caption, color = c.text, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun CrashCenter(text: String) {
    Text(text, style = Ts.body, color = Au.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 160.dp, start = 32.dp, end = 32.dp))
}

private fun relative(ms: Long): String = if (ms <= 0) "" else DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

private fun absolute(ms: Long): String = if (ms <= 0) "" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))
