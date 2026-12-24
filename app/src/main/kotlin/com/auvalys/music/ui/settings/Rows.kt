package com.auvalys.music.ui.settings

import com.auvalys.music.ui.components.goldEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.core.settings.Prefs
import com.auvalys.music.ui.components.AuSlider
import com.auvalys.music.ui.components.AuSwitch
import com.auvalys.music.ui.components.DividedColumn
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuShape

/*
 * The building blocks of every settings page, drawn like the old Auralys settings (spec settings.md 1.2 - 1.4): rows of
 * at least 56 dp with a bare 22 dp icon, a 16 sp semi-bold title, an optional 14 sp grey subtitle, and on the right a
 * value, a switch or (for a tappable row with nothing on the right) a chevron; rows sit in flat 16 dp-corner cards with
 * 1 dp separators inset 16 dp; small grey group titles above the cards. The `highlight` parameters are kept for the
 * callers; the old app opened a found page at the top without marking the row, and so does this one.
 */

/** Space between one card and the next group's title (measured on the old app: 27 dp, then the title's 8 dp padding). */
private val GroupGap: Dp = 27.dp

/** Row title: titleMedium, 16 / 22 sp semi-bold (follows the weight shift). */
@Composable
fun rowTitleStyle(): TextStyle = Au.type.item

/** Row subtitle and right-hand value: bodyMedium, 14 / 20 sp medium. */
@Composable
fun rowSubStyle(): TextStyle = Au.type.small

/** Group title: labelMedium, 13 / 16 sp semi-bold, grey. */
@Composable
fun groupTitleStyle(): TextStyle = Au.type.small.copy(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = Au.type.item.fontWeight)

/** A group of rows in one rounded card with separators, with an optional small grey title above it. */
@Composable
fun SettingsSection(title: Int?, top: Dp = GroupGap, content: @Composable () -> Unit) = SectionImpl(title?.let { stringResource(it) }, top, content)

/** [SettingsSection] with a text title; [top] = space above the group (about 27 dp to the title by default). */
@Composable
fun SettingsSection(title: String, top: Dp = GroupGap, content: @Composable () -> Unit) = SectionImpl(title, top, content)

/**
 * The first group of a settings page sits directly under the top bar (the old pages had no space there); every later
 * group keeps its gap. The first group composed on the page claims that place and, since the page content scrolls
 * under the bar, also starts with the bar's room ([LocalSettingsTop]). A page whose content claims nothing keeps the
 * room outside its content (the frame pads it instead).
 */
class FirstSection {
    private var first: Any? = null

    /** True once something on the page carries the bar's room itself. */
    var claimed by mutableStateOf(false)
        private set

    fun isFirst(id: Any): Boolean {
        if (first == null) {
            first = id
            claimed = true
        }
        return first === id
    }

    fun release(id: Any) {
        if (first === id) {
            first = null
            claimed = false
        }
    }

    /** A page that starts with something else (a header card) takes the place, so its first group keeps the gap. */
    fun claimByHeader() {
        if (first == null) {
            first = this
            claimed = true
        }
    }
}

val LocalFirstSection = staticCompositionLocalOf<FirstSection?> { null }

/** The room of the settings top bar (status bar + 64 dp) that the first content of a page leaves above itself. */
val LocalSettingsTop = staticCompositionLocalOf { 0.dp }

/** Called at the top of a page that opens with its own header instead of a group: leaves the bar's room. */
@Composable
fun SettingsHeaderFirst() {
    val tracker = LocalFirstSection.current
    tracker?.claimByHeader()
    val top = LocalSettingsTop.current
    if (top > 0.dp) Spacer(Modifier.height(top))
}

@Composable
private fun SectionImpl(title: String?, top: Dp, content: @Composable () -> Unit) {
    val tracker = LocalFirstSection.current
    val id = remember { Any() }
    if (tracker != null) DisposableEffect(tracker) { onDispose { tracker.release(id) } }
    val first = tracker?.isFirst(id) == true
    val barRoom = LocalSettingsTop.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        if (!first) Spacer(Modifier.height(if (title != null) top else top + 2.dp)) else if (barRoom > 0.dp) Spacer(Modifier.height(barRoom))
        if (title != null) GroupTitle(title)
        SettingsCard(content = content)
    }
}

/** The small grey title above a card. */
@Composable
fun GroupTitle(title: String) {
    Text(title, style = groupTitleStyle(), color = Au.colors.muted, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp))
}

