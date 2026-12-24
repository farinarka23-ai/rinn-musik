package com.auvalys.music.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.auvalys.music.feature.appearance.ColorMode
import com.auvalys.music.feature.appearance.DisplayStyle
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.feature.appearance.ThemeMode
import com.auvalys.music.graph
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.rememberDynamicColorScheme

/**
 * Auvalys colours. The first ten names are the ones every screen uses; [background] is the page colour, [text] the
 * ink, [muted] secondary text and [faint] hints. In Neutral mode the accent IS the ink (buttons, switches and sliders
 * are drawn in ink).
 */
@Immutable
data class Palette(
    val background: Color = Color(0xFF0C0C0C),
    val surface: Color = Color(0xFF151515),
    val surfaceHigh: Color = Color(0xFF1A1A1A),
    val line: Color = Color(0x1FFFFFFF),
    val text: Color = Color(0xFFF2F2F0),
    val muted: Color = Color(0xFFB0B0B0),
    val faint: Color = Color(0xFF858585),
    val accent: Color = Color(0xFFF2F2F0),
    val accentSoft: Color = Color(0x1FF2F4F7),
    val onAccent: Color = Color(0xFF0C0C0C),
    val surfaceHigher: Color = Color(0xFF262626),
    val scrim: Color = Color(0x8C000000),
    val error: Color = Color(0xFFFF8A80),
    val dark: Boolean = true,
    val pureBlack: Boolean = false,
    /** True when the accent is the ink (Neutral, and Cover while no usable cover colour is known). */
    val neutral: Boolean = true,
    /** Second accent (player button colour "Tertiary"). */
    val tertiary: Color = Color(0xFFBDBDBD),
    /** The playing cover's tint for washes (headers, sheets, dialogs, menus); Unspecified = none. */
    val coverTint: Color = Color.Unspecified,
    /** Sheets, menus and dialogs: the opaque surface-1 pane (tier 3 overlay). */
    val sheet: Color = Color(0xFF151515),
    /** Grouped rows inside a sheet: the control-glass fill laid over the sheet (white 12 % dark; ink 7 % + white 46 % light). */
    val sheetGroup: Color = Color(0xFF1F1F1F),
    /** Text on [error]. */
    val onError: Color = Color(0xFF0B0C0F),
    /** Danger at 12 % laid over the page, opaque. */
    val errorContainer: Color = Color(0xFF281B1D),
)

/**
 * The type scale of the old app at weight shift 0. Roles and their Material slots:
 * [display] = the large page title 34/40 Bold (fixed, never shifted), [hero] = displayMedium 34/38 ExtraBold (hero
 * header titles), [headline] = headlineLarge 28/34 Bold, [playerHeadline] = headlineMedium 24/30 Bold, [title] =
 * headlineSmall 20/26 Bold (section and shelf titles), [pageTitle] = titleLarge 20/26 Bold (top bar titles), [item] =
 * titleMedium 16/22 SemiBold (row titles), [itemSmall] = titleSmall 14/20 SemiBold, [body] = bodyLarge 16/24 Normal,
 * [small] = bodyMedium 14/20 Medium (secondary lines), [caption] = bodySmall 12/16 Medium with tabular digits,
 * [button] = labelLarge 15/20 SemiBold, [chip] = labelMedium 13/16 SemiBold, [label] = labelSmall 11/14 SemiBold.
 * Letter spacing is 0 except the display and 28 sp slots.
 */
@Immutable
data class Type(
    val display: TextStyle = TextStyle(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.4).sp),
    val title: TextStyle = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.ExtraBold),
    val item: TextStyle = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    val body: TextStyle = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal),
    val small: TextStyle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    val label: TextStyle = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold),
    val pageTitle: TextStyle = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold),
    val playerHeadline: TextStyle = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold),
    val itemSmall: TextStyle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    val caption: TextStyle = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
    val button: TextStyle = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    val chip: TextStyle = TextStyle(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold),
    val hero: TextStyle = TextStyle(fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.3).sp),
    val headline: TextStyle = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
)

/** Look settings that many components need while drawing. */
@Immutable
data class LookState(
    val glass: Boolean = true,
    val iosMotion: Boolean = false,
    val material: GlassMaterial = GlassMaterial.FROST,
)

val LocalPalette = staticCompositionLocalOf { Palette() }
val LocalType = staticCompositionLocalOf { Type() }
val LocalLook = staticCompositionLocalOf { LookState() }

object Au {
    val colors: Palette @Composable get() = LocalPalette.current
    val type: Type @Composable get() = LocalType.current
    val look: LookState @Composable get() = LocalLook.current
}

