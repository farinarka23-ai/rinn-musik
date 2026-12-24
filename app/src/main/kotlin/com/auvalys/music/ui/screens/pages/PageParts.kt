package com.auvalys.music.ui.screens.pages

import com.auvalys.music.ui.components.RowState
import com.auvalys.music.ui.components.SpecRow
import com.auvalys.music.ui.components.RowCover
import com.auvalys.music.ui.components.RowNumber
import com.auvalys.music.ui.components.RowMoreButton
import com.auvalys.music.ui.components.SongBadges
import com.auvalys.music.ui.components.SpecGridItem
import com.auvalys.music.ui.components.SpecCover
import com.auvalys.music.ui.components.SectionTitle
import com.auvalys.music.ui.components.SortHeader
import com.auvalys.music.ui.components.ExpandableText
import com.auvalys.music.ui.components.ContainedLoader
import com.auvalys.music.ui.components.SpecHero
import com.auvalys.music.ui.components.HeroMeta
import com.auvalys.music.ui.components.HeroActionRow
import com.auvalys.music.ui.components.TopBarHeight
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.iosSquash
import com.auvalys.music.ui.components.clockLength
import com.auvalys.music.ui.components.joinArtists
import com.auvalys.music.ui.components.AlbumPlayDisc

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.playback.toMediaItem
import com.auvalys.music.ui.components.Artwork
import com.auvalys.music.ui.components.ExplicitMark
import com.auvalys.music.ui.components.ItemActions
import com.auvalys.music.ui.components.ItemCard
import com.auvalys.music.ui.components.ShelfHeader
import com.auvalys.music.ui.components.TrackMenu
import com.auvalys.music.ui.components.formatDuration
import com.auvalys.music.ui.components.subtitleOf
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.screens.common.BarIcon
import com.auvalys.music.ui.screens.common.YtIcons
import com.auvalys.music.ui.screens.common.say
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Shelf
import com.auvalys.engine.model.Thumbnail
import com.auvalys.engine.model.Track
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import kotlin.math.roundToInt

/*
 * Pieces shared by the album, artist, playlist and podcast pages: the hero header (25.7), its top bar, song rows with
 * badges, multi-select, list search, folded descriptions with links and the draggable scrollbar.
 */

// ---- hero header ----------------------------------------------------------------------------------------------------

@Composable
internal fun heroHeight(): Dp = com.auvalys.music.ui.components.heroCoverHeight()

/**
 * The hero header (spec 5.2): the cover reaching the top edge (pages put it first in a list without top padding),
 * dissolving into the page, the title block overlapping it by 72 dp.
 */
@Composable
internal fun HeroHeader(thumbnails: List<Thumbnail>, title: String, px: Int = 960, content: @Composable ColumnScope.() -> Unit) {
    val url = remember(thumbnails, px) { thumbnails.pick(px / 2)?.sized(px) }
    SpecHero(title = title, coverUrl = url, content = content)
}

/** A header without a cover (special lists, or when YouTube sent no picture). */
@Composable
internal fun PlainHeader(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = TopBarHeight).padding(horizontal = 20.dp)) {
        Text(title, style = Ts.display, color = Au.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        content()
    }
}

@Composable
internal fun MetaLine(text: String?) = HeroMeta(text)

/** The primary pill of a hero header (spec 5.2): 48 dp ink pill taking the free width; [ink] false = the outline pill. */
@Composable
internal fun RowScope.InkPill(text: String, icon: ImageVector?, ink: Boolean = true, onClick: () -> Unit) {
    com.auvalys.music.ui.components.InkPill(text, Modifier.weight(1f), icon = icon, outline = !ink, onClick = onClick)
}

/** A 48 dp round glass button of a hero header (spec 5.2). */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun GlassCircle(icon: ImageVector, label: String?, tint: Color = Au.colors.text, onClick: () -> Unit) {
    com.auvalys.music.ui.components.GlassCircle(icon, label, onClick = onClick)
}

/** The row of actions under a hero title: 20 dp above, 12 dp below, 12 dp apart. */
@Composable
internal fun HeroActions(content: @Composable RowScope.() -> Unit) = HeroActionRow(content = content)

