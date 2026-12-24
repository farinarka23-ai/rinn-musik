package com.auvalys.music.feature.library

import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import com.auvalys.music.ui.components.ActiveChip
import com.auvalys.music.ui.components.AlbumPlayDisc
import com.auvalys.music.ui.components.BarAction
import com.auvalys.music.ui.components.CollageKind
import com.auvalys.music.ui.components.EmptyState
import com.auvalys.music.ui.components.FloatingButton
import com.auvalys.music.ui.components.FloatingStack
import com.auvalys.music.ui.components.GlassCircle
import com.auvalys.music.ui.components.InkPill
import com.auvalys.music.ui.components.LargeTitleRow
import com.auvalys.music.ui.components.LyingDotsButton
import com.auvalys.music.ui.components.PlaylistCollage
import com.auvalys.music.ui.components.RowCover
import com.auvalys.music.ui.components.RowMoreButton
import com.auvalys.music.ui.components.RowNumber
import com.auvalys.music.ui.components.RowState
import com.auvalys.music.ui.components.SongBadges
import com.auvalys.music.ui.components.SortHeader
import com.auvalys.music.ui.components.SpecChip
import com.auvalys.music.ui.components.SpecCover
import com.auvalys.music.ui.components.SpecGridItem
import com.auvalys.music.ui.components.SpecRow
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.clockLength
import com.auvalys.music.ui.components.controlGlass
import com.auvalys.music.ui.components.joinArtists
import com.auvalys.music.ui.components.specClick
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.ui.theme.glass
import com.auvalys.music.ui.theme.pressScale
import coil3.compose.SubcomposeAsyncImage
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.DownloadEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.feature.downloads.Downloads
import com.auvalys.music.ui.components.ExplicitMark
import com.auvalys.music.ui.components.formatDuration
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/* Building blocks shared by the library, playlist, phone-music and menu screens, drawn with the old app's values
 * (docs/spec/visual/screens.md section 1) through the shared blocks of ui/components. */

/** A muted colour made from an id (kept for callers that still colour things by id). */
fun tileColor(seed: String?): Color {
    val h = ((seed ?: "").hashCode().toLong() and 0xffffffffL) % 360
    return Color.hsl(h.toFloat(), 0.22f, 0.24f)
}

/**
 * A cover from any address (web, file, phone media): cropped, no placeholder colour while loading (spec 1.4.1).
 * [round] is ignored: artists are rounded squares in the old app, with the caller's corner radius.
 */
@Composable
fun CoverImage(url: String?, modifier: Modifier, shape: Shape = RoundedCornerShape(8.dp), @Suppress("UNUSED_PARAMETER") seed: String? = url, @Suppress("UNUSED_PARAMETER") round: Boolean = false) {
    SpecCover(url, modifier, shape = shape)
}

/** A playlist cover (spec 1.4.4): one picture, or the 2 x 2 mosaic from two covers on; none = the type glyph. */
@Composable
fun MosaicCover(urls: List<String>, modifier: Modifier, shape: Shape = RoundedCornerShape(8.dp), @Suppress("UNUSED_PARAMETER") seed: String?, kind: CollageKind = CollageKind.PLAYLIST, radius: androidx.compose.ui.unit.Dp = 8.dp) {
    if (urls.size == 1) SpecCover(urls[0], modifier, shape = shape) else PlaylistCollage(urls, modifier, radius = radius, kind = kind)
}

/** Big page title of a main page: the 56 dp large-title row (spec 1.1.3). */
@Composable
fun LargeTitle(text: String, modifier: Modifier = Modifier, collapse: () -> Float = { 0f }, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        LargeTitleRow(text, collapse, Modifier.weight(1f))
        trailing()
    }
}

