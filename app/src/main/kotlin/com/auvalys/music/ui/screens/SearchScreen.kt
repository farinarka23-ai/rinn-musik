package com.auvalys.music.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.IconButton
import androidx.compose.material3.ripple
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.auvalys.music.ui.components.EmptyState
import com.auvalys.music.ui.components.FloatingButton
import com.auvalys.music.ui.components.FloatingStack
import com.auvalys.music.ui.components.ProvideRowContext
import com.auvalys.music.ui.components.RowPlaceholders
import com.auvalys.music.ui.components.SpecChip
import com.auvalys.music.ui.components.SpecChipRow
import com.auvalys.music.ui.components.SpecCover
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.controlGlass
import com.auvalys.music.ui.components.iosSquash
import com.auvalys.music.ui.components.joinArtists
import com.auvalys.music.ui.components.rememberShowOnScrollUp
import com.auvalys.music.ui.components.specClick
import com.auvalys.music.ui.theme.iosEntrance
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import com.auvalys.music.ui.theme.glass
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.auvalys.music.R
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.explore.ContentPrefs
import com.auvalys.music.graph
import com.auvalys.music.ui.components.Artwork
import com.auvalys.music.ui.components.Chip
import com.auvalys.music.ui.components.ItemActions
import com.auvalys.music.ui.components.ItemRow
import com.auvalys.music.ui.components.ShelfHeader
import com.auvalys.music.ui.components.SongRow
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Entry
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.common.BarIcon
import com.auvalys.music.ui.screens.common.EmptyMessage
import com.auvalys.music.ui.screens.common.LoadingMore
import com.auvalys.music.ui.screens.common.ProblemView
import com.auvalys.music.ui.screens.common.ShimmerRows
import com.auvalys.music.ui.screens.common.YtIcons
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.screens.common.openIfExists
import com.auvalys.music.ui.screens.common.toAlbum
import com.auvalys.music.ui.screens.common.toArtist
import com.auvalys.music.ui.screens.common.toPlaylist
import com.auvalys.music.ui.screens.common.toTrack
import com.auvalys.music.ui.screens.search.DeviceChip
import com.auvalys.music.ui.screens.search.Discovery
import com.auvalys.music.ui.screens.search.DiscoveryData
import com.auvalys.music.ui.screens.search.ResultChip
import com.auvalys.music.ui.screens.search.ResultKind
import com.auvalys.music.ui.screens.search.ResultsView
import com.auvalys.music.ui.screens.search.SearchModel
import com.auvalys.music.ui.screens.search.SearchPrefs
import com.auvalys.music.ui.screens.search.SearchSource
import com.auvalys.music.ui.screens.start.YtLinks
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.YouTubeMusic
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Track

/** The Search tab (section 4). [screen] gives it the player and navigation (null keeps a plain search working). */
@Composable
fun SearchScreen(entry: Entry, yt: YouTubeMusic, actions: ItemActions, bottomPadding: PaddingValues, screen: ScreenScope? = null) {
    val graph = LocalContext.current.graph
    val model = entry.keep("search") { SearchModel(it, graph) }
    SearchPage(model, actions, bottomPadding, screen, standalone = false, onBack = null)
}

/** Online results for one query as a page of its own (links, "Play on Auvalys"). */
@Composable
fun SearchResultsPage(scope: ScreenScope) {
    val graph = scope.graph
    val q = scope.args[YtScreens.ARG_QUERY].orEmpty()
    val model = scope.entry.keep("search-results") { s -> SearchModel(s, graph).also { m -> if (q.isNotBlank()) m.search(q) } }
    SearchPage(model, scope.actions, scope.bottomPadding, scope, standalone = true, onBack = scope.back)
}

private val NoOffset = Offset.Zero

/** Hides the keyboard when a list is scrolled. */
private class HideKeyboardOnScroll(private val hide: () -> Unit) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (available.y != 0f) hide()
        return NoOffset
    }
}

/**
 * The Search tab and the results page (visual spec 3). The tab has no title: a 48 dp capsule 8 dp under the status bar
 * (back, search glyph, the field, mic / clear inside it) and the "YouTube | Perangkat" switch, then the body: history
 * and discovery, the typing list, or the device search. A submitted query shows the results page with its own field
 * and fixed chips.
 */
