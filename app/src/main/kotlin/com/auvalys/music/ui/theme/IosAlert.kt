package com.auvalys.music.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.auvalys.music.R
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.PressPoint.watchPresses
import kotlinx.coroutines.launch

/**
 * One button of an iOS alert. [preferred] = the semibold one, [destructive] = red, [cancel] = sits on the left of two
 * and at the bottom of a stack. [closes] = false keeps the alert open after [onClick].
 */
@Immutable
class PopAction(
    val label: String,
    val preferred: Boolean = false,
    val destructive: Boolean = false,
    val cancel: Boolean = false,
    val enabled: Boolean = true,
    val closes: Boolean = true,
    val onClick: () -> Unit,
)

/** 1 physical pixel. */
@Composable
internal fun hairlineDp(): Dp = (1f / LocalDensity.current.density).dp

/**
 * The iOS alert (every confirm, message and small form dialog): a 270 dp pane (320 dp when it holds a [body]) with
 * 14 dp corners in the pop-up material, centred over a black dim. Bold 17 sp centred title, 13 sp centred message,
 * then the buttons under a hairline: two side by side (the preferred one on the right), one or three and more stacked
 * (cancel at the bottom); 44 dp, 17 sp in the accent, preferred semibold, destructive red. It appears from scale 1.1
 * with a fade and leaves with a fade. Back and a tap beside it close it when [dismissible]. [bodyPadded] = the body
 * gets the 16 dp sides of the texts (false: it fills the pane, e.g. a list of rows).
 */
