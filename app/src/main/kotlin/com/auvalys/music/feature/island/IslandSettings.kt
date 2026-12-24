package com.auvalys.music.feature.island

import androidx.compose.ui.unit.sp
import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.auvalys.music.R
import com.auvalys.music.core.feature.SettingsGroup
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.core.settings.Prefs
import com.auvalys.music.feature.lockscreen.OverlayPermission
import com.auvalys.music.graph
import com.auvalys.music.ui.components.AuSlider
import com.auvalys.music.ui.components.AuSwitch
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.ActionRow
import com.auvalys.music.ui.settings.ChevronTrailing
import com.auvalys.music.ui.settings.ChoiceDialog
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The "Dynamic Island & widget" settings page (18.12): every island setting, then the widget group. */
object IslandSettings {
    const val PAGE_ID = "island"

    fun page(): SettingsPage =
        SettingsPage(
            id = PAGE_ID,
            group = SettingsGroup.ISLAND,
            title = R.string.settings_part_island,
            icon = IslandIcon,
            order = 40,
            entries =
                com.auvalys.music.core.feature.settingsEntries {
                    group(R.string.island_title) {
                        row(R.string.island_show, R.string.island_show_sub)
                        row(R.string.island_permission)
                    }
                    group(R.string.island_group_look) {
                        row(R.string.island_style)
                        row(R.string.island_glow, R.string.island_glow_sub)
                    }
                    group(R.string.island_group_pill) { row(R.string.island_content) }
                    group(R.string.island_group_card) { row(R.string.island_layout) }
                    group(R.string.island_group_position) {
                        row(R.string.island_place, R.string.island_place_sub)
                        row(R.string.island_fit_front_camera, R.string.island_fit_front_camera_sub)
                    }
                    group(null) { row(R.string.island_reset_all, R.string.island_reset_all_sub) }
                    group(R.string.settings_sec_widget) { row(R.string.settings_widget_add) }
                },
        ) { scope -> Page(scope) }

    private val IslandIcon =
        androidx.compose.ui.graphics.vector.ImageVector.Builder("island", 24.dp, 24.dp, 24f, 24f).apply {
            path(stroke = androidx.compose.ui.graphics.SolidColor(Color.Black), strokeLineWidth = 1.9f) {
                moveTo(7.5f, 9f)
                horizontalLineTo(16.5f)
                arcToRelative(3f, 3f, 0f, false, true, 0f, 6f)
                horizontalLineTo(7.5f)
                arcToRelative(3f, 3f, 0f, false, true, 0f, -6f)
                close()
            }
        }.build()
}

/** The presets of 18.9 (they change only colour and glass options, after resetting those). */
private enum class Preset(val label: Int) { IPHONE(R.string.island_preset_iphone), GLASS(R.string.island_preset_glass), COLORFUL(R.string.island_preset_colorful), MINIMAL(R.string.island_preset_minimal), LIQUID(R.string.island_preset_liquid), NEON(R.string.island_preset_neon) }

private fun presetConfig(p: Preset, base: IslandConfig): IslandConfig {
    val d = IslandConfig()
    val reset =
        base.copy(
            style = d.style, opacity = d.opacity, glow = d.glow, glowIntensity = d.glowIntensity, glowTint = d.glowTint, eqTint = d.eqTint,
            equalizer = d.equalizer, customTop = d.customTop, customBottom = d.customBottom, textColor = d.textColor, accentColor = d.accentColor,
            borderWidth = d.borderWidth, borderColor = d.borderColor, coverBlur = d.coverBlur, shine = d.shine,
        )
    return when (p) {
        Preset.IPHONE -> reset
        Preset.GLASS -> reset.copy(style = IslandStyle.GLASS, glowIntensity = 35f, glowTint = GlowColor.WHITE, eqTint = EqColor.WHITE, opacity = 96f)
        Preset.COLORFUL -> reset.copy(style = IslandStyle.COVER, glowIntensity = 100f, glowTint = GlowColor.COVER, eqTint = EqColor.WHITE, equalizer = EqStyle.WAVE)
        Preset.MINIMAL -> reset.copy(glow = false)
        Preset.LIQUID -> reset.copy(style = IslandStyle.LIQUID, glow = false, glowIntensity = 45f, glowTint = GlowColor.COVER, eqTint = EqColor.WHITE, coverBlur = 70f, shine = 85f)
        Preset.NEON ->
            reset.copy(
                style = IslandStyle.CUSTOM, customTop = 0xFF0A0F1C.toInt(), customBottom = 0xFF05070D.toInt(), accentColor = 0xFF22E6FF.toInt(),
                borderWidth = 1f, borderColor = 0xFF22E6FF.toInt(), glowIntensity = 80f, glowTint = GlowColor.WHITE, equalizer = EqStyle.WAVE, shine = 40f,
            )
    }
}

private suspend fun applyPreset(prefs: Prefs, c: IslandConfig) {
    prefs.set(IslandPrefs.Style, c.style)
    prefs.set(IslandPrefs.Opacity, c.opacity)
    prefs.set(IslandPrefs.Glow, c.glow)
    prefs.set(IslandPrefs.GlowIntensity, c.glowIntensity)
    prefs.set(IslandPrefs.GlowTint, c.glowTint)
    prefs.set(IslandPrefs.EqTint, c.eqTint)
    prefs.set(IslandPrefs.Equalizer, c.equalizer)
    prefs.set(IslandPrefs.CustomTop, c.customTop)
    prefs.set(IslandPrefs.CustomBottom, c.customBottom)
    prefs.set(IslandPrefs.TextColor, c.textColor)
    prefs.set(IslandPrefs.AccentColor, c.accentColor)
    prefs.set(IslandPrefs.BorderWidth, c.borderWidth)
    prefs.set(IslandPrefs.BorderColor, c.borderColor)
    prefs.set(IslandPrefs.CoverBlur, c.coverBlur)
    prefs.set(IslandPrefs.Shine, c.shine)
}

