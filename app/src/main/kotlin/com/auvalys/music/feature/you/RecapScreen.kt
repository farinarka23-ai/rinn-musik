package com.auvalys.music.feature.you

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.explore.ContentPrefs
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.InkTextButton
import com.auvalys.music.ui.components.PushedTopBar
import com.auvalys.music.ui.components.SpecCover
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.controlGlass
import com.auvalys.music.ui.components.pagePadding
import com.auvalys.music.ui.components.pushedScrim
import com.auvalys.music.ui.components.scrolledPx
import com.auvalys.music.ui.components.specClick
import com.auvalys.music.ui.components.springPress
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.common.EmptyMessage
import com.auvalys.music.ui.screens.common.YtIcons
import com.auvalys.music.ui.screens.common.say
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.time.LocalDate

/** A recap period: the chip [label], the hero [title] ("2026", "30 hari terakhir"), start and end (ms), its [kind] and [year]. */
internal class RecapPeriod(val key: String, val label: String, val title: String, val from: Long, val to: Long, val kind: PeriodKind = PeriodKind.ALL, val year: Int = 0)

/** The recap the story shows (kept for the story's route). */
internal object RecapHolder {
    @Volatile var label: String = ""
    @Volatile var v6: RecapV6? = null
}

@Composable
private fun recapPeriods(scope: ScreenScope): List<RecapPeriod> {
    val years by produceState(emptyList<Int>()) { value = withContext(Dispatchers.IO) { runCatching { scope.graph.db.ytYou().playYears() }.getOrDefault(emptyList()) } }
    val thisYear = LocalDate.now().year
    val now = System.currentTimeMillis()
    val y = stringResource(R.string.you_recap_this_year)
    val d30 = stringResource(R.string.you_recap_30_days)
    val all = stringResource(R.string.you_recap_all_time)
    return remember(years, y) {
        listOf(
            RecapPeriod("year", y, thisYear.toString(), Days.startOf(LocalDate.of(thisYear, 1, 1)), Long.MAX_VALUE, PeriodKind.YEAR, thisYear),
            RecapPeriod("30", d30, d30, now - 30L * 86_400_000, Long.MAX_VALUE, PeriodKind.DAYS30),
            RecapPeriod("all", all, all, 0L, Long.MAX_VALUE, PeriodKind.ALL),
        ) + years.filter { it < thisYear }.sortedDescending().map { yr -> RecapPeriod("y$yr", yr.toString(), yr.toString(), Days.startOf(LocalDate.of(yr, 1, 1)), Days.startOf(LocalDate.of(yr + 1, 1, 1)), PeriodKind.YEAR, yr) }
    }
}

/** The old recap's texts have no extra line height (font metrics only): same sizes, slightly tighter lines. */
private fun TextStyle.natural(): TextStyle = copy(lineHeight = TextUnit.Unspecified)

