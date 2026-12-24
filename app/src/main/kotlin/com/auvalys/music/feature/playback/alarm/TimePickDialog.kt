package com.auvalys.music.feature.playback.alarm

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.auvalys.music.R
import com.auvalys.music.ui.theme.Au

/** A 24-hour time picker; [initialMinutes] and the result are minutes after midnight. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimePickDialog(title: String, initialMinutes: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val m = initialMinutes.coerceIn(0, 24 * 60 - 1)
    val state = rememberTimePickerState(initialHour = m / 60, initialMinute = m % 60, is24Hour = true)
    // an iOS alert around the 24-hour clock picker ("Waktu mulai", "Waktu alarm")
    com.auvalys.music.ui.theme.IosAlert(
        title,
        null,
        listOf(
            com.auvalys.music.ui.theme.PopAction(stringResource(R.string.playback_alarm_cancel), cancel = true) {},
            com.auvalys.music.ui.theme.PopAction(stringResource(R.string.playback_alarm_ok), preferred = true, closes = false) { onPick(state.hour * 60 + state.minute) },
        ),
        onDismiss,
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TimePicker(state = state) }
    }
}