@Composable
private fun rememberConfig(prefs: Prefs): IslandConfig {
    val snap by prefs.snapshot.collectAsState()
    return remember(snap) { IslandConfig.read(prefs) }
}

@Composable
private fun Page(scope: SettingsScope) {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val saved = rememberConfig(prefs)
    var draft by remember { mutableStateOf<IslandConfig?>(null) }
    val cfg = draft ?: saved
    val h = scope.highlight
    val co = rememberCoroutineScope()
    var granted by remember { mutableStateOf(OverlayPermission.granted(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = OverlayPermission.granted(context) }
    var picker by remember { mutableStateOf<Pair<Pref<Int>, Boolean>?>(null) }
    var placing by remember { mutableStateOf(false) }
    fun <T> put(p: Pref<T>, v: T) = prefs.put(p, v)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(scope.screen.bottomPadding)) {
        SettingsSection(R.string.island_title) {
            Toggle(R.string.island_show, stringResource(R.string.island_show_sub), cfg.enabled, h, icon = AuIcons.Island) { on ->
                put(IslandPrefs.Enabled, on)
                if (on && !OverlayPermission.granted(context)) OverlayPermission.open(context)
            }
            ActionRow(
                R.string.island_permission,
                stringResource(if (granted) R.string.island_permission_ok else R.string.island_permission_missing),
                icon = if (granted) AuIcons.Check else AuIcons.Close,
            ) { OverlayPermission.open(context) }
        }
        // presets: the title is the active preset (or "custom look"), then the chips
        SettingsSection(R.string.island_group_presets) {
            val active = Preset.entries.firstOrNull { presetConfig(it, cfg) == cfg }
            Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 14.dp)) {
                Text(stringResource(active?.label ?: R.string.island_preset_custom), style = com.auvalys.music.ui.settings.rowTitleStyle(), color = Au.colors.text, modifier = Modifier.padding(horizontal = 16.dp))
                Text(stringResource(R.string.island_presets_hint), style = com.auvalys.music.ui.settings.rowSubStyle(), color = Au.colors.muted, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 12.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (p in Preset.entries) {
                        PresetChip(stringResource(p.label), p == active) { co.launch { applyPreset(prefs, presetConfig(p, IslandConfig.read(prefs))) } }
                    }
                }
            }
        }
        // previews
        SettingsSection(R.string.island_group_preview) {
            Text(stringResource(R.string.island_preview_hint), style = com.auvalys.music.ui.settings.rowSubStyle(), color = Au.colors.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp))
        }
        Previews(cfg)
        SettingsSection(R.string.island_group_look) {
            Choice(R.string.island_style, IslandStyle.entries, cfg.style, h, icon = AuIcons.Palette, label = { styleName(it) }, desc = { styleDesc(it) }) { put(IslandPrefs.Style, it) }
            Slide(R.string.island_roundness, cfg.roundness, 0f..100f, 0, "${cfg.roundness.roundToInt()}%", h, AuIcons.Crop, { draft = cfg.copy(roundness = it) }) { put(IslandPrefs.Roundness, it); draft = null }
            Slide(R.string.island_opacity, cfg.opacity, 60f..100f, 0, "${cfg.opacity.roundToInt()}%", h, AuIcons.Contrast, { draft = cfg.copy(opacity = it) }) { put(IslandPrefs.Opacity, it); draft = null }
            if (cfg.style == IslandStyle.LIQUID) {
                Slide(R.string.island_cover_blur, cfg.coverBlur, 0f..100f, 0, "${cfg.coverBlur.roundToInt()}%", h, AuIcons.Contrast, { draft = cfg.copy(coverBlur = it) }) { put(IslandPrefs.CoverBlur, it); draft = null }
            }
            if (cfg.style == IslandStyle.LIQUID || cfg.style == IslandStyle.GLASS) {
                Slide(R.string.island_shine, cfg.shine, 0f..100f, 0, "${cfg.shine.roundToInt()}%", h, AuIcons.Gradient, { draft = cfg.copy(shine = it) }) { put(IslandPrefs.Shine, it); draft = null }
            }
            if (cfg.style == IslandStyle.CUSTOM) {
                ColorRow(R.string.island_top_color, cfg.customTop, h) { picker = IslandPrefs.CustomTop to false }
                ColorRow(R.string.island_bottom_color, cfg.customBottom, h) { picker = IslandPrefs.CustomBottom to false }
            }
            ColorRow(R.string.island_text_color, cfg.textColor, h) { picker = IslandPrefs.TextColor to true }
            ColorRow(R.string.island_accent_color, cfg.accentColor, h, suffix = stringResource(R.string.island_accent_suffix)) { picker = IslandPrefs.AccentColor to true }
            val borderStops = listOf(-1f, 0f, 1f, 2f, 3f, 4f)
            val borderIndex = borderStops.indexOfFirst { it == cfg.borderWidth }.coerceAtLeast(0)
            val borderText =
                when {
                    cfg.borderWidth < 0f -> stringResource(R.string.island_border_auto)
                    cfg.borderWidth == 0f -> stringResource(R.string.island_border_none)
                    else -> stringResource(R.string.island_dp, cfg.borderWidth.toInt())
                }
            Slide(R.string.island_border_width, borderIndex.toFloat(), 0f..5f, 4, borderText, h, AuIcons.Crop, { draft = cfg.copy(borderWidth = borderStops[it.roundToInt().coerceIn(0, 5)]) }) {
                put(IslandPrefs.BorderWidth, borderStops[it.roundToInt().coerceIn(0, 5)])
                draft = null
            }
            if (cfg.borderWidth != 0f) ColorRow(R.string.island_border_color, cfg.borderColor, h) { picker = IslandPrefs.BorderColor to true }
            Toggle(R.string.island_glow, stringResource(R.string.island_glow_sub), cfg.glow, h, icon = AuIcons.Gradient) { put(IslandPrefs.Glow, it) }
            if (cfg.glow) {
                Slide(R.string.island_glow_intensity, cfg.glowIntensity, 0f..100f, 0, "${cfg.glowIntensity.roundToInt()}%", h, AuIcons.Tune, { draft = cfg.copy(glowIntensity = it) }) { put(IslandPrefs.GlowIntensity, it); draft = null }
                Choice(R.string.island_glow_color, GlowColor.entries, cfg.glowTint, h, icon = AuIcons.Palette, label = {
                    stringResource(
                        when (it) {
                            GlowColor.COVER -> R.string.island_glow_cover
                            GlowColor.ACCENT -> R.string.island_glow_accent
                            GlowColor.WHITE -> R.string.island_white
                        },
                    )
                }) { put(IslandPrefs.GlowTint, it) }
            }
            Choice(R.string.island_cover_shape, CoverShape.entries, cfg.shape, h, icon = AuIcons.Album, label = { stringResource(if (it == CoverShape.CIRCLE) R.string.island_shape_circle else R.string.island_shape_rounded) }) { put(IslandPrefs.Shape, it) }
            if (cfg.shape == CoverShape.CIRCLE) Toggle(R.string.island_spin, stringResource(R.string.island_spin_sub), cfg.spin, h, icon = AuIcons.Sync) { put(IslandPrefs.Spin, it) }
        }
        SettingsSection(R.string.island_group_pill) {
            Slide(R.string.island_width, cfg.pillWidth, 80f..320f, 0, stringResource(R.string.island_dp, cfg.pillWidth.roundToInt()), h, AuIcons.Fullscreen, { draft = cfg.copy(pillWidth = it) }) { put(IslandPrefs.PillWidth, it.roundToInt().toFloat()); draft = null }
            Slide(R.string.island_height, cfg.pillHeight, 24f..64f, 0, stringResource(R.string.island_dp, cfg.pillHeight.roundToInt()), h, AuIcons.Tune, { draft = cfg.copy(pillHeight = it) }) { put(IslandPrefs.PillHeight, it.roundToInt().toFloat()); draft = null }
            Choice(R.string.island_mode, PositionMode.entries, cfg.mode, h, icon = AuIcons.LinearScale, label = { stringResource(if (it == PositionMode.ATTACHED) R.string.island_mode_attached else R.string.island_mode_floating) }) { put(IslandPrefs.Mode, it) }
            Choice(R.string.island_content, PillContent.entries, cfg.content, h, icon = AuIcons.Lyrics, label = { contentName(it) }) { put(IslandPrefs.Content, it) }
            // always shown, as in the old app
            Toggle(R.string.island_fit_camera, null, cfg.fitCamera, h, icon = AuIcons.Lyrics) { put(IslandPrefs.FitCamera, it) }
            Slide(R.string.island_camera_gap, cfg.cameraGap, 16f..80f, 0, stringResource(R.string.island_dp, cfg.cameraGap.roundToInt()), h, AuIcons.Tune, { draft = cfg.copy(cameraGap = it) }) { put(IslandPrefs.CameraGap, it.roundToInt().toFloat()); draft = null }
            Choice(R.string.island_eq_style, listOf(EqStyle.BARS, EqStyle.WAVE, EqStyle.DOTS), cfg.equalizer, h, icon = AuIcons.GraphicEq, label = {
                stringResource(
                    when (it) {
                        EqStyle.BARS -> R.string.island_eq_bars
                        EqStyle.WAVE -> R.string.island_eq_wave
                        EqStyle.DOTS -> R.string.island_eq_dots
                    },
                )
            }) { put(IslandPrefs.Equalizer, it) }
            Choice(R.string.island_eq_color, EqColor.entries, cfg.eqTint, h, icon = AuIcons.Equalizer, label = { stringResource(if (it == EqColor.WHITE) R.string.island_white else R.string.island_eq_cover) }) { put(IslandPrefs.EqTint, it) }
        }
        SettingsSection(R.string.island_group_card) {
            Choice(R.string.island_layout, CardLayout.entries, cfg.layout, h, icon = AuIcons.Grid, label = { stringResource(if (it == CardLayout.ROW) R.string.island_layout_row else R.string.island_layout_card) }, desc = { stringResource(if (it == CardLayout.ROW) R.string.island_layout_row_desc else R.string.island_layout_card_desc) }) { put(IslandPrefs.Layout, it) }
            Slide(R.string.island_card_width, cfg.cardWidth, 240f..420f, 0, stringResource(R.string.island_dp, cfg.cardWidth.roundToInt()), h, AuIcons.Fullscreen, { draft = cfg.copy(cardWidth = it) }) { put(IslandPrefs.CardWidth, it.roundToInt().toFloat()); draft = null }
            Toggle(R.string.island_same_roundness, null, cfg.sameRoundness, h, icon = AuIcons.Crop) { on ->
                put(IslandPrefs.SameRoundness, on)
                if (!on) put(IslandPrefs.CardRoundness, cfg.roundness)
            }
            if (!cfg.sameRoundness) Slide(R.string.island_card_roundness, cfg.cardRoundness, 0f..100f, 0, "${cfg.cardRoundness.roundToInt()}%", h, AuIcons.Crop, { draft = cfg.copy(cardRoundness = it) }) { put(IslandPrefs.CardRoundness, it); draft = null }
            Slide(R.string.island_cover_size, cfg.coverSize, 70f..140f, 0, "${cfg.coverSize.roundToInt()}%", h, AuIcons.Album, { draft = cfg.copy(coverSize = it) }) { put(IslandPrefs.CoverSize, it.roundToInt().toFloat()); draft = null }
            Slide(R.string.island_text_size, cfg.textSize, 70f..140f, 0, "${cfg.textSize.roundToInt()}%", h, AuIcons.Lyrics, { draft = cfg.copy(textSize = it) }) { put(IslandPrefs.TextSize, it.roundToInt().toFloat()); draft = null }
            Toggle(R.string.island_show_artist, null, cfg.showArtist, h, icon = AuIcons.Music) { put(IslandPrefs.ShowArtist, it) }
            Toggle(R.string.island_show_progress, stringResource(R.string.island_show_progress_sub), cfg.showProgress && cfg.layout == CardLayout.CARD, h, enabled = cfg.layout == CardLayout.CARD, icon = AuIcons.LinearScale) { put(IslandPrefs.ShowProgress, it) }
            Toggle(R.string.island_show_lyrics, null, cfg.showLyrics, h, icon = AuIcons.Lyrics) { put(IslandPrefs.ShowLyrics, it) }
            Toggle(R.string.island_show_buttons, null, cfg.showButtons, h, icon = AuIcons.Play) { put(IslandPrefs.ShowButtons, it) }
            Choice(R.string.island_button_style, ButtonStyle.entries, cfg.buttons, h, icon = AuIcons.SkipNext, enabled = cfg.showButtons, label = { stringResource(if (it == ButtonStyle.OUTLINE) R.string.island_button_outline else R.string.island_button_filled) }) { put(IslandPrefs.Buttons, it) }
        }
        SettingsSection(R.string.island_group_behaviour) {
            Slide(R.string.island_auto_close, cfg.autoClose, 2f..15f, 12, stringResource(R.string.island_seconds, cfg.autoClose.roundToInt()), h, AuIcons.Timer, { draft = cfg.copy(autoClose = it) }) { put(IslandPrefs.AutoClose, it.roundToInt().toFloat()); draft = null }
            Choice(R.string.island_tap, TapAction.entries, cfg.tap, h, icon = AuIcons.Island, label = {
                stringResource(
                    when (it) {
                        TapAction.EXPAND -> R.string.island_tap_expand
                        TapAction.OPEN_APP -> R.string.island_tap_open
                        TapAction.PLAY_PAUSE -> R.string.island_tap_play
                    },
                )
            }) { put(IslandPrefs.Tap, it) }
            Choice(R.string.island_long_press, LongPressAction.entries, cfg.longPress, h, icon = AuIcons.Drag, label = { stringResource(if (it == LongPressAction.HIDE) R.string.island_long_hide else R.string.island_long_drag) }) { put(IslandPrefs.LongPress, it) }
            Toggle(R.string.island_haptics, null, cfg.haptics, h, icon = AuIcons.Tune) { put(IslandPrefs.Haptics, it) }
        }
        SettingsSection(R.string.island_group_position) {
            ActionRow(R.string.island_place, stringResource(R.string.island_place_sub), icon = AuIcons.Island) { placing = true }
            val xText =
                when {
                    abs(cfg.x) < 0.005f -> stringResource(R.string.island_center)
                    cfg.x < 0 -> stringResource(R.string.island_left_pct, (-cfg.x * 100).roundToInt())
                    else -> stringResource(R.string.island_right_pct, (cfg.x * 100).roundToInt())
                }
            Slide(R.string.island_horizontal, cfg.x, -1f..1f, 0, xText, h, AuIcons.Drag, { v -> draft = cfg.copy(x = if (abs(v) < 0.04f) 0f else v) }) { v ->
                put(IslandPrefs.X, if (abs(v) < 0.04f) 0f else v)
                draft = null
            }
            Slide(R.string.island_shift, cfg.shift, -80f..80f, 0, stringResource(R.string.island_dp, cfg.shift.roundToInt()), h, AuIcons.Drag, { draft = cfg.copy(shift = it.roundToInt().toFloat()) }) { put(IslandPrefs.Shift, it.roundToInt().toFloat()); draft = null }
            // 0 sits in the middle: the left half covers -60..0, the right half 0..700; it snaps to 0 near the middle
            val pos = if (cfg.distance <= 0f) 0.5f + cfg.distance / 120f else 0.5f + cfg.distance / 1400f
            fun fromPos(p: Float): Float {
                if (abs(p - 0.5f) < 0.02f) return 0f
                return if (p < 0.5f) (p - 0.5f) * 120f else (p - 0.5f) * 1400f
            }
            Slide(R.string.island_distance, pos, 0f..1f, 0, stringResource(R.string.island_dp, cfg.distance.roundToInt()), h, AuIcons.Tune, { draft = cfg.copy(distance = fromPos(it).roundToInt().toFloat()) }) {
                put(IslandPrefs.Distance, fromPos(it).roundToInt().toFloat())
                draft = null
            }
            // a 3-stop slider: Kecil / Normal / Besar
            val sizes = listOf(0.85f, 1f, 1.15f)
            val sizeIndex = sizes.indexOfFirst { abs(it - cfg.size) < 0.01f }.let { if (it < 0) 1 else it }
            val sizeText = stringResource(listOf(R.string.island_size_small, R.string.island_size_normal, R.string.island_size_large)[sizeIndex])
            Slide(R.string.island_size, sizeIndex.toFloat(), 0f..2f, 1, sizeText, h, AuIcons.Island, { draft = cfg.copy(size = sizes[it.roundToInt().coerceIn(0, 2)]) }) {
                put(IslandPrefs.Size, sizes[it.roundToInt().coerceIn(0, 2)])
                draft = null
            }
            ActionRow(R.string.island_fit_front_camera, stringResource(R.string.island_fit_front_camera_sub), icon = AuIcons.Island) { fitToCamera(context, prefs, cfg) }
            ActionRow(R.string.island_reset_position, stringResource(R.string.island_reset_position_sub), icon = AuIcons.Restore) {
                co.launch {
                    prefs.set(IslandPrefs.X, 0f)
                    prefs.set(IslandPrefs.Distance, 6f)
                    prefs.set(IslandPrefs.Shift, 0f)
                }
            }
        }
        SettingsSection(R.string.island_group_gestures) {
            // two rows written as row titles, not tappable
            com.auvalys.music.ui.settings.InfoRow(stringResource(R.string.island_help_swipe), icon = AuIcons.Swipe)
            com.auvalys.music.ui.settings.InfoRow(stringResource(R.string.island_help_card), icon = AuIcons.Island)
        }
        SettingsSection(null) {
            ActionRow(R.string.island_reset_all, stringResource(R.string.island_reset_all_sub), icon = AuIcons.Restore) {
                co.launch {
                    val enabled = prefs.now(IslandPrefs.Enabled)
                    for (p in IslandPrefs.all) IslandPrefs.reset(prefs, p)
                    prefs.set(IslandPrefs.Enabled, enabled)
                }
            }
        }
        SettingsSection(R.string.settings_sec_widget) { com.auvalys.music.feature.widget.WidgetPinRow() }
        Spacer(Modifier.height(12.dp))
    }
    picker?.let { (pref, allowAuto) ->
        ColorPicker(stringResource(pickerTitle(pref)), prefs.now(pref), allowAuto, onDismiss = { picker = null }) { v ->
            prefs.put(pref, v)
            picker = null
        }
    }
    if (placing) PlaceEditor(cfg, onDismiss = { placing = false }) { x, d ->
        co.launch {
            prefs.set(IslandPrefs.X, x)
            if (!cfg.attached) prefs.set(IslandPrefs.Distance, d)
            prefs.set(IslandPrefs.Shift, 0f)
        }
        placing = false
    }
}