@Composable
private fun SearchPage(model: SearchModel, actions: ItemActions, bottomPadding: PaddingValues, screen: ScreenScope?, standalone: Boolean, onBack: (() -> Unit)?) {
    val graph = LocalContext.current.graph
    val source by graph.prefs.state(SearchPrefs.Source)
    val preferAudio by graph.prefs.state(ContentPrefs.PreferAudio)
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var field by rememberSaveable { mutableStateOf(model.text) }
    val recognizer = screen != null && YtScreens.exists(YtScreens.RECOGNITION)
    val lifecycle = LocalLifecycleOwner.current

    // the keyboard closes when the app goes to the background
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) focus.clearFocus() }
        lifecycle.lifecycle.addObserver(obs)
        onDispose { lifecycle.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(Unit) { if (field != model.text) model.type(field) else model.refreshSuggestions() }
    // re-tapping the Search tab focuses the field and opens the keyboard (spec 3.1)
    if (!standalone) {
        com.auvalys.music.ui.nav.OnTabReselected(com.auvalys.music.ui.nav.Navigator.TAB_SEARCH) {
            kotlinx.coroutines.delay(150)
            runCatching { requester.requestFocus() }
        }
    }

    val inResults = model.submitted != null || standalone
    fun submit(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        model.remember(t)
        focus.clearFocus()
        // searches typed on the results page are not checked for links
        if (!inResults && screen != null) {
            YtLinks.parse(t)?.let { link ->
                YtLinks.open(link, screen)
                return
            }
        }
        field = t
        model.search(t)
    }

    // a tap on a song: the current one toggles; a music video plays as its audio version when asked to
    val rowActions =
        remember(actions, screen, preferAudio) {
            ItemActions(
                onPlay = { t, list ->
                    val p = screen?.player
                    if (p != null && p.current?.mediaId == t.videoId) {
                        p.toggle()
                    } else {
                        val target = if (preferAudio && t.isVideo && model.chip != ResultChip.VIDEOS) SearchModel.matchingSong(t, list.filter { !it.isVideo }) ?: t else t
                        // "Putar video otomatis dari hasil Video": a Videos-filter result opens in video once
                        if (model.chip == ResultChip.VIDEOS && target.isVideo && graph.prefs.now(com.auvalys.music.feature.playback.PlaybackPrefs.VideoAutoplay)) {
                            com.auvalys.music.ui.player.VideoMode.requestOnce(target.videoId)
                        }
                        actions.onPlay(target, if (target === t) list else listOf(target))
                    }
                },
                onOpen = actions.onOpen,
                onPlayNext = actions.onPlayNext,
                onAddToQueue = actions.onAddToQueue,
            )
        }
    val onFill: (String) -> Unit = {
        field = it
        model.type(it)
        runCatching { requester.requestFocus() }
    }
    val clear = {
        field = ""
        model.type("")
        runCatching { requester.requestFocus() }
        Unit
    }

    ProvideRowContext(graph, screen?.player) {
        Box(Modifier.fillMaxSize().background(Au.colors.background)) {
            if (inResults) {
                // the results page: its own field, the chips fixed under it, the results; the typing list over it
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    ResultsField(
                        value = field,
                        onValueChange = {
                            field = it
                            model.type(it)
                        },
                        onSubmit = { submit(field) },
                        onBack = {
                            when {
                                focused -> focus.clearFocus()
                                onBack != null -> onBack()
                                else -> {
                                    model.closeResults()
                                    field = ""
                                    model.type("")
                                }
                            }
                        },
                        onClear = clear,
                        requester = requester,
                        onFocus = { focused = it },
                    )
                    if (focused) {
                        BackHandler { focus.clearFocus() }
                        Suggestions(model, rowActions, bottomPadding, screen, { focus.clearFocus() }, onQuery = ::submit, onFill = onFill)
                    } else {
                        Results(model, rowActions, bottomPadding, screen, recognizer)
                    }
                }
                if (!standalone && onBack == null) BackHandler(enabled = !focused) {
                    model.closeResults()
                    field = ""
                    model.type("")
                }
            } else {
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    SearchPill(
                        value = field,
                        hint = stringResource(if (source == SearchSource.DEVICE) R.string.search_hint_device else R.string.search_hint_youtube),
                        onValueChange = {
                            field = it
                            model.type(it)
                        },
                        onSubmit = { submit(field) },
                        onBack = { if (focused) focus.clearFocus() else screen?.back?.invoke() },
                        onMic = if (recognizer) ({ screen?.openIfExists(YtScreens.RECOGNITION) }) else null,
                        onClear = clear,
                        requester = requester,
                        onFocus = { focused = it },
                    )
                    SourceSwitch(source == SearchSource.DEVICE) { device ->
                        graph.prefs.put(SearchPrefs.Source, if (device) SearchSource.DEVICE else SearchSource.YOUTUBE)
                        if (device) model.runDevice() else model.refreshSuggestions()
                    }
                    if (source == SearchSource.DEVICE) {
                        DeviceView(model, bottomPadding, screen, actions) { focus.clearFocus() }
                    } else {
                        Suggestions(model, rowActions, bottomPadding, screen, { focus.clearFocus() }, onQuery = ::submit, onFill = onFill)
                    }
                }
            }
        }
    }
}

