package com.auvalys.music.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.auvalys.music.AppGraph
import com.auvalys.music.feature.downloads.Downloads
import com.auvalys.music.playback.PlayerConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

/**
 * What song rows need to know about the songs they show (spec 1.2.1, 1.4.5): which are liked, in the library,
 * downloaded or downloading.
 */
@Immutable
data class RowMarks(val liked: Set<String>, val library: Set<String>, val downloaded: Set<String>, val downloading: Set<String>) {
    companion object {
        val NONE = RowMarks(emptySet(), emptySet(), emptySet(), emptySet())
    }
}

val LocalRowMarks = compositionLocalOf { RowMarks.NONE }

/** The player of the app's window, so rows can show the playing song (surface2 row and the active chip). */
object NowPlaying {
    var player: PlayerConnection? by mutableStateOf(null)

    /** Media id of the current song, read from a composable (recomposes when it changes). */
    val currentId: String? get() = player?.current?.mediaId

    val playing: Boolean get() = player?.isPlaying == true
}

private fun marksFlow(graph: AppGraph): Flow<RowMarks> {
    val dao = graph.db.ytPages()
    return combine(dao.likedIds(), dao.libraryIds(), graph.db.downloads().all()) { liked, library, downloads ->
        val done = HashSet<String>()
        val working = HashSet<String>()
        for (d in downloads) {
            when (d.state) {
                Downloads.DONE -> done.add(d.songId)
                Downloads.QUEUED, Downloads.RUNNING -> working.add(d.songId)
            }
        }
        RowMarks(liked.toHashSet(), library.toHashSet(), done, working)
    }.flowOn(Dispatchers.Default).catch { emit(RowMarks.NONE) }
}

/**
 * Provides [LocalRowMarks] for a screen and makes [player] the one rows read the playing song from. Every content screen
 * wraps its content in this.
 */
@Composable
fun ProvideRowContext(graph: AppGraph, player: PlayerConnection?, content: @Composable () -> Unit) {
    LaunchedEffect(player) { if (player != null) NowPlaying.player = player }
    val flow = remember(graph) { marksFlow(graph) }
    val marks by flow.collectAsState(RowMarks.NONE)
    CompositionLocalProvider(LocalRowMarks provides marks, content = content)
}
