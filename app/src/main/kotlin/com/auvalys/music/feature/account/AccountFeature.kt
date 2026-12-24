package com.auvalys.music.feature.account

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.Account
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.core.feature.SettingsPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/** YouTube Music account: sign-in, account page, sync with the account, history merge, uploads (section 12). */
object AccountFeature : Feature {
    override val id = "account"

    override fun onAppStart(context: Context, graph: AppGraph) {
        YtSession.init(context, graph)
        Connectivity.start(context)
        Account.bridge = YouTubeAccountBridge(graph)
        graph.scope.launch { graph.prefs.flow(AccountPrefs.MoreContent).collect { graph.youtube.innerTube.browseWithLogin = it } }
        PlayReports.start(graph)
        HistoryMerge.watchForeground(graph)
        graph.scope.launch {
            // a background library sync is attempted at start (30 min cooldown) and when the network returns
            delay(3_000)
            AccountSync.maybeAutoSync(graph)
            Connectivity.online.drop(1).filter { it }.collect { AccountSync.maybeAutoSync(graph) }
        }
    }

    override fun screens(): Map<String, FeatureScreen> = AccountScreens.all

    // no settings page of its own: the old app had none (the merge rows live on the backup page)
    override fun settingsPages(): List<SettingsPage> = emptyList()
}
