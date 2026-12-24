package com.auvalys.music.feature.live

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.Thumbnail
import com.auvalys.engine.model.Track
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.playback.PlaybackPrefs
import com.auvalys.music.playback.EXTRA_ARTIST_NAMES
import com.auvalys.music.playback.EXTRA_ORIGIN
import com.auvalys.music.playback.InsertHint
import com.auvalys.music.playback.QueueController
import com.auvalys.music.playback.PlaybackHub
import com.auvalys.music.playback.QueueRequest
import com.auvalys.music.playback.QueueShuffle
import com.auvalys.music.playback.UserCommand
import com.auvalys.music.playback.durationSec
import com.auvalys.music.playback.toMediaItem
import com.auvalys.music.playback.withExtra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * The player side of Dengar Bersama (DENGAR-BERSAMA.md section 4, DENGAR-BERSAMA-2.md 3.2), inside the playback
 * service's world: it moves the service's own player ([PlaybackHub.service]) on the main thread from the app's scope,
 * never from a screen, so following the host goes on with the screen off.
 * - A listener follows every new room state: another song is loaded at the room's position (the queue becomes the
 *   room's, so the next song is ready early); the same song is seeked only when it is more than 700 ms off; play and
 *   pause follow. Every half second the drift is measured: 40 to 700 ms off, the speed is nudged (0.97 to 1.03, the
 *   pitch stays) until it is within 20 ms ([LiveDrift]). A seek or load that has to wait for the stream lands a learned
 *   lead ahead, so the phone starts where the room will be. A song that fails here is not forced again.
 * - A listener who pauses, seeks or picks another song while only the host controls leaves the sync; when everyone may
 *   control, that change goes to the room instead.
 * - The host (and the one who controls) sends the playback at once on every change and every 10 s while playing; the
 *   position goes half the round trip ahead (the server stamps the frame when it arrives).
 * - Songs added in the room ([addFromRoom]) go into a block right after the playing song ([LiveRoomQueue]), so the room
 *   sees them at once in its "Berikutnya" (the welcome's `queueMax`: 20 songs on server 0.7.0, 50 on 0.7.1); the host
 *   keeps its own songs after what the room sees when someone else who may control changes the room's list. A tap on a
 *   song in the room's queue plays it now and keeps the songs that were before it ([playNow]); the host can start one
 *   of its own playlists in the room ([playInRoom]).
 * The changes made here never count as the user's ([PlaybackHub.userCommands] only carries a person's commands).
 */
internal object LivePlayback {
    private const val TAG = "AuvalysLive"

    private var graph: AppGraph? = null
    private var started = false
    private var attached: ExoPlayer? = null
    private val unplayable = HashSet<String>()
    private var lastSeekAt = 0L
    private var lastSentAt = 0L

    /** Until then the player's events are this object's own changes (not sent back to the room). */
    private var selfUntil = 0L

    /** Until then a controller's own queue changes ("Berikutnya", an accepted suggestion) go to the room. */
    private var userUntil = 0L
    private var lastApplied: LivePlay? = null
    private var sendJob: Job? = null
    private var wasHost = false
    private var wasFollowing = true
    private var roomId: String? = null

    // the speed nudge: the speed it started from and the one set here (another change of the speed is a new base)
    private var nudging = false
    private var nudgeBase: PlaybackParameters? = null
    private var nudgeSet: PlaybackParameters? = null

    // how far ahead a seek or load outside the buffer lands (learned from how long the stream took)
    private var seekLeadMs = 300L
    private var loadLeadMs = 800L
    private var waitingSince = 0L
    private var waitingLoad = false
    private var bufferingSince = 0L

    private fun now() = SystemClock.elapsedRealtime()

    private val player: ExoPlayer? get() = PlaybackHub.service?.player

    /** How many next songs the room sees: the welcome's `queueMax` (20 on server 0.7.0, 50 on 0.7.1). */
    private fun queueMax(): Int = LiveConnection.limits.value.queueMax

