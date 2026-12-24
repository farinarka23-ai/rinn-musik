package com.auvalys.music.feature.appearance

import android.os.Build
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toBitmap
import com.auvalys.music.R
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.core.feature.settingsEntries
import com.auvalys.music.feature.library.LibrarySettings
import com.auvalys.music.graph
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.player.SeekBar
import com.auvalys.music.ui.settings.ActionRow
import com.auvalys.music.ui.settings.AuAlert
import com.auvalys.music.ui.settings.ChoiceRow
import com.auvalys.music.ui.settings.DialogAction
import com.auvalys.music.ui.settings.SettingsRow
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.settings.SwitchRow
import com.auvalys.music.ui.settings.rowTitleStyle
import com.auvalys.music.ui.theme.Au

/** A scrolling settings page body with room for the mini player and bar at the bottom. */
@Composable
internal fun PageColumn(scope: SettingsScope, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = scope.screen.bottomPadding.calculateBottomPadding() + 16.dp), content = content)
}

/**
 * "Tampilan" (spec settings.md 5.1, regrouped): Tema, Ikon aplikasi, Navigasi, Pemutar, Pemutar mini and the library's
 * automatic playlists. "Tema & Warna" is its own page, opened from the first row.
 */
internal object LookPage {
    val entries =
        settingsEntries {
            group(R.string.look_group_theme) {
                row(R.string.look_page_theme)
                row(R.string.look_color)
                row(R.string.look_display_style)
                row(R.string.look_icon_style)
                row(R.string.look_ios_motion)
                row(R.string.look_density)
            }
            group(R.string.settings_sec_app_icon) {
                row(R.string.look_app_icon)
                row(R.string.look_dynamic_icon_colors, R.string.look_dynamic_icon_colors_desc)
            }
            group(R.string.settings_sec_navigation) {
                row(R.string.look_collapse_bar)
                row(R.string.look_slim_bar)
                row(R.string.look_streak_home)
                row(R.string.library_set_grid_size)
            }
            group(R.string.look_group_player) {
                row(R.string.look_player_background)
                row(R.string.look_hide_thumbnail, R.string.look_hide_thumbnail_desc)
                row(R.string.look_full_cover)
                row(R.string.look_crop_art, R.string.look_crop_art_desc)
                row(R.string.look_button_colors)
                row(R.string.look_slider_style)
                row(R.string.look_swipe_song)
                row(R.string.canvas_spotify)
            }
            group(R.string.look_group_mini) {
                row(R.string.look_mini_background)
            }
        }

