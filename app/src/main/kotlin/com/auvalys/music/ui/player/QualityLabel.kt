package com.auvalys.music.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.feature.performance.PerfMode
import com.auvalys.music.feature.playback.StreamQuality
import com.auvalys.music.playback.BitrateKind
import com.auvalys.music.playback.Compression
import com.auvalys.music.playback.NowQuality
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.playback.QualityHint
import com.auvalys.music.playback.HifiQuality
import com.auvalys.music.playback.QualitySource
import com.auvalys.music.playback.QualityText
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuMenuSheet
import com.auvalys.music.ui.theme.IosPop
import com.auvalys.music.ui.theme.hairlineDp
import java.text.DecimalFormatSymbols

/** Touch room around the label that does not take layout space: to the sides and down into the gap above the transport. */
private val TouchSide = 10.dp
private val TouchBelow = 12.dp

/** The capsule's own room around the text (it hangs this much above and below the time row, which keeps its height). */
private val CapsulePadX = 7.dp
private val CapsulePadY = 2.dp

/** Space kept free between a time label and the capsule. */
private val TimeGap = 8.dp

/**
 * The quality of the playing song, centred in the time row under the seek bar (FEATURES 14.3, visual spec 7B.9): the
 * time labels' own type and colour in a hairline capsule, e.g. "Opus · 135 kbps" or "FLAC · 24-bit/96 kHz". It never
 * changes the row's height and never covers a time: when the full text does not fit between the two times it shows the
 * codec alone, and nothing when even that does not fit. Hidden while the quality is not known; it fades in when it
 * becomes known (at once in a performance mode without smooth motion). A tap opens [QualitySheet].
 *
 * Use with Modifier.matchParentSize() inside the Box that holds the time row, so the row alone decides the height.
 */
@Composable
internal fun QualityLabel(player: PlayerConnection, durationMs: Long, style: TextStyle, color: Color, line: Color, modifier: Modifier = Modifier) {
    val now by player.nowQuality.collectAsState()
    val q = now?.takeIf { it.mediaId == player.current?.mediaId }
    val sep = decimalMark()
    val full = remember(q, sep) { QualityText.label(q, sep) }
    val short = remember(q) { QualityText.shortLabel(q) }
    // the last texts stay while the label fades out at a song change
    val kept = remember { arrayOfNulls<String>(2) }
    if (full != null) {
        kept[0] = full
        kept[1] = short
    }
    val smooth = PerfMode.current.smoothMotion
    val alpha by animateFloatAsState(if (full != null) 1f else 0f, if (!smooth) snap() else tween(if (full != null) 220 else 120), label = "quality")
    var open by remember { mutableStateOf(false) }
    val shownFull = kept[0] ?: return
    val shownShort = kept[1] ?: shownFull

    // the widest time this song can show ("-" + its length, every digit as wide as a zero thanks to tabular figures)
    val measurer = rememberTextMeasurer(cacheSize = 2)
    val timeWidth = remember(durationMs, style) { measurer.measure("-" + formatTime(durationMs).map { if (it.isDigit()) '0' else it }.joinToString(""), style).size.width }
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val label = stringResource(R.string.quality_open)

    @Composable
    fun Capsule(text: String) {
        Box(
            Modifier
                .clickable(interactions, indication = null, enabled = full != null, onClickLabel = label, role = Role.Button) { open = true }
                .padding(start = TouchSide, end = TouchSide, bottom = TouchBelow)
                .border(hairlineDp().coerceAtLeast(0.75.dp), line, CircleShape)
                .padding(horizontal = CapsulePadX, vertical = CapsulePadY),
        ) {
            Text(text, style = style, color = color, maxLines = 1, softWrap = false)
        }
    }

    Layout(
        content = {
            Capsule(shownFull)
            Capsule(shownShort)
        },
        modifier = modifier.graphicsLayer { this.alpha = alpha * (if (pressed) 0.45f else 1f) },
    ) { measurables, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val side = TouchSide.roundToPx()
        val below = TouchBelow.roundToPx()
        val room = w - 2 * (timeWidth + TimeGap.roundToPx())
        val loose = Constraints()
        val a = measurables[0].measure(loose)
        val pick = if (a.width - 2 * side <= room) a else measurables[1].measure(loose).takeIf { it.width - 2 * side <= room }
        layout(w, h) {
            if (pick != null && alpha > 0f) {
                val capsuleH = pick.height - below
                pick.place((w - pick.width) / 2, (h - capsuleH) / 2)
            }
        }
    }

    if (open) {
        val shown = q ?: now
        if (shown == null) open = false else QualitySheet(player, shown, onDismiss = { open = false })
    }
}

