package com.auvalys.music.playback

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import androidx.media3.common.MediaItem
import com.auvalys.music.AppGraph
import com.auvalys.music.feature.playback.PlaybackPrefs
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.Track
import com.auvalys.engine.net.YtException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * What video mode shows for a song (FEATURES 14.9): the song itself when it is a video, else its music video, found
 * through YouTube Music's own audio/video pairing (signed in, 5 s) or a video search (6 s per query). The audio stays
 * master: [videoMs] turns the song's position into the video's.
 */
class VideoTarget(
    val videoId: String,
    /** The song itself is the video (no counterpart). */
    val own: Boolean,
    /** The video's lead over the audio at the start (ms, positive = the video runs ahead). */
    val leadMs: Long,
    private val map: (Long) -> Long,
) {
    fun videoMs(audioMs: Long): Long = map(audioMs).coerceAtLeast(0L)
}

/** Lookup state of one song, for the Audio | Video pill. */
enum class VideoLookup { SEARCHING, FOUND, NONE }

object VideoFinder {
    private const val TAG = "AuvalysVideo"
    private const val KEEP = 300
    private const val NONE_FOR_MS = 30 * 60_000L
    private const val UNUSABLE_FOR_MS = 10 * 60_000L

    private val found = object : LinkedHashMap<String, VideoTarget>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, VideoTarget>?): Boolean = size > KEEP
    }

    /** mediaId -> time until which "no video" holds. */
    private val none = HashMap<String, Long>()

    /** Search resting after repeated network failures (2 min). */
    @Volatile private var restUntil = 0L

    /** The pill's view of each song asked about (observable from Compose). */
    val lookups = mutableStateMapOf<String, VideoLookup>()

    /** Video mode can be offered for this queue item at all (never for phone songs or episodes). */
    fun eligible(item: MediaItem?): Boolean = item != null && !item.isLocal && !item.isEpisode

    /** The known answer without any network: a target, false for "none", or null when not looked up yet. */
    fun known(item: MediaItem): Any? {
        if (item.isVideoSong) return ownTarget(item)
        synchronized(this) {
            found[item.mediaId]?.let { return it }
            val until = none[item.mediaId]
            if (until != null && until > System.currentTimeMillis()) return false
        }
        return null
    }

    /** No usable video for [mediaId] (the stream failed or had no picture): the pill hides for 10 min. */
    fun markUnusable(mediaId: String) {
        synchronized(this) {
            found.remove(mediaId)
            none[mediaId] = System.currentTimeMillis() + UNUSABLE_FOR_MS
        }
        lookups[mediaId] = VideoLookup.NONE
    }

    /** Finds what video mode plays for [item]; null when there is none (remembered for 30 min). */
    suspend fun find(graph: AppGraph, item: MediaItem): VideoTarget? {
        if (!eligible(item)) return null
        when (val k = known(item)) {
            is VideoTarget -> {
                lookups[item.mediaId] = VideoLookup.FOUND
                return k
            }
            false -> {
                lookups[item.mediaId] = VideoLookup.NONE
                return null
            }
        }
        if (System.currentTimeMillis() < restUntil) return null
        lookups[item.mediaId] = VideoLookup.SEARCHING
        // one lookup per song even when the pill and the picture ask at the same time; it finishes even if they leave
        val job =
            synchronized(this) {
                inflight[item.mediaId] ?: graph.scope.async(Dispatchers.IO) {
                    val t = runCatching { lookUp(graph, item) }.onFailure { Log.w(TAG, "video lookup failed", it) }.getOrNull()
                    synchronized(this@VideoFinder) {
                        if (t != null) found[item.mediaId] = t else none[item.mediaId] = System.currentTimeMillis() + NONE_FOR_MS
                        inflight.remove(item.mediaId)
                    }
                    t
                }.also { inflight[item.mediaId] = it }
            }
        val target = job.await()
        lookups[item.mediaId] = if (target != null) VideoLookup.FOUND else VideoLookup.NONE
        return target
    }

    private val inflight = HashMap<String, Deferred<VideoTarget?>>()

    private fun ownTarget(item: MediaItem) = VideoTarget(item.mediaId, own = true, leadMs = 0L) { it }

    private suspend fun lookUp(graph: AppGraph, item: MediaItem): VideoTarget? {
        val yt = graph.youtube
        // 1. YouTube Music's own pairing (signed-in answers only)
        if (yt.signedIn) {
            val pair = runCatching { withTimeoutOrNull(5_000) { yt.counterpart(item.mediaId) } }.getOrNull()
            if (pair != null && pair.track.isVideo) {
                Log.i(TAG, "${item.mediaId}: YouTube Music pairs it with ${pair.track.videoId}")
                return VideoTarget(pair.track.videoId, own = false, leadMs = pair.startOffsetMs) { pair.counterpartTimeMs(it) }
            }
        }
        // 2. a video search; network failures retried after about 3, 8 and 20 s, then the search rests 2 min
        val song = item.asTrack() ?: return null
        val waits = longArrayOf(3_000, 8_000, 20_000)
        var attempt = 0
        while (true) {
            try {
                var answered = false
                val pick = withTimeoutOrNull(6_000) { yt.findMusicVideo(song).also { answered = true } }
                if (!answered) throw IOException("video search timed out")
                if (pick == null) {
                    Log.i(TAG, "${item.mediaId}: no music video found")
                    return null
                }
                Log.i(TAG, "${item.mediaId}: music video ${pick.track.videoId} (score ${pick.score}, lead ${pick.offsetMs} ms)")
                return VideoTarget(pick.track.videoId, own = false, leadMs = pick.offsetMs) { it + pick.offsetMs }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val network = e is IOException && (e !is YtException || e.status == 0 || e.status >= 500)
                if (!network) return null
                if (attempt >= waits.size) {
                    restUntil = System.currentTimeMillis() + 2 * 60_000L
                    return null
                }
                delay(waits[attempt++])
            }
        }
    }

    /** The highest video height to ask for: 720p, or 360p on a metered network, with data saver or on a low-RAM phone. */
    fun maxHeight(context: Context, graph: AppGraph): Int {
        val lowRam = runCatching { context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true }.getOrDefault(false)
        val saver = graph.prefs.now(PlaybackPrefs.DataSaver) && (!graph.prefs.now(PlaybackPrefs.DataSaverMobileOnly) || NetworkWatch.metered)
        return if (NetworkWatch.metered || saver || lowRam) 360 else 720
    }
}

/** A queue item as the engine's track (title, artists with ids, length), or null without a title. */
internal fun MediaItem.asTrack(): Track? {
    val m = mediaMetadata
    val title = m.title?.toString()?.takeIf { it.isNotBlank() } ?: return null
    val names = m.extras?.getString(EXTRA_ARTIST_NAMES)?.split('\u001F')?.filter { it.isNotBlank() }
        ?: m.artist?.toString()?.split(", ")?.filter { it.isNotBlank() }.orEmpty()
    val ids = m.extras?.getString(EXTRA_ARTIST_IDS)?.split(',').orEmpty()
    return Track(
        videoId = mediaId,
        title = title,
        artists = names.mapIndexed { i, n -> ArtistRef(n, ids.getOrNull(i)?.takeIf { it.isNotBlank() }) },
        durationSec = durationSec,
        isVideo = isVideoSong,
    )
}
