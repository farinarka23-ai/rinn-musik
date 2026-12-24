package com.auvalys.music.feature.temu

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.Thumbnail
import com.auvalys.engine.model.Track
import com.auvalys.engine.model.sized
import com.auvalys.engine.temu.TasteSong
import com.auvalys.engine.temu.TemuResult
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.imports.PlaylistSaver
import com.auvalys.music.feature.menus.Menus
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.feature.social.SocialProblem
import com.auvalys.music.playback.toMediaItem
import com.auvalys.music.ui.components.ContainedLoader
import com.auvalys.music.ui.components.GlassCircle
import com.auvalys.music.ui.components.GlassPillButton
import com.auvalys.music.ui.components.InkPillButton
import com.auvalys.music.ui.components.PushedTopBar
import com.auvalys.music.ui.components.RowCover
import com.auvalys.music.ui.components.RowMoreButton
import com.auvalys.music.ui.components.RowState
import com.auvalys.music.ui.components.SpecRow
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.formatDuration
import com.auvalys.music.ui.components.joinArtists
import com.auvalys.music.ui.components.pushedScrim
import com.auvalys.music.ui.components.scrolledPx
import com.auvalys.music.ui.components.topRoom
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.ConfirmDialog
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuMenuItem
import com.auvalys.music.ui.theme.AuPullDown
import com.auvalys.music.ui.theme.MenuSectionBreak
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * One Titik Temu as the page sees it: the last downloaded copy at once (offline too), then the server's; the day's mix
 * built off the main thread. Opening and pull to refresh first upload the user's own taste when it is due (6 hours),
 * so the download already holds it.
 */
internal class TemuPageModel(private val graph: AppGraph, val id: String, private val scope: CoroutineScope) {
    var full by mutableStateOf<TemuFull?>(null)
        private set
    var result by mutableStateOf<TemuResult?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var problem by mutableStateOf<SocialProblem?>(null)
        private set
    var gone by mutableStateOf(false)
        private set
    var meId by mutableStateOf<String?>(null)
        private set
    private var forced = false

    init {
        scope.launch {
            val context = graph.app
            meId = SocialIdentity.current(context)?.id
            TemuRepo.cachedFull(context, id)?.let { show(it) }
            refresh()
        }
    }

    private suspend fun show(f: TemuFull) {
        result = runCatching { TemuRepo.mix(f, System.currentTimeMillis()) }.getOrNull()
        full = f
    }

    suspend fun refresh() {
        problem = null
        try {
            runCatching { TasteSync.run(graph, UploadReason.PAGE) }
            var f = TemuRepo.fetchFull(graph, id)
            val me = meId
            // the server shows no taste of this user (an upload failed earlier): send it now, then read again
            if (me != null && !forced && f.info.members.any { it.id == me && it.tasteAt == null }) {
                forced = true
                if (runCatching { TasteSync.run(graph, UploadReason.JOINED, force = true) }.getOrDefault(false)) f = TemuRepo.fetchFull(graph, id)
            }
            show(f)
        } catch (e: SocialException) {
            problem = e.problem
            if (e.problem == SocialProblem.NOT_FOUND || e.problem == SocialProblem.FORBIDDEN) gone = true
        } catch (e: Exception) {
            android.util.Log.w("AuvalysTemu", "page refresh failed: ${e.javaClass.simpleName}")
            problem = SocialProblem.SERVER
        } finally {
            loading = false
        }
    }
}

/** A song of the mix as a playable track. */
internal fun TasteSong.toTrack(): Track =
    Track(
        videoId = id,
        title = t,
        artists = a.map { ArtistRef(it) },
        durationSec = d,
        thumbnails = th?.let { listOf(Thumbnail(it, 544, 544)) }.orEmpty(),
    )

/**
 * The Titik Temu page (TITIK-TEMU.md section 1): the generated cover, "Titik Temu", the names, "78% cocok", "Lagu
 * penghubung: ...", "Putar" and "Acak" with the menu, and the mix with the members' dots. States: waiting for friends,
 * a member without data, too few songs, the last copy offline, no longer a member.
 */
