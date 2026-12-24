package com.auvalys.music.playback

import android.content.Context
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.playback.PlaybackPrefs
import com.auvalys.engine.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.random.Random

/** Related lists shuffle must have learned since an order was made before the waiting songs are ordered again. */
private const val RELEARN = 5

/** Where a queue came from, so the player knows how to continue it. */
sealed interface QueueSource {
    /** A YouTube playlist: more pages follow from [continuation]. */
    data class YouTubePlaylist(val playlistId: String, val continuation: String?) : QueueSource

    /** An album started from its page or menu: fills "similar content". */
    data class Album(val browseId: String?, val playlistId: String?) : QueueSource

    /** YouTube's up-next queue (a watch link): continues like a radio. */
    data class WatchQueue(val playlistId: String?, val continuation: String?) : QueueSource
}

/** A new queue asked for by a screen, a car or an assistant. */
class QueueRequest(
    val items: List<MediaItem>,
    val startIndex: Int = 0,
    val startPositionMs: Long = 0,
    val title: String? = null,
    /** true = Shuffle button, false = Play button, null = a song was tapped (persistent shuffle decides). */
    val shuffle: Boolean? = null,
    val source: QueueSource? = null,
    /** Build a YouTube radio from this song after it (a single song with "Auto radio queue"). */
    val radioFrom: String? = null,
    val playWhenReady: Boolean = true,
)

/**
 * The queue's rules (FEATURES 14.5, 14.10, 14.13): play next / add / remove with undo / move, shuffle passes, repeat,
 * radio, auto load more, autoplay, the suggestion filter, similar content, and the persistent queue. Runs on the main
 * thread; [player] is the current ExoPlayer (it changes when the player is rebuilt).
 */
