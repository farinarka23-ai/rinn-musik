package com.auvalys.music.ui.screens.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.Mood
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Track
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import com.auvalys.music.R
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.graph
import com.auvalys.music.ui.components.ActiveChip
import com.auvalys.music.ui.components.AlbumPlayDisc
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.ItemActions
import com.auvalys.music.ui.components.LocalRowMarks
import com.auvalys.music.ui.components.NowPlaying
import com.auvalys.music.ui.components.SongBadges
import com.auvalys.music.ui.components.SpecIcons
import com.auvalys.music.ui.components.SubtitleBadge
import com.auvalys.music.ui.components.TrackMenu
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.formatDuration
import com.auvalys.music.ui.components.iosSquash
import com.auvalys.music.ui.components.joinArtists
import com.auvalys.music.ui.components.playAlbum
import com.auvalys.music.ui.components.springPress
import com.auvalys.music.ui.components.subtitleOf
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.common.YtIcons
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.screens.common.openIfExists
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.CoverColor
import com.auvalys.music.ui.theme.Hsl
import com.auvalys.music.ui.screens.home.HomeLayout.GAP
import com.auvalys.music.ui.screens.home.HomeLayout.INSET

/*
 * The building blocks of the Beranda catalog (visual spec 2.14): section titles, square tiles, song grids, the two
 * featured card rows, "Andalan kamu", community tiles and the mood grid. Everything lines up on one leading inset and
 * snaps to it; covers are asked for at the size they are drawn.
 */

/** Corner shapes of the catalog: plain circular arcs like every other screen of the app (no squircle corners anywhere). */
internal object HomeShapes {
    private fun corner(radius: Dp): Shape = RoundedCornerShape(radius)

    private val tileGlass = corner(12.dp)
    private val tileFlat = corner(8.dp)

    /** "Lanjutkan" cards. */
    val Feature: Shape = corner(22.dp)

    /** "Temuan hari ini" cards. */
    val Hero: Shape = corner(24.dp)

    /** The 48 dp covers of song rows and the 44 dp pictures of section titles (an arc this small looks the same). */
    val Small: Shape = RoundedCornerShape(8.dp)

    /** Square tiles, the mood tiles and "Andalan kamu": Kaca 12, Datar 8. */
    fun tile(glass: Boolean): Shape = if (glass) tileGlass else tileFlat

    /** The cover shape of [item]: artists are round, everything else a tile. */
    fun of(item: MusicItem, glass: Boolean): Shape = if (item is Artist) CircleShape else tile(glass)
}

/** Text of the catalog, from the theme's roles (so the user's font and weight apply). */
internal object HomeText {
    /** Section titles: 22/28 Bold, slightly tightened. */
    val shelfTitle: TextStyle
        @Composable get() {
            val base = Ts.section
            return remember(base) { base.copy(fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.3).sp) }
        }

    /** Titles under tiles: 14/20 SemiBold. */
    val cardTitle: TextStyle @Composable get() = Ts.rowTitleSmall

    /** The muted second line under tiles and in song rows: 13/18 Medium. */
    val cardSub: TextStyle
        @Composable get() {
            val base = Ts.secondary
            return remember(base) { base.copy(fontSize = 13.sp, lineHeight = 18.sp) }
        }
}

/** The faint fill a cover shows while its picture loads. */
@Composable
private fun coverFill(): Color = Au.colors.text.copy(alpha = 0.06f)

/** A cover picture filling its box: cropped, or fitted when "Pangkas sampul album" is off. */
@Composable
internal fun CatalogCover(url: String?, modifier: Modifier) {
    if (url == null) return
    val crop = LocalContext.current.graph.prefs.now(LookPrefs.CropArt)
    AsyncImage(url, null, contentScale = if (crop) ContentScale.Crop else ContentScale.Fit, modifier = modifier)
}

/** The cover URL of [item] at the pixel size of a cover drawn [dp] wide. */
@Composable
private fun rememberCoverUrl(item: MusicItem, dp: Float): String? {
    val px = HomeLayout.coverPx(dp, LocalDensity.current.density)
    return remember(item, px) { item.thumbnails.pick(px)?.sized(px) }
}