/**
 * The neutral tokens of the old app (spec 1.2): P page, S1 cards / sheets, S2 fields and chips, S3 pressed and
 * selected, Ink, T2 secondary text, T3 hints. Pure black changes only P (#000000) and S1 (the old dark page colour).
 */
internal fun neutralPalette(dark: Boolean, pureBlack: Boolean): Palette =
    if (!dark) {
        val ink = Color(0xFF0E1116)
        Palette(
            background = Color(0xFFF7F7F6),
            surface = Color(0xFFFFFFFF),
            surfaceHigh = Color(0xFFEDEDEC),
            surfaceHigher = Color(0xFFE0E0DF),
            line = ink.copy(alpha = 0.08f),
            text = ink,
            muted = Color(0xFF4A5160),
            faint = Color(0xFF656C7A),
            accent = Color(0xFF1A1A1A),
            accentSoft = Color(0x141A1A1A),
            onAccent = Color.White,
            scrim = ink.copy(alpha = 0.40f),
            error = Color(0xFFC62828),
            dark = false,
            tertiary = Brand.Blue,
            sheet = Color(0xFFFFFFFF),
            // ink 7 % then white 46 % over the white sheet
            sheetGroup = Color(0xFFF6F6F7),
            onError = Color(0xFFFFFFFF),
            errorContainer = Color(0xFFEFDDDF),
        )
    } else if (pureBlack) {
        Palette(
            background = Color(0xFF000000),
            surface = Color(0xFF0B0C0F),
            onAccent = Color(0xFF000000),
            pureBlack = true,
            sheet = Color(0xFF0B0C0F),
            // white 12 % over #0B0C0F
            sheetGroup = Color(0xFF28292C),
            errorContainer = Color(0xFF1F110F),
        )
    } else {
        Palette()
    }

/**
 * The palette for the given settings; [cover] is the playing cover's colour (or null), [kustom] the seed's Material
 * scheme (null without a seed). The neutral tokens stay underneath in every mode (1.5); Kustom only moves the accent
 * family onto the scheme's primary and tertiary.
 */
internal fun paletteFor(dark: Boolean, pureBlack: Boolean, mode: ColorMode, cover: Color?, kustom: androidx.compose.material3.ColorScheme?): Palette {
    val base = neutralPalette(dark, pureBlack)
    val tint = cover?.let { Hsl.clamp(it, 0.35f, 0.55f, 0.55f) } ?: Color.Unspecified
    return when (mode) {
        ColorMode.NEUTRAL -> base
        // Sampul (beta 30): the playing cover is the seed, so the accent family follows the song like a Kustom tile
        // (the owner saw no difference from Netral when only washes and a 6 % sheet tint changed); a cover without a
        // usable colour, or no song, keeps the neutral ink
        ColorMode.COVER -> {
            val k = kustom ?: return base.copy(coverTint = tint)
            base.copy(accent = k.primary, onAccent = k.onPrimary, accentSoft = k.primary.copy(alpha = if (dark) 0.18f else 0.14f), neutral = false, tertiary = k.tertiary, coverTint = tint)
        }
        // without a seed (0 or the marker) Kustom is the neutral palette
        ColorMode.CUSTOM -> {
            val k = kustom ?: return base
            base.copy(accent = k.primary, onAccent = k.onPrimary, accentSoft = k.primary.copy(alpha = if (dark) 0.18f else 0.14f), neutral = false, tertiary = k.tertiary)
        }
    }
}

/** The generated scheme of a Kustom seed (1.5): MaterialKolor 5.0.1, SPEC_2025, TonalSpot, for the resolved dark state. */
@Composable
internal fun rememberKustomBase(seed: Int, dark: Boolean): androidx.compose.material3.ColorScheme =
    rememberDynamicColorScheme(seedColor = Color(seed), isDark = dark, specVersion = ColorSpec.SpecVersion.SPEC_2025, style = PaletteStyle.TonalSpot)

/**
 * A TonalSpot scheme at the library's default spec version (not 2025): the theme page's palette tiles and mode
 * circles (1.5, 1.6).
 */
internal fun tonalSpot(seed: Color, dark: Boolean): androidx.compose.material3.ColorScheme =
    dynamicColorScheme(seedColor = seed, isDark = dark, style = PaletteStyle.TonalSpot)

/** The stored seed of Kustom, or null for "no colour" (0, or the terracotta marker #C2623F). */
internal fun kustomSeed(mode: ColorMode, custom: Int): Int? =
    if (mode != ColorMode.CUSTOM || custom == 0 || (custom and 0xFFFFFF) == 0xC2623F) null else custom

/**
 * The Material scheme of Kustom (1.5): the MaterialKolor scheme [k] of the seed, unchanged except that in Kaca the five
 * container slots become translucent white (dark 3 / 6 / 9 / 12 / 16 %, light 40 / 50 / 60 / 70 / 80 %) and
 * outlineVariant white 18 % (light #1B1916 at 20 %); with pure black, surface and background are #000000.
 */
