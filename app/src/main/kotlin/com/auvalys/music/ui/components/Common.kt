package com.auvalys.music.ui.components

import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.auvalys.music.R
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.graph
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Load
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.GlassKind
import com.auvalys.music.ui.theme.glass
import com.auvalys.music.ui.theme.pressScale
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Shelf
import com.auvalys.engine.model.Thumbnail
import com.auvalys.engine.model.Track
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What a list row or card does when tapped; screens pass one of these down. */
class ItemActions(
    val onPlay: (Track, List<Track>) -> Unit,
    val onOpen: (MusicItem) -> Unit,
    val onPlayNext: (Track) -> Unit,
    val onAddToQueue: (Track) -> Unit,
)

/** A cover from YouTube thumbnails (cropped, no placeholder colour while it loads, spec 1.4.1). */
@Composable
fun Artwork(thumbnails: List<Thumbnail>, size: Dp, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(8.dp), px: Int = 360) {
    val url = thumbnails.pick(px / 3)?.sized(px)
    Box(modifier.size(size).clip(shape)) {
        if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

/** The explicit badge in front of a subtitle (spec 1.4.5). */
@Composable
fun ExplicitMark() = SubtitleBadge(SpecIcons.Explicit)

fun formatDuration(sec: Int?): String {
    if (sec == null || sec <= 0) return ""
    val d = sec / 86400
    val h = (sec % 86400) / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return when {
        d > 0 -> "%d:%02d:%02d:%02d".format(d, h, m, s)
        h > 0 -> "%d:%02d:%02d".format(h, m, s)
        else -> "%d:%02d".format(m, s)
    }
}

private val SongCount = Regex("""^\d[\d.,]*\s+(lagu|songs?)$""", RegexOption.IGNORE_CASE)

/**
 * Subtitles of online items (spec 1.2.5): song = artists • duration; album = artists • year; artist = none (a library
 * artist keeps its "N lagu"); playlist = author • the song count text.
 */
fun subtitleOf(item: MusicItem): String =
    when (item) {
        is Track -> listOfNotNull(joinArtists(item.artists.map { it.name }).takeIf { it.isNotEmpty() }, formatDuration(item.durationSec).takeIf { it.isNotEmpty() }).joinToString(" • ")
        is Album -> listOfNotNull(joinArtists(item.artists.map { it.name }).takeIf { it.isNotEmpty() }, item.year?.toString()).joinToString(" • ")
        is Artist -> item.subtitle?.takeIf { SongCount.matches(it.trim()) }.orEmpty()
        is Playlist -> listOfNotNull(item.author?.name, item.subtitle).distinct().joinToString(" • ")
    }

/**
 * A YouTube song row (spec 1.2.2): the standard 64 dp row with the cover, "artists • duration" and the badges (liked,
 * explicit, [showLibrary] in library, download state), `more_vert` in ink. With [index] it is the numbered variant: the
 * rank in a 22 dp NavLabel column before the cover, the subtitle without the duration and the duration at the right.
 * The playing song's row is tinted surface2 with the active chip; tapping it toggles pause.
 */
@Composable
fun SongRow(
    track: Track,
    actions: ItemActions,
    list: List<Track>,
    modifier: Modifier = Modifier,
    index: Int? = null,
    playing: Boolean? = null,
    showLibrary: Boolean = false,
    showDuration: Boolean = true,
    swipe: Boolean = true,
) {
    var menu by remember { mutableStateOf(false) }
    val marks = LocalRowMarks.current
    val active = playing ?: (NowPlaying.currentId == track.videoId)
    val isPlaying = NowPlaying.playing
    val showMenu = { if (ItemMenus.available) ItemMenus.open(track) else menu = true }
    val url = remember(track) { track.thumbnails.pick(96)?.sized(144) }
    val artists = joinArtists(track.artists.map { it.name })
    val duration = formatDuration(track.durationSec)
    SwipeToQueue(track, actions, enabled = swipe) {
        SpecRow(
            title = track.title,
            subtitle = if (index != null || !showDuration) artists else listOfNotNull(artists.takeIf { it.isNotEmpty() }, duration.takeIf { it.isNotEmpty() }).joinToString(" • "),
            modifier = modifier,
            state = if (active) RowState.ACTIVE else RowState.NORMAL,
            number = index?.toString(),
            trailingText = if (index != null) duration.takeIf { it.isNotEmpty() } else null,
            badges = {
                SongBadges(
                    liked = track.videoId in marks.liked,
                    explicit = track.explicit,
                    inLibrary = showLibrary && track.videoId in marks.library,
                    downloading = track.videoId in marks.downloading,
                    downloaded = track.videoId in marks.downloaded,
                )
            },
            leading = { RowCover(url, active = active, playing = isPlaying) },
            trailing = {
                Box {
                    RowMoreButton(showMenu)
                    TrackMenu(menu, { menu = false }, track, actions)
                }
            },
            onLongClick = showMenu,
            onClick = { if (active) NowPlaying.player?.toggle() ?: actions.onPlay(track, list) else actions.onPlay(track, list) },
        )
    }
}

@Composable
fun TrackMenu(expanded: Boolean, onDismiss: () -> Unit, track: Track, actions: ItemActions) {
    // the small fallback menu of a song row (when no item menu is registered): an iOS pull-down next to the button
    com.auvalys.music.ui.theme.AuPullDown(expanded, onDismiss) {
        com.auvalys.music.ui.theme.AuMenuItem(stringResource(R.string.play_next), onClick = { onDismiss(); actions.onPlayNext(track) }, icon = com.auvalys.music.ui.icons.AuIcons.PlaylistPlay)
        com.auvalys.music.ui.theme.AuMenuItem(stringResource(R.string.add_to_queue), onClick = { onDismiss(); actions.onAddToQueue(track) }, icon = com.auvalys.music.ui.icons.AuIcons.Queue)
        track.album?.id?.let { id ->
            com.auvalys.music.ui.theme.AuMenuItem(stringResource(R.string.go_to_album), onClick = { onDismiss(); actions.onOpen(Album(id, track.album?.title.orEmpty())) }, icon = com.auvalys.music.ui.icons.AuIcons.Album)
        }
        track.artists.firstOrNull { it.id != null }?.let { a ->
            com.auvalys.music.ui.theme.AuMenuItem(stringResource(R.string.go_to_artist), onClick = { onDismiss(); actions.onOpen(Artist(a.id!!, a.name)) }, icon = com.auvalys.music.ui.icons.AuIcons.Artist)
        }
    }
}

/**
 * A row for albums, artists and playlists in a list (spec 1.2.3 - 1.2.5): the standard 64 dp row, cover 48 dp with
 * 8 dp corners (artists too, never a circle), the kind's subtitle, `more_vert` opening the item's menu.
 */
@Composable
fun ItemRow(item: MusicItem, actions: ItemActions, modifier: Modifier = Modifier, showMore: Boolean = true) {
    val url = remember(item) { item.thumbnails.pick(96)?.sized(144) }
    val open = { if (ItemMenus.available) ItemMenus.open(item) }
    val marks = LocalRowMarks.current
    SpecRow(
        title = item.title,
        subtitle = subtitleOf(item),
        modifier = modifier,
        badges = {
            if (item is Album) {
                if (item.browseId in marks.liked) SubtitleBadge(AuIcons.HeartFilled)
                if (item.explicit) SubtitleBadge(SpecIcons.Explicit)
            }
        },
        leading = { SpecCover(url, Modifier.matchParentSize(), radius = 8.dp) },
        trailing = if (showMore && ItemMenus.available) ({ RowMoreButton(open) }) else null,
        onLongClick = if (ItemMenus.available) open else null,
        onClick = { actions.onOpen(item) },
    )
}

/**
 * A card of a shelf (spec 1.3.2, 1.3.3): the standard grid item with a cover of the grid size (128 / 104 dp) at
 * [aspect] (online songs 16:9 where a screen asks for it), radius 12, title 1 line, Caption subtitle; album cards
 * carry the 32 dp ink play disc; the playing song shows the active chip.
 */
@Composable
fun ItemCard(item: MusicItem, actions: ItemActions, list: List<Track>, @Suppress("UNUSED_PARAMETER") width: Dp = 0.dp, aspect: Float = 1f, coverSize: Dp? = null) {
    var menu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val size = coverSize ?: gridCoverSize()
    val url = remember(item) { item.thumbnails.pick(200)?.sized(480) }
    val active = item is Track && NowPlaying.currentId == item.videoId
    val marks = LocalRowMarks.current
    Box {
        SpecGridItem(
            title = item.title,
            subtitle = if (item is Album) joinArtists(item.artists.map { it.name }).let { a -> listOfNotNull(a.takeIf { it.isNotEmpty() }, item.year?.toString()).joinToString(" • ") } else subtitleOf(item),
            coverHeight = size,
            aspect = aspect,
            badges = {
                when (item) {
                    is Track -> SongBadges(liked = item.videoId in marks.liked, explicit = item.explicit, downloading = item.videoId in marks.downloading, downloaded = item.videoId in marks.downloaded)
                    is Album -> {
                        if (item.browseId in marks.liked) SubtitleBadge(AuIcons.HeartFilled)
                        if (item.explicit) SubtitleBadge(SpecIcons.Explicit)
                    }
                    else -> {}
                }
            },
            cover = {
                SpecCover(url, Modifier.matchParentSize(), radius = 12.dp)
                if (active) ActiveChip(NowPlaying.playing)
                if (item is Album) AlbumPlayDisc { playAlbum(context.graph, item.browseId) }
            },
            onLongClick = { if (ItemMenus.available) ItemMenus.open(item) else if (item is Track) menu = true },
            onClick = {
                if (item is Track) {
                    if (active) NowPlaying.player?.toggle() ?: actions.onPlay(item, list) else actions.onPlay(item, list)
                } else {
                    actions.onOpen(item)
                }
            },
        )
        if (item is Track) TrackMenu(menu, { menu = false }, item, actions)
    }
}

/** Plays an album at once from its card's play disc (its songs in order). */
fun playAlbum(graph: com.auvalys.music.AppGraph, browseId: String) {
    graph.scope.launch {
        val tracks = runCatching { graph.youtube.album(browseId).tracks }.getOrNull().orEmpty()
        if (tracks.isNotEmpty()) withContext(Dispatchers.Main) { NowPlaying.player?.playList(tracks) }
    }
}

/** A shelf title row (spec 1.5.1): Section 20/26 Bold, `arrow_forward` when it opens a page. */
@Composable
fun ShelfHeader(title: String?, onMore: (() -> Unit)? = null) {
    if (title == null) return
    SectionTitle(title, onMore = onMore)
}

/**
 * The column width of the song grids of shelves (spec 2.8.2): 47.5 % of the screen when that is at least 320 dp, else
 * 90 % of the screen.
 */
@Composable
fun songColumnWidth(): Dp {
    val w = LocalConfiguration.current.screenWidthDp.dp
    return if (w * 0.475f >= 320.dp) w * 0.475f else w * 0.9f
}

/**
 * A shelf as YouTube means it: songs as a 4-row grid of song rows (columns 90 % / 47.5 % of the screen, [snap] makes a
 * column rest at the left edge), everything else as a row of grid items (8 dp row padding).
 */
@Composable
fun ShelfView(shelf: Shelf, actions: ItemActions, onMore: (() -> Unit)? = null, label: String? = shelf.label, snap: Boolean = false, numbered: Boolean = false) {
    val tracks = shelf.items.filterIsInstance<Track>()
    val songsShelf = tracks.isNotEmpty() && tracks.size == shelf.items.size
    val play = if (songsShelf) ({ actions.onPlay(tracks.first(), tracks) }) else null
    shelf.title?.let { SectionTitle(it, label = label, onPlayAll = play, onMore = onMore) }
    if (songsShelf) {
        SongGrid(tracks, actions, snap = snap, numbered = numbered)
    } else {
        LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
            items(shelf.items) { item -> ItemCard(item, actions, tracks) }
        }
    }
}

/** A horizontal grid of [rows] song rows per column (spec 2.8.2). */
@Composable
fun SongGrid(tracks: List<Track>, actions: ItemActions, rows: Int = 4, snap: Boolean = false, numbered: Boolean = false, showLibrary: Boolean = false) {
    val columns = tracks.chunked(rows)
    val width = songColumnWidth()
    val state = rememberLazyListState()
    LazyRow(
        state = state,
        flingBehavior = if (snap) rememberSnapFlingBehavior(state, SnapPosition.Start) else androidx.compose.foundation.gestures.ScrollableDefaults.flingBehavior(),
    ) {
        items(columns.size) { c ->
            Column(Modifier.width(width)) {
                columns[c].forEachIndexed { r, t ->
                    SongRow(t, actions, tracks, index = if (numbered) c * rows + r + 1 else null, showLibrary = showLibrary, swipe = false)
                }
            }
        }
    }
}

@Composable
fun <T> LoadBox(state: Load<T>, onRetry: () -> Unit, content: @Composable (T) -> Unit) {
    when (state) {
        is Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ContainedLoader() }
        is Load.Failed ->
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(state.message.ifBlank { stringResource(R.string.load_failed) }, style = Ts.body, color = Au.colors.text, textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(16.dp))
                InkTextButton(stringResource(R.string.retry), onRetry)
            }
        is Load.Ready -> content(state.value)
    }
}

