package com.auvalys.music.feature.you

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.feature.you.RecapEmblem.drawEmblem
import com.auvalys.music.ui.components.Artwork
import com.auvalys.music.ui.components.AuvalysMark
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.drawAuvalysMark
import com.auvalys.music.ui.components.springPress
import com.auvalys.music.ui.screens.common.YtIcons
import com.auvalys.music.ui.screens.common.thumbsOf
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.util.Locale

/**
 * Everything the recap v6 shows (b58): the rankings and the period's figures, the busiest day's song, the period's
 * title ("2026", "30 hari terakhir"), whose recap, the colours, the genres and the character.
 */
internal class RecapV6(
    val r: Rankings,
    val facts: RecapFacts,
    val period: String,
    val who: RecapIdentity,
    val palette: RecapPalette,
    val genres: RecapGenreResult,
    val persona: RecapPersona,
) {
    companion object {
        /** The recap of [r] with its [extra] figures, the cover's [family] and the [genres] known so far. */
        fun of(r: Rankings, extra: RecapExtra, period: String, who: RecapIdentity, family: RecapFamily, genres: RecapGenreResult): RecapV6 {
            val persona = RecapPersonaPicker.pick(PersonaInput(extra.facts, r.songCount, r.artistCount, r.songs.firstOrNull()?.plays ?: 0, genres.distinct))
            return RecapV6(r, extra.facts, period, who, RecapPalette.of(family), genres, persona)
        }
    }
}

/** The pages of the story (b58), in their order; each shows only when its data is there. */
internal enum class RecapPageKind { COVER, MINUTES, SONG, SONGS, ARTIST, ARTISTS, GENRE, HOURS, STREAK, MOOD, CHARACTER, OUTRO }

/** The pages [v] has: the cover, the minutes, the songs, the artists, the genre, the hours, the run of days, the mood, the character and the share page. */
internal fun pagesOf(v: RecapV6): List<RecapPageKind> =
    buildList {
        val f = v.facts
        add(RecapPageKind.COVER)
        add(RecapPageKind.MINUTES)
        if (v.r.songs.isNotEmpty()) add(RecapPageKind.SONG)
        if (v.r.songs.size >= 2) add(RecapPageKind.SONGS)
        if (v.r.artists.isNotEmpty()) add(RecapPageKind.ARTIST)
        if (v.r.artists.size >= 2) add(RecapPageKind.ARTISTS)
        if (v.genres.top.isNotEmpty()) add(RecapPageKind.GENRE)
        if (f.peakHour >= 0 && f.days >= 2) add(RecapPageKind.HOURS)
        if (f.longestStreak >= 2) add(RecapPageKind.STREAK)
        if (f.mood >= 0) add(RecapPageKind.MOOD)
        add(RecapPageKind.CHARACTER)
        add(RecapPageKind.OUTRO)
    }

/** The field of a page: one flat colour per page, the brights and black and white taking turns. */
internal fun fieldOf(p: RecapPalette, kind: RecapPageKind): Int =
    when (kind) {
        RecapPageKind.COVER, RecapPageKind.ARTIST, RecapPageKind.MOOD -> p.bright(0)
        RecapPageKind.GENRE, RecapPageKind.OUTRO -> p.bright(1)
        RecapPageKind.MINUTES, RecapPageKind.STREAK -> p.bright(2)
        RecapPageKind.SONG, RecapPageKind.ARTISTS, RecapPageKind.CHARACTER -> p.black
        RecapPageKind.SONGS, RecapPageKind.HOURS -> p.white
    }

private fun upper(s: String): String = s.uppercase(Locale.getDefault())

/** When a page's own content starts to arrive (after the field has mostly swept in). */
internal const val IN_V6 = 180

/** A 0..1 value that springs to 1 after [delayMs] (at 1 at once without smooth motion). */
@Composable
private fun rememberPop(delayMs: Int, damping: Float = 0.8f, stiffness: Float = 200f): Animatable<Float, AnimationVector1D> {
    val smooth = recapMotion()
    val a = remember { Animatable(if (smooth) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!smooth) return@LaunchedEffect
        delay(delayMs.toLong())
        a.animateTo(1f, spring(dampingRatio = damping, stiffness = stiffness))
    }
    return a
}

/** Scales and fades an element in with [pop] (from [from] of its size). */
private fun Modifier.popIn(pop: () -> Float, from: Float = 0.85f): Modifier =
    this.graphicsLayer {
        val v = pop()
        val s = from + (1f - from) * v
        scaleX = s
        scaleY = s
        alpha = v.coerceIn(0f, 1f)
    }