internal fun kustomScheme(k: androidx.compose.material3.ColorScheme, dark: Boolean, pureBlack: Boolean, glass: Boolean): androidx.compose.material3.ColorScheme {
    var s = k
    if (glass) {
        s =
            if (dark) {
                s.copy(
                    surfaceContainerLowest = Color(0x08FFFFFF),
                    surfaceContainerLow = Color(0x0FFFFFFF),
                    surfaceContainer = Color(0x17FFFFFF),
                    surfaceContainerHigh = Color(0x1FFFFFFF),
                    surfaceContainerHighest = Color(0x29FFFFFF),
                    outlineVariant = Color(0x2EFFFFFF),
                )
            } else {
                s.copy(
                    surfaceContainerLowest = Color(0x66FFFFFF),
                    surfaceContainerLow = Color(0x80FFFFFF),
                    surfaceContainer = Color(0x99FFFFFF),
                    surfaceContainerHigh = Color(0xB3FFFFFF),
                    surfaceContainerHighest = Color(0xCCFFFFFF),
                    outlineVariant = Color(0x331B1916),
                )
            }
    }
    if (pureBlack) s = s.copy(surface = Color.Black, background = Color.Black)
    return s
}

/**
 * The Material 3 line-height handling the old app had: the full line height is kept above the first and below the
 * last line, centred (no trimming), so text boxes, rows and paddings measure as they did there.
 */
private val OldLineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

private fun TextStyle.withFont(family: FontFamily, shift: Int): TextStyle {
    val w = (fontWeight ?: FontWeight.Normal).weight
    return copy(fontFamily = family, fontWeight = FontWeight((w + shift * 100).coerceIn(100, 900)), lineHeightStyle = OldLineHeightStyle)
}

internal fun typeFor(family: FontFamily, shift: Int, heading: FontFamily = family): Type {
    val t = Type()
    return Type(
        // the large page title keeps its Bold 700 whatever the weight shift (spec 2.3)
        display = t.display.withFont(heading, 0),
        hero = t.hero.withFont(heading, shift),
        headline = t.headline.withFont(heading, shift),
        title = t.title.withFont(heading, shift),
        item = t.item.withFont(family, shift),
        body = t.body.withFont(family, shift),
        small = t.small.withFont(family, shift),
        label = t.label.withFont(family, shift),
        pageTitle = t.pageTitle.withFont(heading, shift),
        playerHeadline = t.playerHeadline.withFont(heading, shift),
        itemSmall = t.itemSmall.withFont(family, shift),
        caption = t.caption.withFont(family, shift),
        button = t.button.withFont(family, shift),
        chip = t.chip.withFont(family, shift),
    )
}