/** Top bar of a pushed page placed above its content: 64 dp, 48 dp back button, Section 20/26 Bold title from 56 dp. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibTopBar(title: String?, onBack: () -> Unit, onBackLong: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().background(Au.colors.background).statusBarsPadding().height(64.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).combinedClickable(onClick = onBack, onLongClick = onBackLong),
            contentAlignment = Alignment.Center,
        ) { Icon(AuIcons.Back, stringResource(R.string.library_back), tint = Au.colors.text, modifier = Modifier.size(24.dp)) }
        Text(title.orEmpty(), style = Ts.section, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 4.dp))
        actions()
    }
}

/** A top-bar action: 48 dp icon button, 24 dp glyph in text2. */
@Composable
fun BarIcon(icon: ImageVector, description: String?, tint: Color = Au.colors.muted, enabled: Boolean = true, onClick: () -> Unit) {
    BarAction(icon, description, enabled = enabled, tint = tint, onClick = onClick)
}

/** The sort header (spec 1.7): the current label with its menu (radio at the end) and the direction arrow. */
@Composable
fun <T> SortControl(
    current: T,
    options: List<T>,
    label: @Composable (T) -> String,
    descending: Boolean,
    showDirection: Boolean,
    onSelect: (T) -> Unit,
    onToggleDirection: () -> Unit,
    fill: Boolean = false,
    modifier: Modifier = Modifier,
) {
    SortHeader(current, options, label, onSelect, modifier, descending = descending, showDirection = showDirection, fill = fill, onToggle = onToggleDirection)
}

/** The control row of a list (spec 10.3): 16 dp left padding, the sort control, a gap, then [countText] and [controls]. */
@Composable
fun ListHeader(countText: String, modifier: Modifier = Modifier, sort: (@Composable () -> Unit)? = null, controls: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        sort?.invoke()
        Spacer(Modifier.weight(1f))
        if (countText.isNotEmpty()) Text(countText, style = Ts.rowTitleSmall, color = Au.colors.muted, maxLines = 1)
        controls()
    }
}

/**
 * The library search field (spec 1.8.7): replaces the list header; a 56 dp field without underline in a fully round
 * control-glass pill (Kaca; nothing behind it in Datar), placeholder in RowTitle, keyboard open at once; then a 48 dp
 * `close` button.
 */
@Composable
fun LibSearchField(query: String, onQuery: (String) -> Unit, hint: String, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    BackHandler(onBack = onClose)
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .weight(1f)
                .height(56.dp)
                .then(if (Au.look.glass) Modifier.controlGlass(com.auvalys.music.ui.theme.AuShape.Pill) else Modifier)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (query.isEmpty()) Text(hint, style = Ts.rowTitle, color = Au.colors.muted, maxLines = 1)
            BasicTextField(
                query,
                onQuery,
                singleLine = true,
                textStyle = Ts.rowTitle.copy(color = Au.colors.text),
                cursorBrush = SolidColor(Au.colors.text),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        IconButton(onClick = onClose) { Icon(AuIcons.Close, stringResource(R.string.library_close_search), tint = Au.colors.text, modifier = Modifier.size(24.dp)) }
    }
}

/**
 * Download state of one song for its badge and menu row. [FAILED] used to collapse into [NONE] (b63): a download
 * that gave up looked exactly like one never tried, so tapping "Unduh" again was the only way to notice anything
 * had gone wrong, and the menu never said why.
 */
enum class DlState { NONE, WORKING, FAILED, DONE }

fun DownloadEntity?.toDlState(): DlState =
    when (this?.state) {
        Downloads.DONE -> DlState.DONE
        Downloads.QUEUED, Downloads.RUNNING -> DlState.WORKING
        Downloads.FAILED -> DlState.FAILED
        else -> DlState.NONE
    }

/** All download rows as songId -> state, read once per screen. */
@Composable
fun rememberDownloadStates(graph: AppGraph): State<Map<String, DlState>> {
    val flow = remember(graph) { graph.db.downloads().all() }
    val rows by flow.collectAsState(initial = emptyList())
    return remember { derivedStateOf { rows.associate { it.songId to it.toDlState() } } }
}

/**
 * The state of a group of songs (spec 9.3): done when every song is downloaded; working when every song is queued,
 * downloading or downloaded; otherwise none.
 */
