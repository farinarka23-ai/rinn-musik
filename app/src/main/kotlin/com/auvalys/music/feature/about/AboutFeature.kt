package com.auvalys.music.feature.about

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.core.feature.SettingsGroup
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.music.ui.icons.AuIcons

/**
 * About Auvalys (FEATURES 34.1, DECISIONS 12), the open-source licences list (its row is the last one of "Tentang",
 * docs/LICENCES-AUDIT.md), and crash handling (34.3): a global handler that opens a crash screen with a shareable
 * report. Nothing is ever uploaded.
 */
object AboutFeature : Feature {
    override val id = "about"

    override fun onAppStart(context: Context, graph: AppGraph) {
        CrashHandler.install(context)
    }

    override fun settingsPages(): List<SettingsPage> =
        listOf(
            SettingsPage(
                id = "about",
                group = SettingsGroup.ABOUT,
                title = R.string.settings_part_about,
                icon = AuIcons.Info,
                order = 1000,
                rows = listOf(R.string.update_check, R.string.update_notify, R.string.look_support),
            ) { AboutPage.Content(it) },
            // "Lisensi sumber terbuka", opened from the last row of "Tentang" (not on the hub)
            SettingsPage(
                id = LICENCES_PAGE,
                group = SettingsGroup.ABOUT,
                title = R.string.look_licences,
                icon = AuIcons.Info,
                order = 1001,
                rows = listOf(R.string.look_licences),
            ) { LicencesPage.Content(it) },
        )

    /** Settings page id of the open-source licences list. */
    const val LICENCES_PAGE = "about_licences"

    /** "about" is also a full screen, for the You tab's About row; one component's notices open as their own screen. */
    override fun screens(): Map<String, FeatureScreen> =
        mapOf(
            "about" to FeatureScreen { scope ->
                com.auvalys.music.ui.settings.SettingsPageScaffold(
                    androidx.compose.ui.res.stringResource(R.string.look_about_title),
                    onBack = scope.back,
                    onBackLong = null,
                ) { AboutPage.Content(com.auvalys.music.core.feature.SettingsScope(scope, null)) }
            },
            LicencesPage.SCREEN to FeatureScreen { scope -> LicencesPage.TextScreen(scope) },
        )
}
