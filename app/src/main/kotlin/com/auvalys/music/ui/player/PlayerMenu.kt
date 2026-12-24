package com.auvalys.music.ui.player

import android.content.Intent
import android.media.audiofx.AudioEffect
import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.ActionContext
import com.auvalys.music.core.feature.Features
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.PlayerAction
import com.auvalys.music.feature.library.CoverImage
import com.auvalys.music.feature.library.SongRepo
import com.auvalys.music.feature.menus.MenuHeader
import com.auvalys.music.feature.menus.MenuHeart
import com.auvalys.music.feature.playback.PlaybackDialogs
import com.auvalys.music.feature.playlists.AddToPlaylistDialog
import com.auvalys.music.feature.sound.SoundPrefs
import com.auvalys.music.feature.sound.eq.EqActive
import com.auvalys.music.feature.sound.eq.EqStore
import com.auvalys.music.playback.PlaybackHub
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.playback.SleepState
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.icons.CustomIcons
import com.auvalys.music.ui.icons.IconFamily
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuActionSheet
import com.auvalys.music.ui.theme.AuMenuItem
import com.auvalys.music.ui.theme.AuMenuLabel
import com.auvalys.music.ui.theme.AuMenuPalette
import com.auvalys.music.ui.theme.AuPopupMenu
import com.auvalys.music.ui.theme.MenuAnchor
import com.auvalys.music.ui.theme.MenuSectionBreak
import com.auvalys.music.ui.theme.PaletteItem
import com.auvalys.music.ui.theme.PopType
import com.auvalys.music.ui.theme.SheetAction
import com.auvalys.engine.model.Track
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The full player's menu (the three-dot button, visual spec 7B.18): the app's own iOS pull-down menu, the same
 * component every other menu of Auvalys is made of. It springs out of the button, shows the song, four round buttons
 * (Playlist, Bagikan, Radio, Timer), the "Lagu" rows, the "Suara" rows and "Tindakan lain". Which entries it holds and
 * when each can run is PlayerMenuState (PlayerMenuModel.kt); every action keeps what it did in the old grid.
 */

/**
 * The menu and the sheet of "Bagikan" (song card or video), which must outlive the menu: [show] opens the menu below
 * [anchor], the button's bounds on the screen; with no song nothing shows.
 */
@Composable
internal fun PlayerMenuHost(
    player: PlayerConnection,
    graph: AppGraph,
    item: MediaItem?,
    show: Boolean,
    anchor: MenuAnchor?,
    onDismiss: () -> Unit,
    open: (Route) -> Unit,
) {
    val context = LocalContext.current
    // the feature actions are listed when the menu (or its share sheet) first needs them, not when the player is composed
    val listed = remember(IconFamily.style) { lazy(LazyThreadSafetyMode.NONE) { Features.playerActions() } }
    var shareChoice by remember { mutableStateOf(false) }
    // "Playlist": the song menu's add-to-playlist dialog straight away (not the whole song menu); it outlives the menu
    var addTo by remember { mutableStateOf<PlaylistTarget?>(null) }
    val scope = rememberCoroutineScope()
    val ctx = ActionContext(context, graph, player, open)
    if (show && item != null) {
        PlayerMenu(player, graph, item, listed.value, ctx, anchor, onDismiss, onAddToPlaylist = {
            val track = item.toTrack()
            // as in the song menu: a song not stored yet gets the online variant (with "Lagu yang disukai")
            scope.launch {
                val stored = runCatching { graph.db.songs().get(track.videoId) }.getOrNull()
                addTo = PlaylistTarget(track, online = stored == null)
            }
        }) { shareChoice = true }
    }
    addTo?.let { target ->
        AddToPlaylistDialog(
            graph,
            load = { listOf(graph.db.songs().get(target.track.videoId) ?: SongRepo.storeOne(graph, target.track)) },
            includeLiked = target.online,
            onDismiss = { addTo = null },
        )
    }
    if (shareChoice && item != null) {
        val actions = listed.value
        val shareVideo = actions.firstOrNull { it.id == "share_video" }
        AuActionSheet(
            title = stringResource(R.string.look_share),
            actions =
                listOfNotNull(
                    if (!item.isLocal) SheetAction(stringResource(R.string.share_song_card)) { shareCardNow(context, ctx, actions, item) } else null,
                    shareVideo?.let { v -> SheetAction(stringResource(R.string.lyrics_share_video)) { runCatching { v.onClick(ctx) } } },
                ),
            onDismiss = { shareChoice = false },
        )
    }
}

/** The song "Playlist" adds to; [online] = not stored yet (the dialog then offers "Lagu yang disukai" too). */
private data class PlaylistTarget(val track: Track, val online: Boolean)

/** The song card: the share-song-card action, or the plain link as text when the feature is not there. */
private fun shareCardNow(context: android.content.Context, ctx: ActionContext, actions: List<PlayerAction>, item: MediaItem) {
    val card = actions.firstOrNull { it.id == "share_song_card" }
    if (card != null) runCatching { card.onClick(ctx) } else shareSong(context, item)
}