    /** Started once with the app; everything runs on the main thread. */
    fun start(graph: AppGraph) {
        if (started) return
        started = true
        this.graph = graph
        graph.scope.launch(Dispatchers.Main) {
            combine(LiveRoom.room, LiveRoom.play, LiveRoom.following) { r, p, f -> Triple(r, p, f) }.collect { (room, play, following) -> onRoom(room, play, following) }
        }
        graph.scope.launch(Dispatchers.Main) { PlaybackHub.userCommands.collect { onUser(it) } }
        // debug builds: pretend requests, limits and a long queue for the room's checks (never in preview or release builds)
        if (com.auvalys.music.BuildConfig.DEBUG) LiveDebugRequests.register(graph)
        graph.scope.launch(Dispatchers.Main) {
            PlaybackHub.issue.collect { issue ->
                val room = LiveRoom.room.value ?: return@collect
                val song = LiveRoom.play.value?.song ?: return@collect
                if (issue == null || LiveRoom.isHost(room) || issue.mediaId != song.id) return@collect
                unplayable += song.id
                LiveRoom.listenState.value = LiveRoom.Listen.UNPLAYABLE
                runCatching {
                    stopNudge()
                    player?.pause()
                }
            }
        }
    }

    private var ticker: Job? = null

    /** The half-second check (drift, periodic send, keeping-up state) runs only while the user is in a room. */
    private fun ticking(on: Boolean) {
        val g = graph ?: return
        if (!on) {
            ticker?.cancel()
            ticker = null
            return
        }
        if (ticker?.isActive == true) return
        ticker =
            g.scope.launch(Dispatchers.Main) {
                while (isActive) {
                    delay(LiveDrift.CHECK_MS)
                    runCatching { tick() }.onFailure { Log.w(TAG, "tick failed: ${it.javaClass.simpleName}") }
                }
            }
    }

    // ---------------------------------------------------------------- room changes

    private fun onRoom(room: LiveRoomInfo?, play: LivePlay?, following: Boolean) {
        ticking(room != null)
        if (room == null) {
            roomId = null
            stopNudge()
            detach()
            unplayable.clear()
            lastApplied = null
            wasHost = false
            wasFollowing = true
            waitingSince = 0L
            bufferingSince = 0L
            return
        }
        attach()
        // another room (joined from this one): nothing of the old one is carried over
        if (room.id != roomId) {
            roomId = room.id
            unplayable.clear()
            lastApplied = null
            // a new room of this host gets the playback at once too
            wasHost = false
            stopNudge()
        }
        val host = LiveRoom.isHost(room)
        if (host && !wasHost) {
            stopNudge()
            sendSoon(0)
        }
        wasHost = host
        // "Ikuti lagi": the latest state again, even when it was seen before
        if (following && !wasFollowing) lastApplied = null
        if (!following) stopNudge()
        wasFollowing = following
        applyIfNeeded(room, play, following)
    }

    private fun applyIfNeeded(room: LiveRoomInfo, play: LivePlay?, following: Boolean) {
        if (play == null || play === lastApplied) return
        val mine = play.by != null && play.by == LiveRoom.myId
        // the host follows only what others changed (everyone may control); listeners follow while in sync
        val apply = if (LiveRoom.isHost(room)) room.controlAll && !mine else following && !mine
        if (!apply) return
        val done = runCatching { follow(play) }.onFailure { Log.w(TAG, "follow failed: ${it.javaClass.simpleName}") }.getOrDefault(false)
        if (done) lastApplied = play
    }

