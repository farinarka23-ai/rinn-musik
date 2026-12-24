package com.auvalys.music.feature.island

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.SettingsPage

/** Dynamic Island (spec 18): a floating overlay pill over other apps while music plays. */
object IslandFeature : Feature {
    override val id = "island"

    override fun onAppStart(context: Context, graph: AppGraph) {
        IslandController.start(context, graph)
    }

    override fun settingsPages(): List<SettingsPage> = listOf(IslandSettings.page())
}
