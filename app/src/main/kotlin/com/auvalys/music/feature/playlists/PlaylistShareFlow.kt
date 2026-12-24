package com.auvalys.music.feature.playlists

import android.content.ClipData
import android.content.ClipboardManager
import android.text.format.DateUtils
import android.util.Log
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.feature.account.auvalys.AccountGate
import com.auvalys.music.feature.account.auvalys.rememberSignedIn
import com.auvalys.music.feature.library.CoverImage
import com.auvalys.music.feature.library.MosaicCover
import com.auvalys.music.feature.menus.MenuActions
import com.auvalys.music.feature.menus.MenuGroup
import com.auvalys.music.feature.menus.MenuHeader
import com.auvalys.music.feature.menus.MenuRow
import com.auvalys.music.feature.menus.MenuSheet
import com.auvalys.music.feature.menus.ShareLinks
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.AuDialog
import com.auvalys.music.ui.theme.DialogButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Sharing an own playlist with an Auvalys link (FEATURES 44, contract b56 3.3). The "Bagikan" entry of an own playlist
 * (its page menu and its long-press menu) opens one share menu over every screen ([PlaylistShareHost]): "Bagikan
 * tautan" (Akun Auvalys first, then the songs go to the server and the system share sheet opens with a short text),
 * while shared also "Salin tautan", "Perbarui" and "Berhenti bagikan", and always the old "Kirim daftar lagu" (and the
 * YouTube Music link of a linked list). Sharing the same playlist again updates the same link. What is shared lives in
 * [PlaylistShareStore]; the account's own list on the server corrects it whenever the menu opens.
 */
internal object PlaylistShare {
    private const val TAG = "AuvalysPlShare"
    private const val REFRESH_MS = 60_000L

    /** The playlist whose share menu shows. */
    var menuFor by mutableStateOf<String?>(null)
        private set

    /** The playlist whose "Berhenti bagikan?" question shows. */
    var stopFor by mutableStateOf<String?>(null)
        private set

    private val _busy = MutableStateFlow<Set<String>>(emptySet())

    /** Playlists being uploaded or stopped right now (their row shows the loader, a second tap does nothing). */
    val busy: StateFlow<Set<String>> = _busy

    /** The last failure of a playlist while its menu was open (shown under the row; cleared when it opens again). */
    var failure by mutableStateOf<Pair<String, ShareProblem>?>(null)
        private set

    @Volatile private var lastRefresh = 0L

    /** An own playlist (made in the app or the user's own YouTube list) can get an Auvalys link. */
    fun offered(p: PlaylistEntity): Boolean = p.editable

    fun openMenu(playlistId: String) {
        failure = null
        menuFor = playlistId
    }

    fun closeMenu() {
        menuFor = null
        failure = null
    }

    fun askStop(playlistId: String) {
        closeMenu()
        stopFor = playlistId
    }

    fun closeStop() {
        stopFor = null
    }

