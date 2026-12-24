package com.auvalys.music.feature.you

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

// The full-screen recap story (spec 14.2, v6 "Bidang", b58): one moment per page on one flat colour per page, black or
// white type, one precise shape in a second colour. The next page's colour wipes in from the side it comes from. Tap
// the right 70 % = next, the left 30 % = back, hold = pause (the bars fade while held), swipe sideways = next / back,
// pull down = close. Weak phones ("Mode performa" without smooth motion) get the same pages, still.

private const val PAGE_MS = 5500f

/** The story's route (kept for links): the story of [RecapHolder], going back when it closes. */
@Composable
internal fun RecapStory(scope: ScreenScope) {
    val v = RecapHolder.v6
    if (v == null) {
        LaunchedEffect(Unit) { scope.back() }
        return
    }
    RecapStoryDialog(v, RecapHolder.label, onClose = scope.back)
}

/** The story of [v] as a full-screen dialog over everything; [label] is the recap's title ("Recap kamu 2026"). */
@Composable
internal fun RecapStoryDialog(v: RecapV6, label: String, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        LaunchedEffect(view) {
            (view.parent as? DialogWindowProvider)?.window?.let { w ->
                w.setDimAmount(0f)
                w.setWindowAnimations(0)
            }
        }
        StoryBody(v, label, onClose)
    }
}

