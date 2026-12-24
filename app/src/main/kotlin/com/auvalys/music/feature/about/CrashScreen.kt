package com.auvalys.music.feature.about

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.auvalys.music.R
import com.auvalys.music.ui.icons.CustomIcons
import com.auvalys.music.ui.theme.IosPop
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** The three buttons of the crash screen's alert. */
internal enum class CrashAnswer { SEND, ALWAYS, NO }

/** Sizes and the one layout rule of the crash screen (plain numbers, so the rule is tested on the JVM). */
internal object CrashLayout {
    /** The content column and the button bar never get wider than this, however large the window. */
    const val MAX_WIDTH_DP = 520
    const val SIDE_PADDING_DP = 24

    /** The open report scrolls inside its own box once it is taller than this. */
    const val DETAILS_MAX_HEIGHT_DP = 280
    const val BUTTON_HEIGHT_DP = 52

    /** Pressed buttons shrink to this and dim to [PRESS_DIM]. */
    const val PRESS_SCALE = 0.97f
    const val PRESS_DIM = 0.8f

    /**
     * Wide and short windows (a phone held sideways): the two buttons stand side by side, so the bar keeps one row of
     * height and the page above it keeps room. Everywhere else they are stacked, full width.
     */
    fun buttonsSideBySide(widthDp: Int, heightDp: Int): Boolean = widthDp >= 480 && heightDp < 520
}

/** The palette of the crash screen: the `:crash` process has no theme, so it follows the phone's light / dark setting by hand. */
@Immutable
private class CrashColors(val dark: Boolean) {
    val page = if (dark) Color(0xFF08090C) else Color(0xFFF2F2F7)
    val ink = if (dark) Color(0xFFF2F4F7) else Color(0xFF0B0B0F)
    val grey = if (dark) Color(0xFFAFB5C2) else Color(0xFF5F636E)
    val box = if (dark) Color(0xFF262A30) else Color(0xFFDADAE0)
    val container = if (dark) Color(0x2EF2F4F7) else Color(0x1A0B0B0F)
    val good = if (dark) Color(0xFF30D158) else Color(0xFF248A3D)
    val line = IosPop.hairline(dark)
    val pressed = IosPop.pressed(dark)
}

/**
 * The crash screen (FEATURES 34.3): a calm page that follows the phone's light / dark setting. From the top: a close X
 * in the corner, then the page that scrolls (the app tile, "Auvalys berhenti", one line, one quiet line about the send
 * of the report, and a "Lihat detail" row that opens the report wrapped inside the page), then the bar with "Buka
 * lagi" and "Bagikan laporan" that never covers anything. With a report to send it also shows the iOS alert that asks
 * first ([ask], only when the user chose to be asked) and, when the automatic send is the default nobody chose
 * ([autoNote]), one quiet line under the status line that says where to turn it off.
 */
@Composable
internal fun CrashScreen(
    report: String,
    status: CrashUi.Send,
    autoNote: Boolean,
    ask: Boolean,
    onAnswer: (CrashAnswer) -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    onReopen: () -> Unit,
    onShare: () -> Unit,
) {
    val dark = isSystemInDarkTheme()
    val c = remember(dark) { CrashColors(dark) }
    var details by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    // an opened report may be taller than the screen: the page follows its growth, so it is seen at once
    LaunchedEffect(details) {
        if (details) withTimeoutOrNull(700) { snapshotFlow { scroll.maxValue }.collect { scroll.scrollTo(it) } }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(c.page)) {
        val sideBySide = CrashLayout.buttonsSideBySide(maxWidth.value.toInt(), maxHeight.value.toInt())
        Column(Modifier.fillMaxSize().systemBarsPadding().displayCutoutPadding()) {
            CrashCloseRow(c, onClose)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier
                        .fillMaxHeight()
                        .widthIn(max = CrashLayout.MAX_WIDTH_DP.dp)
                        .fillMaxWidth()
                        .verticalScroll(scroll)
                        .padding(horizontal = CrashLayout.SIDE_PADDING_DP.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CrashMark(dark)
                    Spacer(Modifier.height(20.dp))
                    Text(
                        stringResource(R.string.look_crash_title),
                        style = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold),
                        color = c.ink,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { heading() },
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.look_crash_text),
                        style = TextStyle(fontSize = 16.sp, lineHeight = 22.sp),
                        color = c.grey,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(12.dp))
                    CrashStatusLine(status, c, onRetry)
                    // the send is automatic because nothing was ever chosen: one quiet line says where to turn it off
                    if (autoNote && status != CrashUi.Send.NONE) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.crash_status_auto),
                            style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, textAlign = TextAlign.Center),
                            color = c.grey,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    CrashDetails(report, details, { details = !details }, c)
                }
            }
            CrashActionBar(c, sideBySide, showLine = scroll.canScrollForward, onReopen = onReopen, onShare = onShare)
        }
    }
    if (ask) {
        CrashAlert(
            stringResource(R.string.crash_ask_title),
            stringResource(R.string.crash_ask_message),
            listOf(
                CrashAlertAction(stringResource(R.string.crash_ask_send), preferred = true) { onAnswer(CrashAnswer.SEND) },
                CrashAlertAction(stringResource(R.string.crash_ask_always)) { onAnswer(CrashAnswer.ALWAYS) },
                CrashAlertAction(stringResource(R.string.crash_ask_no), cancel = true) { onAnswer(CrashAnswer.NO) },
            ),
            dark = dark,
            ink = c.ink,
            onDismiss = { onAnswer(CrashAnswer.NO) },
        )
    }
}

