package com.auvalys.music.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.auvalys.music.R
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.graph
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/*
 * The shared building blocks of the old content screens (docs/spec/visual/screens.md section 1), with its numbers:
 * covers and their marks, list rows, grid items, section titles, chips, the sort header and its menu, buttons,
 * floating buttons, placeholders and the empty state.
 */

private val Pill = RoundedCornerShape(50)

// ---------------------------------------------------------------------------------------------------------------
// 1.4 Covers, marks, badges

/** A cover image cropped to fill (fitted when "Pangkas sampul album" is off); nothing behind it while it loads. */
@Composable
fun SpecCover(url: String?, modifier: Modifier, radius: Dp = 8.dp, shape: Shape = RoundedCornerShape(radius)) {
    val crop = LocalContext.current.graph.prefs.now(LookPrefs.CropArt)
    Box(modifier.clip(shape)) {
        if (url != null) AsyncImage(url, null, contentScale = if (crop) ContentScale.Crop else ContentScale.Fit, modifier = Modifier.fillMaxSize())
    }
}

/**
 * Three bars of the playing indicator (spec 1.4.7): bottom-aligned, rounded, [gap] apart; each bar springs on its own
 * to a random height between 10 % and 100 % of the box, waits 50 ms and repeats, starting 300 ms after appearing.
 */
@Composable
fun PlayingBars(modifier: Modifier = Modifier, barWidth: Dp = 2.dp, height: Dp = 10.dp, gap: Dp = 6.dp, color: Color = Au.colors.text, playing: Boolean = true) {
    val bars = remember { List(3) { Animatable(0.4f) } }
    // the bars stand still while the open player hides the page they are on, and move on at once when it closes
    val hidden = com.auvalys.music.ui.player.LocalPagesHidden.current.value
    val stoppedByCover = remember { BooleanArray(1) }
    LaunchedEffect(playing, hidden) {
        if (hidden) {
            stoppedByCover[0] = true
            return@LaunchedEffect
        }
        val resume = stoppedByCover[0]
        stoppedByCover[0] = false
        if (!playing) return@LaunchedEffect
        if (!resume) delay(300)
        bars.forEach { bar ->
            launch {
                while (true) {
                    bar.animateTo(Random.nextFloat() * 0.9f + 0.1f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium))
                    delay(50)
                }
            }
        }
    }
    // its own layer: the bars move every frame and redraw only themselves, not the list (and the glass over it)
    Canvas(modifier.size(barWidth * 3 + gap * 2, height).graphicsLayer()) {
        val w = barWidth.toPx()
        val step = w + gap.toPx()
        for (i in 0 until 3) {
            val h = size.height * bars[i].value.coerceIn(0.1f, 1f)
            drawRoundRect(color, topLeft = Offset(i * step, size.height - h), size = Size(w, h), cornerRadius = CornerRadius(1.dp.toPx()))
        }
    }
}

/**
 * The active chip of the current song on its cover (spec 1.4.2): bottom-right, 4 dp in, a page-coloured plate with
 * 4 dp corners and 4 x 3 dp padding holding the 18 x 10 dp bars while playing or a 14 dp play glyph while paused.
 */
@Composable
fun BoxScope.ActiveChip(playing: Boolean) {
    Box(
        Modifier.align(Alignment.BottomEnd).padding(4.dp).clip(RoundedCornerShape(4.dp)).background(Au.colors.background).padding(horizontal = 4.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (playing) PlayingBars(barWidth = 2.dp, height = 10.dp) else Icon(AuIcons.Play, null, tint = Au.colors.text, modifier = Modifier.size(14.dp))
    }
}

/** Multi-select mark on a cover (spec 1.4.3): a 2 dp ink border in the cover's shape and an ink check square. */
@Composable
fun BoxScope.SelectionMark(shape: Shape = RoundedCornerShape(8.dp)) {
    Box(Modifier.matchParentSize().border(2.dp, Au.colors.text, shape))
    Box(
        Modifier.align(Alignment.TopStart).padding(4.dp).size(18.dp).clip(RoundedCornerShape(4.dp)).background(Au.colors.text),
        contentAlignment = Alignment.Center,
    ) { Icon(SpecIcons.Done, null, tint = Au.colors.background, modifier = Modifier.size(14.dp)) }
}

/** The unavailable overlay (cannot be played offline): surface3 square, 12 dp corners, offline glyph 24 dp in text2. */
@Composable
fun BoxScope.UnavailableMark() {
    Box(Modifier.matchParentSize().clip(RoundedCornerShape(12.dp)).background(Au.colors.surfaceHigher), contentAlignment = Alignment.Center) {
        Icon(SpecIcons.Offline, null, tint = Au.colors.muted, modifier = Modifier.size(24.dp))
    }
}

/** One badge in front of a subtitle: an 18 dp slot with 2 dp end padding, a 16 dp glyph in text2 (spec 1.4.5). */
@Composable
fun SubtitleBadge(icon: ImageVector) {
    Box(Modifier.padding(end = 2.dp).size(16.dp), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Au.colors.muted, modifier = Modifier.size(16.dp))
    }
}

