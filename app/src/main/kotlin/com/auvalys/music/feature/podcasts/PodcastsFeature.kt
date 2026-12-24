package com.auvalys.music.feature.podcasts

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.SongRemoteEntity
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.core.feature.PlayerPlugin
import com.auvalys.music.ui.screens.common.YtScreens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Podcast shows, episode lists and resume positions (6.4). */
object PodcastsFeature : Feature {
    override val id = "podcasts"

    override fun screens(): Map<String, FeatureScreen> =
        mapOf(
            YtScreens.PODCAST to FeatureScreen { s ->
                PodcastPage(s.entry, s.args[YtScreens.ARG_ID].orEmpty(), s.actions, s.open, s.back, s.bottomPadding, s)
            },
            YtScreens.EPISODES to FeatureScreen { s ->
                EpisodesPage(s.entry, s.args[YtScreens.ARG_ID] ?: "SE", s.actions, s.back, s.bottomPadding, s)
            },
        )

    override fun playerPlugin(): PlayerPlugin = EpisodeResume
}

/**
 * Episodes keep where the listener stopped: the position is saved about every 10 s and on pause or change (0 once past
 * 95 %), and an episode that starts again seeks there. Never throws into the player.
 */
private object EpisodeResume : PlayerPlugin {
    private var scope: CoroutineScope? = null
    private var player: ExoPlayer? = null
    private var listener: Player.Listener? = null
    private val main = Handler(Looper.getMainLooper())
    private var currentIsEpisode = false
    private val ticker =
        object : Runnable {
            override fun run() {
                save()
                main.postDelayed(this, 10_000)
            }
        }

    override fun onPlayerCreated(context: Context, graph: AppGraph, player: ExoPlayer) {
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        this.player = player
        val l =
            object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    currentIsEpisode = false
                    val id = mediaItem?.mediaId ?: return
                    s.launch {
                        val resume =
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    val dao = graph.db.ytPodcasts()
                                    val episode = dao.episodeMarks(id) > 0 || dao.albumIdOf(id)?.startsWith("MPSP") == true
                                    if (!episode) null else (dao.position(id) ?: 0L)
                                }.getOrNull()
                            }
                        if (resume == null || this@EpisodeResume.player?.currentMediaItem?.mediaId != id) return@launch
                        currentIsEpisode = true
                        lastGraph = graph
                        if (resume > 5_000) runCatching { player.seekTo(resume) }
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    main.removeCallbacks(ticker)
                    if (isPlaying) main.postDelayed(ticker, 10_000) else save()
                }
            }
        listener = l
        player.addListener(l)
    }

    @Volatile private var lastGraph: AppGraph? = null

    private fun save() {
        val p = player ?: return
        val graph = lastGraph ?: return
        if (!currentIsEpisode) return
        val id = p.currentMediaItem?.mediaId ?: return
        val pos = p.currentPosition
        val dur = p.duration
        val ms = if (dur > 0 && pos > dur * 0.95) 0L else pos
        scope?.launch(Dispatchers.IO) {
            runCatching {
                val dao = graph.db.ytPodcasts()
                dao.insertRemoteIfAbsent(SongRemoteEntity(songId = id, episode = true))
                dao.setPosition(id, ms)
            }
        }
    }

    override fun onPlayerReleased() {
        save()
        main.removeCallbacks(ticker)
        listener?.let { player?.removeListener(it) }
        listener = null
        player = null
        scope?.cancel()
        scope = null
    }
}