/**
 * iOS press feedback standing on nothing of the app (the app's own press helper reads providers the `:crash` process
 * does not have): the element shrinks to [scale] and dims while a finger is on it, with a spring that never overshoots.
 */
@Composable
private fun Modifier.crashPress(interactions: InteractionSource, scale: Float = CrashLayout.PRESS_SCALE): Modifier {
    val pressed by interactions.collectIsPressedAsState()
    val shrink by animateFloatAsState(if (pressed) scale else 1f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 900f), label = "crash-press-scale")
    val dim by animateFloatAsState(if (pressed) CrashLayout.PRESS_DIM else 1f, tween(90), label = "crash-press-dim")
    return graphicsLayer {
        scaleX = shrink
        scaleY = shrink
        alpha = dim
    }
}

/** The close X in the top-right corner (a 32 dp soft circle inside a 48 dp touch target); it ends the app's task. */
@Composable
private fun CrashCloseRow(c: CrashColors, onClose: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(56.dp)) {
        val interactions = remember { MutableInteractionSource() }
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 4.dp)
                .size(48.dp)
                .crashPress(interactions, 0.9f)
                .clickable(interactions, null, role = Role.Button, onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(32.dp).background(c.container, CircleShape), contentAlignment = Alignment.Center) {
                Icon(CustomIcons.Close, stringResource(R.string.close), tint = c.ink, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/**
 * The app's own tile (72 dp), drawn from the plain drawable resource: no painter, no theme. If the drawable cannot be
 * made, a dark tile with a warning mark is drawn instead, so this screen never fails on its picture. On the near-black
 * dark page the tile gets a hairline edge.
 */
@Composable
private fun CrashMark(dark: Boolean) {
    val context = LocalContext.current
    val tile = remember(context) { runCatching { ContextCompat.getDrawable(context, R.drawable.brand_tile)?.mutate() }.getOrNull() }
    Canvas(Modifier.size(72.dp)) {
        val corner = 12.dp.toPx()
        val drawn =
            tile != null &&
                runCatching {
                    drawIntoCanvas { canvas ->
                        tile.setBounds(0, 0, size.width.roundToInt(), size.height.roundToInt())
                        tile.draw(canvas.nativeCanvas)
                    }
                }.isSuccess
        if (!drawn) drawWarningTile(corner)
        if (dark) {
            val half = 0.5.dp.toPx()
            drawRoundRect(
                Color(0x24FFFFFF),
                topLeft = Offset(half, half),
                size = Size(size.width - 2 * half, size.height - 2 * half),
                cornerRadius = CornerRadius(corner - half),
                style = Stroke(width = 2 * half),
            )
        }
    }
}

private fun DrawScope.drawWarningTile(corner: Float) {
    drawRoundRect(Color(0xFF1C1C1E), cornerRadius = CornerRadius(corner))
    val w = size.width
    val triangle =
        Path().apply {
            moveTo(w * 0.5f, w * 0.26f)
            lineTo(w * 0.74f, w * 0.70f)
            lineTo(w * 0.26f, w * 0.70f)
            close()
        }
    drawPath(triangle, Color.White, style = Stroke(width = w * 0.06f, join = StrokeJoin.Round))
    drawLine(Color.White, Offset(w * 0.5f, w * 0.42f), Offset(w * 0.5f, w * 0.54f), strokeWidth = w * 0.05f, cap = StrokeCap.Round)
    drawCircle(Color.White, radius = w * 0.03f, center = Offset(w * 0.5f, w * 0.62f))
}

/**
 * One quiet line about the report's send: a spinner while it goes, a check once it is there, and a tappable "try again"
 * after a failure. The line fades between states (200 ms), keeps a 24 dp slot so the page does not jump, and is a polite
 * live region so a screen reader says the change without taking the focus.
 */
@Composable
private fun CrashStatusLine(status: CrashUi.Send, c: CrashColors, onRetry: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 24.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = status,
            transitionSpec = { (fadeIn(tween(200)) togetherWith fadeOut(tween(200))).using(SizeTransform(clip = false)) },
            label = "crash-status",
        ) { s ->
            val style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.Center)
            when (s) {
                CrashUi.Send.NONE -> Spacer(Modifier.size(0.dp))
                CrashUi.Send.SENDING ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = c.grey, strokeWidth = 2.dp, trackColor = Color.Transparent, strokeCap = StrokeCap.Round)
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(R.string.crash_status_sending), style = style, color = c.grey)
                    }
                CrashUi.Send.SENT ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Check, null, tint = c.good, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.crash_status_sent), style = style, color = c.grey)
                    }
                CrashUi.Send.FAILED -> {
                    val interactions = remember { MutableInteractionSource() }
                    Row(
                        Modifier
                            .heightIn(min = 44.dp)
                            .crashPress(interactions)
                            .clickable(interactions, null, role = Role.Button, onClick = onRetry),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Refresh, null, tint = c.ink, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.crash_status_failed), style = style.copy(fontWeight = FontWeight.Medium), color = c.ink)
                    }
                }
            }
        }
    }
}

