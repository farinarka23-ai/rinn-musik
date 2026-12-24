package com.auvalys.music.core.feature

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.auvalys.engine.model.MusicItem

/**
 * The menu of a song, album, artist or playlist (long press or the "more" button). One feature provides [sheet]; every
 * list just calls [open]. While no sheet is registered, lists fall back to their small built-in menu.
 */
object ItemMenus {
    @Volatile var sheet: (@Composable (item: MusicItem, scope: ScreenScope, dismiss: () -> Unit) -> Unit)? = null

    var openItem: MusicItem? by mutableStateOf(null)
        private set

    val available: Boolean get() = sheet != null

    fun open(item: MusicItem) {
        openItem = item
    }

    fun close() {
        openItem = null
    }
}