/**
 * The search pill of the tab (spec 3.1): 20 dp sides, 8 dp above, 6 dp below; a 48 dp capsule of control glass
 * (Datar: surface2) with 4 dp inner padding: a 40 dp back button (`arrow_back` 22 dp ink), 2 dp, `search` 20 dp in
 * text2, 10 dp, the field (RowTitle 16 SemiBold ink, placeholder in text2), and a 40 dp slot with `mic` while empty or
 * `close` while there is text (fade + scale from 0.8 in 140 ms, out in 100 ms).
 */
@Composable
private fun SearchPill(
    value: String,
    hint: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    onMic: (() -> Unit)?,
    onClear: () -> Unit,
    requester: FocusRequester,
    onFocus: (Boolean) -> Unit,
) {
    val c = Au.colors
    val pill = com.auvalys.music.ui.theme.AuShape.Pill
    Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 6.dp)) {
        Row(Modifier.fillMaxWidth().height(48.dp).controlGlass(pill).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            PillIcon(AuIcons.Back, stringResource(R.string.yt_back), c.text, onBack)
            Spacer(Modifier.width(2.dp))
            Icon(AuIcons.Search, null, tint = c.muted, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(hint, style = Ts.rowTitle, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = Ts.rowTitle.copy(color = c.text),
                    cursorBrush = SolidColor(c.text),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(requester).onFocusChanged { onFocus(it.isFocused) },
                )
            }
            androidx.compose.animation.AnimatedContent(
                targetState = value.isNotEmpty(),
                transitionSpec = {
                    (androidx.compose.animation.fadeIn(tween(140)) + androidx.compose.animation.scaleIn(tween(140), initialScale = 0.8f))
                        .togetherWith(androidx.compose.animation.fadeOut(tween(100)) + androidx.compose.animation.scaleOut(tween(100), targetScale = 0.8f))
                },
                label = "pillEnd",
            ) { hasText ->
                when {
                    hasText -> PillIcon(AuIcons.Close, stringResource(R.string.search_clear), c.text, onClear)
                    onMic != null -> PillIcon(YtIcons.Mic, stringResource(R.string.search_recognize), c.text, onMic)
                    else -> Spacer(Modifier.size(40.dp))
                }
            }
        }
    }
}

@Composable
private fun PillIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable(remember { MutableInteractionSource() }, ripple(color = tint), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = tint, modifier = Modifier.size(22.dp)) }
}

/**
 * The source switch "YouTube | Perangkat" (spec 3.2, 1.8.5): 20 dp sides, 8 dp above and below, a 36 dp capsule track
 * (control glass / surface2) with 3 dp padding and a sliding thumb (dark: white 14 % with a 0.8 dp white 12 % border;
 * light: surface1 with a soft shadow); labels Chip 13 sp, SemiBold ink when chosen, Medium text2 otherwise.
 */
@Composable
private fun SourceSwitch(device: Boolean, onChange: (Boolean) -> Unit) {
    val c = Au.colors
    val ios = Au.look.iosMotion
    val pos by androidx.compose.animation.core.animateFloatAsState(
        if (device) 1f else 0f,
        if (ios) androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 400f) else androidx.compose.animation.core.spring(dampingRatio = 0.72f, stiffness = 1500f),
        label = "segment",
    )
    val pill = com.auvalys.music.ui.theme.AuShape.Pill
    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().height(36.dp).controlGlass(pill).padding(3.dp)) {
            val half = maxWidth / 2
            val stretch = if (ios) 1f + 0.10f * (1f - kotlin.math.abs(pos * 2f - 1f)) else 1f
            Box(
                Modifier
                    .offset(x = half * pos)
                    .graphicsLayer { scaleX = stretch }
                    .size(half, maxHeight)
                    .then(
                        if (c.dark) {
                            Modifier.clip(pill).background(Color.White.copy(alpha = 0.14f)).border(0.8.dp, Color.White.copy(alpha = 0.12f), pill)
                        } else {
                            Modifier.shadow(3.dp, pill, ambientColor = Color.Black.copy(alpha = 0.08f), spotColor = Color.Black.copy(alpha = 0.14f)).clip(pill).background(c.surface)
                        },
                    ),
            )
            Row(Modifier.fillMaxSize()) {
                Segment(stringResource(R.string.search_source_youtube), !device, Modifier.weight(1f)) { onChange(false) }
                Segment(stringResource(R.string.search_source_device), device, Modifier.weight(1f)) { onChange(true) }
            }
        }
    }
}