/**
 * The grouped row of an iOS settings list: "Lihat detail" with a chevron that turns 90 degrees. Opened, the report shows
 * under a hairline, wrapped (no sideways scroll), selectable, in monospace; past [CrashLayout.DETAILS_MAX_HEIGHT_DP] it
 * scrolls inside its own box. A screen reader gets a button with the state "opened" / "closed".
 */
@Composable
private fun CrashDetails(report: String, open: Boolean, onToggle: () -> Unit, c: CrashColors) {
    val shape = RoundedCornerShape(16.dp)
    val openText = stringResource(R.string.crash_details_expanded)
    val closedText = stringResource(R.string.crash_details_collapsed)
    Column(Modifier.fillMaxWidth().clip(shape).background(c.box)) {
        val interactions = remember { MutableInteractionSource() }
        val pressed by interactions.collectIsPressedAsState()
        val turn by animateFloatAsState(if (open) 90f else 0f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium), label = "crash-chevron")
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .background(if (pressed) c.pressed else Color.Transparent)
                .semantics { stateDescription = if (open) openText else closedText }
                .clickable(interactions, null, role = Role.Button, onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(if (open) R.string.crash_details_hide else R.string.crash_details_show),
                style = TextStyle(fontSize = 16.sp, lineHeight = 22.sp),
                color = c.ink,
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.Rounded.ChevronRight, null, tint = c.grey, modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = turn })
        }
        AnimatedVisibility(
            visible = open,
            enter = expandVertically(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(200)),
            exit = shrinkVertically(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)) + fadeOut(tween(120)),
        ) {
            Column {
                Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(1.dp).background(c.line))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = CrashLayout.DETAILS_MAX_HEIGHT_DP.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    SelectionContainer {
                        Text(
                            report,
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp),
                            color = c.ink,
                            softWrap = true,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The bar under the page: "Buka lagi" (filled with the ink colour, page-coloured text) and "Bagikan laporan" (the soft
 * tint), 52 dp tall, 14 dp corners. It sits below the scrolling part, never over it; [showLine] draws a hairline on top
 * while the page still has more to show. Stacked, or side by side in a wide and short window.
 */
@Composable
private fun CrashActionBar(c: CrashColors, sideBySide: Boolean, showLine: Boolean, onReopen: () -> Unit, onShare: () -> Unit) {
    val lineAlpha by animateFloatAsState(if (showLine) 1f else 0f, tween(150), label = "crash-bar-line")
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(1.dp).graphicsLayer { alpha = lineAlpha }.background(c.line))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            val bar = Modifier.widthIn(max = CrashLayout.MAX_WIDTH_DP.dp).fillMaxWidth().padding(start = CrashLayout.SIDE_PADDING_DP.dp, end = CrashLayout.SIDE_PADDING_DP.dp, top = 12.dp, bottom = 12.dp)
            if (sideBySide) {
                Row(bar, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CrashButton(stringResource(R.string.look_crash_share), c.container, c.ink, onShare, Modifier.weight(1f))
                    CrashButton(stringResource(R.string.crash_reopen), c.ink, c.page, onReopen, Modifier.weight(1f))
                }
            } else {
                Column(bar, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CrashButton(stringResource(R.string.crash_reopen), c.ink, c.page, onReopen, Modifier.fillMaxWidth())
                    CrashButton(stringResource(R.string.look_crash_share), c.container, c.ink, onShare, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun CrashButton(label: String, fill: Color, textColor: Color, onClick: () -> Unit, modifier: Modifier) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier
            .crashPress(interactions)
            .heightIn(min = CrashLayout.BUTTON_HEIGHT_DP.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(fill)
            .clickable(interactions, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center), color = textColor)
    }
}