/** The flat card of the settings: surface-1, 16 dp corners, 1 dp separators inset 16 dp from both edges. */
@Composable
fun SettingsCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    DividedColumn(modifier.fillMaxWidth().clip(SettingsCardShape).background(Au.colors.surface).goldEdge(SettingsCardShape), thickness = 1.dp, spaced = true, content = content)
}

val SettingsCardShape = AuShape.rounded(24.dp)

/**
 * One settings row. [value] = grey text on the right; [trailing] = a control on the right; with neither, a tappable
 * enabled row gets the chevron. [below] is drawn under the subtitle, inside the text column (inline sliders).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SettingsRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    value: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    badge: Boolean = false,
    titleText: AnnotatedString? = null,
    titleMaxLines: Int = Int.MAX_VALUE,
    subtitleMaxLines: Int = Int.MAX_VALUE,
    subtitleColor: Color = Color.Unspecified,
    leading: (@Composable () -> Unit)? = null,
    chevron: Boolean = true,
    below: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val c = Au.colors
    val dim = if (enabled) 1f else 0.38f
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (onClick != null && enabled) Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(16.dp))
        } else if (icon != null) {
            Box(Modifier.graphicsLayer { alpha = dim }) {
                Box(Modifier.size(40.dp).clip(AuShape.rounded(14.dp)).background(c.accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = c.accent, modifier = Modifier.size(22.dp))
                }
                if (badge) Box(Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-2).dp).size(8.dp).clip(CircleShape).background(c.accent))
            }
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            Column(Modifier.graphicsLayer { alpha = dim }) {
                if (titleText != null) {
                    Text(titleText, style = rowTitleStyle(), color = c.text, maxLines = titleMaxLines, overflow = TextOverflow.Ellipsis)
                } else {
                    Text(title, style = rowTitleStyle(), color = c.text, maxLines = titleMaxLines, overflow = TextOverflow.Ellipsis)
                }
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        subtitle,
                        style = rowSubStyle(),
                        color = if (subtitleColor == Color.Unspecified) c.muted else subtitleColor,
                        maxLines = subtitleMaxLines,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            below?.invoke(this)
        }
        when {
            value != null ->
                Text(
                    value,
                    style = rowSubStyle(),
                    color = c.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp).widthIn(max = 170.dp).graphicsLayer { alpha = dim },
                )
            trailing != null -> {
                Spacer(Modifier.width(8.dp))
                trailing()
            }
            onClick != null && enabled && chevron -> ChevronTrailing()
        }
    }
}

/** A switch row. Tapping the row toggles it unless [onlySwitch]; [onChange] replaces the plain save (confirmations). */
@Composable
fun SwitchRow(
    prefs: Prefs,
    pref: Pref<Boolean>,
    title: Int,
    subtitle: Int? = null,
    icon: ImageVector? = null,
    highlight: Int? = null,
    enabled: Boolean = true,
    subtitleText: String? = null,
    onlySwitch: Boolean = false,
    badge: Boolean = false,
    shownChecked: Boolean? = null,
    /** False: while disabled only the switch is greyed, the texts keep their colour (as some old rows did). */
    dimWhenDisabled: Boolean = true,
    onChange: ((Boolean) -> Unit)? = null,
) {
    val on by prefs.state(pref)
    val checked = shownChecked ?: on
    val haptic = LocalHapticFeedback.current
    val set: (Boolean) -> Unit = { v -> if (onChange != null) onChange(v) else prefs.put(pref, v) }
    SettingsRow(
        stringResource(title),
        subtitleText ?: subtitle?.let { stringResource(it) },
        icon,
        enabled || !dimWhenDisabled,
        onClick = if (onlySwitch || !enabled) null else ({ haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); set(!checked) }),
        badge = badge,
        trailing = { AuSwitch(checked = checked, onCheckedChange = set, enabled = enabled) },
    )
}

/** A plain switch row not backed by a [Pref]. */
@Composable
fun ToggleRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, subtitle: String? = null, icon: ImageVector? = null, enabled: Boolean = true) {
    val haptic = LocalHapticFeedback.current
    SettingsRow(
        title,
        subtitle,
        icon,
        enabled,
        onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onChange(!checked) },
        trailing = { AuSwitch(checked = checked, onCheckedChange = onChange, enabled = enabled) },
    )
}

