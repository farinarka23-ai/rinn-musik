package com.auvalys.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.isActive

/**
 * One shared spin angle for every spinning cover (mini player record, flying cover): one turn per 14 s while playing,
 * holding its angle on pause.
 */
object CoverSpin {
    val angle = mutableFloatStateOf(0f)

    /** Drives [angle] while [spinning]; call once near the root. */
    @Composable
    fun Drive(spinning: Boolean) {
        LaunchedEffect(spinning) {
            if (!spinning) return@LaunchedEffect
            var last = 0L
            while (isActive) {
                androidx.compose.runtime.withFrameNanos { now ->
                    if (last != 0L) angle.floatValue = (angle.floatValue + (now - last) / 1_000_000_000f * (360f / 14f)) % 360f
                    last = now
                }
            }
        }
    }
}

/**
 * The cover as a small record (spec 6.6): the picture (132 px, centre-cropped) turns with [CoverSpin] and carries the
 * decoration (0.8 dp strokes): a ring at 0.72 r (black 20 %), a ring at 0.54 r (black 14 %), a dark label disc of
 * 0.24 r (black 55 %) with a white 30 % ring, and the spindle hole of 0.09 r (#111113). A 1 dp ring in [ringColor]
 * (the divider colour; white 30 % on the dark mini-player styles) is drawn over it and does not turn. [groove] fades
 * the decoration (the flying cover lowers it while it grows).
 */
@Composable
fun SpinningRecord(
    item: MediaItem?,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = CircleShape,
    groove: () -> Float = { 1f },
    spin: () -> Float = { CoverSpin.angle.floatValue },
    ring: Boolean = true,
    ringColor: Color = Color.Unspecified,
) {
    val c = Au.colors
    val ringInk = if (ringColor.isSpecified) ringColor else c.line
    val context = LocalContext.current
    val uri = item?.mediaMetadata?.artworkUri
    val request = remember(uri) { ImageRequest.Builder(context).data(uri).size(132).build() }
    Box(
        modifier
            .clip(shape)
            .background(c.surfaceHigh)
            .drawWithContent {
                drawContent()
                if (ring) drawCircle(ringInk, radius = size.minDimension / 2f - 0.5.dp.toPx(), center = Offset(size.width / 2f, size.height / 2f), style = Stroke(1.dp.toPx()))
            },
    ) {
        // the picture and its grooves turn as a layer about the centre: a frame of the spin only moves the layer, the
        // cover and the circles are not drawn again
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { rotationZ = spin() }
                .drawWithContent {
                    drawContent()
                    val g = groove().coerceIn(0f, 1f)
                    if (g > 0f) {
                        val r = size.minDimension / 2f
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val stroke = Stroke(0.8.dp.toPx())
                        drawCircle(Color.Black.copy(alpha = 0.20f * g), radius = r * 0.72f, center = center, style = stroke)
                        drawCircle(Color.Black.copy(alpha = 0.14f * g), radius = r * 0.54f, center = center, style = stroke)
                        drawCircle(Color.Black.copy(alpha = 0.55f * g), radius = r * 0.24f, center = center)
                        drawCircle(Color.White.copy(alpha = 0.30f * g), radius = r * 0.24f, center = center, style = stroke)
                        drawCircle(Color(0xFF111113).copy(alpha = g), radius = r * 0.09f, center = center)
                    }
                },
        ) {
            AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}
