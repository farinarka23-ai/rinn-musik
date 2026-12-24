package com.auvalys.music.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuShape
import com.auvalys.music.ui.theme.GlassKind
import com.auvalys.music.ui.theme.glass
import com.auvalys.music.ui.theme.pressScale

/*
 * The grouped-list look of the old Auralys (and iOS): rows in rounded cards with hairline separators inset 16 dp on both
 * sides, small grey labels above the cards, an inline title bar with a plain back chevron, white and glass pills.
 */

private class DividerPositions {
    var ys: IntArray = IntArray(0)
}

/**
 * Stacks its children and draws a hairline between each two (children of zero height are skipped). With [spaced] each
 * line takes its own [thickness] of height between the rows (the old app's divider between list items) instead of
 * lying over the rows' edge. Positions are found while laying out, so nothing recomposes.
 */
@Composable
fun DividedColumn(
    modifier: Modifier = Modifier,
    inset: Dp = 16.dp,
    color: Color = Au.colors.line,
    thickness: Dp = 0.7.dp,
    start: Dp = inset,
    end: Dp = inset,
    spaced: Boolean = false,
    content: @Composable () -> Unit,
) {
    val holder = remember { DividerPositions() }
    Layout(
        content = content,
        modifier =
            modifier.drawWithContent {
                drawContent()
                val ys = holder.ys
                if (ys.isEmpty()) return@drawWithContent
                val s0 = start.toPx()
                val e0 = end.toPx()
                val h = maxOf(0.5f, thickness.toPx())
                for (y in ys) drawRect(color, topLeft = Offset(s0, y - h / 2f), size = Size(size.width - s0 - e0, h))
            },
    ) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0)
        val placeables = measurables.map { it.measure(loose) }
        val gap = if (spaced) thickness.roundToPx().coerceAtLeast(1) else 0
        var y = 0
        var seen = false
        val ys = ArrayList<Int>(placeables.size)
        val tops = IntArray(placeables.size)
        for ((i, p) in placeables.withIndex()) {
            if (p.height > 0) {
                if (seen) {
                    ys.add(y + gap / 2)
                    y += gap
                }
                seen = true
            }
            tops[i] = y
            y += p.height
        }
        holder.ys = ys.toIntArray()
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else (placeables.maxOfOrNull { it.width } ?: 0)
        layout(width, y.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            for ((i, p) in placeables.withIndex()) p.place(0, tops[i])
        }
    }
}

/** A rounded card of rows with separators (settings groups, You tab groups, menus). */
@Composable
fun GroupCard(modifier: Modifier = Modifier, color: Color = Au.colors.surface, shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), content: @Composable () -> Unit) {
    DividedColumn(modifier.fillMaxWidth().clip(shape).background(color), thickness = 1.dp, spaced = true, content = content)
}

/** The group title above a card ("Akun"): Chip 13/16 SemiBold text2, 16 dp sides, 8 dp top and bottom (spec 1.12.1). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = Ts.chip,
        color = Au.colors.muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/**
 * A row of a grouped card (spec 1.12.1): min 56 dp, 16 x 8 dp padding; a bare 22 dp ink glyph (or [leading]) + 16 dp;
 * the title in RowTitle ink (38 % when disabled), an optional description 2 dp below in Secondary text2; trailing 8 dp
 * after the text; a tappable row without trailing content ends with `navigate_next` 20 dp in text3.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GroupRow(
    title: String,
    icon: ImageVector? = null,
    subtitle: String? = null,
    iconTint: Color = Color.Unspecified,
    chevron: Boolean = true,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: (() -> Unit)?,
) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (onClick != null && enabled) Modifier.specClick(interactions, onLongClick = onLongClick, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(16.dp))
        } else if (icon != null) {
            Icon(icon, null, tint = if (iconTint == Color.Unspecified) c.text else iconTint, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Ts.rowTitle, color = if (enabled) c.text else c.text.copy(alpha = 0.38f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = Ts.secondary, color = if (enabled) c.muted else c.text.copy(alpha = 0.38f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        } else if (chevron && onClick != null) {
            Spacer(Modifier.width(8.dp))
            Icon(AuIcons.ChevronRight, null, tint = c.faint, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * The inline title bar of pushed pages (settings and similar): a plain back chevron and the title in heavy type on one
 * line. Long-press on the chevron jumps up (the caller decides where).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun InlineTopBar(title: String, onBack: () -> Unit, onBackLong: (() -> Unit)? = null, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    val haptic = LocalHapticFeedback.current
    val interactions = remember { MutableInteractionSource() }
    Row(modifier.fillMaxWidth().statusBarsPadding().height(64.dp).padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(48.dp)
                .pressScale(interactions, ios = 0.8f)
                .combinedClickable(
                    interactionSource = interactions,
                    indication = null,
                    onClick = onBack,
                    onLongClick = onBackLong?.let { l -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); l() } },
                ),
            contentAlignment = Alignment.Center,
        ) { Icon(AuIcons.Back, null, tint = Au.colors.text, modifier = Modifier.size(24.dp)) }
        // the old settings top bar: 20 sp bold, one line, right of the arrow
        Text(
            title,
            style = Au.type.title.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, letterSpacing = 0.sp),
            color = Au.colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        actions()
    }
}

/** The wide white (ink) pill of the old app: "Putar", "Masuk", "Lanjut". */
@Composable
fun InkPillButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, height: Dp = 52.dp, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Row(
        modifier
            .height(height)
            .pressScale(interactions)
            .clip(AuShape.Pill)
            .background(if (enabled) c.accent else c.accent.copy(alpha = 0.45f))
            .clickableWithLong(interactions, { if (enabled) onClick() }, null)
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = c.onAccent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = Au.type.button, color = c.onAccent, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A glass capsule button ("Kelola >", sort pills). */
@Composable
fun GlassPillButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, trailingIcon: ImageVector? = null, height: Dp = 44.dp, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Row(
        modifier
            .height(height)
            .pressScale(interactions)
            .glass(AuShape.Pill, GlassKind.CONTROL)
            .clip(AuShape.Pill)
            .clickableWithLong(interactions, onClick, null)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = c.text, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = Au.type.button, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailingIcon != null) {
            Spacer(Modifier.width(6.dp))
            Icon(trailingIcon, null, tint = c.text, modifier = Modifier.size(18.dp))
        }
    }
}
