package com.auvalys.music.feature.appearance

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.aspectRatio
import android.content.res.Configuration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.R
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.graph
import com.auvalys.music.ui.components.AuSlider
import com.auvalys.music.ui.components.Chip
import com.auvalys.music.ui.components.PillButton
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AppFont
import com.auvalys.music.ui.theme.CoverColor
import com.auvalys.music.ui.theme.Hsl
import com.auvalys.music.ui.theme.PaletteColors
import com.auvalys.music.ui.theme.argb
import com.auvalys.music.ui.theme.fontFamilyOf
import com.auvalys.music.ui.theme.kustomScheme
import com.auvalys.music.ui.theme.kustomSeed
import com.auvalys.music.ui.theme.rememberKustomBase
import com.auvalys.music.ui.theme.tonalSpot
import kotlin.math.roundToInt

/** The stored "no colour" seed (spec 1.5): the Dinamis tile and the base of the mode circles. */
private val NoColourMarker = Color(0xFFC2623F)

/**
 * "Tema & Warna" (spec settings.md 5.2): an abstract phone mock-up, one card with "Mode tema" (four circles without
 * labels, a divider after System) and "Palet warna" (tiles without labels, a terracotta "Dinamis"), then the
 * self-titled cards "Efek berbayang" and "Font".
 */
internal object ThemePage {
    val rows = listOf(R.string.look_theme_mode, R.string.look_palette, R.string.look_shade, R.string.look_font, R.string.look_font_weight, R.string.look_font_reset)

    private val colorNames =
        listOf(
            R.string.look_c_crimson, R.string.look_c_rose, R.string.look_c_purple, R.string.look_c_deep_purple, R.string.look_c_indigo,
            R.string.look_c_blue, R.string.look_c_sky_blue, R.string.look_c_cyan, R.string.look_c_teal, R.string.look_c_green,
            R.string.look_c_light_green, R.string.look_c_lime, R.string.look_c_yellow, R.string.look_c_amber, R.string.look_c_orange,
            R.string.look_c_deep_orange, R.string.look_c_brown, R.string.look_c_grey, R.string.look_c_blue_grey,
        )

