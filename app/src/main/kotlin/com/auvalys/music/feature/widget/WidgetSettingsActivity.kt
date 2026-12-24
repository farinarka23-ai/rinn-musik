package com.auvalys.music.feature.widget

import com.auvalys.music.core.SafeIntent
import androidx.compose.ui.unit.sp
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.auvalys.music.R
import com.auvalys.music.graph
import com.auvalys.music.ui.components.AuSlider
import com.auvalys.music.ui.components.AuSwitch
import com.auvalys.music.ui.components.Chip
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuvalysTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Per-widget settings (FEATURES.md 24.2): opens when a widget is added (backing out cancels the add) and when the
 * launcher reconfigures it. A live preview at the widget's real size uses the same renderer as the widget.
 */
class WidgetSettingsActivity : ComponentActivity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // exported (the launcher starts it): the extra is read without ever throwing on a hostile Bundle (SEC-12)
        widgetId = SafeIntent.int(intent, AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        // backing out cancels adding the widget
        setResult(Activity.RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val initial = WidgetSettingsStore.load(this, widgetId)
        val size = previewSize()
        setContent {
            AuvalysTheme {
                SettingsScreen(initial, size, widgetId, onDone = ::done, onCancel = ::finish)
            }
        }
    }

    private fun done(options: WidgetOptions) {
        WidgetSettingsStore.save(this, widgetId, options)
        WidgetUpdater.requestIds(this, intArrayOf(widgetId))
        setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }

    /** The widget's size in dp: what the launcher reports, else the entry's minimum size. */
    private fun previewSize(): Pair<Float, Float> {
        val manager = AppWidgetManager.getInstance(this)
        val opts = runCatching { manager.getAppWidgetOptions(widgetId) }.getOrNull()
        val hasSize = opts != null && opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) > 0
        if (hasSize) return WidgetUpdater.sizeOf(this, opts)
        val info = runCatching { manager.getAppWidgetInfo(widgetId) }.getOrNull()
        val d = resources.displayMetrics.density
        return if (info != null) WidgetRenderer.safeSize(info.minWidth / d, info.minHeight / d) else WidgetRenderer.safeSize(250f, 110f)
    }
}

@Composable
private fun SettingsScreen(
    initial: WidgetOptions,
    size: Pair<Float, Float>,
    widgetId: Int,
    onDone: (WidgetOptions) -> Unit,
    onCancel: () -> Unit,
) {
    var o by remember { mutableStateOf(initial) }
    Column(
        Modifier.fillMaxSize().background(Au.colors.background).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.widget_settings_title), style = Au.type.title.copy(fontSize = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = Au.colors.text)
        Preview(o, size, widgetId)
        Text(stringResource(R.string.widget_size_hint), style = Au.type.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), color = Au.colors.muted)
        Options(o) { o = it }
        Box(
            Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(50)).background(Au.colors.accent).clickable { onDone(o) },
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.widget_done), style = Au.type.button, color = Au.colors.onAccent) }
    }
}

/**
 * The widget at its real size, scaled down to fit the screen width minus 72 dp, on a gold backdrop that looks like a
 * home-screen wallpaper (so Clear glass has something to show through).
 */
@Composable
private fun Preview(o: WidgetOptions, size: Pair<Float, Float>, widgetId: Int) {
    val context = LocalContext.current
    var views by remember { mutableStateOf<android.widget.RemoteViews?>(null) }
    var content by remember { mutableStateOf<WidgetContent?>(null) }
    LaunchedEffect(Unit) {
        content =
            withContext(Dispatchers.IO) {
                val now =
                    WidgetHub.now ?: WidgetHub.restore(context) ?: NowPlaying(
                        id = "sample",
                        title = context.getString(R.string.widget_sample_title),
                        artist = context.getString(R.string.widget_sample_artist),
                        artworkUrl = null,
                        playing = true,
                        positionMs = 70_000L,
                        durationMs = 200_000L,
                        liked = false,
                    )
                val streak = runCatching { StreakReader.read(context.graph.db, false) }.getOrNull()?.takeIf { it.days > 0 } ?: StreakInfo(7, true)
                WidgetContent(now, streak, runCatching { WidgetRenderer.loadCover(context, now.artworkUrl) }.getOrNull())
            }
    }
    LaunchedEffect(o, content) {
        val c = content ?: return@LaunchedEffect
        delay(40)
        views = withContext(Dispatchers.Default) { runCatching { WidgetRenderer.build(context, widgetId, o, size.first, size.second, c) }.getOrNull() }
    }
    BoxWithConstraints(
        // the old backdrop: a flat dark-to-light gold gradient card, 24 dp corners, 16 dp padding
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF8E5E1A), Color(0xFFD9A441), Color(0xFFF6DD8E))))
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        val (w, h) = size
        val avail = maxWidth.value
        val scale = (avail / w).coerceAtMost(1f).coerceAtLeast(0.2f)
        Box(Modifier.size((w * scale).dp, (h * scale).dp), contentAlignment = Alignment.Center) {
            Box(Modifier.requiredSize(w.dp, h.dp).graphicsLayer { scaleX = scale; scaleY = scale }) {
                val rv = views
                if (rv != null) {
                    AndroidView(
                        factory = { FrameLayout(it) },
                        update = { frame ->
                            runCatching {
                                frame.removeAllViews()
                                frame.addView(rv.apply(frame.context, frame))
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                // the preview is only a picture: taps must not reach its buttons
                Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null) {})
            }
        }
    }
}

