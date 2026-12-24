package com.auvalys.music.feature.island

import com.auvalys.music.core.settings.Pref
import com.auvalys.music.core.settings.Prefs

enum class IslandStyle { CLASSIC, GLASS, COVER, LIGHT, LIQUID, CUSTOM }

enum class PillContent { COVER_EQ, COVER, EQ, COVER_TITLE, COVER_LYRIC, LYRIC }

enum class EqStyle { BARS, DOTS, WAVE }

enum class EqColor { COVER, WHITE }

enum class GlowColor { COVER, ACCENT, WHITE }

enum class CardLayout { CARD, ROW }

enum class ButtonStyle { FILLED, OUTLINE }

enum class TapAction { EXPAND, OPEN_APP, PLAY_PAUSE }

enum class LongPressAction { DRAG, HIDE }

enum class PositionMode { FLOATING, ATTACHED }

enum class CoverShape { ROUNDED, CIRCLE }

/** Every Dynamic Island setting (18.12). Colours are ARGB ints; 0 = automatic. Key names are permanent. */
object IslandPrefs {
    val Enabled = Pref.bool("island_enabled", false)

    // appearance
    val Style = Pref.enum("island_style", IslandStyle.CLASSIC)
    val Roundness = Pref.float("island_roundness", 100f)
    val Opacity = Pref.float("island_opacity", 100f)
    val CoverBlur = Pref.float("island_cover_blur", 60f)
    val Shine = Pref.float("island_glass_shine", 70f)
    val CustomTop = Pref.int("island_custom_top", 0xFF2A3042.toInt())
    val CustomBottom = Pref.int("island_custom_bottom", 0xFF0B0D13.toInt())
    val TextColor = Pref.int("island_text_color", 0)
    val AccentColor = Pref.int("island_accent_color", 0)

    /** -1 = automatic, 0 = none, 1-4 dp. */
    val BorderWidth = Pref.float("island_border_width", -1f)
    val BorderColor = Pref.int("island_border_color", 0)
    val Glow = Pref.bool("island_glow", true)
    val GlowIntensity = Pref.float("island_glow_intensity", 60f)
    val GlowTint = Pref.enum("island_glow_color", GlowColor.COVER)
    val Shape = Pref.enum("island_cover_shape", CoverShape.ROUNDED)
    val Spin = Pref.bool("island_spin_cover", false)

    // compact pill
    val PillWidth = Pref.float("island_pill_width", 190f)
    val PillHeight = Pref.float("island_pill_height", 38f)
    val Mode = Pref.enum("island_position_mode", PositionMode.FLOATING)
    val Content = Pref.enum("island_pill_content", PillContent.COVER_EQ)
    val FitCamera = Pref.bool("island_fit_camera", false)
    val CameraGap = Pref.float("island_camera_gap", 36f)
    val Equalizer = Pref.enum("island_eq_style", EqStyle.BARS)
    val EqTint = Pref.enum("island_eq_color", EqColor.COVER)

    // expanded card
    val Layout = Pref.enum("island_card_layout", CardLayout.CARD)
    val CardWidth = Pref.float("island_card_width", 360f)
    val SameRoundness = Pref.bool("island_card_same_roundness", true)
    val CardRoundness = Pref.float("island_card_roundness", 100f)
    val CoverSize = Pref.float("island_cover_size", 100f)
    val TextSize = Pref.float("island_text_size", 100f)
    val ShowArtist = Pref.bool("island_show_artist", true)
    val ShowProgress = Pref.bool("island_show_progress", true)
    val ShowLyrics = Pref.bool("island_show_lyrics", true)
    val ShowButtons = Pref.bool("island_show_buttons", true)
    val Buttons = Pref.enum("island_button_style", ButtonStyle.FILLED)

    // behaviour
    val AutoClose = Pref.float("island_auto_close", 4f)
    val Tap = Pref.enum("island_tap", TapAction.EXPAND)
    val LongPress = Pref.enum("island_long_press", LongPressAction.DRAG)
    val Haptics = Pref.bool("island_haptics", true)

    // position and size
    val X = Pref.float("island_x", 0f)
    val Shift = Pref.float("island_shift", 0f)
    val Distance = Pref.float("island_distance", 6f)
    val LandX = Pref.float("island_land_x", Float.NaN)
    val LandDistance = Pref.float("island_land_distance", Float.NaN)
    val Size = Pref.float("island_size", 1f)

    /** Options a preset changes (18.9: colour and glass options only). */
    val presetKeys: List<Pref<*>> =
        listOf(Style, Opacity, Glow, GlowIntensity, GlowTint, EqTint, Equalizer, CustomTop, CustomBottom, TextColor, AccentColor, BorderWidth, BorderColor, CoverBlur, Shine)

    /** Every island option (for "Reset all"). */
    val all: List<Pref<*>> =
        listOf(
            Style, Roundness, Opacity, CoverBlur, Shine, CustomTop, CustomBottom, TextColor, AccentColor, BorderWidth, BorderColor, Glow, GlowIntensity,
            GlowTint, Shape, Spin, PillWidth, PillHeight, Mode, Content, FitCamera, CameraGap, Equalizer, EqTint, Layout, CardWidth, SameRoundness,
            CardRoundness, CoverSize, TextSize, ShowArtist, ShowProgress, ShowLyrics, ShowButtons, Buttons, AutoClose, Tap, LongPress, Haptics, X, Shift,
            Distance, LandX, LandDistance, Size,
        )