    @Composable
    fun Content(scope: SettingsScope) {
        val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(0.4f).fillMaxHeight().padding(top = com.auvalys.music.ui.settings.LocalSettingsTop.current).padding(16.dp), contentAlignment = Alignment.Center) { PhoneMock(wide = true) }
                Column(Modifier.weight(0.6f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = scope.screen.bottomPadding.calculateBottomPadding())) {
                    com.auvalys.music.ui.settings.SettingsHeaderFirst()
                    Controls()
                }
            }
        } else {
            PageColumn(scope) {
                com.auvalys.music.ui.settings.SettingsHeaderFirst()
                Spacer(Modifier.height(24.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { PhoneMock(wide = false) }
                Spacer(Modifier.height(24.dp))
                Controls()
                Spacer(Modifier.height(140.dp))
            }
        }
    }

    @Composable
    private fun ThemeCard(content: @Composable ColumnScope.() -> Unit) {
        Column(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(com.auvalys.music.ui.settings.SettingsCardShape).background(Au.colors.surface).padding(20.dp),
            content = content,
        )
    }

    @Composable
    private fun CardLabel(text: String) {
        Text(text, style = Au.type.small.copy(fontWeight = FontWeight.SemiBold), color = Au.colors.text)
    }

    @Composable
    private fun ColumnScope.Controls() {
        val prefs = LocalContext.current.graph.prefs
        val c = Au.colors
        val mode by prefs.state(LookPrefs.Theme)
        val colorMode by prefs.state(LookPrefs.Color)
        val custom by prefs.state(LookPrefs.CustomColor)
        val shade by prefs.state(LookPrefs.ShadeEffect)
        val fontId by prefs.state(LookPrefs.Font)
        val weight by prefs.state(LookPrefs.FontWeightShift)

        fun pickMode(m: ThemeMode) {
            prefs.put(LookPrefs.Theme, m)
            // pure black also turns the pure-black mini player on; light and dark turn it off
            when (m) {
                ThemeMode.BLACK -> prefs.put(LookPrefs.MiniBackground, MiniPlayerBackground.BLACK)
                ThemeMode.LIGHT, ThemeMode.DARK -> if (prefs.now(LookPrefs.MiniBackground) == MiniPlayerBackground.BLACK) prefs.put(LookPrefs.MiniBackground, MiniPlayerBackground.THEME)
                ThemeMode.SYSTEM -> {}
            }
        }

        ThemeCard {
            CardLabel(stringResource(R.string.look_theme_mode))
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                ThemeCircle(ThemeMode.SYSTEM, R.string.look_mode_system_a11y, mode, ::pickMode)
                Spacer(Modifier.width(12.dp))
                Box(Modifier.size(1.dp, 32.dp).background(c.line))
                Spacer(Modifier.width(12.dp))
                ThemeCircle(ThemeMode.LIGHT, R.string.look_mode_light_a11y, mode, ::pickMode)
                Spacer(Modifier.width(12.dp))
                ThemeCircle(ThemeMode.DARK, R.string.look_mode_dark_a11y, mode, ::pickMode)
                Spacer(Modifier.width(12.dp))
                ThemeCircle(ThemeMode.BLACK, R.string.look_mode_black_a11y, mode, ::pickMode)
            }
            Spacer(Modifier.height(24.dp))
            CardLabel(stringResource(R.string.look_palette))
            Spacer(Modifier.height(12.dp))
            val systemDark = isSystemInDarkTheme()
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // "Dinamis" = colours from the playing cover
                PaletteTile(stringResource(R.string.look_palette_dynamic), colorMode == ColorMode.COVER, null) { prefs.put(LookPrefs.Color, ColorMode.COVER) }
                PaletteColors.forEachIndexed { i, color ->
                    // the seed's TonalSpot scheme (library default spec version) for the SYSTEM dark state (spec 1.5):
                    // top half onPrimary, bottom left secondary, bottom right tertiary
                    val t = remember(color, systemDark) { tonalSpot(color, systemDark) }
                    PaletteTile(stringResource(colorNames[i]), colorMode == ColorMode.CUSTOM && custom == color.argb(), listOf(t.onPrimary, t.secondary, t.tertiary)) {
                        prefs.put(LookPrefs.CustomColor, color.argb())
                        prefs.put(LookPrefs.Color, ColorMode.CUSTOM)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        ThemeCard {
            CardLabel(stringResource(R.string.look_shade))
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(Shade.OFF to R.string.look_shade_off, Shade.SOFT to R.string.look_shade_soft, Shade.STRONG to R.string.look_shade_strong).forEach { (s, label) ->
                    ShadePreview(s, stringResource(label), shade == s, Modifier.weight(1f)) { prefs.put(LookPrefs.ShadeEffect, s) }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        ThemeCard {
            val font = AppFont.of(fontId)
            val family = remember(font) { fontFamilyOf(font) }
            CardLabel(stringResource(R.string.look_font))
            Spacer(Modifier.height(12.dp))
            val w = FontWeight((400 + weight * 100).coerceIn(100, 900))
            Text("Rinn Music", style = TextStyle(fontFamily = family, fontWeight = FontWeight((700 + weight * 100).coerceIn(100, 900)), fontSize = 28.sp), color = c.text)
            Text(stringResource(R.string.look_font_pangram), style = TextStyle(fontFamily = family, fontWeight = w, fontSize = 16.sp, lineHeight = 22.sp), color = c.text)
            Text("Aa Bb Cc 0123456789", style = TextStyle(fontFamily = family, fontWeight = w, fontSize = 16.sp), color = c.text)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppFont.entries.forEach { f ->
                    val chipFamily = remember(f) { fontFamilyOf(f) }
                    val selected = f == font
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(if (selected) c.surfaceHigher else c.surfaceHigh)
                            .border(if (selected) 1.5.dp else 0.dp, if (selected) c.text else Color.Transparent, RoundedCornerShape(50))
                            .clickable { prefs.put(LookPrefs.Font, f.id) }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) { Text(f.chip, style = TextStyle(fontFamily = chipFamily, fontSize = 14.sp, fontWeight = FontWeight.Medium), color = c.text, maxLines = 1) }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(font.note, style = Au.type.caption.copy(fontWeight = FontWeight.Normal), color = c.muted)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.look_font_weight), style = Au.type.body, color = c.text, modifier = Modifier.weight(1f))
                Text(weightName(weight), style = Au.type.small, color = c.muted)
            }
            AuSlider(weight.toFloat(), { prefs.put(LookPrefs.FontWeightShift, it.roundToInt().coerceIn(-3, 3)) }, valueRange = -3f..3f, steps = 5)
            Row(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.look_weight_thin), style = Au.type.caption, color = c.muted, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.look_weight_thick), style = Au.type.caption, color = c.muted)
            }
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(50)).border(1.dp, c.faint, RoundedCornerShape(50)).clickable {
                    prefs.put(LookPrefs.Font, AppFont.DEFAULT.id)
                    prefs.put(LookPrefs.FontWeightShift, 0)
                },
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.look_font_reset), style = Au.type.button, color = c.text) }
        }
    }

    /** The step names of the old weight line (English, as the old app showed them). */
    private fun weightName(w: Int): String =
        when (w) {
            -3 -> "Thin"
            -2 -> "Light"
            -1 -> "Slightly light"
            1 -> "Medium"
            2 -> "Bold"
            3 -> "Black"
            else -> "Default"
        }
}

