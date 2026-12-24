package com.auvalys.music.feature.playback.sleep

import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.components.AuSwitch
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.scale
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.border
import androidx.compose.animation.togetherWith
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.core.spring
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.feature.playback.PlaybackPrefs
import com.auvalys.music.feature.playback.alarm.TimePickDialog
import com.auvalys.music.graph
import com.auvalys.music.ui.theme.Au
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

/** A time window in minutes after midnight. [start] > [end] runs across midnight; [start] == [end] is empty. */
@Serializable
data class SleepWindow(val start: Int = DEFAULT_START, val end: Int = DEFAULT_END) {
    val text: String get() = "${hhmm(start)} - ${hhmm(end)}"

    companion object {
        const val DEFAULT_START = 22 * 60
        const val DEFAULT_END = 6 * 60
    }
}

@Serializable
enum class SleepScheduleMode { DAILY, WEEKDAYS_WEEKENDS, CUSTOM }

/**
 * When the automatic sleep timer may start (FEATURES 14.7), stored as JSON in [PlaybackPrefs.SleepSchedule].
 * Days are ISO numbers (1 = Monday ... 7 = Sunday). An unsaved schedule is the shown default: daily, 22:00-06:00.
 */
@Serializable
data class SleepSchedule(
    val mode: SleepScheduleMode = SleepScheduleMode.DAILY,
    val daily: SleepWindow = SleepWindow(),
    val weekdays: SleepWindow = SleepWindow(),
    val weekends: SleepWindow = SleepWindow(),
    val customDays: Set<Int> = setOf(1, 2, 3, 4, 5),
    /** Window per custom day; a day without an entry uses the default window. */
    val custom: Map<Int, SleepWindow> = emptyMap(),
    /** "Senin hingga Jumat" switched on (weekdays / weekend mode). */
    val weekdaysOn: Boolean = true,
    /** "Sabtu hingga Minggu" switched on (weekdays / weekend mode). */
    val weekendsOn: Boolean = true,
) {
    /** Whether [isoDay] may start the timer, and with which window. */
    fun windowFor(isoDay: Int): SleepWindow? =
        when (mode) {
            SleepScheduleMode.DAILY -> daily
            SleepScheduleMode.WEEKDAYS_WEEKENDS -> if (isoDay >= 6) weekends.takeIf { weekendsOn } else weekdays.takeIf { weekdaysOn }
            SleepScheduleMode.CUSTOM -> if (isoDay in customDays) custom[isoDay] ?: SleepWindow() else null
        }

    /**
     * True when [now] is strictly inside an allowed day's window. A window across midnight belongs to the day it
     * starts: 01:00 on Tuesday is inside Monday's 22:00-06:00 window (when Monday is allowed).
     */
    fun isActive(now: LocalDateTime): Boolean {
        val t = now.hour * 3600 + now.minute * 60 + now.second
        val today = now.dayOfWeek.value
        windowFor(today)?.let { w ->
            val s = w.start * 60
            val e = w.end * 60
            if (s < e && t > s && t < e) return true
            if (s > e && t > s) return true
        }
        val yesterday = if (today == 1) 7 else today - 1
        windowFor(yesterday)?.let { w ->
            val s = w.start * 60
            val e = w.end * 60
            if (s > e && t < e) return true
        }
        return false
    }

    fun toJson(): String = json.encodeToString(serializer(), this)

    /** One line for the settings row, e.g. "Setiap hari, 22:00 - 06:00". */
    fun summary(context: Context): String {
        val loc = context.resources.configuration.locales.get(0) ?: Locale.getDefault()
        return when (mode) {
            SleepScheduleMode.DAILY -> context.getString(R.string.playback_sleep_schedule_summary, context.getString(R.string.playback_sleep_schedule_daily), daily.text)
            SleepScheduleMode.WEEKDAYS_WEEKENDS ->
                context.getString(R.string.playback_sleep_schedule_summary_week, weekdays.text, weekends.text)
            SleepScheduleMode.CUSTOM ->
                if (customDays.isEmpty()) {
                    context.getString(R.string.playback_sleep_schedule_no_days)
                } else {
                    customDays.sorted().joinToString(", ") { d -> "${dayShort(d, loc)} ${(custom[d] ?: SleepWindow()).text}" }
                }
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** The stored schedule; a missing or broken value gives the default (daily, 22:00-06:00). */
        fun parse(json: String?): SleepSchedule {
            if (json.isNullOrBlank()) return SleepSchedule()
            return runCatching { this.json.decodeFromString(serializer(), json) }.getOrDefault(SleepSchedule())
        }
    }
}

private fun hhmm(minutes: Int): String = String.format(Locale.ROOT, "%02d:%02d", (minutes / 60) % 24, minutes % 60)

private fun dayShort(isoDay: Int, locale: Locale): String = DayOfWeek.of(isoDay).getDisplayName(TextStyle.SHORT, locale)

/** Which window a time picker is editing. */
private sealed interface WindowTarget {
    data object Daily : WindowTarget

    data object Weekdays : WindowTarget

    data object Weekends : WindowTarget

    data class Custom(val day: Int) : WindowTarget
}

/**
 * The "Ulangi" dialog of the automatic sleep timer (spec settings.md 4.1.A): the heading "Timer tidur", a three-part
 * segmented button "Setiap hari | Hari kerja / Akhir pekan | Kustom", outlined cards with on/off switches per part or day
 * and filled "Waktu mulai" / "Waktu selesai" buttons, then "Batal" and a filled "OK".
 */
@Composable
fun SleepScheduleDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val stored by prefs.state(PlaybackPrefs.SleepSchedule)
    var draft by remember { mutableStateOf(SleepSchedule.parse(stored)) }
    var editing by remember { mutableStateOf<Pair<WindowTarget, Boolean>?>(null) } // target, true = start
    val loc = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
    val c = Au.colors

    fun windowOf(t: WindowTarget): SleepWindow =
        when (t) {
            WindowTarget.Daily -> draft.daily
            WindowTarget.Weekdays -> draft.weekdays
            WindowTarget.Weekends -> draft.weekends
            is WindowTarget.Custom -> draft.custom[t.day] ?: SleepWindow()
        }

    fun setWindow(t: WindowTarget, w: SleepWindow) {
        draft =
            when (t) {
                WindowTarget.Daily -> draft.copy(daily = w)
                WindowTarget.Weekdays -> draft.copy(weekdays = w)
                WindowTarget.Weekends -> draft.copy(weekends = w)
                is WindowTarget.Custom -> draft.copy(custom = draft.custom + (t.day to w))
            }
    }

    // an iOS alert: the iOS segmented control for the mode, the parts of the mode, then "Batal" / "OK"
    com.auvalys.music.ui.theme.IosAlert(
        stringResource(R.string.playback_sleep_title),
        null,
        listOf(
            com.auvalys.music.ui.theme.PopAction(stringResource(R.string.playback_sleep_schedule_cancel), cancel = true) {},
            com.auvalys.music.ui.theme.PopAction(stringResource(R.string.playback_ok), preferred = true) {
                // saving with both weekday parts off falls back to "every day"
                val save = if (draft.mode == SleepScheduleMode.WEEKDAYS_WEEKENDS && !draft.weekdaysOn && !draft.weekendsOn) draft.copy(mode = SleepScheduleMode.DAILY) else draft
                prefs.put(PlaybackPrefs.SleepSchedule, save.toJson())
            },
        ),
        onDismiss,
    ) {
        run {
            Segmented(
                listOf(
                    stringResource(R.string.playback_sleep_schedule_daily),
                    stringResource(R.string.playback_sleep_schedule_week),
                    stringResource(R.string.playback_sleep_schedule_custom),
                ),
                draft.mode.ordinal,
            ) { i ->
                val mode = SleepScheduleMode.entries[i]
                draft =
                    if (mode == SleepScheduleMode.WEEKDAYS_WEEKENDS && !draft.weekdaysOn && !draft.weekendsOn) draft.copy(mode = mode, weekdaysOn = true)
                    else draft.copy(mode = mode)
            }
            Spacer(Modifier.height(14.dp))
            Column {
                AnimatedContent(draft.mode, transitionSpec = { (fadeIn() + expandVertically(spring(0.75f, 500f))) togetherWith (fadeOut() + shrinkVertically()) }, label = "mode") { mode ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, c.line, RoundedCornerShape(12.dp)).padding(12.dp)) {
                        when (mode) {
                            SleepScheduleMode.DAILY -> TimeButtons(draft.daily, { editing = WindowTarget.Daily to true }, { editing = WindowTarget.Daily to false })
                            SleepScheduleMode.WEEKDAYS_WEEKENDS -> {
                                PartRow(stringResource(R.string.playback_sleep_schedule_weekdays), draft.weekdaysOn, { draft = draft.copy(weekdaysOn = it) }) {
                                    TimeButtons(draft.weekdays, { editing = WindowTarget.Weekdays to true }, { editing = WindowTarget.Weekdays to false })
                                }
                                Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(1.dp).background(c.line))
                                PartRow(stringResource(R.string.playback_sleep_schedule_weekends), draft.weekendsOn, { draft = draft.copy(weekendsOn = it) }) {
                                    TimeButtons(draft.weekends, { editing = WindowTarget.Weekends to true }, { editing = WindowTarget.Weekends to false })
                                }
                            }
                            SleepScheduleMode.CUSTOM ->
                                for (d in 1..7) {
                                    if (d > 1) Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(1.dp).background(c.line))
                                    val t = WindowTarget.Custom(d)
                                    val name = DayOfWeek.of(d).getDisplayName(TextStyle.FULL, loc).replaceFirstChar { it.titlecase(loc) }
                                    PartRow(name, d in draft.customDays, { on -> draft = draft.copy(customDays = if (on) draft.customDays + d else draft.customDays - d) }) {
                                        TimeButtons(windowOf(t), { editing = t to true }, { editing = t to false })
                                    }
                                }
                        }
                    }
                }
            }
        }
    }

    editing?.let { (target, isStart) ->
        val w = windowOf(target)
        TimePickDialog(
            title = stringResource(if (isStart) R.string.playback_sleep_schedule_start else R.string.playback_sleep_schedule_end),
            initialMinutes = if (isStart) w.start else w.end,
            onDismiss = { editing = null },
        ) { m ->
            setWindow(target, if (isStart) w.copy(start = m) else w.copy(end = m))
            editing = null
        }
    }
}

