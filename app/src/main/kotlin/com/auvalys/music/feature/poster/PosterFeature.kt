package com.auvalys.music.feature.poster

import android.content.Context
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.core.feature.PlayerAction
import com.auvalys.music.ui.nav.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Poster maker (FEATURES.md section 22).
 *
 * Ways in: `Route.Feature("poster", mapOf("songs" to "id1,id2,..."))` (the library's album and playlist menus; the songs
 * must be in the database, a late write is waited for) or [open]. The editor runs in its own [PosterActivity] so Android
 * restores it after the app was killed.
 */
object PosterFeature : Feature {
    override val id = "poster"

    const val SCREEN = "poster"
    const val ARG_SONGS = "songs"

    fun route(songIds: List<String>): Route = Route.Feature(SCREEN, mapOf(ARG_SONGS to songIds.distinct().take(PosterSession.MAX_SOURCES).joinToString(",")))

    /** Opens the poster maker for these songs (ids of songs stored in the database). */
    fun open(context: Context, songIds: List<String>) {
        if (songIds.isEmpty()) return
        runCatching { context.startActivity(PosterActivity.intent(context, songIds)) }
    }

    override fun onAppStart(context: Context, graph: AppGraph) {
        // posters left open when the phone killed the app and nobody came back
        graph.scope.launch(Dispatchers.IO) { runCatching { PosterSession.cleanup(context.applicationContext) } }
    }

    override fun screens(): Map<String, FeatureScreen> =
        mapOf(
            SCREEN to
                FeatureScreen { scope ->
                    val context = LocalContext.current
                    LaunchedEffect(Unit) {
                        val ids = scope.args[ARG_SONGS].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        open(context, ids)
                        // this route only starts the editor window; it does not stay on the back stack
                        scope.back()
                    }
                },
        )

    /** "Make poster" on the full player: the current queue's songs are the choices. */
    override fun playerActions(): List<PlayerAction> =
        listOf(
            PlayerAction("poster", PosterIcons.Image, R.string.poster_make) { ctx ->
                val c = ctx.player.controller ?: return@PlayerAction
                val items = (0 until c.mediaItemCount).map { c.getMediaItemAt(it) }.distinctBy { it.mediaId }.take(PosterSession.MAX_SOURCES)
                if (items.isEmpty()) return@PlayerAction
                ctx.graph.scope.launch {
                    // queue songs that were never played are not in the database yet: store their details first
                    withContext(Dispatchers.IO) {
                        val dao = ctx.graph.db.songs()
                        for (item in items) {
                            if (runCatching { dao.get(item.mediaId) }.getOrNull() != null) continue
                            val m = item.mediaMetadata
                            runCatching {
                                dao.upsert(
                                    SongEntity(
                                        id = item.mediaId,
                                        title = m.title?.toString().orEmpty(),
                                        artistNames = m.artist?.toString().orEmpty(),
                                        albumTitle = m.albumTitle?.toString(),
                                        durationSec = m.extras?.getInt("duration_sec")?.takeIf { it > 0 },
                                        thumbnailUrl = m.artworkUri?.toString(),
                                    ),
                                )
                            }
                        }
                    }
                    withContext(Dispatchers.Main) { open(ctx.context, items.map { it.mediaId }) }
                }
            },
        )
}