/** Centres the island on the camera hole and matches its size (18.12). */
private fun fitToCamera(context: android.content.Context, prefs: Prefs, cfg: IslandConfig) {
    val hole = IslandController.cameraHole()
    val (sw, sh) = IslandController.screenSize()
    if (hole == null || sw == 0 || hole.top > sh / 4) {
        Toast.makeText(context, R.string.island_no_cutout, Toast.LENGTH_LONG).show()
        return
    }
    val density = context.resources.displayMetrics.density
    val s = cfg.size
    val holeW = hole.width() / density
    val holeH = hole.height() / density
    val width = maxOf(cfg.pillWidth, (holeW + 70f) / s).coerceIn(80f, 320f)
    val height = ((holeH + 8f) / s).coerceIn(24f, 64f)
    val pillW = width * density * s
    val free = (sw - pillW).coerceAtLeast(1f)
    val left = hole.centerX() - pillW / 2
    val fraction = (left / (free / 2f) - 1f).coerceIn(-1f, 1f)
    val top = hole.top - 4 * density
    val distance = ((top - IslandController.statusBarHeight()) / density).coerceIn(-60f, 700f)
    prefs.put(IslandPrefs.PillWidth, width.roundToInt().toFloat())
    prefs.put(IslandPrefs.PillHeight, height.roundToInt().toFloat())
    prefs.put(IslandPrefs.X, fraction)
    prefs.put(IslandPrefs.Distance, distance.roundToInt().toFloat())
    prefs.put(IslandPrefs.Shift, 0f)
}

