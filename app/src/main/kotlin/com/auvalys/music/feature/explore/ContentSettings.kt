package com.auvalys.music.feature.explore

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.SettingsGroup
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.core.feature.settingsEntries
import com.auvalys.music.feature.appearance.YtLanguages
import com.auvalys.music.feature.library.LibrarySettings
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.feature.appearance.StartTab
import com.auvalys.music.graph
import com.auvalys.music.ui.applyLocale
import com.auvalys.music.ui.findActivity
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.ActionRow
import com.auvalys.music.ui.settings.ChoiceDialog
import com.auvalys.music.ui.settings.ChoiceRow
import com.auvalys.music.ui.settings.SettingsRow
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.settings.SwitchRow
import com.auvalys.music.ui.settings.openLinkSettings
import java.util.Locale

/**
 * "Umum" (the first part of the settings hub): languages, content filters, Home, library and playlist behaviour, the
 * artist page and opening YouTube Music links (Android 12+).
 */
internal val GeneralSettingsPage =
    SettingsPage(
        id = "general",
        group = SettingsGroup.GENERAL,
        title = R.string.settings_part_general,
        icon = AuIcons.Settings,
        order = 10,
        entries =
            settingsEntries {
                group(R.string.settings_sec_language) {
                    row(R.string.look_app_language)
                    row(R.string.explore_set_language)
                    row(R.string.explore_set_country)
                }
                group(R.string.settings_sec_content) {
                    row(R.string.explore_set_hide_explicit)
                    row(R.string.explore_set_hide_video)
                    row(R.string.explore_set_hide_search_videos)
                    row(R.string.explore_set_prefer_audio)
                    row(R.string.explore_set_hide_shorts)
                }
                group(R.string.settings_sec_home) {
                    row(R.string.look_default_tab)
                    row(R.string.explore_set_home_random)
                    row(R.string.explore_set_quick_picks)
                }
                group(R.string.settings_sec_library) {
                    row(R.string.library_set_default_tab)
                    row(R.string.library_set_add_position)
                    row(R.string.library_set_top_length)
                    row(R.string.explore_set_stats_playlists, R.string.explore_set_stats_playlists_desc)
                    row(R.string.look_swipe_songs)
                    row(R.string.library_set_swipe_remove)
                }
                group(R.string.explore_set_artist_page) {
                    row(R.string.explore_set_artist_description)
                }
                if (Build.VERSION.SDK_INT >= 31) group(R.string.settings_sec_links) { row(R.string.settings_links_row) }
            },
        content = { GeneralSettings(it) },
    )

@Composable
private fun GeneralSettings(s: SettingsScope) {
    val context = LocalContext.current
    val graph = s.screen.graph
    val prefs = graph.prefs
    val system = stringResource(R.string.explore_set_system)

    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = s.screen.bottomPadding.calculateBottomPadding() + 16.dp)) {
        SettingsSection(R.string.settings_sec_language) {
            AppLanguageRow()
            ChoiceRow(prefs, ContentPrefs.Language, R.string.explore_set_language, listOf("") + YtLanguages.codes, { if (it.isEmpty()) system else YtLanguages.name(it) }, icon = AuIcons.Globe)
            ChoiceRow(prefs, ContentPrefs.Country, R.string.explore_set_country, listOf("") + YtLanguages.countries, { if (it.isEmpty()) system else YtLanguages.countryName(it) }, icon = AuIcons.Location)
        }
        SettingsSection(R.string.settings_sec_content) {
            SwitchRow(prefs, ContentPrefs.HideExplicit, R.string.explore_set_hide_explicit, icon = AuIcons.Explicit)
            SwitchRow(prefs, ContentPrefs.HideVideoSongs, R.string.explore_set_hide_video, icon = AuIcons.SlowVideo)
            SwitchRow(prefs, ContentPrefs.HideSearchVideos, R.string.explore_set_hide_search_videos, icon = AuIcons.Search)
            SwitchRow(prefs, ContentPrefs.PreferAudio, R.string.explore_set_prefer_audio, icon = AuIcons.Music)
            SwitchRow(prefs, ContentPrefs.HideShorts, R.string.explore_set_hide_shorts, icon = AuIcons.HideImage)
        }
        SettingsSection(R.string.settings_sec_home) {
            ChoiceRow(prefs, LookPrefs.DefaultTab, R.string.look_default_tab, StartTab.entries, {
                stringResource(when (it) { StartTab.HOME -> R.string.look_tab_home; StartTab.SEARCH -> R.string.look_tab_search; StartTab.LIBRARY -> R.string.look_tab_library })
            }, icon = AuIcons.NavBar)
            SwitchRow(prefs, ContentPrefs.HomeRandomOrder, R.string.explore_set_home_random, icon = AuIcons.Shuffle)
            ChoiceRow(
                prefs, ContentPrefs.QuickPicks, R.string.explore_set_quick_picks, QuickPicksMode.entries.toList(),
                { stringResource(if (it == QuickPicksMode.QUICK_PICKS) R.string.explore_set_quick_mode else R.string.explore_set_last_song_mode) },
                icon = AuIcons.HomeOutline,
            )
        }
        SettingsSection(R.string.settings_sec_library) {
            LibrarySettings.DefaultChipRow(prefs)
            LibrarySettings.AddPositionRow(prefs)
            LibrarySettings.TopLengthRow(prefs)
            SwitchRow(prefs, ContentPrefs.StatsPlaylists, R.string.explore_set_stats_playlists, R.string.explore_set_stats_playlists_desc, icon = AuIcons.Chart)
            SwitchRow(prefs, LookPrefs.SwipeSongs, R.string.look_swipe_songs, icon = AuIcons.Swipe)
            LibrarySettings.SwipeRemoveRow(prefs)
        }
        SettingsSection(R.string.explore_set_artist_page) {
            SwitchRow(prefs, ContentPrefs.ArtistDescription, R.string.explore_set_artist_description, icon = AuIcons.Info)
        }
        if (Build.VERSION.SDK_INT >= 31) {
            SettingsSection(R.string.settings_sec_links) {
                ActionRow(R.string.settings_links_row, icon = AuIcons.Link) { openLinkSettings(context) }
            }
        }
    }
}

/** "Bahasa aplikasi": the system per-app language page on Android 13+, the in-app list (77 languages) before. */
@Composable
private fun AppLanguageRow() {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val appLang by prefs.state(com.auvalys.music.feature.appearance.ContentPrefs.AppLanguage)
    var open by remember { mutableStateOf(false) }
    val system = stringResource(R.string.look_system_default)
    val modern = Build.VERSION.SDK_INT >= 33
    SettingsRow(
        stringResource(R.string.look_app_language),
        icon = AuIcons.Globe,
        value = if (modern) null else appLang.ifBlank { null }?.let { YtLanguages.name(it) } ?: system,
        onClick = {
            if (modern) {
                val intent = Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:${context.packageName}"))
                runCatching { context.startActivity(intent) }.onFailure { open = true }
            } else {
                open = true
            }
        },
    )
    if (open) {
        ChoiceDialog(
            stringResource(R.string.look_app_language),
            listOf("") + YtLanguages.codes,
            appLang,
            { if (it.isBlank()) system else YtLanguages.name(it) },
            onPick = { tag ->
                prefs.put(com.auvalys.music.feature.appearance.ContentPrefs.AppLanguage, tag)
                context.findActivity()?.let { a ->
                    applyLocale(a, if (tag.isBlank()) null else Locale.forLanguageTag(if (tag == "iw") "he" else tag))
                    a.recreate()
                }
            },
            onDismiss = { open = false },
        )
    }
}
