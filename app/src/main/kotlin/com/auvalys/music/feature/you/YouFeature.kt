package com.auvalys.music.feature.you

import com.auvalys.music.ui.icons.AuIcons
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.core.feature.SettingsGroup
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.ui.screens.common.YtIcons
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.screens.common.say
import com.auvalys.music.ui.settings.ActionRow
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.settings.SwitchRow
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The You tab, listening history, stats, streak and recap (section 11), and the history rows of "Data" (26.5). */
object YouFeature : Feature {
    override val id = "you"

    override fun onAppStart(context: Context, graph: AppGraph) {
        // the streak and its automatic recovery run without any screen
        Streak.start(graph)
        graph.scope.launch { StatsPlaylists.ensure(graph) }
    }

    override fun screens(): Map<String, FeatureScreen> =
        mapOf(
            YtScreens.YOU to FeatureScreen { YouTab(it) },
            YtScreens.HISTORY to FeatureScreen { HistoryScreen(it) },
            YtScreens.STATS to FeatureScreen { StatsScreen(it) },
            YtScreens.RECAP to FeatureScreen { RecapScreen(it) },
            YtScreens.RECAP_STORY to FeatureScreen { RecapStory(it) },
            YtScreens.FLAMES to FeatureScreen { FlameGallery(it) },
        )
}

/** The history groups of "Data" (spec settings.md 4.5): listening history (with the account merge) and search history. */
internal val PrivacyEntries =
    com.auvalys.music.core.feature.settingsEntries {
        group(R.string.you_listen_group) {
            row(R.string.you_pause_listen)
            row(R.string.you_clear_listen)
            row(R.string.account_merge_history)
            row(R.string.account_merge_now)
        }
        group(R.string.you_search_group) {
            row(R.string.you_pause_search)
            row(R.string.you_clear_search)
        }
        group(null) {
            row(R.string.crash_row_title, R.string.crash_row_summary)
        }
    }

@Composable
internal fun PrivacySections(s: SettingsScope) {
    val graph = s.screen.graph
    val prefs = graph.prefs
    val ui = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(0) }
    SettingsSection(R.string.you_listen_group) {
        SwitchRow(prefs, YouPrefs.PauseListenHistory, R.string.you_pause_listen, icon = AuIcons.History)
        ActionRow(R.string.you_clear_listen, icon = AuIcons.DeleteHistory) { confirm = 1 }
        com.auvalys.music.feature.account.HistoryMergeRows(graph)
    }
    SettingsSection(R.string.you_search_group) {
        SwitchRow(prefs, YouPrefs.PauseSearchHistory, R.string.you_pause_search, icon = AuIcons.SearchOff)
        ActionRow(R.string.you_clear_search, icon = AuIcons.ClearAll) { confirm = 2 }
    }
    // crash reports (docs/spec/UPDATE-CRASH.md 1): the consent row, with its own card
    SettingsSection(null) { com.auvalys.music.feature.about.CrashConsentRow(graph) }
    if (confirm != 0) {
        val which = confirm
        // no title, one question, "Batal" / "OK"; no message afterwards
        com.auvalys.music.ui.settings.ConfirmDialog(
            null,
            stringResource(if (which == 1) R.string.you_clear_listen_question else R.string.you_clear_search_question),
            onConfirm = {
                ui.launch {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            if (which == 1) {
                                graph.db.ytYou().clearPlays()
                                graph.db.ytYou().resetAllTotals()
                                // the account merge never brings back plays up to today
                                prefs.set(YouPrefs.ClearedUpToDay, Days.today())
                                // used recoveries would otherwise keep "played" days without any play
                                Streak.clear(graph)
                            } else {
                                graph.db.searches().clear()
                            }
                        }
                    }
                }
            },
            onDismiss = { confirm = 0 },
        )
    }
}