/** The badges of song rows in their order: liked, explicit, in library, download state. */
@Composable
fun SongBadges(liked: Boolean = false, explicit: Boolean = false, inLibrary: Boolean = false, downloading: Boolean = false, downloaded: Boolean = false, downloadFailed: Boolean = false) {
    if (liked) SubtitleBadge(AuIcons.HeartFilled)
    if (explicit) SubtitleBadge(SpecIcons.Explicit)
    if (inLibrary) SubtitleBadge(SpecIcons.LibraryAddCheck)
    when {
        downloading -> Box(Modifier.padding(end = 2.dp).size(14.dp), contentAlignment = Alignment.Center) { BrandLoader(size = 14.dp) }
        downloaded -> SubtitleBadge(SpecIcons.Offline)
        // b63: a download that gave up used to show nothing, same as a song never downloaded
        downloadFailed -> SubtitleBadge(AuIcons.Warning)
    }
}

/** What an empty playlist cover shows (spec 1.4.4). */
enum class CollageKind { PLAYLIST, LIKED, DOWNLOADED, CACHED, UPLOADED, AUTO }

/**
 * A playlist cover (spec 1.4.4): none = surface1 with the type glyph at half size in ink 80 %; one = that picture;
 * two or more = a 2 x 2 mosaic in playlist order, missing quarters showing the queue glyph.
 */
@Composable
fun PlaylistCollage(urls: List<String>, modifier: Modifier, radius: Dp = 8.dp, kind: CollageKind = CollageKind.PLAYLIST) {
    val shape = RoundedCornerShape(radius)
    when {
        urls.isEmpty() -> {
            val glyph =
                when (kind) {
                    CollageKind.LIKED -> AuIcons.Heart
                    CollageKind.DOWNLOADED -> SpecIcons.Offline
                    CollageKind.CACHED -> SpecIcons.Cached
                    CollageKind.UPLOADED -> SpecIcons.Backup
                    CollageKind.AUTO -> AuIcons.TrendingUp
                    CollageKind.PLAYLIST -> SpecIcons.QueueMusic
                }
            androidx.compose.foundation.layout.BoxWithConstraints(modifier.clip(shape).background(Au.colors.surface), contentAlignment = Alignment.Center) {
                Icon(glyph, null, tint = Au.colors.text.copy(alpha = 0.8f), modifier = Modifier.size(minOf(maxWidth, maxHeight) / 2))
            }
        }
        urls.size == 1 -> SpecCover(urls[0], modifier, shape = shape)
        else ->
            Column(modifier.clip(shape)) {
                for (row in 0..1) {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        for (col in 0..1) {
                            val u = urls.getOrNull(row * 2 + col)
                            if (u != null) {
                                SpecCover(u, Modifier.weight(1f).fillMaxHeight(), radius = 0.dp)
                            } else {
                                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                                    Icon(SpecIcons.QueueMusic, null, tint = Au.colors.text.copy(alpha = 0.8f), modifier = Modifier.size(minOf(maxWidth, maxHeight) / 2))
                                }
                            }
                        }
                    }
                }
            }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// 1.2 List rows

/** Background state of a list row: playing = surface2, selected = surface3 (spec 1.2.1). */
enum class RowState { NORMAL, ACTIVE, SELECTED }

/**
 * The standard row of every song, album, artist, playlist, podcast and episode list (spec 1.2.1): 64 dp, 14 dp side
 * padding, a 48 dp slot with 6 dp around it ([leading], usually a [SpecCover] with its marks), the text column with
 * 6 dp side padding: title RowTitle ink, then [badges] and the subtitle in Secondary text2; [trailing] at the end.
 * [number] puts the numbered variant's 22 dp NavLabel column before the cover; [trailingText] the duration before the
 * trailing button. Ripple and a 0.985 press scale.
 */
