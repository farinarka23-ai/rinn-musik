package com.auvalys.music.feature.playback

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.feature.sound.SoundPrefs
import com.auvalys.music.feature.sound.SoundStyle
import com.auvalys.music.graph
import com.auvalys.music.playback.PlaybackHub
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.theme.Au
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Dialogs the player's buttons open. Screens call [Host] once (the full player); the actions in
 * [PlaybackFeature] and [com.auvalys.music.feature.sound.SoundFeature] only flip [open].
 */
object PlaybackDialogs {
    enum class Kind { SLEEP, TEMPO, STYLE }

    var open: Kind? by mutableStateOf(null)

    private var host: Any? by mutableStateOf(null)

    /**
     * Shows the open dialog. Safe to place in several screens: only the first host on screen draws it (the sleep
     * timer button hosts one too, so the dialogs work wherever the player shows its buttons).
     */
    @Composable
    fun Host(player: PlayerConnection) {
        val me = remember { Any() }
        androidx.compose.runtime.DisposableEffect(me) {
            if (host == null) host = me
            onDispose { if (host === me) host = null }
        }
        if (host !== me) return
        when (open) {
            Kind.SLEEP -> SleepTimerDialog(player) { open = null }
            Kind.TEMPO -> TempoDialog(player) { open = null }
            Kind.STYLE -> SoundStyleDialog(player) { open = null }
            null -> {}
        }
    }
}

/**
 * The quick sleep timer dialog (FEATURES 14.7): 5-120 minutes in 5-minute steps from the saved default, "Set as
 * default", "End of song" (starts at once), Reset, Cancel and OK.
 */
@Composable
fun SleepTimerDialog(player: PlayerConnection, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val saved by prefs.state(PlaybackPrefs.SleepDefaultMinutes)
    var minutes by remember { mutableIntStateOf(prefs.now(PlaybackPrefs.SleepDefaultMinutes).coerceIn(5, 120)) }
    val c = Au.colors
    // the app's own dialog: centred title and minutes, the slider, two centred stacked buttons, then
    // "Atur ulang" (far left in Datar), "Batal" and OK
    com.auvalys.music.ui.settings.AuAlert(
        null,
        null,
        listOf(
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.playback_reset), reset = true, closes = false) { minutes = saved.coerceIn(5, 120) },
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.playback_cancel)) {},
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.playback_ok), main = true) { player.startSleepTimer(minutes) },
        ),
        onDismiss,
    ) {
        Text(
            stringResource(R.string.playback_sleep_title),
            style = Au.type.title.copy(fontSize = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
            color = c.text,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            // measured on the old dialog: the title sits 6.5 dp higher in the pane
            modifier =
                Modifier.fillMaxWidth().layout { m, cons ->
                    val p = m.measure(cons)
                    val cut = 6.5.dp.roundToPx()
                    layout(p.width, (p.height - cut).coerceAtLeast(0)) { p.place(0, -cut) }
                },
        )
        Spacer(Modifier.height(5.5.dp))
        Text(stringResource(R.string.playback_minutes, minutes), style = Au.type.body, color = c.text, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(20.dp))
        com.auvalys.music.ui.components.AuSlider(
            value = minutes.toFloat(),
            onValueChange = { minutes = ((it / 5f).roundToInt() * 5).coerceIn(5, 120) },
            valueRange = 5f..120f,
            steps = 22,
        )
        Spacer(Modifier.height(14.dp))
        val isDefault = minutes == saved
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SleepButton(stringResource(R.string.playback_sleep_set_default), filled = isDefault) {
                prefs.put(PlaybackPrefs.SleepDefaultMinutes, minutes)
                android.widget.Toast.makeText(context, context.getString(R.string.playback_sleep_default_saved, minutes), android.widget.Toast.LENGTH_SHORT).show()
            }
            SleepButton(stringResource(R.string.playback_sleep_end_of_song), filled = false) {
                player.sleepAtEndOfSong()
                onDismiss()
            }
        }
    }
}

