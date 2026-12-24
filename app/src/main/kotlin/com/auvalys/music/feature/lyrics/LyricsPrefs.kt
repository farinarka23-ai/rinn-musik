package com.auvalys.music.feature.lyrics

import com.auvalys.music.core.settings.Pref
import com.auvalys.music.core.settings.Prefs
import com.auvalys.engine.lyrics.FinderSettings
import com.auvalys.engine.lyrics.SourceId

enum class TextPosition { LEFT, CENTER, RIGHT }

/** Every lyrics setting (16.15). Key names are permanent. */
object LyricsPrefs {
    /** Source keys in the user's priority order, joined with ","; empty = default order. */
    val SourceOrder = Pref.string("lyrics_source_order", "")

    /** Keys of the sources the user switched off (every source is on by default, as in the old app). */
    val SourcesOff = Pref.stringSet("lyrics_sources_off", emptySet())

    val Position = Pref.enum("lyrics_text_position", TextPosition.LEFT)
    val BlurOthers = Pref.bool("lyrics_blur_other_lines", true)
    val TapToSeek = Pref.bool("lyrics_tap_to_seek", true)
    val AutoScroll = Pref.bool("lyrics_auto_scroll", true)
    val HideStatusBar = Pref.bool("lyrics_hide_status_bar", false)
    val AgentPositions = Pref.bool("lyrics_agent_positions", true)
    val IntervalDots = Pref.bool("lyrics_interval_dots", true)

    /** Text size in sp (18-32, default 24); the lyrics view scales its type by size / 24. */
    val TextSize = Pref.float("lyrics_text_size", 24f)

    /** Line spacing 1.0-1.6 (default 1.2); the lyrics view scales its line height by spacing / 1.2. */
    val LineSpacing = Pref.float("lyrics_line_spacing", 1.2f)

    /** "Small lyric line in the player". */
    val SmallLine = Pref.bool("lyrics_small_line", true)

    /** "Lyrics on lock screen". */
    val LockScreen = Pref.bool("lyrics_lock_screen", false)

    // romanization (16.14)
    val RomanMain = Pref.bool("lyrics_roman_as_main", false)
    val RomanPerLine = Pref.bool("lyrics_roman_line_by_line", false)
    val RomanLanguages = Pref.stringSet("lyrics_roman_languages", RomanLang.entries.map { it.key }.toSet())

    fun finderSettings(prefs: Prefs): FinderSettings {
        val order = SourceId.normalizeOrder(prefs.now(SourceOrder).split(',').filter { it.isNotBlank() })
        val off = prefs.now(SourcesOff)
        return FinderSettings(order, SourceId.entries.filter { it.alwaysOn || it.key !in off }.toSet())
    }
}

/** Languages romanization can be switched on for, in detection order. */
enum class RomanLang(val key: String) {
    JAPANESE("ja"),
    KOREAN("ko"),
    CHINESE("zh"),
    HINDI("hi"),
    PUNJABI("pa"),
    UKRAINIAN("uk"),
    RUSSIAN("ru"),
    SERBIAN("sr"),
    BULGARIAN("bg"),
    BELARUSIAN("be"),
    KYRGYZ("ky"),
    MACEDONIAN("mk"),
}
