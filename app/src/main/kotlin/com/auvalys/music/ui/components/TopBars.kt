package com.auvalys.music.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.LocalNavigator
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.GlassMaterial
import com.auvalys.music.ui.theme.topFadeGlass
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur

/*
 * Page tops of the old app (spec 1.1): the 64 dp top room every list leaves, the large iOS-style title of the tab pages
 * that scrolls away while the small bar title fades in over a frosted strip, and the transparent 64 dp bar of pushed
 * pages with its page-coloured scrim.
 */

/** Height of the top bar under the status bar (spec 0.5). */
val TopBarHeight: Dp = 64.dp

/** The status bar height plus the 64 dp bar: the top room every page leaves as content padding (spec 1.1.1). */
@Composable
fun topRoom(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + TopBarHeight

/** [bottom] content padding with the page's top room added. */
@Composable
fun pagePadding(bottom: PaddingValues, extraTop: Dp = 0.dp): PaddingValues =
    PaddingValues(top = topRoom() + extraTop, bottom = bottom.calculateBottomPadding())

/**
 * How far a large title row (56 dp) has collapsed under the bar (spec 1.1.3): c = clamp((s - 0.30 h) / (0.62 h)), where s
 * is how far the row has moved up past its rest. [titleIndex] is its index in the list.
 */
fun largeTitleCollapse(list: LazyListState, rowPx: Float, titleIndex: Int = 0, restOffsetPx: Float = 0f): Float {
    val s =
        when {
            list.firstVisibleItemIndex > titleIndex -> Float.MAX_VALUE
            list.firstVisibleItemIndex < titleIndex -> 0f
            else -> list.firstVisibleItemScrollOffset - restOffsetPx
        }
    return ((s - 0.30f * rowPx) / (0.62f * rowPx)).coerceIn(0f, 1f)
}

fun largeTitleCollapse(scrolledPx: Float, rowPx: Float): Float = ((scrolledPx - 0.30f * rowPx) / (0.62f * rowPx)).coerceIn(0f, 1f)

/** Scroll of a list in px, capped at [cap] once the first item has left the screen. */
fun scrolledPx(list: LazyListState, cap: Float = 100_000f): Float = if (list.firstVisibleItemIndex > 0) cap else list.firstVisibleItemScrollOffset.toFloat()

fun scrolledPx(grid: LazyGridState, cap: Float = 100_000f): Float = if (grid.firstVisibleItemIndex > 0) cap else grid.firstVisibleItemScrollOffset.toFloat()

/**
 * The large title row of Beranda, Pustaka, Kamu and Statistik (spec 1.1.3): 56 dp, 20 dp sides, 34/40 Bold -0.4, ink,
 * one line; it fades out by [collapse] (opacity only, no movement).
 */
@Composable
fun LargeTitleRow(text: String, collapse: () -> Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(56.dp).padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart) {
        Text(
            text,
            style = Ts.largeTitle,
            color = Au.colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.graphicsLayer { alpha = 1f - collapse() },
        )
    }
}

/** A page-local recording of the list for the frosted strip of the tab top bar (null when blur is off or in Datar). */
@Composable
fun rememberTopFrost(): LayerBackdrop? {
    val material = Au.look.material
    val page = Au.colors.background
    val backdrop = rememberLayerBackdrop {
        drawRect(page)
        drawContent()
    }
    return if (material == GlassMaterial.LENS || material == GlassMaterial.BLUR) backdrop else null
}

/**
 * The shared top bar of the main tabs (spec 1.1.2): 64 dp under the status bar, no icons, the tab name in Section
 * 20/26 Bold ink starting 16 dp from the left, its opacity = [collapse]. Kaca: transparent with a frosted strip behind
 * it whose opacity is the scrolled fraction of 64 dp ([scrolled] in px): the page behind blurred 8 dp under the page
 * colour at 34 % ([frost] recording), or the page colour at 62 % without blur; masked opaque down to 55 % of its height
 * and fading out to the bottom edge. Datar: an opaque page-coloured bar.
 */
@Composable
fun BoxScope.TabTopBar(title: String, collapse: () -> Float, scrolled: () -> Float, frost: LayerBackdrop? = null) {
    val c = Au.colors
    val density = LocalDensity.current
    val glass = Au.look.glass
    val page = c.background
    val barPx = with(density) { TopBarHeight.toPx() }
    Box(Modifier.align(Alignment.TopStart).fillMaxWidth()) {
        if (glass) {
            // core's frosted strip (4.4 "Top fade"), sampling this page's own recording of its list
            androidx.compose.runtime.CompositionLocalProvider(com.auvalys.music.ui.theme.LocalBackdrop provides frost) {
                Box(Modifier.matchParentSize().topFadeGlass { scrolled() / barPx })
            }
        } else {
            Box(Modifier.matchParentSize().background(page))
        }
        Box(Modifier.fillMaxWidth().statusBarsPadding().height(TopBarHeight).padding(start = 16.dp, end = 16.dp), contentAlignment = Alignment.CenterStart) {
            Text(
                title,
                style = Ts.section,
                color = c.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.graphicsLayer { alpha = collapse() },
            )
        }
    }
}

