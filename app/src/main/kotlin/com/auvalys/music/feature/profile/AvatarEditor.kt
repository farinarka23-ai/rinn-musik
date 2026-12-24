package com.auvalys.music.feature.profile

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.LocalPalette
import com.auvalys.music.ui.theme.PopMotion
import com.auvalys.music.ui.theme.PopType
import com.auvalys.music.ui.theme.PopupWindowSetup
import com.auvalys.music.ui.theme.PressPoint.watchPresses
import com.auvalys.music.ui.theme.neutralPalette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min

/** The dim over the picture outside the circle. */
private const val DIM = 0.55f

/** Room for the title above the circle and for the buttons under it. */
private val BAR = 56.dp

/**
 * "Atur foto" (DENGAR-BERSAMA-2.md 3.1): opens after the Photo Picker, full screen over everything. A black page; the
 * picture under a 55 % black dim with a clear circle (a thin light edge) in the middle; the title small at the top;
 * "Batal" and "Pilih" as plain text buttons at the bottom. A pinch zooms around the fingers, a drag moves, a double tap
 * goes between the smallest scale and about 2x at the tap ([AvatarCropBox]); past the limits a short spring brings the
 * picture back when the fingers lift, so the circle never shows a gap. It starts centred at the smallest scale.
 * "Pilih" hands the circle to [ProfilePhoto.upload] (its busy state shows the rest) and closes; "Batal" and Back drop
 * the picture. The picture is decoded once by [AvatarPhoto.load] and recycled when the editor and the upload are done.
 */
@Composable
internal fun AvatarEditor(graph: AppGraph, uri: Uri, onClose: () -> Unit) {
    val context = LocalContext.current
    val ui = rememberCoroutineScope()
    val fade = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    val close by rememberUpdatedState(onClose)
    val picture = remember { mutableStateOf<AvatarPicture?>(null) }
    val leave: () -> Unit = {
        if (!closing) {
            closing = true
            ui.launch {
                fade.animateTo(0f, PopMotion.fadeOut())
                close()
            }
        }
    }
    // read at the end, so a picture that arrives in the last frame is released too
    DisposableEffect(Unit) { onDispose { picture.value?.release() } }
    LaunchedEffect(uri) {
        launch { fade.animateTo(1f, tween(200)) }
        val owner = coroutineContext.job
        val loaded =
            withContext(NonCancellable) {
                val r = AvatarPhoto.load(graph.app, uri)
                // closed while it was decoding
                if (r is AvatarPhoto.Loaded.Ok && !owner.isActive) {
                    r.bitmap.recycle()
                    null
                } else {
                    r
                }
            } ?: return@LaunchedEffect
        when (loaded) {
            is AvatarPhoto.Loaded.Ok -> picture.value = AvatarPicture(loaded.bitmap)
            AvatarPhoto.Loaded.Unreadable -> {
                Toasts.show(context.getString(R.string.profile_photo_unreadable))
                leave()
            }
            AvatarPhoto.Loaded.TooLarge -> {
                Toasts.show(context.getString(R.string.profile_photo_too_large))
                leave()
            }
        }
    }
    Dialog(onDismissRequest = leave, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false)) {
        PopupWindowSetup()
        LightBarIcons()
        BackHandler(onBack = leave)
        // the page is black in both themes: the dark tokens for the texts and the loader
        val palette = Au.colors.let { if (it.dark) it else neutralPalette(dark = true, pureBlack = true) }
        CompositionLocalProvider(LocalPalette provides palette) {
            EditorPage(
                picture = picture.value,
                fade = { fade.value },
                enabled = !closing,
                onCancel = leave,
                onChoose = { p, crop ->
                    ProfilePhoto.upload(graph, p, crop)
                    leave()
                },
            )
        }
    }
}

@Composable
private fun EditorPage(picture: AvatarPicture?, fade: () -> Float, enabled: Boolean, onCancel: () -> Unit, onChoose: (AvatarPicture, CropSquare) -> Unit) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val ui = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = fade() }.background(Color.Black).watchPresses()) {
        // the circle: as wide as the page allows between the bars, centred between them
        val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        val bar = with(density) { BAR.toPx() }
        val margin = with(density) { 16.dp.toPx() }
        val top = safe.getTop(density) + bar
        val bottom = safe.getBottom(density) + bar
        val left = safe.getLeft(density, direction).toFloat()
        val right = safe.getRight(density, direction).toFloat()
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val side = (min(w - left - right, h - top - bottom) - 2 * margin).coerceAtLeast(1f)
        val origin = Offset((left + w - right - side) / 2f, (top + h - bottom - side) / 2f)
        val state = remember(picture, side) { picture?.let { CropState(AvatarCropBox(it.bitmap.width, it.bitmap.height, side), ui) } }
        if (picture != null && state != null) PictureLayer(picture, state, origin)
        CircleMask(origin, side)
        if (state != null) {
            Spacer(Modifier.fillMaxSize().cropGestures(state, origin))
        } else {
            BrandLoader(Modifier.align(Alignment.TopStart).graphicsLayer { translationX = origin.x + side / 2f - size.width / 2f; translationY = origin.y + side / 2f - size.height / 2f }, size = 36.dp)
        }
        Text(
            stringResource(R.string.profile_photo_adjust),
            style = PopType.title(),
            color = Au.colors.text,
            maxLines = 1,
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(safe.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(top = 16.dp, start = 24.dp, end = 24.dp)
                    .semantics { heading() },
        )
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(safe.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EditorButton(stringResource(R.string.look_cancel), preferred = false, enabled = enabled, onClick = onCancel)
            EditorButton(stringResource(R.string.profile_photo_choose), preferred = true, enabled = enabled && state != null) {
                if (picture != null && state != null) onChoose(picture, state.crop())
            }
        }
    }
}