@Composable
fun PillButton(text: String, icon: ImageVector? = null, filled: Boolean = true, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val c = Au.colors
    val shape = RoundedCornerShape(50)
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .pressScale(interactions)
            .then(if (filled) Modifier.clip(shape).background(c.accent) else Modifier.glass(shape, GlassKind.CONTROL).clip(shape))
            .clickableWithLong(interactions, onClick, null)
            .padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (filled) c.onAccent else c.text, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = Au.type.button, color = if (filled) c.onAccent else c.text)
    }
}

/** A filter chip of other areas (settings-like pages); content screens use [SpecChip]. */
@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val c = Au.colors
    val shape = com.auvalys.music.ui.theme.AuShape.Pill
    Text(
        text,
        style = Au.type.chip.copy(fontSize = 14.sp),
        color = if (selected) c.onAccent else c.text.copy(alpha = 0.86f),
        maxLines = 1,
        modifier =
            Modifier
                .pressScale(interactions)
                .clip(shape)
                .background(if (selected) c.accent else c.surfaceHigh)
                .clickableWithLong(interactions, onClick, null)
                .padding(horizontal = 18.dp, vertical = 9.dp),
    )
}

/**
 * Swipe-to-queue of song rows (spec 1.2.8, "Geser lagu" in Tampilan, default off): the row follows the finger 1:1 up
 * to 300 px; behind it a 60 dp strip (right: text2 with `playlist_play` 30 dp; left: ink with `queue_music`), the row
 * itself painted in the page colour while it moves. Releasing at the limit plays next / adds to the queue with a
 * system toast; any release slides back in 300 ms.
 */