/**
 * The recap page (spec 14.1, v6 b58), top to bottom: the period chips; the hero card in the recap's first bright
 * (RECAP KAMU and the name, the photo on a disc, the minutes as the page's one big number, the counts and "Tonton
 * Recap"); the genre and character cards; "Putar Recap"; the highlights; then the top songs, artists and albums as
 * ledger rows. The last loaded recap stays while another period loads (no spinner between
 * chips); the minutes count to the new value and the sections fade in.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RecapScreen(scope: ScreenScope) {
    val graph = scope.graph
    val context = LocalContext.current
    val ui = rememberCoroutineScope()
    val periods = recapPeriods(scope)
    var key by rememberSaveable { mutableStateOf("year") }
    val period = periods.firstOrNull { it.key == key } ?: periods.first()
    val hideVideo by graph.prefs.state(ContentPrefs.HideVideoSongs)
    var story by rememberSaveable { mutableStateOf(false) }
    var data by remember { mutableStateOf<Rankings?>(null) }
    var loadedKey by remember { mutableStateOf<String?>(null) }
    var extra by remember { mutableStateOf(RecapExtra.EMPTY) }
    var genres by remember { mutableStateOf(RecapGenreResult.NONE) }
    var family by remember { mutableStateOf(RecapFamily.GRAPHITE) }
    val sample = LocalRecapSample.current
    LaunchedEffect(period.key, period.from, period.to, hideVideo) {
        if (sample != null) {
            val (sr, se, sg) = sample(period)
            family = runCatching { RecapPoster.familyOf(context, sr) }.getOrDefault(RecapFamily.GRAPHITE)
            extra = se
            genres = sg
            data = sr
            loadedKey = period.key
            return@LaunchedEffect
        }
        val ranked = runCatching { Ranker.load(graph, period.from, period.to, hideVideo, youtubeArtistsOnly = false) }.getOrDefault(Rankings.EMPTY)
        // the figures read the same plays; they arrive with the lists (and the cover's colours) so the hero changes once
        extra = if (ranked.isEmpty) RecapExtra.EMPTY else RecapData.load(graph, context, period, ranked)
        family = if (ranked.isEmpty) RecapFamily.GRAPHITE else runCatching { RecapPoster.familyOf(context, ranked) }.getOrDefault(RecapFamily.GRAPHITE)
        genres = RecapGenreResult.NONE
        data = ranked
        loadedKey = period.key
        // the genres may need the network (FEATURES 11.6): they follow when known, the page and story update
        if (!ranked.isEmpty) genres = RecapGenreSource.genres(graph, context, ranked)
    }
    var sharing by remember { mutableStateOf(false) }
    var allSongs by remember { mutableStateOf(false) }
    LaunchedEffect(data) { data?.artists?.mapNotNull { it.id }?.takeIf { it.isNotEmpty() }?.let { ids -> launch(Dispatchers.IO) { runCatching { StatsCleanup.artists(graph, ids) } } } }
    val current = scope.player.current?.mediaId
    val glass = Au.look.glass
    val c = Au.colors
    val list = rememberLazyListState()
    val density = LocalDensity.current.density
    val r = data
    val title = stringResource(R.string.you_your_recap_label, period.title)
    val tiles = highlightsOf(extra.facts)
    val who = rememberRecapIdentity()
    val v6 = remember(r, extra, period.title, who, family, genres) { r?.takeIf { !it.isEmpty }?.let { RecapV6.of(it, extra, period.title, who, family, genres) } }
    val watch: () -> Unit = {
        if (v6 != null) {
            RecapHolder.label = title
            RecapHolder.v6 = v6
            story = true
        }
    }
    Box(Modifier.fillMaxSize().background(c.background)) {
        LazyColumn(state = list, contentPadding = pagePadding(scope.bottomPadding, extraTop = 0.dp)) {
            // 1. period chips: ink-filled when chosen, glass otherwise
            item(key = "periods") {
                Row(Modifier.fillMaxWidth().appear(0).horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    periods.forEach { p ->
                        PeriodChip(p.label, p.key == period.key) {
                            if (key != p.key) {
                                key = p.key
                                allSongs = false
                            }
                        }
                    }
                }
            }
            // 2. the hero card (v6): whose recap, the minutes, the way into the story; then the genre and the character
            item(key = "hero") {
                val minutes = (r?.totalMs ?: 0L) / 60_000
                val full = r?.takeIf { !it.isEmpty }
                RecapHero(
                    period = period.title,
                    who = who,
                    palette = v6?.palette ?: RecapPalette.of(family),
                    minutes = minutes,
                    counts = full?.let { listOf(plural(R.plurals.you_n_songs, it.songCount, it.songCount), plural(R.plurals.you_n_artists, it.artistCount, it.artistCount)) },
                    facts = extra.facts.takeIf { full != null },
                    onWatch = if (v6 != null) watch else null,
                    modifier = Modifier.appear(40),
                )
            }
            if (v6 != null) item(key = "pair") { RecapPair(v6, Modifier.animateItem().appear(60), onClick = watch) }
            when {
                r == null -> item(key = "loading") { Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { BrandLoader() } }
                r.isEmpty -> item(key = "empty") {
                    Column(Modifier.fillMaxWidth().animateItem().appear(0), horizontalAlignment = Alignment.CenterHorizontally) {
                        EmptyMessage(stringResource(R.string.you_recap_empty))
                        // an empty period points to all of the history
                        if (period.key != "all" && loadedKey == period.key) InkTextButton(stringResource(R.string.you_recap_see_all), { key = "all" })
                    }
                }
                else -> {
                    // 3. the play button
                    item(key = "actions") {
                        val tracks = r.songs.take(25).map { it.track }
                        val inRecap = current != null && tracks.any { it.videoId == current }
                        val playing = inRecap && scope.player.isPlaying
                        Column(Modifier.fillMaxWidth().animateItem().appear(80).padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {

                            val press = remember { MutableInteractionSource() }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .springPress(press, 0.97f)
                                    .then(if (glass) Modifier.controlGlass(AuShape.Pill) else Modifier.border(1.dp, c.faint, AuShape.Pill))
                                    .clip(AuShape.Pill)
                                    .clickable(press, ripple(color = c.text)) { if (inRecap) scope.player.toggle() else scope.player.playList(tracks, 0) },
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(if (playing) AuIcons.Pause else AuIcons.Play, null, tint = c.text, modifier = Modifier.size(22.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    stringResource(if (playing) R.string.you_pause_recap else if (inRecap) R.string.you_resume_recap else R.string.you_play_recap),
                                    style = Ts.button.copy(fontWeight = FontWeight.Bold).natural(),
                                    color = c.text,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    // 4. the highlights only the plays tell: busiest month, favourite hour, longest run, mood
                    if (tiles.isNotEmpty()) item(key = "highlights") { Highlights(tiles, Modifier.animateItem().appear(100)) }
                    // 5. the ledgers
                    val tracks = r.songs.take(25).map { it.track }
                    item(key = "songs") {
                        RankSection(stringResource(R.string.you_top_songs), Modifier.animateItem().appear(120)) {
                            r.songs.take(if (allSongs) 25 else 10).forEachIndexed { i, s ->
                                RankRow(i + 1, s.song.thumbnailUrl, false, s.song.title, s.song.artistNames, minutesText(s.ms), onLong = { ItemMenus.open(s.track) }) { scope.player.playList(tracks, i) }
                            }
                            if (r.songs.size > 10) {
                                Row(Modifier.fillMaxWidth().clickable { allSongs = !allSongs }.padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(if (allSongs) R.string.spec_show_less else R.string.spec_show_more), style = Ts.button.natural(), color = c.text)
                                    Icon(if (allSongs) AuIcons.ChevronUp else AuIcons.ChevronDown, null, tint = c.text, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                    if (r.artists.isNotEmpty()) {
                        item(key = "artists") {
                            RankSection(stringResource(R.string.you_top_artists), Modifier.animateItem().appear(160)) {
                                r.artists.take(10).forEachIndexed { i, a ->
                                    RankRow(i + 1, a.thumbnailUrl, true, a.name, plural(R.plurals.you_n_plays, a.plays, a.plays), minutesText(a.ms)) { a.id?.let { scope.open(Route.Artist(it)) } }
                                }
                            }
                        }
                    }
                    if (r.albums.isNotEmpty()) {
                        item(key = "albums") {
                            RankSection(stringResource(R.string.you_top_albums), Modifier.animateItem().appear(200)) {
                                r.albums.take(10).forEach { a -> RankRow(null, a.thumbnailUrl, false, a.title, a.artistNames, minutesText(a.ms)) { scope.open(Route.Album(a.id)) } }
                            }
                        }
                    }
                    item(key = "end") { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
        PushedTopBar(stringResource(R.string.you_recap), onBack = scope.back, scrim = { pushedScrim(scrolledPx(list), density) }) {
            // the 40 dp share circle (glass in Kaca, a ring in Datar); a small loader while the picture is made
            val press = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .padding(end = 8.dp)
                    .size(40.dp)
                    .springPress(press, 0.92f)
                    .then(if (glass) Modifier.controlGlass(CircleShape) else Modifier.border(1.dp, c.line, CircleShape))
                    .clip(CircleShape)
                    .clickable(press, ripple(color = c.text), enabled = !sharing && v6 != null) {
                        val vv = v6 ?: return@clickable
                        sharing = true
                        ui.launch {
                            Posters.shareRecap(context, vv)
                            sharing = false
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (sharing) BrandLoader(size = 18.dp) else Icon(YtIcons.Share, stringResource(R.string.you_share_title), tint = c.text, modifier = Modifier.size(20.dp))
            }
        }
    }
    if (story) {
        val shown = RecapHolder.v6
        if (shown != null) RecapStoryDialog(shown, RecapHolder.label) { story = false } else story = false
    }
}

/** "48 mnt" with grouped digits. */
@Composable
private fun minutesText(ms: Long): String = stringResource(R.string.you_recap_minutes_value, NumberFormat.getIntegerInstance().format(ms / 60_000))