@OptIn(UnstableApi::class)
internal class QueueController(
    private val context: Context,
    private val graph: AppGraph,
    private val scope: CoroutineScope,
    private val player: () -> ExoPlayer,
) {
    private val prefs = graph.prefs
    private val store = QueueStore(SavedPlayback.queueDir(context))
    private val memory = SessionMemory(600)
    private val random = Random.Default

    private sealed class Feed {
        abstract var continuation: String?
        var failures = 0
        var emptyPages = 0
        var loading = false

        /** A song radio (also autoplay). [fromPlayer] = started by the user from the player or a menu. */
        class Radio(val seedId: String, var playlistId: String?, override var continuation: String?, val fromPlayer: Boolean) : Feed()

        /** Next pages of a fixed YouTube playlist. */
        class Pages(val playlistId: String, override var continuation: String?) : Feed()
    }

    private var feed: Feed? = null
    private var generation = 0
    private var feedJob: Job? = null
    private var fillJob: Job? = null
    private var similarJob: Job? = null
    private var title: String? = null
    private var lastRemoved: Removed? = null
    private var previousPassFirst = C.INDEX_UNSET
    private var saveJob: Job? = null
    private var restoring: Job? = null
    @Volatile private var userTookOver = false
    private var pendingOrder: IntArray? = null

    private class Removed(val item: MediaItem, val index: Int, val playPosition: Int)

    // ---------------------------------------------------------------- requests

    fun setQueue(req: QueueRequest) {
        if (req.items.isEmpty()) return
        userTookOver = true
        restoring?.cancel()
        newGeneration()
        val p = player()
        val filtered = req.items.map { it.playable().withExtra(EXTRA_ORIGIN, ORIGIN_LIST) }
        // the Shuffle button lets shuffle pick the first song: a random one, songs heard lately much less likely
        val start =
            if (req.shuffle == true && req.startPositionMs <= 0L) MixBook.freshStart(filtered.map { it.mediaId }, random) else req.startIndex.coerceIn(0, filtered.size - 1)
        val shuffle =
            when (req.shuffle) {
                true -> true
                false -> false
                null -> if (prefs.now(PlaybackPrefs.PersistentShuffle)) p.shuffleModeEnabled else false
            }
        title = req.title
        p.setMediaItems(filtered, start, req.startPositionMs.coerceAtLeast(0))
        p.playlistMetadata = MediaMetadata.Builder().setTitle(req.title).build()
        // setMediaItems already gave a pass that starts with the chosen song (uniform); with shuffle staying on no change
        // event follows, so the mix order is planned here
        val wasOn = p.shuffleModeEnabled
        p.shuffleModeEnabled = shuffle
        if (shuffle && wasOn) planPass(start)
        previousPassFirst = start
        p.prepare()
        p.playWhenReady = req.playWhenReady
        PlaybackHub.suggestionState.value = emptyList()
        when (val s = req.source) {
            is QueueSource.YouTubePlaylist -> {
                if (s.continuation != null) feed = Feed.Pages(s.playlistId, s.continuation)
                if (shuffle && s.continuation != null) fillShuffledPlaylist()
            }
            is QueueSource.WatchQueue -> {
                feed = Feed.Radio(filtered[start].mediaId, s.playlistId, s.continuation, fromPlayer = false)
            }
            is QueueSource.Album -> loadSimilar(s, filtered[start])
            null -> {}
        }
        req.radioFrom?.let { seed ->
            if (!seed.startsWith(LOCAL_PREFIX)) startRadioAfterCurrent(seed, fromPlayer = false, announce = false)
        }
        scheduleSave()
    }

    /** Play next ([next] = true) or add to queue. Plays at once when nothing is loaded. */
    fun enqueue(items: List<MediaItem>, next: Boolean) {
        if (items.isEmpty()) return
        touch()
        val p = player()
        val fresh = items.map { it.playable().withExtra(EXTRA_ORIGIN, ORIGIN_ADDED) }
        if (p.mediaItemCount == 0) {
            setQueue(QueueRequest(fresh, 0, shuffle = false))
            return
        }
        if (prefs.now(PlaybackPrefs.NoDuplicates)) removeCopies(fresh.map { it.mediaId }.toSet())
        val current = p.currentMediaItemIndex
        if (next) {
            InsertHint.with(InsertHint.AfterCurrent(current)) { p.addMediaItems(current + 1, fresh) }
        } else {
            InsertHint.with(InsertHint.End) { p.addMediaItems(p.mediaItemCount, fresh) }
        }
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        if (p.playbackState == Player.STATE_ENDED) {
            p.seekToNextMediaItem()
            p.play()
        }
        scheduleSave()
    }

    /**
     * A feature's own change of the queue (Dengar Bersama's songs added in a room, the room's queue on this phone): it
     * counts as the user's arrangement, so shuffle's mix order leaves it alone until the next pass; then it is saved.
     */
    fun arrange(edit: (ExoPlayer) -> Unit) {
        touch()
        edit(player())
        scheduleSave()
    }

    /** Removes other copies of these songs (never the playing one): "Each song only once in the queue". */
    private fun removeCopies(ids: Set<String>) {
        val p = player()
        for (i in p.mediaItemCount - 1 downTo 0) {
            if (i == p.currentMediaItemIndex) continue
            if (p.getMediaItemAt(i).mediaId in ids) p.removeMediaItem(i)
        }
    }

    /** Removes a queue entry (Undo restores it between its old neighbours). Removing the playing one skips to the next. */
    fun removeAt(index: Int): Boolean {
        val p = player()
        if (index !in 0 until p.mediaItemCount) return false
        val order = playOrder()
        lastRemoved = Removed(p.getMediaItemAt(index), index, order.indexOf(index))
        p.removeMediaItem(index)
        scheduleSave()
        return true
    }

    /** Removes several entries at once (queue selection); the playing one stays. Returns how many. */
    fun removeMany(indices: List<Int>): Int {
        val p = player()
        val cur = p.currentMediaItemIndex
        val gone = indices.distinct().filter { it in 0 until p.mediaItemCount && it != cur }.sortedDescending()
        for (i in gone) p.removeMediaItem(i)
        if (gone.isNotEmpty()) scheduleSave()
        return gone.size
    }

    fun undoRemove() {
        val r = lastRemoved ?: return
        lastRemoved = null
        touch()
        val p = player()
        val index = r.index.coerceIn(0, p.mediaItemCount)
        InsertHint.with(InsertHint.AtPosition(r.playPosition.coerceAtLeast(0))) { p.addMediaItem(index, r.item) }
        scheduleSave()
    }

    /** Moves a song in the play order (what the queue list shows). */
    fun movePlayOrder(fromPos: Int, toPos: Int) {
        val p = player()
        val order = playOrder().toMutableList()
        if (fromPos !in order.indices || toPos !in order.indices || fromPos == toPos) return
        touch()
        if (!p.shuffleModeEnabled) {
            p.moveMediaItem(order[fromPos], order[toPos])
        } else {
            val moved = order.removeAt(fromPos)
            order.add(toPos, moved)
            p.setShuffleOrder(QueueShuffle.fromPlayOrder(order))
        }
        scheduleSave()
    }

    /** Moves a queue entry right after the playing song ("Play next" swipe in the queue). */
    fun playNextFromQueue(index: Int) {
        val p = player()
        val current = p.currentMediaItemIndex
        if (index == current || index !in 0 until p.mediaItemCount) return
        val order = playOrder().toMutableList()
        val from = order.indexOf(index)
        val cur = order.indexOf(current)
        if (from < 0 || cur < 0) return
        movePlayOrder(from, if (from > cur) cur + 1 else cur)
    }

    /** Removes every song before the playing one in play order; returns how many. */
    fun removePlayed(): Int {
        val p = player()
        val order = playOrder()
        val cur = order.indexOf(p.currentMediaItemIndex)
        if (cur <= 0) return 0
        val heard = order.take(cur).sortedDescending()
        for (i in heard) p.removeMediaItem(i)
        scheduleSave()
        return heard.size
    }

    /** Keeps only the playing song. */
    fun clearQueue() {
        val p = player()
        val cur = p.currentMediaItemIndex
        if (cur < 0) return
        if (cur + 1 < p.mediaItemCount) p.removeMediaItems(cur + 1, p.mediaItemCount)
        if (cur > 0) p.removeMediaItems(0, cur)
        newGeneration()
        PlaybackHub.suggestionState.value = emptyList()
        scheduleSave()
    }

    /** Empties everything (mini player dismissed). */
    fun stopAndClear() {
        newGeneration()
        val p = player()
        p.stop()
        p.clearMediaItems()
        PlaybackHub.suggestionState.value = emptyList()
        title = null
        scheduleSave()
    }

    /**
     * Start radio. For the playing song: keeps it, replaces everything after it with its radio (seamless). For another
     * song: a new radio queue.
     */
    fun startRadio(seed: MediaItem) {
        if (seed.isLocal) return
        val p = player()
        if (p.currentMediaItem?.mediaId == seed.mediaId) {
            startRadioAfterCurrent(seed.mediaId, fromPlayer = true, announce = true)
        } else {
            setQueue(QueueRequest(listOf(seed), 0, shuffle = false, radioFrom = seed.mediaId))
        }
    }

    /** A radio from [seedId] after the playing song (when it is that song), without a message. */
    fun radioAfterCurrent(seedId: String) {
        if (seedId.startsWith(LOCAL_PREFIX)) return
        if (player().currentMediaItem?.mediaId == seedId) startRadioAfterCurrent(seedId, fromPlayer = false, announce = false)
    }

    fun acceptSuggestion(index: Int, next: Boolean) {
        val list = PlaybackHub.suggestionState.value
        val item = list.getOrNull(index) ?: return
        PlaybackHub.suggestionState.value = list.filterIndexed { i, _ -> i != index }
        enqueue(listOf(item), next)
    }

    // ---------------------------------------------------------------- feeds

    private fun newGeneration() {
        generation++
        feed = null
        feedJob?.cancel()
        fillJob?.cancel()
        similarJob?.cancel()
    }

    private fun startRadioAfterCurrent(seedId: String, fromPlayer: Boolean, announce: Boolean) {
        touch()
        val gen = ++generation
        feedJob?.cancel()
        fillJob?.cancel()
        val f = Feed.Radio(seedId, null, null, fromPlayer)
        f.loading = true
        feed = f
        if (announce) PlaybackHub.message(context.getString(R.string.playback_msg_radio_starting))
        feedJob =
            scope.launch {
                val first = radioFirstPage(seedId)
                if (gen != generation) return@launch
                f.loading = false
                val p = player()
                if (first == null) {
                    if (fromPlayer) PlaybackHub.message(context.getString(R.string.playback_msg_radio_failed))
                    feed = null
                    return@launch
                }
                if (p.currentMediaItem?.mediaId != seedId) return@launch
                f.playlistId = first.playlistId
                f.continuation = first.continuation
                val items = suggestionFilter(first.tracks.filter { it.videoId != seedId }, playerStarted = fromPlayer)
                val cur = p.currentMediaItemIndex
                if (p.mediaItemCount > cur + 1) p.removeMediaItems(cur + 1, p.mediaItemCount)
                val media = items.map { it.toMediaItem().withExtra(EXTRA_ORIGIN, ORIGIN_ADDED) }
                InsertHint.with(InsertHint.AfterCurrent(cur)) { p.addMediaItems(media) }
                if (fromPlayer || title == null) {
                    title = context.getString(R.string.playback_radio_title, p.currentMediaItem?.mediaMetadata?.title ?: "")
                    p.playlistMetadata = MediaMetadata.Builder().setTitle(title).build()
                }
                scheduleSave()
            }
    }

    private class Page(val tracks: List<Track>, val playlistId: String?, val continuation: String?)

    /** The song's radio; when the first page has one song or fewer, the plain song's queue plus related songs. */
    private suspend fun radioFirstPage(seedId: String): Page? {
        val q = attempt { graph.youtube.radio(seedId) }
        if (q != null && q.tracks.size > 1) return Page(q.tracks, q.playlistId, q.continuation)
        val plain = attempt { graph.youtube.queue(seedId) }
        val related =
            plain?.relatedBrowseId?.let { id ->
                attempt { graph.youtube.shelves(id) }?.flatMap { it.items }?.filterIsInstance<Track>()
            }.orEmpty()
        val tracks = (plain?.tracks.orEmpty() + related).distinctBy { it.videoId }
        if (tracks.size <= 1) return null
        return Page(tracks, plain?.playlistId, plain?.continuation)
    }

    /** Up to 4 attempts for one page. */
    private suspend fun <T> attempt(block: suspend () -> T): T? {
        repeat(4) { i ->
            val r = withTimeoutOrNull(15_000) { runCatching { withContext(Dispatchers.IO) { block() } }.getOrNull() }
            if (r != null) return r
            if (!NetworkWatch.online) return null
            delay(600L * (i + 1))
        }
        return null
    }

    /** Called on every song change and queue change: loads more when 4 or fewer songs remain; autoplay at the end. */
    fun maybeExtend(repeatTransition: Boolean = false) {
        val p = player()
        if (p.mediaItemCount == 0) return
        if (!prefs.now(PlaybackPrefs.AutoLoadMore)) return
        if (repeatTransition) return
        if (p.repeatMode == Player.REPEAT_MODE_ALL && prefs.now(PlaybackPrefs.NoAutoLoadRepeatAll)) return
        val left = remainingInPlayOrder()
        val f = feed
        if (f != null && f.continuation != null && left <= 4 && !f.loading && f.failures < 3) {
            loadMore(f)
            return
        }
        // autoplay: the last song started, repeat is off and no more pages
        if (left == 0 && p.repeatMode == Player.REPEAT_MODE_OFF && (f == null || f.continuation == null || f.failures >= 3)) {
            val suggestions = PlaybackHub.suggestionState.value
            if (suggestions.isNotEmpty()) {
                acceptSuggestion(0, next = false)
                return
            }
            val cur = p.currentMediaItem ?: return
            if (cur.isLocal || !prefs.now(PlaybackPrefs.Autoplay)) return
            if (f is Feed.Radio && f.loading) return
            autoplayFrom(cur)
        }
    }

    private fun autoplayFrom(seed: MediaItem) {
        val gen = generation
        val f = Feed.Radio(seed.mediaId, null, null, fromPlayer = false)
        f.loading = true
        feed = f
        feedJob =
            scope.launch {
                val first = radioFirstPage(seed.mediaId)
                f.loading = false
                if (gen != generation || feed !== f) return@launch
                if (first == null) {
                    f.failures = 3
                    return@launch
                }
                f.playlistId = first.playlistId
                f.continuation = first.continuation
                val items = suggestionFilter(first.tracks.filter { it.videoId != seed.mediaId }, playerStarted = false)
                appendFiltered(items)
            }
    }

    private fun loadMore(f: Feed) {
        val token = f.continuation ?: return
        val gen = generation
        f.loading = true
        feedJob =
            scope.launch {
                val page =
                    when (f) {
                        is Feed.Radio -> attempt { graph.youtube.queueMore(token, f.playlistId) }
                        is Feed.Pages -> attempt { graph.youtube.playlistMore(token) }
                    }
                f.loading = false
                if (gen != generation || feed !== f) return@launch
                if (page == null) {
                    f.failures++
                    return@launch
                }
                f.failures = 0
                f.continuation = page.second
                val tracks = page.first
                val items =
                    when (f) {
                        is Feed.Radio -> {
                            val filtered = suggestionFilter(tracks, playerStarted = false)
                            // only recently heard songs came back: add them anyway rather than going silent
                            if (filtered.isEmpty() && f.emptyPages >= 2) {
                                val queued = queueIds()
                                contentFilter(tracks).filter { it.videoId !in queued }
                            } else {
                                filtered
                            }
                        }
                        is Feed.Pages -> contentFilter(tracks)
                    }
                if (items.isEmpty()) {
                    f.emptyPages++
                    if (f.emptyPages < 3 && f.continuation != null) loadMore(f)
                    return@launch
                }
                f.emptyPages = 0
                val p = player()
                val hint =
                    if (f is Feed.Pages && p.shuffleModeEnabled) InsertHint.AmongWaiting(p.currentMediaItemIndex) else InsertHint.End
                InsertHint.with(hint) { p.addMediaItems(items.map { it.toMediaItem().withExtra(EXTRA_ORIGIN, if (f is Feed.Pages) ORIGIN_LIST else ORIGIN_ADDED) }) }
                if (hint is InsertHint.AmongWaiting) planWaiting()
                scheduleSave()
            }
    }

    private fun appendFiltered(items: List<Track>) {
        if (items.isEmpty()) return
        val p = player()
        InsertHint.with(InsertHint.End) { p.addMediaItems(items.map { it.toMediaItem().withExtra(EXTRA_ORIGIN, ORIGIN_ADDED) }) }
        if (p.playbackState == Player.STATE_ENDED) {
            p.seekToNextMediaItem()
            p.play()
        }
        scheduleSave()
    }

    /**
     * A shuffled YouTube playlist is loaded whole in the background (up to 50 pages; waits 2 s then 6 s after a failed
     * page; stops after 3 failures in a row); new pages are mixed into the waiting songs.
     */
    private fun fillShuffledPlaylist() {
        val gen = generation
        fillJob =
            scope.launch {
                var pages = 0
                var failuresInRow = 0
                while (isActive && pages < 50) {
                    val f = feed as? Feed.Pages ?: return@launch
                    val token = f.continuation ?: return@launch
                    val page = withTimeoutOrNull(15_000) { runCatching { withContext(Dispatchers.IO) { graph.youtube.playlistMore(token) } }.getOrNull() }
                    if (gen != generation) return@launch
                    if (page == null) {
                        failuresInRow++
                        if (failuresInRow >= 3) return@launch
                        delay(if (failuresInRow == 1) 2_000 else 6_000)
                        continue
                    }
                    failuresInRow = 0
                    pages++
                    f.continuation = page.second
                    val items = contentFilter(page.first)
                    if (items.isNotEmpty()) {
                        val p = player()
                        val hint = if (p.shuffleModeEnabled) InsertHint.AmongWaiting(p.currentMediaItemIndex) else InsertHint.End
                        InsertHint.with(hint) { p.addMediaItems(items.map { it.toMediaItem().withExtra(EXTRA_ORIGIN, ORIGIN_LIST) }) }
                        if (hint is InsertHint.AmongWaiting) planWaiting()
                        scheduleSave()
                    }
                }
            }
    }

    /** "Similar content" for an album: YouTube's automix for it, else a radio from the song, else related songs. */
    private fun loadSimilar(source: QueueSource.Album, current: MediaItem) {
        if (!prefs.now(PlaybackPrefs.SimilarContent)) return
        if (player().repeatMode == Player.REPEAT_MODE_ALL && prefs.now(PlaybackPrefs.NoAutoLoadRepeatAll)) return
        val gen = generation
        similarJob =
            scope.launch {
                val inQueue = queueIds()
                var tracks: List<Track> = emptyList()
                source.playlistId?.let { pl -> tracks = attempt { graph.youtube.queue(current.mediaId, playlistId = "RDAMPL$pl") }?.tracks.orEmpty() }
                if (tracks.none { it.videoId !in inQueue } && !current.isLocal) tracks = radioFirstPage(current.mediaId)?.tracks.orEmpty()
                if (gen != generation) return@launch
                val list = contentFilter(tracks).filter { it.videoId !in inQueue }.distinctBy { it.videoId }.take(50)
                PlaybackHub.suggestionState.value = list.map { it.toMediaItem() }
                saveSimilarSoon()
            }
    }

    // ---------------------------------------------------------------- filters

    /** Hide explicit / hide video songs. */
    private fun contentFilter(tracks: List<Track>): List<Track> {
        val noExplicit = prefs.now(PlaybackPrefs.HideExplicit)
        val noVideo = prefs.now(PlaybackPrefs.HideVideoSongs)
        return tracks.filter { (!noExplicit || !it.explicit) && (!noVideo || !it.isVideo) }
    }

    /**
     * Radio and autoplay pages: removes songs already in the queue and duplicates within the batch; with "Don't repeat
     * songs in autoplay" also songs heard or suggested this session and other cuts of the same recording. A
     * player-started radio is never left empty because of this filter.
     */
    private fun suggestionFilter(tracks: List<Track>, playerStarted: Boolean): List<Track> {
        val base = contentFilter(tracks)
        val inQueue = queueIds()
        val seen = HashSet<String>()
        val noRepeat = prefs.now(PlaybackPrefs.AutoplayNoRepeat)
        val out = ArrayList<Track>()
        for (t in base) {
            if (t.videoId in inQueue || !seen.add(t.videoId)) continue
            if (noRepeat && memory.contains(t.videoId, SessionMemory.recordingKey(t.title, t.artists.firstOrNull()?.name))) continue
            out += t
        }
        if (out.isEmpty() && playerStarted) return base.filter { it.videoId !in inQueue }.distinctBy { it.videoId }
        for (t in out) memory.add(t.videoId, SessionMemory.recordingKey(t.title, t.artists.firstOrNull()?.name))
        return out
    }

    private fun queueIds(): Set<String> {
        val p = player()
        return (0 until p.mediaItemCount).mapTo(HashSet()) { p.getMediaItemAt(it).mediaId }
    }

    // ---------------------------------------------------------------- events

    fun onTransition(item: MediaItem?, reason: Int) {
        val p = player()
        if (item != null) {
            memory.add(item.mediaId, SessionMemory.recordingKey(item.mediaMetadata.title?.toString().orEmpty(), item.firstArtist))
            MixBook.notePlayed(item.mediaId)
        }
        val repeat = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
        // repeat-all with shuffle and 3+ songs: each pass gets a new order that avoids the previous opener (uniform at
        // once, the mix order a moment later)
        if (p.shuffleModeEnabled && p.repeatMode == Player.REPEAT_MODE_ALL && p.mediaItemCount >= 3 && remainingInPlayOrder() == 0) {
            p.setShuffleOrder(QueueShuffle.newPass(p.mediaItemCount, p.currentMediaItemIndex, previousPassFirst, random))
            previousPassFirst = firstOf(p)
            orderTouched = false
            plannedVersion = -1
            plan(fixed = emptyList(), listFirst = false, last = p.currentMediaItemIndex)
        } else if (p.shuffleModeEnabled && !orderTouched && (plannedVersion < 0 || MixBook.version - plannedVersion >= RELEARN)) {
            // shuffle learned enough since this order was made (or it could not be made): the waiting songs again
            planWaiting()
        }
        maybeExtend(repeatTransition = repeat)
        scheduleSave()
    }

    private fun firstOf(p: ExoPlayer): Int = p.currentTimeline.takeIf { !it.isEmpty }?.getFirstWindowIndex(true) ?: C.INDEX_UNSET

    /** Shuffle turned on: a new pass starts with the current song. */
    fun onShuffleChanged(enabled: Boolean) {
        val p = player()
        if (!enabled || p.mediaItemCount == 0) {
            scheduleSave()
            return
        }
        val cur = p.currentMediaItemIndex.coerceAtLeast(0)
        // a plain pass at once (the mix order follows a moment later)
        p.setShuffleOrder(
            if (prefs.now(PlaybackPrefs.ShuffleListFirst)) {
                QueueShuffle.listFirst(p.mediaItemCount, cur, { p.getMediaItemAt(it).mediaMetadata.extras?.getString(EXTRA_ORIGIN) != ORIGIN_ADDED }, random)
            } else {
                QueueShuffle.firstAt(p.mediaItemCount, cur, random)
            },
        )
        planPass(cur)
        previousPassFirst = cur
        scheduleSave()
    }

    fun onTimelineChanged() {
        val p = player()
        pendingOrder?.let { o ->
            if (o.size == p.mediaItemCount) {
                pendingOrder = null
                p.setShuffleOrder(QueueShuffle.of(o, p.mediaItemCount))
            }
        }
        if (p.mediaItemCount == 0) PlaybackHub.suggestionState.value = emptyList()
    }

    /** Playback reached the end of the queue. Autoplay continues to a next song if one exists. */
    fun onEnded() {
        val p = player()
        if (p.hasNextMediaItem() && prefs.now(PlaybackPrefs.Autoplay)) {
            p.seekToNextMediaItem()
            p.play()
            return
        }
        maybeExtend()
    }

    // ---------------------------------------------------------------- the mix order (14.10, beta 31)

    private var planJob: Job? = null
    private var planToken = 0

    /** The user reordered or inserted songs in this pass: shuffle leaves the order alone until the next pass. */
    private var orderTouched = false

    /** [MixBook.version] when the order in use was made (-1: not made yet or dropped). */
    private var plannedVersion = -1

    private fun touch() {
        orderTouched = true
        planToken++
        planJob?.cancel()
    }

    private fun artistsOf(m: MediaItem): List<String> =
        m.mediaMetadata.extras?.getString(EXTRA_ARTIST_NAMES)?.split('\u001F')?.filter { it.isNotBlank() }
            ?: m.mediaMetadata.artist?.toString()?.split(", ")?.filter { it.isNotBlank() }.orEmpty()

    /** A new shuffle pass that starts with [first]; the order already set stands until the mix order is ready. */
    private fun planPass(first: Int) {
        orderTouched = false
        plannedVersion = -1
        plan(fixed = listOf(first), listFirst = prefs.now(PlaybackPrefs.ShuffleListFirst), last = null)
    }

    /** The songs after the next one in mix order again (new pages came, or shuffle learned enough). */
    private fun planWaiting() {
        val p = player()
        if (!p.shuffleModeEnabled || orderTouched) return
        val order = playOrder()
        val cur = order.indexOf(p.currentMediaItemIndex)
        if (cur < 0) return
        val keep = minOf(order.size, cur + 2)
        if (order.size - keep < 2) return
        plan(order.subList(0, keep).toList(), listFirst = prefs.now(PlaybackPrefs.ShuffleListFirst), last = null)
    }

    /**
     * Works out the mix order off the main thread ([MixBook.order]: [fixed] in front, [last] at the end) and sets it
     * only if the queue, the playing song and the user's arrangement are still the same.
     */
    private fun plan(fixed: List<Int>, listFirst: Boolean, last: Int?) {
        val p = player()
        val n = p.mediaItemCount
        if (n < 3) return
        val entries =
            List(n) { i ->
                val m = p.getMediaItemAt(i)
                MixBook.Entry(m.mediaId, m.mediaMetadata.title?.toString(), artistsOf(m), m.mediaMetadata.extras?.getString(EXTRA_ORIGIN) != ORIGIN_ADDED)
            }
        val token = ++planToken
        val playing = p.currentMediaItemIndex
        val version = MixBook.version
        planJob?.cancel()
        planJob =
            scope.launch {
                val order = withContext(Dispatchers.Default) { runCatching { MixBook.order(entries, fixed, listFirst, last, random) }.getOrNull() } ?: return@launch
                val q = player()
                if (token != planToken || orderTouched || !q.shuffleModeEnabled || q.mediaItemCount != n || q.currentMediaItemIndex != playing) return@launch
                for (i in 0 until n) if (q.getMediaItemAt(i).mediaId != entries[i].id) return@launch
                if (order.size != n || order.toSet().size != n) return@launch
                q.setShuffleOrder(QueueShuffle.fromPlayOrder(order))
                plannedVersion = version
                scheduleSave()
            }
    }

    // ---------------------------------------------------------------- play order helpers

    /** Indices in play order (shuffled when shuffle is on). */
    fun playOrder(): List<Int> {
        val p = player()
        val t = p.currentTimeline
        if (t.isEmpty) return emptyList()
        val shuffle = p.shuffleModeEnabled
        val out = ArrayList<Int>(t.windowCount)
        var i = t.getFirstWindowIndex(shuffle)
        while (i != C.INDEX_UNSET && out.size < t.windowCount) {
            out += i
            i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, shuffle)
        }
        return out
    }

    fun remainingInPlayOrder(): Int {
        val order = playOrder()
        val p = order.indexOf(player().currentMediaItemIndex)
        return if (p < 0) order.size else order.size - p - 1
    }

    fun firstInPlayOrder(): Int = playOrder().firstOrNull() ?: 0

    // ---------------------------------------------------------------- persistence

    /** Saves the queue 1.5 s after the last change (several changes become one save). */
    fun scheduleSave() {
        if (restoring?.isActive == true) return
        saveJob?.cancel()
        saveJob =
            scope.launch {
                delay(1_500)
                saveNow()
            }
    }

    /** Snapshot on the main thread, written on a background thread. */
    fun saveNow(sync: Boolean = false) {
        if (!prefs.now(PlaybackPrefs.PersistentQueue)) return
        val p = player()
        val count = p.mediaItemCount
        val q: SavedQueue
        val st: SavedState
        if (count == 0) {
            q = SavedQueue(emptyList())
            st = SavedState(0, null, 0, p.repeatMode, p.shuffleModeEnabled)
        } else {
            val order = playOrder().toIntArray().let { if (it.size == count) it else IntArray(count) { i -> i } }
            val keep = QueueStore.window(order, p.currentMediaItemIndex)
            val keptSorted = keep.sorted()
            val newIndexOf = HashMap<Int, Int>(keptSorted.size * 2)
            keptSorted.forEachIndexed { i, old -> newIndexOf[old] = i }
            val items = keptSorted.map { p.getMediaItemAt(it).toSaved() }
            val shuffledOrder = if (p.shuffleModeEnabled) keep.map { newIndexOf.getValue(it) } else null
            val f = feed
            val savedFeed =
                when (f) {
                    is Feed.Radio -> SavedFeed("radio", f.seedId, f.playlistId, f.continuation)
                    is Feed.Pages -> SavedFeed("pages", null, f.playlistId, f.continuation)
                    null -> null
                }
            q = SavedQueue(items, shuffledOrder, title, savedFeed)
            val idx = newIndexOf[p.currentMediaItemIndex] ?: 0
            st = SavedState(idx, p.currentMediaItem?.mediaId, p.currentPosition.coerceAtLeast(0), p.repeatMode, p.shuffleModeEnabled, p.playbackParameters.speed, p.playbackParameters.pitch)
        }
        val write = {
            store.saveQueue(q)
            store.saveState(st)
        }
        if (sync) write() else scope.launch(Dispatchers.IO) { write() }
    }

    /** Saves only the player state (position, index, repeat, shuffle): every 15 s while it changes. */
    fun saveState() {
        if (!prefs.now(PlaybackPrefs.PersistentQueue) || restoring?.isActive == true) return
        val p = player()
        if (p.mediaItemCount == 0) return
        // the queue file holds a window of the queue; its index is found by the song id at restore
        val st = SavedState(-1, p.currentMediaItem?.mediaId, p.currentPosition.coerceAtLeast(0), p.repeatMode, p.shuffleModeEnabled, p.playbackParameters.speed, p.playbackParameters.pitch)
        scope.launch(Dispatchers.IO) { store.saveState(st) }
    }

    private fun saveSimilarSoon() {
        val list = PlaybackHub.suggestionState.value
        scope.launch(Dispatchers.IO) { store.saveSimilar(SavedSimilar(list.map { it.toSaved() })) }
    }

    /** The saved queue as items + start, for the system's "resume playback" request. */
    suspend fun savedForResumption(): Triple<List<MediaItem>, Int, Long>? =
        withContext(Dispatchers.IO) {
            val q = store.loadQueue() ?: return@withContext null
            if (q.items.isEmpty()) return@withContext null
            val st = store.loadState()
            val items = q.items.map { it.toMediaItem() }
            val idx = indexFor(q, st)
            pendingOrder = if (st?.shuffle == true) q.order?.toIntArray() else null
            Triple(items, idx, st?.positionMs ?: 0L)
        }

    private fun indexFor(q: SavedQueue, st: SavedState?): Int {
        if (st == null) return 0
        val byId = st.mediaId?.let { id -> q.items.indexOfFirst { it.id == id } } ?: -1
        return when {
            st.index in q.items.indices && q.items[st.index].id == st.mediaId -> st.index
            byId >= 0 -> byId
            else -> 0
        }
    }

    /**
     * At start the queue is restored paused at the saved song and position with the same shuffle order. A song the
     * user taps before the restore finishes wins (the saved queue is dropped).
     */
    fun restore() {
        if (!prefs.now(PlaybackPrefs.PersistentQueue)) return
        store.sweep()
        restoring =
            scope.launch {
                val loaded =
                    withContext(Dispatchers.IO) {
                        val q = store.loadQueue()
                        val st = store.loadState()
                        val sim = store.loadSimilar()
                        Triple(q, st, sim)
                    }
                val (q, st, sim) = loaded
                val p = player()
                if (userTookOver || p.mediaItemCount > 0 || q == null || q.items.isEmpty()) return@launch
                val items = q.items.map { it.toMediaItem() }
                val idx = indexFor(q, st)
                title = q.title
                p.setMediaItems(items, idx, st?.positionMs ?: 0L)
                p.playlistMetadata = MediaMetadata.Builder().setTitle(q.title).build()
                val remember = prefs.now(PlaybackPrefs.RememberShuffleRepeat)
                if (remember && st != null) {
                    p.repeatMode = st.repeatMode
                    p.shuffleModeEnabled = st.shuffle
                }
                if (p.shuffleModeEnabled) {
                    val saved = q.order?.let { QueueShuffle.of(it.toIntArray(), items.size) }
                    p.setShuffleOrder(saved ?: QueueShuffle.firstAt(items.size, idx, random))
                    // a restored order may be the user's own: left alone until the next pass
                    if (saved == null) planPass(idx) else orderTouched = true
                }
                p.playWhenReady = false
                p.prepare()
                q.feed?.let { f ->
                    feed =
                        when (f.kind) {
                            "radio" -> f.seedId?.let { Feed.Radio(it, f.playlistId, f.continuation, fromPlayer = false) }
                            "pages" -> f.playlistId?.let { Feed.Pages(it, f.continuation) }
                            else -> null
                        }
                }
                sim?.items?.let { s -> PlaybackHub.suggestionState.value = s.map { it.toMediaItem() } }
            }
    }

    fun onUserPickedSong() {
        userTookOver = true
    }

    fun clearSaved() {
        scope.launch(Dispatchers.IO) { store.clear() }
    }

    companion object {
        const val ORIGIN_LIST = "list"
        const val ORIGIN_ADDED = "added"
    }
}