/** The number as large as fits one line of the width (from [maxSp] down to 40 sp), counting up. */
@Composable
internal fun BigNumber(value: Long, color: Color, maxSp: Int, modifier: Modifier = Modifier, delayMs: Int = 300, suffix: String = "") {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val max = constraints.maxWidth
        val final = remember(value, suffix) { NumberFormat.getIntegerInstance().format(value) + suffix }
        val style =
            remember(final, max) {
                var size = maxSp
                var s = RecapDisplay.style(size, lead = 0.84f)
                while (size > 40 && measurer.measure(final, s).size.width > max) {
                    size -= 6
                    s = RecapDisplay.style(size, lead = 0.84f)
                }
                s
            }
        val fmt = remember { NumberFormat.getIntegerInstance() }
        CountUp(value, style, color, delayMs = delayMs, durationMs = 1300, format = { fmt.format(it) + suffix })
    }
}

/** A hairline across the column in [color]. */
@Composable
private fun Rule(color: Color, modifier: Modifier = Modifier) {
    Spacer(modifier.fillMaxWidth().height(1.5.dp).background(color))
}

/** The label row over a page: [left] and [right] in tracked capitals, a hairline under them. */
@Composable
private fun LabelRow(left: String, right: String, color: Color, rule: Color = color.copy(alpha = 0.35f)) {
    Row(Modifier.fillMaxWidth().recapEnter(IN_V6 - 60, lift = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(upper(left), style = RecapDisplay.label(), color = color, maxLines = 2, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Text(upper(right), style = RecapDisplay.label(), color = color, maxLines = 1)
    }
    Spacer(Modifier.height(10.dp))
    Rule(rule)
}

/** The user's photo (the first letter without one; the Auvalys mark without a name) in a circle of [side]. */
@Composable
internal fun Portrait(who: RecapIdentity, side: Dp, back: Color, ink: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(side).clip(CircleShape).background(back), contentAlignment = Alignment.Center) {
        if (who.initial != null) {
            RecapAvatar(who, side, recapToneOf(back, ink))
        } else {
            Canvas(Modifier.matchParentSize()) { drawAuvalysMark(AuvalysMark.Look(ink), scale = size.height * 0.5f / AuvalysMark.BOX_H) }
        }
    }
}

/** A RecapTone for the shared avatar (its tile and letter colours) on [back] with [ink]. */
internal fun recapToneOf(back: Color, ink: Color): RecapTone {
    val b = argb(back)
    val i = argb(ink)
    return RecapTone(b, b, b, i, i, i, i, b, b)
}

private fun argb(c: Color): Int = (0xFF shl 24) or ((c.red * 255).toInt() shl 16) or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt()

/** A bar as long as [share] of the width, growing with [grow] after the rows above it ([index] of [count]). */
@Composable
private fun ShareBar(share: Float, color: Color, height: Dp, grow: () -> Float, index: Int, count: Int) {
    Spacer(
        Modifier.fillMaxWidth().height(height).drawWithCache {
            onDrawBehind {
                val k = ((grow() * (count + 1f) - index) / 2f).coerceIn(0f, 1f)
                drawRect(color, size = Size(size.width * share.coerceIn(0f, 1f) * k, size.height))
            }
        },
    )
}

/** Rows of a name, its share and a bar: [rows] as (name, percent), the [lead] row's bar in [leadColor]. */
@Composable
private fun ShareRows(rows: List<Pair<String, Int>>, lead: Int, ink: Color, leadColor: Color, barColor: Color, rule: Color, delayMs: Int) {
    if (rows.isEmpty()) return
    val grow = rememberDraw(delayMs + 60, 900)
    val top = rows.maxOf { it.second }.coerceAtLeast(1)
    Rule(rule)
    rows.forEachIndexed { i, (name, pct) ->
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).recapSlide(delayMs + i * 80)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = RecapDisplay.style(26), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                Text("$pct%", style = RecapDisplay.style(26), color = ink, maxLines = 1)
            }
            Spacer(Modifier.height(8.dp))
            ShareBar(pct.toFloat() / top, if (i == lead) leadColor else barColor, 8.dp, { grow.value }, i, rows.size)
        }
        Rule(rule)
    }
}

// ---- the pages ------------------------------------------------------------------------------------------------------

/**
 * One page's content on its field (the story draws the field and the chrome): [preview] is the share picture at half
 * size for the last page, [onShare] its button.
 */
