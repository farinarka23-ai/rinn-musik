package com.auvalys.music.feature.lockscreen

import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.media3.common.MediaItem
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.auvalys.music.R
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.feature.island.CoverPalette
import com.auvalys.music.feature.island.IslandColors
import com.auvalys.music.feature.island.LiquidGlass
import com.auvalys.music.feature.lyrics.LyricsActions
import com.auvalys.music.feature.lyrics.LyricsBody
import com.auvalys.music.feature.lyrics.LyricsBodyModel
import com.auvalys.music.feature.lyrics.LyricsDevice
import com.auvalys.music.feature.lyrics.LyricsFonts
import com.auvalys.music.feature.lyrics.LyricsRepository
import com.auvalys.music.feature.lyrics.LyricsState
import com.auvalys.music.feature.lyrics.LyricsIcons
import com.auvalys.music.feature.lyrics.rememberBodyModel
import com.auvalys.music.feature.lyrics.rememberLyricsLook
import com.auvalys.music.feature.lyrics.rememberLyricsTicker
import com.auvalys.music.graph
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.icons.AuIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** The lyrics page over the lock screen (17). Its own task, hidden from recents; failures never reach the app. */
class LockScreenActivity : ComponentActivity() {
    private var player: PlayerConnection? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            if (Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true)
                setTurnScreenOn(false)
            } else {
                @Suppress("DEPRECATION")
                window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
            }
            WindowCompat.setDecorFitsSystemWindows(window, false)
            if (com.auvalys.music.feature.performance.PerfMode.current.highRefresh) preferFastestRefresh()
        } catch (e: RuntimeException) {
            android.util.Log.w("AuvalysLock", "window setup failed", e)
        }
        LockScreenLyrics.attach(this)
        val connection = PlayerConnection(this)
        player = connection
        setContent { LockPage(connection, onUnlock = ::unlock, onClose = ::finish) }
    }

    /** The fastest refresh rate at the current resolution. */
    private fun preferFastestRefresh() {
        if (Build.VERSION.SDK_INT < 30) return
        val d = display ?: return
        val current = d.mode
        val best =
            d.supportedModes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
                .maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    /** Asks the system to dismiss the keyguard; PIN, fingerprint and face stay the system's. */
    private fun unlock() {
        try {
            val km = getSystemService(KeyguardManager::class.java)
            if (km == null || !km.isKeyguardLocked) {
                finish()
                return
            }
            km.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        finish()
                    }
                },
            )
        } catch (_: RuntimeException) {
            finish()
        }
    }

    override fun onDestroy() {
        LockScreenLyrics.attach(null)
        player?.release()
        player = null
        super.onDestroy()
    }
}

@Composable
private fun LockPage(player: PlayerConnection, onUnlock: () -> Unit, onClose: () -> Unit) {
    val density = LocalDensity.current
    val item = player.current
    // the queue emptied: nothing to show
    LaunchedEffect(player.controller, item) {
        if (player.controller != null && item == null) {
            delay(1_500)
            if (player.current == null) onClose()
        }
    }
    val lift = remember { Animatable(0f) }
    val unlockPx = with(density) { 140.dp.toPx() }
    val flingMinPx = with(density) { 35.dp.toPx() }
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onClose)

    Box(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            var tracker = VelocityTracker()
            detectVerticalDragGestures(
                onDragStart = { tracker = VelocityTracker() },
                onVerticalDrag = { change, delta ->
                    tracker.addPosition(change.uptimeMillis, change.position)
                    val v = lift.value
                    // free upward, rubber band downward
                    val next = if (v + delta < 0) v + delta else (v + delta * 0.3f).coerceAtMost(unlockPx * 0.3f)
                    scope.launch { lift.snapTo(next) }
                },
                onDragEnd = {
                    val vy = tracker.calculateVelocity().y
                    if (-lift.value >= unlockPx || (vy < -1600f && -lift.value > flingMinPx)) onUnlock()
                    scope.launch { lift.animateTo(0f, spring(stiffness = 500f)) }
                },
                onDragCancel = { scope.launch { lift.animateTo(0f) } },
            )
        },
    ) {
        LockBackdrop(item)
        Column(
            Modifier.fillMaxSize()
                .graphicsLayer {
                    translationY = lift.value
                    alpha = (1f - abs(lift.value) / (unlockPx * 3)).coerceIn(0.3f, 1f)
                }
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Clock()
            Box(Modifier.weight(1f).fillMaxWidth()) { LockLyrics(player, item) }
            NowPlayingCard(player, item)
            UnlockHint(Modifier.fillMaxWidth().pointerInput(Unit) { detectTapGestures { onUnlock() } })
        }
    }
}

