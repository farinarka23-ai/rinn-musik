package com.auvalys.music.feature.appearance

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.SettingsGroup
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.music.ui.ACTION_OPEN_LIBRARY
import com.auvalys.music.ui.ACTION_OPEN_SEARCH
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.icons.IconFamily
import com.auvalys.engine.net.YtLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Look and style (FEATURES 25), the general settings pages (language and content, privacy; FEATURES 26; the Storage
 * page is the library feature's) and
 * the start-up work they need: icon family, content language of YouTube requests.
 */
object AppearanceFeature : Feature {
    override val id = "appearance"

    override fun onAppStart(context: Context, graph: AppGraph) {
        val prefs = graph.prefs
        graph.scope.launch { runCatching { publishShortcuts(context) } }
        // the first screen needs the settings file anyway; reading it here avoids a flash of the wrong icon family
        runCatching {
            IconFamily.style = if (prefs.now(LookPrefs.IconsPicked) == null) LookPrefs.defaultIcons(prefs.now(LookPrefs.Style)) else prefs.now(LookPrefs.Icons)
        }
        // icons nobody picked follow the look once and are stored: iOS in Kaca, Bulat in Datar (FEATURES 25)
        graph.scope.launch {
            runCatching {
                prefs.update { p -> if (LookPrefs.IconsPicked.read(p) == null) LookPrefs.Icons.write(p, LookPrefs.defaultIcons(LookPrefs.Style.read(p))) }
            }
        }
        // ambient mode draws glass or flat like the rest of the app
        com.auvalys.music.feature.ambient.AmbientHooks.glass = { runCatching { prefs.now(LookPrefs.Style) == DisplayStyle.GLASS }.getOrDefault(true) }
        graph.scope.launch {
            prefs.flow(LookPrefs.Icons).collect { style -> withContext(Dispatchers.Main) { IconFamily.style = style } }
        }
        // the glass blur's first-start default is the performance mode's Otomatis now (FEATURES 25.8)
        graph.scope.launch {
            // "Dynamic icon colors" swaps the Default launcher icon for its solid-colour copy
            combine(prefs.flow(LookPrefs.LauncherIcon), prefs.flow(LookPrefs.DynamicIconColors)) { i, d -> i to d }.drop(1).collect { (icon, dynamic) ->
                LauncherIcons.apply(context, icon, dynamic)
            }
        }
        graph.scope.launch {
            // one rule for the language of YouTube's answers (Android's "in" for Indonesian made it English)
            combine(prefs.flow(ContentPrefs.Language), prefs.flow(ContentPrefs.Country)) { l, c -> l to c }.collect { (lang, country) ->
                graph.youtube.innerTube.locale = com.auvalys.music.feature.explore.ExploreFeature.localeFor(lang.trim(), country.trim())
            }
        }
    }

    /** Launcher shortcuts "Search" and "Library" (they open that tab for this launch). */
    private fun publishShortcuts(context: Context) {
        fun shortcut(id: String, label: Int, icon: Int, action: String) =
            ShortcutInfoCompat.Builder(context, id)
                .setShortLabel(context.getString(label))
                .setIcon(IconCompat.createWithResource(context, icon))
                .setIntent(Intent(action).setClassName(context.packageName, "com.auvalys.music.MainActivity"))
                .build()
        ShortcutManagerCompat.setDynamicShortcuts(
            context,
            listOf(
                shortcut("search", R.string.look_tab_search, R.drawable.look_shortcut_search, ACTION_OPEN_SEARCH),
                shortcut("library", R.string.look_tab_library, R.drawable.look_shortcut_library, ACTION_OPEN_LIBRARY),
            ),
        )
    }

    override fun settingsPages(): List<SettingsPage> =
        listOf(
            SettingsPage(
                id = "look",
                group = SettingsGroup.LOOK,
                title = R.string.settings_part_look,
                icon = AuIcons.Palette,
                order = 10,
                entries = LookPage.entries,
            ) { LookPage.Content(it) },
            SettingsPage(
                id = "look_theme",
                group = SettingsGroup.LOOK,
                title = R.string.look_page_theme,
                icon = AuIcons.Contrast,
                order = 11,
                rows = ThemePage.rows,
            ) { ThemePage.Content(it) },
        )
}
