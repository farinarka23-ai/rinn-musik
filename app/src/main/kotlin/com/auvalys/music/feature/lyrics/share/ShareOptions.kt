package com.auvalys.music.feature.lyrics.share

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.R
import com.auvalys.music.ui.components.AuMenuButton
import com.auvalys.music.ui.components.AuSegmented
import com.auvalys.music.ui.components.AuSlider
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.IosPop

/*
 * The option controls of the lyrics share editors (picture studio and video studio), kept to a few small composables
 * on the app's shared iOS controls:
 * - [SegmentChoice]: a few exclusive choices (style, ratio, length, background, weight, alignment, focus line): the iOS
 *   segmented control;
 * - [FontChoice]: the font: the iOS pop-up button with its pull-down menu, every name in its own font;
 * - [FillSlider]: how far the word fill of the "Fokus" picture has gone: the app's iOS slider;
 * - [ColorChoice]: colour swatches, optionally with "Otomatis" as a capsule;
 * - [StartNudge]: moving the start of a lyric clip in 0.5 s steps: an iOS stepper (two halves in one capsule);
 * - [StartSlider]: the start of a free clip anywhere in the song: the app's iOS slider.
 * Everything else in the editors uses them (no other chips or pickers).
 */

/** The fonts of the share editors: label and font resource name (null = the phone's font). */
internal val FONTS: List<Pair<Int, String?>> =
    listOf(
        R.string.lyrics_font_ios to "inter", R.string.lyrics_font_rounded to "nunito", R.string.lyrics_font_system to null,
        R.string.lyrics_font_playfair to "playfair_display", R.string.lyrics_font_editorial to "newsreader",
        R.string.lyrics_font_grotesk to "space_grotesk", R.string.lyrics_font_rubik to "rubik", R.string.lyrics_font_dmsans to "dm_sans",
        R.string.lyrics_font_hand to "caveat",
    )

/** A titled row of exclusive choices. */
@Composable
internal fun SegmentChoice(title: String, labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    OptionTitle(title)
    AuSegmented(labels.indices.toList(), selected, onSelect, Modifier.fillMaxWidth()) { labels[it] }
}

/**
 * The font choice: a titled row with the iOS pop-up button; the button and every row of its pull-down show the name in
 * its own font. [appFont] (the app's lyrics font) is listed first when it is not one of [FONTS].
 */
@Composable
internal fun FontChoice(selected: String?, appFont: String?, onSelect: (String?) -> Unit) {
    val context = LocalContext.current
    val names = remember(appFont) { ShareFonts.choices(appFont) }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.lyrics_share_font), style = Au.type.label, color = Au.colors.muted, modifier = Modifier.padding(end = 12.dp))
        Spacer(Modifier.weight(1f))
        AuMenuButton(
            names,
            if (selected in names) selected else names.first(),
            onSelect,
            label = { name -> FONTS.firstOrNull { it.second == name }?.let { stringResource(it.first) } ?: ShareFonts.plainLabel(context, name) },
            font = { name -> ShareFonts.family(name) },
        )
    }
}

/** The shape of the share: 1:1, 4:5, 9:16, 16:9. */
@Composable
internal fun RatioChoice(selected: ShareRatio, onSelect: (ShareRatio) -> Unit) {
    val ratios = ShareRatio.entries
    SegmentChoice(stringResource(R.string.lyrics_share_ratio), ratios.map { stringResource(it.label) }, ratios.indexOf(selected)) { onSelect(ratios[it]) }
}

/** The look of the share ([styles] = what this studio and these lines offer). */
@Composable
internal fun StyleChoice(styles: List<VideoStyle>, selected: VideoStyle, onSelect: (VideoStyle) -> Unit) {
    if (styles.size < 2) return
    SegmentChoice(stringResource(R.string.lyrics_video_style), styles.map { stringResource(it.label) }, styles.indexOf(selected)) { onSelect(styles[it]) }
}

/** How far the word fill of the line in focus has gone (0..1), taken while dragging (the picture redraws). */
@Composable
internal fun FillSlider(fill: Float, onFill: (Float) -> Unit) {
    OptionTitle(stringResource(R.string.lyrics_share_fill))
    AuSlider(value = fill.coerceIn(0f, 1f), onValueChange = onFill, modifier = Modifier.fillMaxWidth(), valueRange = 0f..1f)
}

/** Colour swatches; [autoLabel] adds a first "automatic" choice (value 0). */
@Composable
internal fun ColorChoice(title: String, colors: List<Int>, selected: Int, autoLabel: String? = null, onSelect: (Int) -> Unit) {
    OptionTitle(title)
    OptionRow {
        if (autoLabel != null) ChoiceChip(autoLabel, selected == 0) { onSelect(0) }
        for (c in colors) {
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(Color(c))
                    .border(if (selected == c) 2.dp else 1.dp, if (selected == c) Au.colors.accent else Au.colors.line, CircleShape)
                    .clickable { onSelect(c) },
            )
        }
    }
}