/** The backdrop of one cover: the cover softly blurred (made once, in software) and two colours taken from it. */
private class Backdrop(val soft: ImageBitmap, val top: Color, val bottom: Color)

/** Loads the playing cover once per song; the old backdrop stays until the new one is ready (no blink). */
@Composable
private fun rememberBackdrop(item: MediaItem?): Backdrop? {
    val context = LocalContext.current
    val uri = item?.mediaMetadata?.artworkUri
    var current by remember { mutableStateOf<Backdrop?>(null) }
    LaunchedEffect(uri) {
        if (uri == null) return@LaunchedEffect
        val bitmap =
            try {
                val req = ImageRequest.Builder(context).data(uri).size(128).allowHardware(false).build()
                (SingletonImageLoader.get(context).execute(req) as? SuccessResult)?.image?.toBitmap()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: return@LaunchedEffect
        val made =
            withContext(Dispatchers.Default) {
                runCatching {
                    val pal = CoverPalette.of(bitmap)
                    val top = IslandColors.blend(pal.vibrant ?: pal.dominant, android.graphics.Color.BLACK, 0.42f)
                    val bottom = IslandColors.blend(pal.dark, android.graphics.Color.BLACK, 0.6f)
                    Backdrop(LiquidGlass.softCover(bitmap, 96, 7).asImageBitmap(), Color(top), Color(bottom))
                }.getOrNull()
            }
        if (made != null) current = made
    }
    return current
}

/** The backdrop's slow turn, breathing and drift. */
private class BackdropMotion(val turn: State<Float>, val breathe: State<Float>, val drift: State<Float>)

@Composable
private fun rememberBackdropMotion(): BackdropMotion {
    val t = rememberInfiniteTransition(label = "backdrop")
    val turn = t.animateFloat(0f, 360f, infiniteRepeatable(tween(80_000, easing = LinearEasing)), label = "turn")
    val breathe = t.animateFloat(1.0f, 1.14f, infiniteRepeatable(tween(12_000), RepeatMode.Reverse), label = "breathe")
    val drift = t.animateFloat(0f, 1f, infiniteRepeatable(tween(23_000), RepeatMode.Reverse), label = "drift")
    return remember(turn, breathe, drift) { BackdropMotion(turn, breathe, drift) }
}

/**
 * Cover colours, and over them the cover softly blurred, drifting and turning (80 s per turn, 12 s breathing), under a
 * darkening gradient. The blur is made once per cover in software, so Android 8 to 11 look the same as newer phones
 * and nothing is blurred per frame.
 */
@Composable
private fun LockBackdrop(item: MediaItem?) {
    val back = rememberBackdrop(item)
    // simple motion (performance mode): the picture stands still, nothing runs every frame
    val motion = if (com.auvalys.music.feature.performance.PerfMode.current.smoothMotion) rememberBackdropMotion() else null
    val top = animateColorAsState(back?.top ?: Color(0xFF1B1D26), tween(900), label = "top")
    val bottom = animateColorAsState(back?.bottom ?: Color(0xFF07080B), tween(900), label = "bottom")
    BoxWithConstraints(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(listOf(top.value, bottom.value))) }, contentAlignment = Alignment.Center) {
        // a square as big as the screen's diagonal, so turning never shows an edge
        val side = sqrt(maxWidth.value * maxWidth.value + maxHeight.value * maxHeight.value).dp
        Crossfade(back?.soft, animationSpec = tween(900), label = "cover") { img ->
            if (img != null) {
                Image(
                    img,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier.requiredSize(side).graphicsLayer {
                            val drift = motion?.drift?.value ?: 0.5f
                            rotationZ = motion?.turn?.value ?: 0f
                            scaleX = motion?.breathe?.value ?: 1.07f
                            scaleY = motion?.breathe?.value ?: 1.07f
                            translationX = (drift - 0.5f) * size.width * 0.06f
                            translationY = (0.5f - drift) * size.height * 0.04f
                            alpha = 0.9f
                        },
                )
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x73000000), Color(0x8C000000), Color(0xD1000000)))))
}