    /** False while there is no player to move (the service is not running yet). */
    private fun follow(play: LivePlay): Boolean {
        val p = player ?: return false
        val local =
            LiveFollow.Local(
                songId = p.currentMediaItem?.mediaId,
                posMs = p.currentPosition.coerceAtLeast(0L),
                playing = p.playWhenReady,
                buffering = p.playbackState == Player.STATE_BUFFERING,
            )
        when (val a = LiveFollow.decide(local, play, LiveConnection.serverNow(), now() - lastSeekAt, unplayable)) {
            is LiveFollow.Action.Load -> load(a, play)
            is LiveFollow.Action.Adjust -> {
                selfUntil = now() + 1_500
                val playing = a.play ?: p.playWhenReady
                a.seekTo?.let { seekTo(p, it, playing && play.playing) }
                a.play?.let { on ->
                    if (on && p.playbackState == Player.STATE_IDLE) p.prepare()
                    if (!on) stopNudge(p)
                    p.playWhenReady = on
                }
                syncQueue(p, play)
            }
            LiveFollow.Action.None -> syncQueue(p, play)
        }
        return true
    }

    private fun load(a: LiveFollow.Action.Load, play: LivePlay) {
        val service = PlaybackHub.service ?: return
        val g = graph ?: return
        stopNudge()
        val songs = listOf(a.song) + play.queue.filter { it.id != a.song.id }
        // the songs this phone knew as the room's own stay so (a member who may control adds after them)
        val p = service.player
        val roomId = LiveRoom.room.value?.id
        val before = upcoming(p)
        val beforeIds = before.map { p.getMediaItemAt(it).mediaId }
        val marked = before.mapNotNullTo(HashSet()) { i -> p.getMediaItemAt(i).takeIf { it.isRoomSong(roomId) }?.mediaId }
        val marks = LiveRoomQueue.marks(beforeIds, marked, songs.map { it.id })
        // a playing room moves on while the stream loads: start where it will be
        val lead = if (a.playing) loadLeadMs else 0L
        val end = a.song.dur?.takeIf { it > 0 }?.let { it * 1000L - 1_000L }
        val start = (a.posMs + lead).let { if (end != null && end > 0) it.coerceAtMost(maxOf(a.posMs, end)) else it }
        selfUntil = now() + 2_500
        lastSeekAt = now()
        waitingSince = if (a.playing) now() else 0L
        waitingLoad = true
        service.setQueue(
            QueueRequest(
                items = songs.mapIndexed { i, s -> s.toMediaItem().markedFor(roomId, marks[i]) },
                startIndex = 0,
                startPositionMs = start,
                title = g.app.getString(R.string.live_title),
                shuffle = false,
                playWhenReady = a.playing,
            ),
        )
    }

    /**
     * Seeks to the room's [target]. Inside what is buffered the seek is immediate; outside it (and while playing) it
     * lands the learned lead ahead, since the room moves on while the stream loads.
     */
    private fun seekTo(p: ExoPlayer, target: Long, playing: Boolean) {
        stopNudge(p)
        val inBuffer = target >= p.currentPosition && target + 300 <= p.bufferedPosition
        val lead = if (playing && !inBuffer) seekLeadMs else 0L
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        val to = (target + lead).let { if (dur != null) it.coerceAtMost(maxOf(target, dur - 1_000)) else it }
        lastSeekAt = now()
        waitingSince = if (lead > 0) now() else 0L
        waitingLoad = false
        p.seekTo(to)
    }

    /**
     * The songs after the current one (play order) become the room's queue when they differ (same song only). The host
     * takes another controller's list but keeps its own songs after the ones the room sees ([LiveRoomQueue.hostNext]);
     * songs this phone has keep their items (the room's marks stay), the room's new ones are marked when someone put
     * them in between. Only the part from the first difference on is replaced, so the next song stays ready.
     */
    private fun syncQueue(p: ExoPlayer, play: LivePlay) {
        val song = play.song ?: return
        val service = PlaybackHub.service ?: return
        val cur = p.currentMediaItemIndex
        if (cur == C.INDEX_UNSET || p.currentMediaItem?.mediaId != song.id) return
        val roomId = LiveRoom.room.value?.id
        val localItems = upcoming(p).map { p.getMediaItemAt(it) }
        val localIds = localItems.map { it.mediaId }
        val room = play.queue.filter { it.id != song.id }
        val roomIds = room.map { it.id }
        val ids = if (LiveRoom.isHost()) LiveRoomQueue.hostNext(localIds, roomIds, queueMax()) else roomIds
        if (ids == localIds) return
        val keep = LiveRoomQueue.commonPrefix(localIds, ids)
        val marked = localItems.filter { it.isRoomSong(roomId) }.mapTo(HashSet()) { it.mediaId }
        val marks = LiveRoomQueue.marks(localIds, marked, ids)
        // the items this phone has (the first unused copy of each id), else the room's song
        val have = HashMap<String, ArrayDeque<MediaItem>>()
        for (m in localItems) have.getOrPut(m.mediaId) { ArrayDeque() }.addLast(m)
        val songs = room.associateBy { it.id }
        val items =
            ids.mapIndexedNotNull { i, id ->
                val item = have[id]?.removeFirstOrNull() ?: songs[id]?.toMediaItem() ?: return@mapIndexedNotNull null
                item.markedFor(roomId, marks[i])
            }
        selfUntil = now() + 1_500
        service.arrange { x -> replaceAfter(x, keep, items.drop(keep)) }
    }