    suspend fun <T> reset(prefs: Prefs, pref: Pref<T>) = prefs.set(pref, pref.default)
}

/** A snapshot of all island settings, read once per change. */
data class IslandConfig(
    val enabled: Boolean = false,
    val style: IslandStyle = IslandStyle.CLASSIC,
    val roundness: Float = 100f,
    val opacity: Float = 100f,
    val coverBlur: Float = 60f,
    val shine: Float = 70f,
    val customTop: Int = 0xFF2A3042.toInt(),
    val customBottom: Int = 0xFF0B0D13.toInt(),
    val textColor: Int = 0,
    val accentColor: Int = 0,
    val borderWidth: Float = -1f,
    val borderColor: Int = 0,
    val glow: Boolean = true,
    val glowIntensity: Float = 60f,
    val glowTint: GlowColor = GlowColor.COVER,
    val shape: CoverShape = CoverShape.ROUNDED,
    val spin: Boolean = false,
    val pillWidth: Float = 190f,
    val pillHeight: Float = 38f,
    val mode: PositionMode = PositionMode.FLOATING,
    val content: PillContent = PillContent.COVER_EQ,
    val fitCamera: Boolean = false,
    val cameraGap: Float = 36f,
    val equalizer: EqStyle = EqStyle.BARS,
    val eqTint: EqColor = EqColor.COVER,
    val layout: CardLayout = CardLayout.CARD,
    val cardWidth: Float = 360f,
    val sameRoundness: Boolean = true,
    val cardRoundness: Float = 100f,
    val coverSize: Float = 100f,
    val textSize: Float = 100f,
    val showArtist: Boolean = true,
    val showProgress: Boolean = true,
    val showLyrics: Boolean = true,
    val showButtons: Boolean = true,
    val buttons: ButtonStyle = ButtonStyle.FILLED,
    val autoClose: Float = 4f,
    val tap: TapAction = TapAction.EXPAND,
    val longPress: LongPressAction = LongPressAction.DRAG,
    val haptics: Boolean = true,
    val x: Float = 0f,
    val shift: Float = 0f,
    val distance: Float = 6f,
    val landX: Float = Float.NaN,
    val landDistance: Float = Float.NaN,
    val size: Float = 1f,
) {
    val showsLyricLine: Boolean get() = content == PillContent.COVER_LYRIC || content == PillContent.LYRIC
    val attached: Boolean get() = mode == PositionMode.ATTACHED

    companion object {
        fun read(prefs: Prefs): IslandConfig =
            IslandConfig(
                enabled = prefs.now(IslandPrefs.Enabled),
                style = prefs.now(IslandPrefs.Style),
                roundness = prefs.now(IslandPrefs.Roundness),
                opacity = prefs.now(IslandPrefs.Opacity),
                coverBlur = prefs.now(IslandPrefs.CoverBlur),
                shine = prefs.now(IslandPrefs.Shine),
                customTop = prefs.now(IslandPrefs.CustomTop),
                customBottom = prefs.now(IslandPrefs.CustomBottom),
                textColor = prefs.now(IslandPrefs.TextColor),
                accentColor = prefs.now(IslandPrefs.AccentColor),
                borderWidth = prefs.now(IslandPrefs.BorderWidth),
                borderColor = prefs.now(IslandPrefs.BorderColor),
                glow = prefs.now(IslandPrefs.Glow),
                glowIntensity = prefs.now(IslandPrefs.GlowIntensity),
                glowTint = prefs.now(IslandPrefs.GlowTint),
                shape = prefs.now(IslandPrefs.Shape),
                spin = prefs.now(IslandPrefs.Spin),
                pillWidth = prefs.now(IslandPrefs.PillWidth),
                pillHeight = prefs.now(IslandPrefs.PillHeight),
                mode = prefs.now(IslandPrefs.Mode),
                content = prefs.now(IslandPrefs.Content),
                fitCamera = prefs.now(IslandPrefs.FitCamera),
                cameraGap = prefs.now(IslandPrefs.CameraGap),
                equalizer = prefs.now(IslandPrefs.Equalizer),
                eqTint = prefs.now(IslandPrefs.EqTint),
                layout = prefs.now(IslandPrefs.Layout),
                cardWidth = prefs.now(IslandPrefs.CardWidth),
                sameRoundness = prefs.now(IslandPrefs.SameRoundness),
                cardRoundness = prefs.now(IslandPrefs.CardRoundness),
                coverSize = prefs.now(IslandPrefs.CoverSize),
                textSize = prefs.now(IslandPrefs.TextSize),
                showArtist = prefs.now(IslandPrefs.ShowArtist),
                showProgress = prefs.now(IslandPrefs.ShowProgress),
                showLyrics = prefs.now(IslandPrefs.ShowLyrics),
                showButtons = prefs.now(IslandPrefs.ShowButtons),
                buttons = prefs.now(IslandPrefs.Buttons),
                autoClose = prefs.now(IslandPrefs.AutoClose),
                tap = prefs.now(IslandPrefs.Tap),
                longPress = prefs.now(IslandPrefs.LongPress),
                haptics = prefs.now(IslandPrefs.Haptics),
                x = prefs.now(IslandPrefs.X),
                shift = prefs.now(IslandPrefs.Shift),
                distance = prefs.now(IslandPrefs.Distance),
                landX = prefs.now(IslandPrefs.LandX),
                landDistance = prefs.now(IslandPrefs.LandDistance),
                size = prefs.now(IslandPrefs.Size),
            )
    }
}