    @Composable
    fun Content(scope: SettingsScope) {
        val context = LocalContext.current
        val prefs = context.graph.prefs
        val style by prefs.state(LookPrefs.Style)
        val launcher by prefs.state(LookPrefs.LauncherIcon)
        val slider by prefs.state(LookPrefs.Slider)
        val density by prefs.state(LookPrefs.Density)
        var iconDialog by remember { mutableStateOf(false) }
        var sliderDialog by remember { mutableStateOf(false) }
        var densityDialog by remember { mutableStateOf(false) }
        var openThemeAfterCustom by remember { mutableStateOf(false) }
        val glass = style == DisplayStyle.GLASS

        PageColumn(scope) {
            SettingsSection(R.string.look_group_theme) {
                ActionRow(R.string.look_page_theme, icon = AuIcons.Contrast) { scope.screen.open(Route.Settings("look_theme")) }
                ChoiceRow(
                    prefs, LookPrefs.Color, R.string.look_color, ColorMode.entries,
                    { stringResource(when (it) { ColorMode.NEUTRAL -> R.string.look_color_neutral; ColorMode.COVER -> R.string.look_color_cover; ColorMode.CUSTOM -> R.string.look_color_custom }) },
                    icon = AuIcons.Palette,
                    onPicked = {
                        prefs.put(LookPrefs.Color, it)
                        // "Kustom" without an own colour yet opens Tema & Warna once the dialog has closed
                        if (it == ColorMode.CUSTOM && prefs.now(LookPrefs.CustomColor) == 0) openThemeAfterCustom = true
                    },
                )
                if (openThemeAfterCustom) {
                    LaunchedEffect(Unit) {
                        kotlinx.coroutines.delay(150)
                        openThemeAfterCustom = false
                        scope.screen.open(Route.Settings("look_theme"))
                    }
                }
                ChoiceRow(
                    prefs, LookPrefs.Style, R.string.look_display_style, listOf(DisplayStyle.FLAT, DisplayStyle.GLASS),
                    { stringResource(if (it == DisplayStyle.GLASS) R.string.look_style_glass else R.string.look_style_flat) },
                    icon = AuIcons.Layers,
                    // switching to Kaca also picks the iOS icons (the owner's choice); they can be changed again below
                    onPicked = { picked ->
                        if (picked == DisplayStyle.GLASS && style != DisplayStyle.GLASS) prefs.put(LookPrefs.Icons, IconStyle.IOS)
                        prefs.put(LookPrefs.Style, picked)
                    },
                )
                ChoiceRow(prefs, LookPrefs.Icons, R.string.look_icon_style, listOf(IconStyle.LINE, IconStyle.IOS, IconStyle.ROUND), {
                    stringResource(when (it) { IconStyle.LINE -> R.string.look_icons_line; IconStyle.IOS -> R.string.look_icons_ios; IconStyle.ROUND -> R.string.look_icons_round })
                }, icon = AuIcons.Grid)
                SwitchRow(prefs, LookPrefs.IosMotion, R.string.look_ios_motion, icon = AuIcons.GraphicEq)
                // the glass blur, the glass lens and the refresh rate are switches of the performance mode (Performa)
                com.auvalys.music.feature.performance.PerfLinkRow { scope.screen.open(Route.Settings("performance")) }
                SettingsRow(stringResource(R.string.look_density), icon = AuIcons.Scale, onClick = { densityDialog = true }, value = stringResource(densityLabel(density)))
            }
            SettingsSection(R.string.settings_sec_app_icon) {
                SettingsRow(stringResource(R.string.look_app_icon), icon = AuIcons.Apps, onClick = { iconDialog = true }, value = stringResource(LauncherIcons.labelOf(launcher)))
                SwitchRow(prefs, LookPrefs.DynamicIconColors, R.string.look_dynamic_icon_colors, R.string.look_dynamic_icon_colors_desc, icon = AuIcons.Palette)
            }
            SettingsSection(R.string.settings_sec_navigation) {
                if (glass) SwitchRow(prefs, LookPrefs.CollapseNavBar, R.string.look_collapse_bar, icon = AuIcons.NavBar)
                SwitchRow(prefs, LookPrefs.SlimBar, R.string.look_slim_bar, icon = AuIcons.NavBar)
                SwitchRow(prefs, LookPrefs.StreakOnHome, R.string.look_streak_home, icon = AuIcons.Flame)
                LibrarySettings.GridRow(prefs)
            }
            SettingsSection(R.string.look_group_player) {
                ChoiceRow(prefs, LookPrefs.PlayerBg, R.string.look_player_background, PlayerBackground.entries.filter { it != PlayerBackground.BLUR || Build.VERSION.SDK_INT >= 31 }, {
                    stringResource(when (it) { PlayerBackground.THEME -> R.string.look_bg_theme; PlayerBackground.GRADIENT -> R.string.look_bg_gradient; PlayerBackground.BLUR -> R.string.look_bg_blur })
                }, icon = AuIcons.Gradient)
                SwitchRow(prefs, LookPrefs.HideThumbnail, R.string.look_hide_thumbnail, R.string.look_hide_thumbnail_desc, icon = AuIcons.HideImage)
                SwitchRow(prefs, LookPrefs.FullScreenCover, R.string.look_full_cover, icon = AuIcons.Fullscreen)
                SwitchRow(prefs, LookPrefs.CropArt, R.string.look_crop_art, R.string.look_crop_art_desc, icon = AuIcons.Crop)
                ChoiceRow(prefs, LookPrefs.ButtonColors, R.string.look_button_colors, PlayerButtonColors.entries, {
                    stringResource(when (it) { PlayerButtonColors.DEFAULT -> R.string.look_buttons_default; PlayerButtonColors.PRIMARY -> R.string.look_buttons_primary; PlayerButtonColors.TERTIARY -> R.string.look_buttons_tertiary })
                }, icon = AuIcons.Palette)
                SettingsRow(stringResource(R.string.look_slider_style), icon = AuIcons.Equalizer, onClick = { sliderDialog = true }, value = stringResource(sliderLabel(slider)))
                SwitchRow(prefs, LookPrefs.SwipeSong, R.string.look_swipe_song, icon = AuIcons.Swipe)
                com.auvalys.music.feature.canvas.AnimatedCoverRows(prefs, null)
            }
            SettingsSection(R.string.look_group_mini) {
                ChoiceRow(
                    prefs, LookPrefs.MiniBackground, R.string.look_mini_background,
                    MiniPlayerBackground.entries.filter { it != MiniPlayerBackground.BLUR || Build.VERSION.SDK_INT >= 31 },
                    {
                        stringResource(
                            when (it) {
                                MiniPlayerBackground.THEME -> R.string.look_bg_theme
                                MiniPlayerBackground.TRANSPARENT -> R.string.look_bg_transparent
                                MiniPlayerBackground.BLUR -> R.string.look_bg_blur
                                MiniPlayerBackground.GRADIENT -> R.string.look_bg_gradient
                                MiniPlayerBackground.BLACK -> R.string.look_bg_black
                            },
                        )
                    },
                    icon = AuIcons.Gradient,
                    valueAsSubtitle = true,
                )
            }
            Spacer(Modifier.height(12.dp))
        }
        if (iconDialog) LauncherIconDialog { iconDialog = false }
        if (sliderDialog) SliderStyleDialog { sliderDialog = false }
        if (densityDialog) DensityDialog { densityDialog = false }
    }