    /** Shuffle was turned on in a room: the room's waiting songs stay next ([LiveRoomQueue.roomFirst]). */
    private fun keepRoomFirst() {
        val service = PlaybackHub.service ?: return
        val roomId = LiveRoom.room.value?.id ?: return
        val p = service.player
        if (!p.shuffleModeEnabled) return
        val want = LiveRoomQueue.roomFirst(playOrder(p), p.currentMediaItemIndex) { i -> p.getMediaItemAt(i).isRoomSong(roomId) } ?: return
        service.arrange { x -> if (x.mediaItemCount == want.size) x.setShuffleOrder(QueueShuffle.fromPlayOrder(want)) }
    }

    /** Removes the songs after the playing one from play position [keep] on, then adds [items] after the kept ones. */
    private fun replaceAfter(p: ExoPlayer, keep: Int, items: List<MediaItem>) {
        val gone = upcoming(p).drop(keep).sortedDescending()
        var i = 0
        while (i < gone.size) {
            // one call per run of neighbouring indices
            var j = i
            while (j + 1 < gone.size && gone[j + 1] == gone[j] - 1) j++
            p.removeMediaItems(gone[j], gone[i] + 1)
            i = j + 1
        }
        if (items.isEmpty()) return
        val order = playOrder(p)
        val cur = order.indexOf(p.currentMediaItemIndex)
        if (cur < 0) return
        val last = cur + keep
        val at = order.getOrNull(last) ?: return
        InsertHint.with(InsertHint.AtPosition(last + 1)) { p.addMediaItems(at + 1, items) }
    }

    // ---------------------------------------------------------------- songs added in the room

    /**
     * "Tambah lagu", an accepted suggestion ([next] = "Putar berikutnya"): [songs] go into this phone's queue as the room's
     * own ([LiveRoomQueue.spot]: after the room's songs waiting right after the playing one, or right after it for
     * [next]), so the room sees them at once. Nothing loaded: the first one starts. "Each song only once" removes other
     * copies first. False when there is no player (the caller adds the usual way).
     */
    fun addFromRoom(songs: List<LiveSong>, next: Boolean): Boolean {
        val service = PlaybackHub.service ?: return false
        val g = graph ?: return false
        val roomId = LiveRoom.room.value?.id ?: return false
        if (songs.isEmpty()) return true
        val items = songs.map { it.toMediaItem().withExtra(EXTRA_ORIGIN, QueueController.ORIGIN_ADDED).markedFor(roomId, true) }
        // a member who may control: the player's events of this change are theirs (they go to the room)
        userUntil = now() + 3_000
        if (service.player.mediaItemCount == 0) {
            service.setQueue(QueueRequest(items, 0, title = g.app.getString(R.string.live_title), shuffle = false))
        } else {
            val single = g.prefs.now(PlaybackPrefs.NoDuplicates)
            service.arrange { p -> insertForRoom(p, items, roomId, next, single) }
        }
        sendSoon(0)
        return true
    }

