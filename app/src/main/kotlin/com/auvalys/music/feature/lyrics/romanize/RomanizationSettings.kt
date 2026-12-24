package com.auvalys.music.feature.lyrics.romanize

import com.auvalys.music.ui.settings.SettingsRow
import com.auvalys.music.ui.icons.AuIcons
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.feature.lyrics.LyricsPrefs
import com.auvalys.music.feature.lyrics.RomanLang
import com.auvalys.music.graph
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.settings.SwitchRow
import com.auvalys.music.ui.theme.Au

/**
 * "Romanisasi" (spec settings.md 4.4): group "Opsi" (only the switches toggle), then the old group reusing the label
 * "Bahasa konten bawaan" with a master row and one row per language, checkboxes at the right.
 */
@Composable
internal fun RomanizationSettings(scope: SettingsScope) {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val on by prefs.state(LyricsPrefs.RomanLanguages)
    val c = Au.colors
    val boxColors = CheckboxDefaults.colors(checkedColor = c.accent, checkmarkColor = c.onAccent, uncheckedColor = c.faint)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(scope.screen.bottomPadding)) {
        SettingsSection(R.string.lyrics_roman_options) {
            SwitchRow(prefs, LyricsPrefs.RomanMain, R.string.lyrics_roman_as_main, icon = AuIcons.Queue, onlySwitch = true)
            SwitchRow(prefs, LyricsPrefs.RomanPerLine, R.string.lyrics_roman_per_line, icon = AuIcons.Info, onlySwitch = true)
        }
        SettingsSection(R.string.lyrics_roman_languages) {
            val all = RomanLang.entries.map { it.key }.toSet()
            val state =
                when {
                    on.containsAll(all) -> ToggleableState.On
                    on.isEmpty() -> ToggleableState.Off
                    else -> ToggleableState.Indeterminate
                }
            SettingsRow(
                stringResource(R.string.lyrics_roman_all),
                icon = AuIcons.Info,
                trailing = { TriStateCheckbox(state, { prefs.put(LyricsPrefs.RomanLanguages, if (state == ToggleableState.On) emptySet() else all) }, colors = boxColors) },
            )
            for (lang in oldOrder) {
                val checked = lang.key in on
                SettingsRow(
                    languageName(lang),
                    icon = AuIcons.Globe,
                    trailing = { Checkbox(checked, { prefs.put(LyricsPrefs.RomanLanguages, if (checked) on - lang.key else on + lang.key) }, colors = boxColors) },
                )
            }
        }
    }
}

/** The order of the old page (Russian before Ukrainian). */
private val oldOrder =
    listOf(
        RomanLang.JAPANESE, RomanLang.KOREAN, RomanLang.CHINESE, RomanLang.HINDI, RomanLang.PUNJABI, RomanLang.RUSSIAN,
        RomanLang.UKRAINIAN, RomanLang.SERBIAN, RomanLang.BULGARIAN, RomanLang.BELARUSIAN, RomanLang.KYRGYZ, RomanLang.MACEDONIAN,
    )

@Composable
private fun languageName(l: RomanLang): String =
    stringResource(
        when (l) {
            RomanLang.JAPANESE -> R.string.lyrics_roman_ja
            RomanLang.KOREAN -> R.string.lyrics_roman_ko
            RomanLang.CHINESE -> R.string.lyrics_roman_zh
            RomanLang.HINDI -> R.string.lyrics_roman_hi
            RomanLang.PUNJABI -> R.string.lyrics_roman_pa
            RomanLang.UKRAINIAN -> R.string.lyrics_roman_uk
            RomanLang.RUSSIAN -> R.string.lyrics_roman_ru
            RomanLang.SERBIAN -> R.string.lyrics_roman_sr
            RomanLang.BULGARIAN -> R.string.lyrics_roman_bg
            RomanLang.BELARUSIAN -> R.string.lyrics_roman_be
            RomanLang.KYRGYZ -> R.string.lyrics_roman_ky
            RomanLang.MACEDONIAN -> R.string.lyrics_roman_mk
        },
    )