/** How opaque the top bar over a hero is: it fades in after 180 dp of scroll, over 110 dp. */
@Composable
internal fun heroScrim(list: LazyListState, opaque: Boolean): () -> Float {
    val density = LocalDensity.current
    val start = with(density) { 180.dp.toPx() }
    val span = with(density) { 110.dp.toPx() }
    return remember(list, opaque, start, span) {
        { if (opaque || list.firstVisibleItemIndex > 0) 1f else ((list.firstVisibleItemScrollOffset - start) / span).coerceIn(0f, 1f) }
    }
}

/**
 * The top bar over a hero (spec 5.1): 64 dp, transparent; behind it the page-coloured scrim (Kaca: gradient 86 % ->
 * 58 % -> 0; Datar: solid) whose opacity is [scrim], which also fades the title in. Bare icons, no discs.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HeroBar(title: String, scrim: () -> Float, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    val bg = Au.colors.background
    val glass = Au.look.glass
    val nav = com.auvalys.music.ui.nav.LocalNavigator.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                val a = scrim()
                if (a <= 0f) return@drawBehind
                if (glass) {
                    drawRect(Brush.verticalGradient(0f to bg.copy(alpha = 0.86f * a), 0.65f to bg.copy(alpha = 0.58f * a), 1f to bg.copy(alpha = 0f)))
                } else {
                    drawRect(bg.copy(alpha = a))
                }
            }
            .statusBarsPadding()
            .height(TopBarHeight)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val interactions = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        Box(
            Modifier
                .size(48.dp)
                .iosSquash(interactions)
                .clip(CircleShape)
                .combinedClickable(
                    interactionSource = interactions,
                    indication = androidx.compose.material3.ripple(bounded = false, radius = 24.dp, color = Au.colors.text),
                    onClick = onBack,
                    onLongClick = nav?.let { n -> { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); n.backToRoot() } },
                ),
            contentAlignment = Alignment.Center,
        ) { Icon(AuIcons.Back, stringResource(R.string.pages_back), tint = Au.colors.text, modifier = Modifier.size(24.dp)) }
        Text(
            title,
            style = Ts.section,
            color = Au.colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 4.dp).graphicsLayer { alpha = scrim() },
        )
        actions()
    }
}

/** An action icon of a page bar: 48 dp, a bare 24 dp glyph (text2, as Material top-bar actions). */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun BarCircle(icon: ImageVector, label: String?, scrim: () -> Float, onClick: () -> Unit) {
    com.auvalys.music.ui.components.BarAction(icon, label, onClick = onClick)
}

/** Space a list needs at the top when the header is hidden (search) so rows start under the bar. */
@Composable
internal fun BarSpace() {
    Spacer(Modifier.fillMaxWidth().statusBarsPadding().height(TopBarHeight))
}

/** The contained Auvalys loader centred in the page (spec 8.4). */
@Composable
internal fun CenterSpinner(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ContainedLoader() }
}

// ---- texts ----------------------------------------------------------------------------------------------------------

/** "41:23" / "1:02:45": the total length as a clock string (spec 5.4); null when unknown. */
@Suppress("UNUSED_PARAMETER")
internal fun lengthText(res: Resources, totalSec: Long): String? = clockLength(totalSec)

internal fun totalSeconds(tracks: List<Track>): Long = tracks.sumOf { (it.durationSec ?: 0).toLong() }

/** "Artis dan Artis • 3:45" of a list row (spec 1.2.2). */
internal fun rowSubtitle(track: Track): String =
    listOfNotNull(joinArtists(track.artists.map { it.name }).takeIf { it.isNotEmpty() }, formatDuration(track.durationSec).takeIf { it.isNotEmpty() }).joinToString(" • ")

private val URL_PATTERN = Regex("https?://[^\\s]+")
private val MARKS = Regex("\\p{Mn}+")

/** Lower case without accents, for list search. */
internal fun fold(s: String): String = MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase()

internal fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Copies [text] and confirms it with a message. */
internal fun copyLink(context: Context, text: String) {
    val ok =
        runCatching {
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Auvalys", text)) != null
        }.getOrDefault(false)
    if (ok) context.say(R.string.pages_link_copied)
}

/** A description folded to 3 lines with "Tampilkan lebih banyak / sedikit" and links in ink (spec 1.8.8). */
@Composable
internal fun FoldText(text: String, modifier: Modifier = Modifier, lines: Int = 3) {
    ExpandableText(text, modifier, lines)
}

// ---- playing --------------------------------------------------------------------------------------------------------