fun groupState(ids: Collection<String>, states: Map<String, DlState>): DlState {
    if (ids.isEmpty()) return DlState.NONE
    var all = true
    for (id in ids) {
        // a song whose download gave up offers "Unduh" again, same as one never tried
        val s = states[id] ?: DlState.NONE
        if (s == DlState.NONE || s == DlState.FAILED) return DlState.NONE
        if (s != DlState.DONE) all = false
    }
    return if (all) DlState.DONE else DlState.WORKING
}

/**
 * The download badge of a row (spec 9.2): the 14 dp loader while working, `offline` 16 dp in text2 when done, a
 * small warning glyph when it gave up (b63) — so a failed download is visibly different from one never started.
 */
@Composable
fun DownloadBadge(state: DlState) {
    SongBadges(downloading = state == DlState.WORKING, downloaded = state == DlState.DONE, downloadFailed = state == DlState.FAILED)
}

/** The playing bars (spec 1.4.7). */
@Composable
fun PlayingBars(modifier: Modifier = Modifier, color: Color = Au.colors.text, playing: Boolean = true) {
    com.auvalys.music.ui.components.PlayingBars(modifier, color = color, playing = playing)
}

/**
 * One song in a list (spec 1.2.1, 1.2.2): the standard 64 dp row. Leading is the cover, or the rank ([index]) centred in
 * the 48 dp slot (Button 15/20 SemiBold text2; bars or `play` on the playing song). The playing row is tinted surface2
 * with the active chip on its cover; in selection mode the row is surface3 with the selection mark on the cover and a
 * checkbox at the end. Badges: liked, explicit, in library, download state.
 */
@Composable
fun SongItemRow(
    song: SongEntity,
    modifier: Modifier = Modifier,
    playing: Boolean = false,
    isPlaying: Boolean = false,
    download: DlState = DlState.NONE,
    showDownload: Boolean = true,
    showLibrary: Boolean = false,
    index: Int? = null,
    subtitle: String? = null,
    selecting: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    showLiked: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    lyingDots: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
) {
    SpecRow(
        title = song.title,
        subtitle = subtitle ?: listOfNotNull(joinArtists(song.artistNames.split(", ").filter { it.isNotBlank() }).takeIf { it.isNotBlank() }, formatDuration(song.durationSec).takeIf { it.isNotEmpty() }).joinToString(" • "),
        modifier = modifier,
        state = if (selecting && selected) RowState.SELECTED else if (playing) RowState.ACTIVE else RowState.NORMAL,
        enabled = enabled,
        badges = {
            SongBadges(
                liked = showLiked && song.likedAt != null,
                explicit = song.explicit,
                inLibrary = showLibrary && song.addedAt != null,
                downloading = showDownload && download == DlState.WORKING,
                downloaded = showDownload && download == DlState.DONE,
            )
        },
        leading = {
            if (index != null) {
                RowNumber(index, active = playing, playing = isPlaying)
            } else {
                RowCover(song.thumbnailUrl, active = playing, playing = isPlaying, selected = selecting && selected)
            }
        },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selecting) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = { onClick() },
                        colors = CheckboxDefaults.colors(checkedColor = Au.colors.text, uncheckedColor = Au.colors.muted, checkmarkColor = Au.colors.background),
                    )
                } else if (onMore != null) {
                    if (lyingDots) LyingDotsButton(onMore) else RowMoreButton(onMore)
                }
                if (!selecting && trailing != null) trailing()
            }
        },
        onLongClick = onLongClick,
        onClick = onClick,
    )
}

/**
 * A row for an album, artist, playlist or collection in list mode (spec 1.2.3 - 1.2.5): the standard 64 dp row, a
 * 48 dp cover with 8 dp corners in the cover slot (artists too), badges + subtitle, `more_vert` in ink.
 */