@Composable
internal fun RecapPage(v: RecapV6, kind: RecapPageKind, preview: ImageBitmap?, sharing: Boolean, onShare: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(start = 24.dp, end = 24.dp, top = 80.dp, bottom = 16.dp),
    ) {
        when (kind) {
            RecapPageKind.COVER -> CoverPage(v)
            RecapPageKind.MINUTES -> MinutesPage(v)
            RecapPageKind.SONG -> SongPage(v)
            RecapPageKind.SONGS -> SongsPage(v)
            RecapPageKind.ARTIST -> ArtistPage(v)
            RecapPageKind.ARTISTS -> ArtistsPage(v)
            RecapPageKind.GENRE -> GenrePage(v)
            RecapPageKind.HOURS -> HoursPage(v)
            RecapPageKind.STREAK -> StreakPage(v)
            RecapPageKind.MOOD -> MoodPage(v)
            RecapPageKind.CHARACTER -> CharacterPage(v)
            RecapPageKind.OUTRO -> OutroPage(v, preview, sharing, onShare)
        }
    }
}

/**
 * The cover: a large disc in the second bright running off the right edge with the photo at its centre (the disc grows
 * from its centre, the photo follows), then RECAP KAMU · 2026 and the name huge, set left.
 */
@Composable
private fun ColumnScope.CoverPage(v: RecapV6) {
    val p = v.palette
    val field = fieldOf(p, RecapPageKind.COVER)
    val disc = Color(p.bright(1))
    val on = Color(p.on(field))
    val grow = rememberPop(IN_V6, damping = 0.9f, stiffness = 90f)
    val pop = rememberPop(IN_V6 + 260, damping = 0.75f, stiffness = 220f)
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        val r = minOf(maxHeight * 0.58f, maxWidth * 0.66f)
        val cx = maxWidth * 0.66f
        val cy = maxHeight * 0.50f
        Spacer(
            Modifier.matchParentSize().drawWithCache {
                val c = Offset(cx.toPx(), cy.toPx())
                val rr = r.toPx()
                onDrawBehind { drawCircle(disc, rr * grow.value, c) }
            },
        )
        val side = r * 1.12f
        Portrait(v.who, side, Color(p.white), Color(p.black), Modifier.padding(start = cx - side / 2f, top = cy - side / 2f).popIn({ pop.value }))
    }
    Spacer(Modifier.height(24.dp))
    Text(upper(stringResource(R.string.you_recap_kicker) + " · " + v.period), style = RecapDisplay.label(13), color = on, modifier = Modifier.recapEnter(IN_V6 + 300, lift = 8.dp))
    Spacer(Modifier.height(8.dp))
    Box(Modifier.recapEnter(IN_V6 + 360)) { FitTitle(v.who.name ?: stringResource(R.string.you_recap_kicker), RecapDisplay.style(76), on, maxSp = 76, minSp = 34, lines = 2) }
    Spacer(Modifier.height(20.dp))
}

/** The minutes: the page's one big number with MENIT, then the counts and when the listening peaked. */
@Composable
private fun ColumnScope.MinutesPage(v: RecapV6) {
    val p = v.palette
    val field = fieldOf(p, RecapPageKind.MINUTES)
    val on = Color(p.on(field))
    val context = LocalContext.current
    LabelRow(stringResource(R.string.you_story_played_for), v.period, on)
    Spacer(Modifier.weight(1f))
    BigNumber(v.r.totalMs / 60_000, on, 240, Modifier.fillMaxWidth().recapEnter(IN_V6 + 120, lift = 0.dp), delayMs = IN_V6 + 160)
    Text(upper(stringResource(R.string.you_story_minutes)), style = RecapDisplay.label(18, 0.2f), color = on, modifier = Modifier.recapEnter(IN_V6 + 700, lift = 6.dp))
    Spacer(Modifier.height(22.dp))
    Rule(on.copy(alpha = 0.35f))
    Spacer(Modifier.height(14.dp))
    RecapCounts(counts(v), RecapType.body(16, FontWeight.Bold), on, Modifier.fillMaxWidth().recapEnter(IN_V6 + 900))
    val note = remember(v.facts) { RecapData.note(context, v.facts) }
    if (note.isNotEmpty()) Text(note, style = RecapType.body(15), color = on.copy(alpha = 0.85f), modifier = Modifier.padding(top = 4.dp).recapEnter(IN_V6 + 980))
    Spacer(Modifier.weight(0.5f))
}