/** The mode picker: the iOS segmented control. */
@Composable
private fun Segmented(labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
    com.auvalys.music.ui.components.AuSegmented(labels.indices.toList(), selected, onPick) { labels[it] }
}

/** A part with its own small switch; its time buttons open under it while it is on. */
@Composable
private fun PartRow(label: String, on: Boolean, onChange: (Boolean) -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Au.type.body, color = Au.colors.text, modifier = Modifier.weight(1f))
            Box(Modifier.scale(0.85f)) { AuSwitch(checked = on, onCheckedChange = onChange) }
        }
        AnimatedVisibility(on, enter = fadeIn() + expandVertically(spring(0.75f, 500f)), exit = fadeOut() + shrinkVertically()) {
            Box(Modifier.padding(top = 6.dp, bottom = 4.dp)) { content() }
        }
    }
}

/** Two side-by-side filled buttons "Waktu mulai" / "Waktu selesai" with the time under the small label. */
@Composable
private fun TimeButtons(window: SleepWindow, onStart: () -> Unit, onEnd: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TimeButton(stringResource(R.string.playback_sleep_schedule_start), hhmm(window.start), Modifier.weight(1f), onStart)
        TimeButton(stringResource(R.string.playback_sleep_schedule_end), hhmm(window.end), Modifier.weight(1f), onEnd)
    }
}

@Composable
private fun TimeButton(label: String, value: String, modifier: Modifier, onClick: () -> Unit) {
    val c = Au.colors
    Column(
        modifier.clip(RoundedCornerShape(8.dp)).background(c.accent).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, style = Au.type.caption, color = c.onAccent.copy(alpha = 0.8f))
        Text(value, style = Au.type.button, color = c.onAccent)
    }
}
