package com.auvalys.music.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.Features
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.ui.components.InlineTopBar
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.icons.IconFamily
import com.auvalys.music.ui.nav.LocalNavigator
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuShape

/**
 * The settings hub: the search, "Akun & sinkron" (the YouTube Music and Spotify tiles, the Akun Auvalys group, the
 * Auvalys PC sync row and, while signed in, the YouTube Music group), then two cards with the other seven parts. Every part opens one page; a
 * hub row shows the part's name (also the page title), its icon and a grey line saying what is inside.
 */
object HubRules {
    const val ACCOUNT = "account"
    const val PC_SYNC = "pc_sync"

    /** The cards under the account block, by page id. */
    val lists =
        listOf(
            listOf("general", "sound_playback", "look", "performance", "lyrics", "island"),
            listOf("data", "about"),
        )

    private val names =
        mapOf(
            ACCOUNT to R.string.settings_part_account,
            "general" to R.string.settings_part_general,
            "sound_playback" to R.string.settings_part_playback,
            "look" to R.string.settings_part_look,
            "performance" to R.string.perf_title,
            "lyrics" to R.string.settings_part_lyrics,
            "island" to R.string.settings_part_island,
            "data" to R.string.settings_part_data,
            "about" to R.string.settings_part_about,
        )

    private val captions =
        mapOf(
            "general" to R.string.settings_cap_general,
            "sound_playback" to R.string.settings_cap_playback,
            "look" to R.string.settings_cap_look,
            "performance" to R.string.perf_hub_caption,
            "lyrics" to R.string.settings_cap_lyrics,
            "island" to R.string.settings_cap_island,
            "data" to R.string.settings_cap_data,
            "about" to R.string.settings_cap_about,
            PC_SYNC to R.string.settings_cap_pc_sync,
        )

    /** Pages opened from a row of another page, and the part their settings are filed under in the search. */
    private val parents =
        mapOf(
            "look_theme" to "look",
            "lyrics_translation" to "lyrics",
            "lyrics_romanization" to "lyrics",
            PC_SYNC to ACCOUNT,
            "spotify" to ACCOUNT,
            com.auvalys.music.feature.account.auvalys.AuvalysAccountFeature.PAGE to ACCOUNT,
            com.auvalys.music.feature.account.auvalys.AuvalysAccountFeature.PROFILE_PAGE to ACCOUNT,
            "about_licences" to "about",
        )

    fun nameRes(id: String): Int? = names[id]

    fun captionRes(id: String): Int? = captions[id]

    /** The part a page belongs to (itself for a hub page). */
    fun categoryOf(pageId: String): String = parents[pageId] ?: pageId

    /** Page order for the search: hub order, pages opened from a part right after it. */
    fun searchOrder(pageId: String): Int {
        val flat = listOf(ACCOUNT) + lists.flatten()
        val parent = categoryOf(pageId)
        val i = flat.indexOf(parent).let { if (it < 0) flat.size else it }
        return i * 10 + if (parent == pageId) 0 else 1
    }

    /** The name shown on the hub row and in the page's top bar. */
    fun titleOf(p: SettingsPage): Int = names[p.id] ?: p.title

    /** The icon of a part, the same key in every icon family (Bulat, Garis, iOS). */
    fun icon(id: String): ImageVector =
        when (id) {
            "general" -> AuIcons.Settings
            "sound_playback" -> AuIcons.Play
            "look" -> AuIcons.Palette
            "performance" -> AuIcons.Speed
            "lyrics" -> AuIcons.Lyrics
            "island" -> AuIcons.Island
            "data" -> AuIcons.Storage
            "about" -> AuIcons.Info
            PC_SYNC -> AuIcons.Qr
            else -> AuIcons.Settings
        }
}