/** True while [item] is the current song; only a change of its own answer recomposes the caller. */
@Composable
private fun rememberIsCurrent(item: MusicItem): State<Boolean> =
    remember(item) { derivedStateOf { item is Track && NowPlaying.currentId == item.videoId } }

/**
 * The catalog's touch: no ripple, a small spring scale while held ([scale]), the long-press haptic before
 * [onLongClick].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.catalogTap(scale: Float = 0.96f, onLongClick: (() -> Unit)? = null, onClick: () -> Unit): Modifier {
    val interactions = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    return this
        .springPress(interactions, scale)
        .combinedClickable(
            interactionSource = interactions,
            indication = null,
            onClick = onClick,
            onLongClick = onLongClick?.let { l -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); l() } },
        )
}

// ---------------------------------------------------------------------------------------------------------------
// Section title

/**
 * A section title (spec 2.14.2): 28 dp above, 12 dp below, at the inset on both sides. An optional 44 dp [picture],
 * an optional small [eyebrow] above the title (Chip text2), the title 22/28 Bold with a chevron right after it when
 * the section opens a page ([onMore]; the whole title area is the button and dims while held), and a round play button
 * at the end when the section can be played ([onPlayAll]).
 */
@Composable
internal fun CatalogHeader(
    title: String,
    eyebrow: String? = null,
    picture: (@Composable () -> Unit)? = null,
    onPlayAll: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val seeAll = stringResource(R.string.see_all)
    Row(
        Modifier.fillMaxWidth().padding(start = INSET.dp, end = INSET.dp, top = HomeLayout.SECTION_TOP.dp, bottom = HomeLayout.HEADER_BOTTOM.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .then(
                    if (onMore != null) {
                        Modifier
                            .graphicsLayer { alpha = if (pressed) 0.5f else 1f }
                            .clickable(interactions, indication = null, onClickLabel = seeAll, role = Role.Button, onClick = onMore)
                    } else {
                        Modifier
                    },
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (picture != null) {
                picture()
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f, fill = false)) {
                if (!eyebrow.isNullOrEmpty()) Text(eyebrow, style = Ts.chip, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = HomeText.shelfTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (onMore != null) Icon(AuIcons.ChevronRight, null, tint = c.muted, modifier = Modifier.padding(start = 2.dp).size(22.dp))
                }
            }
        }
        if (onPlayAll != null) {
            Spacer(Modifier.width(12.dp))
            PlayAllButton(onPlayAll)
        }
    }
}

/** "Putar semua" as a 34 dp round button: surface2 fill, the play glyph 16 dp in ink. */
@Composable
private fun PlayAllButton(onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(34.dp)
            .springPress(interactions, 0.9f)
            .clip(CircleShape)
            .background(Au.colors.surfaceHigh)
            .clickable(interactions, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(AuIcons.Play, stringResource(R.string.spec_play_all), tint = Au.colors.text, modifier = Modifier.padding(start = 2.dp).size(16.dp)) }
}