@Composable
private fun Segment(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val color by androidx.compose.animation.animateColorAsState(if (selected) Au.colors.text else Au.colors.muted, label = "segInk")
    val interactions = remember { MutableInteractionSource() }
    Box(modifier.fillMaxHeight().iosSquash(interactions, 0.95f).clickable(interactions, null, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, style = Ts.chip.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The field of the results page (spec 3.6.1): 20 dp sides, 8 dp above and below, min 56 dp, a capsule of control glass;
 * `arrow_back` 24 dp in text2 in a 48 dp button, the text in RowTitle (placeholder Body text2), `close` 24 dp text2 while
 * there is text. No search glyph, no mic.
 */
@Composable
private fun ResultsField(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    onClear: () -> Unit,
    requester: FocusRequester,
    onFocus: (Boolean) -> Unit,
) {
    val c = Au.colors
    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).controlGlass(com.auvalys.music.ui.theme.AuShape.Pill), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(AuIcons.Back, stringResource(R.string.yt_back), tint = c.muted, modifier = Modifier.size(24.dp)) }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(stringResource(R.string.search_hint_youtube), style = Ts.body, color = c.muted, maxLines = 1)
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = Ts.rowTitle.copy(color = c.text),
                    cursorBrush = SolidColor(c.text),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(requester).onFocusChanged { onFocus(it.isFocused) },
                )
            }
            if (value.isNotEmpty()) IconButton(onClick = onClear) { Icon(AuIcons.Close, stringResource(R.string.search_clear), tint = c.muted, modifier = Modifier.size(24.dp)) } else Spacer(Modifier.width(16.dp))
        }
    }
}

/** Hides the keyboard only on a real drag of the list (not when the list changes while typing). */
private class DragHidesKeyboard(private val hide: () -> Unit) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && available.y != 0f) hide()
        return NoOffset
    }
}

@Composable
private fun Suggestions(
    model: SearchModel,
    actions: ItemActions,
    bottomPadding: PaddingValues,
    screen: ScreenScope?,
    hideKeyboard: () -> Unit,
    onQuery: (String) -> Unit,
    onFill: (String) -> Unit,
) {
    val graph = LocalContext.current.graph
    val s = model.suggest
    val empty = model.text.isBlank()
    var discovery by remember { mutableStateOf<DiscoveryData?>(null) }
    LaunchedEffect(empty) { if (empty) discovery = Discovery.load(graph) }
    val scroll = remember { DragHidesKeyboard(hideKeyboard) }
    LazyColumn(Modifier.fillMaxSize().background(Au.colors.background).nestedScroll(scroll), contentPadding = PaddingValues(bottom = bottomPadding.calculateBottomPadding())) {
        if (s.isLink) {
            item(key = "link-head") { Text(stringResource(R.string.search_from_link), style = Ts.section, color = Au.colors.text, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp)) }
            s.linkItem?.let { item -> item(key = "link-item") { ResultRow(item, actions, listOfNotNull(item as? Track)) } }
            item(key = "link-gap") { Spacer(Modifier.height(8.dp)) }
        }
        val history = if (empty || s.isLink) s.history else s.history.take(3)
        itemsIndexed(history, key = { _, q -> "h:$q" }) { i, q ->
            QueryRow(q, YtIcons.History, Modifier.iosEntrance(i), onClick = { onQuery(q) }, onFill = { onFill(q) }, onRemove = { model.forget(q) })
        }
        if (!empty && !s.isLink) {
            val queries = s.queries.filter { it !in history }
            itemsIndexed(queries, key = { _, q -> "q:$q" }) { i, q -> QueryRow(q, AuIcons.Search, Modifier.iosEntrance(i), onClick = { onQuery(q) }, onFill = { onFill(q) }, onRemove = null) }
            val tracks = s.items.filterIsInstance<Track>()
            if (s.items.isNotEmpty() && (history.isNotEmpty() || queries.isNotEmpty())) item(key = "gap") { Spacer(Modifier.height(8.dp)) }
            items(s.items, key = { "i:" + SearchModel.keyOf(it) }, contentType = { if (it is Track) "song" else "item" }) { item -> ResultRow(item, actions, tracks) }
        }
        if (empty) discovery?.let { d -> item(key = "discovery") { DiscoveryBlock(d, screen, actions, onQuery) } }
    }
}