/** The decimal mark of the app's language ("44,1 kHz" in Indonesian, "44.1 kHz" in English). */
@Composable
private fun decimalMark(): Char {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) { DecimalFormatSymbols.getInstance(locale).decimalSeparator }
}

/**
 * "Kualitas audio": what the label stands for, in one grouped list on the iOS sheet. Format, bit rate (and how it is
 * known: measured from the size, written in the file, or YouTube's number), sample rate, bit depth (lossless files),
 * channels, compression, source and, for YouTube, the streaming setting that chose the stream; then one plain line when
 * there is something worth saying. It follows the playing song while it is open.
 */
@Composable
internal fun QualitySheet(player: PlayerConnection, initial: NowQuality, onDismiss: () -> Unit) {
    val now by player.nowQuality.collectAsState()
    val kept = remember { arrayOf(initial) }
    now?.let { kept[0] = it }
    val q = kept[0]
    val c = Au.colors
    val sep = decimalMark()
    AuMenuSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 20.dp)) {
            Text(stringResource(R.string.quality_title), style = Au.type.title, color = c.text, modifier = Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(14.dp))
            val rows = qualityRows(q, sep)
            Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().background(c.sheetGroup, RoundedCornerShape(12.dp))) {
                val hair = IosPop.hairline(c.dark)
                val px = hairlineDp()
                rows.forEachIndexed { i, r ->
                    if (i > 0) Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(px).background(hair))
                    InfoLine(r)
                }
            }
            QualityText.hint(q)?.let { hint ->
                Text(
                    stringResource(
                        when (hint) {
                            QualityHint.BEST_OF_SOURCE -> R.string.quality_hint_best
                            QualityHint.HIGHER_AVAILABLE -> R.string.quality_hint_higher
                            QualityHint.FROM_CACHE -> R.string.quality_hint_cache
                            QualityHint.LOSSLESS_FILE -> R.string.quality_hint_lossless
                        },
                    ),
                    style = Au.type.small,
                    color = c.muted,
                    modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 10.dp),
                )
            }
        }
    }
}

/** One row of the sheet: what it is, how it is known (small, under it) and the value on the right. */
private class Info(val label: String, val value: String, val note: String? = null)

@Composable
private fun InfoLine(r: Info) {
    val c = Au.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(r.label, style = Au.type.body, color = c.text)
            r.note?.let { Text(it, style = Au.type.caption, color = c.muted) }
        }
        Spacer(Modifier.width(12.dp))
        // values wrap rather than being cut (a long source name at font scale 1.3)
        Text(r.value, style = Au.type.body, color = c.muted, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 200.dp))
    }
}

