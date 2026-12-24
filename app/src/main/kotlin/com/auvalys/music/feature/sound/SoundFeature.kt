package com.auvalys.music.feature.sound

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.core.feature.PlayerAction
import com.auvalys.music.feature.playback.PlaybackDialogs
import com.auvalys.music.feature.playback.PlaybackIcons
import com.auvalys.music.feature.sound.eq.AutoEqScreen
import com.auvalys.music.feature.sound.eq.EqStore
import com.auvalys.music.feature.sound.eq.EqualizerScreen
import com.auvalys.music.graph
import com.auvalys.music.playback.PlaybackHub
import com.auvalys.music.ui.nav.Route

/**
 * Sound: the equalizer (screens "equalizer" and "equalizer_autoeq"), sound styles, normalization and silence
 * skipping. The processing itself is [SoundChain], placed in every player by the playback service.
 */
object SoundFeature : Feature {
    override val id = "sound"

    /** Opens the equalizer (from the You tab or the player menu; the caller collapses an expanded player). */
    val EqualizerRoute = Route.Feature("equalizer")

    override fun onAppStart(context: Context, graph: AppGraph) {
        EqStore.init(context, graph)
        SoundEngine.start(graph)
    }

    override fun screens(): Map<String, FeatureScreen> =
        mapOf(
            "equalizer" to FeatureScreen { EqualizerScreen(it) },
            "equalizer_autoeq" to FeatureScreen { AutoEqScreen(it) },
        )

    override fun playerActions(): List<PlayerAction> =
        listOf(
            PlayerAction(
                id = "equalizer",
                icon = PlaybackIcons.Equalizer,
                label = R.string.sound_action_eq,
                active = {
                    val on by EqStore.enabled.collectAsState()
                    on
                },
                onClick = { ctx -> ctx.open(EqualizerRoute) },
            ),
            PlayerAction(
                id = "sound_style",
                icon = PlaybackIcons.Style,
                label = R.string.sound_style_title,
                active = {
                    val style by LocalContext.current.graph.prefs.state(SoundPrefs.Style)
                    style != SoundStyle.NORMAL
                },
                onClick = { PlaybackDialogs.open = PlaybackDialogs.Kind.STYLE },
            ),
            PlayerAction(
                id = "system_equalizer",
                icon = PlaybackIcons.SystemEq,
                label = R.string.sound_action_system_eq,
                onClick = { ctx ->
                    // does nothing harmful when there is no panel; says so
                    if (!ctx.player.openSystemEqualizer(ctx.context)) PlaybackHub.message(ctx.context.getString(R.string.playback_msg_no_system_eq))
                },
            ),
        )
}
