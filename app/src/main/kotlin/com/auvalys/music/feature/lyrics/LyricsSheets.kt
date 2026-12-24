package com.auvalys.music.feature.lyrics

import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import com.auvalys.music.R
import com.auvalys.music.feature.lyrics.translate.LyricsTranslation
import com.auvalys.music.feature.lyrics.translate.TranslationError
import com.auvalys.music.feature.lyrics.translate.TranslationEvent
import com.auvalys.music.graph
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.lyrics.Rank
import com.auvalys.engine.lyrics.Rated
import com.auvalys.engine.lyrics.Rating
import com.auvalys.engine.lyrics.RejectReason
import com.auvalys.engine.lyrics.SongQuery
import com.auvalys.engine.lyrics.SourceAnswer
import com.auvalys.engine.lyrics.SourceId
import com.auvalys.engine.lyrics.SourceNames
import com.auvalys.engine.lyrics.SyncKind
import com.auvalys.engine.lyrics.canServe
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/** A translation running or just finished, shown as a pill in the lyrics header. */
object TranslationStatus {
    enum class Kind { RUNNING, DONE, FAILED }

    class Status(val songId: String, val kind: Kind, val lines: List<String?>?)

    var current: Status? by mutableStateOf(null)
}

/** "not shifted" / "0,3 s earlier" / "1,25 s later" (+ = lyrics earlier; one decimal, two when needed). */
@Composable
internal fun offsetLabel(ms: Long): String {
    if (ms == 0L) return stringResource(R.string.lyrics_timing_none)
    val a = abs(ms)
    val text = if (a % 100 == 0L) String.format(Locale.getDefault(), "%.1f", a / 1000.0) else String.format(Locale.getDefault(), "%.2f", a / 1000.0)
    return stringResource(if (ms > 0) R.string.lyrics_timing_earlier else R.string.lyrics_timing_later, text)
}

// ---- lyrics menu (16.6) ----------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyricsMenu(
    item: MediaItem,
    lyrics: SongLyrics,
    offsetMs: Long,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onSearch: () -> Unit,
    onSource: () -> Unit,
    onTiming: () -> Unit,
) {
    val context = LocalContext.current
    val graph = context.graph
    val repo = remember { LyricsRepository.get(graph) }
    val prefs = graph.prefs
    val scope = rememberCoroutineScope()
    // the iOS menu of the lyrics "more" button: four small actions, then the switches as check-mark rows
    com.auvalys.music.ui.theme.AuPopupMenu(onDismiss = onDismiss) {
        com.auvalys.music.ui.theme.AuMenuPalette(
            listOf(
                com.auvalys.music.ui.theme.PaletteItem(LyricsIcons.Edit, stringResource(R.string.lyrics_edit)) {
                    onDismiss()
                    onEdit()
                },
                com.auvalys.music.ui.theme.PaletteItem(LyricsIcons.Refresh, stringResource(R.string.lyrics_refetch)) {
                    onDismiss()
                    graph.scope.launch {
                        val msg = repo.manualLookup(item, LyricsRepository.Mode.REFETCH)
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { toast(context, msg) }
                    }
                },
                com.auvalys.music.ui.theme.PaletteItem(LyricsIcons.Search, stringResource(R.string.lyrics_search)) {
                    onDismiss()
                    onSearch()
                },
                com.auvalys.music.ui.theme.PaletteItem(LyricsIcons.Copy, stringResource(R.string.lyrics_copy)) {
                    copyText(context, lyrics.doc.plainText())
                    onDismiss()
                },
            ),
            columns = 4,
        )
        if (LyricsTranslation.ready(graph)) {
            val target = LyricsTranslation.target(graph)
            val has = lyrics.translation != null && lyrics.translationLang == target.language && lyrics.translationMode == target.mode
            val running = TranslationStatus.current?.let { it.songId == lyrics.songId && it.kind == TranslationStatus.Kind.RUNNING } == true
            MenuSwitch(LyricsIcons.Translate, stringResource(R.string.lyrics_translate_switch), null, has || running) { on ->
                if (on) {
                    startTranslation(context, lyrics)
                } else {
                    scope.launch { repo.setTranslation(lyrics.songId, null, null, null) }
                    TranslationStatus.current = null
                }
            }
        }
        val agents by prefs.state(LyricsPrefs.AgentPositions)
        MenuSwitch(LyricsIcons.Person, stringResource(R.string.lyrics_agent_positions), null, agents) { prefs.put(LyricsPrefs.AgentPositions, it) }
        val dots by prefs.state(LyricsPrefs.IntervalDots)
        MenuSwitch(LyricsIcons.Dots, stringResource(R.string.lyrics_interval_dots), null, dots) { prefs.put(LyricsPrefs.IntervalDots, it) }
        MenuSwitch(LyricsIcons.Roman, stringResource(R.string.lyrics_romanize_track), null, lyrics.romanize) { on ->
            scope.launch { repo.setRomanize(lyrics.songId, on) }
        }
        com.auvalys.music.ui.theme.MenuSectionBreak()
        MenuRow(LyricsIcons.Synced, stringResource(R.string.lyrics_source), sourceName(lyrics.source) ?: stringResource(R.string.lyrics_manual)) {
            onDismiss()
            onSource()
        }
        MenuRow(LyricsIcons.Timing, stringResource(R.string.lyrics_timing), offsetLabel(offsetMs)) {
            onDismiss()
            onTiming()
        }
    }
}

