package com.auvalys.music.feature.playback.alarm

import androidx.compose.foundation.border
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.components.AuSwitch
import com.auvalys.music.ui.settings.SettingsRow
import com.auvalys.music.ui.settings.InfoRow
import com.auvalys.music.ui.settings.DialogAction
import com.auvalys.music.ui.settings.AuAlert
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.ui.settings.ActionRow
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/** Music alarms (FEATURES 14.8): a playlist starts at a set time every day (or on chosen days). */
object Alarms {
    /** Reschedules every enabled alarm; called at app start. */
    fun onAppStart(context: Context, graph: AppGraph) {
        val app = context.applicationContext
        graph.scope.launch(Dispatchers.IO) { AlarmScheduler.scheduleAll(app) }
    }

    /** The "Alarm" group of the Sound and playback settings page. */
    @Composable
    fun SettingsGroup(scope: SettingsScope) {
        val context = LocalContext.current
        val graph = scope.screen.graph
        val io = rememberCoroutineScope()
        LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { AlarmStore.load(context) } } }
        val alarms by AlarmStore.alarms.collectAsState()
        val playlistsFlow = remember(graph) { graph.db.playlists().all() }
        val playlists by playlistsFlow.collectAsState(initial = emptyList())
        val titles = remember(playlists) { playlists.associate { it.id to it.title } }

        var editing by remember { mutableStateOf<MusicAlarm?>(null) }
        var canExact by remember { mutableStateOf(AlarmScheduler.canExact(context)) }
        var batteryOk by remember { mutableStateOf(AlarmScheduler.ignoresBatteryOptimizations(context)) }

        LifecycleResumeEffect(Unit) {
            val exactNow = AlarmScheduler.canExact(context)
            if (exactNow && !canExact) io.launch(Dispatchers.IO) { AlarmScheduler.scheduleAll(context) }
            canExact = exactNow
            batteryOk = AlarmScheduler.ignoresBatteryOptimizations(context)
            onPauseOrDispose {}
        }

        // the old Alarm group sat 16 dp under the sleep-timer card
        SettingsSection(stringResource(R.string.playback_alarm_group), top = 16.dp) {
            ActionRow(R.string.playback_alarm_add, icon = AuIcons.AddCircle) { editing = MusicAlarm() }
            if (alarms.isEmpty()) InfoRow(stringResource(R.string.playback_alarm_empty), icon = AuIcons.Moon)
            alarms.sortedBy { it.minutesOfDay }.forEach { a ->
                AlarmRow(
                    alarm = a,
                    playlistTitle = a.playlistId?.let { titles[it] },
                    playlistsKnown = playlists.isNotEmpty(),
                    onEdit = { editing = a },
                    onToggle = { on ->
                        io.launch(Dispatchers.IO) {
                            runCatching {
                                AlarmStore.setEnabled(context, a.id, on).firstOrNull { it.id == a.id }?.let { AlarmScheduler.schedule(context, it) }
                            }
                        }
                    },
                    // the old app deleted at once, without asking
                    onDelete = {
                        io.launch(Dispatchers.IO) {
                            runCatching {
                                AlarmScheduler.cancel(context, a.id)
                                AlarmStore.remove(context, a.id)
                            }
                        }
                    },
                )
            }
            if (Build.VERSION.SDK_INT >= 31 && !canExact) {
                ActionRow(R.string.playback_alarm_exact, icon = AuIcons.Warning) {
                    open(context, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
                }
            }
            if (!batteryOk) {
                ActionRow(R.string.playback_alarm_battery, subtitle = stringResource(R.string.playback_alarm_battery_desc), icon = AuIcons.Warning) {
                    open(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
        }

        editing?.let { a ->
            AlarmEditor(
                initial = a,
                isNew = alarms.none { it.id == a.id },
                others = alarms.filter { it.id != a.id },
                playlists = playlists,
                graph = graph,
                onDismiss = { editing = null },
                onSave = { saved ->
                    io.launch(Dispatchers.IO) {
                        runCatching {
                            AlarmStore.upsert(context, saved)
                            AlarmScheduler.schedule(context, saved)
                        }
                    }
                },
            )
        }
    }

    private fun open(context: Context, intent: Intent) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { Toast.makeText(context, R.string.playback_alarm_cannot_open, Toast.LENGTH_SHORT).show() }
        }
    }
}

