package com.auvalys.music.feature.ambient

import android.graphics.Bitmap
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.auvalys.music.R
import com.auvalys.music.feature.canvas.AnimatedArtwork
import com.auvalys.music.feature.canvas.OWNER_AMBIENT
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.icons.AuIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Three calm colours of a cover: vibrant glow, dark-vibrant glow, base. */
private data class AmbientColors(val glow: Color, val glow2: Color, val base: Color) {
    companion object {
        val DEFAULT = AmbientColors(Color(0xFF26222E), Color(0xFF1C2A33), Color(0xFF111015))
    }
}

private fun darken(argb: Int, by: Float): Color {
    val r = ((argb shr 16) and 0xFF) * (1 - by)
    val g = ((argb shr 8) and 0xFF) * (1 - by)
    val b = (argb and 0xFF) * (1 - by)
    return Color(r / 255f, g / 255f, b / 255f)
}

/** Picks the colours from a small (96 px) sample of the cover. */
private fun colorsOf(bitmap: Bitmap): AmbientColors {
    val w = bitmap.width
    val h = bitmap.height
    if (w <= 0 || h <= 0) return AmbientColors.DEFAULT
    val px = IntArray(w * h)
    bitmap.getPixels(px, 0, w, 0, 0, w, h)
    var vibrant = 0
    var vibrantScore = -1f
    var dark = 0
    var darkScore = -1f
    var rs = 0L
    var gs = 0L
    var bs = 0L
    var n = 0
    val hsv = FloatArray(3)
    for (i in px.indices step 2) {
        val c = px[i]
        if ((c ushr 24) < 128) continue
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        rs += r
        gs += g
        bs += b
        n++
        android.graphics.Color.RGBToHSV(r, g, b, hsv)
        val s = hsv[1]
        val v = hsv[2]
        if (s > 0.3f && v in 0.45f..0.95f) {
            val score = s * (1f - kotlin.math.abs(v - 0.75f))
            if (score > vibrantScore) {
                vibrantScore = score
                vibrant = c
            }
        }
        if (s > 0.25f && v in 0.15f..0.5f) {
            val score = s * (1f - kotlin.math.abs(v - 0.32f))
            if (score > darkScore) {
                darkScore = score
                dark = c
            }
        }
    }
    if (n == 0) return AmbientColors.DEFAULT
    val avg = (0xFF shl 24) or ((rs / n).toInt() shl 16) or ((gs / n).toInt() shl 8) or (bs / n).toInt()
    return AmbientColors(
        glow = if (vibrantScore >= 0) darken(vibrant, 0.30f) else AmbientColors.DEFAULT.glow,
        glow2 = if (darkScore >= 0) darken(dark, 0.35f) else AmbientColors.DEFAULT.glow2,
        base = darken(avg, 0.62f),
    )
}