@Composable
private fun Clock() {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000 - now % 60_000 + 50)
        }
    }
    val inter = remember { LyricsFonts.byName(context, "inter") }
    val time = remember(now) { DateFormat.getTimeFormat(context).format(Date(now)) }
    val date = remember(now) { DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), now).toString() }
    Column(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(LyricsIcons.Lock, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(6.dp))
        val shade = Shadow(Color(0x40000000), Offset(0f, 2f), 18f)
        Text(date, style = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.SemiBold, fontFamily = inter, shadow = shade), color = Color.White.copy(alpha = 0.9f))
        Text(time, style = TextStyle(fontSize = 96.sp, fontWeight = FontWeight.Bold, fontFamily = inter, letterSpacing = (-3).sp, shadow = shade), color = Color.White, maxLines = 1)
    }
}

@Composable
private fun LockLyrics(player: PlayerConnection, item: MediaItem?) {
    val context = LocalContext.current
    if (item == null) return
    val repo = remember { LyricsRepository.get(context.graph) }
    // a song without stored lyrics is looked up once
    LaunchedEffect(item.mediaId) { repo.prefetch(item) }
    val state by remember(item.mediaId) { repo.state(item, lookUp = false) }.collectAsState(initial = LyricsState.Loading)
    val lyrics = (state as? LyricsState.Ready)?.lyrics
    if (lyrics == null || !lyrics.synced) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AsyncImage(
                model = item.mediaMetadata.artworkUri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(270.dp).clip(RoundedCornerShape(24.dp)).background(Color(0x22FFFFFF)),
            )
        }
        return
    }
    // same rows as the lyrics view, in white, without romanization or translation and without hand scrolling
    val look = rememberLyricsLook(Color.White).copy(romanAsMain = false)
    val canBlur = remember { LyricsDevice.canBlur(context) }
    val holder = remember { arrayOfNulls<LyricsBodyModel>(1) }
    val ticker = rememberLyricsTicker(player, lyrics.offsetMs, busy = { holder[0]?.busy(System.nanoTime()) == true })
    val plain = remember(lyrics) { lyrics.copy(translation = null) }
    val model = rememberBodyModel(plain, look, ticker, canBlur)
    holder[0] = model
    LyricsBody(
        model,
        remember(model) {
            object : LyricsActions {
                override fun seekToLine(lineStartMs: Long) {
                    player.seekTo((lineStartMs - lyrics.offsetMs).coerceAtLeast(0))
                }
            }
        },
        Modifier.fillMaxSize(),
        handScroll = false,
    )
}