    fun sliderLabel(s: SliderStyle): Int =
        when (s) {
            SliderStyle.DEFAULT -> R.string.look_slider_default
            SliderStyle.WAVY -> R.string.look_slider_wavy
            SliderStyle.SLIM -> R.string.look_slider_slim
            SliderStyle.SQUIGGLY -> R.string.look_slider_squiggly
            SliderStyle.IOS -> R.string.look_slider_ios
        }

    fun densityLabel(d: UiDensity): Int =
        when (d) {
            UiDensity.LARGE -> R.string.look_density_large
            UiDensity.SLIGHTLY_LARGE -> R.string.look_density_slightly_large
            UiDensity.NATIVE -> R.string.look_density_native
            UiDensity.SLIGHTLY_COMPACT -> R.string.look_density_slightly_compact
            UiDensity.COMPACT -> R.string.look_density_compact
            UiDensity.VERY_COMPACT -> R.string.look_density_very_compact
            UiDensity.ULTRA_COMPACT -> R.string.look_density_ultra_compact
        }
}

/**
 * "Gaya ikon aplikasi": a 4-column grid of the launcher icons, each with a 1 dp grey outline (3 dp ink when marked) and
 * its name (bold when marked); a tap only marks, OK applies.
 */
@Composable
private fun LauncherIconDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val current by prefs.state(LookPrefs.LauncherIcon)
    val dynamic by prefs.state(LookPrefs.DynamicIconColors)
    var picked by remember(current) { mutableStateOf(current) }
    val c = Au.colors
    AuAlert(
        stringResource(R.string.look_app_icon),
        null,
        listOf(
            DialogAction(stringResource(R.string.look_cancel)) {},
            DialogAction(stringResource(R.string.look_ok), main = true) {
                if (picked != current) {
                    prefs.put(LookPrefs.LauncherIcon, picked)
                    LauncherIcons.apply(context, picked, dynamic)
                }
            },
        ),
        onDismiss,
    ) {
        LazyVerticalGrid(GridCells.Fixed(4), modifier = Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(LauncherIcons.all, key = { it.id }) { icon ->
                val bitmap = remember(icon.id) {
                    runCatching { ResourcesCompat.getDrawable(context.resources, icon.mipmap, context.theme)?.toBitmap(144, 144)?.asImageBitmap() }.getOrNull()
                }
                val marked = picked == icon.id
                Column(Modifier.clickable { picked = icon.id }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp))
                            .border(if (marked) 3.dp else 1.dp, if (marked) c.text else c.line, RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (bitmap != null) androidx.compose.foundation.Image(bitmap, null, modifier = Modifier.fillMaxSize().padding(4.dp).clip(RoundedCornerShape(13.dp)))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(icon.label),
                        style = Au.type.caption.copy(fontSize = 11.sp, fontWeight = if (marked) FontWeight.Bold else FontWeight.Normal),
                        color = c.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.look_app_icon_note), style = Au.type.small.copy(fontWeight = FontWeight.Normal), color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

/** "Gaya slider pemutar": no title, a grid of square previews (2 x 2 and the iOS one) of square previews with a label under each; a tap saves; "Batal". */
@Composable
private fun SliderStyleDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val current by prefs.state(LookPrefs.Slider)
    val c = Au.colors
    val glass = Au.look.glass
    AuAlert(null, null, listOf(DialogAction(stringResource(R.string.look_cancel)) {}), onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(listOf(SliderStyle.DEFAULT to 0.35f, SliderStyle.WAVY to 0.5f), listOf(SliderStyle.SLIM to 0.65f, SliderStyle.SQUIGGLY to 0.5f), listOf(SliderStyle.IOS to 0.45f)).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { (s, at) ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp))
                                    .border(1.dp, if (s == current) c.text else c.line, RoundedCornerShape(16.dp))
                                    .clickable {
                                        prefs.put(LookPrefs.Slider, s)
                                        onDismiss()
                                    }
                                    .padding(12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                SeekBar(progress = { at }, playing = true, style = s, glass = glass, active = c.text, rest = c.text.copy(alpha = 0.25f), enabled = false, height = 28.dp)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(LookPage.sliderLabel(s)), style = Au.type.caption, color = c.text)
                        }
                    }
                    // the fifth style ("iOS") sits alone in the last row, as wide as the others
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** "Skala tampilan": no title, a plain list (the current one in the primary colour); a tap saves; "Batal". */
@Composable
private fun DensityDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val current by prefs.state(LookPrefs.Density)
    val c = Au.colors
    AuAlert(null, null, listOf(DialogAction(stringResource(R.string.look_cancel)) {}), onDismiss) {
        UiDensity.entries.forEach { d ->
            Text(
                stringResource(LookPage.densityLabel(d)),
                style = rowTitleStyle().copy(fontWeight = if (d == current) FontWeight.Bold else FontWeight.Normal),
                color = if (d == current) c.accent else c.text,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                    prefs.put(LookPrefs.Density, d)
                    onDismiss()
                }.padding(vertical = 12.dp),
            )
        }
    }
}