/** The top song: the cover large on black, the title huge in white, the artist, how often it played from 5 plays on. */
@Composable
private fun ColumnScope.SongPage(v: RecapV6) {
    val s = v.r.songs.firstOrNull() ?: return
    val p = v.palette
    val field = fieldOf(p, RecapPageKind.SONG)
    val on = Color(p.on(field))
    val accent = Color(p.accentOn(field, 1))
    val density = LocalDensity.current
    val pop = rememberPop(IN_V6 + 60, damping = 0.85f, stiffness = 160f)
    LabelRow(stringResource(R.string.you_story_top_song), v.period, on)
    Spacer(Modifier.height(20.dp))
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.CenterStart) {
        val side = minOf(maxWidth, maxHeight)
        val shape = RoundedCornerShape(8.dp)
        Box(Modifier.size(side).popIn({ pop.value }, 0.92f).clip(shape).background(Color(0xFF26262A))) {
            Artwork(thumbsOf(s.song.thumbnailUrl), side, shape = shape, px = with(density) { side.roundToPx() }.coerceAtMost(720))
        }
    }
    Spacer(Modifier.height(18.dp))
    Box(Modifier.recapEnter(IN_V6 + 420)) { FitTitle(s.song.title, RecapDisplay.style(58), on, maxSp = 58, minSp = 28, lines = 3) }
    Spacer(Modifier.height(6.dp))
    Text(s.song.artistNames, style = RecapType.body(17, FontWeight.Medium), color = on.copy(alpha = 0.72f), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.recapEnter(IN_V6 + 500))
    if (s.plays >= RecapData.PLAYS_WORTH_SAYING) {
        Spacer(Modifier.height(10.dp))
        Text(upper(pluralStringResource(R.plurals.you_story_played_times, s.plays, s.plays)), style = RecapDisplay.label(13), color = accent, modifier = Modifier.recapEnter(IN_V6 + 600, lift = 6.dp))
    }
    Spacer(Modifier.height(8.dp))
}

/** One row of a top-5 list: the rank, the picture, the name (two lines) and a second line with the minutes. */
@Composable
private fun RankLine(rank: Int, url: String?, round: Boolean, title: String, line: String, minutes: String, ink: Color, soft: Color, rankColor: Color, lead: Boolean, delayMs: Int) {
    val density = LocalDensity.current
    val pic: Dp = if (lead) 76.dp else 56.dp
    val shape = if (round) CircleShape else RoundedCornerShape(6.dp)
    Row(Modifier.fillMaxWidth().padding(vertical = if (lead) 12.dp else 9.dp).recapSlide(delayMs), verticalAlignment = Alignment.CenterVertically) {
        Text("$rank", style = RecapDisplay.style(if (lead) 44 else 30), color = rankColor, maxLines = 1, modifier = Modifier.width(if (lead) 44.dp else 36.dp))
        Box(Modifier.size(pic).clip(shape).background(soft.copy(alpha = 0.15f))) { Artwork(thumbsOf(url), pic, shape = shape, px = with(density) { pic.roundToPx() }) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = RecapType.body(if (lead) 19 else 16, FontWeight.ExtraBold), color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            SubLine(line, minutes, soft)
        }
    }
}

/**
 * The second line of a list row: "The 1975 · 15 mnt" when both fit on one line, else the minutes under the line (a
 * narrow screen or a large font), so the minutes and "720 kali diputar" are never cut short.
 */