@Composable
private fun PlayerMenu(
    player: PlayerConnection,
    graph: AppGraph,
    item: MediaItem,
    actions: List<PlayerAction>,
    ctx: ActionContext,
    anchor: MenuAnchor?,
    onDismiss: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onShareChoice: () -> Unit,
) {
    val context = LocalContext.current
    fun action(id: String): PlayerAction? = actions.firstOrNull { it.id == id }
    val artistId = item.mediaMetadata.extras?.getString(ItemExtras.ARTIST_ID)
    val albumId = item.mediaMetadata.extras?.getString(ItemExtras.ALBUM_ID)
    val shareVideo = action("share_video")
    val state = PlayerMenuState(item.isLocal, shareVideo != null, ItemMenus.available, artistId != null, albumId != null)
    val extras = actions.filter { it.id !in PlayerMenuKnownActions }
    val timerLeft = rememberTimerLeft()

    AuPopupMenu(
        onDismiss = onDismiss,
        anchor = anchor,
        longPress = false,
        header = {
            val liked = rememberLiked(graph, item)
            MenuHeader(
                cover = { CoverImage(item.mediaMetadata.artworkUri?.toString(), it, RoundedCornerShape(10.dp), seed = item.mediaId) },
                title = item.titleText,
                subtitle = item.artistText.takeIf { it.isNotBlank() },
            ) { MenuHeart(liked) { toggleLike(graph, item, !liked) } }
        },
    ) {
        val sleep = action("sleep_timer")
        AuMenuPalette(
            state.palette.map { entry ->
                when (entry) {
                    PlayerMenuEntry.PLAYLIST ->
                        PaletteItem(menuIcon(PlayerMenuEntry.PLAYLIST), stringResource(R.string.pm_cap_playlist), state.enabled(entry)) {
                            onDismiss()
                            onAddToPlaylist()
                        }
                    PlayerMenuEntry.SHARE ->
                        PaletteItem(menuIcon(PlayerMenuEntry.SHARE), stringResource(R.string.look_share), state.enabled(entry)) {
                            onDismiss()
                            // with the share video available the song card or the video is asked in an action sheet
                            if (shareVideo != null) onShareChoice() else shareCardNow(context, ctx, actions, item)
                        }
                    PlayerMenuEntry.RADIO ->
                        PaletteItem(menuIcon(PlayerMenuEntry.RADIO), stringResource(R.string.pm_cap_radio), state.enabled(entry)) {
                            onDismiss()
                            player.uiStartRadio(item)
                            Toasts.show(context.getString(R.string.look_starting_radio))
                        }
                    else ->
                        // the timer: its time left under the name while it runs; a tap cancels it or opens its dialog
                        PaletteItem(menuIcon(PlayerMenuEntry.TIMER), PlayerMenuText.timerLabel(stringResource(R.string.pm_cap_timer), timerLeft), sleep != null, active = timerLeft != null) {
                            onDismiss()
                            sleep?.let { runCatching { it.onClick(ctx) } }
                        }
                }
            },
        )

        // Lagu
        MenuSectionBreak()
        SectionRows(stringResource(R.string.pm_section_song), state.songRows) { entry ->
            when (entry) {
                PlayerMenuEntry.ALBUM ->
                    AuMenuItem(stringResource(R.string.go_to_album), onClick = {
                        onDismiss()
                        albumId?.let { ctx.open(Route.Album(it)) }
                    }, icon = menuIcon(PlayerMenuEntry.ALBUM))
                PlayerMenuEntry.ARTIST ->
                    AuMenuItem(stringResource(R.string.go_to_artist), onClick = {
                        onDismiss()
                        artistId?.let { ctx.open(Route.Artist(it)) }
                    }, icon = menuIcon(PlayerMenuEntry.ARTIST))
                PlayerMenuEntry.COPY_LINK ->
                    AuMenuItem(stringResource(R.string.look_copy_link), onClick = {
                        onDismiss()
                        copyText(context, "link", item.watchLink())
                        Toasts.show(context.getString(R.string.look_copied))
                    }, icon = menuIcon(PlayerMenuEntry.COPY_LINK))
                PlayerMenuEntry.POSTER ->
                    action("poster")?.let { a -> ActionRow(a, menuIcon(PlayerMenuEntry.POSTER), ctx, onDismiss) }
                else ->
                    action("listen_together")?.let { a -> ActionRow(a, menuIcon(PlayerMenuEntry.LISTEN_TOGETHER), ctx, onDismiss) }
            }
        }

        // Suara
        MenuSectionBreak()
        SectionRows(stringResource(R.string.pm_section_sound), state.soundRows) { entry ->
            when (entry) {
                PlayerMenuEntry.EQUALIZER ->
                    action("equalizer")?.let { a ->
                        val on by EqStore.enabled.collectAsState()
                        val data by EqStore.data.collectAsState()
                        val name = if (on) (data.active as? EqActive.Profile)?.let { p -> data.profiles.firstOrNull { it.id == p.id }?.name } else null
                        ActionRow(a, menuIcon(PlayerMenuEntry.EQUALIZER), ctx, onDismiss, value = name)
                    }
                PlayerMenuEntry.STYLE ->
                    action("sound_style")?.let { a ->
                        val styleNow by ctx.graph.prefs.state(SoundPrefs.Style)
                        ActionRow(a, menuIcon(PlayerMenuEntry.STYLE), ctx, onDismiss, value = stringResource(styleNow.label))
                    }
                PlayerMenuEntry.TEMPO -> {
                    val tempo by ctx.graph.prefs.state(SoundPrefs.Tempo)
                    val semis by ctx.graph.prefs.state(SoundPrefs.PitchSemitones)
                    val value = PlayerMenuText.tempoValue(tempo, semis, Locale.getDefault()) { context.getString(R.string.playback_semitones, it) }
                    AuMenuItem(stringResource(R.string.playback_tempo_title), onClick = {
                        onDismiss()
                        val a = action("tempo")
                        if (a != null) runCatching { a.onClick(ctx) } else PlaybackDialogs.open = PlaybackDialogs.Kind.TEMPO
                    }, icon = menuIcon(PlayerMenuEntry.TEMPO), trailing = { MenuValue(value) })
                }
                PlayerMenuEntry.AMBIENT ->
                    action("ambient")?.let { a -> ActionRow(a, menuIcon(PlayerMenuEntry.AMBIENT), ctx, onDismiss) }
                else ->
                    AuMenuItem(stringResource(R.string.sound_action_system_eq), onClick = {
                        onDismiss()
                        val a = action("system_equalizer")
                        if (a != null) runCatching { a.onClick(ctx) } else openSystemEqualizerPanel(context, player)
                    }, icon = menuIcon(PlayerMenuEntry.SYSTEM_EQ))
            }
        }

        // player actions of features the menu does not know: rows of their own, then the full song menu
        MenuSectionBreak()
        extras.forEach { a -> ActionRow(a, a.icon, ctx, onDismiss) }
        state.lastRow.forEach {
            AuMenuItem(stringResource(R.string.look_more_actions), onClick = {
                onDismiss()
                ItemMenus.open(item.toTrack())
            }, icon = menuIcon(PlayerMenuEntry.MORE))
        }
    }
}