/**
 * Plays lists from a page. It uses the player when the page has one (waiting up to 8 s for it, never dropping a tap
 * silently), else the plain [ItemActions].
 */
internal class PagePlay(
    private val context: Context,
    private val scope: CoroutineScope,
    val player: PlayerConnection?,
    private val actions: ItemActions,
    private val onShuffle: ((List<Track>) -> Unit)?,
) {
    fun play(tracks: List<Track>, start: Int = 0, shuffled: Boolean = false) {
        if (tracks.isEmpty()) {
            context.say(R.string.pages_nothing_to_play)
            return
        }
        val i = start.coerceIn(0, tracks.lastIndex)
        val p = player
        if (p == null) {
            if (shuffled) onShuffle?.invoke(tracks) ?: actions.onPlay(tracks.random(), tracks) else actions.onPlay(tracks[i], tracks)
            return
        }
        withPlayer(p) { it.playList(tracks, i, shuffled) }
    }

    fun toggle() {
        player?.let { p -> withPlayer(p) { it.toggle() } }
    }

    fun playNext(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val p = player
        if (p == null) {
            tracks.asReversed().forEach(actions.onPlayNext)
        } else {
            withPlayer(p) { pl -> if (pl.queue.isEmpty()) pl.playList(tracks) else tracks.asReversed().forEach { pl.playNext(it) } }
        }
        context.say(context.resources.getQuantityString(R.plurals.pages_msg_play_next, tracks.size, tracks.size))
    }

    fun addToQueue(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val p = player
        if (p == null) {
            tracks.forEach(actions.onAddToQueue)
        } else {
            withPlayer(p) { pl ->
                val c = pl.controller
                if (pl.queue.isEmpty() || c == null) pl.playList(tracks) else c.addMediaItems(tracks.map { it.toMediaItem() })
            }
        }
        context.say(context.resources.getQuantityString(R.plurals.pages_msg_queue, tracks.size, tracks.size))
    }

    private fun withPlayer(p: PlayerConnection, block: (PlayerConnection) -> Unit) {
        if (p.controller != null) {
            runCatching { block(p) }.onFailure { android.util.Log.w("Auvalys", "player call failed", it) }
            return
        }
        scope.launch {
            val ready = withTimeoutOrNull(8_000) { snapshotFlow { p.controller }.first { it != null } }
            if (ready == null) {
                context.say(R.string.pages_player_not_ready)
            } else {
                runCatching { block(p) }.onFailure { android.util.Log.w("Auvalys", "player call failed", it) }
            }
        }
    }
}

@Composable
internal fun rememberPagePlay(screen: ScreenScope?, actions: ItemActions, onShuffle: ((List<Track>) -> Unit)? = null): PagePlay {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(screen?.player, actions) { PagePlay(context.applicationContext, scope, screen?.player, actions, onShuffle) }
}

// ---- row marks ------------------------------------------------------------------------------------------------------

/** Ids of liked, library and downloaded songs, for the small badges of rows. */
internal data class Marks(val liked: Set<String>, val library: Set<String>, val downloaded: Set<String>) {
    companion object {
        val NONE = Marks(emptySet(), emptySet(), emptySet())
    }
}

internal fun marksOf(graph: AppGraph): Flow<Marks> {
    val dao = graph.db.ytPages()
    return combine(dao.likedIds(), dao.libraryIds(), dao.downloadedIds()) { l, a, d -> Marks(l.toHashSet(), a.toHashSet(), d.toHashSet()) }
        .flowOn(Dispatchers.Default)
        .catch { emit(Marks.NONE) }
}

// ---- rows -----------------------------------------------------------------------------------------------------------

/**
 * A song row of a page (spec 1.2.1, 5.3): 64 dp, the cover (or the track [number] in the 48 dp slot), the title, badges
 * (liked, explicit, in library, downloaded) and [subtitle]; the playing row is tinted surface2 with the active chip
 * (bars in the number slot). `more_vert` opens the item menu; [selected] non-null shows a checkbox instead, a selected
 * row gets surface3 when [selectedTint] and the selection mark on its cover. A row that is not [enabled] cannot be
 * tapped (hidden explicit songs are not dimmed).
 */