    /** Reads the account's shared playlists again (at most once a minute; quietly nothing on an older server). */
    fun refresh(graph: AppGraph, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRefresh < REFRESH_MS) return
        lastRefresh = now
        graph.scope.launch {
            try {
                if (!AccountGate.signedIn(graph.app)) return@launch
                PlaylistShareStore.replace(graph.app, PlaylistShareApi.mine(graph))
            } catch (e: CancellationException) {
                throw e
            } catch (e: ShareException) {
                Log.i(TAG, "own list not read: ${e.problem}")
            }
        }
    }

    /**
     * "Bagikan tautan" ([send]) or "Perbarui": Akun Auvalys first ("Masuk dulu" when needed, then it goes on by
     * itself), then the upload; the share sheet opens with "Dengar playlist <judul> di Auvalys: <tautan>".
     */
    fun share(graph: AppGraph, playlistId: String, send: Boolean) {
        if (playlistId in _busy.value) return
        failure = null
        graph.scope.launch(Dispatchers.Main) {
            // without the account "Masuk untuk lanjut" opens: this menu makes room for it (the sharing goes on after it)
            if (menuFor == playlistId && !AccountGate.signedIn(graph.app)) closeMenu()
            go(graph, playlistId, send)
        }
    }

    private fun go(graph: AppGraph, playlistId: String, send: Boolean) {
        AccountGate.open(graph, toLive = false) {
            graph.scope.launch {
                if (!claim(playlistId)) return@launch
                try {
                    val (p, entry) = upload(graph, playlistId)
                    val url = PlaylistCodes.link(entry.code) ?: throw ShareException(ShareProblem.UNKNOWN_COPY)
                    if (send) {
                        if (menuFor == playlistId) closeMenu()
                        ShareLinks.send(graph.app, graph.app.getString(R.string.share_pl_text, PlaylistShareJson.cleanTitle(p.title), url), p.title)
                    } else if (menuFor != playlistId) {
                        Toasts.show(graph.app.getString(R.string.share_pl_updated_toast))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ShareException) {
                    fail(graph, playlistId, e.problem)
                } catch (e: Exception) {
                    Log.w(TAG, "share failed: ${e.javaClass.simpleName}")
                    fail(graph, playlistId, ShareProblem.FAILED)
                } finally {
                    _busy.update { it - playlistId }
                }
            }
        }
    }

    /** "Berhenti bagikan" (after the question): the link stops working. */
    fun stop(graph: AppGraph, playlistId: String) {
        closeStop()
        graph.scope.launch {
            if (!claim(playlistId)) return@launch
            try {
                val p = graph.db.playlists().get(playlistId) ?: return@launch
                val key = PlaylistShareJson.keyOf(p.id)
                val entry = PlaylistShareStore.load(graph.app)[key] ?: return@launch
                PlaylistShareApi.stop(graph, entry.code)
                PlaylistShareStore.remove(graph.app, key)
                Toasts.show(graph.app.getString(R.string.share_pl_stopped))
            } catch (e: CancellationException) {
                throw e
            } catch (e: ShareException) {
                Toasts.show(graph.app.getString(PlaylistShareApi.message(e.problem)))
            } finally {
                _busy.update { it - playlistId }
            }
        }
    }

    /** "Salin tautan". */
    fun copy(graph: AppGraph, code: String) {
        val url = PlaylistCodes.link(code) ?: return
        val cm = graph.app.getSystemService(ClipboardManager::class.java) ?: return
        runCatching { cm.setPrimaryClip(ClipData.newPlainText("Auvalys", url)) }
        Toasts.show(graph.app.getString(R.string.share_pl_copied))
    }

    private fun claim(id: String): Boolean {
        while (true) {
            val now = _busy.value
            if (id in now) return false
            if (_busy.compareAndSet(now, now + id)) return true
        }
    }

    private fun fail(graph: AppGraph, playlistId: String, p: ShareProblem) {
        // the account's gate opens by itself; this menu makes room for it
        if (p == ShareProblem.NEED_ACCOUNT) {
            if (menuFor == playlistId) closeMenu()
            return
        }
        if (menuFor == playlistId) failure = playlistId to p else Toasts.show(graph.app.getString(PlaylistShareApi.message(p)))
    }

    /** The songs of [playlistId] go to the server (the same key again replaces them); the phone remembers the code. */
    private suspend fun upload(graph: AppGraph, playlistId: String): Pair<PlaylistEntity, PlaylistShareStore.Entry> {
        val p = graph.db.playlists().get(playlistId) ?: throw ShareException(ShareProblem.FAILED)
        val songs = graph.db.playlists().songs(playlistId).first()
        val key = PlaylistShareJson.keyOf(p.id)
        val snapshot = PlaylistShareJson.snapshot(key, p.title, PlaylistShareJson.plan(songs)) ?: throw ShareException(ShareProblem.EMPTY)
        val up = PlaylistShareApi.upload(graph, snapshot)
        val entry = PlaylistShareStore.Entry(up.code, PlaylistShareJson.cleanTitle(p.title), snapshot.sent, up.updated.takeIf { it > 0 } ?: System.currentTimeMillis())
        PlaylistShareStore.put(graph.app, key, entry)
        return p to entry
    }

    /** "Diperbarui 2 jam yang lalu" / "Diperbarui baru saja". */
    fun updatedLine(context: android.content.Context, at: Long): String? {
        if (at <= 0) return null
        val now = System.currentTimeMillis()
        val text = if (now - at < 60_000) context.getString(R.string.share_pl_just_now) else DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString()
        return context.getString(R.string.share_pl_updated_at, text)
    }
}

/** Whether the playlist [playlistId] is shared by the signed-in account (for the page's "Dibagikan" mark). */
@Composable
internal fun rememberShared(playlistId: String): PlaylistShareStore.Entry? {
    val context = LocalContext.current
    val signed = rememberSignedIn()
    LaunchedEffect(signed) { if (signed == true) PlaylistShareStore.load(context) }
    val map by PlaylistShareStore.state.collectAsState()
    val key = remember(playlistId) { PlaylistShareJson.keyOf(playlistId) }
    return if (signed == true) map[key] else null
}

/**
 * The share menu and the stop question over every screen (StartHost draws it once). The menu is the app's item menu
 * (the iOS pull-down from the press point) with the playlist on its card.
 */
