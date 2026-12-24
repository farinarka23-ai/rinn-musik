package com.auvalys.music.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuMenuItem
import com.auvalys.music.ui.theme.AuPullDown
import com.auvalys.music.ui.theme.IosPop
import com.auvalys.music.ui.theme.PopMotion
import kotlin.math.roundToInt

/*
 * iOS controls for option pickers (editors and pop-ups). Usage:
 *
 *   AuSegmented(listOf(Format.SQUARE, Format.STORY), selected = format, onSelect = { format = it }) { f -> label(f) }
 *   AuMenuButton(options = fonts, selected = font, onSelect = { font = it }, label = { it.title }, icon = { null })
 *
 * Both follow the app theme; [dark] forces the dark look (editors that are always dark, such as the poster editor).
 */

/**
 * The iOS segmented control for 2-5 options: a 32 dp rounded track in the iOS grey fill, the chosen segment a raised
 * white (dark: grey) pill with a soft shadow that slides on a spring; 13 sp labels (the chosen one semibold); hairline
 * separators between the other segments. Exposed to TalkBack as a group of selectable tabs.
 */
@Composable
fun <T> AuSegmented(
    options: List<T>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    dark: Boolean = Au.colors.dark,
    label: @Composable (T) -> String,
) {
    if (options.isEmpty()) return
    val ios = Au.look.iosMotion
    // no chosen segment (a value none of the options has): no pill
    val index = options.indexOf(selected)
    val pos = remember { Animatable(index.coerceAtLeast(0).toFloat()) }
    LaunchedEffect(index) { if (index >= 0) pos.animateTo(index.toFloat(), PopMotion.menu(ios)) }
    val track = IosPop.controlFill(dark)
    val pill = if (dark) Color(0xFF636366) else Color.White
    val ink = if (dark) Color.White else Color(0xFF0E1116)
    val sep = if (dark) Color(0x4DFFFFFF) else Color(0x333C3C43)
    val shape = RoundedCornerShape(9.dp)
    val n = options.size
    Box(modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 32.dp).clip(shape).background(track).padding(2.dp)) {
        // the separators between two segments that are not next to the chosen one
        Box(
            Modifier.matchParentSize().drawBehind {
                val w = size.width / n
                val p = if (index >= 0) pos.value else -9f
                for (i in 1 until n) {
                    val near = kotlin.math.abs(i - 0.5f - p) < 1f
                    if (!near) drawRect(sep, topLeft = Offset(w * i - 0.5f, size.height * 0.22f), size = Size(1f, size.height * 0.56f))
                }
            },
        )
        // the chosen pill, moved while placing only
        if (index >= 0) Box(
            Modifier
                .fillMaxWidth(1f / n)
                .fillMaxHeight()
                .layout { m, c ->
                    val p = m.measure(c)
                    layout(p.width, p.height) { p.place((p.width * pos.value).roundToInt(), 0) }
                }
                .shadow(2.dp, RoundedCornerShape(7.dp), ambientColor = Color.Black.copy(alpha = 0.12f), spotColor = Color.Black.copy(alpha = 0.12f))
                .clip(RoundedCornerShape(7.dp))
                .background(pill),
        )
        Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            options.forEachIndexed { i, o ->
                val chosen = i == index
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 28.dp)
                        .selectable(chosen, interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Tab) { onSelect(o) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label(o),
                        style = (if (chosen) Au.type.item else Au.type.small).copy(fontSize = 13.sp, lineHeight = 16.sp, letterSpacing = 0.sp),
                        color = ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

/** The small up-and-down chevron of iOS pop-up buttons (drawn for this app). */
val ChevronUpDown: ImageVector by lazy {
    ImageVector.Builder("chevron_up_down", 24.dp, 24.dp, 24f, 24f).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(8f, 9.5f)
            lineTo(12f, 5.5f)
            lineTo(16f, 9.5f)
            moveTo(8f, 14.5f)
            lineTo(12f, 18.5f)
            lineTo(16f, 14.5f)
        }
    }.build()
}

/**
 * The iOS pop-up button: the current value with the up-and-down chevron, in a rounded grey capsule; a tap opens an iOS
 * pull-down menu anchored to it with a check mark on the current value ([icon] draws a glyph at the end of a row;
 * [font] draws a value in a font of its own, in the button and in its row, as a font picker wants).
 */
@Composable
fun <T> AuMenuButton(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: @Composable (T) -> String,
    modifier: Modifier = Modifier,
    icon: (T) -> ImageVector? = { null },
    dark: Boolean = Au.colors.dark,
    enabled: Boolean = true,
    font: @Composable (T) -> FontFamily? = { null },
) {
    var open by remember { mutableStateOf(false) }
    val ink = if (dark) Color.White else Color(0xFF0E1116)
    Box(modifier) {
        Row(
            Modifier
                .heightIn(min = 34.dp)
                .widthIn(min = 64.dp)
                .clip(RoundedCornerShape(50))
                .background(IosPop.controlFill(dark))
                .clickable(enabled = enabled, role = Role.DropdownList) { open = true }
                .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
                .padding(start = 14.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            icon(selected)?.let {
                Icon(it, null, tint = ink, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
            }
            val own = font(selected)
            Text(
                label(selected),
                style = Au.type.item.copy(fontSize = 15.sp, lineHeight = 20.sp).let { if (own != null) it.copy(fontFamily = own) else it },
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(4.dp))
            Icon(ChevronUpDown, null, tint = ink.copy(alpha = 0.6f), modifier = Modifier.size(15.dp))
        }
        AuPullDown(open, { open = false }) {
            options.forEach { o ->
                AuMenuItem(label(o), onClick = {
                    open = false
                    onSelect(o)
                }, icon = icon(o), checked = o == selected, fontFamily = font(o))
            }
        }
    }
}
