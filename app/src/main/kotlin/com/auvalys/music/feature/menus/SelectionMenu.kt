package com.auvalys.music.feature.menus

import androidx.compose.runtime.Composable
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.engine.model.Track

/** Which selection menu (10.11). */
enum class SelectionKind {
    /** Stored songs on a playlist, album, auto playlist or My Top page. */
    STORED,

    /** The Cached list ("Remove from cache"). */
    CACHE,

    /** The Uploaded list ("Delete uploaded songs"). */
    UPLOADS,

    /** History selection. */
    HISTORY,

    /** Queue selection ("Delete" removes them from the queue). */
    QUEUE,
}

/**
 * The menu of a multi-selection of stored songs. [playlistId] + [positions] = the selected entries of a stored
 * playlist ("Delete" removes them). [onDone] ends the selection after an action that should end it.
 */
@Composable
fun SelectionMenuSheet(
    scope: ScreenScope,
    songs: List<SongEntity>,
    kind: SelectionKind,
    playlistId: String? = null,
    positions: List<Int> = emptyList(),
    queueIndexes: List<Int> = emptyList(),
    onDismiss: () -> Unit,
    onDone: () -> Unit,
) {
    SelectionMenus.Stored(scope, songs, kind, playlistId, positions, queueIndexes, onDismiss, onDone)
}

/** The menu of a selection of YouTube songs (online playlist page, search). */
@Composable
fun OnlineSelectionMenuSheet(scope: ScreenScope, tracks: List<Track>, onDismiss: () -> Unit, onDone: () -> Unit) {
    SelectionMenus.Online(scope, tracks, onDismiss, onDone)
}