/** The 44 dp picture next to a section title: round for artists, an 8 dp square otherwise. */
@Composable
internal fun HeaderPicture(url: String?, round: Boolean) {
    Box(Modifier.size(44.dp).clip(if (round) CircleShape else HomeShapes.Small).background(coverFill())) {
        CatalogCover(url, Modifier.fillMaxSize())
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Square tiles

/** The muted line under a tile: who made it (a song's artists, an album's artists and year, a playlist's author). */
private fun tileSubtitle(item: MusicItem): String =
    when (item) {
        is Track -> joinArtists(item.artists.map { it.name })
        is Album -> listOfNotNull(joinArtists(item.artists.map { it.name }).takeIf { it.isNotEmpty() }, item.year?.toString()).joinToString(" • ")
        is Artist, is Playlist -> subtitleOf(item)
    }

/**
 * A tile (spec 2.14.3): the cover [width] wide at [aspect] (square, or 16:9 for videos), round for artists; 8 dp, the
 * title 14/20 SemiBold in one line and the muted line 13/18 under it (both centred under a round artist). Songs show
 * the active chip when playing, albums the play disc. Tap plays a song (pauses the playing one) or opens the item;
 * long press opens its menu.
 */
@Composable
internal fun CatalogTile(item: MusicItem, width: Dp, actions: ItemActions, list: List<Track>, aspect: Float = 1f) {
    val c = Au.colors
    val context = LocalContext.current
    val round = item is Artist
    val url = rememberCoverUrl(item, width.value)
    val current by rememberIsCurrent(item)
    val marks = LocalRowMarks.current
    val subtitle = remember(item) { tileSubtitle(item) }
    var menu by remember { mutableStateOf(false) }
    val align = if (round) TextAlign.Center else TextAlign.Start
    Box {
        Column(
            Modifier
                .width(width)
                .catalogTap(onLongClick = { if (ItemMenus.available) ItemMenus.open(item) else if (item is Track) menu = true }) {
                    when {
                        item !is Track -> actions.onOpen(item)
                        current -> NowPlaying.player?.toggle() ?: actions.onPlay(item, list)
                        else -> actions.onPlay(item, list)
                    }
                },
        ) {
            Box(Modifier.size(width, width / aspect).clip(HomeShapes.of(item, Au.look.glass)).background(coverFill())) {
                CatalogCover(url, Modifier.fillMaxSize())
                if (current) ActiveChip(NowPlaying.playing)
                if (item is Album) AlbumPlayDisc { playAlbum(context.graph, item.browseId) }
            }
            Spacer(Modifier.height(8.dp))
            Text(item.title, style = HomeText.cardTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = align, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (round) Arrangement.Center else Arrangement.Start) {
                when (item) {
                    is Track -> SongBadges(liked = item.videoId in marks.liked, explicit = item.explicit, downloading = item.videoId in marks.downloading, downloaded = item.videoId in marks.downloaded)
                    is Album -> {
                        if (item.browseId in marks.liked) SubtitleBadge(AuIcons.HeartFilled)
                        if (item.explicit) SubtitleBadge(SpecIcons.Explicit)
                    }
                    else -> {}
                }
                Text(subtitle, style = HomeText.cardSub, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = align)
            }
        }
        if (item is Track) TrackMenu(menu, { menu = false }, item, actions)
    }
}

/** A shelf of tiles (spec 2.14.3): from the inset, 12 dp apart, each fling comes to rest with a tile at the inset. */
@Composable
internal fun TileRow(items: List<MusicItem>, m: HomeMetrics, actions: ItemActions, wide: Boolean = false) {
    val tracks = remember(items) { items.filterIsInstance<Track>() }
    // songs only: a plain list reads better than a row of big tiles
    if (!wide && tracks.isNotEmpty() && tracks.size == items.size) {
        SongColumns(tracks, m, actions)
        return
    }
    val state = rememberLazyListState()
    val width = (if (wide) m.wide else m.tile).dp
    val aspect = if (wide) 16f / 9f else 1f
    LazyRow(
        state = state,
        flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start),
        contentPadding = PaddingValues(horizontal = INSET.dp),
        horizontalArrangement = Arrangement.spacedBy(GAP.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        itemsIndexed(items, key = { i, it -> itemId(it) + ":" + i }, contentType = { _, it -> if (it is Artist) "artist" else "tile" }) { _, item ->
            CatalogTile(item, width, actions, tracks, aspect)
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Song grids

/**
 * A song grid (spec 2.14.4): columns of up to three 64 dp rows, one column almost as wide as the page so the next
 * column's covers peek in; each fling comes to rest with a column at the inset. Hairlines run between the rows from the
 * title's start.
 */
@Composable
internal fun SongColumns(tracks: List<Track>, m: HomeMetrics, actions: ItemActions, showLibrary: Boolean = false) {
    val rows = HomeLayout.songRows(tracks.size)
    val columns = remember(tracks, rows) { tracks.chunked(rows) }
    val state = rememberLazyListState()
    val width = m.songColumn.dp
    val line = Au.colors.line
    LazyRow(
        state = state,
        flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start),
        contentPadding = PaddingValues(horizontal = INSET.dp),
        horizontalArrangement = Arrangement.spacedBy(GAP.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        items(columns.size, key = { c -> columns[c].first().videoId + ":" + c }, contentType = { "songs" }) { c ->
            val column = columns[c]
            Column(
                Modifier
                    .width(width)
                    .height((HomeLayout.SONG_ROW * rows).dp)
                    .drawBehind {
                        val start = 60.dp.toPx()
                        val step = HomeLayout.SONG_ROW.dp.toPx()
                        val stroke = 0.5.dp.toPx().coerceAtLeast(1f)
                        for (r in 1 until column.size) drawLine(line, Offset(start, r * step), Offset(size.width, r * step), stroke)
                    },
            ) { for (t in column) CatalogSongRow(t, actions, tracks, showLibrary) }
        }
    }
}

/**
 * A row of a song grid: the 48 dp cover (8 dp corners, the active chip on the playing song) at the column's start,
 * 12 dp, the title RowTitle and the badges + "artists • duration" in the muted line, the menu dots at the end. Tap plays
 * (pauses the playing song); long press or the dots open the song menu. Press 0.98, no ripple.
 */
@Composable
internal fun CatalogSongRow(track: Track, actions: ItemActions, list: List<Track>, showLibrary: Boolean) {
    val c = Au.colors
    var menu by remember { mutableStateOf(false) }
    val marks = LocalRowMarks.current
    val current by rememberIsCurrent(track)
    val url = rememberCoverUrl(track, 48f)
    val subtitle =
        remember(track) {
            listOfNotNull(joinArtists(track.artists.map { it.name }).takeIf { it.isNotEmpty() }, formatDuration(track.durationSec).takeIf { it.isNotEmpty() }).joinToString(" • ")
        }
    val showMenu = { if (ItemMenus.available) ItemMenus.open(track) else menu = true }
    Row(
        Modifier
            .fillMaxWidth()
            .height(HomeLayout.SONG_ROW.dp)
            .catalogTap(scale = 0.98f, onLongClick = showMenu) {
                if (current) NowPlaying.player?.toggle() ?: actions.onPlay(track, list) else actions.onPlay(track, list)
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(HomeShapes.Small).background(coverFill())) {
            CatalogCover(url, Modifier.fillMaxSize())
            if (current) ActiveChip(NowPlaying.playing)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, style = Ts.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SongBadges(
                    liked = track.videoId in marks.liked,
                    explicit = track.explicit,
                    inLibrary = showLibrary && track.videoId in marks.library,
                    downloading = track.videoId in marks.downloading,
                    downloaded = track.videoId in marks.downloaded,
                )
                Text(subtitle, style = HomeText.cardSub, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box {
            MenuDots(showMenu)
            TrackMenu(menu, { menu = false }, track, actions)
        }
    }
}

/** The menu button of a song row: a 40 dp target, the more glyph 20 dp in text2 at its end. */
@Composable
private fun MenuDots(onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier.size(40.dp).iosSquash(interactions).clickable(interactions, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.CenterEnd,
    ) { Icon(SpecIcons.MoreVert, stringResource(R.string.spec_more_options), tint = Au.colors.muted, modifier = Modifier.size(20.dp)) }
}

// ---------------------------------------------------------------------------------------------------------------
// Featured cards: "Lanjutkan" and "Temuan hari ini"

/** The window bounds of a placed card at the moment of asking (Rect.Zero before it is placed or once it is gone). */
private fun windowBounds(c: LayoutCoordinates?): Rect = if (c != null && c.isAttached) c.boundsInWindow() else Rect.Zero

/** The panel colour of a cover (spec 2.8.1): its own colour clamped and mixed 38 % toward black; #2A2A2E until known. */
@Composable
private fun panelColorOf(url: String?): State<Color> {
    val context = LocalContext.current
    var target by remember(url) { mutableStateOf(Color(0xFF2A2A2E)) }
    LaunchedEffect(url) {
        val c = url?.let { CoverColor.of(context, it) } ?: return@LaunchedEffect
        target = androidx.compose.ui.graphics.lerp(Hsl.clamp(c, 0.35f, 0.55f, 0.55f), Color.Black, 0.38f)
    }
    return animateColorAsState(target, tween(260), label = "panel")
}

/** Fills the box with the panel colour; read while drawing, so its 260 ms change never recomposes the card. */
private fun Modifier.panelFill(panel: State<Color>): Modifier = this.drawBehind { drawRect(panel.value) }

/** The gradient from clear to the panel colour that lets a cover melt into the panel under it (drawn, cached). */
private fun Modifier.melt(panel: State<Color>): Modifier =
    this.drawWithCache {
        val p = panel.value
        val brush = Brush.verticalGradient(listOf(p.copy(alpha = 0f), p))
        onDrawBehind { drawRect(brush) }
    }

/** A row of featured cards: from the inset, 12 dp apart, snapping to the inset. */
@Composable
private fun <T> FeaturedRow(items: List<T>, key: (Int, T) -> Any, card: @Composable (T) -> Unit) {
    val state = rememberLazyListState()
    LazyRow(
        state = state,
        flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start),
        contentPadding = PaddingValues(horizontal = INSET.dp),
        horizontalArrangement = Arrangement.spacedBy(GAP.dp),
        modifier = Modifier.fillMaxWidth(),
    ) { itemsIndexed(items, key = key, contentType = { _, _ -> "featured" }) { _, it -> card(it) } }
}

/** "Lanjutkan" as the first featured moment: a row of [FeatureCard]s. */
@Composable
internal fun FeatureRow(items: List<MusicItem>, m: HomeMetrics, actions: ItemActions, onPeek: (Track, Rect) -> Unit) {
    FeaturedRow(items, key = { i, it -> itemId(it) + ":" + i }) { item -> FeatureCard(item, m, actions, onPeek) }
}

/**
 * A "Lanjutkan" card (spec 2.14.5): [HomeMetrics.feature] wide, a square cover on top of a text panel in the cover's own
 * colour (the cover melts into it over its lower 48 dp), 22 dp corners, a 1 dp ink 8 % rim; the title
 * 15/20 SemiBold white and the badges + byline 12/16 white 74 %. A 32 dp play disc on songs (decoration) and albums
 * (plays the album); the active chip on the playing song. Tap plays or opens; long press peeks (songs) or opens the menu.
 */
@Composable
private fun FeatureCard(item: MusicItem, m: HomeMetrics, actions: ItemActions, onPeek: (Track, Rect) -> Unit) {
    // where the card is, read only when it is held (a position callback on every frame of a scroll cost for nothing)
    val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val context = LocalContext.current
    val w = m.feature.dp
    val url = rememberCoverUrl(item, m.feature)
    val panel = panelColorOf(remember(item) { item.thumbnails.pick(64)?.sized(128) })
    val marks = LocalRowMarks.current
    val current by rememberIsCurrent(item)
    val byline = remember(item) { featureByline(item) }
    val rim = Au.colors.text.copy(alpha = 0.08f)
    Column(
        Modifier
            .width(w)
            .onPlaced { placed[0] = it }
            .catalogTap(scale = 0.97f, onLongClick = {
                val bounds = windowBounds(placed[0])
                if (item is Track && bounds != Rect.Zero) onPeek(item, bounds) else ItemMenus.open(item)
            }) { if (item is Track) actions.onPlay(item, listOf(item)) else actions.onOpen(item) }
            .clip(HomeShapes.Feature)
            .panelFill(panel)
            .border(1.dp, rim, HomeShapes.Feature),
    ) {
        Box(Modifier.size(w)) {
            CatalogCover(url, Modifier.fillMaxSize())
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(48.dp).melt(panel))
            if (current) {
                ActiveChip(NowPlaying.playing)
            } else if (item is Track || item is Album) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(44.dp)
                        .then(if (item is Album) Modifier.clickable { playAlbum(context.graph, item.browseId) } else Modifier)
                        .padding(6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.40f)), contentAlignment = Alignment.Center) {
                        Icon(AuIcons.Play, null, tint = Color.White, modifier = Modifier.padding(start = 2.dp).size(16.dp))
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, top = 2.dp, bottom = 12.dp)) {
            Text(item.title, style = Ts.rowTitle.copy(fontSize = 15.sp, lineHeight = 20.sp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val tint = Color.White.copy(alpha = 0.74f)
                @Composable
                fun badge(icon: androidx.compose.ui.graphics.vector.ImageVector) = Icon(icon, null, tint = tint, modifier = Modifier.padding(end = 2.dp).size(15.dp))
                if (item is Track) {
                    if (item.videoId in marks.liked) badge(AuIcons.HeartFilled)
                    if (item.explicit) badge(SpecIcons.Explicit)
                    if (item.videoId in marks.downloading) BrandLoader(Modifier.padding(end = 2.dp), size = 12.dp) else if (item.videoId in marks.downloaded) badge(SpecIcons.Offline)
                } else if (item is Album && item.explicit) {
                    badge(SpecIcons.Explicit)
                }
                Text(byline, style = Ts.caption, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Bylines of the "Lanjutkan" cards (spec 2.8.1). */
private fun featureByline(item: MusicItem): String =
    when (item) {
        is Track -> listOfNotNull(joinArtists(item.artists.map { it.name }).takeIf { it.isNotEmpty() }, formatDuration(item.durationSec).takeIf { it.isNotEmpty() }).joinToString(" • ")
        is Album -> listOfNotNull(joinArtists(item.artists.map { it.name }).takeIf { it.isNotEmpty() }, item.year?.toString()).joinToString(" • ")
        is Artist -> item.subtitle?.takeIf { it.endsWith(" lagu") }.orEmpty()
        is Playlist -> listOfNotNull(item.author?.name, item.subtitle).distinct().joinToString(" • ")
    }

/** "Temuan hari ini" as the second featured moment: a row of [FreshCard]s. */
@Composable
internal fun FreshRow(fresh: List<FreshPick>, m: HomeMetrics, actions: ItemActions, onPeek: (Track, Rect) -> Unit) {
    FeaturedRow(fresh, key = { i, it -> it.track.videoId + ":" + i }) { f -> FreshCard(f, m, actions, onPeek) }
}

/**
 * A "Temuan hari ini" card (spec 2.14.6): [HomeMetrics.hero] x [HomeMetrics.heroHeight], 24 dp corners, a
 * 1 dp ink 8 % rim, filled with the cover's panel colour: the cover above the text panel, melting into it over 110 dp;
 * the reason line, the title (19/24, two lines), the byline and a 44 dp play disc. Tap plays; long press peeks.
 */
@Composable
private fun FreshCard(f: FreshPick, m: HomeMetrics, actions: ItemActions, onPeek: (Track, Rect) -> Unit) {
    val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val reasons = REASONS
    val panel = panelColorOf(remember(f) { f.track.thumbnails.pick(64)?.sized(128) })
    val url = rememberCoverUrl(f.track, m.hero)
    val seed = remember(f) { listOfNotNull(f.seed.title, joinArtists(f.seed.artists.map { it.name }).takeIf { it.isNotEmpty() }).joinToString(" • ") }
    val rim = Au.colors.text.copy(alpha = 0.08f)
    Column(
        Modifier
            .size(m.hero.dp, m.heroHeight.dp)
            .onPlaced { placed[0] = it }
            .catalogTap(scale = 0.98f, onLongClick = {
                val bounds = windowBounds(placed[0])
                if (bounds == Rect.Zero) ItemMenus.open(f.track) else onPeek(f.track, bounds)
            }) { actions.onPlay(f.track, listOf(f.track)) }
            .clip(HomeShapes.Hero)
            .panelFill(panel)
            .border(1.dp, rim, HomeShapes.Hero),
    ) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            CatalogCover(url, Modifier.fillMaxSize())
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(110.dp).melt(panel))
        }
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 4.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(reasons[f.reason.coerceIn(0, reasons.lastIndex)], seed), style = Ts.chip, color = Color.White.copy(alpha = 0.62f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(3.dp))
                Text(f.track.title, style = Ts.rowTitle.copy(fontSize = 19.sp, lineHeight = 24.sp), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val artists = joinArtists(f.track.artists.map { it.name })
                val by = listOfNotNull(artists.takeIf { it.isNotEmpty() }, if (f.plays > 0) pluralStringResource(R.plurals.home_plays, f.plays, f.plays) else null).joinToString(" • ")
                Text(by, style = Ts.secondary, color = Color.White.copy(alpha = 0.74f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Icon(AuIcons.Play, null, tint = Color.White, modifier = Modifier.padding(start = 2.dp).size(22.dp))
            }
        }
    }
}

private val REASONS = intArrayOf(R.string.home_reason_sounds_like, R.string.home_reason_because, R.string.home_reason_similar, R.string.home_reason_based_on, R.string.home_reason_fans)

// ---------------------------------------------------------------------------------------------------------------
// "Andalan kamu"

/**
 * "Andalan kamu" (spec 2.14.7): pages of [HomeMetrics.dialColumns] x [HomeMetrics.dialRows] tiles (fewer rows when
 * there are fewer items) at the inset, 12 dp between tiles and 14 dp between rows; one swipe = one page; page dots under
 * it when there is more than one page.
 */
@Composable
internal fun Dial(s: Sec, m: HomeMetrics, screen: ScreenScope, actions: ItemActions) {
    val perPage = m.dialColumns * m.dialRows
    val pages = remember(s.dial, perPage) { s.dial.chunked(perPage) }
    val rows = ((minOf(s.dial.size, perPage) + m.dialColumns - 1) / m.dialColumns).coerceAtLeast(1)
    val pager = rememberPagerState { pages.size }
    val cell = m.dialCell.dp
    val caption = with(LocalDensity.current) { HomeText.cardTitle.lineHeight.toDp() }
    val height = (cell + 6.dp + caption) * rows + HomeLayout.DIAL_ROW_GAP.dp * (rows - 1)
    HorizontalPager(
        state = pager,
        contentPadding = PaddingValues(horizontal = INSET.dp),
        pageSpacing = INSET.dp,
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth().height(height),
    ) { p ->
        Column(verticalArrangement = Arrangement.spacedBy(HomeLayout.DIAL_ROW_GAP.dp)) {
            for (row in pages[p].chunked(m.dialColumns)) {
                Row(horizontalArrangement = Arrangement.spacedBy(GAP.dp)) { for (d in row) DialTile(d, cell, screen, actions) }
            }
        }
    }
    if (pages.size > 1) PageDots(pages.size) { pager.currentPage }
}

/** iOS-like page dots: 6 dp, 8 dp apart, the current one ink, the others ink 22 %; 26 dp tall row. */
@Composable
private fun PageDots(count: Int, current: () -> Int) {
    val ink = Au.colors.text
    Row(Modifier.fillMaxWidth().padding(top = 12.dp).height(14.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        val now = current()
        repeat(count) { i -> Box(Modifier.padding(horizontal = 4.dp).size(6.dp).clip(CircleShape).background(if (i == now) ink else ink.copy(alpha = 0.22f))) }
    }
}

/**
 * A tile of "Andalan kamu": the cover [size] square (round for artists), 6 dp, the caption row: play / pause 12 dp on
 * the playing item, the title 14/20 SemiBold, a pin 12 dp (pinned) or a chevron 16 dp (not a song) in text2.
 */
@Composable
private fun DialTile(d: DialItem, size: Dp, screen: ScreenScope, actions: ItemActions) {
    val item = d.item
    val c = Au.colors
    val url = rememberCoverUrl(item, size.value)
    val current by rememberIsCurrent(item)
    Column(
        Modifier
            .width(size)
            .catalogTap(onLongClick = { ItemMenus.open(item) }) {
                val local = d.localPlaylistId
                when {
                    local != null -> screen.openIfExists(com.auvalys.music.feature.playlists.PlaylistScreens.LOCAL, mapOf("id" to local))
                    item is Track -> actions.onPlay(item, listOf(item))
                    else -> actions.onOpen(item)
                }
            },
    ) {
        Box(Modifier.size(size).clip(HomeShapes.of(item, Au.look.glass)).background(coverFill())) { CatalogCover(url, Modifier.fillMaxSize()) }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (current) {
                Icon(if (screen.player.isPlaying) AuIcons.Pause else AuIcons.Play, null, tint = c.text, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(item.title, style = HomeText.cardTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (d.pinned) {
                Icon(YtIcons.Pin, null, tint = c.muted, modifier = Modifier.size(12.dp))
            } else if (item !is Track) {
                Icon(AuIcons.ChevronRight, null, tint = c.muted, modifier = Modifier.size(16.dp))
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// "Pilihan pendengar"

/** "Pilihan pendengar" (spec 2.14.8): community tiles in a snapping row. */
@Composable
internal fun CommunityRow(picks: List<CommunityPick>, m: HomeMetrics, screen: ScreenScope, actions: ItemActions) {
    FeaturedRow(picks, key = { _, it -> it.playlist.playlistId }) { c -> CommunityTile(c, m, screen, actions) }
}

/**
 * A community tile: a tile-sized 2 x 2 mosaic of the first four covers in the tile shape, a 36 dp black 42 % play disc
 * 8 dp in at the bottom right (plays the playlist; long press = its menu); the title and the author under it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CommunityTile(c: CommunityPick, m: HomeMetrics, screen: ScreenScope, actions: ItemActions) {
    val side = m.tile.dp
    val half = side / 2
    val px = HomeLayout.coverPx(half.value, LocalDensity.current.density)
    val urls = remember(c, px) { c.tracks.take(4).map { it.thumbnails.pick(px)?.sized(px) } }
    val fill = coverFill()
    Column(Modifier.width(side).catalogTap(onLongClick = { ItemMenus.open(c.playlist) }) { actions.onOpen(c.playlist) }) {
        Box(Modifier.size(side).clip(HomeShapes.tile(Au.look.glass)).background(fill)) {
            Column {
                for (row in 0..1) {
                    Row {
                        for (col in 0..1) Box(Modifier.size(half)) { CatalogCover(urls.getOrNull(row * 2 + col), Modifier.fillMaxSize()) }
                    }
                }
            }
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.42f))
                    .combinedClickable(onClick = { screen.player.playList(c.tracks, 0) }, onLongClick = { ItemMenus.open(c.playlist) }),
                contentAlignment = Alignment.Center,
            ) { Icon(AuIcons.Play, stringResource(R.string.spec_play_all), tint = Color.White, modifier = Modifier.padding(start = 2.dp).size(18.dp)) }
        }
        Spacer(Modifier.height(8.dp))
        Text(c.playlist.title, style = HomeText.cardTitle, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(c.playlist.author?.name.orEmpty(), style = HomeText.cardSub, color = Au.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// "Mood dan genre"

/**
 * The mood grid (spec 2.14.9): columns of three 52 dp tiles 10 dp apart, [HomeMetrics.mood] wide, from the inset and
 * snapping to it. A tile is surface2 in the tile shape with the label Button 15/20 ink from 16 dp.
 */
@Composable
internal fun MoodGrid(moods: List<Mood>, m: HomeMetrics, open: (Route) -> Unit) {
    val rows = minOf(HomeLayout.MOOD_ROWS, moods.size).coerceAtLeast(1)
    val columns = remember(moods, rows) { moods.chunked(rows) }
    val state = rememberLazyListState()
    val shape = HomeShapes.tile(Au.look.glass)
    val height = (HomeLayout.MOOD_HEIGHT * rows + HomeLayout.MOOD_GAP * (rows - 1)).dp
    LazyRow(
        state = state,
        flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start),
        contentPadding = PaddingValues(horizontal = INSET.dp),
        horizontalArrangement = Arrangement.spacedBy(GAP.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        items(columns.size, key = { "moods:$it" }, contentType = { "moods" }) { col ->
            Column(Modifier.width(m.mood.dp).height(height), verticalArrangement = Arrangement.spacedBy(HomeLayout.MOOD_GAP.dp)) {
                for (mood in columns[col]) {
                    MoodTile(mood.title, shape) { mood.link.browseId?.let { open(YtScreens.browse(it, mood.link.params, mood.title)) } }
                }
            }
        }
    }
}

@Composable
private fun MoodTile(title: String, shape: Shape, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(HomeLayout.MOOD_HEIGHT.dp).catalogTap(scale = 0.97f, onClick = onClick).clip(shape).background(Au.colors.surfaceHigh).padding(horizontal = 16.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(title, style = Ts.button, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}