@Composable
internal fun AmbientScreen(player: PlayerConnection, onClose: () -> Unit) {
    val context = LocalContext.current
    val item = player.current
    val glass = remember { runCatching { AmbientHooks.glass() }.getOrDefault(true) }

    // closes at once if nothing is connected to the player
    LaunchedEffect(player.controller == null, item == null) {
        if (player.controller != null && item == null) onClose()
        if (player.controller == null) {
            delay(3000)
            if (player.controller == null || player.current == null) onClose()
        }
    }

    var colors by remember { mutableStateOf(AmbientColors.DEFAULT) }
    val art = item?.mediaMetadata?.artworkUri
    LaunchedEffect(art) {
        if (art == null) return@LaunchedEffect
        val bmp =
            withContext(Dispatchers.IO) {
                runCatching {
                    val req = ImageRequest.Builder(context).data(art).size(96).allowHardware(false).build()
                    SingletonImageLoader.get(context).execute(req).image?.toBitmap()
                }.getOrNull()
            }
        if (bmp != null) colors = withContext(Dispatchers.Default) { colorsOf(bmp) }
    }
    val glow by animateColorAsState(colors.glow, tween(1600), label = "glow")
    val glow2 by animateColorAsState(colors.glow2, tween(1600), label = "glow2")
    val base by animateColorAsState(colors.base, tween(1600), label = "base")

    // two big glows drifting slowly: one cycle every 48 s, redrawn about 20 times a second, stopped in background
    var t by remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // simple motion (performance mode): the glows stand still
    val drifting = com.auvalys.music.feature.performance.PerfMode.current.smoothMotion
    LaunchedEffect(lifecycle, drifting) {
        if (!drifting) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val start = System.nanoTime() - (t * 1e9f).toLong()
            while (true) {
                t = (System.nanoTime() - start) / 1e9f
                delay(50)
            }
        }
    }

    var controls by remember { mutableStateOf(true) }
    var touch by remember { mutableIntStateOf(0) }
    LaunchedEffect(controls, touch) {
        if (controls) {
            delay(5000)
            controls = false
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .clickable(remember { MutableInteractionSource() }, indication = null) {
                controls = !controls
                touch++
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(base)
            val phase = (t / 48f) * 2f * PI.toFloat()
            val r = maxOf(size.width, size.height) * 0.75f
            val c1 = Offset(size.width * (0.3f + 0.15f * cos(phase)), size.height * (0.3f + 0.12f * sin(phase * 1f)))
            val c2 = Offset(size.width * (0.7f + 0.15f * sin(phase)), size.height * (0.72f + 0.1f * cos(phase)))
            drawCircle(Brush.radialGradient(listOf(glow, Color.Transparent), center = c1, radius = r), radius = r, center = c1)
            drawCircle(Brush.radialGradient(listOf(glow2, Color.Transparent), center = c2, radius = r), radius = r, center = c2)
            drawRect(Color.Black.copy(alpha = 0.22f))
        }

        BoxWithConstraints(Modifier.fillMaxSize()) {
            val portrait = maxHeight >= maxWidth
            val coverSize: Dp = if (portrait) minOf(maxWidth * 0.8f, maxHeight * 0.48f) else minOf(maxHeight * 0.72f, maxWidth * 0.42f)
            val shape = RoundedCornerShape(if (glass) 28.dp else 10.dp)
            val cover: @Composable () -> Unit = {
                Box(
                    Modifier.size(coverSize).shadow(32.dp, shape, clip = false)
                        .then(if (glass) Modifier.border(0.6.dp, Color.White.copy(alpha = 0.28f), shape) else Modifier),
                ) {
                    AnimatedArtwork(item, Modifier.fillMaxSize(), OWNER_AMBIENT, shape)
                }
            }
            val text: @Composable (Alignment.Horizontal) -> Unit = { align ->
                Column(horizontalAlignment = align) {
                    Text(
                        item?.mediaMetadata?.title?.toString().orEmpty(),
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = if (align == Alignment.CenterHorizontally) TextAlign.Center else TextAlign.Start,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        item?.mediaMetadata?.artist?.toString().orEmpty(),
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(18.dp))
                    AnimatedVisibility(controls, enter = fadeIn(tween(250)), exit = fadeOut(tween(400))) {
                        Transport(player, glass) { touch++ }
                    }
                }
            }
            if (portrait) {
                Column(Modifier.fillMaxSize().padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    cover()
                    Spacer(Modifier.height(28.dp))
                    text(Alignment.CenterHorizontally)
                }
            } else {
                Row(Modifier.fillMaxSize().padding(horizontal = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    cover()
                    Spacer(Modifier.width(36.dp))
                    Box(Modifier.weight(1f)) { text(Alignment.Start) }
                }
            }
        }

        Clock(Modifier.align(Alignment.TopEnd).padding(top = 22.dp, end = 24.dp))

        AnimatedVisibility(controls, enter = fadeIn(tween(250)), exit = fadeOut(tween(400)), modifier = Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 16.dp)) {
            Disc(AuIcons.Close, stringResource(R.string.ambient_close), 44.dp, 20.dp, glass, enabled = true, onClick = onClose)
        }
    }
}

@Composable
private fun Transport(player: PlayerConnection, glass: Boolean, onTouch: () -> Unit) {
    val c = player.controller
    // read so this recomposes on every queue change (PlayerConnection mirrors the session as Compose state)
    player.index
    player.queue
    val canPrev = c?.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS) == true
    val canNext = c?.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT) == true && (c.hasNextMediaItem() || c.repeatMode != Player.REPEAT_MODE_OFF)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        Disc(AuIcons.Previous, stringResource(R.string.ambient_previous), 52.dp, 24.dp, glass, canPrev) {
            onTouch()
            player.previous()
        }
        Disc(
            if (player.isPlaying) AuIcons.Pause else AuIcons.Play,
            stringResource(if (player.isPlaying) R.string.ambient_pause else R.string.ambient_play),
            68.dp,
            32.dp,
            glass,
            c != null,
        ) {
            onTouch()
            player.toggle()
        }
        Disc(AuIcons.Next, stringResource(R.string.ambient_next), 52.dp, 24.dp, glass, canNext) {
            onTouch()
            player.next()
        }
    }
}

/** Glass: a frosted 14 % white disc with a 24 % rim. Flat: a 38 % white ring. */
@Composable
private fun Disc(icon: ImageVector, label: String, size: Dp, iconSize: Dp, glass: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .then(
                if (glass) Modifier.background(Color.White.copy(alpha = 0.14f)).border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                else Modifier.border(1.5.dp, Color.White.copy(alpha = 0.38f), CircleShape),
            )
            .alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(iconSize))
    }
}

/** The time in the system's format, updated on the minute. */
@Composable
private fun Clock(modifier: Modifier) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000 - now % 60_000 + 50)
        }
    }
    val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
    Text(
        DateFormat.format(pattern, now).toString(),
        modifier = modifier,
        color = Color.White.copy(alpha = 0.78f),
        fontSize = 18.sp,
        fontWeight = FontWeight.Medium,
    )
}
