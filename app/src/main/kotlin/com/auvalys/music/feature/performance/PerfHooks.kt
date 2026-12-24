package com.auvalys.music.feature.performance

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import com.auvalys.music.core.feature.PlayerSheetView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * Small pieces the player calls for "Siapkan layar di latar" (FEATURES 25.8). With the switch on (Seimbang, Maksimal)
 * they do nothing and the player behaves as before.
 */
object PerfHooks {
    /**
     * Switch off: the closed full player is let go [PerfMode.RELEASE_AFTER_MS] after it was hidden ([kept] false and
     * [drops] counted up, which recomposes the host); the next touch on the mini player builds it again.
     */
    @Composable
    fun ReleaseHiddenPlayer(view: PlayerSheetView, kept: BooleanArray, drops: MutableIntState) {
        LaunchedEffect(view) {
            snapshotFlow { view.hidden.value }.collectLatest { hidden ->
                if (hidden && kept[0]) {
                    delay(PerfMode.RELEASE_AFTER_MS)
                    if (PerfMode.current.prepareScreens) return@collectLatest
                    kept[0] = false
                    drops.intValue++
                }
            }
        }
    }

    /** Switch off: the player's lyrics view is built only once the lyrics were opened in this player. */
    @Composable
    fun lyricsComposed(open: Boolean): Boolean {
        val used = remember { booleanArrayOf(false) }
        if (open) used[0] = true
        return PerfMode.current.prepareScreens || used[0]
    }
}
