package com.auvalys.music.core.feature

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import com.auvalys.music.AppGraph
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.components.ItemActions

/**
 * How a feature plugs into the app without editing shared files. Every feature has one object implementing this, and
 * one line in [Features.all]. All members are optional.
 */
interface Feature {
    val id: String

    /** Called once from Application.onCreate (main thread). Keep it fast; start work in [AppGraph.scope]. */
    fun onAppStart(context: Context, graph: AppGraph) {}

    /** Pages shown in Settings (Pengaturan). */
    fun settingsPages(): List<SettingsPage> = emptyList()

    /** Full screens this feature can open with `Route.Feature(screenId, args)`. */
    fun screens(): Map<String, FeatureScreen> = emptyMap()

    /** Hooks into the playback service (audio effects, data sources, listeners). */
    fun playerPlugin(): PlayerPlugin? = null

    /** Extra buttons on the full-screen player (sleep timer, equalizer, poster, ...). */
    fun playerActions(): List<PlayerAction> = emptyList()

    /** Sections added to the top of Home (e.g. "Diputar terakhir"), in order. */
    fun homeSections(): List<HomeSection> = emptyList()
}

/** Context every feature screen gets. */
class ScreenScope(
    val graph: AppGraph,
    val player: PlayerConnection,
    val actions: ItemActions,
    val args: Map<String, String>,
    val open: (com.auvalys.music.ui.nav.Route) -> Unit,
    val back: () -> Unit,
    val entry: com.auvalys.music.ui.nav.Entry,
    /** Space to leave at the bottom for the mini player and tabs. */
    val bottomPadding: androidx.compose.foundation.layout.PaddingValues,
)

fun interface FeatureScreen {
    @Composable
    fun Content(scope: ScreenScope)
}

class PlayerAction(
    val id: String,
    val icon: ImageVector,
    val label: Int,
    /** Shown highlighted (e.g. a sleep timer is running). */
    val active: @Composable (PlayerConnection) -> Boolean = { false },
    val onClick: (ActionContext) -> Unit,
)

class ActionContext(val context: Context, val graph: AppGraph, val player: PlayerConnection, val open: (com.auvalys.music.ui.nav.Route) -> Unit)

fun interface HomeSection {
    @Composable
    fun Content(scope: ScreenScope)
}

/**
 * Hooks into [com.auvalys.music.playback.PlaybackService]. Processors run in the order features are listed; data source
 * wrappers are applied outermost-last.
 */
interface PlayerPlugin {
    fun audioProcessors(context: Context, graph: AppGraph): List<AudioProcessor> = emptyList()

    /** Wraps the source songs are read from, e.g. to read downloaded songs from disk first. */
    fun wrapDataSource(context: Context, graph: AppGraph, upstream: DataSource.Factory): DataSource.Factory = upstream

    fun onPlayerCreated(context: Context, graph: AppGraph, player: ExoPlayer) {}

    fun onPlayerReleased() {}
}

/**
 * Replaceable parts of the player UI. A feature sets one in [Feature.onAppStart]; the last one set wins.
 */
object PlayerSlots {
    /** The big artwork (animated covers replace it). */
    @Volatile var artwork: (@Composable (item: MediaItem?, modifier: Modifier) -> Unit)? = null

    /** The lyrics view shown when the user switches the full player to lyrics. */
    @Volatile var lyrics: (@Composable (player: PlayerConnection, modifier: Modifier) -> Unit)? = null

    /**
     * The small lyric line under the title and artist (spec 16.11), shown while the big lyrics are closed. It draws
     * nothing (zero height) when there is nothing to show and animates its own opening; [onOpenLyrics] switches the
     * player to lyrics.
     */
    @Volatile var lyricLine: (@Composable (player: PlayerConnection, onOpenLyrics: () -> Unit, modifier: Modifier) -> Unit)? = null

    /** Background of the full player (ambient colours, canvas video...). */
    @Volatile var background: (@Composable (item: MediaItem?, modifier: Modifier) -> Unit)? = null

    /** An extra button in the title row while the lyrics show, before full screen and the menu (the Chord toggle). */
    @Volatile var lyricsTool: (@Composable (player: PlayerConnection, tint: androidx.compose.ui.graphics.Color) -> Unit)? = null
}

/**
 * What the full player tells the slots drawn inside it about its sheet (spec 7A): the open progress (0 = mini player,
 * 1 = full player; read it while drawing), whether the sheet rests completely open, and whether the full player is
 * hidden (the sheet rests collapsed: the player stays composed for a quick next opening but is not placed). Video
 * layers show and play only at rest, so nothing decodes or starts while the sheet moves; nothing that ticks (clocks,
 * lyric lines, marquees) runs while the player is hidden. Null outside the full player.
 */
class PlayerSheetView(
    val progress: () -> Float,
    val atRest: androidx.compose.runtime.State<Boolean>,
    val hidden: androidx.compose.runtime.State<Boolean>,
)

val LocalPlayerSheet = androidx.compose.runtime.staticCompositionLocalOf<PlayerSheetView?> { null }
