package com.auvalys.music.feature.canvas

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.PlayerPlugin
import com.auvalys.music.core.feature.PlayerSlots
import com.auvalys.music.core.feature.SettingsGroup
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.core.settings.Prefs
import com.auvalys.music.feature.spotify.ConnectIcons
import com.auvalys.music.feature.spotify.SpotifyFeature
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.settings.SwitchRow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object CanvasPrefs {
    /**
     * The old "Animated artwork" switch. Since the performance mode, "Sampul animasi" is its switch; a stored off is
     * carried over into Kustom once (PerfRules.migrate) and then removed. Kept for that and for merges.
     */
    val Enabled = Pref.bool("canvas_enabled", true)

    /** "Animated covers from Spotify" (default on; used only with a Spotify account and Animated artwork on). */
    val Spotify = Pref.bool("canvas_spotify", true)
}

/**
 * Animated covers (FEATURES.md section 20): Spotify Canvas and Apple Music motion artwork over the cover of the full
 * player ([PlayerSlots.artwork]) and in ambient mode, with their two settings.
 */
object CanvasFeature : Feature {
    override val id: String = "canvas"

    @Volatile private var _covers: AnimatedCovers? = null
    val covers: AnimatedCovers get() = _covers ?: error("canvas not started")

    private val _playing = MutableStateFlow(false)

    /** Music is playing in the service (clips loop only while it does). */
    val musicPlaying: StateFlow<Boolean> = _playing.asStateFlow()

    override fun onAppStart(context: Context, graph: AppGraph) {
        _covers = AnimatedCovers(context.applicationContext, graph)
        SpotifyFeature.api.onAccountChange.add { _covers?.onSpotifyAccountChange() }
        PlayerSlots.artwork = { item, modifier -> AnimatedArtwork(item, modifier) }
        // the app's own data saver (Playback settings) also stops animated covers, with the same "mobile data only" rule
        CanvasHooks.appDataSaver = {
            graph.prefs.now(com.auvalys.music.feature.playback.PlaybackPrefs.DataSaver) &&
                (!graph.prefs.now(com.auvalys.music.feature.playback.PlaybackPrefs.DataSaverMobileOnly) || com.auvalys.music.playback.NetworkWatch.metered)
        }
    }

    override fun playerPlugin(): PlayerPlugin =
        object : PlayerPlugin {
            private var listener: Player.Listener? = null
            private var player: ExoPlayer? = null

            override fun onPlayerCreated(context: Context, graph: AppGraph, player: ExoPlayer) {
                val l =
                    object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            _playing.value = isPlaying
                        }
                    }
                player.addListener(l)
                listener = l
                this.player = player
                _playing.value = player.isPlaying
            }

            override fun onPlayerReleased() {
                listener?.let { l -> runCatching { player?.removeListener(l) } }
                listener = null
                player = null
                _playing.value = false
            }
        }

    // no page of its own: the two switches sit in "Pemutar dan audio" > "Lainnya" (old app)

    /** Android older than 10, a low-RAM phone, or under 3 GB of memory. */
    fun weakDevice(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 29) return true
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        if (am.isLowRamDevice) return true
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.totalMem in 1 until 3L * 1024 * 1024 * 1024
    }
}

/**
 * The animated-cover switch of the Look page: "Sampul animasi" itself is one of the performance mode's switches
 * (Performa, FEATURES 25.8); the Spotify one stays here and works while animated covers are on.
 */
@Composable
fun AnimatedCoverRows(prefs: Prefs, highlight: Int?) {
    val enabled = com.auvalys.music.feature.performance.PerfMode.current.animatedCovers
    val connected by SpotifyFeature.connected.collectAsState()
    SwitchRow(
        prefs,
        CanvasPrefs.Spotify,
        R.string.canvas_spotify,
        subtitle = if (!connected) R.string.canvas_spotify_hint else null,
        icon = com.auvalys.music.ui.icons.AuIcons.Gradient,
        highlight = highlight,
        enabled = connected && enabled,
    )
}