/** Settings: the hub (search, account block, the parts) or one page. */
@Composable
fun SettingsHub(scope: ScreenScope, route: Route.Settings) {
    val style = IconFamily.style
    val pages = remember(style) { Features.settingsPages().distinctBy { it.id } }
    val nav = LocalNavigator.current
    val page = route.pageId?.let { id -> pages.firstOrNull { it.id == id } }
    if (route.pageId != null) {
        SettingsPageScaffold(
            title = page?.let { stringResource(HubRules.titleOf(it)) } ?: "",
            onBack = scope.back,
            onBackLong = if (page?.id == "lyrics_translation" || page?.id == "look_theme") null else ({ nav?.backToSettings() }),
        ) {
            if (page != null) page.content(SettingsScope(scope, null))
            else Text(stringResource(R.string.look_page_missing), style = Au.type.body, color = Au.colors.muted, modifier = Modifier.padding(20.dp))
        }
        return
    }

    var query by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val index = remember(pages) { SettingsIndex.build(context, pages) }
    val c = Au.colors
    // the hub's list scrolls under the bar like every settings page
    SettingsFrame(stringResource(R.string.settings), onBack = scope.back, onBackLong = { nav?.backToRoot() }) { top ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = top, bottom = scope.bottomPadding.calculateBottomPadding() + 24.dp)) {
            item(key = "search") {
                // a 48 dp capsule in surface-2, flat (no glass, no outline)
                Row(
                    Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(48.dp).clip(AuShape.Pill).background(c.surfaceHigh).padding(start = 16.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(AuIcons.Search, null, tint = c.muted, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Text(stringResource(R.string.parity_search_hint), style = Au.type.body.copy(fontWeight = FontWeight.Normal), color = c.muted, maxLines = 1)
                        BasicTextField(
                            query,
                            { query = it },
                            singleLine = true,
                            textStyle = Au.type.body.copy(color = c.text, fontWeight = FontWeight.Normal),
                            cursorBrush = SolidColor(c.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (query.isNotEmpty()) {
                        Box(Modifier.size(40.dp).clip(CircleShape).clickable { query = "" }, contentAlignment = Alignment.Center) {
                            Icon(AuIcons.Close, stringResource(R.string.parity_search_clear), tint = c.muted, modifier = Modifier.size(20.dp))
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            if (query.isNotBlank()) {
                val hits = index.search(query)
                if (hits.isEmpty()) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.parity_search_none), style = rowTitleStyle(), color = c.text, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(R.string.parity_search_none_hint), style = rowSubStyle(), color = c.muted, textAlign = TextAlign.Center)
                        }
                    }
                } else {
                    item(key = "hits") {
                        Box(Modifier.padding(horizontal = 16.dp)) {
                            SettingsCard {
                                hits.forEach { hit ->
                                    // results: no icon, matched words in bold (two lines at most), one grey line, chevron
                                    SettingsRow(
                                        hit.title,
                                        subtitle = hit.line,
                                        titleText = highlightWords(hit.title, query),
                                        titleMaxLines = 2,
                                        subtitleMaxLines = 1,
                                        onClick = {
                                            focus.clearFocus()
                                            scope.open(Route.Settings(hit.pageId))
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                item(key = "account") {
                    // "Akun & sinkron": the two tiles, the PC sync row under them, the YouTube Music group while signed in
                    Column {
                        Box(Modifier.padding(horizontal = 16.dp)) { GroupTitle(stringResource(R.string.settings_part_account)) }
                        com.auvalys.music.feature.account.AccountBlock(
                            scope,
                            underTiles = {
                                // Akun Auvalys: Google sign-in and the automatic backup (FEATURES 42)
                                com.auvalys.music.feature.account.auvalys.AuvalysAccountBlock(scope)
                                if (pages.any { it.id == HubRules.PC_SYNC }) {
                                    Column(Modifier.padding(horizontal = 16.dp)) {
                                        Spacer(Modifier.height(16.dp))
                                        SettingsCard { HubRow(HubRules.PC_SYNC, R.string.sync_title) { scope.open(Route.Settings(HubRules.PC_SYNC)) } }
                                    }
                                }
                            },
                        )
                    }
                }
                HubRules.lists.forEachIndexed { listIndex, ids ->
                    val rows = ids.filter { id -> pages.any { it.id == id } }
                    if (rows.isEmpty()) return@forEachIndexed
                    item(key = "list$listIndex") {
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            Spacer(Modifier.height(24.dp))
                            SettingsCard {
                                rows.forEach { id ->
                                    val p = pages.first { it.id == id }
                                    HubRow(id, HubRules.titleOf(p)) { scope.open(Route.Settings(id)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One part of the hub: its icon, its name and the grey line saying what is inside. */
@Composable
private fun HubRow(id: String, title: Int, onClick: () -> Unit) {
    SettingsRow(
        stringResource(title),
        subtitle = HubRules.captionRes(id)?.let { stringResource(it) },
        icon = HubRules.icon(id),
        subtitleMaxLines = 1,
        onClick = onClick,
    )
}

/** Opens the system page where Auvalys can be chosen for YouTube Music links (Android 12+). */
fun openLinkSettings(context: android.content.Context) {
    val intent = Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, Uri.parse("package:${context.packageName}"))
    runCatching { context.startActivity(intent) }.onFailure { Toasts.show(context.getString(R.string.settings_links_failed), failure = true) }
}

/**
 * A settings page (spec settings 1.1): the content scrolls under the small top bar (back arrow, long-press = main settings
 * screen); in Kaca a page-coloured scrim fades in behind the bar from 8 dp of scroll, complete after 44 dp, fading out
 * towards its bottom edge; in Datar the bar is the page colour. The page's first group leaves the bar's room.
 */
@Composable
fun SettingsPageScaffold(title: String, onBack: () -> Unit, onBackLong: (() -> Unit)?, content: @Composable () -> Unit) {
    val first = remember { FirstSection() }
    SettingsFrame(title, onBack, onBackLong, padContent = { !first.claimed }) { top ->
        CompositionLocalProvider(LocalFirstSection provides first, LocalSettingsTop provides top) { content() }
    }
}

/**
 * The frame of the hub and of every settings page: [content] fills the whole page (it gets the bar's room to leave at its
 * top; [padContent] true = the frame leaves it instead) and the bar with its scrim is drawn over it. The scroll is
 * followed through nested scrolling, so any scrolling content works.
 */
@Composable
internal fun SettingsFrame(
    title: String,
    onBack: () -> Unit,
    onBackLong: (() -> Unit)?,
    padContent: () -> Boolean = { false },
    content: @Composable (top: androidx.compose.ui.unit.Dp) -> Unit,
) {
    val c = Au.colors
    val glass = Au.look.glass
    val top = androidx.compose.foundation.layout.WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 64.dp
    val scrolled = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val follow =
        remember {
            object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
                override fun onPostScroll(
                    consumed: androidx.compose.ui.geometry.Offset,
                    available: androidx.compose.ui.geometry.Offset,
                    source: androidx.compose.ui.input.nestedscroll.NestedScrollSource,
                ): androidx.compose.ui.geometry.Offset {
                    scrolled.floatValue = (scrolled.floatValue - consumed.y).coerceAtLeast(0f)
                    return androidx.compose.ui.geometry.Offset.Zero
                }
            }
        }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .nestedScroll(follow)
                // read while laying out (after the content has composed and claimed the room), not while composing
                .layout { m, cons ->
                    val pad = if (padContent()) top.roundToPx() else 0
                    val p = m.measure(cons.copy(minHeight = (cons.minHeight - pad).coerceAtLeast(0), maxHeight = (cons.maxHeight - pad).coerceAtLeast(0)))
                    layout(p.width, p.height + pad) { p.place(0, pad) }
                },
        ) { content(top) }
        val page = c.background
        Box(
            Modifier
                .fillMaxWidth()
                .height(top)
                .drawWithCache {
                    val scrim = androidx.compose.ui.graphics.Brush.verticalGradient(0f to page.copy(alpha = 0.86f), 0.65f to page.copy(alpha = 0.58f), 1f to page.copy(alpha = 0f))
                    onDrawBehind {
                        if (!glass) {
                            drawRect(page)
                        } else {
                            val a = ((scrolled.floatValue - 8.dp.toPx()) / 44.dp.toPx()).coerceIn(0f, 1f)
                            if (a > 0f) drawRect(scrim, alpha = a)
                        }
                    }
                },
        )
        InlineTopBar(title, onBack = onBack, onBackLong = onBackLong)
    }
}

/** The title with every query word in bold. */
private fun highlightWords(title: String, query: String): AnnotatedString {
    val words = SettingsIndex.normalize(query).split(' ').filter { it.isNotBlank() }
    val norm = SettingsIndex.normalize(title)
    // normalising keeps the length when only accents and punctuation change, so offsets map back to the title
    if (norm.length != title.length) return AnnotatedString(title)
    return buildAnnotatedString {
        append(title)
        for (w in words) {
            var from = 0
            while (true) {
                val i = norm.indexOf(w, from)
                if (i < 0) break
                addStyle(SpanStyle(fontWeight = FontWeight.Bold), i, i + w.length)
                from = i + w.length
            }
        }
    }
}