/**
 * A history or suggestion row (spec 3.3.1): 56 dp; the glyph 20 dp in text2 with 20 dp before and 16 dp after it (text
 * at 56 dp), the query in Body 16/24 ink; for history a `close` button, then `arrow_top_left` (fill the field), each a
 * 20 dp text2 glyph in a 48 dp button; 6 dp at the end. Press 0.985.
 */
@Composable
private fun QueryRow(q: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit, onFill: () -> Unit, onRemove: (() -> Unit)?) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().height(56.dp).background(c.background).specClick(interactions, scale = 0.985f, onClick = onClick).padding(end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = c.muted, modifier = Modifier.padding(start = 20.dp, end = 16.dp).size(20.dp))
        Text(q, style = Ts.body, color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (onRemove != null) {
            IconButton(onClick = onRemove) { Icon(AuIcons.Close, stringResource(R.string.search_remove_history), tint = c.muted, modifier = Modifier.size(20.dp)) }
        }
        IconButton(onClick = onFill) { Icon(com.auvalys.music.ui.components.SpecIcons.ArrowTopLeft, stringResource(R.string.search_fill), tint = c.muted, modifier = Modifier.size(20.dp)) }
    }
}

/**
 * The discovery block (spec 3.3.2): 8 dp above, 24 dp between sections and at the end; each section a Section 20/26
 * title (20 dp sides), 12 dp, its content: recently played cards, the six most played, favourite artists, the explore
 * entries and "Jelajahi semua" (14 neutral surface2 tiles in two columns).
 */
@Composable
private fun DiscoveryBlock(d: DiscoveryData, screen: ScreenScope?, actions: ItemActions, onQuery: (String) -> Unit) {
    val c = Au.colors
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        var index = 1
        if (d.recent.isNotEmpty()) {
            val tracks = remember(d.recent) { d.recent.map(SongEntity::toTrack) }
            DiscoverySection(stringResource(R.string.search_recent), Modifier.iosEntrance(index++)) {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(tracks, key = { i, t -> "${t.videoId}:$i" }) { i, t ->
                        RecentCard(t, onClick = { screen?.player?.playList(tracks, i) ?: actions.onPlay(t, tracks) }, onLong = { ItemMenus.open(t) })
                    }
                }
            }
        }
        if (d.mostPlayed.isNotEmpty()) {
            val tracks = remember(d.mostPlayed) { d.mostPlayed.map(SongEntity::toTrack) }
            DiscoverySection(stringResource(R.string.search_most_played), Modifier.iosEntrance(index++)) {
                Column {
                    tracks.forEachIndexed { i, t -> MostPlayedRow(i + 1, t) { screen?.player?.playList(tracks, i) ?: actions.onPlay(t, tracks) } }
                }
            }
        }
        if (d.artists.isNotEmpty()) {
            DiscoverySection(stringResource(R.string.search_fav_artists), Modifier.iosEntrance(index++)) {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(d.artists, key = { it.id }) { a -> ArtistBubble(a.toArtist(), actions) }
                }
            }
        }
        if (screen != null) {
            // charts and new releases get a way in here (DECISIONS 4), drawn like the neutral tiles
            DiscoverySection(stringResource(R.string.search_explore), Modifier.iosEntrance(index++)) {
                TileGrid(
                    listOf(
                        stringResource(R.string.search_moods) to { screen.open(Route.Feature(YtScreens.MOODS)) },
                        stringResource(R.string.search_charts) to { screen.open(Route.Feature(YtScreens.CHARTS)) },
                        stringResource(R.string.search_new_releases) to { screen.open(Route.Feature(YtScreens.NEW_RELEASES)) },
                    ),
                )
            }
        }
        DiscoverySection(stringResource(R.string.search_browse_all), Modifier.iosEntrance(index)) {
            TileGrid(Discovery.TILES.map { (label, query) -> label to { onQuery(query) } })
        }
        Spacer(Modifier.height(0.dp))
    }
}

@Composable
private fun DiscoverySection(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth()) {
        Text(title, style = Ts.section, color = Au.colors.text, modifier = Modifier.padding(horizontal = 20.dp))
        Spacer(Modifier.height(12.dp))
        content()
    }
}

