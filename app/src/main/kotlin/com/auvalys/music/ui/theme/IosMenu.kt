package com.auvalys.music.ui.theme

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.PressPoint.watchPresses
import kotlinx.coroutines.launch

/** The bounds of the button a pull-down menu opens from, in screen pixels. */
@Immutable
data class MenuAnchor(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** How the header of a menu is drawn: inside the menu (pull-down), or as the lifted item above it (long press). */
enum class MenuHeaderMode { INLINE, LIFTED }

val LocalMenuHeaderMode = staticCompositionLocalOf { MenuHeaderMode.INLINE }

private object PreviewSlot

private object CardSlot

/**
 * The iOS menu (pull-down and context menu), opened from a button ([anchor]) or from the last press ([PressPoint]).
 * A [MenuSheet]-sized list: [width] (250 dp) wide, 13 dp corners, the pop-up material with a soft shadow, laid out
 * below the anchor (above when there is no room), scrolling inside when taller than the screen. It springs out of the
 * press point and fades away. A long press ([longPress], the finger still down when it opens) also blurs and dims the
 * app behind it and shows [header] as the lifted item above the menu; otherwise the header is the first section of the
 * menu and nothing behind is dimmed. Back and a tap beside it close it. [content] goes into a [MenuStack]: rows,
 * [MenuSectionBreak]s (thick separators) and hairlines between rows.
 *
 * [liftFrom] (long press only): the pressed item's bounds on the screen, read while laying out (a state read there
 * moves the lifted item along). The header is then drawn at the item's own place and width, a little larger, so the
 * item itself seems to rise sharp out of the blurred page (a chat message), with the menu right under it (over it
 * near the bottom) along the edge nearer the finger. [liftShape]: the lifted item draws its own surface in this shape
 * (a chat bubble): it rises bare, with only a soft shadow of that shape, instead of on the menu's raised card.
 */
@Composable
fun AuPopupMenu(
    onDismiss: () -> Unit,
    anchor: MenuAnchor? = null,
    width: Dp = IosPop.MenuWidth,
    longPress: Boolean = remember { anchor == null && PressPoint.held() },
    header: (@Composable () -> Unit)? = null,
    liftFrom: (() -> MenuAnchor?)? = null,
    liftShape: Shape? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Au.colors
    val dark = c.dark
    val ios = Au.look.iosMotion
    val scope = rememberCoroutineScope()
    val pop = remember { Animatable(0f) }
    val fade = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    val dismiss by rememberUpdatedState(onDismiss)
    // where it opens from: the anchor, the last press, or the middle of the screen
    val from =
        remember {
            anchor ?: if (PressPoint.fresh()) MenuAnchor(PressPoint.x, PressPoint.y, PressPoint.x, PressPoint.y) else null
        }
    LaunchedEffect(Unit) {
        launch { fade.animateTo(1f, tween(110)) }
        pop.animateTo(1f, PopMotion.menu(ios))
    }
    val close: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                launch { pop.animateTo(0.85f, tween(150)) }
                fade.animateTo(0f, tween(150))
                dismiss()
            }
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        PopupWindowSetup()
        BackHandler(onBack = close)
        val snap = rememberPopupSnapshot()
        CompositionLocalProvider(LocalPopupSnapshot provides snap) {
            Box(Modifier.fillMaxSize().watchPresses()) {
                PopupBackdrop(alpha = { fade.value }, dim = if (longPress) (if (dark) 0.40f else 0.18f) else 0f, blurred = longPress, onTap = close)
                val view = LocalView.current
                val density = androidx.compose.ui.platform.LocalDensity.current
                val insets = WindowInsets.systemBars
                val origin = remember { TransformHolder() }
                val shape = RoundedCornerShape(IosPop.MenuRadius)
                val lifted = longPress && header != null
                val inPlace = lifted && liftFrom != null
                val cardSpot = remember { FloatArray(2) }
                Layout(
                    content = {
                        if (lifted) {
                            Box(
                                Modifier
                                    .layoutId(PreviewSlot)
                                    .graphicsLayer {
                                        val p = pop.value
                                        // in place: it starts at the item's own size and rises a little
                                        val s = if (inPlace) 1f + 0.03f * p else 0.94f + 0.06f * p
                                        scaleX = s
                                        scaleY = s
                                        alpha = fade.value
                                        transformOrigin = if (inPlace) TransformOrigin.Center else TransformOrigin(0.5f, 1f)
                                    }
                                    .then(
                                        if (inPlace && liftShape != null) {
                                            Modifier.shadow(14.dp, liftShape, clip = false, ambientColor = Color.Black.copy(alpha = 0.22f), spotColor = Color.Black.copy(alpha = 0.28f))
                                        } else {
                                            Modifier
                                                .shadow(18.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.30f))
                                                .clip(shape)
                                                .popupMaterial(shape, solid = IosPop.raised(dark), veil = IosPop.raised(dark))
                                                .popupRim(shape)
                                                .popupPane()
                                        },
                                    ),
                            ) { CompositionLocalProvider(LocalMenuHeaderMode provides MenuHeaderMode.LIFTED) { header?.invoke() } }
                        }
                        Box(
                            Modifier
                                .layoutId(CardSlot)
                                .popupSpot(cardSpot)
                                .graphicsLayer {
                                    val p = pop.value
                                    val s = if (PopMotion.simple) 1f else 0.25f + 0.75f * p
                                    scaleX = s
                                    scaleY = s
                                    alpha = (fade.value * 1.4f).coerceAtMost(1f)
                                    transformOrigin = TransformOrigin(origin.x, origin.y)
                                }
                                .shadow(24.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = if (dark) 0.45f else 0.18f), spotColor = Color.Black.copy(alpha = if (dark) 0.55f else 0.22f))
                                .clip(shape)
                                .popupMaterial(shape, at = cardSpot)
                                .popupRim(shape)
                                .popupPane(),
                        ) {
                            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                                MenuStack {
                                    if (!lifted && header != null) {
                                        header()
                                        MenuSectionBreak()
                                    }
                                    PlainScope.content()
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                ) { measurables, cons ->
                    val loc = IntArray(2)
                    view.getLocationOnScreen(loc)
                    val edge = IosPop.Edge.roundToPx()
                    val top = insets.getTop(density) + edge
                    val bottom = cons.maxHeight - insets.getBottom(density) - edge
                    val left = insets.getLeft(density, layoutDirection) + edge
                    val right = cons.maxWidth - insets.getRight(density, layoutDirection) - edge
                    val w = width.roundToPx().coerceAtMost((right - left).coerceAtLeast(1))
                    val gap = 8.dp.roundToPx()
                    val room = (bottom - top).coerceAtLeast(1)
                    // the pressed item's bounds (read here, so a move of the item lays the menu out again)
                    val spot = if (inPlace) liftFrom() else null
                    val pvW = if (spot != null) (spot.right - spot.left).toInt().coerceIn(1, cons.maxWidth) else w
                    val preview = measurables.firstOrNull { it.layoutId == PreviewSlot }?.measure(Constraints(minWidth = pvW, maxWidth = pvW, maxHeight = if (spot != null) room / 2 else room / 3))
                    val pvH = preview?.height ?: 0
                    val card = measurables.first { it.layoutId == CardSlot }.measure(Constraints(minWidth = w, maxWidth = w, maxHeight = (room - pvH - if (preview != null) gap else 0).coerceAtLeast(1)))
                    val cardH = card.height
                    // the anchor in this window's pixels
                    val a = from
                    val ax0 = (a?.left ?: (cons.maxWidth / 2f)) - loc[0]
                    val ax1 = (a?.right ?: (cons.maxWidth / 2f)) - loc[0]
                    val ay0 = (a?.top ?: (cons.maxHeight / 2f)) - loc[1]
                    val ay1 = (a?.bottom ?: (cons.maxHeight / 2f)) - loc[1]
                    val acx = (ax0 + ax1) / 2f
                    val isPoint = a == null || a.right - a.left < 1f
                    // horizontal: a button opens the menu along its nearer edge, a press centres it on the finger
                    var x =
                        when {
                            isPoint -> (acx - w / 2f)
                            acx > cons.maxWidth / 2f -> ax1 - w
                            else -> ax0
                        }.toInt().coerceIn(left, (right - w).coerceAtLeast(left))
                    var cardY: Int
                    var pvY = 0
                    var pvX = x
                    var below = true
                    if (preview != null && spot != null) {
                        // the item stays where it is; the menu goes under it, over it, or both move up from the bottom
                        pvX = (spot.left - loc[0]).toInt().coerceIn(0, (cons.maxWidth - pvW).coerceAtLeast(0))
                        val pvTop = (spot.top - loc[1]).toInt().coerceIn(top, (bottom - pvH).coerceAtLeast(top))
                        if (pvTop + pvH + gap + cardH <= bottom) {
                            pvY = pvTop
                            cardY = pvY + pvH + gap
                        } else if (pvTop - gap - cardH >= top) {
                            pvY = pvTop
                            cardY = pvY - gap - cardH
                            below = false
                        } else {
                            pvY = (bottom - pvH - gap - cardH).coerceAtLeast(top)
                            cardY = pvY + pvH + gap
                        }
                        x = (if (acx > pvX + pvW / 2f) pvX + pvW - w else pvX).coerceIn(left, (right - w).coerceAtLeast(left))
                    } else if (preview != null) {
                        // the lifted item sits at the finger, the menu under it (over it near the bottom)
                        val pvTop0 = (ay0 - pvH / 2f).toInt()
                        if (pvTop0 + pvH + gap + cardH <= bottom) {
                            pvY = pvTop0.coerceAtLeast(top)
                            cardY = pvY + pvH + gap
                        } else if (pvTop0 - gap - cardH >= top) {
                            pvY = pvTop0.coerceAtMost(bottom - pvH)
                            cardY = pvY - gap - cardH
                            below = false
                        } else {
                            pvY = (bottom - pvH - gap - cardH).coerceAtLeast(top)
                            cardY = pvY + pvH + gap
                        }
                    } else {
                        val off = if (isPoint) 10.dp.roundToPx() else 6.dp.roundToPx()
                        val belowY = ay1.toInt() + off
                        val aboveY = ay0.toInt() - off - cardH
                        cardY =
                            when {
                                belowY + cardH <= bottom -> belowY
                                aboveY >= top -> {
                                    below = false
                                    aboveY
                                }
                                else -> (bottom - cardH).coerceAtLeast(top)
                            }
                    }
                    // it grows out of the anchor point (clamped to its own box)
                    origin.x = ((acx - x) / w).coerceIn(0f, 1f)
                    origin.y = if (preview != null) (if (spot != null && !below) 1f else 0f) else if (below) ((ay1 - cardY) / cardH.coerceAtLeast(1)).coerceIn(0f, 1f) else ((ay0 - cardY) / cardH.coerceAtLeast(1)).coerceIn(0f, 1f)
                    layout(cons.maxWidth, cons.maxHeight) {
                        preview?.place(if (spot != null) pvX else x, pvY)
                        card.place(x, cardY)
                    }
                }
            }
        }
    }
}