@Composable
private fun styleName(s: IslandStyle): String =
    stringResource(
        when (s) {
            IslandStyle.CLASSIC -> R.string.island_style_classic
            IslandStyle.GLASS -> R.string.island_style_glass
            IslandStyle.COVER -> R.string.island_style_cover
            IslandStyle.LIGHT -> R.string.island_style_light
            IslandStyle.LIQUID -> R.string.island_style_liquid
            IslandStyle.CUSTOM -> R.string.island_style_custom
        },
    )

@Composable
private fun styleDesc(s: IslandStyle): String =
    stringResource(
        when (s) {
            IslandStyle.CLASSIC -> R.string.island_style_classic_desc
            IslandStyle.GLASS -> R.string.island_style_glass_desc
            IslandStyle.COVER -> R.string.island_style_cover_desc
            IslandStyle.LIGHT -> R.string.island_style_light_desc
            IslandStyle.LIQUID -> R.string.island_style_liquid_desc
            IslandStyle.CUSTOM -> R.string.island_style_custom_desc
        },
    )

@Composable
private fun contentName(c: PillContent): String =
    stringResource(
        when (c) {
            PillContent.COVER_EQ -> R.string.island_content_cover_eq
            PillContent.COVER -> R.string.island_content_cover
            PillContent.EQ -> R.string.island_content_eq
            PillContent.COVER_TITLE -> R.string.island_content_title
            PillContent.COVER_LYRIC -> R.string.island_content_lyric
            PillContent.LYRIC -> R.string.island_content_lyric_only
        },
    )