@Composable
fun ItemListRow(
    title: String,
    subtitle: String?,
    cover: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    badges: @Composable RowScope.() -> Unit = {},
    active: Boolean = false,
    isPlaying: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
) {
    SpecRow(
        title = title,
        subtitle = subtitle,
        modifier = modifier,
        state = if (active) RowState.ACTIVE else RowState.NORMAL,
        badges = badges,
        leading = {
            cover(Modifier.matchParentSize())
            if (active) ActiveChip(isPlaying)
        },
        trailing = onMore?.let { m -> { RowMoreButton(m) } },
        onLongClick = onLongClick,
        onClick = onClick,
    )
}

/**
 * A grid item filling its cell (spec 1.3.2): 12 dp side and 8 dp top/bottom padding, a square cover with 12 dp corners
 * (artists too), the title 1 line, badges + Caption subtitle. [overlay] draws on the cover (play disc, active chip).
 */
@Composable
fun GridTile(
    title: String,
    subtitle: String?,
    cover: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") round: Boolean = false,
    badges: @Composable RowScope.() -> Unit = {},
    overlay: @Composable BoxScope.() -> Unit = {},
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    SpecGridItem(
        title = title,
        subtitle = subtitle,
        modifier = modifier,
        badges = badges,
        cover = {
            cover(Modifier.matchParentSize())
            overlay()
        },
        onLongClick = onLongClick,
        onClick = onClick,
    )
}

/** The album quick-play disc on a cover: 32 dp ink circle, `play` 20 dp in the page colour, 8 dp in (spec 1.3.3). */
@Composable
fun BoxScope.CoverPlayButton(onClick: () -> Unit) {
    AlbumPlayDisc(onClick)
}

/**
 * A Koleksi row (spec 10.6): 56 dp, 20 dp sides, the glyph 22 dp in ink (Spotify: its own 26 dp mark, 12 dp gap), 16 dp,
 * the name in RowTitle ink, `navigate_next` 18 dp in text2; press 0.99 with a ripple.
 */
@Composable
fun CollectionRow(icon: ImageVector, label: String, tint: Color = Au.colors.text, brandMark: Boolean = false, onClick: () -> Unit) {
    val interactions = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().height(56.dp).specClick(interactions, scale = 0.99f, onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(if (brandMark) 26.dp else 22.dp))
        Spacer(Modifier.width(if (brandMark) 12.dp else 16.dp))
        Text(label, style = Ts.rowTitle, color = Au.colors.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(AuIcons.ChevronRight, null, tint = Au.colors.muted, modifier = Modifier.size(18.dp))
    }
}

/** The empty state (spec 1.10.3): the Auvalys mark 72 dp and one Section 20/26 Bold line. */
@Composable
fun EmptyMessage(text: String, modifier: Modifier = Modifier) {
    EmptyState(text, modifier)
}

/**
 * The page's main floating button (spec 1.9.1): bottom-right, 16 dp from the right edge and above [bottomPadding]; 56 dp
 * strong-glass circle (Kaca) or rounded square (Datar), 24 dp glyph; it slides out while [visible] is false.
 */
@Composable
fun BoxScope.Fab(icon: ImageVector, description: String, bottomPadding: Dp, visible: Boolean = true, onClick: () -> Unit) {
    FloatingStack(visible, bottomPadding) { FloatingButton(icon, description, main = true, onClick = onClick) }
}

/**
 * The bar shown while selecting (spec 19.3): `close`, "N dipilih" in Section 20/26 Bold, a select-all checkbox and
 * `more_vert` (disabled while nothing is selected) that opens the selection sheet. 64 dp, page colour.
 */