@Composable
fun SpecRow(
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    state: RowState = RowState.NORMAL,
    enabled: Boolean = true,
    number: String? = null,
    trailingText: String? = null,
    subtitleText: AnnotatedString? = null,
    badges: @Composable RowScope.() -> Unit = {},
    leading: (@Composable BoxScope.() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    val bg =
        when (state) {
            RowState.NORMAL -> Color.Transparent
            RowState.ACTIVE -> c.surfaceHigh
            RowState.SELECTED -> c.surfaceHigher
        }
    Row(
        modifier
            .fillMaxWidth()
            .height(64.dp)
            .background(bg)
            .specClick(interactions, scale = 0.985f, enabled = enabled, onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number != null) {
            Text(
                number,
                style = Ts.navLabel,
                color = if (state == RowState.ACTIVE) c.text else c.muted,
                maxLines = 1,
                modifier = Modifier.width(22.dp),
            )
        }
        if (leading != null) Box(Modifier.padding(6.dp).size(48.dp), contentAlignment = Alignment.Center, content = leading)
        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            Text(title, style = Ts.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val hasSub = subtitleText != null || !subtitle.isNullOrEmpty()
            Row(verticalAlignment = Alignment.CenterVertically) {
                badges()
                if (hasSub) {
                    if (subtitleText != null) {
                        Text(subtitleText, style = Ts.secondary, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                        Text(subtitle.orEmpty(), style = Ts.secondary, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (trailingText != null) Text(trailingText, style = Ts.secondary, color = c.muted, maxLines = 1)
        if (trailing != null) trailing()
    }
}

/** The usual song cover in a row's 48 dp slot with the active chip, the selection mark or the unavailable overlay. */
@Composable
fun BoxScope.RowCover(url: String?, active: Boolean = false, playing: Boolean = false, selected: Boolean = false, unavailable: Boolean = false, radius: Dp = 8.dp) {
    SpecCover(url, Modifier.matchParentSize(), radius = radius)
    if (unavailable) UnavailableMark()
    if (active) ActiveChip(playing)
    if (selected) SelectionMark(RoundedCornerShape(radius))
}

/** The track number (album pages, top lists) in the 48 dp cover slot; bars or the play glyph on the current song. */
@Composable
fun BoxScope.RowNumber(number: Int, active: Boolean, playing: Boolean) {
    when {
        active && playing -> PlayingBars(barWidth = 3.dp, height = 18.dp)
        active -> Icon(AuIcons.Play, null, tint = Au.colors.text, modifier = Modifier.size(24.dp))
        else -> Text(number.toString(), style = Ts.button, color = Au.colors.muted, maxLines = 1, textAlign = TextAlign.Center)
    }
}

/** The row's more button: a 48 dp icon button with `more_vert` 24 dp in ink (spec 1.2.6). */
@Composable
fun RowMoreButton(onClick: () -> Unit, enabled: Boolean = true) {
    val interactions = remember { MutableInteractionSource() }
    IconButton(onClick = onClick, enabled = enabled, interactionSource = interactions, modifier = Modifier.iosSquash(interactions)) {
        Icon(SpecIcons.MoreVert, stringResource(R.string.spec_more_options), tint = Au.colors.text.copy(alpha = if (enabled) 1f else 0.38f), modifier = Modifier.size(24.dp))
    }
}

/** Three dots lying down (own playlists, Spotify and phone-music rows): a 44 dp box, dots 4 dp over 20 x 4 dp, text2. */
@Composable
fun LyingDotsButton(onClick: () -> Unit, color: Color = Au.colors.muted) {
    val label = stringResource(R.string.spec_more_options)
    Box(
        Modifier.size(44.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(20.dp, 4.dp)) {
            val r = 2.dp.toPx()
            val y = size.height / 2f
            drawCircle(color, r, Offset(r, y))
            drawCircle(color, r, Offset(size.width / 2f, y))
            drawCircle(color, r, Offset(size.width - r, y))
        }
    }
}

/** The drag grip of reorderable lists: a 40 dp box, 2 x 3 dots of 3.2 dp in a 12 x 18 dp area, text2 at 80 %. */
@Composable
fun DragGrip(modifier: Modifier = Modifier) {
    val color = Au.colors.muted.copy(alpha = 0.8f)
    Box(modifier.size(40.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(12.dp, 18.dp)) {
            val r = 1.6.dp.toPx()
            for (col in 0..1) for (row in 0..2) {
                drawCircle(color, r, Offset(r + col * (size.width - 2 * r), r + row * (size.height - 2 * r) / 2f))
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// 1.3 Grid items

/**
 * The standard grid item (spec 1.3.2): 12 dp side and 8 dp top/bottom padding; the cover [coverHeight] tall (shelves;
 * width = height x [aspect]) or filling the cell ([coverHeight] null), 12 dp corners; 8 dp, the title RowTitle 1 line,
 * then [badges] + the subtitle in Caption text2. Ripple and a 0.97 press.
 */
@Composable
fun SpecGridItem(
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    coverHeight: Dp? = null,
    aspect: Float = 1f,
    radius: Dp = 12.dp,
    badges: @Composable RowScope.() -> Unit = {},
    cover: @Composable BoxScope.() -> Unit,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Column(
        modifier
            .then(if (coverHeight != null) Modifier.width(coverHeight * aspect + 24.dp) else Modifier.fillMaxWidth())
            .specClick(interactions, scale = 0.97f, onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Box(
            (if (coverHeight != null) Modifier.size(coverHeight * aspect, coverHeight) else Modifier.fillMaxWidth().aspectRatio(aspect)).clip(RoundedCornerShape(radius)),
            content = cover,
        )
        Spacer(Modifier.height(8.dp))
        Text(title, style = Ts.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically) {
            badges()
            Text(subtitle.orEmpty(), style = Ts.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The album quick-play disc on a cover (spec 1.3.3): bottom-right, 8 dp in, a 32 dp ink circle, `play` 20 dp in bg. */
@Composable
fun BoxScope.AlbumPlayDisc(onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier
            .align(Alignment.BottomEnd)
            .padding(8.dp)
            .size(32.dp)
            .clip(CircleShape)
            .background(Au.colors.text)
            .clickable(interactions, ripple(color = Au.colors.background), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(AuIcons.Play, stringResource(R.string.spec_play), tint = Au.colors.background, modifier = Modifier.size(20.dp)) }
}

// ---------------------------------------------------------------------------------------------------------------
// 1.5 Section headers

/**
 * The shelf / section title row (spec 1.5.1): padding 20 dp left, 20 dp right (8 dp with "Putar semua"), 12 dp top and
 * bottom, children 12 dp apart; optional [thumbnail], optional small [label] (Chip text2) above the title (Section
 * ink, 1 line), optional "Putar semua" text button, and when the section opens a page the whole row is tappable and
 * ends with `arrow_forward` 24 dp in text2.
 */
@Composable
fun SectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    thumbnail: (@Composable () -> Unit)? = null,
    onPlayAll: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onMore != null) Modifier.clickable(interactions, ripple(color = c.text), onClick = onMore) else Modifier)
            .padding(start = 20.dp, end = if (onPlayAll != null) 8.dp else 20.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        thumbnail?.invoke()
        Column(Modifier.weight(1f)) {
            if (!label.isNullOrEmpty()) Text(label, style = Ts.chip, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(title, style = Ts.section, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onPlayAll != null) InkTextButton(stringResource(R.string.spec_play_all), onPlayAll)
        if (onMore != null) Icon(SpecIcons.ArrowForward, null, tint = c.muted, modifier = Modifier.size(24.dp))
    }
}

/** A plain section header without arrow (spec 1.5.2): Section ink, 20 dp sides, 12 dp top/bottom. */
@Composable
fun PlainHeader(title: String, modifier: Modifier = Modifier, label: String? = null) {
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        if (!label.isNullOrEmpty()) Text(label, style = Ts.chip, color = Au.colors.muted, maxLines = 1)
        Text(title, style = Ts.section, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// 1.6 Chips

/** A horizontally scrolling chip row (spec 1.6.1): 12 dp before the first chip, 8 dp after every chip, 48 dp tall. */
@Composable
fun SpecChipRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * A filter chip (spec 1.6.1): 32 dp capsule in a 48 dp touch row, no border, Chip 13/16 SemiBold, 16 dp padding.
 * Idle = surface2 + text2; selected = surface3 + ink on dark pages, surface1 + a 2 dp shadow + ink on light pages.
 * Colours animate in 200 ms; press 0.95.
 */
@Composable
fun SpecChip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    val fill by animateColorAsState(if (selected) c.accent else Color.Transparent, tween(200, easing = Motion.Standard), label = "chipFill")
    val ink by animateColorAsState(if (selected) c.onAccent else c.muted, tween(200, easing = Motion.Standard), label = "chipInk")
    val lift by animateDpAsState(0.dp, tween(200, easing = Motion.Standard), label = "chipLift")
    Box(
        modifier
            .height(48.dp)
            .springPress(interactions, 0.95f)
            .clickable(interactions, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .height(32.dp)
                .shadow(lift, Pill, clip = false, ambientColor = Color.Black.copy(alpha = 0.08f), spotColor = Color.Black.copy(alpha = 0.12f))
                .clip(Pill)
                .background(fill)
                .border(1.dp, if (selected) c.accent else c.line, Pill)
                .indication(interactions, ripple(color = c.text))
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) { Text(text, style = Ts.chip, color = ink, maxLines = 1) }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// 1.7 Sort header and 1.8.6 the drop-down pane

/**
 * The drop-down of every pop-up menu (spec 1.8.6: sort, period, small overflow menus): the iOS pull-down menu
 * ([com.auvalys.music.ui.theme.AuPullDown]) anchored to the button it is placed next to, in both looks.
 */
@Composable
fun SpecDropdown(expanded: Boolean, onDismiss: () -> Unit, @Suppress("UNUSED_PARAMETER") modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    com.auvalys.music.ui.theme.AuPullDown(expanded, onDismiss, content = content)
}

/**
 * An item of [SpecDropdown]: the iOS menu row (17 sp, the icon at the end). [checked] non-null = a choice: a check
 * mark in front of the current one (exposed as selected); [leading] is drawn at the end, as iOS menus do.
 */
@Composable
fun SpecMenuItem(text: String, onClick: () -> Unit, checked: Boolean? = null, leading: ImageVector? = null, enabled: Boolean = true) {
    com.auvalys.music.ui.theme.AuMenuItem(text = text, onClick = onClick, icon = leading, checked = checked, enabled = enabled)
}

/**
 * The sort header (spec 1.7): 8 dp vertical padding; in Kaca a 32 dp control-glass capsule with 8 dp inner padding
 * (stretching to the available width when [fill]); the current sort name (Chip 13/16 SemiBold ink) + `expand_more`
 * 18 dp in text2 opens the menu (radio at the end of each option); the direction arrow is a 32 dp box with a 16 dp
 * glyph in ink.
 */
@Composable
fun <T> SortHeader(
    current: T,
    options: List<T>,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    descending: Boolean = true,
    showDirection: Boolean = true,
    directionEnabled: Boolean = true,
    fill: Boolean = false,
    onToggle: () -> Unit = {},
) {
    val c = Au.colors
    var open by remember { mutableStateOf(false) }
    Box(modifier.padding(vertical = 8.dp)) {
        Row(
            (if (fill) Modifier.fillMaxWidth() else Modifier)
                .height(32.dp)
                .then(if (Au.look.glass) Modifier.controlGlass(Pill).padding(horizontal = 8.dp) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                Row(
                    Modifier
                        .clickable(remember { MutableInteractionSource() }, ripple(bounded = false, color = c.text)) { open = true }
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label(current), style = Ts.chip, color = c.text, maxLines = 1)
                    Icon(SpecIcons.ExpandMore, null, tint = c.muted, modifier = Modifier.padding(start = 2.dp).size(18.dp))
                }
                SpecDropdown(open, { open = false }) {
                    options.forEach { o ->
                        SpecMenuItem(label(o), onClick = { open = false; onSelect(o) }, checked = o == current)
                    }
                }
            }
            if (showDirection) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clickable(remember { MutableInteractionSource() }, ripple(bounded = false, color = c.text), enabled = directionEnabled, onClick = onToggle)
                        .padding(8.dp)
                        .alpha(if (directionEnabled) 1f else 0.5f),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (descending) SpecIcons.ArrowDown else SpecIcons.ArrowUp,
                        stringResource(if (descending) R.string.spec_sort_desc else R.string.spec_sort_asc),
                        tint = c.text,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// 1.8 Buttons

/**
 * The primary ink pill (spec 1.8.1, 5.2): 48 dp, fully round, 20 dp side padding, optional icon 22 dp + 8 dp, label
 * Button 15/20 SemiBold in the page colour. [outline] = transparent with a 1.5 dp ink 55 % border and ink content.
 * Disabled = ink 12 % fill, ink 38 % label. Press 0.97.
 */
@Composable
fun InkPill(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    outline: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 48.dp,
    iconSize: Dp = 22.dp,
    onClick: () -> Unit,
) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    val content = if (!enabled) c.text.copy(alpha = 0.38f) else if (outline) c.text else c.background
    Row(
        modifier
            .heightIn(min = height)
            .springPress(interactions, 0.97f)
            .clip(Pill)
            .then(
                when {
                    !enabled -> Modifier.background(c.text.copy(alpha = 0.12f))
                    outline -> Modifier.border(1.5.dp, c.text.copy(alpha = 0.55f), Pill)
                    else -> Modifier.background(c.text)
                },
            )
            .clickable(interactions, ripple(color = if (outline) c.text else c.background), enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = content, modifier = Modifier.size(iconSize))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = Ts.button, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A round secondary button (spec 5.2): a 48 dp circle of control glass (Datar: surface2), icon 22 dp in ink. State is
 * shown by the icon, never by colour. Press 0.97.
 */
@Composable
fun GlassCircle(
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    iconSize: Dp = 22.dp,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(size)
            .springPress(interactions, 0.97f)
            .controlGlass(CircleShape)
            .clip(CircleShape)
            .specClick(interactions, enabled = enabled, onLongClick = onLongClick, onClick = onClick)
            .alpha(if (enabled) 1f else 0.38f),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription, tint = Au.colors.text, modifier = Modifier.size(iconSize)) }
}

/** A text button (spec 1.8.2): ink label, no fill, 32 dp tall, 12 x 2 dp padding, Button 15/20 SemiBold. */
@Composable
fun InkTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Au.colors.text) {
    Box(
        modifier.heightIn(min = 32.dp).clip(Pill).clickable(remember { MutableInteractionSource() }, ripple(color = color), onClick = onClick).padding(horizontal = 12.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Ts.button, color = color, maxLines = 1) }
}

/**
 * A page top-bar action: a 48 dp icon button with a 24 dp glyph in text2 (the Material default for top-bar actions,
 * spec 1.1.4).
 */
@Composable
fun BarAction(icon: ImageVector, contentDescription: String?, enabled: Boolean = true, tint: Color = Au.colors.muted, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    IconButton(onClick = onClick, enabled = enabled, interactionSource = interactions, modifier = Modifier.iosSquash(interactions)) {
        Icon(icon, contentDescription, tint = tint.copy(alpha = if (enabled) tint.alpha else 0.38f), modifier = Modifier.size(24.dp))
    }
}

// ---------------------------------------------------------------------------------------------------------------
// 1.9 Floating buttons

/**
 * A floating button (spec 1.9.1). Kaca: a circle of strong control glass, [main] 56 dp with a 24 dp glyph, small 48 dp
 * with a 20 dp glyph, ink, no shadow. Datar: a surface2 rounded square with a 1 dp divider border, 56 dp radius 14 or
 * 40 dp radius 8. [loading] shows the 20 dp loader instead of the glyph.
 */
@Composable
fun FloatingButton(icon: ImageVector, contentDescription: String?, main: Boolean = true, loading: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val c = Au.colors
    val glass = Au.look.glass
    val interactions = remember { MutableInteractionSource() }
    val size = if (main) 56.dp else if (glass) 48.dp else 40.dp
    val shape: Shape = if (glass) CircleShape else RoundedCornerShape(if (main) 14.dp else 8.dp)
    Box(
        Modifier
            .size(size)
            .springPress(interactions, 0.97f)
            .then(if (glass) Modifier.controlGlass(shape, strong = true) else Modifier.clip(shape).background(c.surfaceHigh).border(1.dp, c.line, shape))
            .clip(shape)
            .specClick(interactions, onLongClick = onLongClick, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) BrandLoader(size = 20.dp) else Icon(icon, contentDescription, tint = c.text, modifier = Modifier.size(if (main) 24.dp else 20.dp))
    }
}

/**
 * The floating button stack at the bottom-right of a page (spec 1.9.1): 16 dp from the right and 16 dp above
 * [bottomPadding] (the page's bottom room), buttons 12 dp apart and centred; slides down out of view while hidden.
 */
@Composable
fun BoxScope.FloatingStack(visible: Boolean, bottomPadding: Dp, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    // landscape (side rail): the stack sits in the bottom corner beside the mini player, which is centred on the page
    // with room kept free for it, instead of above the mini player where it covered the page's first rows
    val bottom =
        if (LocalSideRail.current) {
            with(androidx.compose.ui.platform.LocalDensity.current) {
                WindowInsets.navigationBars.getBottom(this).toDp()
            } + 12.dp
        } else {
            bottomPadding + 16.dp
        }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = bottom),
        enter = slideInVertically { it * 2 },
        exit = slideOutVertically { it * 2 },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally, content = content)
    }
}

/** True under the pages while the side rail is shown (landscape and wide windows); set by AppRoot. */
val LocalSideRail = androidx.compose.runtime.staticCompositionLocalOf { false }

/** [FloatingStack] whose visibility is read here, so a scroll that shows or hides it does not recompose the page. */
@Composable
fun BoxScope.FloatingStack(visible: () -> Boolean, bottomPadding: Dp, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    FloatingStack(visible(), bottomPadding, modifier, content)

/** True while the list rests or scrolls up; false while it scrolls down (floating buttons hide then). */
@Composable
fun rememberShowOnScrollUp(state: LazyListState): State<Boolean> = rememberShowOnScrollUp(state) { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }

@Composable
fun rememberShowOnScrollUp(state: LazyGridState): State<Boolean> = rememberShowOnScrollUp(state) { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }

@Composable
private fun rememberShowOnScrollUp(key: Any, position: () -> Pair<Int, Int>): State<Boolean> {
    val visible = remember(key) { mutableStateOf(true) }
    LaunchedEffect(key) {
        var last = position()
        snapshotFlow { position() }.collect { now ->
            val down = now.first > last.first || (now.first == last.first && now.second > last.second)
            val up = now.first < last.first || (now.first == last.first && now.second < last.second)
            if (down) visible.value = false else if (up) visible.value = true
            last = now
        }
    }
    LaunchedEffect(key) {
        val scrolling =
            when (key) {
                is LazyListState -> snapshotFlow { key.isScrollInProgress }
                is LazyGridState -> snapshotFlow { key.isScrollInProgress }
                else -> null
            }
        scrolling?.collect { moving -> if (!moving) visible.value = true }
    }
    return visible
}

// ---------------------------------------------------------------------------------------------------------------
// 1.10 Placeholders, empty state

/** Colour of the loading placeholders (spec 1.10.1). */
@Composable
fun placeholderColor(): Color {
    val c = Au.colors
    return when {
        !Au.look.glass -> c.surfaceHigh
        c.dark -> lerp(Color.White, c.text, 0.22f).copy(alpha = 0.55f)
        else -> lerp(Color.Black, c.text, 0.35f).copy(alpha = 0.26f)
    }
}

/**
 * The shimmer over a block of placeholders (spec 1.10.1): a 400 dp band tilted 15 degrees sweeps across in 800 ms
 * (linear), waits 250 ms and repeats; shapes show at 25 % of their colour outside the band and 50 % inside. In Kaca the
 * whole block also fades out toward its bottom.
 */
@Composable
fun ShimmerBlock(modifier: Modifier = Modifier, fade: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val t = rememberInfiniteTransition(label = "shimmer")
    val time = t.animateFloat(0f, 1050f, infiniteRepeatable(tween(1050, easing = LinearEasing)), label = "sweep")
    val glass = Au.look.glass
    val angle = (15.0 * PI / 180.0)
    Column(
        modifier
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                val band = 400.dp.toPx()
                val p = (time.value / 800f).coerceAtMost(1f)
                val x = -band + (size.width + band) * p
                val dx = band * cos(angle).toFloat()
                val dy = band * sin(angle).toFloat()
                val mask =
                    Brush.linearGradient(
                        0f to Color.Black.copy(alpha = 0.25f),
                        0.5f to Color.Black.copy(alpha = 0.5f),
                        1f to Color.Black.copy(alpha = 0.25f),
                        start = Offset(x, 0f),
                        end = Offset(x + dx, dy),
                    )
                drawRect(mask, blendMode = BlendMode.DstIn)
                if (glass && fade) drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent)), blendMode = BlendMode.DstIn)
            },
        content = content,
    )
}

/** A text bar of a placeholder: 16 dp tall with 4 dp above and below, 25-75 % of the line, radius 8 (Kaca) / 0. */
@Composable
fun PlaceholderBar(modifier: Modifier = Modifier, fraction: Float? = null) {
    val f = fraction ?: remember { 0.25f + Random.nextFloat() * 0.5f }
    val shape = if (Au.look.glass) RoundedCornerShape(8.dp) else RectangleShape
    Box(modifier.fillMaxWidth(f).padding(vertical = 4.dp).height(16.dp).clip(shape).background(placeholderColor()))
}

/** A list-row placeholder (spec 1.10.1): 64 dp, 6 dp sides, a 48 dp square (radius 16 Kaca / 12) and two text bars. */
@Composable
fun RowPlaceholder() {
    val color = placeholderColor()
    Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.padding(6.dp).size(48.dp).clip(RoundedCornerShape(if (Au.look.glass) 16.dp else 12.dp)).background(color))
        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            PlaceholderBar()
            PlaceholderBar()
        }
    }
}

/** [count] row placeholders under one shimmer. */
@Composable
fun RowPlaceholders(count: Int = 8, modifier: Modifier = Modifier) {
    ShimmerBlock(modifier.fillMaxWidth()) { repeat(count) { RowPlaceholder() } }
}

/**
 * A grid-item placeholder (spec 1.10.1): 8 dp padding, a square [cover] dp (or the cell width when null) with radius
 * 18 (Kaca) / 12 (Datar), 6 dp gap, two text bars.
 */
@Composable
fun GridPlaceholder(cover: Dp? = null, modifier: Modifier = Modifier) {
    val color = placeholderColor()
    Column(modifier.then(if (cover != null) Modifier.width(cover + 16.dp) else Modifier.fillMaxWidth()).padding(8.dp)) {
        Box((if (cover != null) Modifier.size(cover) else Modifier.fillMaxWidth().aspectRatio(1f)).clip(RoundedCornerShape(if (Au.look.glass) 18.dp else 12.dp)).background(color))
        Spacer(Modifier.height(6.dp))
        PlaceholderBar()
        PlaceholderBar()
    }
}

/**
 * The empty state of every empty list or page (spec 1.10.3): a centred column, 32 x 24 dp padding, the still Auvalys
 * mark 72 dp with the brand sun, 16 dp, one line in Section 20/26 Bold ink, centred.
 */
@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        BrandMark(size = 72.dp)
        Spacer(Modifier.height(16.dp))
        Text(text, style = Ts.section, color = Au.colors.text, textAlign = TextAlign.Center)
    }
}

/** A centred loader in a padded box (pages that show one while loading). */
@Composable
fun CenteredLoader(modifier: Modifier = Modifier, contained: Boolean = true) {
    Box(modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.TopCenter) {
        if (contained) ContainedLoader() else BrandLoader()
    }
}

// ---------------------------------------------------------------------------------------------------------------
// 1.8.8 Expandable text

private val UrlPattern = Regex("""https?://[^\s<>"]+""")

/**
 * An about text (spec 1.8.8): Secondary text2, links in ink (no underline), folded to 3 lines; tapping the text toggles
 * when it overflows; under it, 4 dp, "Tampilkan lebih banyak / sedikit" in Button ink.
 */
@Composable
fun ExpandableText(text: String, modifier: Modifier = Modifier, lines: Int = 3) {
    val c = Au.colors
    var expanded by remember(text) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    val linkStyle = TextLinkStyles(SpanStyle(color = c.text))
    val annotated =
        remember(text, c.text) {
            buildAnnotatedString {
                var last = 0
                for (m in UrlPattern.findAll(text)) {
                    append(text.substring(last, m.range.first))
                    pushLink(LinkAnnotation.Url(m.value, linkStyle))
                    append(m.value)
                    pop()
                    last = m.range.last + 1
                }
                append(text.substring(last))
            }
        }
    Column(modifier) {
        Text(
            annotated,
            style = Ts.secondary,
            color = c.muted,
            maxLines = if (expanded) Int.MAX_VALUE else lines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
            modifier = Modifier.clickable(remember { MutableInteractionSource() }, null, enabled = overflows || expanded) { expanded = !expanded },
        )
        if (overflows || expanded) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(if (expanded) R.string.spec_show_less else R.string.spec_show_more),
                style = Ts.button,
                color = c.text,
                modifier = Modifier.clickable(remember { MutableInteractionSource() }, null) { expanded = !expanded },
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// 1.12 Content card / panel

/** A flat surface1 content card (spec 1.12.2), radius as given (24 dp default), never glass. */
@Composable
fun ContentCard(modifier: Modifier = Modifier, radius: Dp = 24.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.clip(RoundedCornerShape(radius)).background(Au.colors.surface), content = content)
}

/** Fills the remaining height of a lazy list's viewport for a centred empty state. */
@Composable
fun FillBox(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center, content = content)
}
