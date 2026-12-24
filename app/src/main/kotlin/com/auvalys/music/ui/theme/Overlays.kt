package com.auvalys.music.ui.theme

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.auvalys.music.ui.theme.PressPoint.watchPresses
import kotlinx.coroutines.launch

/** One action of [AuDialog]: [main] = the preferred (semibold) one, [destructive] = red, [cancel] = the cancel one. */
class DialogButton(
    val text: String,
    val main: Boolean = false,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    /** Keep the dialog open after the tap (the caller closes it). */
    val keepOpen: Boolean = false,
    val cancel: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * The app's dialog: the iOS alert of [IosAlert] (the same in Kaca and Datar). [content] goes between the texts and the
 * buttons and fills the pane's width (it pads itself); it never scrolls by itself (the alert scrolls it). [compact]
 * is kept for callers: the old question dialog is an ordinary alert now.
 */
@Composable
fun AuDialog(
    title: String?,
    message: String? = null,
    buttons: List<DialogButton>,
    onDismiss: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    @Suppress("UNUSED_PARAMETER") compact: Boolean = false,
    /** False: a tap beside it and Back do nothing (progress dialogs). */
    dismissible: Boolean = true,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val cancelLabel = androidx.compose.ui.res.stringResource(com.auvalys.music.R.string.look_cancel)
    val actions =
        buttons.map { b ->
            PopAction(
                b.text,
                preferred = b.main,
                destructive = b.destructive,
                cancel = b.cancel || (!b.main && b.text == cancelLabel),
                enabled = b.enabled,
                closes = !b.keepOpen,
                onClick = b.onClick,
            )
        }
    IosAlert(title, message, actions, onDismiss, icon = icon, dismissible = dismissible, bodyPadded = false, body = content)
}

/**
 * The iOS sheet (spec 8.3), used by every option sheet and [com.auvalys.music.ui.components.AuSheet]: a black dim (the
 * page behind no longer sinks, owner 29 Nov 2026); the sheet springs up from below, 38 dp top corners, a 36 x 5 dp grabber,
 * the opaque overlay pane. Its height is its content, at most 92 % of the room under the status bar ([fullHeight]: all
 * of it), scrolling inside. It can be dragged down from anywhere (from a list only once the list is at its top): past a
 * quarter of its height or with a fling it closes, otherwise it springs back. Back and a tap on the dim close it.
 */
@Composable
fun AuMenuSheet(
    onDismiss: () -> Unit,
    scrollable: Boolean = true,
    fullHeight: Boolean = false,
    /** Kept for callers; every sheet has the same grabber now. */
    @Suppress("UNUSED_PARAMETER") smallGrabber: Boolean = false,
    /** A fixed blank between the grabber and the scrolling content. */
    topGap: Dp = 0.dp,
    /** A fixed blank between the scrolling content and the navigation bar; 0 = the inset scrolls with the content. */
    bottomGap: Dp = 0.dp,
    /**
     * The content starts at the pane's top edge and the grabber is drawn over it (a header picture that fills the top
     * of the sheet, under its round corners; the public profile). Nothing else changes: dragging works the same.
     */
    grabberOverContent: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Au.colors
    val dark = c.dark
    val ios = Au.look.iosMotion
    val scope = rememberCoroutineScope()
    val slide = remember { Animatable(0f) } // 1 = fully up
    val drag = remember { Animatable(0f) } // px pulled down
    val fade = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    val dismiss by rememberUpdatedState(onDismiss)
    val sheetH = remember { mutableIntStateOf(0) }
    SheetDepth.Track()
    // the page behind sinks with the sheet's presence
    val presence = remember { { (slide.value - drag.value / sheetH.intValue.coerceAtLeast(1)).coerceIn(0f, 1f) } }
    DisposableEffect(Unit) {
        SheetDepth.push(presence)
        onDispose { SheetDepth.pop(presence) }
    }
    LaunchedEffect(Unit) {
        launch { fade.animateTo(1f, tween(220)) }
        slide.animateTo(1f, PopMotion.sheet(ios))
    }
    fun close() {
        if (closing) return
        closing = true
        scope.launch {
            launch { fade.animateTo(0f, tween(220)) }
            slide.animateTo(0f, tween(250, easing = FastOutLinearInEasing))
            dismiss()
        }
    }
    fun release(velocity: Float) {
        val h = sheetH.intValue.coerceAtLeast(1)
        if (drag.value > h * 0.25f || (velocity > 1400f && drag.value > 0f)) {
            close()
        } else {
            scope.launch { drag.animateTo(0f, spring(dampingRatio = 0.78f, stiffness = 420f)) }
        }
    }
    Dialog(onDismissRequest = { close() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        PopupWindowSetup()
        BackHandler { close() }
        BoxWithConstraints(Modifier.fillMaxSize().watchPresses()) {
            val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val maxH = if (fullHeight) maxHeight - statusTop - 8.dp else (maxHeight - statusTop - navBottom) * 0.92f
            PopupBackdrop(alpha = { fade.value }, dim = IosPop.dim(dark) * 0.85f, onTap = { close() })
            val shape = RoundedCornerShape(topStart = IosPop.SheetRadius, topEnd = IosPop.SheetRadius)
            // a drag on the content follows the finger once the content is at its top
            val connection =
                remember {
                    object : NestedScrollConnection {
                        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                            if (closing || source != NestedScrollSource.UserInput) return Offset.Zero
                            if (available.y < 0f && drag.value > 0f) {
                                val used = maxOf(available.y, -drag.value)
                                scope.launch { drag.snapTo(drag.value + used) }
                                return Offset(0f, used)
                            }
                            return Offset.Zero
                        }

                        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                            if (closing || source != NestedScrollSource.UserInput) return Offset.Zero
                            if (available.y > 0f) {
                                scope.launch { drag.snapTo(drag.value + available.y) }
                                return Offset(0f, available.y)
                            }
                            return Offset.Zero
                        }

                        override suspend fun onPreFling(available: Velocity): Velocity {
                            if (drag.value > 0f) {
                                release(available.y)
                                return available
                            }
                            return Velocity.Zero
                        }
                    }
                }
            val dragState = rememberDraggableState { d -> if (!closing) scope.launch { drag.snapTo((drag.value + d).coerceAtLeast(0f)) } }
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .heightIn(max = maxH)
                    .onSizeChanged { sheetH.intValue = it.height }
                    .graphicsLayer { translationY = (1f - slide.value) * (size.height + 24.dp.toPx()) + drag.value }
                    .shadow(24.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.30f))
                    .overlaySurface(shape, topHighlight = false)
                    .popupRim(shape)
                    .clip(shape)
                    .then(if (grabberOverContent) Modifier.grabberOver(IosPop.grabber(dark)) else Modifier)
                    .draggable(dragState, Orientation.Vertical, onDragStopped = { v -> release(v) })
                    .nestedScroll(connection),
            ) {
                // the grabber
                if (!grabberOverContent) {
                    Box(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 9.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(36.dp, 5.dp).clip(RoundedCornerShape(50)).popLine(IosPop.grabber(dark)))
                    }
                }
                if (topGap > 0.dp) Spacer(Modifier.height(topGap))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .then(if (bottomGap > 0.dp) Modifier else Modifier.navigationBarsPadding()),
                ) { content() }
                if (bottomGap > 0.dp) Spacer(Modifier.navigationBarsPadding().height(bottomGap))
            }
        }
    }
}

/** The sheet's 36 x 5 dp grabber, 6 dp from the top, drawn over the content ([AuMenuSheet] with grabberOverContent). */
private fun Modifier.grabberOver(color: Color): Modifier =
    this.drawWithContent {
        drawContent()
        val w = 36.dp.toPx()
        val h = 5.dp.toPx()
        drawRoundRect(color, topLeft = Offset((size.width - w) / 2f, 6.dp.toPx()), size = Size(w, h), cornerRadius = CornerRadius(h / 2f))
    }