private val AppearSaver = Saver<Animatable<Float, AnimationVector1D>, Float>({ it.value }, { Animatable(it) })

/** Fades and lifts an element in once, [delayMs] after the page first appears (not again after scrolling back). */
@Composable
private fun Modifier.appear(delayMs: Int): Modifier {
    val a = rememberSaveable(saver = AppearSaver) { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (a.value < 1f) {
            delay(delayMs.toLong())
            a.animateTo(1f, tween(420, easing = RecapSettle))
        }
    }
    return graphicsLayer {
        alpha = a.value
        translationY = (1f - a.value) * 14.dp.toPx()
    }
}

/**
 * The hero card (spec 14.1, v6, b58): 16 dp sides, radius 24, flat in the recap's first bright, 20 dp inside.
 * RECAP KAMU · 2026 in tracked capitals over the user's name (Bricolage, shrinking and wrapping, never cut; without a
 * name the period) beside the photo on a disc of the second bright; the minutes as the page's one big number with
 * MENIT DIDENGARKAN, the busiest month (or the favourite hour) and the counts; then "Tonton Recap" as a black pill.
 * The colours fade to the new period's in 420 ms.
 */
@Composable
private fun RecapHero(period: String, who: RecapIdentity, palette: RecapPalette, minutes: Long, counts: List<String>?, facts: RecapFacts?, onWatch: (() -> Unit)?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val fill by animateColorAsState(Color(palette.bright(0)), tween(420), label = "heroFill")
    val disc by animateColorAsState(Color(palette.bright(1)), tween(420), label = "heroDisc")
    val on by animateColorAsState(Color(palette.on(palette.bright(0))), tween(420), label = "heroOn")
    val black = Color(palette.black)
    val white = Color(palette.white)
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(shape)
            .drawBehind { drawRect(fill) }
            .padding(20.dp)
            .animateContentSize(tween(260)),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = 4.dp)) {
                Text((stringResource(R.string.you_recap_kicker) + " · " + period).uppercase(java.util.Locale.getDefault()), style = RecapDisplay.label(), color = on)
                Spacer(Modifier.height(8.dp))
                FitTitle(who.name ?: period, RecapDisplay.style(44), on, maxSp = 44, minSp = 24, lines = 3)
            }
            Spacer(Modifier.width(14.dp))
            Box(Modifier.size(92.dp).clip(CircleShape).drawBehind { drawRect(disc) }, contentAlignment = Alignment.Center) {
                Portrait(who, 70.dp, white, black)
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            BigNumber(minutes, on, 84, Modifier.weight(1f, fill = false), delayMs = 120)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.you_minutes_listened).uppercase(java.util.Locale.getDefault()), style = RecapDisplay.label(12, 0.1f), color = on, modifier = Modifier.padding(bottom = 10.dp))
        }
        val peak = remember(facts, context) { facts?.let { RecapData.note(context, it) }.orEmpty() }
        if (peak.isNotEmpty()) Text(peak, style = RecapType.body(14), color = on.copy(alpha = 0.88f))
        if (counts != null) RecapCounts(counts, RecapType.body(14, FontWeight.Bold), on.copy(alpha = 0.88f))
        if (onWatch != null) {
            Spacer(Modifier.height(18.dp))
            val press = remember { MutableInteractionSource() }
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .springPress(press, 0.97f)
                    .clip(AuShape.Pill)
                    .background(black)
                    .clickable(press, ripple(color = white), onClick = onWatch),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AuIcons.Play, null, tint = white, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.you_watch_recap), style = RecapType.body(16, FontWeight.ExtraBold), color = white, maxLines = 1)
            }
        }
    }
}