@Composable
private fun SubLine(line: String, minutes: String, color: Color) {
    val style = RecapType.body(14)
    if (line.isEmpty()) {
        Text(minutes, style = style, color = color, maxLines = 1, softWrap = false)
        return
    }
    Layout({
        Text(line, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("  ·  ", style = style, color = color, maxLines = 1, softWrap = false)
        Text(minutes, style = style, color = color, maxLines = 1, softWrap = false)
    }) { parts, c ->
        val loose = Constraints(maxWidth = c.maxWidth)
        val dot = parts[1].measure(loose)
        val mins = parts[2].measure(loose)
        val want = parts[0].maxIntrinsicWidth(Constraints.Infinity)
        val inline = want + dot.width + mins.width <= c.maxWidth
        val text = parts[0].measure(Constraints(maxWidth = if (inline) want else c.maxWidth))
        if (inline) {
            layout(text.width + dot.width + mins.width, maxOf(text.height, mins.height)) {
                text.placeRelative(0, 0)
                dot.placeRelative(text.width, 0)
                mins.placeRelative(text.width + dot.width, 0)
            }
        } else {
            layout(maxOf(text.width, mins.width).coerceAtMost(c.maxWidth), text.height + mins.height) {
                text.placeRelative(0, 0)
                mins.placeRelative(0, text.height)
            }
        }
    }
}

private fun minutesShort(context: android.content.Context, ms: Long): String = context.getString(R.string.you_recap_minutes_value, NumberFormat.getIntegerInstance().format(ms / 60_000))

/** The top 5 songs on white: the first larger, the rest as rows with small covers, hairlines between. */
@Composable
private fun ColumnScope.SongsPage(v: RecapV6) {
    val p = v.palette
    val field = fieldOf(p, RecapPageKind.SONGS)
    val on = Color(p.on(field))
    val soft = on.copy(alpha = 0.6f)
    val rank = Color(p.accentOn(field, 0))
    val context = LocalContext.current
    val songs = v.r.songs.take(5)
    LabelRow(stringResource(if (songs.size >= 5) R.string.you_story_top5_songs else R.string.you_top_songs), v.period, on)
    Spacer(Modifier.weight(0.5f))
    songs.forEachIndexed { i, s ->
        if (i > 0) Rule(on.copy(alpha = 0.1f))
        RankLine(i + 1, s.song.thumbnailUrl, false, s.song.title, s.song.artistNames, minutesShort(context, s.ms), on, soft, rank, i == 0, IN_V6 + 100 + i * 80)
    }
    Spacer(Modifier.weight(1f))
}

/** The top artist: the photo on a disc of the second colour, the name huge, the minutes. */
@Composable
private fun ColumnScope.ArtistPage(v: RecapV6) {
    val a = v.r.artists.firstOrNull() ?: return
    val p = v.palette
    val field = fieldOf(p, RecapPageKind.ARTIST)
    val on = Color(p.on(field))
    val disc = Color(p.accentOn(field, 1))
    val density = LocalDensity.current
    val grow = rememberPop(IN_V6, damping = 0.9f, stiffness = 90f)
    val pop = rememberPop(IN_V6 + 240, damping = 0.75f, stiffness = 200f)
    LabelRow(stringResource(R.string.you_story_top_artist), v.period, on)
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth * 0.9f, maxHeight * 0.92f)
        Spacer(Modifier.size(side).drawWithCache { onDrawBehind { drawCircle(disc, size.minDimension / 2f * grow.value) } })
        val photo = side * 0.76f
        Box(Modifier.size(photo).popIn({ pop.value }).clip(CircleShape).background(Color(p.black))) {
            Artwork(thumbsOf(a.thumbnailUrl), photo, shape = CircleShape, px = with(density) { photo.roundToPx() }.coerceAtMost(720))
        }
    }
    Box(Modifier.recapEnter(IN_V6 + 420)) { FitTitle(a.name, RecapDisplay.style(66), on, maxSp = 66, minSp = 30, lines = 2, align = TextAlign.Center) }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.Bottom) {
        BigNumber(a.ms / 60_000, on, 44, Modifier.recapEnter(IN_V6 + 520, lift = 0.dp), delayMs = IN_V6 + 560)
        Spacer(Modifier.width(10.dp))
        Text(upper(stringResource(R.string.you_story_minutes)), style = RecapDisplay.label(14, 0.16f), color = on, modifier = Modifier.padding(bottom = 6.dp).recapEnter(IN_V6 + 700, lift = 6.dp))
    }
    Spacer(Modifier.height(12.dp))
}

/** The top 5 artists on black: round photos, names in white, ranks in the accent. */
@Composable
private fun ColumnScope.ArtistsPage(v: RecapV6) {
    val p = v.palette
    val field = fieldOf(p, RecapPageKind.ARTISTS)
    val on = Color(p.on(field))
    val soft = on.copy(alpha = 0.62f)
    val rank = Color(p.accentOn(field, 1))
    val context = LocalContext.current
    val artists = v.r.artists.take(5)
    LabelRow(stringResource(if (artists.size >= 5) R.string.you_story_top5_artists else R.string.you_top_artists), v.period, on)
    Spacer(Modifier.weight(0.5f))
    artists.forEachIndexed { i, a ->
        if (i > 0) Rule(on.copy(alpha = 0.12f))
        RankLine(i + 1, a.thumbnailUrl, true, a.name, context.resources.getQuantityString(R.plurals.you_n_plays, a.plays, a.plays), minutesShort(context, a.ms), on, soft, rank, i == 0, IN_V6 + 100 + i * 80)
    }
    Spacer(Modifier.weight(1f))
}

