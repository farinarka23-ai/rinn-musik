package com.auvalys.music.core.feature

/**
 * Every feature of the app. Add your feature object here (one line); the order matters for audio processors and for
 * Home sections.
 */
object Features {
    val all: List<Feature> by lazy {
        listOf<Feature>(
            // feature objects are listed here
            com.auvalys.music.feature.performance.PerfFeature,
            com.auvalys.music.feature.library.LibraryFeature,
            com.auvalys.music.feature.account.AccountFeature,
            com.auvalys.music.feature.explore.ExploreFeature,
            com.auvalys.music.ui.screens.home.HomeFeature,
            com.auvalys.music.ui.screens.pages.PagesFeature,
            com.auvalys.music.feature.podcasts.PodcastsFeature,
            com.auvalys.music.feature.you.YouFeature,
            com.auvalys.music.feature.sound.SoundFeature,
            com.auvalys.music.feature.playback.PlaybackFeature,
            com.auvalys.music.feature.spotify.SpotifyFeature,
            com.auvalys.music.feature.canvas.CanvasFeature,
            com.auvalys.music.feature.ambient.AmbientFeature,
            com.auvalys.music.feature.imports.ImportsFeature,
            com.auvalys.music.feature.sync.SyncFeature,
            com.auvalys.music.feature.appearance.AppearanceFeature,
            com.auvalys.music.feature.about.AboutFeature,
            com.auvalys.music.feature.about.CrashFeature,
            com.auvalys.music.feature.poster.PosterFeature,
            com.auvalys.music.feature.share.ShareFeature,
            com.auvalys.music.feature.widget.WidgetFeature,
            com.auvalys.music.feature.recognition.RecognitionFeature,
            com.auvalys.music.feature.update.UpdateFeature,
            com.auvalys.music.feature.lyrics.LyricsFeature,
            com.auvalys.music.feature.chord.ChordFeature,
            com.auvalys.music.feature.island.IslandFeature,
            com.auvalys.music.feature.lockscreen.LockScreenFeature,
            com.auvalys.music.feature.temu.TemuFeature,
            com.auvalys.music.feature.live.LiveFeature,
            com.auvalys.music.feature.account.auvalys.AuvalysAccountFeature,
            com.auvalys.music.feature.seal.SealFeature,
        )
    }

    fun settingsPages(): List<SettingsPage> = all.flatMap { it.settingsPages() }.sortedWith(compareBy({ it.group.ordinal }, { it.order }))

    fun screen(id: String): FeatureScreen? = all.firstNotNullOfOrNull { it.screens()[id] }

    fun playerActions(): List<PlayerAction> = all.flatMap { it.playerActions() }

    fun playerPlugins(): List<PlayerPlugin> = all.mapNotNull { it.playerPlugin() }

    fun homeSections(): List<HomeSection> = all.flatMap { it.homeSections() }
}
