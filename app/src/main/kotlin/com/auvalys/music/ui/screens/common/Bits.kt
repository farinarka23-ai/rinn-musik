package com.auvalys.music.ui.screens.common

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.ui.components.PillButton
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au

/*
 * Small pieces shared by the YouTube-area screens (Home, Search, Explore, pages, You, account). They only combine the
 * visual primitives of ui/components and the theme; they do not restyle anything.
 */

/**
 * Top bar of a pushed page placed above its content (spec 1.1.4 sizes): 64 dp under the status bar in the page colour,
 * a 48 dp back button 4 dp from the edge (long press = [onBackLong]), the title in Section 20/26 Bold from 56 dp when
 * [showTitle], action icons on the right. Pages whose list scrolls under the bar use
 * [com.auvalys.music.ui.components.PushedTopBar] instead.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PageTopBar(
    title: String?,
    onBack: () -> Unit,
    showTitle: Boolean = true,
    onBackLong: (() -> Unit)? = com.auvalys.music.ui.nav.LocalNavigator.current?.let { n -> { n.backToRoot() } },
    actions: @Composable RowScope.() -> Unit = {},
) {
    val haptic = LocalHapticFeedback.current
    Row(
        Modifier.fillMaxWidth().background(Au.colors.background).statusBarsPadding().height(64.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(50)).combinedClickable(
                onClick = onBack,
                onLongClick = onBackLong?.let { f -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); f() } },
            ),
            contentAlignment = Alignment.Center,
        ) { Icon(AuIcons.Back, stringResource(R.string.yt_back), tint = Au.colors.text, modifier = Modifier.size(24.dp)) }
        Text(
            title.orEmpty(),
            style = com.auvalys.music.ui.components.Ts.section,
            color = Au.colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 4.dp).alpha(if (showTitle) 1f else 0f),
        )
        actions()
    }
}

/** An action of a top bar: a 48 dp icon button with a 24 dp glyph (text2 by default, as Material bar actions). */
@Composable
fun BarIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String?, tint: androidx.compose.ui.graphics.Color = Au.colors.muted, onClick: () -> Unit) {
    com.auvalys.music.ui.components.BarAction(icon, label, tint = tint, onClick = onClick)
}

/** Kept for older callers (no pulsing any more: placeholders shimmer as a block). */
@Composable
fun shimmerAlpha(): Float = 1f

/** Kept for older callers: a still placeholder block in the shared placeholder colour. */
@Composable
fun ShimmerBox(width: Dp, height: Dp, shape: Shape = RoundedCornerShape(8.dp), @Suppress("UNUSED_PARAMETER") alpha: Float = 1f) {
    Box(Modifier.size(width, height).clip(shape).background(com.auvalys.music.ui.components.placeholderColor()))
}

/** [count] row placeholders under the shimmer band while a list loads (spec 1.10.1). */
@Composable
fun ShimmerRows(count: Int = 8) {
    com.auvalys.music.ui.components.RowPlaceholders(count)
}

/** The empty state: the Auvalys mark 72 dp and one line in Section 20/26 Bold (spec 1.10.3). */
@Composable
fun EmptyMessage(text: String, modifier: Modifier = Modifier) {
    com.auvalys.music.ui.components.EmptyState(text, modifier)
}

/** A failure message (Body ink, centred) with a "Coba lagi" text button. */
@Composable
fun ProblemView(error: Throwable, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(context.problemText(error), style = com.auvalys.music.ui.components.Ts.body, color = Au.colors.text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        com.auvalys.music.ui.components.InkTextButton(stringResource(R.string.retry), onRetry)
    }
}

/** Shows [state]: placeholders while loading, a failure with retry, or the content. */
@Composable
fun <T> YtLoadBox(state: YtLoad<T>, onRetry: () -> Unit, loading: @Composable () -> Unit = { ShimmerRows() }, content: @Composable (T) -> Unit) {
    when (state) {
        is YtLoad.Loading -> loading()
        is YtLoad.Failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ProblemView(state.error, onRetry) }
        is YtLoad.Ready -> content(state.value)
    }
}

/** The end of a list that is loading more: three row placeholders under the shimmer (spec 3.6.4). */
@Composable
fun LoadingMore() {
    com.auvalys.music.ui.components.RowPlaceholders(3)
}