/** Starts the translation in the app's scope (it goes on when the menu closes) and reports it in the header. */
internal fun startTranslation(context: Context, lyrics: SongLyrics) {
    val graph = context.graph
    TranslationStatus.current = TranslationStatus.Status(lyrics.songId, TranslationStatus.Kind.RUNNING, null)
    graph.scope.launch {
        try {
            LyricsTranslation.translate(graph, lyrics).collect { e ->
                when (e) {
                    is TranslationEvent.Partial -> TranslationStatus.current = TranslationStatus.Status(lyrics.songId, TranslationStatus.Kind.RUNNING, e.lines)
                    is TranslationEvent.Done -> TranslationStatus.current = TranslationStatus.Status(lyrics.songId, TranslationStatus.Kind.DONE, e.lines)
                    is TranslationEvent.Failed -> {
                        TranslationStatus.current = TranslationStatus.Status(lyrics.songId, TranslationStatus.Kind.FAILED, null)
                        val res =
                            when (e.error) {
                                TranslationError.KEY_REQUIRED -> R.string.lyrics_translate_key_required
                                TranslationError.NO_LYRICS, TranslationError.EMPTY -> R.string.lyrics_translate_no_lyrics
                                TranslationError.UNREACHABLE -> R.string.lyrics_translate_unreachable
                                TranslationError.LANGUAGE_REQUIRED -> R.string.lyrics_translate_language_required
                                else -> R.string.lyrics_translate_failed
                            }
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { Toast.makeText(context, res, Toast.LENGTH_SHORT).show() }
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("AuvalysLyrics", "translation failed", e)
            TranslationStatus.current = TranslationStatus.Status(lyrics.songId, TranslationStatus.Kind.FAILED, null)
        }
    }
}

internal fun copyText(context: Context, text: String) {
    try {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("lyrics", text))
        Toast.makeText(context, R.string.lyrics_copied, Toast.LENGTH_SHORT).show()
    } catch (_: RuntimeException) {
    }
}

/** A row of the lyrics menu: the iOS menu row (label and grey value, icon at the end). */
@Composable
private fun MenuRow(icon: ImageVector, title: String, subtitle: String?, onClick: () -> Unit) {
    com.auvalys.music.ui.theme.AuMenuItem(title, onClick = onClick, icon = icon, subtitle = subtitle)
}

/** An on/off row of the lyrics menu: a check mark in front when on (exposed as a check box), the icon at the end. */
@Composable
private fun MenuSwitch(icon: ImageVector, title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    com.auvalys.music.ui.theme.AuMenuItem(title, onClick = { onChange(!checked) }, icon = icon, subtitle = subtitle, checked = checked, radio = false)
}

// ---- timing bar (16.7) -----------------------------------------------------------------------------------------------

/**
 * The timing bar (7D.12), over the bottom of the lyric area: a 24 dp surface-high card with 12 dp side margins and
 * 16 x 12 dp padding; "Waktu lirik" with its value and the Atur ulang / Selesai pills on top, four equal step buttons
 * (« 0,5  ‹ 0,1  0,1 ›  0,5 », 44 dp, 14 dp corners, ink 8 %), "Lebih awal" / "Lebih lambat" under them and the hint.
 */
@Composable
internal fun TimingBar(offsetMs: Long, ink: Color, onChange: (Long) -> Unit, onDone: () -> Unit) {
    fun step(d: Long) = onChange((offsetMs + d).coerceIn(-15_000, 15_000))
    val c = Au.colors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(c.surfaceHigh)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.lyrics_timing), style = Au.type.button, color = c.muted)
                Text(offsetLabel(offsetMs), style = Au.type.item.copy(fontWeight = FontWeight.Bold), color = ink)
            }
            if (offsetMs != 0L) {
                TimingPill(stringResource(R.string.lyrics_reset), strong = false, ink = ink) { onChange(0) }
                Spacer(Modifier.width(8.dp))
            }
            TimingPill(stringResource(R.string.lyrics_done), strong = true, ink = ink, onClick = onDone)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StepButton("\u00AB " + decimal(0.5), ink, Modifier.weight(1f)) { step(500) }
            StepButton("\u2039 " + decimal(0.1), ink, Modifier.weight(1f)) { step(100) }
            StepButton(decimal(0.1) + " \u203A", ink, Modifier.weight(1f)) { step(-100) }
            StepButton(decimal(0.5) + " \u00BB", ink, Modifier.weight(1f)) { step(-500) }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.lyrics_earlier), style = Au.type.chip, color = c.muted, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.lyrics_later), style = Au.type.chip, color = c.muted)
        }
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.lyrics_timing_hint), style = Au.type.caption, color = c.muted)
    }
}