/**
 * The old abstract mock-up: header strip with two dots, a primary block, secondary and tertiary blocks, a FAB. Always
 * painted with Warna = Kustom and the stored seed (spec 1.6): the seed's Kustom scheme in the current theme mode and
 * look, or the neutral scheme while no colour is stored (0 or the marker).
 */
@Composable
private fun PhoneMock(wide: Boolean) {
    val c = Au.colors
    val glass = Au.look.glass
    val shape = RoundedCornerShape(if (glass) 22.dp else 12.dp)
    val custom by LocalContext.current.graph.prefs.state(LookPrefs.CustomColor)
    val colorMode by LocalContext.current.graph.prefs.state(LookPrefs.Color)
    // in Sampul the app's own scheme already is the playing cover's (beta 30), so the mock-up shows that
    val seed = if (colorMode == ColorMode.COVER) null else kustomSeed(ColorMode.CUSTOM, custom)
    val scheme =
        if (seed != null) {
            val k = rememberKustomBase(seed, c.dark)
            remember(k, c.dark, c.pureBlack, glass) { kustomScheme(k, c.dark, c.pureBlack, glass) }
        } else {
            // without a stored seed the app's scheme is the neutral one whatever Warna is
            MaterialTheme.colorScheme
        }
    Box(
        Modifier.then(if (wide) Modifier.size(150.dp, 300.dp) else Modifier.size(120.dp, 240.dp))
            .clip(shape).background(scheme.surface).border(1.dp, c.line, shape),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().weight(0.2f).background(scheme.surfaceContainer).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(scheme.primary))
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(10.dp).clip(CircleShape).background(scheme.secondary))
            }
            Column(Modifier.weight(0.8f).padding(10.dp)) {
                Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(8.dp)).background(scheme.primary))
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().weight(0.6f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(scheme.secondary))
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(scheme.tertiary))
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().weight(0.3f), contentAlignment = Alignment.CenterEnd) {
                    Box(Modifier.size(22.dp).clip(CircleShape).background(scheme.primaryContainer))
                }
            }
        }
    }
}