/**
 * Songs heard or suggested this session (at most [capacity]), by id and by recording: titles compared without
 * "(Official Video)", "[4K]", "lyrics" and similar, against the first artist without " - Topic". Remix, live and cover
 * stay separate because those words stay in the key.
 */
internal class SessionMemory(private val capacity: Int) {
    private val ids = LinkedHashSet<String>()
    private val recordings = LinkedHashSet<String>()

    fun add(id: String, recording: String) {
        ids.remove(id)
        ids.add(id)
        recordings.remove(recording)
        recordings.add(recording)
        while (ids.size > capacity) ids.remove(ids.first())
        while (recordings.size > capacity) recordings.remove(recordings.first())
    }

    fun contains(id: String, recording: String): Boolean = id in ids || recording in recordings

    companion object {
        private val NOISE =
            listOf(
                "official music video", "official video", "official audio", "official lyric video", "lyric video", "lyrics video",
                "lyrics", "lyric", "music video", "video clip", "official", "audio", "visualizer", "visualiser", "hd", "hq", "4k", "mv", "m/v",
            )

        fun recordingKey(title: String, firstArtist: String?): String {
            var t = title.lowercase()
            // drop bracket parts that only carry noise words
            val sb = StringBuilder()
            var i = 0
            while (i < t.length) {
                val c = t[i]
                val close = when (c) { '(' -> ')'; '[' -> ']'; else -> null }
                if (close != null) {
                    val end = t.indexOf(close, i + 1)
                    if (end > i) {
                        val inner = t.substring(i + 1, end).trim()
                        if (NOISE.any { inner == it || inner.startsWith("$it ") || inner.endsWith(" $it") } || inner.isEmpty()) {
                            i = end + 1
                            continue
                        }
                    }
                }
                sb.append(c)
                i++
            }
            t = sb.toString()
            for (n in NOISE) t = t.replace(" - $n", " ")
            val words = t.map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }
            val artist = firstArtist.orEmpty().lowercase().removeSuffix(" - topic").trim()
            return words.joinToString(" ") + "|" + artist
        }
    }
}