private class TransformHolder {
    var x = 0.5f
    var y = 0f
}

/** Children of a menu are laid out by the [MenuStack]; weights and alignments do nothing there. */
private object PlainScope : ColumnScope {
    override fun Modifier.weight(weight: Float, fill: Boolean): Modifier = this

    override fun Modifier.align(alignment: Alignment.Horizontal): Modifier = this

    override fun Modifier.alignBy(alignmentLine: androidx.compose.ui.layout.VerticalAlignmentLine): Modifier = this

    override fun Modifier.alignBy(alignmentLineBlock: (androidx.compose.ui.layout.Measured) -> Int): Modifier = this
}

private object BreakTag

/** Starts a new section: an 8 dp thick separator before the next row (none at the very top or bottom). */
@Composable
fun MenuSectionBreak() {
    Box(Modifier.layoutId(BreakTag))
}

private class StackLines {
    var hair = IntArray(0)
    var thick = IntArray(0)
}

/**
 * Stacks menu rows and draws a 1 px hairline between two rows and an 8 dp thick separator where a [MenuSectionBreak]
 * starts a section. Rows of zero height are skipped. Positions are found while laying out (nothing recomposes).
 */
@Composable
fun MenuStack(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val dark = Au.colors.dark
    val hairColor = IosPop.hairline(dark)
    val thickColor = IosPop.thick(dark)
    val lines = remember { StackLines() }
    Layout(
        content = content,
        modifier =
            modifier.drawWithContent {
                val hp = 1f
                for (y in lines.hair) drawRect(hairColor, topLeft = Offset(0f, y.toFloat()), size = Size(size.width, hp))
                val tp = IosPop.SectionGap.toPx()
                for (y in lines.thick) drawRect(thickColor, topLeft = Offset(0f, y.toFloat()), size = Size(size.width, tp))
                drawContent()
            },
    ) { measurables, cons ->
        val loose = cons.copy(minHeight = 0, minWidth = cons.maxWidth.takeIf { cons.hasBoundedWidth } ?: 0)
        val gap = IosPop.SectionGap.roundToPx()
        val n = measurables.size
        val tops = IntArray(n)
        val placeables = arrayOfNulls<androidx.compose.ui.layout.Placeable>(n)
        val hair = IntArray(n)
        var hairN = 0
        val thick = IntArray(n)
        var thickN = 0
        var y = 0
        var seen = false
        var pendingBreak = false
        for (i in 0 until n) {
            val m = measurables[i]
            if (m.layoutId == BreakTag) {
                if (seen) pendingBreak = true
                placeables[i] = m.measure(Constraints.fixed(0, 0))
                tops[i] = y
                continue
            }
            val p = m.measure(loose)
            placeables[i] = p
            if (p.height > 0) {
                if (seen) {
                    if (pendingBreak) {
                        thick[thickN++] = y
                        y += gap
                    } else {
                        hair[hairN++] = y
                    }
                }
                seen = true
                pendingBreak = false
            }
            tops[i] = y
            y += p.height
        }
        lines.hair = hair.copyOf(hairN)
        lines.thick = thick.copyOf(thickN)
        val width = if (cons.hasBoundedWidth) cons.maxWidth else placeables.maxOfOrNull { it?.width ?: 0 } ?: 0
        layout(width, y.coerceIn(cons.minHeight, cons.maxHeight)) {
            for (i in 0 until n) placeables[i]?.place(0, tops[i])
        }
    }
}