@Composable
fun AuvalysTheme(content: @Composable () -> Unit) {
    val prefs = LocalContext.current.graph.prefs
    val themeMode by prefs.state(LookPrefs.Theme)
    val colorMode by prefs.state(LookPrefs.Color)
    val custom by prefs.state(LookPrefs.CustomColor)
    val fontId by prefs.state(LookPrefs.Font)
    val weightShift by prefs.state(LookPrefs.FontWeightShift)
    val style by prefs.state(LookPrefs.Style)
    val ios by prefs.state(LookPrefs.IosMotion)
    val densityChoice by prefs.state(LookPrefs.Density)

    val systemDark = isSystemInDarkTheme()
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.BLACK -> true
    }
    val pureBlack = themeMode == ThemeMode.BLACK
    val cover = if (colorMode == ColorMode.COVER) CoverColor.current else null
    // Kustom (1.5): the MaterialKolor scheme of the seed (SPEC_2025, TonalSpot); every Material slot comes from it,
    // surfaces included; no scheme without a seed (0 or the marker)
    // Sampul: the playing cover's colour is the seed (beta 30)
    val seed = kustomSeed(colorMode, custom) ?: cover?.toArgb()
    val kustom =
        if (seed != null) {
            rememberKustomBase(seed, dark)
        } else {
            null
        }
    val glassStyle = style == DisplayStyle.GLASS
    val palette = remember(dark, pureBlack, colorMode, cover, kustom) { paletteFor(dark, pureBlack, colorMode, cover, kustom) }
    val type = remember(fontId, weightShift) { typeFor(fontFamilyOf(AppFont.of(fontId)), weightShift.coerceIn(-3, 3), if (fontId == "default") FontFamily.Serif else fontFamilyOf(AppFont.of(fontId))) }
    val material = rememberGlassMaterial(style == DisplayStyle.GLASS)
    val look = remember(style, ios, material) { LookState(glass = style == DisplayStyle.GLASS, iosMotion = ios, material = material) }

    val density = LocalDensity.current
    val scale = densityChoice.scale
    val scaled = remember(density, scale) { if (scale == 1f) density else Density(density.density * scale, density.fontScale) }

    // Material slots (spec 1.3): the neutral tokens, the same in both looks; surface = the page, no tonal tint
    val secondary = if (palette.neutral) palette.muted else palette.accent
    val neutralScheme =
        if (dark) {
            darkColorScheme(
                primary = palette.accent, onPrimary = palette.onAccent, primaryContainer = palette.surfaceHigher, onPrimaryContainer = palette.text,
                inversePrimary = palette.background,
                secondary = secondary, onSecondary = palette.background, secondaryContainer = palette.surfaceHigher, onSecondaryContainer = palette.text,
                tertiary = if (palette.neutral) palette.muted else palette.tertiary, onTertiary = palette.background,
                tertiaryContainer = palette.surfaceHigher, onTertiaryContainer = palette.text,
                background = palette.background, onBackground = palette.text, surface = palette.background, onSurface = palette.text,
                surfaceVariant = palette.surfaceHigh, onSurfaceVariant = palette.muted, surfaceTint = Color.Transparent,
                inverseSurface = palette.text, inverseOnSurface = palette.background,
                error = palette.error, onError = palette.onError, errorContainer = palette.errorContainer, onErrorContainer = palette.text,
                outline = palette.faint, outlineVariant = palette.line,
                surfaceDim = palette.background, surfaceBright = palette.surface,
                surfaceContainerLowest = palette.background, surfaceContainerLow = palette.surface, surfaceContainer = palette.surface,
                surfaceContainerHigh = palette.surfaceHigh, surfaceContainerHighest = palette.surfaceHigher,
            )
        } else {
            lightColorScheme(
                primary = palette.accent, onPrimary = palette.onAccent, primaryContainer = palette.surfaceHigher, onPrimaryContainer = palette.text,
                inversePrimary = palette.background,
                secondary = secondary, onSecondary = palette.background, secondaryContainer = palette.surfaceHigher, onSecondaryContainer = palette.text,
                tertiary = if (palette.neutral) palette.muted else palette.tertiary, onTertiary = palette.background,
                tertiaryContainer = palette.surfaceHigher, onTertiaryContainer = palette.text,
                background = palette.background, onBackground = palette.text, surface = palette.background, onSurface = palette.text,
                surfaceVariant = palette.surfaceHigh, onSurfaceVariant = palette.muted, surfaceTint = Color.Transparent,
                inverseSurface = palette.text, inverseOnSurface = palette.background,
                error = palette.error, onError = palette.onError, errorContainer = palette.errorContainer, onErrorContainer = palette.text,
                outline = palette.faint, outlineVariant = palette.line,
                surfaceDim = palette.surfaceHigh, surfaceBright = palette.surface,
                surfaceContainerLowest = palette.background, surfaceContainerLow = palette.surface, surfaceContainer = palette.surface,
                surfaceContainerHigh = palette.surfaceHigh, surfaceContainerHighest = palette.surfaceHigher,
            )
        }
    // Kustom in Kaca: translucent container slots; overlays composite them onto the page so they stay opaque
    val scheme = if (kustom != null) remember(kustom, dark, pureBlack, glassStyle) { kustomScheme(kustom, dark, pureBlack, glassStyle) } else neutralScheme
    // every Material text slot in the app font (spec 2.4)
    val m3Type =
        androidx.compose.material3.Typography(
            displayLarge = type.hero, displayMedium = type.hero, displaySmall = type.headline,
            headlineLarge = type.headline, headlineMedium = type.playerHeadline, headlineSmall = type.title,
            titleLarge = type.pageTitle, titleMedium = type.item, titleSmall = type.itemSmall,
            bodyLarge = type.body, bodyMedium = type.small, bodySmall = type.caption,
            labelLarge = type.button, labelMedium = type.chip, labelSmall = type.label,
        )
    // Material ripples stay (spec 8.1); with iOS-style motion every list gets the rubber-band overscroll (8.6)
    val platformOverscroll = androidx.compose.foundation.LocalOverscrollFactory.current
    CompositionLocalProvider(LocalDensity provides scaled) {
        MaterialTheme(colorScheme = scheme, typography = m3Type, shapes = AuShape.Material) {
            CompositionLocalProvider(
                LocalPalette provides palette,
                LocalType provides type,
                LocalLook provides look,
                androidx.compose.foundation.LocalOverscrollFactory provides (if (ios) RubberBandFactory else platformOverscroll),
                content = content,
            )
        }
    }
}

/** Font sizes for code that needs one directly. */
internal val TabLabelSize: TextUnit = 11.sp
