package com.auvalys.music.ui.player

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.auvalys.music.ui.theme.frameCapped
import com.auvalys.music.ui.theme.smoothstep

/**
 * The move between the cover and the lyrics in the full player (portrait, 7D.2): one motion, both ways, driven by
 * [progress] (0 = the cover, 1 = the lyrics) on a critically damped spring, so a second tap halfway simply turns it
 * round from where it is.
 *
 * The layout follows the wanted state ([open]) at once, in the first frame (the title row gets the 56 dp cover, the
 * small lyric line gives up its place), and every visible change after that is drawn: the title row, the small line
 * and the title text are moved back by graphics-layer offsets that run out with the progress, and the cover itself
 * flies as one picture from its place (full-bleed or card) into the title row's small cover, drawn in its own layer
 * (no measuring or placing while it moves). The cover layer and the lyrics layer both stay composed, each at its own
 * resting size, so neither is measured again when the lyrics open or close, and neither is built at a tap.
 *
 * Order (opening; closing runs it backwards): the flying picture takes the real cover's place in the first frame (the
 * animated cover is hidden and paused at once and comes back with a 160 ms fade after a close, like a resume), the
 * header, scrim and pill fade by 30 % (over the full-bleed cover the scrim and the header are drawn above the flying
 * picture, so it never covers them), the small lyric line by 35 %,
 * the picture shrinks early and glides down to the title row, the lyrics rise 24 dp and fade in between 30 % and 85 %
 * (above the picture, which is drawn over them), the like / more buttons give way to full screen / menu around the
 * middle, and the small cover takes over in the last 4 %. Without a picture to fly (thumbnail hidden by the setting,
 * the playback error view, no picture yet) the cover fades out by 40 % and the small cover fades in from 50 %.
 */
@Stable
internal class LyricsMorph {
    /** The lyrics are wanted: the target of the motion. The layout follows it at once. */
    var open by mutableStateOf(false)
        private set

    /** 0 = cover, 1 = lyrics. Read it only while drawing or in layer blocks. */
    val progress = Animatable(0f)

    // ---- plain fields, read while measuring and drawing ----

    /** How much lower the title row sits with the lyrics open (the small line's 36 dp become a 20 dp gap), in px. */
    var shiftPx = 0f

    /** The title block outside and inside its moving layer, and the small cover in the title row. */
    var titleOuter: LayoutCoordinates? = null
    var titleInner: LayoutCoordinates? = null
    var thumb: LayoutCoordinates? = null

    /** The small cover's box with the lyrics open, in the player's coordinates (kept from the last time it was placed). */
    var thumbRect: Rect? = null
        private set

    /** The big cover's box (the picture part), its corner and full-bleed fade, fixed when a motion starts. */
    var coverRect: Rect? = null
        private set
    var coverRadiusPx = 0f
        private set
    var coverMask = false
        private set

    /** Whether this motion flies a picture (decided when it leaves a resting place). */
    var flies = false
        private set

    /** Whether the playing cover can fly right now (portrait, thumbnail shown, no error view); set by the player. */
    var flightAllowed = false

    /** The small cover was placed again: its box is measured anew the next time it is asked for. */
    var thumbFresh = false

    /** The cover layer's height while the cover shows; kept while the lyrics are open (also in their full screen). */
    var coverRestHeight = 0

    /** Width / height of the full-bleed cover area, for the status scrim drawn above the flying picture (0 = not known yet). */
    var coverAspect by mutableFloatStateOf(0f)

    fun toggle() {
        open = !open
        // the lyrics view goes on screen in this very frame (not one frame later through the effects)
        if (open) LyricsBridge.shown = true
    }

    /** The player was hidden: back to the cover at once (each opening starts like a fresh one). */
    suspend fun reset() {
        open = false
        progress.snapTo(0f)
        flies = false
    }

    /** Runs the motion towards [open]; a new call (the next tap) takes over from the current value and speed. */
    suspend fun run(sheet: PlayerSheetState, target: Boolean) {
        val p = progress.value
        if (p <= 0.0001f || p >= 0.9999f) latch(sheet)
        frameCapped { progress.animateTo(if (target) 1f else 0f, SPRING) }
    }