// ---- rows (the app's shared row, switch and slider, so this page looks like every other settings page) -----------

@Composable
private fun Toggle(title: Int, subtitle: String?, on: Boolean, highlight: Int?, enabled: Boolean = true, icon: ImageVector? = null, onChange: (Boolean) -> Unit) {
    com.auvalys.music.ui.settings.ToggleRow(stringResource(title), on, { if (enabled) onChange(it) }, subtitle, icon, enabled)
}

/** The old slider row: icon, title, the value under the title and the slider under that; previews follow while dragged. */
@Composable
private fun Slide(title: Int, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, valueText: String, highlight: Int?, icon: ImageVector?, onDrag: (Float) -> Unit, onDone: (Float) -> Unit) {
    var local by remember { mutableFloatStateOf(value) }
    var dragging by remember { mutableStateOf(false) }
    com.auvalys.music.ui.settings.SettingsRow(stringResource(title), valueText, icon) {
        AuSlider(
            value = if (dragging) local else value,
            onValueChange = {
                dragging = true
                local = it
                onDrag(it)
            },
            onValueChangeFinished = {
                dragging = false
                onDone(local)
            },
            valueRange = range,
            steps = steps,
        )
    }
}

/** The old choice row: icon, title, the value as the subtitle, chevron; the chooser has optional descriptions. */
@Composable
private fun <T> Choice(title: Int, options: List<T>, value: T, highlight: Int?, icon: ImageVector? = null, enabled: Boolean = true, label: @Composable (T) -> String, desc: (@Composable (T) -> String)? = null, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    com.auvalys.music.ui.settings.SettingsRow(stringResource(title), label(value), icon, enabled, onClick = { open = true })
    if (open) ChoiceDialog(stringResource(title), options, value, label, onPick = onPick, onDismiss = { open = false }, description = desc)
}

