package com.auvalys.music.feature.recognition

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.ui.components.controlGlass
import com.auvalys.music.core.db.RecognitionEntity
import com.auvalys.music.ui.components.PillButton
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * The recognition screen. [requestKey] identifies one opening request: [autostart] and [resultId] are acted on once
 * per key (they survive rotation and coming back from the history without starting again).
 */
@Composable
internal fun RecognizeScreen(
    graph: AppGraph,
    requestKey: String,
    autostart: Boolean,
    resultId: Long?,
    onBack: () -> Unit,
    onHistory: () -> Unit,
    onPlay: suspend (RecognitionEntity) -> Unit,
    onClose: () -> Unit,
    bottomPadding: PaddingValues,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember { RecognitionController(context.applicationContext, graph, scope) }
    var blocked by rememberSaveable { mutableStateOf(false) }

    val askMic =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                blocked = false
                controller.start()
            } else {
                val activity = context.findActivity()
                blocked = activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
                controller.fail(RecognitionFailure.PERMISSION)
            }
        }
    val begin = {
        if (Recognizer.hasMicPermission(context)) {
            controller.start()
        } else {
            runCatching { askMic.launch(Manifest.permission.RECORD_AUDIO) }.onFailure { controller.fail(RecognitionFailure.PERMISSION) }
        }
        Unit
    }

    var handled by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(requestKey) {
        if (handled == requestKey) return@LaunchedEffect
        handled = requestKey
        when {
            resultId != null -> controller.show(resultId)
            autostart -> begin()
        }
    }

    // leaving the screen (or the app) stops the microphone
    DisposableEffect(Unit) { onDispose { controller.reset() } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP && controller.phase == RecognitionPhase.Listening) controller.reset()
            }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    // As on the old page: no page colour of its own (the cover shade shows through), a 64 dp bar with the title from
    // 56 dp, and the content centred between the bar and the navigation bar (the mini player is not counted).
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(AuIcons.Back, null, tint = Au.colors.text) }
            Text(stringResource(R.string.recognition_title), style = Au.type.title, color = Au.colors.text, modifier = Modifier.weight(1f).padding(start = 4.dp))
            IconButton(onClick = onHistory) { Icon(AuIcons.History, stringResource(R.string.recognition_history), tint = Au.colors.text) }
        }
        Box(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(), contentAlignment = Alignment.Center) {
            AnimatedContent(
                targetState = controller.phase,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                contentKey = { it::class },
                label = "phase",
            ) { phase ->
                when (phase) {
                    RecognitionPhase.Ready -> ListenView(listening = false, progress = 0f, onTap = begin, onCancel = {})
                    RecognitionPhase.Listening -> ListenView(listening = true, progress = controller.progress, onTap = {}, onCancel = controller::reset)
                    RecognitionPhase.Processing -> ProcessingView()
                    is RecognitionPhase.Success ->
                        SuccessView(
                            phase.row,
                            onPlay = { scope.launch { onPlay(phase.row) } },
                            onAgain = begin,
                            onClose = onClose,
                        )
                    RecognitionPhase.NoMatch ->
                        MessageView(stringResource(R.string.recognition_no_match), stringResource(R.string.recognition_no_match_hint), stringResource(R.string.recognition_try_again), begin)
                    is RecognitionPhase.Failed -> {
                        val text =
                            when (phase.failure) {
                                RecognitionFailure.PERMISSION -> R.string.recognition_error_permission
                                RecognitionFailure.MICROPHONE -> R.string.recognition_error_microphone
                                RecognitionFailure.NETWORK -> R.string.recognition_error_network
                                RecognitionFailure.BUSY -> R.string.recognition_error_busy
                                RecognitionFailure.UNAVAILABLE -> R.string.recognition_error_unavailable
                                RecognitionFailure.OTHER -> null
                            }
                        if (phase.failure == RecognitionFailure.PERMISSION && blocked) {
                            MessageView(stringResource(R.string.recognition_error), stringResource(text!!), stringResource(R.string.recognition_open_settings)) {
                                openAppSettings(context)
                            }
                        } else {
                            MessageView(stringResource(R.string.recognition_error), text?.let { stringResource(it) }, stringResource(R.string.recognition_try_again), begin)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Ready / listening, as measured on the old page: a 176 dp ring in the in-page control glass (dark: white 12 % with its rim;
 * light: ink 7 % under white 46 %) around a 144 dp disc
 * with the 56 dp microphone, the line 19 dp under the ring. While listening the pulses and the progress ring grow out
 * of it, with the hint and the cancel button under the line.
 */
@Composable
private fun ListenView(listening: Boolean, progress: Float, onTap: () -> Unit, onCancel: () -> Unit) {
    val c = Au.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 24.dp)) {
        Box(Modifier.size(176.dp), contentAlignment = Alignment.Center) {
            if (listening) PulseRings(progress)
            Box(Modifier.size(176.dp).controlGlass(CircleShape))
            Box(
                Modifier
                    .size(144.dp)
                    .clip(CircleShape)
                    .background(if (listening) c.text else c.accent)
                    .clickable(enabled = !listening, onClick = onTap),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AuIcons.Mic,
                    stringResource(R.string.recognition_title),
                    tint = if (listening) c.accent else c.onAccent,
                    modifier = Modifier.size(56.dp),
                )
            }
        }
        Spacer(Modifier.height(19.dp))
        Text(
            stringResource(if (listening) R.string.recognition_listening else R.string.recognition_tap_hint),
            style = Au.type.title,
            color = c.text,
            textAlign = TextAlign.Center,
            modifier = Modifier.offset(y = 0.75.dp),
        )
        if (listening) {
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.recognition_listening_hint), style = Au.type.body, color = c.muted, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            PillButton(stringResource(R.string.recognition_cancel), filled = false, onClick = onCancel)
        }
    }
}

/** Rings that grow out of the disc while listening, and the recording progress around it. */
@Composable
private fun PulseRings(progress: Float) {
    val accent = Au.colors.accent
    val transition = rememberInfiniteTransition(label = "pulse")
    val t by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "t")
    Canvas(Modifier.size(176.dp)) {
        val base = 88.dp.toPx()
        for (k in 0..1) {
            val f = (t + k * 0.5f) % 1f
            drawCircle(accent.copy(alpha = 0.32f * (1f - f)), radius = base * (1f + 0.5f * f))
        }
        val ring = 100.dp.toPx()
        val stroke = 4.dp.toPx()
        drawCircle(accent.copy(alpha = 0.18f), radius = ring, style = Stroke(stroke))
        drawArc(
            accent,
            startAngle = -90f,
            sweepAngle = 360f * progress.coerceIn(0f, 1f),
            useCenter = false,
            topLeft = Offset(center.x - ring, center.y - ring),
            size = Size(ring * 2, ring * 2),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun ProcessingView() {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
        Box(Modifier.size(280.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Au.colors.accent, strokeWidth = 4.dp, modifier = Modifier.size(120.dp))
            Icon(RecognitionIcons.Note, null, tint = Au.colors.text, modifier = Modifier.size(44.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.recognition_processing), style = Au.type.title, color = Au.colors.text)
        Spacer(Modifier.height(80.dp))
    }
}

@Composable
private fun SuccessView(row: RecognitionEntity, onPlay: () -> Unit, onAgain: () -> Unit, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(180.dp).clip(RoundedCornerShape(20.dp)).background(Au.colors.surfaceHigh), contentAlignment = Alignment.Center) {
            Icon(RecognitionIcons.Note, null, tint = Au.colors.faint, modifier = Modifier.size(56.dp))
            AsyncImage(model = row.artworkLargeUrl ?: row.artworkUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(22.dp))
        Text(row.title, style = Au.type.title.copy(fontSize = 23.sp), color = Au.colors.text, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        Text(row.artist, style = Au.type.body.copy(fontSize = 16.sp), color = Au.colors.muted, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        row.album?.let {
            Spacer(Modifier.height(2.dp))
            Text(it, style = Au.type.small, color = Au.colors.faint, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(28.dp))
        PillButton(stringResource(R.string.recognition_play), AuIcons.Play, onClick = onPlay)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.Center) {
            PillButton(stringResource(R.string.recognition_listen_again), filled = false, onClick = onAgain)
            Spacer(Modifier.width(12.dp))
            PillButton(stringResource(R.string.recognition_close), filled = false, onClick = onClose)
        }
    }
}

@Composable
private fun MessageView(title: String, text: String?, button: String, onClick: () -> Unit) {
    Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(120.dp).clip(CircleShape).background(Au.colors.surfaceHigh), contentAlignment = Alignment.Center) {
            Icon(RecognitionIcons.Note, null, tint = Au.colors.muted, modifier = Modifier.size(48.dp))
        }
        Spacer(Modifier.height(20.dp))
        Text(title, style = Au.type.title, color = Au.colors.text, textAlign = TextAlign.Center)
        if (text != null) {
            Spacer(Modifier.height(6.dp))
            Text(text, style = Au.type.body, color = Au.colors.muted, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(24.dp))
        PillButton(button, onClick = onClick)
    }
}

/** Recognition history: newest first; tap searches the song, with delete and clear-all after confirmation. */
@Composable
internal fun RecognitionHistoryScreen(
    graph: AppGraph,
    onBack: () -> Unit,
    onPlay: suspend (RecognitionEntity) -> Unit,
    bottomPadding: PaddingValues,
) {
    val scope = rememberCoroutineScope()
    val rows by remember { graph.db.recognitions().all() }.collectAsState(initial = null)
    var toDelete by remember { mutableStateOf<RecognitionEntity?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    Column(Modifier.fillMaxSize().background(Au.colors.background).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(AuIcons.Back, null, tint = Au.colors.text) }
            Text(stringResource(R.string.recognition_history), style = Au.type.title, color = Au.colors.text, modifier = Modifier.weight(1f))
            if (!rows.isNullOrEmpty()) {
                IconButton(onClick = { confirmClear = true }) {
                    Icon(RecognitionIcons.ClearAll, stringResource(R.string.recognition_clear_all), tint = Au.colors.text)
                }
            }
        }
        val list = rows
        when {
            list == null -> Box(Modifier.weight(1f))
            list.isEmpty() ->
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(bottomPadding).padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(RecognitionIcons.History, null, tint = Au.colors.faint, modifier = Modifier.size(56.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.recognition_history_empty), style = Au.type.body, color = Au.colors.muted, textAlign = TextAlign.Center)
                }
            else ->
                LazyColumn(Modifier.weight(1f), contentPadding = bottomPadding) {
                    items(list, key = { it.id }) { row ->
                        Row(
                            Modifier.fillMaxWidth().clickable { scope.launch { onPlay(row) } }.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(60.dp).clip(RoundedCornerShape(10.dp)).background(Au.colors.surfaceHigh), contentAlignment = Alignment.Center) {
                                Icon(RecognitionIcons.Note, null, tint = Au.colors.faint, modifier = Modifier.size(24.dp))
                                AsyncImage(model = row.artworkUrl ?: row.artworkLargeUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(row.title, style = Au.type.item, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(row.artist, style = Au.type.small, color = Au.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(format.format(Date(row.recognizedAt)), style = Au.type.small, color = Au.colors.faint, maxLines = 1)
                            }
                            IconButton(onClick = { toDelete = row }) {
                                Icon(RecognitionIcons.Trash, stringResource(R.string.recognition_delete), tint = Au.colors.muted, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
        }
    }

    toDelete?.let { row ->
        ConfirmDialog(
            text = stringResource(R.string.recognition_delete_confirm),
            confirm = stringResource(R.string.recognition_delete),
            onConfirm = {
                toDelete = null
                graph.scope.launch { runCatching { graph.db.recognitions().delete(row.id) } }
            },
            onDismiss = { toDelete = null },
        )
    }
    if (confirmClear) {
        ConfirmDialog(
            text = stringResource(R.string.recognition_clear_confirm),
            confirm = stringResource(R.string.recognition_clear_all),
            onConfirm = {
                confirmClear = false
                graph.scope.launch { runCatching { graph.db.recognitions().clear() } }
            },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun ConfirmDialog(text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    // an iOS alert: the question as its title; the caller closes it
    com.auvalys.music.ui.settings.AuAlert(
        text,
        null,
        listOf(
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.recognition_cancel), cancel = true) {},
            com.auvalys.music.ui.settings.DialogAction(confirm, main = true, closes = false, onClick = onConfirm),
        ),
        onDismiss,
    )
}

internal tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    if (context.findActivity() == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