    /** Decides at a resting place whether this motion flies and where it starts. */
    private fun latch(sheet: PlayerSheetState) {
        thumbFresh = true
        val box = sheet.sheetCoords
        val cover = sheet.coverAt?.invoke()
        val rect =
            if (box != null && cover != null && box.isAttached && cover.isAttached) {
                runCatching { box.localBoundingBoxOf(cover, clipBounds = false) }.getOrNull()?.deflate(sheet.bigCoverInsetPx)
            } else {
                null
            }
        coverRect = rect
        coverRadiusPx = sheet.bigCoverRadiusPx
        coverMask = sheet.bigCoverFullBleed
        flies = flightAllowed && sheet.flightPicture != null && rect != null && rect.width > 1f && rect.height > 1f
    }

    /**
     * The small cover's box with the lyrics open, from the layout alone (the title block's own offset is not in it).
     * Measured again once per motion and whenever it is asked for while the thumbnail is laid out.
     */
    fun thumbBox(sheet: PlayerSheetState): Rect? {
        if (thumbFresh || thumbRect == null) {
            val box = sheet.sheetCoords
            val outer = titleOuter
            val inner = titleInner
            val t = thumb
            if (box != null && outer != null && inner != null && t != null && box.isAttached && outer.isAttached && inner.isAttached && t.isAttached) {
                val origin = box.localPositionOf(outer, Offset.Zero)
                val local = runCatching { inner.localBoundingBoxOf(t, clipBounds = false) }.getOrNull()
                if (local != null && local.width > 1f && local.height > 1f) {
                    thumbRect = local.translate(origin)
                    thumbFresh = false
                }
            }
        }
        return thumbRect
    }

    // ---- what each part does at progress p (opening; closing is the same curve backwards) ----

    /**
     * The real big picture: the flying picture (drawn exactly over it) takes its place as soon as the motion leaves the
     * cover, and gives it back only when the motion is back at rest (a cross-fade would show two pictures of different
     * sizes, the picture shrinks fastest at the start).
     */
    fun picture(p: Float): Float = if (flies && p > 0f) 0f else 1f

    /** The rest of the cover area (header, scrim, pill, card rim and shadow); everything when nothing flies. */
    fun coverChrome(p: Float): Float = if (flies) 1f - smoothstep(p / 0.30f) else 1f - smoothstep(p / 0.40f)

    /** The lyrics: in between 30 % and 85 % (35 % and 85 % without a flight), rising 24 dp. */
    fun lyrics(p: Float): Float = if (flies) smoothstep((p - 0.30f) / 0.55f) else smoothstep((p - 0.35f) / 0.50f)

    /** The small cover of the title row: takes over from the flying picture in the last 4 %. */
    fun thumbAlpha(p: Float): Float = if (flies) smoothstep((p - 0.96f) / 0.04f) else smoothstep((p - 0.50f) / 0.50f)

    fun thumbScale(p: Float): Float = if (flies) 1f else 0.92f + 0.08f * smoothstep((p - 0.50f) / 0.50f)

    /** The small lyric line under the title: out by 35 %. */
    fun smallLine(p: Float): Float = 1f - smoothstep(p / 0.35f)

    /** Like / more (out by 45 %) and full screen / menu (in from 55 %). */
    fun coverButtons(p: Float): Float = 1f - smoothstep(p / 0.45f)

    fun lyricsButtons(p: Float): Float = smoothstep((p - 0.55f) / 0.45f)

    companion object {
        /** Critically damped, settles in about 0.45 s; ends within 0.1 % (no visible snap of the flying picture). */
        val SPRING = spring(dampingRatio = 1f, stiffness = 260f, visibilityThreshold = 0.001f)

        /** How far the lyrics rise while they come in. */
        val RISE = 24.dp

        /** The small cover and the gap after it (56 + 12 dp): how far the title text moves sideways. */
        val THUMB_SPACE = 68.dp
    }
}

/** Measured always, placed only while [gone] says false: a hidden layer is not drawn and takes no touches. */
internal fun Modifier.placedUnless(gone: State<Boolean>): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) { if (!gone.value) placeable.place(0, 0) }
    }

/**
 * Keeps the lyrics layer at its resting height (the one it has with the lyrics open) whatever the layout mode: with
 * the cover shown it is the small line's shift taller than its box, at the top, overhanging the title row while hidden.
 * So the lyrics are never measured again when they open or close.
 */
