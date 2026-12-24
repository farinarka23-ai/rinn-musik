package com.auvalys.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.auvalys.music.feature.appearance.ColorMode
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.graph
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.CoverColor
import com.auvalys.music.ui.theme.Hsl

/** Height of the hero cover (spec 5.2): as tall as the screen is wide, at most 440 dp. */
@Composable
fun heroCoverHeight(): Dp = minOf(LocalConfiguration.current.screenWidthDp.dp, 440.dp)

/** Draws the element [by] higher and takes that much less room (the hero title block overlapping the cover). */
fun Modifier.pullUp(by: Dp): Modifier =
    this.layout { measurable, constraints ->
        val px = by.roundToPx()
        val p = measurable.measure(constraints)
        layout(p.width, (p.height - px).coerceAtLeast(0)) { p.place(0, -px) }
    }

/**
 * The hero header shared by album, artist, podcast and playlist pages (spec 5.2). Put it as the first list item of a
 * list WITHOUT top content padding (the cover reaches the top edge, under the status bar and the bar).
 * - Cover: full width, min(screen width, 440 dp) tall, centre-cropped [coverUrl] or a custom [cover] (the stored
 *   playlist mosaic); no picture = a surface2 panel with `queue_music` 72 dp in text2.
 * - Bottom dissolve in the wash colour W: 0 % down to 40 % of the height, 62 % at 70 %, 94 % at 88 %, 100 % at the
 *   bottom. A top band of status bar + 64 + 20 dp in the page colour, 80 % -> 40 % -> 0 %.
 * - The title block is pulled up by 72 dp: 20 dp sides, Display 34/38 ExtraBold, max 2 lines, then [content].
 * - W (only in colour mode "Sampul"): the page colour mixed 28 % (dark) / 16 % (light) toward the cover's clamped
 *   colour; under the cover a gradient W -> page colour over at most 240 dp, ending where the header ends.
 */
@Composable
fun SpecHero(
    title: String,
    coverUrl: String?,
    modifier: Modifier = Modifier,
    cover: (@Composable BoxScope.() -> Unit)? = null,
    coverOverlay: @Composable BoxScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val c = Au.colors
    val context = LocalContext.current
    val page = c.background
    val sampul = context.graph.prefs.now(LookPrefs.Color) == ColorMode.COVER
    var wash by remember(coverUrl, sampul, page) { mutableStateOf(page) }
    LaunchedEffect(coverUrl, sampul, page) {
        wash =
            if (sampul && coverUrl != null) {
                CoverColor.of(context, coverUrl)?.let { lerp(page, Hsl.clamp(it, 0.35f, 0.55f, 0.55f), if (c.dark) 0.28f else 0.16f) } ?: page
            } else {
                page
            }
    }
    val h = heroCoverHeight()
    val band = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + TopBarHeight + 20.dp
    Box(
        modifier.fillMaxWidth().drawBehind {
            if (wash != page) {
                val top = h.toPx()
                val end = minOf(top + 240.dp.toPx(), size.height)
                if (end > top) drawRect(Brush.verticalGradient(listOf(wash, page), startY = top, endY = end), topLeft = androidx.compose.ui.geometry.Offset(0f, top))
            }
        },
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(h)) {
                when {
                    cover != null -> cover()
                    coverUrl != null -> AsyncImage(coverUrl, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else ->
                        Box(Modifier.fillMaxSize().background(c.surfaceHigh), contentAlignment = Alignment.Center) {
                            Icon(SpecIcons.QueueMusic, null, tint = c.muted, modifier = Modifier.size(72.dp))
                        }
                }
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to wash.copy(alpha = 0f),
                            0.40f to wash.copy(alpha = 0f),
                            0.70f to wash.copy(alpha = 0.62f),
                            0.88f to wash.copy(alpha = 0.94f),
                            1f to wash,
                        ),
                    ),
                )
                Box(Modifier.fillMaxWidth().height(band).background(Brush.verticalGradient(listOf(page.copy(alpha = 0.8f), page.copy(alpha = 0.4f), page.copy(alpha = 0f)))))
                coverOverlay()
            }
            Column(Modifier.fillMaxWidth().pullUp(72.dp).padding(horizontal = 20.dp)) {
                Text(title, style = Ts.display, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                content()
            }
        }
    }
}

/** The 2 x 2 cover mosaic of a stored playlist hero (spec 8.2): no gaps, no radius; missing cells stay empty. */
@Composable
fun BoxScope.HeroMosaic(urls: List<String>) {
    Column(Modifier.matchParentSize()) {
        for (row in 0..1) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                for (col in 0..1) {
                    val u = urls.getOrNull(row * 2 + col)
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        if (u != null) AsyncImage(u, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}

/** The hero subtitle line (artists / author): RowTitle 16/22 SemiBold ink, 5 dp above (lines up with the old page). */
@Composable
fun HeroSubtitle(text: String, maxLines: Int = Int.MAX_VALUE) {
    Text(text, style = Ts.rowTitle, color = Au.colors.text, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
}

/** The hero meta line: Secondary 14/20 Medium text2, 1 line, 4 dp above (lines up with the old page). */
@Composable
fun HeroMeta(text: String?) {
    if (text.isNullOrBlank()) return
    Text(text, style = Ts.secondary, color = Au.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
}

/** The hero actions row: 19 dp above (measured on the old page), 12 dp below, children 12 dp apart (spec 5.2). */
@Composable
fun HeroActionRow(spacing: Dp = 12.dp, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 19.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** "41:23" / "1:02:45": a total length as a clock string (spec 5.4, 8.2). */
fun clockLength(totalSec: Long): String? {
    if (totalSec <= 0) return null
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** Artist names joined with ", " and " dan " before the last one (spec 1.2.2). */
fun joinArtists(names: List<String>, and: String = " dan "): String =
    when (names.size) {
        0 -> ""
        1 -> names[0]
        else -> names.dropLast(1).joinToString(", ") + and + names.last()
    }