@Composable
private fun locale(): Locale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()

private fun dayShort(isoDay: Int, locale: Locale): String = DayOfWeek.of(isoDay).getDisplayName(TextStyle.SHORT, locale)

/** "Berikutnya: Sen, 07:00" (short weekday in the phone language) or "Berikutnya: Tidak dijadwalkan". */
private fun nextText(context: Context, at: ZonedDateTime?, locale: Locale): String {
    if (at == null) return context.getString(R.string.playback_alarm_next, context.getString(R.string.playback_alarm_not_scheduled))
    val whenText = context.getString(R.string.playback_alarm_day_time, dayShort(at.dayOfWeek.value, locale), formatTime(at.hour, at.minute))
    return context.getString(R.string.playback_alarm_next, whenText)
}

@Composable
private fun AlarmRow(
    alarm: MusicAlarm,
    playlistTitle: String?,
    playlistsKnown: Boolean,
    onEdit: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val loc = locale()
    val name =
        when {
            alarm.playlistId == null -> stringResource(R.string.playback_alarm_choose_playlist)
            playlistTitle != null -> playlistTitle
            !playlistsKnown -> alarm.playlistTitle ?: stringResource(R.string.playback_alarm_choose_playlist)
            else -> stringResource(R.string.playback_alarm_choose_playlist)
        }
    val order = stringResource(if (alarm.random) R.string.playback_alarm_random else R.string.playback_alarm_in_order)
    val line1 = stringResource(R.string.playback_alarm_row_desc, name, order)
    val line2 = nextText(context, AlarmScheduler.nextTrigger(alarm), loc)
    val title = if (alarm.enabled) alarm.timeText else stringResource(R.string.playback_alarm_off_title, alarm.timeText)
    SettingsRow(
        title,
        subtitle = line1 + "\n" + line2,
        icon = AuIcons.Moon,
        onClick = onEdit,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AuSwitch(checked = alarm.enabled, onCheckedChange = onToggle)
                IconButton(onClick = onDelete) {
                    Icon(AuIcons.Trash, stringResource(R.string.playback_alarm_delete_a11y), tint = Au.colors.muted, modifier = Modifier.size(22.dp))
                }
            }
        },
    )
}