/** The old colour row: palette icon, "Otomatis" or "#RRGGBB" as the subtitle, a 28 dp swatch while a colour is set. */
@Composable
private fun ColorRow(title: Int, color: Int, highlight: Int?, suffix: String? = null, onClick: () -> Unit) {
    val value = if (color == 0) stringResource(R.string.island_auto) else String.format("#%06X", color and 0xFFFFFF)
    com.auvalys.music.ui.settings.SettingsRow(
        stringResource(title),
        if (suffix != null) "$value \u00B7 $suffix" else value,
        AuIcons.Palette,
        onClick = onClick,
        trailing = if (color == 0) null else ({ Box(Modifier.size(28.dp).clip(CircleShape).background(Color(color)).border(1.dp, Au.colors.line, CircleShape)) }),
        chevron = false,
    )
}

private fun pickerTitle(pref: Pref<Int>): Int =
    when (pref) {
        IslandPrefs.CustomTop -> R.string.island_top_color
        IslandPrefs.CustomBottom -> R.string.island_bottom_color
        IslandPrefs.TextColor -> R.string.island_text_color
        IslandPrefs.AccentColor -> R.string.island_accent_color
        else -> R.string.island_border_color
    }

/** A preset chip: a capsule, lighter and bolder when it is the active look. */
@Composable
private fun PresetChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = Au.colors
    Text(
        text,
        style = Au.type.chip.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
        color = if (selected) c.text else c.text.copy(alpha = 0.86f),
        modifier =
            Modifier.clip(RoundedCornerShape(50))
                .background(if (selected) c.surfaceHigher else c.surfaceHigh)
                .then(if (selected) Modifier.border(1.dp, c.text.copy(alpha = 0.10f), RoundedCornerShape(50)) else Modifier)
                .clickable(onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 9.dp),
    )
}

// ---- previews ------------------------------------------------------------------------------------------------------

/** A made-up pink, violet and cyan cover for the previews. */
private fun sampleCover(): Bitmap {
    val b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(b)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = LinearGradient(0f, 0f, 128f, 128f, intArrayOf(0xFFFF5FA2.toInt(), 0xFF8A5CFF.toInt(), 0xFF2FD3E8.toInt()), null, Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, 128f, 128f, p)
    // a soft light spot so the cover reads as a picture (and its turning can be seen)
    p.shader = android.graphics.RadialGradient(44f, 40f, 46f, 0x66FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
    c.drawCircle(44f, 40f, 46f, p)
    return b
}

/** The dark phone-screen box both previews sit in. */
@Composable
private fun PreviewBox(modifier: Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier.clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFF363F54), Color(0xFF1C2230), Color(0xFF10141A))))
            .border(1.dp, Color.White.copy(alpha = 0.32f), shape),
    ) { content() }
}

@Composable
private fun PreviewHeading(text: Int) {
    Text(stringResource(text), style = Au.type.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Au.colors.muted, modifier = Modifier.padding(start = 32.dp, top = 12.dp, bottom = 6.dp))
}

