package com.auvalys.music.feature.temu

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.account.auvalys.AccountGate
import com.auvalys.music.feature.account.auvalys.screenGate
import com.auvalys.music.feature.live.JoinCodeAlert
import com.auvalys.music.feature.social.SocialAccount
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.feature.social.SocialProblem
import com.auvalys.music.ui.components.BarAction
import com.auvalys.music.ui.components.ContainedLoader
import com.auvalys.music.ui.components.GlassPillButton
import com.auvalys.music.ui.components.GroupRow
import com.auvalys.music.ui.components.InkPillButton
import com.auvalys.music.ui.components.InkTextButton
import com.auvalys.music.ui.components.PushedTopBar
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.pushedScrim
import com.auvalys.music.ui.components.scrolledPx
import com.auvalys.music.ui.components.specClick
import com.auvalys.music.ui.components.topRoom
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.settings.ConfirmDialog
import com.auvalys.music.ui.settings.TextInputDialog
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuMenuItem
import com.auvalys.music.ui.theme.AuPullDown
import kotlinx.coroutines.launch

/** "Rizal", "Rizal dan Dapz", "Rizal, Dapz, +2" (join order). */
@Composable
internal fun namesLine(info: TemuInfo): String {
    val names = info.ordered.map { it.name.ifBlank { "?" } }
    val two = stringResource(R.string.temu_names_two)
    val more = stringResource(R.string.temu_names_more)
    return TemuNames.join(names, { a, b -> two.format(a, b) }, { a, b, n -> more.format(a, b, n) })
}

/** The Kamu tab's row (next to Statistik dan recap): the newest Titik Temu's names under it when there is one. */
@Composable
internal fun TemuYouRow(scope: ScreenScope) {
    val graph = scope.graph
    LaunchedEffect(Unit) { TemuRepo.loadCache(graph.app) }
    val state by TemuRepo.list.collectAsState()
    val newest = state.items?.firstOrNull()?.takeIf { it.members.isNotEmpty() }
    GroupRow(stringResource(R.string.temu_title), icon = TemuLook.Icon, subtitle = newest?.let { namesLine(it) }) {
        // Akun Auvalys first ("Masuk dulu" over the Kamu tab), then the list (SATU-AKUN.md 3.2)
        val open = scope.open
        AccountGate.open(graph, toLive = false) { open(Route.Feature(TemuFeature.LIST)) }
    }
}

/** A flag kept with a page entry: something that must happen once per page (a link's flow, the first invite sheet). */
internal class Once {
    var done = false
}

/**
 * The list screen "Titik Temu" (Akun Auvalys first: [screenGate]): "Buat Titik Temu" and "Gabung dengan kode", then
 * the user's Titik Temu as cards (members' circles, names, "78% cocok"). Top right: "Ganti nama". Pull to refresh. An
 * invite link opens this screen with the join flow started (after the sign-in when needed).
 */
@Composable
internal fun TemuListScreen(scope: ScreenScope) {
    if (screenGate(scope.back) == true) TemuList(scope) else GatedPage(scope, stringResource(R.string.temu_title))
}

