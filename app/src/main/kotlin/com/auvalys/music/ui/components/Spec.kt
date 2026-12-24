package com.auvalys.music.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Explicit
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.LibraryAddCheck
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.feature.library.GridSize
import com.auvalys.music.feature.library.LibraryPrefs
import com.auvalys.music.graph
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.icons.IconFamily
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.controlGlass as coreControlGlass
import kotlinx.coroutines.launch
import kotlin.math.max

/*
 * The exact values of the old content screens (docs/spec/visual/screens.md, sections 0 and 1): text roles, colour
 * tokens, the in-page control glass, press feedback and the icons the shared blocks need. Screens use these through the
 * blocks in SpecBlocks.kt.
 */

/**
 * Text roles of the old app (spec 0.2), taken from the theme's type scale (core parity): `Ts.rowTitle` = RowTitle 16/22
 * SemiBold, `Ts.secondary` = 14/20 Medium, `Ts.section` = 20/26 Bold, and so on, in the user's font and weight shift.
 */
object Ts {
    val display: TextStyle @Composable get() = Au.type.hero
    val pageTitle: TextStyle @Composable get() = Au.type.headline
    val headline: TextStyle @Composable get() = Au.type.playerHeadline
    val section: TextStyle @Composable get() = Au.type.title
    val rowTitle: TextStyle @Composable get() = Au.type.item
    val rowTitleSmall: TextStyle @Composable get() = Au.type.itemSmall
    val body: TextStyle @Composable get() = Au.type.body
    val secondary: TextStyle @Composable get() = Au.type.small
    val caption: TextStyle @Composable get() = Au.type.caption
    val button: TextStyle @Composable get() = Au.type.button
    val chip: TextStyle @Composable get() = Au.type.chip
    val navLabel: TextStyle @Composable get() = Au.type.label

    /** The iOS-style large title of Beranda, Pustaka, Kamu and Statistik: 34/40 Bold, not shifted (spec 1.1.3). */
    val largeTitle: TextStyle @Composable get() = Au.type.display
}

/** The Horizon colour tokens of spec 0.1, named as the spec names them. */
object Tk {
    val bg: Color @Composable get() = Au.colors.background
    val s1: Color @Composable get() = Au.colors.surface
    val s2: Color @Composable get() = Au.colors.surfaceHigh
    val s3: Color @Composable get() = Au.colors.surfaceHigher
    val ink: Color @Composable get() = Au.colors.text
    val t2: Color @Composable get() = Au.colors.muted
    val t3: Color @Composable get() = Au.colors.faint
    val divider: Color @Composable get() = Au.colors.line
    val danger: Color @Composable get() = Au.colors.error
}

/** Cover side of grid items and shelf cards: "Ukuran sel grid" Besar 128 dp (default) or Kecil 104 dp (spec 1.3.1). */
@Composable
fun gridCoverSize(): Dp {
    val size by LocalContext.current.graph.prefs.state(LibraryPrefs.Grid)
    return if (size == GridSize.SMALL) 104.dp else 128.dp
}

/**
 * The in-page control glass G2 (spec 1.8.4): round buttons over covers, the sort pill, search fields, floating buttons,
 * the segmented track. It does not sample the page: dark pages get white 12 % ([strong] 18 %), light pages ink 7 %
 * under white 46 % (72 %), then a rim (an even ring, a highlight at the top-left and a glint at the bottom-right, all
 * visible 1 dp inside the edge). Datar: a flat surface2 fill clipped to the shape, no border.
 */
@Composable
fun Modifier.controlGlass(shape: Shape, strong: Boolean = false): Modifier =
    this.coreControlGlass(shape, Au.colors, Au.look.glass, strong)

/**
 * Press feedback of spec 1.11.1: the element scales to [scale] while pressed (rows 0.985, cards 0.97, chips 0.95) with
 * a spring (down 0.6 / 900, up 0.55 / 500); with iOS animations 0.05 deeper and a bouncy return (damping 0.32).
 */
@Composable
fun Modifier.springPress(interactions: InteractionSource, scale: Float): Modifier {
    val ios = Au.look.iosMotion
    val target = if (ios) scale - 0.05f else scale
    val anim = remember { Animatable(1f) }
    LaunchedEffect(interactions, target, ios) {
        interactions.interactions.collect { i ->
            when (i) {
                is PressInteraction.Press -> launch { anim.animateTo(target, spring(dampingRatio = 0.6f, stiffness = 900f)) }
                is PressInteraction.Release, is PressInteraction.Cancel ->
                    launch { anim.animateTo(1f, spring(dampingRatio = if (ios) 0.32f else 0.55f, stiffness = 500f)) }
            }
        }
    }
    return this.graphicsLayer {
        val s = anim.value
        scaleX = s
        scaleY = s
    }
}