/** The genre: GENRE TERATAS, the genre huge, its share as a big figure, the next genres as rows with bars. */
@Composable
private fun ColumnScope.GenrePage(v: RecapV6) {
    val p = v.palette
    val field = fieldOf(p, RecapPageKind.GENRE)
    val on = Color(p.on(field))
    val context = LocalContext.current
    val g = v.genres.top
    if (g.isEmpty()) return
    LabelRow(stringResource(R.string.recap6_genre_kicker), v.period, on)
    Spacer(Modifier.weight(1f))
    Box(Modifier.recapEnter(IN_V6 + 120)) { FitTitle(RecapPersonaText.genre(context, g[0].genre), RecapDisplay.style(150, lead = 0.86f), on, maxSp = 150, minSp = 44, lines = 2) }
    Spacer(Modifier.height(14.dp))
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.recapEnter(IN_V6 + 300)) {
        Text("${g[0].percent}%", style = RecapDisplay.style(64), color = on, maxLines = 1)
        Spacer(Modifier.width(12.dp))
        Text(upper(stringResource(R.string.recap6_genre_share_label)), style = RecapDisplay.label(), color = on, modifier = Modifier.padding(bottom = 10.dp))
    }
    Spacer(Modifier.weight(0.6f))
    if (g.size > 1) ShareRows(g.drop(1).map { RecapPersonaText.genre(context, it.genre) to it.percent }, -1, on, on, on, on.copy(alpha = 0.35f), IN_V6 + 460)
    Spacer(Modifier.height(16.dp))
}

/** The hours: the part of the day huge, "Paling sering jam 21.00", the parts of the day with listening as rows. */
@Composable
private fun ColumnScope.HoursPage(v: RecapV6) {
    val p = v.palette
    val f = v.facts
    val field = fieldOf(p, RecapPageKind.HOURS)
    val on = Color(p.on(field))
    val context = LocalContext.current
    val parts = remember(f) { RecapData.parts(f) }
    LabelRow(stringResource(R.string.recap_when), v.period, on)
    Spacer(Modifier.weight(1f))
    Box(Modifier.recapEnter(IN_V6 + 100)) { FitTitle(RecapData.partName(context, f.dayPart), RecapDisplay.style(130, lead = 0.86f), on, maxSp = 130, minSp = 44, lines = 1) }
    Spacer(Modifier.height(10.dp))
    Text(stringResource(R.string.recap_most_at, RecapData.hour(context, f.peakHour)), style = RecapType.body(18, FontWeight.Bold), color = on, modifier = Modifier.recapEnter(IN_V6 + 220))
    Spacer(Modifier.weight(0.6f))
    val rows = (0..3).filter { parts[it] > 0 }
    if (rows.size >= 2) ShareRows(rows.map { RecapData.partName(context, it) to parts[it] }, rows.indexOf(f.dayPart), on, Color(p.accentOn(field, 0)), on, on.copy(alpha = 0.2f), IN_V6 + 360)
    Spacer(Modifier.height(16.dp))
}

/** The longest run of days: the number huge, HARI BERTURUT-TURUT, a square per day of the run, and the days with music. */
@Composable
private fun ColumnScope.StreakPage(v: RecapV6) {
    val p = v.palette
    val f = v.facts
    val field = fieldOf(p, RecapPageKind.STREAK)
    val on = Color(p.on(field))
    LabelRow(stringResource(R.string.recap_longest_streak), v.period, on)
    Spacer(Modifier.weight(1f))
    BigNumber(f.longestStreak.toLong(), on, 220, Modifier.fillMaxWidth().recapEnter(IN_V6 + 100, lift = 0.dp), delayMs = IN_V6 + 140)
    Text(upper(stringResource(R.string.recap6_days_in_a_row)), style = RecapDisplay.label(18, 0.16f), color = on, modifier = Modifier.recapEnter(IN_V6 + 600, lift = 6.dp))
    Spacer(Modifier.height(24.dp))
    // one square per day of the run, filling in one after another (only up to five weeks: a longer run is its number)
    val grow = rememberDraw(IN_V6 + 400, 1100)
    val n = if (f.longestStreak <= 35) f.longestStreak else 0
    val cols = 7
    val rowsN = (n + cols - 1) / cols
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cell = minOf((maxWidth - 6.dp * (cols - 1)) / cols, 30.dp)
        Spacer(
            Modifier.width(cell * cols + 6.dp * (cols - 1)).height(cell * rowsN + 6.dp * (rowsN - 1).coerceAtLeast(0)).drawWithCache {
                val c = cell.toPx()
                val g = 6.dp.toPx()
                onDrawBehind {
                    val shown = (n * grow.value).toInt().coerceAtMost(n)
                    for (i in 0 until shown) drawRect(on, Offset((i % cols) * (c + g), (i / cols) * (c + g)), Size(c, c))
                }
            },
        )
    }
    Spacer(Modifier.height(16.dp))
    Text(pluralStringResource(R.plurals.recap_days_listened, f.days, f.days), style = RecapType.body(16, FontWeight.Bold), color = on, modifier = Modifier.recapEnter(IN_V6 + 900))
    Spacer(Modifier.weight(0.6f))
}