@Composable
internal fun PageSongRow(
    track: Track,
    actions: ItemActions,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    number: Int? = null,
    playing: Boolean = false,
    liked: Boolean = false,
    inLibrary: Boolean = false,
    downloaded: Boolean = false,
    selected: Boolean? = null,
    enabled: Boolean = true,
    subtitle: String = rowSubtitle(track),
    isPlaying: Boolean = true,
    selectedTint: Boolean = true,
    downloading: Boolean = false,
    onSelect: ((Boolean) -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    val url = remember(track) { track.thumbnails.pick(96)?.sized(144) }
    SpecRow(
        title = track.title,
        subtitle = subtitle,
        state = if (selected == true && selectedTint) RowState.SELECTED else if (playing) RowState.ACTIVE else RowState.NORMAL,
        enabled = enabled,
        badges = { SongBadges(liked = liked, explicit = track.explicit, inLibrary = inLibrary, downloading = downloading, downloaded = downloaded) },
        leading = {
            if (number != null) {
                RowNumber(number, active = playing, playing = isPlaying)
            } else {
                RowCover(url, active = playing, playing = isPlaying, selected = selected == true)
            }
        },
        trailing = {
            if (selected != null) {
                SelectMark(selected, onSelect ?: { onClick() })
            } else {
                Box {
                    RowMoreButton({ if (ItemMenus.available) ItemMenus.open(track) else menu = true })
                    TrackMenu(menu, { menu = false }, track, actions)
                }
            }
        },
        onLongClick = onLongClick,
        onClick = onClick,
    )
}

/** The Material checkbox of a selected row: 18 dp box, ink when checked with a bg-coloured tick, text2 outline. */
@Composable
internal fun SelectMark(on: Boolean, onChange: (Boolean) -> Unit = {}) {
    Checkbox(
        checked = on,
        onCheckedChange = onChange,
        colors = CheckboxDefaults.colors(checkedColor = Au.colors.text, uncheckedColor = Au.colors.muted, checkmarkColor = Au.colors.background),
    )
}

/** A grid item filling its cell (spec 1.3.2): square cover r12 (16:9 for songs when [wideSongs]). */
@Composable
internal fun GridCard(item: MusicItem, onClick: () -> Unit, onLongClick: () -> Unit, wideSongs: Boolean = false, onPlayAlbum: (() -> Unit)? = null) {
    val url = remember(item) { item.thumbnails.pick(200)?.sized(480) }
    SpecGridItem(
        title = item.title,
        subtitle = subtitleOf(item),
        aspect = if (wideSongs && item is Track) 16f / 9f else 1f,
        badges = { if (item is com.auvalys.engine.model.Album && item.explicit) com.auvalys.music.ui.components.SubtitleBadge(com.auvalys.music.ui.components.SpecIcons.Explicit) },
        cover = {
            SpecCover(url, Modifier.matchParentSize(), radius = 12.dp)
            if (item is com.auvalys.engine.model.Album && onPlayAlbum != null) AlbumPlayDisc(onPlayAlbum)
        },
        onLongClick = onLongClick,
        onClick = onClick,
    )
}

/** A titled shelf of grid items (spec 5.3): albums, videos, playlists, artists, podcasts, episodes; all square. */
@Composable
internal fun CarouselSection(shelf: Shelf, actions: ItemActions, onMore: (() -> Unit)?) {
    val tracks = remember(shelf) { shelf.items.filterIsInstance<Track>() }
    shelf.title?.let { SectionTitle(it, onMore = onMore) }
    LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
        itemsIndexed(shelf.items, key = { i, item -> "$i:${keyOf(item)}" }) { _, item -> ItemCard(item, actions, tracks) }
    }
}

internal fun keyOf(item: MusicItem): String =
    when (item) {
        is Track -> item.videoId
        is com.auvalys.engine.model.Album -> item.browseId
        is Artist -> item.browseId
        is com.auvalys.engine.model.Playlist -> item.playlistId
    }

// ---- multi-select ---------------------------------------------------------------------------------------------------

/** Which rows are selected, by their index in the page's full list. */
@Stable
internal class Selection {
    var keys by mutableStateOf<Set<Int>>(emptySet())
        private set
    private var anchor = -1

    val active: Boolean get() = keys.isNotEmpty()

    /** Starts selecting with row [i]; while selecting, a long press selects the whole range from the first row. */
    fun longPress(i: Int, visible: List<Int>) {
        if (!active) {
            keys = setOf(i)
            anchor = i
            return
        }
        val a = visible.indexOf(anchor)
        val b = visible.indexOf(i)
        if (a < 0 || b < 0) {
            toggle(i)
            return
        }
        keys = keys + visible.subList(minOf(a, b), maxOf(a, b) + 1)
    }