/**
 * An iOS menu row: the label (17 sp) with an optional grey [subtitle], an optional [trailing] part and the [icon] at
 * the END (20 dp); at least 44 dp tall. [checked] non-null reserves a leading column with a check mark on the chosen
 * row and exposes the state (a single choice when [radio], else a toggle). [destructive] = red. Pressed = soft fill.
 * [fontFamily] draws the label in that font (a font picker shows every name in its own font).
 */
@Composable
fun AuMenuItem(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    subtitle: String? = null,
    checked: Boolean? = null,
    radio: Boolean = true,
    destructive: Boolean = false,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
    fontFamily: androidx.compose.ui.text.font.FontFamily? = null,
    iconContent: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val c = Au.colors
    val ink = when {
        destructive -> IosPop.red(c.dark)
        tint != Color.Unspecified -> tint
        else -> c.text
    }
    val interactions = remember { MutableInteractionSource() }
    val action =
        when {
            checked != null && radio -> Modifier.selectable(checked, enabled = enabled, role = Role.RadioButton, interactionSource = interactions, indication = null, onClick = onClick)
            checked != null -> Modifier.toggleable(checked, enabled = enabled, role = Role.Checkbox, interactionSource = interactions, indication = null) { onClick() }
            else -> Modifier.clickable(interactions, null, enabled = enabled, role = Role.Button, onClick = onClick)
        }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = IosPop.MenuRow)
            .popPress(interactions)
            .then(action)
            .graphicsLayer { alpha = if (enabled) 1f else 0.35f }
            .padding(start = if (checked != null) 10.dp else 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (checked != null) {
            Box(Modifier.width(26.dp), contentAlignment = Alignment.CenterStart) {
                if (checked) Icon(AuIcons.Check, null, tint = ink, modifier = Modifier.size(18.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(text, style = PopType.item().let { if (fontFamily != null) it.copy(fontFamily = fontFamily) else it }, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) Text(subtitle, style = PopType.itemSub(), color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
        }
        trailing?.invoke(this)
        if (icon != null || iconContent != null) {
            Spacer(Modifier.width(12.dp))
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                if (iconContent != null) iconContent() else Icon(icon!!, null, tint = ink, modifier = Modifier.size(21.dp))
            }
        }
    }
}

/** A grey 13 sp line at the top of a menu or of a section (iOS menu titles). */
@Composable
fun AuMenuLabel(text: String) {
    Text(
        text,
        style = PopType.section(),
        color = Au.colors.muted,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

/**
 * One cell of a [AuMenuPalette]. [active]: the thing it controls is on (a sleep timer that runs): the circle is filled
 * with the accent and the icon takes the colour on the accent, like the active circle of iOS.
 */
@Immutable
class PaletteItem(val icon: ImageVector, val label: String, val enabled: Boolean = true, val active: Boolean = false, val onClick: () -> Unit)

/**
 * Auvalys' action dock (instead of a row of cells inside the list): round control-glass buttons (46 dp, the app's own
 * light-following rim, a 21 dp icon) with a two-line 11 sp label under each, spaced evenly. In an item menu it sits on
 * the item's card (lifted with the item after a long press); elsewhere it is the first section of the menu.
 */
@Composable
fun AuMenuPalette(items: List<PaletteItem>, @Suppress("UNUSED_PARAMETER") columns: Int = 4) {
    if (items.isEmpty()) return
    MenuSectionBreak()
    MenuDockRow(items)
    MenuSectionBreak()
}

/** The buttons of the action dock in one row. */
@Composable
fun MenuDockRow(items: List<PaletteItem>, modifier: Modifier = Modifier) {
    val c = Au.colors
    Row(modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        items.forEach { t ->
            val interactions = remember { MutableInteractionSource() }
            Column(
                Modifier
                    .weight(1f)
                    .clickable(interactions, null, enabled = t.enabled, role = Role.Button, onClick = t.onClick)
                    .semantics { selected = t.active }
                    .graphicsLayer { alpha = if (t.enabled) 1f else 0.35f }
                    .padding(horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(46.dp)
                        .pressScale(interactions, 0.9f, 0.84f)
                        .then(
                            if (t.active) {
                                // on: a solid accent circle
                                Modifier.background(c.accent, androidx.compose.foundation.shape.CircleShape)
                            } else {
                                // on the white card of light mode the glass alone would vanish: a faint ink base under it
                                (if (c.dark) Modifier else Modifier.background(c.text.copy(alpha = 0.07f), androidx.compose.foundation.shape.CircleShape))
                                    .controlGlass(androidx.compose.foundation.shape.CircleShape, c, glass = true, strong = true)
                            },
                        )
                        .popPress(interactions),
                    contentAlignment = Alignment.Center,
                ) { Icon(t.icon, null, tint = if (t.active) c.onAccent else c.text, modifier = Modifier.size(21.dp)) }
                Spacer(Modifier.height(6.dp))
                Text(t.label, style = PopType.tile().copy(fontSize = 11.sp, lineHeight = 13.sp), color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
    }
}

/** The actions a menu's content gives to the item card ([com.auvalys.music.feature.menus.QuickTiles]). */
class MenuDock {
    var items: List<PaletteItem> by mutableStateOf(emptyList())
}

val LocalMenuDock = staticCompositionLocalOf<MenuDock?> { null }

private class AnchorHolder {
    var anchor: MenuAnchor? = null
}

/**
 * An iOS pull-down menu anchored to its parent (put it in the same Box as the button, like a drop-down menu): it opens
 * along the button's nearer edge, below it or above it. [content] = [AuMenuItem]s and [MenuSectionBreak]s.
 */
@Composable
fun AuPullDown(expanded: Boolean, onDismiss: () -> Unit, width: Dp = IosPop.MenuWidth, content: @Composable ColumnScope.() -> Unit) {
    val holder = remember { AnchorHolder() }
    Layout(
        content = {},
        modifier =
            Modifier.onGloballyPositioned { c ->
                val p = c.parentLayoutCoordinates ?: return@onGloballyPositioned
                val tl = p.positionOnScreen()
                holder.anchor = MenuAnchor(tl.x, tl.y, tl.x + p.size.width, tl.y + p.size.height)
            },
    ) { _, _ -> layout(0, 0) {} }
    if (expanded) AuPopupMenu(onDismiss = onDismiss, anchor = holder.anchor, width = width, longPress = false, content = content)
}