/** The mood: the leading band huge (never cut), its share, the three bands as rows with bars. */
@Composable
private fun ColumnScope.MoodPage(v: RecapV6) {
    val p = v.palette
    val f = v.facts
    val field = fieldOf(p, RecapPageKind.MOOD)
    val on = Color(p.on(field))
    val context = LocalContext.current
    val lead = f.mood.coerceIn(0, 2)
    val pct = remember(f) { IntArray(3) { f.moodPercent(it) } }
    LabelRow(stringResource(R.string.recap_mood), v.period, on)
    Spacer(Modifier.weight(1f))
    Box(Modifier.recapEnter(IN_V6 + 100)) { FitTitle(RecapData.moodName(context, lead), RecapDisplay.style(110, lead = 0.88f), on, maxSp = 110, minSp = 40, lines = 2) }
    Spacer(Modifier.height(10.dp))
    Text(stringResource(R.string.recap_mood_share, pct[lead]), style = RecapType.body(18, FontWeight.Bold), color = on, modifier = Modifier.recapEnter(IN_V6 + 220))
    Spacer(Modifier.weight(0.6f))
    ShareRows((0..2).map { RecapData.moodName(context, it) to pct[it] }, lead, on, Color(p.accentOn(field, 1)), on.copy(alpha = 0.6f), on.copy(alpha = 0.3f), IN_V6 + 360)
    Spacer(Modifier.height(16.dp))
}

/** The why line: its figure large in [figure] over the rest in [text], or the whole line when it has no figure. */
@Composable
private fun WhyLine(v: RecapV6, figure: Color, text: Color, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val why = remember(v.persona) { RecapPersonaText.why(context, v.persona, v.r.songs.firstOrNull()?.song?.title.orEmpty()) }
    val split = remember(why) { splitFigure(why) }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (split != null) {
            Text(split.first, style = RecapDisplay.style(54), color = figure, maxLines = 1, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(split.second, style = RecapType.body(15, FontWeight.Bold), color = text, textAlign = TextAlign.Center)
        } else {
            Text(why, style = RecapType.body(17, FontWeight.ExtraBold), color = text, textAlign = TextAlign.Center)
        }
    }
}

