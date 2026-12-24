package com.auvalys.music.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.R
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au

/**
 * Shown instead of the cover when playback failed (7B.13): the error icon and title in the danger colour, the message,
 * the code and the cause chain in monospace, then "Coba lagi" (a filled ink pill) and "Salin" (an outlined button with
 * 8 dp corners, copying a full report). No skip button.
 */
@Composable
internal fun PlaybackErrorView(player: PlayerConnection, issue: UiIssue, ink: PlayerInk, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val c = Au.colors
    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(AuIcons.Error, null, tint = c.error, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(12.dp))
        Text(
            if (issue.offline) issue.headline else stringResource(R.string.core_playback_failed),
            style = Au.type.item.copy(fontWeight = FontWeight.SemiBold),
            color = c.error,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(issue.message, style = Au.type.small, color = ink.sub, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        val lines = issue.detail.split('\n')
        val code = lines.firstOrNull().orEmpty()
        if (code.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.core_error_code, code), style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp), color = ink.sub.copy(alpha = 0.7f), textAlign = TextAlign.Center)
        }
        val causes = lines.drop(1).joinToString(" ").replace(" < ", " → ")
        if (causes.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(causes, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.sp), color = ink.sub.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { player.uiRetry() },
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Icon(AuIcons.Replay, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.retry), style = Au.type.button)
            }
            OutlinedButton(
                onClick = {
                    copyText(context, "Auvalys", issue.report)
                    Toasts.show(context.getString(R.string.look_copied))
                },
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, c.faint),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = c.text),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Icon(AuIcons.Copy, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.look_copy), style = Au.type.button)
            }
        }
    }
}