    fun toggle(i: Int) {
        keys = if (i in keys) keys - i else keys + i
        if (keys.isEmpty()) anchor = -1
    }

    fun setAll(visible: List<Int>, on: Boolean) {
        keys = if (on) keys + visible else keys - visible.toSet()
        if (keys.isEmpty()) anchor = -1
    }

    fun clear() {
        keys = emptySet()
        anchor = -1
    }
}

/**
 * The page's top bar while selecting (spec 19.3): `close`, the count in Section 20/26 Bold ("N dipilih" or, with
 * [countAsSongs], "N lagu"), a select-all checkbox and `more_vert` (disabled while nothing is selected) that opens the
 * selection sheet through [onMenu] (or a small fallback menu).
 */
@Composable
internal fun SelectionBar(
    count: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onSelectAll: (Boolean) -> Unit,
    play: PagePlay,
    scrim: () -> Float = { 1f },
    countAsSongs: Boolean = false,
    onMenu: (() -> Unit)? = null,
    chosen: () -> List<Track>,
) {
    var menu by remember { mutableStateOf(false) }
    val bg = Au.colors.background
    val glass = Au.look.glass
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                val a = scrim()
                if (a <= 0f) return@drawBehind
                if (glass) {
                    drawRect(Brush.verticalGradient(0f to bg.copy(alpha = 0.86f * a), 0.65f to bg.copy(alpha = 0.58f * a), 1f to bg.copy(alpha = 0f)))
                } else {
                    drawRect(bg.copy(alpha = a))
                }
            }
            .statusBarsPadding()
            .height(TopBarHeight)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
            Icon(AuIcons.Close, stringResource(R.string.pages_close), tint = Au.colors.text, modifier = Modifier.size(24.dp))
        }
        Text(
            if (countAsSongs) pluralStringResource(R.plurals.pages_songs, count, count) else stringResource(R.string.spec_n_selected, count),
            style = Ts.section,
            color = Au.colors.text,
            maxLines = 1,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
        SelectMark(allSelected, onSelectAll)
        Box {
            com.auvalys.music.ui.components.BarAction(AuIcons.More, stringResource(R.string.pages_more), enabled = count > 0, tint = Au.colors.text) {
                if (onMenu != null) onMenu() else menu = true
            }
            com.auvalys.music.ui.components.SpecDropdown(menu, { menu = false }) {
                com.auvalys.music.ui.components.SpecMenuItem(stringResource(R.string.pages_play), { menu = false; play.play(chosen()); onClose() })
                com.auvalys.music.ui.components.SpecMenuItem(stringResource(R.string.pages_shuffle), { menu = false; play.play(chosen(), shuffled = true); onClose() })
                com.auvalys.music.ui.components.SpecMenuItem(stringResource(R.string.pages_play_next), { menu = false; play.playNext(chosen()); onClose() })
                com.auvalys.music.ui.components.SpecMenuItem(stringResource(R.string.pages_add_to_queue), { menu = false; play.addToQueue(chosen()); onClose() })
            }
        }
    }
}

// ---- list search ----------------------------------------------------------------------------------------------------

/**
 * The bar while searching a page (spec 8.4, 7.3): the back arrow (closes the search) and, in place of the title, a
 * transparent borderless field in Section 20/26 Bold with the placeholder "Cari" in text2; no clear button. The scrim
 * is fully on.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun ListSearchBar(query: String, onQuery: (String) -> Unit, hint: String, onClose: () -> Unit) {
    val requester = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }
    val bg = Au.colors.background
    val glass = Au.look.glass
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                if (glass) {
                    drawRect(Brush.verticalGradient(0f to bg.copy(alpha = 0.86f), 0.65f to bg.copy(alpha = 0.58f), 1f to bg.copy(alpha = 0f)))
                } else {
                    drawRect(bg)
                }
            }
            .statusBarsPadding()
            .height(TopBarHeight)
            .padding(start = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
            Icon(AuIcons.Back, stringResource(R.string.pages_back), tint = Au.colors.text, modifier = Modifier.size(24.dp))
        }
        Box(Modifier.weight(1f).padding(start = 4.dp)) {
            if (query.isEmpty()) Text(stringResource(R.string.spec_search), style = Ts.section, color = Au.colors.muted, maxLines = 1)
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = Ts.section.copy(color = Au.colors.text),
                cursorBrush = SolidColor(Au.colors.text),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth().focusRequester(requester),
            )
        }
    }
}

/**
 * Indices of [tracks] whose title or artists contain [query] (case and accents ignored), live on every keystroke;
 * null while there is no query.
 */