/** The icon of an entry in the active icon family (the keys are [PlayerMenuIcons]; reading it redraws when the family changes). */
@Composable
private fun menuIcon(entry: PlayerMenuEntry): ImageVector = IconFamily.get(PlayerMenuIcons.key(entry)) { CustomIcons.Blank }

/**
 * A section: its grey title and its rows. The title and the first row are one child of the menu's stack, so no hairline
 * runs between a title and the row under it (as in an iOS menu); hairlines still run between the rows.
 */
@Composable
private fun SectionRows(title: String, entries: List<PlayerMenuEntry>, row: @Composable (PlayerMenuEntry) -> Unit) {
    if (entries.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        AuMenuLabel(title)
        row(entries.first())
    }
    entries.drop(1).forEach { row(it) }
}

/** A feature's action as a row: it closes the menu, then does what the action does (an own dialog, page or screen). */
@Composable
private fun ActionRow(a: PlayerAction, icon: androidx.compose.ui.graphics.vector.ImageVector, ctx: ActionContext, onDismiss: () -> Unit, value: String? = null) {
    val run = {
        onDismiss()
        runCatching { a.onClick(ctx) }
        Unit
    }
    if (value.isNullOrEmpty()) {
        AuMenuItem(stringResource(a.label), onClick = run, icon = icon)
    } else {
        AuMenuItem(stringResource(a.label), onClick = run, icon = icon, trailing = { MenuValue(value) })
    }
}

/** The grey value at the end of a row ("Sped up", "1,25×"). */
@Composable
private fun RowScope.MenuValue(text: String) {
    Text(text, style = PopType.itemSub(), color = Au.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp))
}

/** The time the sleep timer has left ("12:30"), "Akhir lagu" in end-of-song mode, or null; ticks every second while it counts down. */
@Composable
private fun rememberTimerLeft(): String? {
    val sleep by PlaybackHub.sleep.collectAsState()
    val left by produceState<Long?>(null, sleep) {
        val s = sleep
        if (s is SleepState.Countdown) {
            while (true) {
                value = (s.endsAtElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                delay(1000L - (SystemClock.elapsedRealtime() % 1000L))
            }
        } else {
            value = null
        }
    }
    return when (sleep) {
        is SleepState.Countdown -> left?.let { formatTime(it) }
        SleepState.EndOfSong -> stringResource(R.string.playback_sleep_end_of_song)
        else -> null
    }
}

/** Opens the phone's own equalizer panel for the app's audio session; does nothing when the phone has none. */
internal fun openSystemEqualizerPanel(context: android.content.Context, player: PlayerConnection) {
    val session = player.controller?.sessionExtras?.getInt("audio_session_id", 0) ?: 0
    val intent =
        Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
            .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session)
            .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { if (intent.resolveActivity(context.packageManager) != null) context.startActivity(intent) }
}