/** A timing pill: min 36 dp, 14 dp sides, ink 8 % (strong: ink with the page colour). */
@Composable
private fun TimingPill(text: String, strong: Boolean, ink: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(50))
            .background(if (strong) ink else ink.copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Au.type.button, color = if (strong) Au.colors.background else ink)
    }
}

@Composable
private fun StepButton(text: String, ink: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(ink.copy(alpha = 0.08f)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Au.type.button, color = ink, maxLines = 1)
    }
}
private fun decimal(v: Double): String = String.format(Locale.getDefault(), "%.1f", v)

// ---- source picker (16.5) --------------------------------------------------------------------------------------------

private sealed interface RowState {
    data object Idle : RowState

    data object Asking : RowState

    data object Unreachable : RowState

    data class Answered(val answer: SourceAnswer, val best: Rated?) : RowState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SourcePicker(item: MediaItem, lyrics: SongLyrics?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val repo = remember { LyricsRepository.get(graph) }
    val scope = rememberCoroutineScope()
    val song by produceState<SongQuery?>(null, item.mediaId) { value = repo.query(item) }
    val settings = remember { LyricsPrefs.finderSettings(graph.prefs) }
    val states = remember { mutableStateMapOf<SourceId, RowState>() }
    val pick by remember(item.mediaId) { repo.observePick(item.mediaId) }.collectAsState(initial = null)
    val previous by remember(item.mediaId) { repo.observePrevious(item.mediaId) }.collectAsState(initial = null)
    var autoBusy by remember { mutableStateOf(false) }

    fun ask(s: SongQuery, id: SourceId, applyWhenUsable: Boolean) {
        states[id] = RowState.Asking
        scope.launch {
            val a = repo.finder.ask(s, id, timeoutMs = 9_000, reuse = !applyWhenUsable || states[id] !is RowState.Unreachable)
            if (a is SourceAnswer.Unreachable) {
                states[id] = RowState.Unreachable
                if (applyWhenUsable) Toast.makeText(context, R.string.lyrics_offline, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val best = Rating.best(s, a)
            states[id] = RowState.Answered(a, best)
            if (applyWhenUsable && best != null && best.rank.usable) {
                repo.applyPicked(item.mediaId, best)
                onDismiss()
            }
        }
    }

    // ask every enabled source that has not answered yet, in the background
    LaunchedEffect(song) {
        val s = song ?: return@LaunchedEffect
        val known = repo.finder.knownAnswers(s)
        for (id in settings.order) {
            val k = known[id]
            if (k != null) {
                states[id] = RowState.Answered(k, Rating.best(s, k))
                continue
            }
            if (!id.canServe(s) || !repo.finder.has(id)) continue
            if (id in settings.enabled || id.alwaysOn) ask(s, id, applyWhenUsable = false) else states.putIfAbsent(id, RowState.Idle)
        }
    }

    com.auvalys.music.ui.theme.AuMenuSheet(onDismiss = onDismiss, scrollable = false) {
        val meta = item.mediaMetadata
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text(stringResource(R.string.lyrics_source), style = Au.type.title, color = Au.colors.text)
            Text(
                stringResource(R.string.lyrics_song_line, meta.title?.toString().orEmpty(), meta.artist?.toString().orEmpty()),
                style = Au.type.small,
                color = Au.colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp)) {
            item {
                val now = lyrics?.let { sourceName(it.source) }
                PickerRow(
                    title = stringResource(R.string.lyrics_auto),
                    subtitle = if (now != null) stringResource(R.string.lyrics_auto_now, now) else stringResource(R.string.lyrics_auto_best),
                    selected = pick == null,
                    dimmed = false,
                    busy = autoBusy,
                ) {
                    if (autoBusy) return@PickerRow
                    autoBusy = true
                    scope.launch {
                        val msg = repo.manualLookup(item, LyricsRepository.Mode.AUTOMATIC_PICK)
                        autoBusy = false
                        if (msg == LookupMessage.DONE || msg == LookupMessage.NOTHING_BETTER) onDismiss() else toast(context, msg)
                    }
                }
            }
            previous?.let { p ->
                item {
                    val kind = com.auvalys.engine.lyrics.LrcFormat.parse(p.text).kind
                    PickerRow(stringResource(R.string.lyrics_previous), kindLabel(kind), selected = pick == SourceNames.PREVIOUS, dimmed = false, busy = false) {
                        scope.launch {
                            repo.restorePrevious(item.mediaId)
                            onDismiss()
                        }
                    }
                }
            }
            items(settings.order, key = { it.key }) { id ->
                val s = song
                val state = states[id] ?: RowState.Idle
                val forDevice = s != null && !id.canServe(s)
                val inUse = lyrics != null && lyrics.source == id.key && pick != SourceNames.PREVIOUS
                val best = (state as? RowState.Answered)?.best
                val otherVersion = best != null && best.rank == Rank.REJECTED && best.reason == RejectReason.OTHER_VERSION
                val usable = best != null && best.rank.usable
                val subtitle =
                    when {
                        forDevice -> stringResource(R.string.lyrics_state_no_device)
                        state == RowState.Asking -> stringResource(R.string.lyrics_state_searching)
                        state == RowState.Idle || state == RowState.Unreachable -> stringResource(R.string.lyrics_state_tap)
                        otherVersion -> stringResource(R.string.lyrics_state_other_version)
                        usable -> kindLabel(best!!.doc.kind)
                        else -> stringResource(R.string.lyrics_state_none)
                    }
                PickerRow(
                    title = sourceLabel(id),
                    subtitle = subtitle,
                    selected = inUse,
                    dimmed = forDevice || (state is RowState.Answered && !usable && !otherVersion),
                    busy = state == RowState.Asking,
                    trailing =
                        if (otherVersion) {
                            {
                                Pill(stringResource(R.string.lyrics_use_anyway), Au.colors.text, filled = false) {
                                    scope.launch {
                                        repo.applyPicked(item.mediaId, best!!)
                                        onDismiss()
                                    }
                                }
                            }
                        } else {
                            null
                        },
                ) {
                    if (s == null || forDevice) return@PickerRow
                    when {
                        usable -> scope.launch {
                            repo.applyPicked(item.mediaId, best!!)
                            onDismiss()
                        }
                        state == RowState.Idle || state == RowState.Unreachable -> ask(s, id, applyWhenUsable = true)
                        else -> {}
                    }
                }
            }
        }
    }
}

@Composable
private fun kindLabel(kind: SyncKind): String =
    stringResource(
        when (kind) {
            SyncKind.WORD -> R.string.lyrics_state_word
            SyncKind.LINE -> R.string.lyrics_state_line
            SyncKind.NONE -> R.string.lyrics_state_plain
        },
    )

@Composable
private fun PickerRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    dimmed: Boolean,
    busy: Boolean,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 11.dp).alpha(if (dimmed) 0.45f else 1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Au.type.item.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium), color = Au.colors.text)
            if (subtitle != null) Text(subtitle, style = Au.type.small, color = Au.colors.muted)
        }
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Au.colors.muted)
        trailing?.invoke()
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Icon(LyricsIcons.Check, null, tint = Au.colors.accent, modifier = Modifier.size(20.dp))
        }
    }
}