/** Squash of icon buttons (0.78) with iOS animations only (spec 1.11.2); nothing when the option is off. */
@Composable
fun Modifier.iosSquash(interactions: InteractionSource, scale: Float = 0.78f): Modifier {
    if (!Au.look.iosMotion) return this
    val anim = remember { Animatable(1f) }
    LaunchedEffect(interactions) {
        interactions.interactions.collect { i ->
            when (i) {
                is PressInteraction.Press -> launch { anim.animateTo(scale, spring(dampingRatio = 0.62f, stiffness = 1100f)) }
                is PressInteraction.Release, is PressInteraction.Cancel -> launch { anim.animateTo(1f, spring(dampingRatio = 0.32f, stiffness = 380f)) }
            }
        }
    }
    return this.graphicsLayer {
        scaleX = anim.value
        scaleY = anim.value
    }
}

/**
 * A tap target with the Material ripple in ink (spec 1.11.1) and, when [scale] is given, the press scale. Long press
 * gives the long-press haptic first.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.specClick(
    interactions: MutableInteractionSource,
    scale: Float? = null,
    enabled: Boolean = true,
    bounded: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    val haptic = LocalHapticFeedback.current
    val base = if (scale != null) this.springPress(interactions, scale) else this
    return base.combinedClickable(
        interactionSource = interactions,
        indication = ripple(bounded = bounded, color = Au.colors.text),
        enabled = enabled,
        onClick = onClick,
        onLongClick = onLongClick?.let { l -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); l() } },
    )
}

/**
 * Icons the content screens need that the icon families may not have yet: each is looked up by its old base name in
 * the chosen family first and falls back to the Material Rounded glyph (the "Bulat" family is Material Rounded).
 */
object SpecIcons {
    private fun fam(key: String, fallback: ImageVector): ImageVector = IconFamily.get(key) { fallback }

    val ArrowForward: ImageVector get() = fam("arrow_forward", Icons.AutoMirrored.Rounded.ArrowForward)
    val ArrowUp: ImageVector get() = fam("arrow_upward", Icons.Rounded.ArrowUpward)
    val ArrowDown: ImageVector get() = fam("arrow_downward", Icons.Rounded.ArrowDownward)
    val RadioOn: ImageVector get() = fam("radio_button_checked", Icons.Rounded.RadioButtonChecked)
    val RadioOff: ImageVector get() = fam("radio_button_unchecked", Icons.Rounded.RadioButtonUnchecked)
    val Explicit: ImageVector get() = fam("explicit", Icons.Rounded.Explicit)
    val LibraryAddCheck: ImageVector get() = fam("library_add_check", Icons.Rounded.LibraryAddCheck)
    val LibraryAdd: ImageVector get() = fam("library_add", Icons.Rounded.LibraryAdd)
    val LibraryMusic: ImageVector get() = fam("library_music", Icons.Rounded.LibraryMusic)
    val PlaylistPlay: ImageVector get() = fam("playlist_play", Icons.AutoMirrored.Rounded.PlaylistPlay)
    val QueueMusic: ImageVector get() = fam("queue_music", Icons.AutoMirrored.Rounded.QueueMusic)
    val ArrowTopLeft: ImageVector get() = fam("arrow_top_left", Icons.Rounded.NorthWest)
    val Cached: ImageVector get() = fam("cached", Icons.Rounded.CloudDone)
    val Backup: ImageVector get() = fam("backup", Icons.Rounded.Backup)
    val Offline: ImageVector get() = fam("offline", Icons.Rounded.WifiOff)
    val GridView: ImageVector get() = AuIcons.Grid
    val ListMode: ImageVector get() = AuIcons.ListView
    val Sync: ImageVector get() = fam("sync", Icons.Rounded.Sync)
    val Refresh: ImageVector get() = fam("refresh", Icons.Rounded.Refresh)
    val NavigateNext: ImageVector get() = AuIcons.ChevronRight
    val Language: ImageVector get() = AuIcons.Globe
    val ExpandMore: ImageVector get() = AuIcons.ChevronDown
    val MoreVert: ImageVector get() = AuIcons.More
    val MoreHoriz: ImageVector get() = AuIcons.MoreHoriz
    val Done: ImageVector get() = AuIcons.Check
}