@Composable
fun SwipeToQueue(track: Track, actions: ItemActions, enabled: Boolean = true, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val on by context.graph.prefs.state(com.auvalys.music.feature.appearance.LookPrefs.SwipeSongs)
    if (!on || !enabled) {
        content()
        return
    }
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(track)
    val c = Au.colors
    val limit = 300f
    Box(Modifier.fillMaxWidth()) {
        val x = offset.value
        if (x != 0f) {
            val right = x > 0f
            Box(
                Modifier.align(Alignment.Center).fillMaxWidth().height(60.dp).background(if (right) c.muted else c.text),
                contentAlignment = if (right) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Icon(
                    if (right) SpecIcons.PlaylistPlay else SpecIcons.QueueMusic,
                    null,
                    tint = c.background.copy(alpha = 0.9f),
                    modifier = Modifier.padding(horizontal = 24.dp).size(30.dp),
                )
            }
        }
        Box(
            Modifier
                .graphicsLayer { translationX = offset.value }
                .then(if (x != 0f) Modifier.background(c.background) else Modifier)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val v = offset.value
                            val t = latest
                            if (v >= limit) {
                                actions.onPlayNext(t)
                                Toast.makeText(context, context.getString(R.string.play_next), Toast.LENGTH_SHORT).show()
                            } else if (v <= -limit) {
                                actions.onAddToQueue(t)
                                Toast.makeText(context, context.getString(R.string.add_to_queue), Toast.LENGTH_SHORT).show()
                            }
                            scope.launch { offset.animateTo(0f, tween(300)) }
                        },
                        onDragCancel = { scope.launch { offset.animateTo(0f, tween(300)) } },
                    ) { change, dx ->
                        change.consume()
                        scope.launch { offset.snapTo((offset.value + dx).coerceIn(-limit, limit)) }
                    }
                },
        ) { content() }
    }
}