@Composable
fun SelectionBar(count: Int, allSelected: Boolean, onClose: () -> Unit, onToggleAll: () -> Unit, onMenu: () -> Unit, title: String? = null, scrim: (() -> Float)? = null) {
    BackHandler(onBack = onClose)
    val page = Au.colors.background
    val glass = Au.look.glass
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (scrim == null) {
                    Modifier.background(page)
                } else {
                    // the page's own bar over the cover keeps its scroll-driven scrim (spec 8.4)
                    Modifier.drawBehind {
                        val a = scrim()
                        if (a > 0f) {
                            if (glass) drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(0f to page.copy(alpha = 0.86f * a), 0.65f to page.copy(alpha = 0.58f * a), 1f to page.copy(alpha = 0f)))
                            else drawRect(page.copy(alpha = a))
                        }
                    }
                },
            )
            .statusBarsPadding()
            .height(64.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) { Icon(AuIcons.Close, stringResource(R.string.library_selection_close), tint = Au.colors.text, modifier = Modifier.size(24.dp)) }
        Text(title ?: stringResource(R.string.library_selected_n, count), style = Ts.section, color = Au.colors.text, maxLines = 1, modifier = Modifier.weight(1f).padding(start = 4.dp))
        Checkbox(
            checked = allSelected,
            onCheckedChange = { onToggleAll() },
            colors = CheckboxDefaults.colors(checkedColor = Au.colors.text, uncheckedColor = Au.colors.muted, checkmarkColor = Au.colors.background),
        )
        BarAction(AuIcons.More, stringResource(R.string.library_more), enabled = count > 0, tint = Au.colors.text, onClick = onMenu)
    }
}

/**
 * Selection state of a song list: long-press starts with that row, a long-press on another row selects the range in
 * between, a tap toggles. Keys are list keys (unique per row).
 */
class Selection {
    var active by mutableStateOf(false)
        private set
    var keys by mutableStateOf(emptySet<String>())
        private set
    private var anchor: Int = -1

    fun start(key: String, index: Int) {
        active = true
        keys = setOf(key)
        anchor = index
    }

    fun longPress(key: String, index: Int, allKeys: List<String>) {
        if (!active) return start(key, index)
        if (anchor < 0) return toggle(key)
        val range = if (index >= anchor) anchor..index else index..anchor
        keys = keys + range.mapNotNull { allKeys.getOrNull(it) }
    }

    fun toggle(key: String) {
        keys = if (key in keys) keys - key else keys + key
    }

    fun setAll(all: List<String>, on: Boolean) {
        keys = if (on) all.toSet() else emptySet()
    }

    /** Starts selecting with every row selected ("Select all" from a menu). */
    fun selectAll(all: List<String>) {
        active = true
        keys = all.toSet()
        anchor = -1
    }

    fun clear() {
        active = false
        keys = emptySet()
        anchor = -1
    }
}

/**
 * The draggable scrollbar (spec 1.9.2): only for lists of more than 15 rows that do not fit; a 24 dp touch track on
 * the right edge, an 8 x 72 dp thumb with 4 dp corners in ink 80 % (text2 while dragged).
 */
@Composable
fun BoxScope.DraggableScrollbar(state: LazyListState, topPadding: Dp = 0.dp, bottomPadding: Dp = 0.dp) {
    val total by remember { derivedStateOf { state.layoutInfo.totalItemsCount } }
    val visible by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.size } }
    if (total <= 15 || visible == 0 || visible >= total) return
    ScrollbarImpl(
        fraction = { state.firstVisibleItemIndex.toFloat() / (total - visible).coerceAtLeast(1) },
        jump = { f -> state.animateScrollToItem(((total - 1) * f).roundToInt().coerceIn(0, total - 1)) },
        topPadding = topPadding,
        bottomPadding = bottomPadding,
    )
}

@Composable
fun BoxScope.DraggableScrollbar(state: LazyGridState, topPadding: Dp = 0.dp, bottomPadding: Dp = 0.dp) {
    val total by remember { derivedStateOf { state.layoutInfo.totalItemsCount } }
    val visible by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.size } }
    if (total <= 15 || visible == 0 || visible >= total) return
    ScrollbarImpl(
        fraction = { state.firstVisibleItemIndex.toFloat() / (total - visible).coerceAtLeast(1) },
        jump = { f -> state.animateScrollToItem(((total - 1) * f).roundToInt().coerceIn(0, total - 1)) },
        topPadding = topPadding,
        bottomPadding = bottomPadding,
    )
}