@Composable
private fun ThemeCircle(mode: ThemeMode, a11y: Int, current: ThemeMode, onPick: (ThemeMode) -> Unit) {
    val c = Au.colors
    val context = LocalContext.current
    val selected = mode == current
    val pop = remember { Animatable(if (selected) 1f else 0f) }
    LaunchedEffect(selected) { if (selected) { pop.snapTo(0.3f); pop.animateTo(1f, spring(0.45f, 600f)) } else pop.snapTo(0f) }
    val systemDark = isSystemInDarkTheme()
    // spec 1.6: System = the system's Material You surface on Android 12+ (below: the marker's TonalSpot scheme per
    // the system), Light / Dark = the marker's TonalSpot light / dark surface, Pure black = #000000
    val circle =
        remember(mode, systemDark, context) {
            when (mode) {
                ThemeMode.SYSTEM ->
                    if (android.os.Build.VERSION.SDK_INT >= 31) {
                        if (systemDark) androidx.compose.material3.dynamicDarkColorScheme(context) else androidx.compose.material3.dynamicLightColorScheme(context)
                    } else {
                        tonalSpot(NoColourMarker, systemDark)
                    }
                ThemeMode.LIGHT -> tonalSpot(NoColourMarker, false)
                ThemeMode.DARK -> tonalSpot(NoColourMarker, true)
                ThemeMode.BLACK -> null
            }
        }
    val fill = circle?.surface ?: Color.Black
    val desc = stringResource(a11y)
    Box(
        Modifier.size(48.dp).clip(CircleShape).background(fill)
            .border(if (selected) 2.dp else 1.dp, if (selected) c.text else c.line, CircleShape)
            .clickable { onPick(mode) }
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        val onFill = circle?.onSurface ?: Color.White
        if (mode == ThemeMode.SYSTEM && !selected) Icon(AuIcons.Sync, null, tint = onFill, modifier = Modifier.size(20.dp))
        if (selected) {
            Icon(AuIcons.Check, null, tint = onFill, modifier = Modifier.size(22.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value })
        }
    }
}

@Composable
private fun PaletteTile(name: String, selected: Boolean, tones: List<Color>?, onClick: () -> Unit) {
    val c = Au.colors
    val shape = RoundedCornerShape(8.dp)
    val desc = stringResource(R.string.look_palette_a11y, name)
    Box(
        Modifier.size(48.dp).clip(shape).border(if (selected) 2.dp else 1.dp, if (selected) c.text else c.line, shape).clickable(onClick = onClick).semantics { contentDescription = desc },
    ) {
        if (tones == null) {
            Box(Modifier.fillMaxSize().background(NoColourMarker), contentAlignment = Alignment.Center) {
                Icon(AuIcons.Palette, null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth().background(tones[0]))
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    Box(Modifier.weight(1f).fillMaxHeight().background(tones[1]))
                    Box(Modifier.weight(1f).fillMaxHeight().background(tones[2]))
                }
            }
        }
    }
}

/** A live mini page (portrait, 0.62) with the real wash of the playing cover's colour, a title bar and four rows. */
@Composable
private fun ShadePreview(shade: Shade, label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Au.colors
    val cover = CoverColor.current
    val tint = cover?.let { Hsl.clamp(it, if (c.dark) 0.30f else 0.42f, if (c.dark) 0.50f else 0.62f, 0.60f) } ?: Color(0xFF2F63D9)
    // the same numbers as the pages' wash, so the preview shows what the app gets
    val strength = ShadeLevels.top(shade, c.dark, c.pureBlack) * (cover?.let { ShadeLevels.weight(it) } ?: 1f)
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.62f).clip(shape).background(c.background)
                .border(if (selected) 1.5.dp else 1.dp, if (selected) c.text else c.line, shape),
        ) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(ShadeLevels.reach(shade).coerceAtLeast(0.01f)).background(Brush.verticalGradient(listOf(tint.copy(alpha = strength), Color.Transparent))))
            Column(Modifier.padding(8.dp)) {
                Box(Modifier.size(36.dp, 6.dp).clip(RoundedCornerShape(3.dp)).background(c.text))
                Spacer(Modifier.height(8.dp))
                repeat(4) {
                    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(c.surfaceHigh))
                        Spacer(Modifier.width(5.dp))
                        Column {
                            Box(Modifier.size(30.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(c.text.copy(alpha = 0.7f)))
                            Spacer(Modifier.height(2.dp))
                            Box(Modifier.size(20.dp, 3.dp).clip(RoundedCornerShape(2.dp)).background(c.muted.copy(alpha = 0.5f)))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = Au.type.chip.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium), color = c.text)
    }
}