/**
 * The genre and the character under the hero (spec 14.1, b58): two cards 8 dp apart, 16 dp sides, radius 24, 168 dp
 * tall: the top genre on the second bright (label, the name as large as fits, the share) and "Karakter kamu" on black
 * (label, the emblem cut into a disc of the third bright, the name). The character takes the whole row while the genre
 * is unknown. Either opens the story.
 */
@Composable
private fun RecapPair(v: RecapV6, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val context = LocalContext.current
    val p = v.palette
    val shape = RoundedCornerShape(24.dp)
    val lead = v.genres.top.firstOrNull()
    // the cards grow with the system font size (their texts do)
    val tall = 176.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(tall), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (lead != null) {
            val fill = p.bright(1)
            val on = Color(p.on(fill))
            Column(Modifier.weight(1f).fillMaxHeight().clip(shape).background(Color(fill)).clickable(onClick = onClick).padding(16.dp)) {
                Text(stringResource(R.string.recap6_genre_kicker).uppercase(java.util.Locale.getDefault()), style = RecapDisplay.label(11), color = on, maxLines = 2)
                Spacer(Modifier.weight(1f))
                FitTitle(RecapPersonaText.genre(context, lead.genre), RecapDisplay.style(40), on, maxSp = 40, minSp = 20, lines = 2)
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.recap6_genre_share, lead.percent), style = RecapType.body(13, FontWeight.Bold), color = on, maxLines = 2)
            }
        }
        val c = v.persona.character
        val disc = p.bright(2)
        val white = Color(p.white)
        // a hairline keeps the black card apart from a dark page
        Column(Modifier.weight(1f).fillMaxHeight().clip(shape).background(Color(p.black)).border(1.dp, Au.colors.line, shape).clickable(onClick = onClick).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.recap6_character_kicker).uppercase(java.util.Locale.getDefault()), style = RecapDisplay.label(11), color = white, maxLines = 2, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.weight(1f))
            val colors = remember(disc) { EmblemColors(Color(disc), Color(p.on(disc)), Color(p.on(disc)), Color(disc)) }
            Canvas(Modifier.size(70.dp)) { with(RecapEmblem) { drawEmblem(c, colors, Offset.Zero, size.minDimension) } }
            Spacer(Modifier.height(8.dp))
            FitTitle(RecapPersonaText.name(context, c), RecapDisplay.style(22), white, maxSp = 22, minSp = 14, lines = 2, align = TextAlign.Center)
        }
    }
}