/** The empty page under "Masuk dulu" (or while the phone checks): the page colour and the bar with its back arrow. */
@Composable
internal fun GatedPage(scope: ScreenScope, title: String) {
    Box(Modifier.fillMaxSize().background(Au.colors.background)) {
        PushedTopBar(title, onBack = scope.back, scrim = { 1f }) {}
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TemuList(scope: ScreenScope) {
    val graph = scope.graph
    val context = LocalContext.current
    val c = Au.colors
    val ui = rememberCoroutineScope()
    val open = scope.open
    val flow = scope.entry.keep("temu.flow") { s -> TemuFlow(graph, s, openRoute = open) { id, invite -> open(TemuFeature.pageRoute(id, invite)) } }
    val state by TemuRepo.list.collectAsState()
    val sums by TemuRepo.summaries.collectAsState()
    val user by SocialIdentity.state.collectAsState()
    val list = rememberLazyListState()
    val density = LocalDensity.current.density
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        TemuRepo.loadCache(context)
        TemuRepo.refreshList(graph)
    }
    // a link (or a shared text with one) starts the join flow once; nothing joins before "Gabung"
    val joinOnce = scope.entry.keep("temu.joinOnce") { Once() }
    LaunchedEffect(Unit) {
        val code = TemuCodes.normalize(scope.args[TemuFeature.ARG_JOIN])
        if (code != null && !joinOnce.done) {
            joinOnce.done = true
            flow.join(code)
        }
    }

    Box(Modifier.fillMaxSize().background(c.background)) {
        val pull = rememberPullToRefreshState()
        val top = topRoom()
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                ui.launch {
                    val p = TemuRepo.refreshList(graph)
                    if (p != null) Toasts.show(context.getString(TemuMessages.of(p, TemuPlace.OTHER)))
                    refreshing = false
                }
            },
            state = pull,
            indicator = { PullToRefreshDefaults.Indicator(state = pull, isRefreshing = refreshing, modifier = Modifier.align(Alignment.TopCenter).padding(top = top)) },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(top = top + 8.dp, bottom = scope.bottomPadding.calculateBottomPadding() + 24.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "buttons") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                        InkPillButton(stringResource(R.string.temu_create), Modifier.fillMaxWidth(), icon = AuIcons.Add, height = 52.dp) { flow.create() }
                        Spacer(Modifier.height(10.dp))
                        GlassPillButton(stringResource(R.string.temu_join_code), Modifier.fillMaxWidth(), icon = AuIcons.Qr, height = 52.dp) { flow.askCode() }
                    }
                }
                val groups = state.items
                when {
                    groups == null && state.problem == null ->
                        item(key = "loading") { Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) { ContainedLoader() } }
                    groups.isNullOrEmpty() && state.problem != null && state.problem != SocialProblem.UNAUTHORIZED ->
                        item(key = "problem") {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(stringResource(TemuMessages.of(state.problem!!, TemuPlace.OTHER)), style = Ts.body, color = c.text, textAlign = TextAlign.Center)
                                Spacer(Modifier.height(12.dp))
                                InkTextButton(stringResource(R.string.temu_retry), { ui.launch { TemuRepo.refreshList(graph) } })
                            }
                        }
                    groups.isNullOrEmpty() ->
                        item(key = "empty") {
                            Text(
                                stringResource(R.string.temu_empty),
                                style = Ts.body,
                                color = c.muted,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
                            )
                        }
                    else -> {
                        if (state.problem == SocialProblem.OFFLINE || state.problem == SocialProblem.UNREACHABLE) {
                            item(key = "stale") {
                                Text(stringResource(R.string.temu_offline_note), style = Ts.secondary, color = c.muted, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp))
                            }
                        }
                        item(key = "gap") { Spacer(Modifier.height(16.dp)) }
                        items(groups.orEmpty(), key = { it.id }) { info ->
                            TemuListCard(info, sums[info.id]?.match) { open(TemuFeature.pageRoute(info.id)) }
                        }
                    }
                }
            }
        }
        // creating, or looking a link's code up, while no sheet is open
        if (flow.busy && flow.step == TemuFlow.Step.None) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ContainedLoader() }
        }
        val scrolled = { pushedScrim(scrolledPx(list), density) }
        PushedTopBar(stringResource(R.string.temu_title), onBack = scope.back, scrim = scrolled) {
            if (user != null) {
                Box {
                    BarAction(AuIcons.MoreHoriz, stringResource(R.string.library_more), tint = c.text) { menu = true }
                    AuPullDown(menu, { menu = false }) {
                        // the server user is the account: it is deleted with "Hapus akun" in Akun Auvalys, not here
                        AuMenuItem(stringResource(R.string.temu_settings_rename), onClick = { menu = false; renaming = true }, icon = AuIcons.Edit)
                    }
                }
            }
        }
    }

    TemuFlowSheets(flow)

    if (renaming) {
        val name = user?.name.orEmpty()
        TextInputDialog(
            title = stringResource(R.string.temu_settings_rename),
            initial = name,
            hint = stringResource(R.string.social_name_hint),
            canSave = { SocialAccount.cleanName(it) != null },
            onSave = { v ->
                graph.scope.launch {
                    try {
                        SocialAccount.rename(graph, v)
                        TemuRepo.refreshList(graph)
                    } catch (e: SocialException) {
                        Toasts.show(context.getString(SocialAccount.nameMessage(e.problem)))
                    }
                }
            },
            onDismiss = { renaming = false },
        )
    }
}

/** The sheets of the create and join flow. */
@Composable
internal fun TemuFlowSheets(flow: TemuFlow) {
    when (val s = flow.step) {
        TemuFlow.Step.None -> {}
        // the shared centred pop-up of Dengar Bersama: Titik Temu and room codes both work (DENGAR-BERSAMA-2.md 3.2)
        TemuFlow.Step.Code -> JoinCodeAlert(flow.busy, flow.codeError, onSubmit = flow::submitCode, onEdit = { flow.codeError = null }, onDismiss = flow::dismiss)
        is TemuFlow.Step.Confirm -> ConfirmSheet(s.invite, flow.busy, onJoin = flow::confirm, onDismiss = flow::dismiss)
    }
}

/** One card of the list: the members' circles, the names, "78% cocok" (or how many members, or waiting). */
@Composable
private fun TemuListCard(info: TemuInfo, match: Int?, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    val line =
        when {
            info.members.size < 2 -> stringResource(R.string.temu_waiting_friends)
            match != null -> stringResource(R.string.temu_match, match)
            else -> pluralStringResource(R.plurals.temu_n_members, info.members.size, info.members.size)
        }
    Row(
        Modifier
            .padding(horizontal = 20.dp, vertical = 5.dp)
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(c.surface)
            .specClick(interactions, scale = 0.985f, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MemberStack(info)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(namesLine(info), style = Ts.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(line, style = Ts.secondary, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Icon(AuIcons.ChevronRight, null, tint = c.faint, modifier = Modifier.size(20.dp))
    }
}