/** The picture drawn once and moved by its layer only (a pinch redraws nothing); white under clear parts, as the photo has. */
@Composable
private fun PictureLayer(picture: AvatarPicture, state: CropState, origin: Offset) {
    val image = remember(picture) { picture.bitmap.asImageBitmap() }
    val white = remember(picture) { picture.bitmap.hasAlpha() }
    val appear = remember(picture) { Animatable(0f) }
    LaunchedEffect(picture) { appear.animateTo(1f, tween(180)) }
    Spacer(
        Modifier
            .layout { measurable, constraints ->
                val p = measurable.measure(Constraints.fixed(image.width, image.height))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    p.placeWithLayer(0, 0) {
                        val f = state.frame
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = f.scale
                        scaleY = f.scale
                        translationX = origin.x + f.x
                        translationY = origin.y + f.y
                        alpha = appear.value
                    }
                }
            }
            .drawBehind {
                if (white) drawRect(Color.White)
                drawImage(image)
            },
    )
}

/** The dim with the clear circle and its thin light edge. */
@Composable
private fun CircleMask(origin: Offset, side: Float) {
    Spacer(
        Modifier.fillMaxSize().drawWithCache {
            val hole =
                Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(Offset.Zero, size))
                    addOval(Rect(origin, Size(side, side)))
                }
            val edge = Stroke(1.dp.toPx())
            val centre = origin + Offset(side / 2f, side / 2f)
            onDrawBehind {
                drawPath(hole, Color.Black.copy(alpha = DIM))
                drawCircle(Color.White.copy(alpha = 0.6f), radius = side / 2f - edge.width / 2f, center = centre, style = edge)
            }
        },
    )
}

/** A plain iOS text button: the ink dims while pressed. */
@Composable
private fun EditorButton(text: String, preferred: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val alpha by animateFloatAsState(if (!enabled) 0.35f else if (pressed) 0.35f else 1f, tween(if (pressed) 40 else 200), label = "press")
    Box(
        Modifier
            .clickable(interactions, null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
    ) {
        Text(text, style = PopType.button(preferred), color = Au.colors.text, maxLines = 1, modifier = Modifier.graphicsLayer { this.alpha = alpha })
    }
}

/** White status and navigation bar icons over the black page. */
@Composable
private fun LightBarIcons() {
    val view = LocalView.current
    LaunchedEffect(view) {
        (view.parent as? DialogWindowProvider)?.window?.let { w ->
            WindowCompat.getInsetsController(w, view).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
    }
}

/** Pinch, drag and double tap over the whole page; points go to [state] relative to the circle at [origin]. */
private fun Modifier.cropGestures(state: CropState, origin: Offset): Modifier =
    this
        .pointerInput(state, origin) { detectTapGestures(onDoubleTap = { state.doubleTap(it - origin) }) }
        .pointerInput(state, origin) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                // a touch catches a picture that is still settling where it is
                state.stop()
                var focal = down.position - origin
                var moving = false
                var zoomSum = 1f
                var panSum = Offset.Zero
                val slop = viewConfiguration.touchSlop
                do {
                    val event = awaitPointerEvent()
                    val zoom = event.calculateZoom()
                    val pan = event.calculatePan()
                    if (!moving) {
                        zoomSum *= zoom
                        panSum += pan
                        moving = abs(1f - zoomSum) * event.calculateCentroidSize(useCurrent = false) > slop || panSum.getDistance() > slop
                    }
                    if (moving) {
                        val c = event.calculateCentroid(useCurrent = true)
                        if (c.isSpecified) {
                            focal = c - origin
                            state.move(zoom, pan, focal)
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } while (event.changes.any { it.pressed })
                state.settle(focal)
            }
        }

/** The editor's frame: moved by the fingers, glided back by a short spring that never overshoots. */
@Stable
private class CropState(val box: AvatarCropBox, private val scope: CoroutineScope) {
    var frame by mutableStateOf(box.initial())
        private set

    private var motion: Job? = null

    /** Where the running glide ends. */
    private var goal: CropFrame? = null

    fun stop() {
        motion?.cancel()
        motion = null
        goal = null
    }

    fun move(zoom: Float, pan: Offset, centroid: Offset) {
        frame = box.gesture(frame, zoom, pan.x, pan.y, centroid.x, centroid.y)
    }

    fun settle(at: Offset) = glide(box.settle(frame, at.x, at.y))

    fun doubleTap(at: Offset) = glide(box.doubleTap(frame, at.x, at.y))

    /** The square "Pilih" uploads: where the picture is coming to rest. */
    fun crop(): CropSquare = box.crop(goal ?: box.settle(frame))

    private fun glide(target: CropFrame) {
        stop()
        val from = frame
        if (abs(from.scale - target.scale) <= target.scale * 1e-4f && abs(from.x - target.x) < 0.5f && abs(from.y - target.y) < 0.5f) {
            frame = target
            return
        }
        goal = target
        motion =
            scope.launch {
                Animatable(0f).animateTo(1f, spring(dampingRatio = 1f, stiffness = 420f)) { frame = AvatarCropBox.lerp(from, target, value) }
                frame = target
                goal = null
            }
    }
}