/** One highlight tile: a label and a value. */
private class Highlight(val label: Int, val value: String)

/** The highlights the period's figures have (busiest month or day, favourite hour, longest run of days, mood). */
@Composable
private fun highlightsOf(f: RecapFacts): List<Highlight> {
    val context = LocalContext.current
    return remember(f, context) {
        buildList {
            if (f.hasBars) add(Highlight(RecapData.busiestKicker(f), RecapData.peakName(context, f)))
            if (f.peakHour >= 0 && f.days > 0) add(Highlight(R.string.recap_favourite_hour, RecapData.hour(context, f.peakHour)))
            if (f.longestStreak >= 2) add(Highlight(R.string.recap_longest_streak, context.resources.getQuantityString(R.plurals.you_n_days, f.longestStreak, f.longestStreak)))
            if (f.mood >= 0) add(Highlight(R.string.recap_mood, RecapData.moodName(context, f.mood)))
        }
    }
}

/**
 * "Sorotan" (spec 14.1, b56): the section title, then the tiles two to a row (8 dp apart, 16 dp sides): radius 20, 14 x
 * 12 dp inside; in Kaca a surface1 card, in Datar a 1 dp line ring; the label (Caption text2, 1 line) over the value
 * (RowTitle Bold ink, 1 line). An odd last tile takes the whole row.
 */