    private fun insertForRoom(p: ExoPlayer, items: List<MediaItem>, roomId: String, next: Boolean, single: Boolean) {
        if (single) {
            val ids = items.mapTo(HashSet()) { it.mediaId }
            for (i in p.mediaItemCount - 1 downTo 0) if (i != p.currentMediaItemIndex && p.getMediaItemAt(i).mediaId in ids) p.removeMediaItem(i)
        }
        val spot =
            LiveRoomQueue.spot(playOrder(p), p.currentMediaItemIndex, { i -> p.getMediaItemAt(i).isRoomSong(roomId) }, next)
                ?: LiveRoomQueue.Spot(p.mediaItemCount, p.mediaItemCount)
        InsertHint.with(InsertHint.AtPosition(spot.position)) { p.addMediaItems(spot.index.coerceIn(0, p.mediaItemCount), items) }
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        if (p.playbackState == Player.STATE_ENDED && p.hasNextMediaItem()) {
            p.seekToNextMediaItem()
            p.play()
        }
    }

    /**
     * How many more songs the room's block takes while the room still sees all of them ([LiveRoomQueue.freeSlots]); null
     * when there is no player or no room. "Tambah lagu", an accepted request and "Tambah semua" check it first.
     */
    fun freeSlots(): Int? {
        val p = player ?: return null
        val roomId = LiveRoom.room.value?.id ?: return null
        if (p.mediaItemCount == 0) return queueMax()
        val block = LiveRoomQueue.blockSize(playOrder(p), p.currentMediaItemIndex) { i -> p.getMediaItemAt(i).isRoomSong(roomId) }
        return LiveRoomQueue.freeSlots(block, queueMax())
    }

    /**
     * A tap on a song of the room's "Berikutnya" (or its "Putar sekarang"): queue entry [index] (song [id]) plays now and
     * the songs that were between it and the playing one stay, in their order, right after it
     * ([LiveRoomQueue.playNowOrder]; a plain jump left them behind the playing song, where the room no longer sees them).
     * Their marks (added in the room, who requested them) go with them. False when there is no player (the caller jumps
     * the usual way).
     */
    fun playNow(index: Int, id: String): Boolean {
        val service = PlaybackHub.service ?: return false
        userUntil = now() + 3_000
        service.arrange { p -> jumpKeeping(p, index, id) }
        sendSoon(0)
        return true
    }

    private fun jumpKeeping(p: ExoPlayer, index: Int, id: String) {
        val order = playOrder(p)
        val current = p.currentMediaItemIndex
        // the index the sheet saw may be stale (a change came meanwhile): then the first copy of the song after the playing one
        val target =
            if (p.itemOrNull(index)?.mediaId == id) {
                index
            } else {
                order.drop(order.indexOf(current) + 1).firstOrNull { p.getMediaItemAt(it).mediaId == id } ?: return
            }
        if (target == current) return
        val want = LiveRoomQueue.playNowOrder(order, current, target)
        val at =
            when {
                // already next (or not after the playing song): a plain jump loses nothing
                want == null -> target
                !p.shuffleModeEnabled -> {
                    // the play order is the queue's order: the song moves to right after the playing one
                    val to = if (target > current) current + 1 else current
                    p.moveMediaItem(target, to)
                    to
                }
                else -> {
                    p.setShuffleOrder(QueueShuffle.fromPlayOrder(want))
                    target
                }
            }
        p.seekTo(at, 0L)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
    }

    private fun ExoPlayer.itemOrNull(i: Int): MediaItem? = if (i in 0 until mediaItemCount) getMediaItemAt(i) else null