/** Neutral tiles in two columns (spec 3.3.2): 64 dp, radius 16, surface2, RowTitle ink from 16 dp, 12 dp gaps. */
@Composable
private fun TileGrid(tiles: List<Pair<String, () -> Unit>>) {
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (label, onClick) ->
                    val interactions = remember { MutableInteractionSource() }
                    Box(
                        Modifier.weight(1f).height(64.dp).clip(RoundedCornerShape(16.dp)).background(Au.colors.surfaceHigh).specClick(interactions, scale = 0.97f, onClick = onClick).padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) { Text(label, style = Ts.rowTitle, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** "Paling sering diputar" row (spec 3.3.2): 20 x 6 dp padding, rank in a 26 dp slot, a 52 dp cover r8, two lines. */
@Composable
private fun MostPlayedRow(rank: Int, t: Track, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Row(Modifier.fillMaxWidth().specClick(interactions, scale = 0.985f, onClick = onClick).padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$rank", style = Ts.rowTitleSmall, color = c.muted, modifier = Modifier.width(26.dp))
        SpecCover(t.thumbnails.pick(64)?.sized(156), Modifier.size(52.dp), radius = 8.dp)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(t.title, style = Ts.rowTitleSmall, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(joinArtists(t.artists.map { it.name }), style = Ts.secondary, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** "Artis favorit" (spec 3.3.2): 96 dp columns, a 96 dp round photo (surface2 while loading), the name centred. */
@Composable
private fun ArtistBubble(artist: com.auvalys.engine.model.Artist, actions: ItemActions) {
    val interactions = remember { MutableInteractionSource() }
    Column(
        Modifier.width(96.dp).specClick(interactions, scale = 0.95f, onLongClick = { ItemMenus.open(artist) }) { actions.onOpen(artist) },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(96.dp).clip(CircleShape).background(Au.colors.surfaceHigh)) {
            SpecCover(artist.thumbnails.pick(120)?.sized(288), Modifier.matchParentSize(), shape = CircleShape)
        }
        Text(artist.title, style = Ts.rowTitleSmall, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/** "Terakhir diputar" card (spec 3.3.2): 140 dp, the cover 140 dp r16 (surface2 while loading), two lines; press 0.96. */
@Composable
private fun RecentCard(t: Track, onClick: () -> Unit, onLong: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Column(Modifier.width(140.dp).specClick(interactions, scale = 0.96f, onLongClick = onLong, onClick = onClick), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(140.dp).clip(RoundedCornerShape(16.dp)).background(Au.colors.surfaceHigh)) {
            SpecCover(t.thumbnails.pick(150)?.sized(420), Modifier.matchParentSize(), radius = 16.dp)
        }
        Column {
            Text(t.title, style = Ts.rowTitleSmall, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(joinArtists(t.artists.map { it.name }), style = Ts.caption, color = Au.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ResultRow(item: MusicItem, actions: ItemActions, tracks: List<Track>) {
    if (item is Track) SongRow(item, actions, tracks) else ItemRow(item, actions)
}

private fun chipLabel(c: ResultChip): Int =
    when (c) {
        ResultChip.ALL -> R.string.search_chip_all
        ResultChip.SONGS -> R.string.search_chip_songs
        ResultChip.VIDEOS -> R.string.search_chip_videos
        ResultChip.ALBUMS -> R.string.search_chip_albums
        ResultChip.ARTISTS -> R.string.search_chip_artists
        ResultChip.COMMUNITY -> R.string.search_chip_community
        ResultChip.FEATURED -> R.string.search_chip_featured
        ResultChip.PODCASTS -> R.string.search_chip_podcasts
        ResultChip.EPISODES -> R.string.search_chip_episodes
        ResultChip.PROFILES -> R.string.search_chip_profiles
    }

private val KIND_LABELS =
    mapOf(
        ResultKind.SONGS to R.string.search_chip_songs, ResultKind.VIDEOS to R.string.search_chip_videos, ResultKind.ALBUMS to R.string.search_chip_albums,
        ResultKind.ARTISTS to R.string.search_chip_artists, ResultKind.PLAYLISTS to R.string.search_section_playlists,
        ResultKind.PODCASTS to R.string.search_chip_podcasts, ResultKind.EPISODES to R.string.search_chip_episodes, ResultKind.PROFILES to R.string.search_chip_profiles,
    )

/** A section title of the "Semua" results (spec 3.6.3): Section 20/26 Bold, 20 dp sides, 20 dp above, 8 dp below. */
@Composable
private fun ResultsTitle(text: String) {
    Text(text, style = Ts.section, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp))
}

@Composable
private fun Results(model: SearchModel, actions: ItemActions, bottomPadding: PaddingValues, screen: ScreenScope?, recognizer: Boolean) {
    val graph = LocalContext.current.graph
    val hideVideoSongs by graph.prefs.state(ContentPrefs.HideVideoSongs)
    val list = rememberLazyListState()
    val chips = remember(hideVideoSongs) { ResultChip.entries.filter { !(hideVideoSongs && it == ResultChip.VIDEOS) } }
    LaunchedEffect(model.chip, model.submitted) { list.animateScrollToItem(0) }
    val nearEnd by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 3 } == true } }
    val view = model.results
    LaunchedEffect(nearEnd, view) { if (nearEnd && view is ResultsView.Flat && view.continuation != null) model.more() }
    val micVisible by rememberShowOnScrollUp(list)
    // an offline failure runs the search again as soon as a network is back
    if (view is ResultsView.Failed && isOfflineFailure(view.error)) WhenNetworkBack { model.retry() }

    Column(Modifier.fillMaxSize()) {
        // the chips stay under the field; they do not scroll with the results
        SpecChipRow { chips.forEach { c -> SpecChip(stringResource(chipLabel(c)), c == model.chip) { model.choose(c) } } }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(state = list, contentPadding = PaddingValues(bottom = bottomPadding.calculateBottomPadding()), modifier = Modifier.fillMaxSize()) {
                when (view) {
                    ResultsView.Loading -> item(key = "loading") { RowPlaceholders(8) }
                    // offline the old app shows no message: the loading rows stay until the search can run again
                    is ResultsView.Failed ->
                        if (isOfflineFailure(view.error)) item(key = "loading") { RowPlaceholders(8) }
                        else item(key = "failed") { ProblemView(view.error, model::retry) }
                    is ResultsView.All -> {
                        val r = view.results
                        if (r.top == null && r.sections.isEmpty()) item(key = "empty") { EmptyState(stringResource(R.string.search_no_results), Modifier.padding(top = 48.dp)) }
                        val songs = r.sections.firstOrNull { it.first == ResultKind.SONGS }?.second.orEmpty().filterIsInstance<Track>()
                        r.top?.let { top ->
                            item(key = "top-h") { ResultsTitle(stringResource(R.string.search_top_result)) }
                            item(key = "top") { ResultRow(top, actions, listOfNotNull(top as? Track) + songs) }
                        }
                        for ((kind, items) in r.sections) {
                            item(key = "h:${kind.name}", contentType = "title") { ResultsTitle(stringResource(KIND_LABELS.getValue(kind))) }
                            val shown = if (kind == ResultKind.ARTISTS) listOfNotNull(r.topArtist) + items else items
                            val tracks = shown.filterIsInstance<Track>()
                            items(shown, key = { "${kind.name}:" + SearchModel.keyOf(it) }, contentType = { if (it is Track) "song" else "item" }) { item -> ResultRow(item, actions, tracks) }
                        }
                    }
                    is ResultsView.Flat -> {
                        if (view.items.isEmpty()) item(key = "empty") { EmptyState(stringResource(R.string.search_no_results), Modifier.padding(top = 48.dp)) }
                        val tracks = view.items.filterIsInstance<Track>()
                        itemsIndexed(view.items, key = { i, it -> SearchModel.keyOf(it) + ":" + i }, contentType = { _, it -> if (it is Track) "song" else "item" }) { _, item -> ResultRow(item, actions, tracks) }
                        if (view.continuation != null) item(key = "more") { RowPlaceholders(3) }
                    }
                }
            }
            if (recognizer) {
                FloatingStack(visible = micVisible, bottomPadding = bottomPadding.calculateBottomPadding()) {
                    FloatingButton(YtIcons.Mic, stringResource(R.string.search_recognize), main = false) { screen?.openIfExists(YtScreens.RECOGNITION) }
                }
            }
        }
    }
}

/** A group header of the device search "Semua" view (spec 3.5): 52 dp, Section title, `navigate_next` 24 dp in text2. */
@Composable
private fun DeviceGroupHeader(title: String, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Row(Modifier.fillMaxWidth().height(52.dp).specClick(interactions, onClick = onClick).padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = Ts.section, color = Au.colors.text, maxLines = 1, modifier = Modifier.weight(1f))
        Icon(AuIcons.ChevronRight, null, tint = Au.colors.muted, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun DeviceView(model: SearchModel, bottomPadding: PaddingValues, screen: ScreenScope?, actions: ItemActions, hideKeyboard: () -> Unit) {
    val d = model.device
    val scroll = remember { DragHidesKeyboard(hideKeyboard) }
    val chip = model.deviceChip
    val labels = listOf(R.string.search_chip_all, R.string.search_chip_songs, R.string.search_chip_albums, R.string.search_chip_artists, R.string.search_device_playlists)
    Column(Modifier.fillMaxSize()) {
        SpecChipRow { DeviceChip.entries.forEach { c -> SpecChip(stringResource(labels[c.ordinal]), c == chip) { model.deviceChip = c } } }
        if (model.text.isBlank() || d == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { EmptyState(stringResource(R.string.search_device_hint)) }
            return@Column
        }
        val songs = remember(d) { d.songs.map(SongEntity::toTrack) }
        val rowActions =
            remember(songs, screen, actions) {
                ItemActions(
                    onPlay = { t, _ ->
                        val p = screen?.player
                        if (p != null && p.current?.mediaId == t.videoId) {
                            p.toggle()
                        } else {
                            val i = songs.indexOfFirst { it.videoId == t.videoId }.coerceAtLeast(0)
                            p?.playList(songs, i) ?: actions.onPlay(t, songs)
                        }
                    },
                    onOpen = actions.onOpen,
                    onPlayNext = actions.onPlayNext,
                    onAddToQueue = actions.onAddToQueue,
                )
            }
        LazyColumn(Modifier.fillMaxSize().background(Au.colors.background).nestedScroll(scroll), contentPadding = PaddingValues(bottom = bottomPadding.calculateBottomPadding())) {
            if (d.empty) item(key = "none") { EmptyState(stringResource(R.string.search_no_results), Modifier.padding(top = 48.dp)) }
            val all = chip == DeviceChip.ALL
            val cap = if (all) 3 else Int.MAX_VALUE
            if ((all || chip == DeviceChip.SONGS) && songs.isNotEmpty()) {
                if (all) item(key = "hs") { DeviceGroupHeader(stringResource(R.string.search_chip_songs)) { model.deviceChip = DeviceChip.SONGS } }
                itemsIndexed(songs.take(cap), key = { i, t -> "s:${t.videoId}:$i" }, contentType = { _, _ -> "song" }) { _, t -> SongRow(t, rowActions, songs, showLibrary = true) }
            }
            if ((all || chip == DeviceChip.ALBUMS) && d.albums.isNotEmpty()) {
                if (all) item(key = "ha") { DeviceGroupHeader(stringResource(R.string.search_chip_albums)) { model.deviceChip = DeviceChip.ALBUMS } }
                items(d.albums.take(cap), key = { "a:" + it.id }, contentType = { "item" }) { a -> ItemRow(a.toAlbum(), actions, showMore = false) }
            }
            if ((all || chip == DeviceChip.ARTISTS) && d.artists.isNotEmpty()) {
                if (all) item(key = "hr") { DeviceGroupHeader(stringResource(R.string.search_chip_artists)) { model.deviceChip = DeviceChip.ARTISTS } }
                items(d.artists.take(cap), key = { "r:" + it.id }, contentType = { "item" }) { a -> ItemRow(a.toArtist(), actions, showMore = false) }
            }
            if ((all || chip == DeviceChip.PLAYLISTS) && d.playlists.isNotEmpty()) {
                if (all) item(key = "hp") { DeviceGroupHeader(stringResource(R.string.search_device_playlists)) { model.deviceChip = DeviceChip.PLAYLISTS } }
                items(d.playlists.take(cap), key = { "p:" + it.id }) { p ->
                    val asItem = p.toPlaylist()
                    val open = ItemActions(actions.onPlay, { if (screen?.openIfExists(com.auvalys.music.feature.playlists.PlaylistScreens.LOCAL, mapOf("id" to p.id)) != true) actions.onOpen(asItem) }, actions.onPlayNext, actions.onAddToQueue)
                    ItemRow(asItem, open, showMore = false)
                }
            }
        }
    }
}

/** A failure that only means "no connection" (the old app keeps its loading rows for it). */
private fun isOfflineFailure(e: Throwable): Boolean = (e is com.auvalys.engine.net.YtException && e.status == 0) || e is java.io.IOException

/** Calls [onBack] once a usable network shows up again (while this is composed). */
@Composable
private fun WhenNetworkBack(onBack: () -> Unit) {
    val context = LocalContext.current
    val latest by androidx.compose.runtime.rememberUpdatedState(onBack)
    DisposableEffect(Unit) {
        val cm = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        // a network that was already there when the search failed is not "back" (no retry loop while it stays broken)
        val there = runCatching { cm?.activeNetwork }.getOrNull()
        val callback =
            object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    if (network != there) main.post { latest() }
                }
            }
        val registered = cm != null && runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess
        onDispose { if (registered) runCatching { cm?.unregisterNetworkCallback(callback) } }
    }
}