@Composable
private fun Highlights(tiles: List<Highlight>, modifier: Modifier = Modifier) {
    val c = Au.colors
    val glass = Au.look.glass
    Column(modifier.fillMaxWidth().padding(top = 18.dp)) {
        Text(stringResource(R.string.recap_highlights), style = Ts.section.natural(), color = c.text, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            tiles.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { t ->
                        val shape = RoundedCornerShape(20.dp)
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(shape)
                                .then(if (glass) Modifier.background(c.surface) else Modifier.border(1.dp, c.line, shape))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            Text(stringResource(t.label), style = Ts.caption.natural(), color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(2.dp))
                            // the value shrinks and wraps between words, never cut ("Bersemangat", b57)
                            FitTitle(t.value, Ts.rowTitle.copy(fontWeight = FontWeight.Bold), c.text, maxSp = Ts.rowTitle.fontSize.value.toInt(), minSp = 12, lines = 2)
                        }
                    }
                }
            }
        }
    }
}

/** A period chip (spec 14.1): 16 x 9 dp around the label, fully round, Button 15; ink-filled Bold when chosen, glass otherwise. */
@Composable
private fun PeriodChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = Au.colors
    val glass = Au.look.glass
    val pill = AuShape.Pill
    val interactions = remember { MutableInteractionSource() }
    val fill by animateColorAsState(if (selected) c.text else c.text.copy(alpha = 0f), tween(200), label = "chipFill")
    val ink by animateColorAsState(if (selected) c.background else c.text, tween(200), label = "chipInk")
    Box(
        Modifier
            .springPress(interactions, 0.95f)
            .then(
                when {
                    selected -> Modifier
                    glass -> Modifier.controlGlass(pill)
                    else -> Modifier.border(1.dp, c.line, pill)
                },
            )
            .clip(pill)
            .background(fill)
            .clickable(interactions, null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Ts.button.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium).natural(), color = ink, maxLines = 1) }
}

/** A titled ranked section (spec 14.1): 18 dp above, Section title at 20 x 6 dp, the rows in a surface1 card (Kaca). */
@Composable
private fun RankSection(title: String, modifier: Modifier = Modifier, rows: @Composable () -> Unit) {
    val glass = Au.look.glass
    Column(modifier.fillMaxWidth().padding(top = 18.dp)) {
        Text(title, style = Ts.section.natural(), color = Au.colors.text, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        Column(Modifier.fillMaxWidth().then(if (glass) Modifier.padding(horizontal = 12.dp).clip(RoundedCornerShape(24.dp)).background(Au.colors.surface).padding(vertical = 6.dp) else Modifier).animateContentSize(tween(300))) { rows() }
    }
}

/**
 * A ledger row (spec 14.1): 16 x 8 dp; the rank in a 32 dp column (tabular Bold; ranks 1 to 3 in ink, the rest
 * text2); the 52 dp cover (r10 Kaca / r6 Datar; artists round); 14 dp; title Body SemiBold and a second line in
 * Secondary text2; at the end the minutes in Caption (tabular) text2. Press 0.985 with the ink ripple.
 */
@Composable
private fun RankRow(rank: Int?, url: String?, round: Boolean, title: String, line: String, trailing: String?, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val c = Au.colors
    val press = remember { MutableInteractionSource() }
    Row(Modifier.fillMaxWidth().specClick(press, scale = 0.985f, onLongClick = onLong, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (rank != null) {
            Text(
                "$rank",
                style = Ts.rowTitle.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum").natural(),
                color = if (rank <= 3) c.text else c.muted.copy(alpha = 0.75f),
                maxLines = 1,
                modifier = Modifier.width(32.dp),
            )
        }
        val shape = if (round) CircleShape else RoundedCornerShape(if (Au.look.glass) 10.dp else 6.dp)
        Box(Modifier.size(52.dp).clip(shape).background(c.surfaceHigher)) { SpecCover(url, Modifier.matchParentSize(), shape = shape) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Ts.body.copy(fontWeight = FontWeight.SemiBold).natural(), color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (line.isNotEmpty()) Text(line, style = Ts.secondary.natural(), color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            Text(trailing, style = Ts.caption.natural(), color = c.muted, maxLines = 1)
        }
    }
}
