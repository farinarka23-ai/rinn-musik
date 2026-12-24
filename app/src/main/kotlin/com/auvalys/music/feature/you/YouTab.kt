package com.auvalys.music.feature.you

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.account.AccountBlock
import com.auvalys.music.ui.components.GroupCard
import com.auvalys.music.ui.components.GroupRow
import com.auvalys.music.ui.components.LargeTitleRow
import com.auvalys.music.ui.components.SectionLabel
import com.auvalys.music.ui.components.TabTopBar
import com.auvalys.music.ui.components.largeTitleCollapse
import com.auvalys.music.ui.components.rememberTopFrost
import com.auvalys.music.ui.components.scrolledPx
import com.auvalys.music.ui.components.topRoom
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.screens.common.openIfExists
import com.kyant.backdrop.backdrops.layerBackdrop

/**
 * The Kamu tab (spec 11): the large title "Kamu" (it scrolls away, the small bar title fades in over the frosted strip),
 * the streak card, then the grouped cards "activity", "tools", the account block ("Akun" and the two tiles) and "app",
 * 16 / 24 / 24 / 24 dp apart, 20 dp side margins, no group titles on the three cards.
 */
@Composable
internal fun YouTab(scope: ScreenScope) {
    val list = rememberLazyListState()
    val rowPx = with(LocalDensity.current) { 56.dp.toPx() }
    val frost = rememberTopFrost()
    Box(Modifier.fillMaxSize()) {
        // the top bar's recording wraps the list from outside (on the list's own node the page redrew every frame)
        Box(Modifier.fillMaxSize().then(if (frost != null) Modifier.layerBackdrop(frost) else Modifier)) {
        LazyColumn(
            state = list,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = topRoom(), bottom = scope.bottomPadding.calculateBottomPadding() + 24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "title") {
                LargeTitleRow(stringResource(R.string.you_title), { if (list.firstVisibleItemIndex > 0) 1f else largeTitleCollapse(list.firstVisibleItemScrollOffset.toFloat(), rowPx) })
            }
            item(key = "streak") { StreakBanner(scope) }
            item(key = "activity") {
                Card(top = 16) {
                    GroupRow(stringResource(R.string.you_history), icon = AuIcons.History) { scope.open(Route.Feature(YtScreens.HISTORY)) }
                    GroupRow(stringResource(R.string.you_stats_recap), icon = AuIcons.Chart) { scope.open(Route.Feature(YtScreens.STATS)) }
                    // Titik Temu (FEATURES 40), next to Statistik dan recap
                    com.auvalys.music.feature.temu.TemuYouRow(scope)
                    // Dengar Bersama (FEATURES 41), next to Titik Temu
                    com.auvalys.music.feature.live.LiveYouRow(scope)
                }
            }
            val recognize = YtScreens.exists(YtScreens.RECOGNITION)
            val eq = YtScreens.exists(YtScreens.EQUALIZER)
            if (recognize || eq) {
                item(key = "tools") {
                    Card(top = 24) {
                        if (recognize) GroupRow(stringResource(R.string.you_identify), icon = AuIcons.Mic) { scope.openIfExists(YtScreens.RECOGNITION) }
                        if (eq) GroupRow(stringResource(R.string.you_equalizer), icon = AuIcons.Equalizer) { scope.openIfExists(YtScreens.EQUALIZER) }
                    }
                }
            }
            item(key = "account") {
                Column(Modifier.fillMaxWidth().padding(top = 24.dp)) {
                    SectionLabel(stringResource(R.string.parity_hub_account), Modifier.padding(start = 20.dp))
                    Box(Modifier.padding(horizontal = 4.dp)) { AccountBlock(scope) }
                }
            }
            item(key = "more") {
                Card(top = 24) {
                    GroupRow(stringResource(R.string.settings), icon = AuIcons.Settings) { scope.open(Route.Settings()) }
                    GroupRow(stringResource(R.string.you_about), icon = AuIcons.Info) { if (!scope.openIfExists(YtScreens.ABOUT)) scope.open(Route.Settings()) }
                }
            }
        }
        }
        TabTopBar(
            stringResource(R.string.you_title),
            collapse = { if (list.firstVisibleItemIndex > 0) 1f else largeTitleCollapse(list.firstVisibleItemScrollOffset.toFloat(), rowPx) },
            scrolled = { scrolledPx(list) },
            frost = frost,
        )
    }
}

@Composable
private fun Card(top: Int, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = top.dp)) {
        GroupCard(content = content)
    }
}

/** Kept so older callers compile: an empty spacer of [h] dp. */
@Composable
internal fun Gap(h: Int) = Spacer(Modifier.height(h.dp))
