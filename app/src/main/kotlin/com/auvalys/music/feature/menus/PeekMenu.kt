package com.auvalys.music.feature.menus

import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.border
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.IntSize
import com.auvalys.music.ui.theme.popupMaterial
import com.auvalys.music.ui.theme.popupSpot
import com.auvalys.music.ui.theme.popupRim
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.library.LibIcons
import com.auvalys.music.feature.library.LocalIds
import com.auvalys.music.feature.library.SongRepo
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.Track
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The peek menu of a Home song card (10.12), the iOS context menu: the screen around the card at [anchor] (window
 * pixels) is dimmed (and blurred where the glass rules allow it), and the 250 dp iOS menu springs out of the card below
 * it (above when there is no room). Tapping the card area calls [onCardTap] and closes; tapping elsewhere or Back
 * closes. Labels on the left and icons on the RIGHT in both looks. Home draws its own lifted card (106 %) over the hole.
 */
@Composable
fun PeekMenu(scope: ScreenScope, track: Track, anchor: Rect, @Suppress("UNUSED_PARAMETER") glass: Boolean = Au.look.glass, onCardTap: () -> Unit = {}, onDismiss: () -> Unit) {
    val graph = scope.graph
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val pop = remember { Animatable(0f) }
    val glassIos = Au.look.iosMotion
    val dark = Au.colors.dark
    var screenH by remember { mutableIntStateOf(0) }
    var screenW by remember { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf<MenuDialog?>(null) }
    val stored by remember(track.videoId) { graph.db.songs().observe(track.videoId) }.collectAsState(initial = null)
    LaunchedEffect(Unit) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        pop.animateTo(1f, com.auvalys.music.ui.theme.PopMotion.menu(glassIos))
    }
    BackHandler(onBack = onDismiss)
    dialog?.let { d ->
        MenuDialogHost(scope, d) {
            dialog = null
            onDismiss()
        }
        return
    }
    val snap = com.auvalys.music.ui.theme.rememberPopupSnapshot()
    val isLocal = LocalIds.isLocal(track.videoId)
    val episode = stored?.episode == true
    val liked = stored?.likedAt != null
    val artists = MenuActions.openableArtists(track.artists)
    val spot = remember { FloatArray(2) }
    androidx.compose.runtime.CompositionLocalProvider(com.auvalys.music.ui.theme.LocalPopupSnapshot provides snap) {
        Box(
            Modifier.fillMaxSize().onSizeChanged {
                screenH = it.height
                screenW = it.width
            }.onGloballyPositioned { c ->
                val p = c.positionOnScreen()
                spot[0] = p.x
                spot[1] = p.y
            },
        ) {
            // the dim (over the blurred app where allowed) with a hole for the card
            val dimA = if (snap != null) (if (dark) 0.38f else 0.16f) else 0.45f
            Spacer(
                Modifier
                    .fillMaxSize()
                    .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
                    .drawWithCache {
                        val hole = androidx.compose.ui.graphics.Path().apply {
                            addRect(Rect(Offset.Zero, size))
                            addRect(anchor)
                            fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
                        }
                        onDrawBehind {
                            // the dim follows the opening (spec 18.13)
                            val p = (pop.value / 0.6f).coerceIn(0f, 1f)
                            val img = snap?.image
                            clipPath(hole) {
                                if (img != null && snap != null) {
                                    drawImage(
                                        img,
                                        srcOffset = IntOffset.Zero,
                                        srcSize = IntSize(img.width, img.height),
                                        dstOffset = IntOffset((snap.originX - spot[0]).roundToInt(), (snap.originY - spot[1]).roundToInt()),
                                        dstSize = IntSize(snap.width, snap.height),
                                        alpha = p,
                                        filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                                    )
                                }
                                drawRect(Color.Black.copy(alpha = dimA * p))
                            }
                        }
                    },
            )
            Box(
                Modifier
                    .offset { IntOffset(anchor.left.roundToInt(), anchor.top.roundToInt()) }
                    .size(with(density) { anchor.width.toDp() }, with(density) { anchor.height.toDp() })
                    .clickable(remember { MutableInteractionSource() }, indication = null) {
                        onDismiss()
                        onCardTap()
                    },
            )
            val menuW = with(density) { com.auvalys.music.ui.theme.IosPop.MenuWidth.toPx() }
            val menuH = with(density) { 330.dp.toPx() }
            val gap = with(density) { 10.dp.toPx() }
            val edge = with(density) { 16.dp.toPx() }
            val below = anchor.bottom + gap + menuH < screenH || anchor.top - gap - menuH < 0
            val x = anchor.left.coerceIn(edge, (screenW - menuW - edge).coerceAtLeast(edge))
            val y = if (below) anchor.bottom + gap else anchor.top - gap - menuH
            val shape = RoundedCornerShape(com.auvalys.music.ui.theme.IosPop.MenuRadius)
            val menuSpot = remember { FloatArray(2) }
            Box(
                Modifier
                    .offset { IntOffset(x.roundToInt(), y.roundToInt().coerceAtLeast(0)) }
                    .width(com.auvalys.music.ui.theme.IosPop.MenuWidth)
                    .popupSpot(menuSpot)
                    .graphicsLayer {
                        val s = if (com.auvalys.music.ui.theme.PopMotion.simple) 1f else 0.25f + 0.75f * pop.value
                        scaleX = s
                        scaleY = s
                        alpha = (pop.value * 2.2f).coerceIn(0f, 1f)
                        // grows out of the point under the card's centre
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(((anchor.center.x - x) / menuW).coerceIn(0f, 1f), if (below) 0f else 1f)
                    }
                    .shadow(24.dp, shape, ambientColor = Color.Black.copy(alpha = if (dark) 0.45f else 0.18f), spotColor = Color.Black.copy(alpha = if (dark) 0.55f else 0.22f))
                    .clip(shape)
                    .popupMaterial(shape, at = menuSpot)
                    .popupRim(shape),
            ) {
                com.auvalys.music.ui.theme.MenuStack {
                    PeekRow(com.auvalys.music.ui.components.SpecIcons.PlaylistPlay, stringResource(R.string.menus_play_next)) {
                        onDismiss()
                        MenuActions.playNext(context, scope) { listOf(track) }
                    }
                    PeekRow(com.auvalys.music.ui.components.SpecIcons.QueueMusic, stringResource(R.string.menus_add_to_queue)) {
                        onDismiss()
                        MenuActions.addToQueue(context, scope) { listOf(track) }
                    }
                    PeekRow(LibIcons.PlaylistAdd, stringResource(R.string.menus_add_to_playlist)) { dialog = MenuDialog.AddTo({ listOf(SongRepo.storeOne(graph, track)) }, online = stored == null) }
                    if (!episode) {
                        PeekRow(if (liked) LibIcons.HeartFilled else LibIcons.Heart, stringResource(if (liked) R.string.menus_unlike else R.string.menus_like)) {
                            graph.scope.launch { SongRepo.setLiked(graph, listOf(stored ?: SongRepo.storeOne(graph, track)), !liked) }
                            onDismiss()
                        }
                    }
                    if (!isLocal) {
                        PeekRow(LibIcons.Share, stringResource(R.string.menus_share)) {
                            onDismiss()
                            ShareLinks.send(context, ShareLinks.song(track.videoId), track.title)
                        }
                    }
                    if (artists.size == 1 && !episode) {
                        PeekRow(LibIcons.Person, stringResource(R.string.menus_view_artist)) {
                            onDismiss()
                            scope.open(MenuActions.artistRoute(artists[0].id!!))
                        }
                    }
                    com.auvalys.music.ui.theme.MenuSectionBreak()
                    PeekRow(AuIcons.MoreHoriz, stringResource(R.string.menus_more)) {
                        onDismiss()
                        Menus.open(track)
                    }
                }
            }
        }
    }
}

/** A peek row (spec 18.13): the iOS menu row, the label on the left and the icon on the right. */
@Composable
private fun PeekRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    com.auvalys.music.ui.theme.AuMenuItem(text = label, onClick = onClick, icon = icon)
}