@Composable
private fun Previews(cfg: IslandConfig) {
    val density = LocalDensity.current.density
    val screenRenderer = remember(density) { IslandRenderer(density) }
    val cardRenderer = remember(density) { IslandRenderer(density) }
    val cover = remember { sampleCover() }
    val palette = remember(cover) { CoverPalette.of(cover) }
    val (sw, sh) = IslandController.screenSize().let { if (it.first == 0) 1080 to 2400 else it }
    val status = IslandController.statusBarHeight().takeIf { it > 0 } ?: (24 * density).toInt()
    val dark = Au.colors.dark
    val appAccent = Au.colors.accent.toArgb()
    var open by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(42_000L) }
    var liquidLight by remember { mutableStateOf<Boolean?>(null) }
    val morph = remember { Spring.morph() }
    val page = remember { Spring.page() }
    val since = remember { android.os.SystemClock.uptimeMillis() }
    val tick by produceState(0L) { while (true) withFrameMillis { value = it } }
    LaunchedEffect(open) { morph.animateTo(if (open) 1f else 0f) }
    // the preview closes itself after the auto-close time + 2 s
    LaunchedEffect(open, cfg.autoClose) {
        if (open) {
            delay(((cfg.autoClose + 2) * 1000).toLong())
            open = false
        }
    }
    val title = stringResource(R.string.island_sample_title)
    val artist = stringResource(R.string.island_sample_artist)
    val lyric = stringResource(R.string.island_sample_lyric)
    val screenFrame = remember { IslandFrame() }
    val cardFrame = remember { IslandFrame() }
    val screenGeo = IslandGeometry(cfg, density, sw, sh, status, false)
    val cardGeo = IslandGeometry(cfg, density, sw, sh, status, false, centerX = sw / 2f, topOverride = 0f)
    // the liquid glass of the previews is made in the background, like on the real island
    LaunchedEffect(cfg, dark) {
        if (cfg.style != IslandStyle.LIQUID) {
            for (f in arrayOf(screenFrame, cardFrame)) {
                f.liquidPill = null
                f.liquidCard = null
            }
            liquidLight = null
            return@LaunchedEffect
        }
        delay(90)
        val r = withContext(Dispatchers.Default) { runCatching { LiquidGlass.make(cover, screenGeo, cfg, dark) }.getOrNull() } ?: return@LaunchedEffect
        for (f in arrayOf(screenFrame, cardFrame)) {
            f.liquidPill = r.pill
            f.liquidCard = r.card
            f.liquidMix = 1f
        }
        liquidLight = r.light
    }
    fun fill(f: IslandFrame, m: Float) {
        f.morph = m
        f.now = android.os.SystemClock.uptimeMillis()
        f.playing = playing
        f.eqLevel = if (playing) 1f else 0f
        f.title = title
        f.artist = artist
        f.titleArtist = "$title - $artist"
        f.marqueeFrom = since
        f.cover = cover
        f.colors = IslandColors.resolve(cfg, palette, dark, appAccent, liquidLight)
        f.positionMs = positionMs
        f.durationMs = 200_000
        f.lyric = lyric
        f.lyricFill = lyric.length * 0.45f
        f.lyricsAvailable = true
        f.pageLines[2] = lyric
        f.lyricPage = page.value()
        f.spinDeg = SpinClock.angle()
        f.hasNext = true
    }

    // "On screen": the top of a phone with the status bar hint and the island at its place; tap opens the card
    PreviewHeading(R.string.island_preview_screen)
    BoxWithConstraints(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()) {
        val scale = constraints.maxWidth / sw.toFloat()
        val closedH = max(screenGeo.pillWindow.bottom + 44f * density, 132f * density)
        val openH = max(closedH, screenGeo.card.bottom + 22f * density)
        val shown by animateFloatAsState(if (open) openH else closedH, spring(dampingRatio = 0.92f, stiffness = 200f), label = "previewHeight")
        PreviewBox(Modifier.fillMaxWidth().height(((shown * scale) / density).dp).pointerInput(Unit) { detectTapGestures { open = !open } }) {
            Canvas(Modifier.fillMaxSize()) {
                tick
                // a status bar hint line
                drawRect(Color(0x2EFFFFFF), topLeft = Offset(14f * density, status * scale), size = androidx.compose.ui.geometry.Size(size.width - 28f * density, 1f * density))
                fill(screenFrame, morph.value())
                // in the preview the camera is taken to be at the pill's centre
                screenFrame.holeX = screenGeo.pill.centerX()
                drawIntoCanvas { c ->
                    val n = c.nativeCanvas
                    n.save()
                    n.scale(scale, scale)
                    screenRenderer.draw(n, screenGeo, screenFrame, 0f, 0f, cfg.opacity / 100f)
                    n.restore()
                }
            }
        }
    }

    // "Expanded card": the card alone; play/pause toggles, previous/next jump to 0, the Lyrics button turns the page
    PreviewHeading(R.string.island_preview_card)
    BoxWithConstraints(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp).fillMaxWidth()) {
        val room = constraints.maxWidth - 28f * density
        val s = min(1f, room / cardGeo.card.width())
        val boxH = cardGeo.card.height() * s + 40f * density
        val geoNow by rememberUpdatedState(cardGeo)
        val scaleNow by rememberUpdatedState(s)
        PreviewBox(
            Modifier.fillMaxWidth().height((boxH / density).dp).pointerInput(Unit) {
                detectTapGestures { o ->
                    val g = geoNow
                    val x = (o.x - size.width / 2f) / scaleNow + g.card.centerX()
                    val y = (o.y - size.height / 2f) / scaleNow + g.card.centerY()
                    val r = cardRenderer
                    when {
                        r.hitLyrics.contains(x, y) || (page.target > 0.5f && g.card.contains(x, y)) -> {
                            page.animateTo(if (page.target > 0.5f) 0f else 1f)
                        }
                        r.hitPlay.contains(x, y) -> {
                            playing = !playing
                        }
                        r.hitPrev.contains(x, y) || r.hitNext.contains(x, y) -> {
                            positionMs = 0L
                        }
                    }
                }
            },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                tick
                fill(cardFrame, 1f)
                cardFrame.holeX = Float.NaN
                drawIntoCanvas { c ->
                    val n = c.nativeCanvas
                    n.save()
                    n.translate(size.width / 2f, size.height / 2f)
                    n.scale(s, s)
                    cardRenderer.draw(n, cardGeo, cardFrame, cardGeo.card.centerX(), cardGeo.card.centerY(), cfg.opacity / 100f)
                    n.restore()
                }
            }
        }
    }
}

// ---- colour picker -------------------------------------------------------------------------------------------------

private val SWATCHES =
    listOf(0xFFFFFFFF, 0xFF111114, 0xFF8E8E93, 0xFFFF453A, 0xFFFF9F0A, 0xFFFFD60A, 0xFF30D158, 0xFF22E6FF, 0xFF0A84FF, 0xFF5E5CE6, 0xFFBF5AF2, 0xFFFF375F).map { it.toInt() }

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ColorPicker(title: String, current: Int, allowAuto: Boolean, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val start = if (current == 0) 0xFF0A84FF.toInt() else current
    val hsv = remember { FloatArray(3).also { AColor.colorToHSV(start, it) } }
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    var sat by remember { mutableFloatStateOf(hsv[1]) }
    var value by remember { mutableFloatStateOf(hsv[2]) }
    val color = AColor.HSVToColor(floatArrayOf(hue, sat, value))
    val actions =
        buildList {
            if (allowAuto) add(com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.island_use_auto), reset = true) { onPick(0) })
            add(com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.island_cancel)) {})
            add(com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.island_ok), main = true) { onPick(color or 0xFF000000.toInt()) })
        }
    com.auvalys.music.ui.settings.AuAlert(title, null, actions, onDismiss) {
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SWATCHES.forEach { Swatch(it) { c -> AColor.colorToHSV(c, hsv); hue = hsv[0]; sat = hsv[1]; value = hsv[2] } }
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(12.dp)).background(Color(color)))
        Text(stringResource(R.string.island_hue), style = Au.type.small, color = Au.colors.muted, modifier = Modifier.padding(top = 8.dp))
        AuSlider(hue, { hue = it }, valueRange = 0f..360f)
        Text(stringResource(R.string.island_saturation), style = Au.type.small, color = Au.colors.muted)
        AuSlider(sat, { sat = it })
        Text(stringResource(R.string.island_brightness), style = Au.type.small, color = Au.colors.muted)
        AuSlider(value, { value = it })
    }
}