@Composable
internal fun TemuPage(scope: ScreenScope) {
    // Akun Auvalys first (SATU-AKUN.md 3.2): nothing is downloaded before
    if (com.auvalys.music.feature.account.auvalys.screenGate(scope.back) == true) TemuPageContent(scope) else GatedPage(scope, stringResource(R.string.temu_title))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TemuPageContent(scope: ScreenScope) {
    val id = scope.args[TemuFeature.ARG_ID] ?: return
    val graph = scope.graph
    val context = LocalContext.current
    val c = Au.colors
    val ui = rememberCoroutineScope()
    val model = scope.entry.keep("temu.page") { s -> TemuPageModel(graph, id, s) }
    val listState by TemuRepo.list.collectAsState()
    val info = model.full?.info ?: listState.items?.firstOrNull { it.id == id }
    val result = model.result
    val list = rememberLazyListState()
    val density = LocalDensity.current.density
    var inviting by remember { mutableStateOf(false) }
    var members by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }

    // right after "Buat": the invite sheet once
    val inviteOnce = scope.entry.keep("temu.inviteOnce") { Once() }
    LaunchedEffect(Unit) {
        if (scope.args[TemuFeature.ARG_INVITE] == "1" && !inviteOnce.done) {
            inviteOnce.done = true
            inviting = true
        }
    }

    val names = info?.let { namesLine(it) }.orEmpty()
    val queueTitle = stringResource(R.string.temu_playlist_name, names)
    val many = (info?.members?.size ?: 0) >= 2
    // one row per song (the list's keys must be unique)
    val songs = remember(result, many) { if (many && result?.enough == true) result.songs.distinctBy { it.song.id } else emptyList() }
    val tracks = remember(songs) { songs.map { it.song.toTrack() } }
    val ids = remember(tracks) { tracks.mapTo(HashSet()) { it.videoId } }
    val colors = remember(info) { info?.let { TemuLook.colors(it) }.orEmpty() }
    val nowPlaying = scope.player.current?.mediaId
    val fromHere = nowPlaying != null && nowPlaying in ids
    val canPlay = tracks.isNotEmpty()

    fun play(start: Int, shuffle: Boolean?) {
        if (tracks.isEmpty()) return
        scope.player.playItems(tracks.map { it.toMediaItem() }, start, title = queueTitle, shuffle = shuffle)
    }

    Box(Modifier.fillMaxSize().background(c.background)) {
        val pull = rememberPullToRefreshState()
        val top = topRoom()
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                ui.launch {
                    model.refresh()
                    model.problem?.let { Toasts.show(context.getString(TemuMessages.of(it, TemuPlace.PAGE))) }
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
                item(key = "header") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (info != null) TemuCover(info, Modifier.size(208.dp)) else Box(Modifier.size(208.dp).clip(RoundedCornerShape(24.dp)).background(c.surfaceHigh))
                        Spacer(Modifier.height(18.dp))
                        Text(stringResource(R.string.temu_title), style = Ts.pageTitle, color = c.text, textAlign = TextAlign.Center, maxLines = 1)
                        if (names.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(names, style = Ts.rowTitle, color = c.muted, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        val full = model.full
                        val missing = full?.let { f -> f.info.ordered.filter { f.tastes[it.id] == null } }.orEmpty()
                        when {
                            !many || model.gone -> {}
                            result?.match != null -> {
                                Spacer(Modifier.height(12.dp))
                                Text(stringResource(R.string.temu_match, result.match!!), style = Ts.display, color = c.text, textAlign = TextAlign.Center, maxLines = 1)
                            }
                            missing.isNotEmpty() -> {
                                Spacer(Modifier.height(10.dp))
                                Text(stringResource(R.string.temu_waiting_data, missingNames(missing)), style = Ts.secondary, color = c.muted, textAlign = TextAlign.Center)
                            }
                        }
                        val bridge = result?.takeIf { many && it.enough }?.bridge
                        if (bridge != null) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                stringResource(R.string.temu_bridge, bridge.t),
                                style = Ts.secondary,
                                color = c.muted,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { tracks.indexOfFirst { it.videoId == bridge.id }.takeIf { it >= 0 }?.let { play(it, null) } }.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        if (model.problem == SocialProblem.OFFLINE || model.problem == SocialProblem.UNREACHABLE) {
                            if (full != null) {
                                Spacer(Modifier.height(8.dp))
                                Text(stringResource(R.string.temu_offline_note), style = Ts.secondary, color = c.faint, textAlign = TextAlign.Center)
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                        if (!model.gone) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                val playing = fromHere && scope.player.isPlaying
                                InkPillButton(
                                    stringResource(if (playing) R.string.library_pause else R.string.library_play),
                                    Modifier.weight(1f),
                                    icon = if (playing) AuIcons.Pause else AuIcons.Play,
                                    enabled = canPlay,
                                    height = 48.dp,
                                ) { if (fromHere) scope.player.toggle() else play(0, false) }
                                GlassPillButton(stringResource(R.string.library_shuffle), Modifier.weight(1f).alpha(if (canPlay) 1f else 0.4f), icon = AuIcons.Shuffle, height = 48.dp) {
                                    if (canPlay) play(0, true)
                                }
                                Box {
                                    GlassCircle(AuIcons.MoreHoriz, stringResource(R.string.library_more)) { menu = true }
                                    AuPullDown(menu, { menu = false }) {
                                        AuMenuItem(stringResource(R.string.temu_menu_invite), onClick = { menu = false; inviting = true }, icon = AuIcons.Add, enabled = info != null)
                                        AuMenuItem(
                                            stringResource(R.string.temu_menu_save),
                                            onClick = {
                                                menu = false
                                                graph.scope.launch {
                                                    runCatching { PlaylistSaver.save(graph, queueTitle, null, tracks, "temu") }
                                                        .onSuccess { Toasts.show(context.getString(R.string.temu_saved_playlist)) }
                                                        .onFailure { Toasts.show(context.getString(R.string.social_err_later), failure = true) }
                                                }
                                            },
                                            icon = AuIcons.PlaylistAdd,
                                            enabled = canPlay,
                                        )
                                        AuMenuItem(
                                            stringResource(R.string.temu_menu_card),
                                            onClick = {
                                                menu = false
                                                val i = info ?: return@AuMenuItem
                                                graph.scope.launch {
                                                    val ok = TemuCard.share(context, i, names, result?.match.takeIf { many }, result?.bridge.takeIf { many && result?.enough == true })
                                                    if (!ok) Toasts.show(context.getString(R.string.temu_card_failed))
                                                }
                                            },
                                            icon = AuIcons.Share,
                                            enabled = info != null,
                                        )
                                        AuMenuItem(stringResource(R.string.temu_menu_members), onClick = { menu = false; members = true }, icon = AuIcons.User, enabled = model.full != null)
                                        MenuSectionBreak()
                                        AuMenuItem(stringResource(R.string.temu_menu_leave), onClick = { menu = false; leaving = true }, icon = AuIcons.Logout, destructive = true)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
                when {
                    model.gone -> item(key = "gone") { PageMessage(stringResource(R.string.temu_err_gone)) }
                    info == null && model.loading -> item(key = "loading") { Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) { ContainedLoader() } }
                    info == null -> item(key = "problem") { PageMessage(stringResource(TemuMessages.of(model.problem ?: SocialProblem.SERVER, TemuPlace.PAGE))) }
                    !many ->
                        item(key = "waiting") {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(stringResource(R.string.temu_waiting_friends), style = Ts.rowTitle, color = c.text, textAlign = TextAlign.Center)
                                Spacer(Modifier.height(16.dp))
                                InkPillButton(stringResource(R.string.temu_menu_invite), icon = AuIcons.Add, height = 48.dp) { inviting = true }
                            }
                        }
                    result == null && model.full == null -> item(key = "loading") { Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) { ContainedLoader() } }
                    result == null || !result.enough -> item(key = "few") { PageMessage(stringResource(R.string.temu_not_enough)) }
                    else ->
                        itemsIndexed(songs, key = { _, s -> s.song.id }, contentType = { _, _ -> "song" }) { i, s ->
                            val song = s.song
                            val track = tracks[i]
                            val active = song.id == nowPlaying
                            SpecRow(
                                title = song.t,
                                subtitle = listOfNotNull(joinArtists(song.a).takeIf { it.isNotBlank() }, formatDuration(song.d).takeIf { it.isNotEmpty() }).joinToString(" • "),
                                state = if (active) RowState.ACTIVE else RowState.NORMAL,
                                badges = { MemberDots(s.from, colors) },
                                leading = { RowCover(song.th?.let { Thumbnail(it).sized(226) }, active = active, playing = scope.player.isPlaying) },
                                trailing = { RowMoreButton({ Menus.open(track) }) },
                                onLongClick = { Menus.open(track) },
                                onClick = { if (active) scope.player.toggle() else play(i, null) },
                            )
                        }
                }
            }
        }
        val scrim = { pushedScrim(scrolledPx(list), density) }
        PushedTopBar(stringResource(R.string.temu_title), onBack = scope.back, scrim = scrim, titleAlpha = scrim)
    }

    if (inviting && info != null) InviteSheet(info) { inviting = false }
    val f = model.full
    if (members && f != null) MembersSheet(graph, f, model.meId) { members = false }
    if (leaving) {
        val last = (info?.members?.size ?: 0) <= 1
        ConfirmDialog(
            title = stringResource(R.string.temu_leave_question),
            message = stringResource(if (last) R.string.temu_leave_last else R.string.temu_leave_message),
            confirm = stringResource(R.string.temu_leave),
            destructive = true,
            onConfirm = {
                graph.scope.launch {
                    try {
                        TemuRepo.leave(graph, id)
                        ui.launch { scope.back() }
                    } catch (e: SocialException) {
                        Toasts.show(context.getString(TemuMessages.of(e.problem, TemuPlace.PAGE)))
                    }
                }
            },
            onDismiss = { leaving = false },
        )
    }
}

@Composable
private fun missingNames(missing: List<TemuMemberInfo>): String {
    val two = stringResource(R.string.temu_names_two)
    val more = stringResource(R.string.temu_names_more)
    return TemuNames.join(missing.map { it.name.ifBlank { "?" } }, { a, b -> two.format(a, b) }, { a, b, n -> more.format(a, b, n) })
}

@Composable
private fun PageMessage(text: String) {
    Text(text, style = Ts.body, color = Au.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp))
}