/**
 * A choice from a list, opening the chooser dialog (no buttons; a tap saves and closes). The value is shown on the right
 * (grey) or, with [valueAsSubtitle], as the subtitle with a chevron. [description] adds a grey line under each choice.
 */
@Composable
fun <T> ChoiceRow(
    prefs: Prefs,
    pref: Pref<T>,
    title: Int,
    options: List<T>,
    label: @Composable (T) -> String,
    icon: ImageVector? = null,
    highlight: Int? = null,
    enabled: Boolean = true,
    valueAsSubtitle: Boolean = false,
    description: (@Composable (T) -> String?)? = null,
    subtitleText: String? = null,
    onPicked: ((T) -> Unit)? = null,
) {
    val value by prefs.state(pref)
    var open by remember { mutableStateOf(false) }
    val shown = label(value)
    SettingsRow(
        stringResource(title),
        subtitle = subtitleText ?: if (valueAsSubtitle) shown else null,
        icon = icon,
        enabled = enabled,
        onClick = { open = true },
        value = if (valueAsSubtitle) null else shown,
    )
    if (open) {
        ChoiceDialog(stringResource(title), options, value, label, onPick = { if (onPicked != null) onPicked(it) else prefs.put(pref, it) }, onDismiss = { open = false }, description = description)
    }
}

/**
 * The inline slider row: title, the value as the subtitle, and the slider directly under it inside the row (indented
 * past the icon). [liveSave] stores every step while dragging; otherwise on release.
 */
@Composable
fun SliderRow(
    prefs: Prefs,
    pref: Pref<Float>,
    title: Int,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    valueText: (Float) -> String,
    icon: ImageVector? = null,
    highlight: Int? = null,
    enabled: Boolean = true,
    liveSave: Boolean = false,
    onLive: ((Float) -> Unit)? = null,
) {
    val saved by prefs.state(pref)
    var dragging by remember { mutableStateOf(false) }
    var local by remember { mutableFloatStateOf(saved) }
    val shown = if (dragging) local else saved
    SettingsRow(stringResource(title), valueText(shown), icon, enabled) {
        AuSlider(
            value = shown,
            onValueChange = {
                dragging = true
                local = it
                if (liveSave) prefs.put(pref, it)
                onLive?.invoke(it)
            },
            onValueChangeFinished = {
                prefs.put(pref, local)
                dragging = false
            },
            valueRange = range,
            steps = steps,
            enabled = enabled,
            // the old inline slider sat a little lower and left a little more room under it
            modifier = Modifier.padding(top = 6.dp, bottom = 3.dp),
        )
    }
}

/** A numeric setting with its value on the right that opens the value dialog (Atur ulang / Batal / OK). */
@Composable
fun ValueDialogRow(
    prefs: Prefs,
    pref: Pref<Float>,
    title: Int,
    range: ClosedFloatingPointRange<Float>,
    valueText: (Float) -> String,
    resetTo: Float?,
    steps: Int = 0,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val v by prefs.state(pref)
    var open by remember { mutableStateOf(false) }
    SettingsRow(stringResource(title), icon = icon, enabled = enabled, onClick = { open = true }, value = valueText(v))
    if (open) {
        ValueSliderDialog(stringResource(title), v, range, steps, resetTo, valueText, onSave = { prefs.put(pref, it) }, onDismiss = { open = false })
    }
}

/** A row that does something when tapped (open a page, start an action); chevron unless [value] or [trailing] is set. */
@Composable
fun ActionRow(
    title: Int,
    subtitle: String? = null,
    icon: ImageVector? = null,
    highlight: Int? = null,
    enabled: Boolean = true,
    value: String? = null,
    badge: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    SettingsRow(stringResource(title), subtitle, icon, enabled, onClick = onClick, value = value, trailing = trailing, badge = badge)
}

/** A row that cannot be tapped (a size, an explanation). */
@Composable
fun InfoRow(title: String, subtitle: String? = null, icon: ImageVector? = null, value: String? = null, enabled: Boolean = true) {
    SettingsRow(title, subtitle, icon, enabled, onClick = null, value = value)
}

/** The 20 dp chevron at the end of a row that opens something. */
@Composable
fun ChevronTrailing() {
    Icon(AuIcons.ChevronRight, null, tint = Au.colors.faint, modifier = Modifier.padding(start = 8.dp).size(20.dp))
}