/** The old alarm editor: "Alarm aktif", a filled "Waktu: HH:mm" button, the playlist button, "Putar lagu acak". */
@Composable
private fun AlarmEditor(
    initial: MusicAlarm,
    isNew: Boolean,
    others: List<MusicAlarm>,
    playlists: List<PlaylistEntity>,
    graph: AppGraph,
    onDismiss: () -> Unit,
    onSave: (MusicAlarm) -> Unit,
) {
    val context = LocalContext.current
    var draft by remember(initial.id) { mutableStateOf(initial) }
    var pickTime by remember { mutableStateOf(false) }
    var pickPlaylist by remember { mutableStateOf(false) }
    val duplicate = others.any { it.hour == draft.hour && it.minute == draft.minute }
    val playlistName = draft.playlistId?.let { id -> playlists.firstOrNull { it.id == id }?.title ?: draft.playlistTitle }
    val c = Au.colors

    AuAlert(
        stringResource(if (isNew) R.string.playback_alarm_new else R.string.playback_alarm_edit),
        null,
        listOf(
            DialogAction(stringResource(R.string.playback_alarm_cancel)) {},
            // every old alarm rang every day: no day choice
            DialogAction(stringResource(R.string.playback_alarm_save), main = true, enabled = draft.playlistId != null && !duplicate) { onSave(draft.copy(days = emptySet())) },
        ),
        onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().clickable { draft = draft.copy(enabled = !draft.enabled) }, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.playback_alarm_enable), style = Au.type.body, color = c.text, modifier = Modifier.weight(1f))
                AuSwitch(checked = draft.enabled, onCheckedChange = { draft = draft.copy(enabled = it) })
            }
            Box(
                Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(8.dp)).background(c.accent).clickable { pickTime = true },
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.playback_alarm_time_button, draft.timeText), style = Au.type.button, color = c.onAccent) }
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
            val hasPlaylists = playlists.isNotEmpty()
            Box(
                Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(8.dp))
                    .border(1.dp, if (hasPlaylists) c.faint else c.faint.copy(alpha = 0.38f), RoundedCornerShape(8.dp))
                    .clickable {
                        if (hasPlaylists) pickPlaylist = true else Toast.makeText(context, R.string.playback_alarm_no_playlists, Toast.LENGTH_SHORT).show()
                    }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    playlistName ?: stringResource(R.string.playback_alarm_choose_playlist),
                    style = Au.type.button,
                    color = if (hasPlaylists) c.text else c.text.copy(alpha = 0.38f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(Modifier.fillMaxWidth().clickable { draft = draft.copy(random = !draft.random) }, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.playback_alarm_random_song), style = Au.type.body, color = c.text, modifier = Modifier.weight(1f))
                AuSwitch(checked = draft.random, onCheckedChange = { draft = draft.copy(random = it) })
            }
            if (duplicate) Text(stringResource(R.string.playback_alarm_same_time), style = Au.type.small, color = c.error)
        }
    }

    if (pickTime) {
        TimePickDialog(stringResource(R.string.playback_alarm_time), draft.minutesOfDay, onDismiss = { pickTime = false }) { m ->
            draft = draft.copy(hour = m / 60, minute = m % 60)
            pickTime = false
        }
    }
    if (pickPlaylist) {
        PlaylistPicker(
            playlists = playlists.sortedBy { it.title.lowercase() },
            selected = draft.playlistId,
            graph = graph,
            onDismiss = { pickPlaylist = false },
            onPick = { p ->
                draft = draft.copy(playlistId = p.id, playlistTitle = p.title)
                pickPlaylist = false
            },
        )
    }
}

/** "Playlist": rounded cards with the name and "N lagu", the chosen one tinted with a check; a tap picks and closes. */
@Composable
private fun PlaylistPicker(
    playlists: List<PlaylistEntity>,
    selected: String?,
    graph: AppGraph,
    onDismiss: () -> Unit,
    onPick: (PlaylistEntity) -> Unit,
) {
    val context = LocalContext.current
    val c = Au.colors
    val counts by produceState(emptyMap<String, Int>(), playlists) {
        value =
            withContext(Dispatchers.IO) {
                val dao = graph.db.playlists()
                playlists.associate { it.id to runCatching { dao.entries(it.id).size }.getOrDefault(0) }
            }
    }
    AuAlert(stringResource(R.string.playback_alarm_playlist), null, listOf(DialogAction(stringResource(R.string.playback_alarm_ok), main = true) {}), onDismiss) {
        if (playlists.isEmpty()) {
            Text(stringResource(R.string.playback_alarm_no_playlists), style = Au.type.body, color = c.muted)
        } else {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                playlists.forEach { p ->
                    val chosen = p.id == selected
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (chosen) c.accentSoft else c.surface).clickable { onPick(p) }.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(p.title, style = Au.type.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            counts[p.id]?.let { n -> Text(context.resources.getQuantityString(R.plurals.playback_alarm_songs, n, n), style = Au.type.small, color = c.muted) }
                        }
                        if (chosen) Icon(AuIcons.Check, null, tint = c.accent, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }
}