@Composable
internal fun PlaylistShareHost(graph: AppGraph) {
    PlaylistShare.menuFor?.let { id -> ShareMenu(graph, id) }
    PlaylistShare.stopFor?.let { id ->
        AuDialog(
            title = stringResource(R.string.share_pl_stop_title),
            message = stringResource(R.string.share_pl_stop_line),
            buttons =
                listOf(
                    DialogButton(stringResource(R.string.look_cancel), cancel = true) { PlaylistShare.closeStop() },
                    DialogButton(stringResource(R.string.share_pl_stop_confirm), destructive = true) { PlaylistShare.stop(graph, id) },
                ),
            onDismiss = { PlaylistShare.closeStop() },
        )
    }
}

@Composable
private fun ShareMenu(graph: AppGraph, playlistId: String) {
    val context = LocalContext.current
    val playlist by produceState<Pair<Boolean, PlaylistEntity?>>(false to null, playlistId) { value = true to graph.db.playlists().get(playlistId) }
    val songs by remember(playlistId) { graph.db.playlists().songs(playlistId) }.collectAsState(initial = null)
    val covers by remember(playlistId) { graph.db.playlists().covers(playlistId) }.collectAsState(initial = emptyList())
    val busy by PlaylistShare.busy.collectAsState()
    val shared = rememberShared(playlistId)
    LaunchedEffect(playlistId) { PlaylistShare.refresh(graph) }
    if (!playlist.first) return
    val p = playlist.second
    if (p == null) {
        LaunchedEffect(Unit) { PlaylistShare.closeMenu() }
        return
    }
    val all = songs
    val plan = remember(all) { all?.let { PlaylistShareJson.plan(it) } }
    val working = playlistId in busy
    val failed = PlaylistShare.failure?.takeIf { it.first == playlistId }?.second
    val dismiss = { PlaylistShare.closeMenu() }
    MenuSheet(dismiss, header = {
        MenuHeader(
            cover = { m ->
                when {
                    p.thumbnailUrl != null -> CoverImage(p.thumbnailUrl, m, RoundedCornerShape(10.dp), seed = p.id)
                    else -> MosaicCover(covers, m, RoundedCornerShape(10.dp), p.id)
                }
            },
            title = p.title,
            subtitle = if (shared != null) stringResource(R.string.share_pl_sharing) else stringResource(R.string.share_pl_menu_title),
        )
    }) {
        MenuGroup {
            // the one line under "Bagikan tautan": what is happening, what went wrong, or what will not be shared
            val note =
                when {
                    working -> stringResource(R.string.share_pl_working)
                    failed != null -> stringResource(PlaylistShareApi.message(failed))
                    plan == null -> null
                    plan.songs.isEmpty() -> stringResource(R.string.share_pl_none_shareable)
                    plan.skipped > 0 -> {
                        val phoneOnly = all.orEmpty().none { it.uploaded && !it.id.startsWith("local:") }
                        pluralStringResource(if (phoneOnly) R.plurals.share_pl_skipped_phone else R.plurals.share_pl_skipped, plan.skipped, plan.skipped)
                    }
                    plan.capped > 0 -> stringResource(R.string.share_pl_capped)
                    else -> null
                }
            MenuRow(
                AuIcons.Share,
                stringResource(R.string.share_pl_link),
                note,
                enabled = plan != null && plan.songs.isNotEmpty(),
                iconContent = if (working) ({ BrandLoader(size = 22.dp) }) else null,
            ) { PlaylistShare.share(graph, p.id, send = true) }
            if (shared != null) {
                MenuRow(AuIcons.Copy, stringResource(R.string.share_pl_copy), enabled = !working) {
                    PlaylistShare.closeMenu()
                    PlaylistShare.copy(graph, shared.code)
                }
                MenuRow(AuIcons.Sync, stringResource(R.string.share_pl_update), PlaylistShare.updatedLine(context, shared.updated), enabled = !working && plan != null && plan.songs.isNotEmpty()) {
                    PlaylistShare.share(graph, p.id, send = false)
                }
            }
        }
        if (shared != null) {
            MenuGroup {
                MenuRow(AuIcons.Close, stringResource(R.string.share_pl_stop), destructive = true, enabled = !working) { PlaylistShare.askStop(p.id) }
            }
        }
        MenuGroup {
            MenuRow(AuIcons.QueueMusic, stringResource(R.string.share_pl_text_list), enabled = all != null) {
                PlaylistShare.closeMenu()
                ShareLinks.send(context, MenuActions.titlesText(p.title, all.orEmpty()), p.title)
            }
            p.remoteId?.let { remote ->
                MenuRow(AuIcons.Link, stringResource(R.string.share_pl_youtube)) {
                    PlaylistShare.closeMenu()
                    ShareLinks.send(context, ShareLinks.playlist(remote), p.title)
                }
            }
        }
    }
}