/** The start of a lyric clip: [label] with an iOS stepper (earlier | later) at the end of the row. */
@Composable
internal fun StartNudge(label: String, onEarlier: () -> Unit, onLater: () -> Unit) {
    OptionTitle(stringResource(R.string.lyrics_video_start))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Au.type.item, color = Au.colors.text, modifier = Modifier.weight(1f))
        val dark = Au.colors.dark
        val ink = if (dark) Color.White else Color(0xFF0E1116)
        val sep = if (dark) Color(0x4DFFFFFF) else Color(0x333C3C43)
        Row(
            Modifier.height(IntrinsicSize.Min).clip(RoundedCornerShape(9.dp)).background(IosPop.controlFill(dark)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StepHalf(stringResource(R.string.lyrics_video_earlier), ink, onEarlier)
            Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 8.dp).background(sep))
            StepHalf(stringResource(R.string.lyrics_video_later), ink, onLater)
        }
    }
}

@Composable
private fun StepHalf(text: String, ink: Color, onClick: () -> Unit) {
    Text(
        text,
        style = Au.type.item.copy(fontSize = 14.sp, lineHeight = 18.sp),
        color = ink,
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** The start of a free clip anywhere in 0..[maxMs]; taken when the finger lifts. */
@Composable
internal fun StartSlider(startMs: Long, maxMs: Long, enabled: Boolean, onStart: (Long) -> Unit) {
    OptionTitle(stringResource(R.string.lyrics_video_start))
    var drag by remember { mutableStateOf<Float?>(null) }
    val max = maxMs.coerceAtLeast(1L).toFloat()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(VideoRenderer.clock(drag?.toLong() ?: startMs), style = Au.type.item, color = Au.colors.text, modifier = Modifier.width(52.dp))
        AuSlider(
            value = (drag ?: startMs.toFloat()).coerceIn(0f, max),
            onValueChange = { drag = it },
            modifier = Modifier.weight(1f),
            valueRange = 0f..max,
            enabled = enabled,
            onValueChangeFinished = {
                drag?.let { onStart(it.toLong()) }
                drag = null
            },
        )
    }
}

/**
 * The look choices both editors share: background, font ([appFont] = the app's lyrics font), weight, alignment,
 * background colour (Polos only) and text colour. The ratio is a row of its own ([RatioChoice]).
 */
@Composable
internal fun LookChoices(o: ShareCardOptions, palette: List<Int>, appFont: String?, onChange: (ShareCardOptions) -> Unit) {
    val backgrounds = ShareBackground.entries
    SegmentChoice(stringResource(R.string.lyrics_share_background), backgrounds.map { stringResource(it.label) }, backgrounds.indexOf(o.background)) { onChange(o.copy(background = backgrounds[it])) }
    FontChoice(o.font, appFont) { onChange(o.copy(font = it)) }
    val weights = ShareWeight.entries
    SegmentChoice(stringResource(R.string.lyrics_share_weight), weights.map { stringResource(it.label) }, weights.indexOf(o.weight)) { onChange(o.copy(weight = weights[it])) }
    val aligns = listOf(ShareAlign.LEFT, ShareAlign.CENTER, ShareAlign.RIGHT)
    SegmentChoice(
        stringResource(R.string.lyrics_share_align),
        listOf(stringResource(R.string.lyrics_position_left), stringResource(R.string.lyrics_position_center), stringResource(R.string.lyrics_position_right)),
        aligns.indexOf(o.align),
    ) { onChange(o.copy(align = aligns[it])) }
    if (o.background == ShareBackground.SOLID) {
        val solids = palette.take(5) + listOf(0xFF242424.toInt(), 0xFF121212.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFF5F5F5.toInt())
        ColorChoice(stringResource(R.string.lyrics_share_bg_color), solids, o.solid) { onChange(o.copy(solid = it)) }
    }
    ColorChoice(stringResource(R.string.lyrics_share_text_color), listOf(0xFFFFFFFF.toInt(), 0xFF121212.toInt()) + palette.take(3), o.textColor, stringResource(R.string.lyrics_share_auto)) {
        onChange(o.copy(textColor = it))
    }
}

@Composable
private fun OptionTitle(title: String) {
    Text(title, style = Au.type.label, color = Au.colors.muted, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
}

@Composable
private fun OptionRow(content: @Composable () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { content() }
}

/** The "Otomatis" capsule in front of the colour swatches (the iOS control grey, the accent when chosen). */
@Composable
private fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text,
        style = Au.type.item.copy(fontSize = 14.sp, lineHeight = 18.sp),
        color = if (selected) Au.colors.onAccent else Au.colors.text,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (selected) Au.colors.accent else IosPop.controlFill(Au.colors.dark))
            .clickable(role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
    )
}
