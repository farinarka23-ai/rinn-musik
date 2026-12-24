package com.auvalys.music.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.ui.components.AuSwitch
import com.auvalys.music.ui.components.DividedColumn
import com.auvalys.music.ui.components.controlGlass
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuShape
import com.auvalys.music.ui.theme.IosPop
import com.auvalys.music.ui.theme.PopType
import com.auvalys.music.ui.theme.hairlineDp
import com.auvalys.music.ui.theme.popPress
import com.auvalys.music.ui.theme.pressScale

/*
 * The look the profile screens share (FEATURES 41.9, 42.2): the public profile sheet and the "Profil" page. iOS inset
 * grouped sections (16 dp corners, 1 px hairlines that start at the text and run to the edge, rows of
 * 17 sp with the soft pressed fill), the name in a title weight with the username muted under it, figures in
 * tabular digits at the end of their rows, red text rows for what cannot be undone, and one quiet capsule for the
 * small action of a header. Only the app's tokens; the same in Kaca and Datar except the capsule, which is the in-page
 * control glass. The public profile's own header and lists live in PublicProfile.kt, its streak row in
 * ProfileStreakRow.kt.
 */

internal object ProfileLook {
    val GroupShape: androidx.compose.ui.graphics.Shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)

    /** The space between two groups (with or without a title). */
    val GroupGap: Dp = 28.dp
}

/** The name under the photo: 26 / 32 sp in the title weight, drawn a little tighter. */
@Composable
internal fun profileNameStyle(): TextStyle = Au.type.headline.copy(fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.4).sp)

/** "@username" under the name. */
@Composable
internal fun profileHandleStyle(): TextStyle = Au.type.body.copy(fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.1).sp)

/** A short quiet line (13 sp): "Bergabung Maret 2026", an artist's name under the picture, the e-mail on "Profil". */
@Composable
internal fun profileFigureLabelStyle(): TextStyle = Au.type.small.copy(fontSize = 13.sp, lineHeight = 17.sp)

/**
 * A figure of a public profile as one row of an [InsetGroup] (round b57): [label] in 17 sp at the start, an optional
 * grey [sub] line under it (wrapping, never cut), and the figure at the end ([value]: see [ProfileStatValue]). At least
 * 52 dp tall; read as one sentence ([spoken]). It opens nothing, so it has no pressed state.
 */
@Composable
internal fun ProfileStatRow(label: String, sub: String?, spoken: String, value: @Composable () -> Unit) {
    val c = Au.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = spoken }
            .heightIn(min = 52.dp)
            .padding(start = 16.dp, end = 16.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = PopType.item(), color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub != null) {
                Spacer(Modifier.height(2.dp))
                Text(sub, style = PopType.itemSub(), color = c.muted)
            }
        }
        Spacer(Modifier.width(12.dp))
        value()
    }
}

/**
 * The figure at the end of a [ProfileStatRow]: [number] in the row's size, semibold, tabular digits, in the ink, then
 * [unit] grey ("1.240 menit"); [icon] (the small flame of the streak) 18 dp before it in [iconTint]. One line, never
 * wrapped. A figure without a number (a streak that went out: "Padam") passes [number] null and shows [unit] grey.
 */
@Composable
internal fun ProfileStatValue(number: String?, unit: String, icon: ImageVector? = null, iconTint: Color = Color.Unspecified) {
    val c = Au.colors
    val text =
        remember(number, unit, c.text, c.muted) {
            buildAnnotatedString {
                if (number != null) {
                    withStyle(SpanStyle(color = c.text, fontWeight = FontWeight.SemiBold)) { append(number) }
                    append(' ')
                }
                withStyle(SpanStyle(color = c.muted)) { append(unit) }
            }
        }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, tint = iconTint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, style = PopType.item().copy(fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
    }
}

/**
 * An inset grouped section: its rows on [color] in a rounded card 16 dp from the sides, a 1 px hairline
 * between each two from [inset] to the card's end. The fill is drawn with the shape (always smooth), the rows are
 * clipped to it (a pressed first or last row keeps the corners).
 */
@Composable
internal fun InsetGroup(color: Color, modifier: Modifier = Modifier, inset: Dp = 16.dp, content: @Composable () -> Unit) {
    val shape = ProfileLook.GroupShape
    DividedColumn(
        modifier.padding(horizontal = 16.dp).fillMaxWidth().background(color, shape).clip(shape),
        color = IosPop.hairline(Au.colors.dark),
        thickness = hairlineDp(),
        start = inset,
        end = 0.dp,
        content = content,
    )
}

/** The photo's thin edge, so a light photo keeps its circle on a light page. */
@Composable
internal fun Modifier.photoEdge(): Modifier = this.border(hairlineDp(), Au.colors.line, CircleShape)

/**
 * A row of an [InsetGroup]: [text] in 17 sp ([red]: the iOS red, centred, for what cannot be undone), the chevron
 * when it opens something ([chevron]), or [trailing]. A tap shows the soft pressed fill, no ripple.
 */
@Composable
internal fun GroupTextRow(
    text: String,
    onClick: () -> Unit,
    red: Boolean = false,
    chevron: Boolean = !red,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .popPress(interactions)
            .clickable(interactions, null, enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(start = 16.dp, end = if (red) 16.dp else if (trailing != null) 12.dp else 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = PopType.item(),
            color = if (red) IosPop.red(c.dark) else c.text,
            textAlign = if (red) TextAlign.Center else TextAlign.Start,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        when {
            trailing != null -> {
                Spacer(Modifier.width(10.dp))
                trailing()
            }
            chevron -> Icon(AuIcons.ChevronRight, null, tint = c.faint, modifier = Modifier.padding(start = 8.dp).size(20.dp))
        }
    }
}

/** A switch row of an [InsetGroup]: a tap anywhere on the row turns it, with the switch's tick. */
@Composable
internal fun GroupSwitchRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val haptic = LocalHapticFeedback.current
    GroupTextRow(
        text,
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onChange(!checked)
        },
        chevron = false,
        trailing = { AuSwitch(checked = checked, onCheckedChange = onChange) },
    )
}

/**
 * The small quiet action of a header ("Ubah foto", "Ubah profil"): a 32 dp capsule of the in-page control glass (a flat
 * fill in Datar) with the text in the accent; it sinks a little while pressed.
 */
@Composable
internal fun QuietPill(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier
            .height(32.dp)
            .pressScale(interactions)
            .controlGlass(AuShape.Pill)
            .clip(AuShape.Pill)
            .clickable(interactions, null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Au.type.itemSmall, color = if (enabled) c.accent else c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