/** The scrim value of a pushed page's bar (spec 1.1.4): 0 for the first 8 dp of scroll, fully on after 44 dp more. */
fun pushedScrim(scrolledPx: Float, density: Float): Float = ((scrolledPx - 8f * density) / (44f * density)).coerceIn(0f, 1f)

/**
 * The scrim value F of the hero pages (spec 5.1): 0 while the header item is first and scrolled less than 180 dp, then
 * linear to 1 over 110 dp; 1 once the header has left the screen.
 */
fun heroScrim(list: LazyListState, density: Float, headerIndex: Int = 0): Float =
    when {
        list.firstVisibleItemIndex > headerIndex -> 1f
        list.firstVisibleItemIndex < headerIndex -> 0f
        else -> ((list.firstVisibleItemScrollOffset - 180f * density) / (110f * density)).coerceIn(0f, 1f)
    }

/**
 * The top bar of a pushed page (spec 1.1.4): 64 dp under the status bar, drawn over the list. Navigation: a 48 dp
 * round button 4 dp from the edge with `arrow_back` 24 dp in ink (`close` while selecting); long press = [onBackLong].
 * Title in Section 20/26 Bold ink from 56 dp, its opacity [titleAlpha]. Actions: 48 dp buttons, the last 4 dp from the
 * right. Kaca: the bar is transparent; behind it a page-coloured gradient (86 % at the top, 58 % at 65 %, 0 at the
 * bottom) whose opacity is [scrim]. Datar: the opaque page colour (with [solidAlwaysInFlat], else opacity [scrim]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BoxScope.PushedTopBar(
    title: String?,
    onBack: () -> Unit,
    scrim: () -> Float,
    modifier: Modifier = Modifier,
    onBackLong: (() -> Unit)? = LocalNavigator.current?.let { n -> { n.backToRoot() } },
    titleAlpha: () -> Float = { 1f },
    close: Boolean = false,
    solidAlwaysInFlat: Boolean = true,
    titleContent: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val c = Au.colors
    val glass = Au.look.glass
    val page = c.background
    val haptic = LocalHapticFeedback.current
    Box(
        modifier
            .align(Alignment.TopStart)
            .fillMaxWidth()
            .drawBehind {
                val a = if (!glass && solidAlwaysInFlat) 1f else scrim()
                if (a <= 0f) return@drawBehind
                if (glass) {
                    drawRect(Brush.verticalGradient(0f to page.copy(alpha = 0.86f * a), 0.65f to page.copy(alpha = 0.58f * a), 1f to page.copy(alpha = 0f)))
                } else {
                    drawRect(page.copy(alpha = a))
                }
            }
            .statusBarsPadding()
            .height(TopBarHeight),
    ) {
        Row(Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            val interactions = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .size(48.dp)
                    .iosSquash(interactions)
                    .clip(CircleShape)
                    .combinedClickable(
                        interactionSource = interactions,
                        indication = ripple(bounded = false, radius = 24.dp, color = c.text),
                        onClick = onBack,
                        onLongClick = onBackLong?.let { l -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); l() } },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (close) AuIcons.Close else AuIcons.Back,
                    stringResource(if (close) R.string.spec_close else R.string.spec_back),
                    tint = c.text,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(4.dp))
            Box(Modifier.weight(1f).graphicsLayer { alpha = titleAlpha() }, contentAlignment = Alignment.CenterStart) {
                if (titleContent != null) {
                    titleContent()
                } else if (title != null) {
                    Text(title, style = Ts.section, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            actions()
        }
    }
}

/** A back arrow for pages that have none of their own: tap = up one level, long-press = Home. */
@Composable
fun BoxScope.PageBackButton(onBack: () -> Unit) {
    val nav = LocalNavigator.current
    Box(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 8.dp, top = 4.dp)) {
        BackButton(onBack = onBack, onLongClick = { nav?.backToRoot() })
    }
}

/** A solid page-coloured strip, for screens that want the bar area opaque (Flat style top bars). */
@Composable
fun BoxScope.TopScrim() {
    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Au.colors.background).statusBarsPadding().height(1.dp))
}