// ---- search (16.6) ---------------------------------------------------------------------------------------------------

@Composable
internal fun SearchLyricsDialog(item: MediaItem, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val repo = remember { LyricsRepository.get(graph) }
    val scope = rememberCoroutineScope()
    val meta = item.mediaMetadata
    var title by remember { mutableStateOf(meta.title?.toString().orEmpty()) }
    var artist by remember { mutableStateOf(meta.artist?.toString().orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Rated>?>(null) }
    val online by repo.online.collectAsState()

    fun search() {
        busy = true
        scope.launch {
            val base = repo.query(item)
            val q = base.copy(title = title.trim(), artists = artist.split(", ").map { it.trim() }.filter { it.isNotEmpty() })
            results =
                try {
                    repo.finder.search(q, LyricsPrefs.finderSettings(graph.prefs))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            busy = false
        }
    }
    com.auvalys.music.ui.theme.IosAlert(
        stringResource(R.string.lyrics_search_title),
        if (!online) stringResource(R.string.lyrics_search_offline) else null,
        listOf(
            com.auvalys.music.ui.theme.PopAction(stringResource(R.string.lyrics_search), preferred = true, enabled = !busy && title.isNotBlank(), closes = false) { search() },
            com.auvalys.music.ui.theme.PopAction(stringResource(R.string.lyrics_search_online), closes = false) { webSearch(context, "$artist $title lyrics") },
            com.auvalys.music.ui.theme.PopAction(stringResource(R.string.lyrics_cancel), cancel = true) {},
        ),
        onDismiss,
    ) {
        Field(title, { title = it }, stringResource(R.string.lyrics_field_title))
        Spacer(Modifier.height(8.dp))
        Field(artist, { artist = it }, stringResource(R.string.lyrics_field_artist))
        if (busy) {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp, color = Au.colors.accent)
            }
        }
        val list = results
        if (list != null && !busy) {
            if (list.isEmpty()) {
                Text(stringResource(R.string.lyrics_search_none), style = Au.type.body, color = Au.colors.muted, modifier = Modifier.padding(vertical = 12.dp))
            } else {
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(list) { r ->
                        SearchResult(r) {
                            scope.launch {
                                repo.saveHandMade(item.mediaId, r.candidate.text, r.source.key)
                                Toast.makeText(context, R.string.lyrics_updated, Toast.LENGTH_SHORT).show()
                                onDismiss()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResult(r: Rated, onClick: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(Au.colors.surfaceHigh).clickable(onClick = onClick).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(sourceLabel(r.source), style = Au.type.label, color = Au.colors.accent)
            if (r.doc.synced) {
                Spacer(Modifier.width(6.dp))
                Icon(LyricsIcons.Synced, null, tint = Au.colors.muted, modifier = Modifier.size(14.dp))
            }
            val extra = listOfNotNull(r.candidate.title, r.candidate.artist, r.candidate.note).joinToString(" · ")
            if (extra.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                Text(extra, style = Au.type.small, color = Au.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
            Icon(
                if (open) LyricsIcons.ChevronUp else LyricsIcons.ChevronDown,
                null,
                tint = Au.colors.muted,
                modifier = Modifier.size(20.dp).clip(RoundedCornerShape(50)).clickable { open = !open },
            )
        }
        val lines = r.doc.lines.filter { !it.background && it.text.isNotBlank() }.map { it.text }
        Text(
            lines.take(if (open) 40 else 2).joinToString("\n"),
            style = Au.type.body,
            color = Au.colors.text,
            maxLines = if (open) 40 else 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String) {
    com.auvalys.music.ui.settings.AuTextField(value, onChange, label = label)
}

private fun webSearch(context: Context, query: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: RuntimeException) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(query))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: RuntimeException) {
        }
    }
}

// ---- edit (16.6) -----------------------------------------------------------------------------------------------------

@Composable
internal fun EditLyricsDialog(lyrics: SongLyrics, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { LyricsRepository.get(context.graph) }
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(lyrics.text) }
    com.auvalys.music.ui.theme.IosAlert(
        stringResource(R.string.lyrics_edit_title),
        null,
        listOf(
            com.auvalys.music.ui.theme.PopAction(stringResource(R.string.lyrics_cancel), cancel = true) {},
            com.auvalys.music.ui.theme.PopAction(stringResource(R.string.lyrics_save), preferred = true, closes = false) {
                scope.launch {
                    val source = if (SourceId.ofKey(lyrics.source) != null) lyrics.source else SourceNames.MANUAL
                    repo.saveHandMade(lyrics.songId, text.trim(), source)
                    onDismiss()
                }
            },
        ),
        onDismiss,
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 420.dp),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Au.colors.text),
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Au.colors.accent, unfocusedBorderColor = Au.colors.line, cursorColor = Au.colors.accent),
        )
    }
}

/** The classic offset sheet (16.7 fallback): a number field and a slider, for screens without the timing bar. */
@Composable
internal fun OffsetDialog(offsetMs: Long, onChange: (Long) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(offsetMs.toFloat().coerceIn(-3000f, 3000f)) }
    com.auvalys.music.ui.settings.AuAlert(
        stringResource(R.string.lyrics_timing_ms),
        null,
        listOf(
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.lyrics_done), main = true) { onChange(value.toLong()) },
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.lyrics_reset), closes = false) { value = 0f },
        ),
        onDismiss,
    ) {
        Text(offsetLabel(value.toLong()), color = Au.colors.text, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
        com.auvalys.music.ui.components.AuSlider(value, { value = it }, valueRange = -3000f..3000f, steps = 59)
    }
}