@Composable
private fun BoxScope.ScrollbarImpl(fraction: () -> Float, jump: suspend (Float) -> Unit, topPadding: Dp, bottomPadding: Dp) {
    val scope = rememberCoroutineScope()
    var trackPx by remember { mutableFloatStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }
    var lastJump by remember { mutableStateOf(0L) }
    val density = LocalDensity.current
    val thumbH = 72.dp
    Box(
        Modifier
            .align(Alignment.TopEnd)
            .padding(top = topPadding, bottom = bottomPadding)
            .fillMaxHeight()
            .width(24.dp)
            .onSizeChanged { trackPx = it.height.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                ) { change, _ ->
                    val now = System.currentTimeMillis()
                    if (now - lastJump >= 40) {
                        lastJump = now
                        val f = (change.position.y / trackPx).coerceIn(0f, 1f)
                        scope.launch { jump(f) }
                    }
                }
            },
    ) {
        val thumbPx = with(density) { thumbH.toPx() }
        val y = ((trackPx - thumbPx) * fraction().coerceIn(0f, 1f)).roundToInt()
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(0, y) }
                .width(8.dp)
                .height(thumbH)
                .clip(RoundedCornerShape(4.dp))
                .background(if (dragging) Au.colors.muted else Au.colors.text.copy(alpha = 0.8f)),
        )
    }
}

/**
 * Play pill + round buttons of a list header (spec 5.2, 8.2): a 48 dp ink pill ("Putar" / "Jeda") taking the free
 * width, then 48 dp glass circles 12 dp apart (shuffle, more with HORIZONTAL dots). 20 dp side padding, 20 dp above,
 * 12 dp below.
 */
@Composable
fun HeaderButtons(
    playing: Boolean,
    enabled: Boolean,
    onPlay: () -> Unit,
    onShuffle: (() -> Unit)?,
    onMore: (() -> Unit)?,
    padded: Boolean = true,
    extra: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().then(if (padded) Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        InkPill(
            stringResource(if (playing) R.string.library_pause else R.string.library_play),
            Modifier.weight(1f),
            icon = if (playing) AuIcons.Pause else AuIcons.Play,
            enabled = enabled,
            onClick = onPlay,
        )
        if (onShuffle != null) RoundButton(AuIcons.Shuffle, stringResource(R.string.library_shuffle), enabled, onShuffle)
        extra()
        if (onMore != null) RoundButton(AuIcons.MoreHoriz, stringResource(R.string.library_more), true, onMore)
    }
}

/** A 48 dp round glass button with a 22 dp ink glyph (spec 5.2). */
@Composable
fun RoundButton(icon: ImageVector, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    GlassCircle(icon, description, enabled = enabled, onClick = onClick)
}

/** The total length as a clock string: "41:23", "3:41:07" (spec 8.2). */
@Composable
fun totalLength(sec: Long): String = clockLength(sec) ?: "0:00"

/**
 * A text tab of the Library (spec 10.2): as wide as its label, 10 dp top, the label 16/22 (selected SemiBold ink,
 * others Normal text2), 8 dp, a 2 dp underline as wide as the label (ink when selected); tap area clipped to 4 dp.
 */
@Composable
fun TextTab(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = Au.colors
    Column(
        Modifier.width(IntrinsicSize.Max).clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick).padding(top = 10.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text,
            style = Ts.rowTitle.copy(fontWeight = if (selected) Ts.rowTitle.fontWeight else FontWeight((Ts.rowTitle.fontWeight?.weight ?: 600) - 200)),
            color = if (selected) c.text else c.muted,
            maxLines = 1,
        )
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(2.dp).background(if (selected) c.text else Color.Transparent))
    }
}

/** Filter chip of the lists (Disukai / Pustaka / ...): the shared grey chip (spec 1.6.1). */
@Composable
fun FilterChip(text: String, selected: Boolean, onClick: () -> Unit) {
    SpecChip(text, selected, onClick = onClick)
}

/** Debounced text for searches (300 ms; [live] = no delay). */
@Composable
fun rememberDebounced(text: String, live: Boolean = false): String {
    var out by remember { mutableStateOf(text) }
    LaunchedEffect(text, live) {
        if (!live && text.isNotEmpty()) kotlinx.coroutines.delay(300)
        out = text
    }
    return out
}
