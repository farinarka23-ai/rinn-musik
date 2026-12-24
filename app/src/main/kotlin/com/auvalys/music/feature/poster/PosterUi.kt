package com.auvalys.music.feature.poster

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.auvalys.music.ui.theme.Au

/**
 * The poster maker's own look, read from the old app's screens: a near-black page (an editor stays dark like a photo
 * editor, whatever the app theme), a slightly lighter panel, dark pills that turn white when selected, sliders with a
 * thick rounded track, a bar handle and a dot at the end, and round check marks.
 */
object PosterUi {
    val Page = Color(0xFF0B0C0F)
    val Panel = Color(0xFF15171B)
    val Pill = Color(0xFF22252B)
    val PillPressed = Color(0xFF2C3037)
    val Text = Color(0xFFF2F4F7)
    val Muted = Color(0xFFA2A9B5)
    val Faint = Color(0xFF6E7582)
    val Track = Color(0xFF2A2E35)
    val Ink = Color(0xFF0B0C0F)
    val Disabled = Color(0xFF3A3E46)
}

/** A pill button or chip: dark, white when [selected]. */
@Composable
fun PPill(
    text: String,
    icon: ImageVector? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val bg by animateColorAsState(if (selected) Color.White else if (pressed) PosterUi.PillPressed else PosterUi.Pill, label = "pill")
    val fg = if (selected) PosterUi.Ink else if (enabled) PosterUi.Text else PosterUi.Faint
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, spring(0.6f, 800f), label = "pillScale")
    Row(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(interactions, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
        }
        Text(text, style = Au.type.button.copy(fontWeight = FontWeight.Bold, fontSize = 15.sp), color = fg, maxLines = 1)
    }
}

/** A wrapping group of pills (the old editor wraps its chips onto a second line). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PFlow(content: @Composable () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

/** A small white heading inside a panel ("Latar", "Kaca", "Warna cahaya"). */
@Composable
fun PLabel(text: String) {
    Text(text, style = Au.type.itemSmall.copy(fontWeight = FontWeight.Bold), color = PosterUi.Text, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp))
}

@Composable
fun PHint(text: String) {
    Text(text, style = Au.type.small, color = PosterUi.Muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

/**
 * A slider row: the title and its value on one line, the slider under it. [fraction] is 0..1; [onChange] gets the new
 * fraction while dragging (or after a tap), [onDone] when the finger lifts. A disabled row is greyed and does not move.
 */
@Composable
fun PSliderRow(
    title: String,
    valueText: String,
    fraction: Float,
    enabled: Boolean = true,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Au.type.itemSmall.copy(fontWeight = FontWeight.Bold), color = if (enabled) PosterUi.Text else PosterUi.Faint, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(valueText, style = Au.type.caption.copy(fontWeight = FontWeight.SemiBold), color = if (enabled) PosterUi.Text else PosterUi.Faint)
        }
        PSlider(fraction, enabled, onChange, onDone)
    }
}

/**
 * The slider of the editor: the iOS slider ([com.auvalys.music.ui.components.AuSlider]) in white on the editor's dark
 * track, a 28 dp white thumb. Vertical scrolls of the panel pass through; [onDone] when the finger lifts.
 */
@Composable
fun PSlider(fraction: Float, enabled: Boolean, onChange: (Float) -> Unit, onDone: () -> Unit) {
    com.auvalys.music.ui.components.AuSlider(
        value = fraction.coerceIn(0f, 1f),
        onValueChange = onChange,
        enabled = enabled,
        onValueChangeFinished = onDone,
        activeColor = if (enabled) Color.White else Color(0xFF8D939D),
        inactiveColor = PosterUi.Track,
        modifier = Modifier.height(34.dp),
    )
}

/** A round check mark: white disc with a dark tick when on, a grey ring when off. */
@Composable
fun RoundCheck(on: Boolean, modifier: Modifier = Modifier) {
    val bg by animateColorAsState(if (on) Color.White else Color.Transparent, label = "check")
    Box(
        modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(bg)
            .border(if (on) 0.dp else 1.6.dp, PosterUi.Faint, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (on) Icon(PosterIcons.Check, null, tint = PosterUi.Ink, modifier = Modifier.size(18.dp))
    }
}

/** A colour dot (light colours, text colours): a white ring around the selected one. */
@Composable
fun PColorDot(color: Color, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .border(2.dp, if (selected) Color.White else Color.Transparent, CircleShape)
            .clickable(onClick = onClick)
            .padding(if (selected) 5.dp else 3.dp)
            .clip(CircleShape)
            .background(color)
            .border(0.8.dp, Color.White.copy(alpha = 0.18f), CircleShape),
    )
}

/** The editor's dialog: the app's iOS alert (title, one grey line, [content], then [dismiss] and [confirm]). */
@Composable
fun PosterDialog(
    title: String,
    text: String?,
    confirm: String,
    dismiss: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmEnabled: Boolean = true,
    content: (@Composable () -> Unit)? = null,
) {
    val body: (@Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit)? = if (content == null) null else ({ content() })
    com.auvalys.music.ui.theme.IosAlert(
        title,
        text,
        listOf(
            com.auvalys.music.ui.theme.PopAction(dismiss, cancel = true, closes = false, onClick = onDismiss),
            com.auvalys.music.ui.theme.PopAction(confirm, preferred = true, enabled = confirmEnabled, closes = false, onClick = onConfirm),
        ),
        onDismiss,
        body = body,
    )
}