@Composable
private fun NowPlayingCard(player: PlayerConnection, item: MediaItem?) {
    item ?: return
    val meta = item.mediaMetadata
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp))
            .background(Brush.verticalGradient(listOf(Color(0x2EFFFFFF), Color(0x14FFFFFF))))
            .drawWithContent {
                // a top sheen and a lit rim (bright top-left, a glint bottom-right): glass on every Android version
                drawRect(Brush.verticalGradient(0f to Color(0x1FFFFFFF), 0.5f to Color.Transparent, endY = size.height))
                drawContent()
                val w = 1.dp.toPx()
                drawRoundRect(
                    Brush.linearGradient(listOf(Color(0x80FFFFFF), Color(0x1AFFFFFF), Color(0x14FFFFFF), Color(0x4DFFFFFF)), start = Offset.Zero, end = Offset(size.width, size.height)),
                    topLeft = Offset(w / 2, w / 2),
                    size = Size(size.width - w, size.height - w),
                    cornerRadius = CornerRadius(26.dp.toPx()),
                    style = Stroke(w),
                )
            }
            .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = meta.artworkUri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x22FFFFFF)).border(0.5.dp, Color(0x26FFFFFF), RoundedCornerShape(12.dp)),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(meta.title?.toString().orEmpty(), style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(meta.artist?.toString().orEmpty(), style = TextStyle(fontSize = 14.sp), color = Color.White.copy(alpha = 0.62f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(10.dp))
        Progress(player)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Control(AuIcons.Previous, 30.dp, enabled = true) {
                val c = player.controller
                if (c != null && (c.currentPosition > 3_000 || !c.hasPreviousMediaItem())) c.seekTo(0) else player.previous()
            }
            Control(if (player.isPlaying) AuIcons.Pause else AuIcons.Play, 38.dp, enabled = true) { player.toggle() }
            Control(AuIcons.Next, 30.dp, enabled = player.index < player.queue.lastIndex) { player.next() }
        }
    }
}

@Composable
private fun Control(icon: ImageVector, size: Dp, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(52.dp).clip(RoundedCornerShape(50)).clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(size))
    }
}

/** A thin progress line: tap or drag to seek; elapsed and remaining time below. */
@Composable
private fun Progress(player: PlayerConnection) {
    var pos by remember { mutableLongStateOf(player.positionMs()) }
    var drag by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(player) {
        while (true) {
            pos = player.positionMs()
            delay(500)
        }
    }
    val dur = player.durationMs.coerceAtLeast(1)
    val p = drag ?: (pos.toFloat() / dur).coerceIn(0f, 1f)
    Box(
        Modifier.fillMaxWidth().height(22.dp)
            .pointerInput(dur) { detectTapGestures { o -> player.seekTo((o.x / size.width * dur).toLong()) } }
            .pointerInput(dur) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> drag = (o.x / size.width).coerceIn(0f, 1f) },
                    onHorizontalDrag = { change, _ -> drag = (change.position.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = {
                        drag?.let { player.seekTo((it * dur).toLong()) }
                        drag = null
                    },
                    onDragCancel = { drag = null },
                )
            }
            .drawBehind {
                val h = (if (drag != null) 6.dp else 4.dp).toPx()
                val y = size.height / 2 - h / 2
                drawRoundRect(Color(0x33FFFFFF), topLeft = Offset(0f, y), size = Size(size.width, h), cornerRadius = CornerRadius(h))
                drawRoundRect(Color(0xEBFFFFFF), topLeft = Offset(0f, y), size = Size(size.width * p, h), cornerRadius = CornerRadius(h))
            },
    )
    Row(Modifier.fillMaxWidth()) {
        val shown = (p * dur).toLong()
        val style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")
        Text(formatTime(shown), style = style, color = Color.White.copy(alpha = 0.7f))
        Spacer(Modifier.weight(1f))
        Text("-" + formatTime((dur - shown).coerceAtLeast(0)), style = style, color = Color.White.copy(alpha = 0.7f))
    }
}

private fun formatTime(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s / 60) % 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec) else String.format(Locale.ROOT, "%d:%02d", m, sec)
}

/** A shimmering "swipe up to unlock" above a bobbing bar; tapping it also unlocks. */
@Composable
private fun UnlockHint(modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "hint")
    val shimmer = t.animateFloat(0f, 1f, infiniteRepeatable(tween(2200, easing = LinearEasing)), label = "shimmer")
    val bob = t.animateFloat(0f, 1f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "bob")
    Column(modifier.padding(top = 6.dp, bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(R.string.lyrics_lock_swipe),
            style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
            color = Color.White,
            modifier = Modifier.graphicsLayer { alpha = 0.45f + 0.4f * sin(shimmer.value * Math.PI.toFloat()) },
        )
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier.graphicsLayer { translationY = -4.dp.toPx() * bob.value }
                .size(width = 120.dp, height = 5.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.8f)),
        )
    }
}