@Composable
fun IosAlert(
    title: String?,
    message: String?,
    actions: List<PopAction>,
    onDismiss: () -> Unit,
    icon: ImageVector? = null,
    dismissible: Boolean = true,
    bodyPadded: Boolean = true,
    body: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val c = Au.colors
    val dark = c.dark
    val ios = Au.look.iosMotion
    val scope = rememberCoroutineScope()
    val pop = remember { Animatable(0f) }
    val fade = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(Unit) {
        launch { fade.animateTo(1f, PopMotion.fadeIn()) }
        pop.animateTo(1f, PopMotion.alert(ios))
    }
    val close: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                fade.animateTo(0f, PopMotion.fadeOut())
                dismiss()
            }
        }
    }
    // a question without a title reads as the title (17 sp semibold), as iOS alerts are best written
    val shownTitle = title ?: message?.takeIf { body == null }
    val shownMessage = if (title == null && body == null) null else message
    Dialog(
        onDismissRequest = { if (dismissible) close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnBackPress = dismissible, dismissOnClickOutside = false),
    ) {
        PopupWindowSetup()
        val snap = rememberPopupSnapshot()
        CompositionLocalProvider(LocalPopupSnapshot provides snap) {
            Box(Modifier.fillMaxSize().watchPresses(), contentAlignment = Alignment.Center) {
                PopupBackdrop(alpha = { fade.value }, dim = IosPop.dim(dark), onTap = if (dismissible) close else null)
                BoxWithConstraints(Modifier.systemBarsPadding().imePadding().padding(16.dp), contentAlignment = Alignment.Center) {
                    val width = if (body == null) IosPop.AlertWidth else min(IosPop.AlertBodyWidth, maxWidth)
                    val shape = RoundedCornerShape(IosPop.AlertRadius)
                    val spot = remember { FloatArray(2) }
                    Column(
                        Modifier
                            .width(width)
                            .heightIn(max = maxHeight)
                            .popupSpot(spot)
                            .graphicsLayer {
                                val s = if (PopMotion.simple) 1f else 1.1f - 0.1f * pop.value
                                scaleX = s
                                scaleY = s
                                alpha = fade.value
                            }
                            .clip(shape)
                            .popupMaterial(shape, at = spot)
                            .popupRim(shape)
                            .popupPane()
                            .semantics { if (shownTitle != null) paneTitle = shownTitle },
                    ) {
                        val hasText = shownTitle != null || shownMessage != null || icon != null
                        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                            if (hasText) {
                                Column(
                                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 19.dp, bottom = if (body != null) 12.dp else 19.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    if (icon != null) {
                                        Icon(icon, null, tint = c.text.copy(alpha = 0.72f), modifier = Modifier.size(28.dp))
                                        Spacer(Modifier.height(10.dp))
                                    }
                                    if (shownTitle != null) Text(shownTitle, style = PopType.title(), color = c.text, textAlign = TextAlign.Center)
                                    if (shownMessage != null) {
                                        if (shownTitle != null) Spacer(Modifier.height(3.dp))
                                        Text(shownMessage, style = PopType.message(), color = c.text, textAlign = TextAlign.Center)
                                    }
                                }
                            }
                            if (body != null) {
                                Column(
                                    Modifier.fillMaxWidth().then(
                                        if (bodyPadded) Modifier.padding(start = 16.dp, end = 16.dp, top = if (hasText) 0.dp else 16.dp, bottom = 16.dp) else Modifier,
                                    ),
                                ) { body() }
                            }
                        }
                        AlertButtons(actions) { a ->
                            if (a.enabled) {
                                a.onClick()
                                if (a.closes) close()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertButtons(actions: List<PopAction>, onTap: (PopAction) -> Unit) {
    if (actions.isEmpty()) return
    val dark = Au.colors.dark
    val line = IosPop.hairline(dark)
    val px = hairlineDp()
    Box(Modifier.fillMaxWidth().height(px).popLine(line))
    val sideBySide = actions.size == 2 && actions.all { it.label.length <= 15 }
    if (sideBySide) {
        val ordered = actions.sortedBy { if (it.cancel) 0 else if (it.preferred) 2 else 1 }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            AlertCell(ordered[0], Modifier.weight(1f), onTap)
            Box(Modifier.width(px).fillMaxHeight().popLine(line))
            AlertCell(ordered[1], Modifier.weight(1f), onTap)
        }
    } else {
        val ordered = actions.sortedBy { if (it.cancel) 2 else if (it.preferred) 0 else 1 }
        Column(Modifier.fillMaxWidth()) {
            ordered.forEachIndexed { i, a ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(px).popLine(line))
                AlertCell(a, Modifier.fillMaxWidth(), onTap)
            }
        }
    }
}

/** A hairline (or any thin rule) filled with [color]. */
internal fun Modifier.popLine(color: Color): Modifier = this.drawBehind { drawRect(color) }

@Composable
private fun AlertCell(a: PopAction, modifier: Modifier, onTap: (PopAction) -> Unit) {
    val c = Au.colors
    val tint = if (a.destructive) IosPop.red(c.dark) else c.accent
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier
            .heightIn(min = IosPop.AlertButton)
            .popPress(interactions)
            .clickable(interactions, null, enabled = a.enabled, role = Role.Button) { onTap(a) }
            .padding(horizontal = 10.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            a.label,
            style = PopType.button(a.preferred),
            color = if (a.enabled) tint else tint.copy(alpha = 0.3f),
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * One row of an iOS action sheet. [selected] non-null = a choice (a check mark on the chosen one, exposed as selected
 * to TalkBack); [description] = a grey line under the label.
 */
@Immutable
class SheetAction(
    val label: String,
    val selected: Boolean? = null,
    val destructive: Boolean = false,
    val preferred: Boolean = false,
    val enabled: Boolean = true,
    val description: String? = null,
    val onClick: () -> Unit,
)

/**
 * The iOS action sheet (every choice list and option list): bottom-anchored, 8 dp from the edges; a group with 13 dp
 * corners in the pop-up material (an optional grey 13 sp title and message, then 57 dp rows in 20 sp in the accent
 * with hairlines between them, the chosen one semibold with a check mark), an 8 dp gap and a separate "Batal" block.
 * It slides up on a spring over the black dim and slides down when it closes; a tap on a row runs it and closes.
 */
@Composable
fun AuActionSheet(
    title: String?,
    message: String? = null,
    actions: List<SheetAction>,
    onDismiss: () -> Unit,
    cancel: String? = stringResource(R.string.look_cancel),
) {
    val c = Au.colors
    val dark = c.dark
    val ios = Au.look.iosMotion
    val scope = rememberCoroutineScope()
    val slide = remember { Animatable(0f) } // 1 = fully up
    val fade = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(Unit) {
        launch { fade.animateTo(1f, tween(200)) }
        slide.animateTo(1f, PopMotion.sheet(ios))
    }
    val close: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                launch { fade.animateTo(0f, tween(220)) }
                slide.animateTo(0f, tween(240, easing = FastOutLinearInEasing))
                dismiss()
            }
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        PopupWindowSetup()
        val snap = rememberPopupSnapshot()
        CompositionLocalProvider(LocalPopupSnapshot provides snap) {
            Box(Modifier.fillMaxSize().watchPresses()) {
                PopupBackdrop(alpha = { fade.value }, dim = IosPop.dim(dark), onTap = close)
                val height = remember { mutableIntStateOf(0) }
                val extra = with(LocalDensity.current) { 96.dp.toPx() }
                val shift = { (1f - slide.value) * (height.intValue + extra) }
                val shape = RoundedCornerShape(IosPop.ActionRadius)
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .widthIn(max = 520.dp)
                        .fillMaxWidth()
                        .systemBarsPadding()
                        .padding(horizontal = IosPop.Edge)
                        .padding(top = 40.dp, bottom = IosPop.Edge)
                        .onSizeChanged { height.intValue = it.height }
                        .graphicsLayer { translationY = shift() }
                        .popupPane(),
                ) {
                    val scroll = rememberScrollState()
                    Column(Modifier.fillMaxWidth().weight(1f, fill = false).clip(shape).popupMaterial(shape, translationY = shift).popupRim(shape)) {
                        if (title != null || message != null) {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp).semantics { if (title != null) paneTitle = title },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                if (title != null) Text(title, style = PopType.sheetHeader(), color = c.muted, textAlign = TextAlign.Center)
                                if (message != null) Text(message, style = PopType.message(), color = c.muted, textAlign = TextAlign.Center)
                            }
                            Box(Modifier.fillMaxWidth().height(hairlineDp()).popLine(IosPop.hairline(dark)))
                        }
                        val chosen = actions.indexOfFirst { it.selected == true }
                        val rowPx = with(LocalDensity.current) { IosPop.ActionRow.toPx() }
                        LaunchedEffect(chosen) { if (chosen > 2) scroll.scrollTo(((chosen - 2) * rowPx).toInt()) }
                        Column(Modifier.fillMaxWidth().verticalScroll(scroll).selectableGroup()) {
                            actions.forEachIndexed { i, a ->
                                if (i > 0) Box(Modifier.fillMaxWidth().height(hairlineDp()).popLine(IosPop.hairline(dark)))
                                SheetRow(a) {
                                    if (a.enabled) {
                                        a.onClick()
                                        close()
                                    }
                                }
                            }
                        }
                    }
                    if (cancel != null) {
                        Spacer(Modifier.height(IosPop.ActionGap))
                        val raised = IosPop.raised(dark)
                        val interactions = remember { MutableInteractionSource() }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(IosPop.ActionRow)
                                .clip(shape)
                                .popupMaterial(shape, solid = raised, veil = raised.copy(alpha = 0.86f), translationY = shift)
                                .popupRim(shape)
                                .popPress(interactions)
                                .clickable(interactions, null, role = Role.Button, onClick = close),
                            contentAlignment = Alignment.Center,
                        ) { Text(cancel, style = PopType.sheetRow(true), color = c.accent, maxLines = 1) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetRow(a: SheetAction, onTap: () -> Unit) {
    val c = Au.colors
    val tint = if (a.destructive) IosPop.red(c.dark) else c.accent
    val interactions = remember { MutableInteractionSource() }
    val chosen = a.selected == true
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = IosPop.ActionRow)
            .popPress(interactions)
            .then(
                if (a.selected != null) {
                    Modifier.selectable(selected = chosen, enabled = a.enabled, role = Role.RadioButton, interactionSource = interactions, indication = null, onClick = onTap)
                } else {
                    Modifier.clickable(interactions, null, enabled = a.enabled, role = Role.Button, onClick = onTap)
                },
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.padding(horizontal = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                a.label,
                style = PopType.sheetRow(a.preferred || chosen),
                color = if (a.enabled) tint else tint.copy(alpha = 0.3f),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!a.description.isNullOrEmpty()) {
                Text(a.description, style = PopType.itemSub(), color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp))
            }
        }
        if (chosen) Icon(AuIcons.Check, null, tint = tint, modifier = Modifier.align(Alignment.CenterEnd).size(22.dp))
    }
}