@Composable
private fun Swatch(c: Int, onPick: (Int) -> Unit) {
    Box(Modifier.size(32.dp).clip(CircleShape).background(Color(c)).border(1.dp, Au.colors.line, CircleShape).clickable { onPick(c) })
}

// ---- place on screen -----------------------------------------------------------------------------------------------

/**
 * A full-screen phone mock: tap or drag puts the pill's centre under the finger; snaps to the centre within 5 % (with a
 * vertical guide line) and to the front camera when the phone reports one; Cancel / OK (OK saves and resets the fine
 * shift); attached, the pill stays at the top.
 */
@Composable
private fun PlaceEditor(cfg: IslandConfig, onDismiss: () -> Unit, onSave: (Float, Float) -> Unit) {
    val density = LocalDensity.current.density
    val renderer = remember(density) { IslandRenderer(density) }
    val (sw, sh) = IslandController.screenSize().let { if (it.first == 0) 1080 to 2400 else it }
    val status = IslandController.statusBarHeight().takeIf { it > 0 } ?: (24 * density).toInt()
    val hole = remember { IslandController.cameraHole()?.takeIf { it.top < sh / 4f } }
    val cover = remember { sampleCover() }
    val palette = remember(cover) { CoverPalette.of(cover) }
    val dark = Au.colors.dark
    var center by remember { mutableStateOf<Offset?>(null) }
    val frame = remember { IslandFrame() }
    val base = IslandGeometry(cfg.copy(shift = 0f), density, sw, sh, status, false)

    /** The pill centre after snapping: to the camera first, then to the middle of the screen. */
    fun snapped(c: Offset): Offset {
        var x = c.x
        var y = c.y
        if (hole != null && abs(x - hole.centerX()) < sw * 0.05f) {
            x = hole.centerX()
            if (abs(y - hole.centerY()) < 24f * density) y = hole.centerY()
        } else if (abs(x - sw / 2f) < sw * 0.05f) {
            x = sw / 2f
        }
        return Offset(x, y)
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Au.colors.background).padding(16.dp)) {
            Text(stringResource(R.string.island_place), style = Au.type.title.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold), color = Au.colors.text)
            Text(stringResource(R.string.island_place_hint), style = Au.type.small, color = Au.colors.muted, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
            PreviewBox(Modifier.weight(1f).fillMaxWidth().aspectRatio(sw.toFloat() / sh, matchHeightConstraintsFirst = true).align(Alignment.CenterHorizontally)) {
                Canvas(
                    Modifier.fillMaxSize()
                        .pointerInput(Unit) { detectTapGestures { o -> center = Offset(o.x / size.width * sw, o.y / size.height * sh) } }
                        .pointerInput(Unit) { detectDragGestures { change, _ -> center = Offset(change.position.x / size.width * sw, change.position.y / size.height * sh) } },
                ) {
                    val scale = size.width / sw
                    val c = center?.let { snapped(it) }
                    val top = c?.let { (it.y - base.pillH / 2).coerceAtLeast(0f) }
                    val geo = IslandGeometry(cfg, density, sw, sh, status, false, centerX = c?.x, topOverride = if (cfg.attached) null else top)
                    if (c != null && c.x == sw / 2f) drawLine(Color(0x66FFFFFF), Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), strokeWidth = 1.5f * density)
                    drawRect(Color(0x2EFFFFFF), topLeft = Offset(0f, status * scale), size = androidx.compose.ui.geometry.Size(size.width, 1f * density))
                    // the front camera, so the pill can be lined up with it
                    if (hole != null) drawCircle(Color(0xFF050506), radius = max(3f * density, min(hole.width(), hole.height()) / 2f * scale), center = Offset(hole.centerX() * scale, hole.centerY() * scale))
                    frame.morph = 0f
                    frame.cover = cover
                    frame.eqLevel = 0f
                    frame.colors = IslandColors.resolve(cfg, palette, dark, 0xFFF2F4F7.toInt())
                    frame.title = ""
                    frame.now = android.os.SystemClock.uptimeMillis()
                    drawIntoCanvas { cv ->
                        cv.nativeCanvas.save()
                        cv.nativeCanvas.scale(scale, scale)
                        renderer.draw(cv.nativeCanvas, geo, frame, 0f, 0f, 1f)
                        cv.nativeCanvas.restore()
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.island_cancel), color = Au.colors.text) }
                TextButton(
                    onClick = {
                        val c = center?.let { snapped(it) } ?: return@TextButton onDismiss()
                        val free = (sw - base.pillW).coerceAtLeast(1f)
                        val fraction = ((c.x - base.pillW / 2) / (free / 2f) - 1f).coerceIn(-1f, 1f)
                        val top = (c.y - base.pillH / 2).coerceAtLeast(0f)
                        val distance = ((top - status) / density).coerceIn(-60f, 700f)
                        onSave(fraction, distance.roundToInt().toFloat())
                    },
                ) { Text(stringResource(R.string.island_ok), color = Au.colors.text) }
            }
        }
    }
}