@Composable
private fun qualityRows(q: NowQuality, sep: Char): List<Info> {
    val rows = ArrayList<Info>(8)
    rows += Info(stringResource(R.string.menus_d_format), q.container?.let { "${q.codec} ($it)" } ?: q.codec)
    q.bitrate?.let { bps ->
        val note =
            when (q.bitrateKind) {
                BitrateKind.AVERAGE -> stringResource(R.string.quality_bitrate_average)
                BitrateKind.HEADER -> stringResource(R.string.quality_bitrate_header)
                BitrateKind.DECLARED -> stringResource(R.string.quality_bitrate_declared)
                null -> null
            }
        rows += Info(stringResource(R.string.menus_d_bitrate), "${QualityText.kbps(bps)} kbps", note)
    }
    q.sampleRate?.let { rows += Info(stringResource(R.string.menus_d_sample_rate), QualityText.khz(it, sep) + " kHz") }
    q.bitDepth?.let { rows += Info(stringResource(R.string.menus_d_bit_depth), stringResource(R.string.menus_d_bits, it)) }
    q.channels?.let {
        val text =
            when (it) {
                1 -> stringResource(R.string.menus_d_mono)
                2 -> stringResource(R.string.menus_d_stereo)
                else -> stringResource(R.string.menus_d_channels_n, it)
            }
        rows += Info(stringResource(R.string.menus_d_channels), text)
    }
    rows +=
        Info(
            stringResource(R.string.quality_compression),
            stringResource(
                when (q.compression) {
                    Compression.LOSSY -> R.string.quality_lossy
                    Compression.LOSSLESS -> R.string.quality_lossless
                    Compression.NONE -> R.string.quality_uncompressed
                },
            ),
        )
    rows +=
        Info(
            stringResource(R.string.quality_source),
            when (q.source) {
                QualitySource.YOUTUBE -> stringResource(if (q.otherUpload) R.string.quality_source_other_upload else R.string.quality_source_youtube)
                QualitySource.DOWNLOAD -> stringResource(R.string.quality_source_download)
                QualitySource.PHONE -> stringResource(R.string.quality_source_phone)
                QualitySource.AUVALYS -> stringResource(R.string.quality_source_auvalys)
            },
            if (q.source == QualitySource.YOUTUBE && q.fromCache) stringResource(R.string.quality_source_cache) else null,
        )
    if (q.source == QualitySource.YOUTUBE) {
        q.setting?.let { s ->
            rows +=
                Info(
                    stringResource(if (s.mobile) R.string.playback_quality_mobile else R.string.playback_quality_wifi),
                    stringResource(
                        when (s.quality) {
                            StreamQuality.HIGH -> R.string.playback_quality_high
                            StreamQuality.MEDIUM -> R.string.playback_quality_medium
                            StreamQuality.LOW -> R.string.playback_quality_low
                        },
                    ),
                    if (s.saver) stringResource(R.string.quality_saver_on) else null,
                )
        }
    }
    // a Hi-Fi stream or download: the tier that chose it
    q.hifi?.let { tier ->
        rows +=
            Info(
                stringResource(R.string.hifi_tier_row),
                stringResource(
                    when (tier) {
                        HifiQuality.VERY_HIGH -> R.string.hifi_very_high
                        HifiQuality.LOSSLESS -> R.string.hifi_lossless
                        HifiQuality.HIRES -> R.string.hifi_hires
                    },
                ),
            )
    }
    // what really leaves the app (b67): the AudioTrack's own format and where it goes, never the file's
    val output by com.auvalys.music.playback.PlaybackHub.outputState.collectAsState()
    output?.let { o ->
        val (value, note) = outputLines(o, sep)
        rows += Info(stringResource(R.string.output_row), value, note)
    }
    return rows
}

/**
 * The output as two lines: "32-bit float · 96 kHz", and where it goes ("DAC USB · <its name>"), with the reason when
 * float was asked for but the phone refused it. Shared by the quality sheet and Pengaturan > Pemutaran.
 */
@Composable
internal fun outputLines(o: com.auvalys.music.playback.OutputNow, sep: Char): Pair<String, String> {
    val value = listOfNotNull(o.bitsLabel, QualityText.khz(o.sampleRate, sep) + " kHz").joinToString(" · ")
    val route =
        stringResource(
            when (o.route) {
                com.auvalys.music.playback.RouteKind.SPEAKER -> R.string.output_route_speaker
                com.auvalys.music.playback.RouteKind.WIRED -> R.string.output_route_wired
                com.auvalys.music.playback.RouteKind.USB -> R.string.output_route_usb
                com.auvalys.music.playback.RouteKind.BLUETOOTH -> R.string.output_route_bluetooth
                com.auvalys.music.playback.RouteKind.OTHER -> R.string.output_route_other
            },
        )
    val where = o.deviceName?.let { "$route · $it" } ?: route
    // float was chosen but 16-bit leaves: say why, so the two never seem to disagree
    val why =
        when (o.fallback) {
            com.auvalys.music.playback.FloatFallback.SPEAKER -> stringResource(R.string.output_fallback_speaker)
            com.auvalys.music.playback.FloatFallback.DEVICE -> stringResource(R.string.output_fallback_device)
            null -> null
        }
    return value to listOfNotNull(where, why).joinToString(" · ")
}
