package com.auvalys.music.feature.you

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.ui.components.AuSwitch
import com.auvalys.music.ui.components.BarAction
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.specClick
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.common.PageTopBar
import com.auvalys.music.ui.screens.common.YtIcons
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.screens.common.say
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuMenuSheet
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The one status line of the banner and the card (spec 2.4). */
@Composable
internal fun streakLine(s: StreakState): String =
    when {
        s.mode == StreakMode.RECOVERABLE ->
            stringResource(R.string.you_streak_recover, (s.todayMs / 60_000).toInt().coerceAtMost(10))
        s.endedNoRecovery -> stringResource(R.string.you_streak_no_recovery)
        s.recoveredToday -> stringResource(R.string.you_streak_recovered)
        s.mode == StreakMode.NONE -> stringResource(R.string.you_streak_start)
        s.mode == StreakMode.WAITING -> stringResource(R.string.you_streak_resting)
        else -> stringResource(Flames.NAMES[s.level])
    }

/**
 * The streak progress bar (spec 2.4, 15.2): full width, 8 dp, radius 4, track ink 10 %, the fill a horizontal gradient
 * from the tier's tip to its accent colour (text3 when not lit), at least 3 %.
 */
@Composable
internal fun StreakBar(fraction: Float, tier: FlameTier?, modifier: Modifier = Modifier) {
    val c = Au.colors
    Box(modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(c.text.copy(alpha = 0.10f))) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction.coerceIn(0.03f, 1f))
                .clip(RoundedCornerShape(4.dp))
                .background(if (tier != null) Brush.horizontalGradient(listOf(tier.tip, tier.accent)) else Brush.horizontalGradient(listOf(c.faint, c.faint))),
        )
    }
}

/**
 * The listening-streak card of Beranda and Kamu (spec 2.4, 11.2): 20 dp sides and 4 dp above/below, a surface1 card with
 * 16 dp corners, 12 x 8 dp inside; the flame 52 x 60, 10 dp, the day count (Section, ink when lit, text2 otherwise) with
 * "hari berturut-turut" (Button text2, 3 dp up), the status (Caption text2, 2 lines), and while recoverable the bar.
 * Draws nothing when there was never a listening day or "Streak di Beranda" is off. Tap opens Statistik; press 0.98.
 */
@Composable
fun StreakBanner(scope: ScreenScope, modifier: Modifier = Modifier) {
    LaunchedEffect(Unit) { Streak.start(scope.graph) }
    val state by Streak.state.collectAsState()
    val show by scope.graph.prefs.state(YouPrefs.StreakOnHome)
    val s = state ?: return
    if (!s.hasAnyDay || !show) return
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(c.surface)
            .specClick(interactions, scale = 0.98f) { scope.open(Route.Feature(YtScreens.STATS)) }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpecFlame(tierOf(s), s.lit, Modifier.size(52.dp, 60.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${s.count}", style = Ts.section.copy(fontWeight = FontWeight.Bold), color = if (s.lit) c.text else c.muted)
                Text(plural(R.plurals.you_days_in_row, s.count), style = Ts.button, color = c.muted, modifier = Modifier.padding(bottom = 3.dp))
            }
            Text(streakLine(s), style = Ts.caption, color = c.muted, maxLines = 2)
            if (s.mode == StreakMode.RECOVERABLE) {
                Spacer(Modifier.height(4.dp))
                StreakBar(s.todayMs.toFloat() / Streak.RECOVERY_MS, null)
            }
        }
    }
}

/**
 * The full streak card of Statistik (spec 15.2): 16 dp sides and 8 dp above/below, surface1, radius 16, 18 x 16 dp
 * inside, children 14 dp apart: the flame 112 x 128 with the tier name, the counting day count (Display Bold) and
 * "hari berturut-turut", the share and "Semua api" buttons stacked at the right; the status; the next goal with its
 * bar; the three numbers in one strip; "Streak di Beranda" with its switch.
 */
@Composable
internal fun StreakCard(scope: ScreenScope, s: StreakState) {
    val context = LocalContext.current
    val ui = rememberCoroutineScope()
    val c = Au.colors
    var gallery by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(16.dp)).background(c.surface).padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SpecFlame(tierOf(s), s.lit, Modifier.size(112.dp, 128.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(Flames.NAMES[s.level]), style = Ts.chip, color = c.muted)
                CountUp(s.count, if (s.lit) c.text else c.muted)
                Text(plural(R.plurals.you_days_in_row, s.count), style = Ts.rowTitleSmall, color = c.muted)
            }
            Column {
                BarAction(YtIcons.Share, stringResource(R.string.you_share_streak), enabled = s.count > 0, tint = c.text) {
                    ui.launch { if (!Posters.shareStreak(context, s)) context.say(R.string.you_share_failed) }
                }
                BarAction(AuIcons.Info, stringResource(R.string.you_flame_gallery), tint = c.text) { gallery = true }
            }
        }
        when {
            s.mode == StreakMode.RECOVERABLE -> {
                val minutes = (s.todayMs / 60_000).toInt().coerceAtMost(10)
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceHigh).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.you_streak_recover_short), style = Ts.secondary, color = c.text)
                    StreakBar(s.todayMs.toFloat() / Streak.RECOVERY_MS, null)
                    Text(stringResource(R.string.you_streak_minutes, minutes), style = Ts.chip, color = c.muted)
                }
            }
            s.lit && !s.recoveredToday -> {}
            else -> Text(streakLine(s), style = Ts.secondary.copy(fontWeight = if (s.lit) FontWeight.SemiBold else FontWeight.Normal), color = if (s.lit) c.text else c.muted)
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val next = s.nextLevel
            Text(if (next == null) stringResource(R.string.you_streak_all) else Posters.nextLine(context, s), style = Ts.button, color = c.text)
            val from = Flames.DAYS[s.level]
            val to = next?.let { Flames.DAYS[it] } ?: from
            StreakBar(if (next == null) 1f else (s.count - from).toFloat() / (to - from).coerceAtLeast(1), FlameTiers[s.level])
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.text.copy(alpha = 0.05f)).padding(vertical = 10.dp)) {
            StatCell(Modifier.weight(1f), "${s.longest}", stringResource(R.string.you_longest))
            StatCell(Modifier.weight(1f), "${s.totalDays}", stringResource(R.string.you_total_days))
            StatCell(Modifier.weight(1f), "${s.recoveriesLeft}/${Streak.MAX_PER_MONTH}", stringResource(R.string.you_recoveries))
        }
        val prefs = scope.graph.prefs
        val onHome by prefs.state(YouPrefs.StreakOnHome)
        // measured on the old card: the switch row sits 7 dp lower and leaves 8 dp more under it
        Row(Modifier.fillMaxWidth().padding(top = 7.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.you_streak_on_home), style = Ts.secondary, color = c.text, modifier = Modifier.weight(1f))
            AuSwitch(onHome, { prefs.put(YouPrefs.StreakOnHome, it) })
        }
    }
    if (gallery) FlameGallerySheet(s) { gallery = false }
}