@Composable
private fun StoryBody(v: RecapV6, label: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val ui = rememberCoroutineScope()
    val smooth = recapMotion()
    val pages = remember(v) { pagesOf(v) }
    val start = LocalRecapStoryStart.current
    var index by remember { mutableIntStateOf((start?.first ?: 0).coerceIn(0, pages.lastIndex)) }
    var forward by remember { mutableStateOf(true) }
    val progress = remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    // developer samples only: the clock stands still on the chosen page (the chrome stays)
    val frozen = start?.second == true
    var sharing by remember { mutableStateOf(false) }
    val life by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val resumed = life.isAtLeast(Lifecycle.State.RESUMED)
    val shown = remember { Animatable(0f) }
    val drag = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(if (smooth) 300 else 120, easing = FastOutSlowInEasing)) }

    fun close() {
        if (closing) return
        closing = true
        ui.launch {
            shown.animateTo(0f, tween(200))
            onClose()
        }
    }

    fun go(to: Int) {
        when {
            to < 0 -> progress.floatValue = 0f
            to > pages.lastIndex -> progress.floatValue = 1f
            else -> {
                forward = to >= index
                progress.floatValue = 0f
                index = to
            }
        }
    }

    fun share() {
        if (sharing) return
        sharing = true
        ui.launch {
            Posters.shareRecap(context, v)
            sharing = false
        }
    }

    // the page clock: runs only while the story is in front and nothing holds it; the last page stays
    LaunchedEffect(index, held, resumed, sharing) {
        if (held || !resumed || sharing || frozen) return@LaunchedEffect
        var last = -1L
        while (progress.floatValue < 1f) {
            withFrameNanos { now ->
                if (last >= 0) progress.floatValue = (progress.floatValue + (now - last) / 1_000_000f / PAGE_MS).coerceAtMost(1f)
                last = now
            }
        }
        if (index < pages.lastIndex) go(index + 1)
    }

    // the share picture at half size for the last page, made while the first pages play
    val preview by produceState<ImageBitmap?>(null, v) {
        delay(2200)
        value = runCatching { RecapPoster.render(context, v, scale = 0.5f).asImageBitmap() }.getOrNull()
    }

    // the field: the shown page's colour, and the next one wiping in over it from the side the page comes from
    val field = fieldOf(v.palette, pages[index])
    var base by remember { mutableIntStateOf(field) }
    var next by remember { mutableIntStateOf(field) }
    var fromRight by remember { mutableStateOf(true) }
    val sweep = remember { Animatable(1f) }
    LaunchedEffect(index) {
        val target = fieldOf(v.palette, pages[index])
        if (target == next && sweep.value >= 1f) {
            base = target
            return@LaunchedEffect
        }
        base = if (sweep.value >= 0.5f) next else base
        next = target
        fromRight = forward
        if (smooth) {
            sweep.snapTo(0f)
            sweep.animateTo(1f, tween(520, easing = Motion.SheetCurve))
        } else {
            sweep.snapTo(1f)
        }
        base = target
    }
    val ink by animateColorAsState(Color(v.palette.on(field)), tween(if (smooth) 360 else 0), label = "storyInk")
    val chrome by animateFloatAsState(if (held && drag.value == 0f) 0f else 1f, tween(if (held) 220 else 160), label = "storyChrome")
    val hold by animateFloatAsState(if (held && drag.value == 0f) 0.985f else 1f, spring(dampingRatio = 0.8f, stiffness = 600f), label = "storyHold")

    // the status bar icons follow the field
    val view = LocalView.current
    val light = v.palette.lightOn(field)
    LaunchedEffect(light, view) {
        (view.parent as? DialogWindowProvider)?.window?.let { WindowCompat.getInsetsController(it, view).isAppearanceLightStatusBars = !light }
    }

    BackHandler { close() }
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val d = drag.value
                    translationY = d
                    val s = 1f - (d / heightPx).coerceIn(0f, 1f) * 0.1f
                    scaleX = s
                    scaleY = s
                    clip = d > 0f
                    shape = RoundedCornerShape(((d / heightPx) * 240f).coerceAtMost(28f).dp)
                }
                .pointerInput(pages) {
                    val slop = 24f * density.density
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        var long = false
                        var dragging = false
                        var dy = 0f
                        var dx = 0f
                        var taken = false
                        // hold 180 ms = pause, a short tap = next / back, a pull down = close
                        val holdJob = ui.launch {
                            delay(180)
                            long = true
                            held = true
                        }
                        while (true) {
                            val e = awaitPointerEvent()
                            val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) {
                                // a button on the page (close, share) already took this tap
                                taken = ch.isConsumed && !dragging
                                break
                            }
                            val move = ch.positionChange()
                            dy += move.y
                            dx += move.x
                            if (!dragging && dy > slop && abs(dy) > abs(dx)) {
                                dragging = true
                                holdJob.cancel()
                                held = true
                            }
                            if (dragging) {
                                ch.consume()
                                ui.launch { drag.snapTo(dy.coerceAtLeast(0f)) }
                            }
                        }
                        holdJob.cancel()
                        when {
                            taken -> held = false
                            dragging ->
                                if (dy > heightPx * 0.16f) {
                                    close()
                                } else {
                                    ui.launch {
                                        drag.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 500f))
                                        held = false
                                    }
                                }
                            long -> held = false
                            abs(dx) > slop -> {
                                held = false
                                go(if (dx < 0) index + 1 else index - 1)
                            }
                            else -> {
                                held = false
                                go(if (down.position.x < widthPx * 0.3f) index - 1 else index + 1)
                            }
                        }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Color(base))
                if (next != base) {
                    val p = sweep.value
                    if (p < 1f) {
                        val w = size.width * p
                        val left = if (fromRight) size.width - w else 0f
                        clipRect(left = left, right = left + w) { drawRect(Color(next)) }
                    } else {
                        drawRect(Color(next))
                    }
                }
            }
            AnimatedContent(
                targetState = index,
                transitionSpec = {
                    val dir = if (forward) 1 else -1
                    (fadeIn(tween(240, delayMillis = 140)) + slideInHorizontally(tween(520, easing = Motion.SheetCurve)) { dir * it / 14 })
                        .togetherWith(fadeOut(tween(120)))
                },
                label = "storyPage",
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = hold
                    scaleY = hold
                },
            ) { i -> RecapPage(v, pages[i], preview, sharing, ::share) }
            StoryChrome(pages.size, { index }, { progress.floatValue }, ink, label, { close() }, Modifier.graphicsLayer { alpha = chrome })
        }
    }
}