/**
 * The character (the reveal): KARAKTER KAMU and the character's number in the set, a large disc in the page's colour
 * with the emblem cut into it (the disc grows, then the mark settles), the name huge, the traits as hairline chips,
 * the line, and the why with its figure large.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.CharacterPage(v: RecapV6) {
    val p = v.palette
    val field = fieldOf(p, RecapPageKind.CHARACTER)
    val on = Color(p.on(field))
    val disc = p.bright(2)
    val context = LocalContext.current
    val c = v.persona.character
    val no = "%02d / %02d".format(Locale.ROOT, c.ordinal + 1, RecapCharacter.entries.size)
    LabelRow(stringResource(R.string.recap6_character_kicker), no, on)
    val grow = rememberPop(IN_V6, damping = 0.9f, stiffness = 80f)
    val mark = rememberPop(IN_V6 + 420, damping = 0.75f, stiffness = 160f)
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth * 0.84f, maxHeight * 0.94f)
        val colors = EmblemColors(Color.Transparent, Color(p.on(disc)), Color(p.on(disc)), Color(disc))
        Spacer(
            Modifier.size(side).drawWithCache {
                val r = size.minDimension / 2f
                val e = size.minDimension * 0.86f
                val at = Offset((size.width - e) / 2f, (size.height - e) / 2f)
                onDrawBehind {
                    drawCircle(Color(disc), r * grow.value)
                    val m = mark.value
                    if (m > 0f) drawEmblem(c, colors, at, e, scale = 0.9f + 0.1f * m, alpha = m.coerceIn(0f, 1f))
                }
            },
        )
    }
    Spacer(Modifier.height(16.dp))
    Box(Modifier.recapEnter(IN_V6 + 700)) { FitTitle(RecapPersonaText.name(context, c), RecapDisplay.style(60), on, maxSp = 60, minSp = 30, lines = 2, align = TextAlign.Center) }
    Spacer(Modifier.height(12.dp))
    val traits = remember(c) { RecapPersonaText.traits(context, c) }
    FlowRow(Modifier.fillMaxWidth().recapEnter(IN_V6 + 860, lift = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        traits.forEach { TraitChip(upper(it), on) }
    }
    Spacer(Modifier.height(14.dp))
    Text(RecapPersonaText.line(context, c), style = RecapType.body(16, FontWeight.Medium), color = on.copy(alpha = 0.82f), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().recapEnter(IN_V6 + 1000))
    Spacer(Modifier.height(16.dp))
    WhyLine(v, Color(disc), on, Modifier.recapEnter(IN_V6 + 1150))
    Spacer(Modifier.height(8.dp))
}

/** The last page: "Itulah Recap kamu", the share picture itself at half size, and "Bagikan Recap" as a black pill. */
@Composable
private fun ColumnScope.OutroPage(v: RecapV6, preview: ImageBitmap?, sharing: Boolean, onShare: () -> Unit) {
    val p = v.palette
    val field = fieldOf(p, RecapPageKind.OUTRO)
    val on = Color(p.on(field))
    Box(Modifier.recapEnter(IN_V6)) { FitTitle(stringResource(R.string.you_story_outro_title), RecapDisplay.style(56), on, maxSp = 56, minSp = 30, lines = 2) }
    Spacer(Modifier.height(18.dp))
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        val shape = RoundedCornerShape(10.dp)
        val frame = Modifier.fillMaxHeight().aspectRatio(9f / 16f, matchHeightConstraintsFirst = true)
        if (preview != null) {
            Image(preview, null, frame.printIn(IN_V6 + 60).clip(shape))
        } else {
            Box(frame.clip(shape).background(on.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) { BrandLoader(size = 28.dp, accent = on) }
        }
    }
    Spacer(Modifier.height(18.dp))
    val press = remember { MutableInteractionSource() }
    val black = Color(p.black)
    val white = Color(p.white)
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .recapEnter(IN_V6 + 240)
            .springPress(press, 0.97f)
            .clip(RoundedCornerShape(50))
            .background(black)
            .clickable(press, ripple(color = white), onClick = onShare),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sharing) BrandLoader(size = 20.dp, accent = white) else Icon(YtIcons.Share, null, tint = white, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.you_share_recap), style = RecapType.body(17, FontWeight.ExtraBold), color = white, maxLines = 1)
    }
}

/** The counts: "10 lagu · 7 artis · 3 hari berturut-turut". */
@Composable
private fun counts(v: RecapV6): List<String> {
    val res = LocalContext.current.resources
    return remember(v) {
        buildList {
            add(res.getQuantityString(R.plurals.you_n_songs, v.r.songCount, v.r.songCount))
            add(res.getQuantityString(R.plurals.you_n_artists, v.r.artistCount, v.r.artistCount))
            if (v.facts.longestStreak >= 2) add(res.getQuantityString(R.plurals.recap_streak_days, v.facts.longestStreak, v.facts.longestStreak))
        }
    }
}

/** The story's chrome: segment bars, the mark with the title, the close circle, in [ink] (read while drawing). */
@Composable
internal fun StoryChrome(count: Int, index: () -> Int, progress: () -> Float, ink: Color, label: String, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.systemBars).padding(horizontal = 14.dp, vertical = 8.dp)) {
        Canvas(Modifier.fillMaxWidth().height(3.dp)) {
            val gap = 4.dp.toPx()
            val w = (size.width - gap * (count - 1)) / count
            val h = size.height
            val r = CornerRadius(h / 2f)
            val at = index()
            val pr = progress()
            val track = ink.copy(alpha = 0.25f)
            for (i in 0 until count) {
                val x = i * (w + gap)
                drawRoundRect(track, Offset(x, 0f), Size(w, h), r)
                val f = if (i < at) 1f else if (i == at) pr else 0f
                if (f > 0f) drawRoundRect(ink, Offset(x, 0f), Size((w * f).coerceAtLeast(h), h), r)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(22.dp)) { drawAuvalysMark(AuvalysMark.Look(ink)) }
            Spacer(Modifier.width(8.dp))
            Text(label, style = RecapType.body(15, FontWeight.Bold), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            val press = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .size(36.dp)
                    .springPress(press, 0.92f)
                    .clip(CircleShape)
                    .background(ink.copy(alpha = 0.14f))
                    .clickable(press, ripple(color = ink), onClick = onClose),
                contentAlignment = Alignment.Center,
            ) { Icon(com.auvalys.music.ui.icons.AuIcons.Close, stringResource(R.string.you_close), tint = ink, modifier = Modifier.size(18.dp)) }
        }
    }
}