/** The day count counting up from 0 over 900 ms when the card appears (spec 15.2): Display 34/38 Bold. */
@Composable
private fun CountUp(target: Int, color: Color) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(target) { shown.animateTo(target.toFloat(), tween(900)) }
    Text("${shown.value.toInt()}", style = Ts.display.copy(fontWeight = FontWeight.Bold), color = color, maxLines = 1)
}

@Composable
private fun StatCell(modifier: Modifier, value: String, label: String) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        // a 20 sp line for the number: the old strip set its label 3 px closer
        Text(value, style = Ts.rowTitle.copy(fontWeight = FontWeight.Bold, lineHeight = 20.sp), color = Au.colors.text, maxLines = 1)
        Text(label, style = Ts.navLabel, color = Au.colors.muted, maxLines = 1)
    }
}

/** The tiers the gallery shows: from "Percikan" (1 day) up, like the old app (no tile for the unlit level). */
private val GalleryLevels = (1 until Flames.DAYS.size).toList()

/** The gallery's rows: two tiers each. */
private val GalleryRows = GalleryLevels.chunked(2)

/** About how long the sheet takes to settle: only then the current tier's flame starts to move. */
private const val GALLERY_SETTLE_MS = 450L

/**
 * The flame gallery sheet "Gaya api" (spec 15.3): the title, a subtitle, then tiles two per row 12 dp apart: radius 24,
 * surface2, a 2 dp ink ring on the current tier; the lit flame 104 x 118, the tier name, "N hari" and a small line
 * "Kamu di sini" / "Terbuka" / "Tinggal N lagi". A lazy list, so only the rows on screen are made; every flame is a
 * still picture drawn once, except the current tier's, which starts moving once the sheet has settled.
 */
@Composable
internal fun FlameGallerySheet(s: StreakState?, onDismiss: () -> Unit) {
    val c = Au.colors
    val clock = rememberFlameClock()
    var live by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(GALLERY_SETTLE_MS)
        live = true
    }
    // the old "Gaya api" sheet opened at full height
    AuMenuSheet(onDismiss = onDismiss, scrollable = false, fullHeight = true) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "title") { Text(stringResource(R.string.you_flame_styles), style = Ts.section, color = c.text) }
            item(key = "sub") { Text(stringResource(R.string.you_flame_styles_sub), style = Ts.secondary, color = c.muted) }
            items(GalleryRows, key = { it.first() }) { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { level -> FlameTile(level, s, clock, live, Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun FlameTile(level: Int, s: StreakState?, clock: FlameClock, live: Boolean, modifier: Modifier) {
    val c = Au.colors
    val days = Flames.DAYS[level]
    val count = s?.count ?: 0
    val here = s != null && s.level == level
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.clip(shape).background(c.surfaceHigh).then(if (here) Modifier.border(2.dp, c.text, shape) else Modifier).padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        SpecFlame(FlameTiers[level], lit = true, modifier = Modifier.size(104.dp, 118.dp), clock = clock, still = !(here && live))
        Text(stringResource(Flames.NAMES[level]), style = Ts.rowTitleSmall, color = c.text, maxLines = 1)
        Text(plural(R.plurals.you_n_days, days, days), style = Ts.chip, color = c.muted)
        val (text, ink) =
            when {
                here -> stringResource(R.string.you_here) to true
                count >= days -> stringResource(R.string.you_unlocked) to true
                else -> plural(R.plurals.you_to_go, days - count, days - count) to false
            }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (ink) AuIcons.Check else AuIcons.Lock, null, tint = if (ink) c.text else c.muted, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text(text, style = if (ink) Ts.navLabel else Ts.navLabel.copy(fontWeight = FontWeight.Normal), color = if (ink) c.text else c.muted, maxLines = 1)
        }
    }
}

/** The flame gallery as a page (kept for links to it): the same tiles in a list under the page bar. */
@Composable
internal fun FlameGallery(scope: ScreenScope) {
    LaunchedEffect(Unit) { Streak.start(scope.graph) }
    val state by Streak.state.collectAsState()
    val clock = rememberFlameClock()
    var live by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(GALLERY_SETTLE_MS)
        live = true
    }
    Column(Modifier.background(Au.colors.background)) {
        PageTopBar(stringResource(R.string.you_flame_styles), scope.back)
        LazyColumn(contentPadding = scope.bottomPadding) {
            items(GalleryRows, key = { it.first() }) { pair ->
                Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { level -> FlameTile(level, state, clock, live, Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