@Composable
internal fun rememberMatches(tracks: List<Track>, query: String): List<Int>? {
    val q = query.trim()
    if (q.isEmpty()) return null
    return remember(tracks, q) {
        val needle = fold(q)
        tracks.indices.filter { i -> fold(tracks[i].title).contains(needle) || fold(tracks[i].artistNames).contains(needle) }
    }
}

// ---- sort control ---------------------------------------------------------------------------------------------------

/** The sort header (spec 1.7): glass capsule in Kaca, the sort name with `expand_more`, the direction arrow. */
@Composable
internal fun <E> SortControl(options: List<Pair<E, Int>>, selected: E, descending: Boolean, onSelect: (E) -> Unit, onToggle: () -> Unit) {
    val labels = options.map { it.first to stringResource(it.second) }.toMap()
    SortHeader(
        current = selected,
        options = options.map { it.first },
        label = { labels[it].orEmpty() },
        onSelect = onSelect,
        descending = descending,
        onToggle = onToggle,
    )
}

// ---- floating buttons -----------------------------------------------------------------------------------------------

/** A floating pill (Play all, Shuffle, view toggle). */
@Composable
internal fun FloatingPill(icon: ImageVector, text: String, ink: Boolean = true, onClick: () -> Unit) {
    val fg = if (ink) Au.colors.background else Au.colors.text
    Row(
        Modifier.height(48.dp).clip(RoundedCornerShape(50)).background(if (ink) Au.colors.text else Au.colors.surfaceHigh)
            .border(1.dp, Au.colors.line, RoundedCornerShape(50)).clickable(onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = Au.type.item, color = fg, maxLines = 1)
    }
}

// ---- draggable scrollbar --------------------------------------------------------------------------------------------

/**
 * The draggable scrollbar (spec 1.9.2): only for lists of more than 15 rows that do not fit; a 24 dp touch track at the
 * right edge, an 8 x 72 dp thumb with 4 dp corners in ink 80 % (text2 while dragged); dragging jumps the list.
 */
@Composable
internal fun DragScrollbar(list: LazyListState, modifier: Modifier = Modifier) {
    val total by remember { derivedStateOf { list.layoutInfo.totalItemsCount } }
    val fits by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.size >= list.layoutInfo.totalItemsCount } }
    if (total <= 15 || fits) return
    val scope = rememberCoroutineScope()
    val fraction by remember {
        derivedStateOf {
            val n = list.layoutInfo.totalItemsCount
            if (n <= 1) 0f else (list.firstVisibleItemIndex.toFloat() / (n - 1)).coerceIn(0f, 1f)
        }
    }
    var drag by remember { mutableFloatStateOf(-1f) }
    BoxWithConstraints(modifier.fillMaxHeight().width(24.dp)) {
        val density = LocalDensity.current
        val thumb = 72.dp
        val range = with(density) { (maxHeight - thumb).toPx() }.coerceAtLeast(1f)
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(0, (range * (if (drag >= 0f) drag else fraction)).roundToInt()) }
                .size(24.dp, thumb)
                .pointerInput(list) {
                    detectVerticalDragGestures(
                        onDragStart = { drag = fraction },
                        onDragEnd = { drag = -1f },
                        onDragCancel = { drag = -1f },
                    ) { change, dy ->
                        change.consume()
                        drag = (drag.coerceAtLeast(0f) + dy / range).coerceIn(0f, 1f)
                        val n = list.layoutInfo.totalItemsCount
                        val target = (drag * (n - 1)).roundToInt().coerceIn(0, (n - 1).coerceAtLeast(0))
                        scope.launch { runCatching { list.animateScrollToItem(target) } }
                    }
                },
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(Modifier.size(8.dp, thumb).clip(RoundedCornerShape(4.dp)).background(if (drag >= 0f) Au.colors.muted else Au.colors.text.copy(alpha = 0.8f)))
        }
    }
}