    /**
     * "Putar playlist ini" in a room (round b57, the host's own playlists): the playlist's first song plays now, the
     * room's songs that were still waiting right after the playing one stay next, then the rest of the playlist
     * ([LiveRoomQueue.playlistStart]); the host's other queue is replaced. [songs] are songs others can play. False when
     * there is no player.
     */
    fun playInRoom(songs: List<LiveSong>, title: String): Boolean {
        val service = PlaybackHub.service ?: return false
        val roomId = LiveRoom.room.value?.id ?: return false
        if (songs.isEmpty()) return true
        val p = service.player
        val order = playOrder(p)
        val cur = order.indexOf(p.currentMediaItemIndex)
        val block = if (cur < 0) emptyList() else order.drop(cur + 1).takeWhile { p.getMediaItemAt(it).isRoomSong(roomId) }.map { p.getMediaItemAt(it) }
        val list = songs.map { it.toMediaItem() }
        userUntil = now() + 3_000
        service.setQueue(QueueRequest(LiveRoomQueue.playlistStart(list, block), 0, title = title, shuffle = false))
        sendSoon(0)
        return true
    }

    private fun MediaItem.isRoomSong(roomId: String?): Boolean = roomId != null && mediaMetadata.extras?.getString(EXTRA_LIVE_ROOM) == roomId

    private fun MediaItem.markedFor(roomId: String?, on: Boolean): MediaItem =
        if (roomId == null || on == isRoomSong(roomId)) this else withExtra(EXTRA_LIVE_ROOM, if (on) roomId else "")