internal fun Modifier.lyricsResting(morph: LyricsMorph): Modifier =
    layout { measurable, constraints ->
        val h = (constraints.maxHeight + if (morph.open) 0 else Math.round(morph.shiftPx)).coerceAtLeast(0)
        val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, h))
        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, 0) }
    }

/**
 * Keeps the cover layer at the height it has while the cover shows: with the lyrics open (and in their full screen)
 * the box is taller, the cover keeps its size at the top. So the cover is never measured again while the lyrics open,
 * show or close.
 */
internal fun Modifier.coverResting(morph: LyricsMorph): Modifier =
    layout { measurable, constraints ->
        val h =
            if (!morph.open || morph.coverRestHeight <= 0) {
                (constraints.maxHeight - if (morph.open) Math.round(morph.shiftPx) else 0).coerceAtLeast(0).also { if (!morph.open) morph.coverRestHeight = it }
            } else {
                morph.coverRestHeight
            }
        val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, h))
        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, 0) }
    }

/** Takes every touch away from what it wraps while [blocked] says so (a button that is fading out). */
internal fun Modifier.blockTouches(blocked: () -> Boolean): Modifier =
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (blocked()) event.changes.forEach { it.consume() }
            }
        }
    }

/**
 * The flying picture between the big cover and the title row's small cover (see [LyricsMorph]): one full-size drawing
 * in its own layer; a frame only draws the picture again (bitmap shader in a rounded rectangle, centre-cropped to the
 * current box, the full-bleed bottom fade while it leaves the cover). The size shrinks early (1 − (1 − p)²) and the
 * centre follows the progress, so the picture swings down into the title row; the corner goes from the cover's to
 * 12 dp. The small cover's place follows the title row while it moves.
 */
@Composable
internal fun LyricsFlight(morph: LyricsMorph, sheet: PlayerSheetState) {
    val painter = remember { FlightPainter() }
    Spacer(
        Modifier
            .fillMaxSize()
            .graphicsLayer()
            .drawBehind {
                val p = morph.progress.value
                if (p <= 0f || p >= 1f || !morph.flies) return@drawBehind
                val bitmap: Bitmap = sheet.flightPicture ?: return@drawBehind
                val from = morph.coverRect ?: return@drawBehind
                val thumb = morph.thumbBox(sheet) ?: return@drawBehind
                // the title row (and the small cover in it) moves down by the shift while the lyrics come in
                val toTop = thumb.top + morph.shiftPx * (p - 1f)
                val grow = 1f - (1f - p) * (1f - p)
                val w = lerp(from.width, thumb.width, grow).coerceAtLeast(1f)
                val h = lerp(from.height, thumb.height, grow).coerceAtLeast(1f)
                val cx = lerp(from.center.x, thumb.center.x, p)
                val cy = lerp(from.center.y, toTop + thumb.height / 2f, p)
                val radius = lerp(morph.coverRadiusPx, 12.dp.toPx(), grow).coerceIn(0f, minOf(w, h) / 2f)
                // the real cover is hidden while it flies; the small cover takes over in the last 4 %
                val alpha = 1f - smoothstep((p - 0.96f) / 0.04f)
                if (alpha <= 0f) return@drawBehind
                val mask = if (morph.coverMask) 1f - smoothstep(p / 0.5f) else 0f
                drawIntoCanvas { canvas ->
                    painter.draw(canvas.nativeCanvas, bitmap, cx, cy, w, h, radius, 0f, alpha, 0f, mask, 0f)
                }
            },
    )
}

/**
 * The parts of the motion that follow it in small scopes of their own, so the player is not recomposed while it
 * runs: the motion itself, the status-bar icons (light over the full-bleed cover until halfway), and what the lyrics
 * view and the small lyric line need to know (on screen, fully covered).
 */
@Composable
internal fun LyricsMorphEffects(morph: LyricsMorph, sheet: PlayerSheetState, fullBleed: Boolean) {
    LaunchedEffect(morph.open) { morph.run(sheet, morph.open) }
    val firstHalf by remember { derivedStateOf { morph.progress.value < 0.5f } }
    val hero = fullBleed && firstHalf
    SideEffect { sheet.heroShown = hero }
    val shown by remember { derivedStateOf { morph.open || morph.progress.value > 0f } }
    val covered by remember { derivedStateOf { morph.open && morph.progress.value >= 1f } }
    SideEffect {
        LyricsBridge.shown = shown
        LyricsBridge.covered = covered
    }
}
