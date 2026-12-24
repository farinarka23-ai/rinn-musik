package com.auvalys.music.feature.share

import android.widget.Toast
import com.auvalys.music.R
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.PlayerAction
import com.auvalys.music.feature.poster.PosterIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Share pictures (FEATURES.md section 23). The song card is offered on the full player; the streak and recap pictures
 * are made by [SharePictures.shareStreak] and [SharePictures.shareRecap], called from the streak and recap screens.
 */
object ShareFeature : Feature {
    override val id = "share"

    override fun playerActions(): List<PlayerAction> =
        listOf(
            PlayerAction("share_song_card", PosterIcons.Share, R.string.share_song_card) { ctx ->
                val item = ctx.player.current ?: return@PlayerAction
                val m = item.mediaMetadata
                val app = ctx.context
                ctx.graph.scope.launch {
                    val ok = SharePictures.shareSongCard(app, m.title?.toString().orEmpty(), m.artist?.toString().orEmpty(), m.artworkUri?.toString())
                    if (!ok) withContext(Dispatchers.Main) { Toast.makeText(app, R.string.share_failed, Toast.LENGTH_SHORT).show() }
                }
            },
        )
}