    /** The queue's indices in play order (shuffle respected). */
    private fun playOrder(p: ExoPlayer): List<Int> {
        val t = p.currentTimeline
        if (t.isEmpty) return emptyList()
        val out = ArrayList<Int>(t.windowCount)
        var i = t.getFirstWindowIndex(p.shuffleModeEnabled)
        while (i != C.INDEX_UNSET && out.size < t.windowCount) {
            out += i
            i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled)
        }
        return out
    }

    /** The indices after the playing song in play order (all of them). */
    private fun upcoming(p: ExoPlayer): List<Int> {
        val order = playOrder(p)
        val cur = order.indexOf(p.currentMediaItemIndex)
        return if (cur < 0) emptyList() else order.subList(cur + 1, order.size).toList()
    }

    /** Debug builds ([LiveDebugRequests]): the queue's indices in play order. */
    internal fun debugOrder(): List<Int> = player?.let { playOrder(it) }.orEmpty()

    /** Debug builds ([LiveDebug]): the room's playback as the server would echo the host's own (a pretend room sends nothing). */
    internal fun debugEcho(): LivePlay? {
        val p = player ?: return null
        val item = p.currentMediaItem ?: return null
        val song = item.toLiveSong()?.copy(by = item.requester())
        val queue = nextItems(p, queueMax()).mapNotNull { m -> m.toLiveSong()?.copy(by = m.requester()) }
        return LivePlay(song, p.currentPosition, p.isPlaying, queue, LiveConnection.serverNow(), LiveRoom.myId)
    }

    /** Debug builds ([LiveDebug]): the play order, one line per song ("now" = playing, "room" = added in the room). */
    internal fun debugQueue(): List<String> {
        val p = player ?: return emptyList()
        val roomId = LiveRoom.room.value?.id
        val order = playOrder(p)
        val cur = order.indexOf(p.currentMediaItemIndex)
        return order.mapIndexed { pos, i ->
            val m = p.getMediaItemAt(i)
            val tag =
                when {
                    pos == cur -> "now "
                    pos > cur && m.isRoomSong(roomId) -> "room"
                    else -> "    "
                }
            "$pos [$i] $tag ${m.mediaId} ${m.mediaMetadata.title}"
        }
    }

    // ---------------------------------------------------------------- the speed nudge

    /** Plays at [rate] times the speed it had (the pitch stays); a speed changed by someone else meanwhile is the new base. */
    private fun nudge(p: ExoPlayer, rate: Float) {
        val cur = p.playbackParameters
        if (!nudging || nudgeSet != cur) nudgeBase = cur
        nudging = true
        val base = nudgeBase ?: cur
        val want = PlaybackParameters((base.speed * rate).coerceIn(0.25f, 4f), base.pitch)
        if (abs(cur.speed - want.speed) >= 0.001f) p.playbackParameters = want
        nudgeSet = p.playbackParameters
    }

    /** Back to the speed from before the nudge (unless someone changed the speed meanwhile). */
    private fun stopNudge(p: ExoPlayer? = player) {
        if (!nudging) return
        nudging = false
        val base = nudgeBase
        val set = nudgeSet
        nudgeBase = null
        nudgeSet = null
        if (p != null && base != null && p.playbackParameters == set) runCatching { p.playbackParameters = base }
    }

    // ---------------------------------------------------------------- the user's own commands

    private fun onUser(@Suppress("UNUSED_PARAMETER") cmd: UserCommand) {
        val room = LiveRoom.room.value ?: return
        when {
            // the host's changes are sent by the player listener
            LiveRoom.isHost(room) -> {}
            room.controlAll -> {
                userUntil = now() + 3_000
                sendSoon(0)
            }
            else -> LiveRoom.leaveSync()
        }
    }

    /**
     * The room screen changed this phone's queue for the room (moved, removed, played or added a song): the change goes
     * to the room as soon as the player has it (the host's player listener does this anyway; a member who may control
     * needs it).
     */
    fun userChanged() {
        userUntil = now() + 3_000
        sendSoon(0)
    }

    // ---------------------------------------------------------------- sending the playback

    private val listener =
        object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                val room = LiveRoom.room.value ?: return
                if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_READY) learnLead()
                // shuffle on: the new pass is made in this same event; the room's songs go back in front right after it
                if (events.contains(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED) && player.shuffleModeEnabled) graph?.scope?.launch(Dispatchers.Main) { keepRoomFirst() }
                val controls = LiveRoom.isHost(room) || (room.controlAll && now() < userUntil)
                if (!controls || now() < selfUntil) return
                if (events.containsAny(
                        Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_TIMELINE_CHANGED,
                    )
                ) {
                    // at once: the events of one change arrive together and make one frame
                    sendSoon(0)
                }
            }
        }

    /** A seek or load that waited for the stream is playing: the next one lands about that far ahead. */
    private fun learnLead() {
        val since = waitingSince
        if (since <= 0L) return
        waitingSince = 0L
        val took = now() - since
        if (took > 10_000) return
        if (waitingLoad) loadLeadMs = LiveDrift.nextLead(loadLeadMs, took) else seekLeadMs = LiveDrift.nextLead(seekLeadMs, took)
    }

    private fun attach() {
        val p = player ?: return
        if (attached === p) return
        attached?.removeListener(listener)
        p.addListener(listener)
        attached = p
    }

    private fun detach() {
        attached?.removeListener(listener)
        attached = null
        sendJob?.cancel()
    }

    private fun sendSoon(delayMs: Long) {
        val g = graph ?: return
        sendJob?.cancel()
        sendJob =
            g.scope.launch(Dispatchers.Main) {
                if (delayMs > 0) delay(delayMs)
                sendNow()
            }
    }

    private fun sendNow() {
        val room = LiveRoom.room.value ?: return
        if (!LiveRoom.canControl(room) || LiveRoom.fake) return
        val p = player ?: return
        val item = p.currentMediaItem ?: return
        // a song others cannot play (a file of this phone) goes as "no song, stopped"
        val limits = LiveConnection.limits.value
        val queue = nextItems(p, limits.queueMax * 2).mapNotNull { it.toLiveSong() }
        // a song that still loads at its start goes as "not playing yet": the listeners load it and start with it
        val playing = roomPlaying(p)
        val pos = LiveHostRules.sentPosition(p.currentPosition, playing, LiveConnection.rttMs())
        if (LiveConnection.send(LiveOut.play(item.toLiveSong(), pos, playing, queue, limits.queueMax, limits.sendBytes))) lastSentAt = now()
    }

    private fun tick() {
        val room = LiveRoom.room.value ?: return
        attach()
        val p = player ?: return
        if (LiveRoom.isHost(room)) {
            if (LiveHostRules.periodicDue(roomPlaying(p), lastSentAt, now())) sendNow()
            LiveRoom.listenState.value = LiveRoom.Listen.OK
            return
        }
        // a state that came while the service was not ready yet
        applyIfNeeded(room, LiveRoom.play.value, LiveRoom.following.value)
        keepUp(p, LiveRoom.play.value, LiveRoom.following.value)
    }

    /** A listener on the same song as the room: measure the drift and nudge, seek or leave it; then the keeping-up line. */
    private fun keepUp(p: ExoPlayer, play: LivePlay?, following: Boolean) {
        val song = play?.song
        val t = now()
        val buffering = p.playWhenReady && p.playbackState == Player.STATE_BUFFERING
        bufferingSince = if (buffering) bufferingSince.takeIf { it > 0L } ?: t else 0L
        var drift: Long? = null
        val same = song != null && p.currentMediaItem?.mediaId == song.id && song.id !in unplayable
        if (following && same && play != null && play.playing && p.playWhenReady && p.playbackState == Player.STATE_READY) {
            val target = LiveFollow.expected(play, LiveConnection.serverNow())
            val d = p.currentPosition - target
            drift = d
            when (val step = LiveDrift.step(d, nudging, canSeek = t - lastSeekAt >= LiveFollow.SEEK_COOLDOWN_MS)) {
                LiveDrift.Step.Normal -> stopNudge(p)
                is LiveDrift.Step.Nudge -> nudge(p, step.rate)
                LiveDrift.Step.Seek -> {
                    selfUntil = t + 1_500
                    seekTo(p, target, playing = true)
                }
            }
        } else {
            stopNudge(p)
        }
        LiveRoom.listenState.value =
            when {
                song != null && song.id in unplayable -> LiveRoom.Listen.UNPLAYABLE
                following && play?.playing == true && LiveDrift.catchingUp(if (bufferingSince > 0L) t - bufferingSince else 0L, drift) -> LiveRoom.Listen.CATCHING_UP
                else -> LiveRoom.Listen.OK
            }
    }

    private fun roomPlaying(p: ExoPlayer): Boolean =
        LiveHostRules.roomPlaying(p.playWhenReady, p.isPlaying, p.playbackState == Player.STATE_BUFFERING, p.currentPosition)

    /** The next songs in play order (shuffle respected, no repeat). */
    private fun nextItems(p: ExoPlayer, max: Int): List<MediaItem> {
        val t = p.currentTimeline
        if (t.isEmpty) return emptyList()
        val out = ArrayList<MediaItem>(max)
        var i = p.currentMediaItemIndex
        while (out.size < max) {
            i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled)
            if (i == C.INDEX_UNSET || i >= p.mediaItemCount) break
            out += p.getMediaItemAt(i)
        }
        return out
    }

    // ---------------------------------------------------------------- songs

    private fun MediaItem.toLiveSong(): LiveSong? {
        val m = mediaMetadata
        val names = m.extras?.getString(EXTRA_ARTIST_NAMES)?.split('\u001F')?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() } ?: m.artist?.toString()?.split(", ").orEmpty()
        return LiveOut.song(mediaId, m.title?.toString().orEmpty(), names.map { it.removeSuffix(" - Topic") }, m.artworkUri?.toString(), durationSec)
    }
}

/** Who requested this queue item (an accepted request), when the phone knows it. */
internal fun MediaItem.requester(): LiveSuggestionBy? = LiveRequester.decode(mediaMetadata.extras?.getString(EXTRA_LIVE_BY))

/** The item with who requested it ([by] null: unchanged). */
internal fun MediaItem.withRequester(by: LiveSuggestionBy?): MediaItem = if (by == null) this else withExtra(EXTRA_LIVE_BY, LiveRequester.encode(by))

/** A room song as a queue item of this phone. */
internal fun LiveSong.toTrack(): Track =
    Track(
        videoId = id,
        title = title,
        artists = artists.map { ArtistRef(it) },
        durationSec = dur,
        thumbnails = thumb?.let { listOf(Thumbnail(it, 544, 544)) }.orEmpty(),
    )

internal fun LiveSong.toMediaItem(): MediaItem = toTrack().toMediaItem().withRequester(by)