@Composable
private fun Options(o: WidgetOptions, set: (WidgetOptions) -> Unit) {
    Label(R.string.widget_style)
    Chips(
        listOf(
            WidgetOptions.Style.GLASS to R.string.widget_style_glass,
            WidgetOptions.Style.CLEAR_GLASS to R.string.widget_style_clear_glass,
            WidgetOptions.Style.DARK to R.string.widget_style_dark,
            WidgetOptions.Style.LIGHT to R.string.widget_style_light,
            WidgetOptions.Style.COVER_COLOR to R.string.widget_style_cover_color,
        ),
        o.style,
    ) { set(o.copy(style = it)) }
    if (o.usesAccent) {
        Label(R.string.widget_accent)
        Swatches(o.accent) { set(o.copy(accent = it)) }
    }
    if (o.usesOpacity) SliderLine(if (o.style == WidgetOptions.Style.CLEAR_GLASS) R.string.widget_frosting else R.string.widget_opacity, o.opacity, 30..100) { set(o.copy(opacity = it)) }
    SliderLine(R.string.widget_shine, o.shine, 0..100) { set(o.copy(shine = it)) }
    SliderLine(R.string.widget_thickness, o.thickness, 0..100) { set(o.copy(thickness = it)) }
    SliderLine(R.string.widget_corners, o.corners, 0..100) { set(o.copy(corners = it)) }
    if (o.usesFrost) SliderLine(R.string.widget_frost, o.frost, 0..100) { set(o.copy(frost = it)) }
    Label(R.string.widget_cover_shape)
    Chips(
        listOf(
            WidgetOptions.CoverShape.ROUNDED to R.string.widget_shape_rounded,
            WidgetOptions.CoverShape.CIRCLE to R.string.widget_shape_circle,
            WidgetOptions.CoverShape.SQUARE to R.string.widget_shape_square,
        ),
        o.coverShape,
    ) { set(o.copy(coverShape = it)) }
    Label(R.string.widget_text_size)
    Chips(
        listOf(
            WidgetOptions.TextSize.SMALL to R.string.widget_text_small,
            WidgetOptions.TextSize.MEDIUM to R.string.widget_text_medium,
            WidgetOptions.TextSize.LARGE to R.string.widget_text_large,
        ),
        o.textSize,
    ) { set(o.copy(textSize = it)) }
    Label(R.string.widget_play_button)
    Chips(
        listOf(
            WidgetOptions.PlayButton.DISC to R.string.widget_play_disc,
            WidgetOptions.PlayButton.PLAIN to R.string.widget_play_plain,
        ),
        o.playButton,
    ) { set(o.copy(playButton = it)) }
    // switch rows: label left, switch right, no card, no dividers
    SwitchLine(R.string.widget_show_cover, o.showCover) { set(o.copy(showCover = it)) }
    SwitchLine(R.string.widget_show_progress, o.showProgress) { set(o.copy(showProgress = it)) }
    if (o.showProgress) SwitchLine(R.string.widget_show_time, o.showTime) { set(o.copy(showTime = it)) }
    SwitchLine(R.string.widget_show_like, o.showLike) { set(o.copy(showLike = it)) }
    SwitchLine(R.string.widget_show_prev_next, o.showPrevNext) { set(o.copy(showPrevNext = it)) }
    SwitchLine(R.string.widget_show_streak, o.showStreak) { set(o.copy(showStreak = it)) }
}

@Composable
private fun Label(text: Int, first: Boolean = false) {
    Text(stringResource(text), style = Au.type.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = Au.colors.text)
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun <T> Chips(options: List<Pair<T, Int>>, selected: T, onPick: (T) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (value, label) -> Chip(stringResource(label), value == selected) { onPick(value) } }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Swatches(selected: Int?, onPick: (Int?) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Chip(stringResource(R.string.widget_accent_from_cover), selected == null) { onPick(null) }
        WidgetOptions.SWATCHES.forEach { c ->
            val on = selected == c
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Color(c))
                    .border(if (on) 3.dp else 1.dp, if (on) Au.colors.text else Au.colors.line, CircleShape)
                    .clickable { onPick(c) },
            )
        }
    }
}

/** Title and value on one line, the slider under it; the preview follows while dragging. */
@Composable
private fun SliderLine(title: Int, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    var local by remember { mutableFloatStateOf(value.toFloat()) }
    LaunchedEffect(value) { if (kotlin.math.abs(local - value) >= 1f) local = value.toFloat() }
    val latest by androidx.compose.runtime.rememberUpdatedState(onChange)
    LaunchedEffect(Unit) {
        // live preview while dragging, a few times a second at most (each preview is a full CPU redraw)
        androidx.compose.runtime.snapshotFlow { local.roundToInt() }.collect {
            delay(90)
            latest(it)
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(title) + ": ${local.roundToInt()}%", style = Au.type.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = Au.colors.text)
        AuSlider(
            value = local,
            onValueChange = { local = it },
            onValueChangeFinished = { onChange(local.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
        )
    }
}

@Composable
private fun SwitchLine(title: Int, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), style = Au.type.body, color = Au.colors.text, modifier = Modifier.weight(1f))
        AuSwitch(checked = on, onCheckedChange = onChange)
    }
}