@Composable
private fun SleepButton(text: String, filled: Boolean, onClick: () -> Unit) {
    val c = Au.colors
    androidx.compose.foundation.layout.Box(
        Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
            .then(if (filled) Modifier.background(c.accent) else Modifier.border(1.dp, c.line, androidx.compose.foundation.shape.RoundedCornerShape(50)))
            .clickable(onClick = onClick)
            // as measured on the old dialog: the filled pill 48 dp tall, the outlined one 40 dp with a divider-coloured
            // ring and grey text
            .padding(horizontal = 22.dp, vertical = if (filled) 14.dp else 10.dp),
    ) { Text(text, style = Au.type.button, color = if (filled) c.onAccent else c.muted) }
}

/**
 * "Tempo and pitch" (an iOS alert): tempo 0.25-2.00 in 0.05 steps, pitch -12..+12 semitones; "Atur ulang" resets and
 * keeps it open, "OK" applies.
 */
@Composable
fun TempoDialog(player: PlayerConnection, onDismiss: () -> Unit) {
    val prefs = LocalContext.current.graph.prefs
    var tempo by remember { mutableFloatStateOf(prefs.now(SoundPrefs.Tempo).coerceIn(0.25f, 2f)) }
    var semis by remember { mutableIntStateOf(prefs.now(SoundPrefs.PitchSemitones).coerceIn(-12, 12)) }
    com.auvalys.music.ui.settings.AuAlert(
        stringResource(R.string.playback_tempo_title),
        null,
        listOf(
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.playback_ok), main = true) { player.setTempo(tempo, semis) },
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.playback_reset), closes = false) {
                tempo = 1f
                semis = 0
                player.setTempo(1f, 0)
            },
        ),
        onDismiss,
    ) {
        Text(stringResource(R.string.playback_tempo) + "  " + String.format(Locale.ROOT, "%.2fx", tempo), style = Au.type.item, color = Au.colors.text)
        com.auvalys.music.ui.components.AuSlider(
            value = tempo,
            onValueChange = { tempo = ((it / 0.05f).roundToInt() * 0.05f).coerceIn(0.25f, 2f) },
            valueRange = 0.25f..2f,
            steps = 34,
        )
        Spacer(Modifier.height(8.dp))
        val label = if (semis > 0) "+$semis" else "$semis"
        Text(stringResource(R.string.playback_pitch) + "  " + stringResource(R.string.playback_semitones, label), style = Au.type.item, color = Au.colors.text)
        com.auvalys.music.ui.components.AuSlider(
            value = semis.toFloat(),
            onValueChange = { semis = it.roundToInt().coerceIn(-12, 12) },
            valueRange = -12f..12f,
            steps = 23,
        )
    }
}

/**
 * "Sound style" (an iOS alert with a list): the styles, each with a one-line description; a choice applies at once and
 * is remembered (the check mark moves, the alert stays open to listen); "OK" closes.
 */
@Composable
fun SoundStyleDialog(player: PlayerConnection, onDismiss: () -> Unit) {
    val prefs = LocalContext.current.graph.prefs
    val current by prefs.state(SoundPrefs.Style)
    com.auvalys.music.ui.theme.IosAlert(
        stringResource(R.string.sound_style_title),
        null,
        listOf(com.auvalys.music.ui.theme.PopAction(stringResource(R.string.sound_ok), preferred = true) {}),
        onDismiss,
        bodyPadded = false,
    ) {
        Box(Modifier.fillMaxWidth().height(com.auvalys.music.ui.theme.hairlineDp()).background(com.auvalys.music.ui.theme.IosPop.hairline(Au.colors.dark)))
        com.auvalys.music.ui.theme.MenuStack(Modifier.selectableGroup()) {
            SoundStyle.entries.forEach { s ->
                com.auvalys.music.ui.theme.AuMenuItem(stringResource(s.label), onClick = { player.setSoundStyle(s) }, subtitle = stringResource(s.description), checked = s == current)
            }
        }
    }
}
