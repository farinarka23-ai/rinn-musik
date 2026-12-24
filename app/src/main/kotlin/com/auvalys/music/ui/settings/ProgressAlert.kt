package com.auvalys.music.ui.settings

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.PopMotion

/**
 * An iOS alert with a thin progress bar (a download, a file being prepared): the same pane, the same entrance and exit
 * as [AuAlert] (it is one), with a 4 dp rounded bar and a small grey line under it. [progress] is 0..1, or null while
 * the length is not known (a short bar glides along the track). New values change the bar in place; the alert does not
 * pop again. [message] sits under the title, [detail] under the bar ("12,4 dari 62,1 MB"). [actions] are the usual
 * [DialogAction]s ("Batal"); none is fine for a step the user cannot stop.
 */
@Composable
fun AuProgressAlert(
    title: String,
    progress: Float?,
    actions: List<DialogAction>,
    onDismiss: () -> Unit,
    message: String? = null,
    detail: String? = null,
    dismissible: Boolean = false,
) {
    AuAlert(title, message, actions, onDismiss, dismissible = dismissible) {
        ProgressBar(progress)
        if (detail != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                detail,
                style = Au.type.small.copy(fontFeatureSettings = "tnum"),
                color = Au.colors.muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** The bar itself: a rounded track in a soft tone of the text colour, the fill in the accent. 4 dp tall like iOS. */
@Composable
private fun ProgressBar(progress: Float?) {
    val c = Au.colors
    val track = c.text.copy(alpha = if (c.dark) 0.18f else 0.12f)
    val fill = c.accent
    val animated by animateFloatAsState((progress ?: 0f).coerceIn(0f, 1f), animationSpec = tween(if (PopMotion.simple) 0 else 260), label = "update-progress")
    // the glide is read while drawing, so a frame of it never recomposes anything
    val glide: State<Float> =
        if (progress == null && !PopMotion.simple) {
            rememberInfiniteTransition(label = "update-glide").animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "x")
        } else {
            remember { mutableFloatStateOf(0f) }
        }
    Box(
        Modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(50))
            .drawBehind {
                val r = CornerRadius(size.height / 2f)
                drawRoundRect(track, size = size, cornerRadius = r)
                if (progress != null) {
                    val w = (size.width * animated).coerceAtLeast(if (animated > 0f) size.height else 0f)
                    if (w > 0f) drawRoundRect(fill, size = Size(w, size.height), cornerRadius = r)
                } else {
                    // a short segment that enters from the left edge and leaves at the right one
                    val seg = size.width * 0.34f
                    val x = -seg + (size.width + seg) * glide.value
                    val left = x.coerceAtLeast(0f)
                    val right = (x + seg).coerceAtMost(size.width)
                    if (PopMotion.simple) drawRoundRect(fill.copy(alpha = 0.5f), Offset(0f, 0f), Size(size.width * 0.34f, size.height), r)
                    else if (right > left) drawRoundRect(fill, Offset(left, 0f), Size(right - left, size.height), r)
                }
            }
            .semantics { if (progress != null) progressBarRangeInfo = ProgressBarRangeInfo(progress.coerceIn(0f, 1f), 0f..1f) },
    )
}
