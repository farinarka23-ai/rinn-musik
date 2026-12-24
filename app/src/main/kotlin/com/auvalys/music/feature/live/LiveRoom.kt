package com.auvalys.music.feature.live

import com.auvalys.music.AppGraph
import com.auvalys.music.feature.social.SocialIdentity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What a call to the server answered: done, or the live error code ("full", "not_found", "offline", ...). */
sealed interface LiveResult {
    data object Done : LiveResult

    /** [retryMs] = the server's wait, when it named one. */
    class Failed(val code: String, val retryMs: Long? = null) : LiveResult
}

/**
 * The room the user is in (DENGAR-BERSAMA.md section 3, DENGAR-BERSAMA-2.md 2.4 and 3.2): its state, the latest
 * playback, whether this phone follows it, the "Usulan" list; creating, joining, leaving and the host's settings.
 * Frames arrive from [LiveConnection] on its thread; screens read the flows; [LivePlayback] moves the player.
 */
internal object LiveRoom {
    private val _room = MutableStateFlow<LiveRoomInfo?>(null)
    val room: StateFlow<LiveRoomInfo?> = _room

    private val _play = MutableStateFlow<LivePlay?>(null)

    /** The room's last playback (null until the controller sent one). */
    val play: StateFlow<LivePlay?> = _play

    private val controlWatch = ControlWatch()
    private val _controller = MutableStateFlow<String?>(null)

    /** The member (not the host) who controls the music now when everyone may ([ControlWatch]); null = the host. */
    val controller: StateFlow<String?> = _controller

    private val _following = MutableStateFlow(true)

    /** False after the listener paused or seeked on their own ("Kamu keluar dari sinkron"). */
    val following: StateFlow<Boolean> = _following

    enum class Listen { OK, CATCHING_UP, UNPLAYABLE }

    internal val listenState = MutableStateFlow(Listen.OK)

    /** How this phone keeps up: "Menyusul...", "Lagu ini tidak bisa diputar di ponsel kamu". */
    val listen: StateFlow<Listen> = listenState

    private val _suggestions = MutableStateFlow<List<LiveSuggestion>>(emptyList())

    /**
     * The room's "Usulan" list: the server's (0.5.0, every member gets it) or, from an old server that sends each
     * suggestion to the host only, the ones that came to this phone.
     */
    val suggestions: StateFlow<List<LiveSuggestion>> = _suggestions

    /** The server keeps the list (0.5.0): the old single room.suggestion frames are ignored then. */
    @Volatile private var serverList = false

    /** The titles of this user's own suggestions, for the note when the host decides. */
    private val myTitles = LinkedHashMap<String, String>()

    /** New suggestions for the host's notice ([LiveNotice]). */
    private val watch = UsulanWatch()

    /**
     * Debug builds only ([LiveDebug]): a pretend room on this phone. Nothing goes to the server while it is on (no
     * playback frames, no clock pings, no rejoin, no leave); a suggestion is only kept here.
     */
    @Volatile internal var fake = false

    /** Debug builds only: the user's id in a pretend room when the phone has no Akun Auvalys identity. */
    @Volatile internal var debugMe: String? = null

    sealed interface Event {
        data object Ended : Event

        data object Kicked : Event

        /** The host took ([accepted]) or declined the user's suggestion [title]. */
        class Decided(val title: String, val accepted: Boolean) : Event
    }

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 8)
    val events: SharedFlow<Event> = _events

    @Volatile private var graph: AppGraph? = null
    private var clockJob: Job? = null
    private var localKeys = 0L

    /** The clock is measured again this often while in a room (best of five pings). */
    const val CLOCK_EVERY_MS = 30_000L

    /** The server keeps at most 30 waiting suggestions per room. */
    const val MAX_SUGGESTIONS = 30

    const val HOLD = "room"

    val myId: String? get() = SocialIdentity.state.value?.id ?: debugMe

    fun isHost(room: LiveRoomInfo? = _room.value): Boolean = room != null && room.host == myId

    /** May this phone play, pause, seek and skip for everyone? */
    fun canControl(room: LiveRoomInfo? = _room.value): Boolean = room != null && (room.host == myId || room.controlAll)

    /** Started once with the app: after a reconnect the room is joined again by its code. */
    fun start(graph: AppGraph) {
        this.graph = graph
        // debug builds: a pretend room for checks without a second phone (never in preview or release builds)
        if (com.auvalys.music.BuildConfig.DEBUG) LiveDebug.register(graph)
        graph.scope.launch {
            LiveConnection.generation.drop(1).collect {
                val r = _room.value ?: return@collect
                if (fake) return@collect
                // back within the 120 s grace: by the room's id (its code may have changed meanwhile)
                val res = LiveConnection.request({ n -> LiveOut.roomRejoin(r.id, n) }, match = { f -> f is LiveFrame.RoomState })
                if (res is LiveFrame.Error && (res.code == "not_found" || res.code == "room_ended" || res.code == "forbidden")) ended()
            }
        }
    }

    // ---------------------------------------------------------------- actions (screens)

    /** A new room; the server leaves the old one by itself (the connection stays open meanwhile). */
    suspend fun create(graph: AppGraph, name: String, listed: Boolean, controlAll: Boolean, suggest: Boolean): LiveResult {
        val oldId = _room.value?.id
        return enter(graph, isNew = { r -> LiveEnter.answersCreate(oldId, r) }) { n -> LiveOut.roomCreate(name.trim().take(40), listed, controlAll, suggest, n) }
    }

    /**
     * Joins the room of [code] (normalized). The room the user is in now stays until the new room's state arrives: a
     * wrong code, an ended room, a full one or a refusal leave it untouched (the server keeps the membership too).
     */
    suspend fun join(graph: AppGraph, code: String): LiveResult {
        val current = _room.value
        if (current != null && current.code == code) return LiveResult.Done
        val oldId = current?.id
        return enter(graph, isNew = { r -> LiveEnter.answersJoin(oldId, code, r) }) { n -> LiveOut.roomJoin(code, n) }
    }

    /**
     * Sends a create or join and waits for its answer: the state of the room [isNew] accepts (a state of the room the
     * user is in meanwhile, e.g. a settings change, is not the answer) or the request's error. Nothing is cleared before:
     * [setRoom] switches to the new room when its state arrives.
     */
    private suspend fun enter(graph: AppGraph, isNew: (LiveRoomInfo) -> Boolean, build: (String) -> String): LiveResult {
        this.graph = graph
        LiveConnection.hold(graph, HOLD)
        if (!LiveConnection.awaitOnline()) {
            if (_room.value == null) LiveConnection.release(HOLD)
            return LiveResult.Failed(LiveConnection.OFFLINE)
        }
        val res = LiveConnection.request(build, match = { f -> f is LiveFrame.RoomState && isNew(f.room) })
        return when {
            res is LiveFrame.RoomState -> LiveResult.Done
            // the answer came while this was not waiting any more (a slow line): the new room is there
            res !is LiveFrame.Error && _room.value?.let(isNew) == true -> LiveResult.Done
            res is LiveFrame.Error -> {
                if (_room.value == null) LiveConnection.release(HOLD)
                LiveResult.Failed(res.code, res.retryMs)
            }
            else -> {
                if (_room.value == null) LiveConnection.release(HOLD)
                LiveResult.Failed(LiveConnection.OFFLINE)
            }
        }
    }

    /** Leaves the room (the music goes on here as it is). */
    fun leave() {
        if (_room.value == null) return
        if (!fake) LiveConnection.send(LiveOut.roomLeave(null))
        clear()
    }

    suspend fun settings(name: String? = null, listed: Boolean? = null, controlAll: Boolean? = null, suggest: Boolean? = null): LiveResult =
        ask({ n -> LiveOut.roomSettings(name?.trim()?.take(40), listed, controlAll, suggest, n) }, match = { f -> f is LiveFrame.RoomState })

    suspend fun kick(user: String): LiveResult = ask({ n -> LiveOut.roomKick(user, n) }, match = { f -> f is LiveFrame.RoomMember && f.left?.id == user })

    suspend fun end(): LiveResult {
        val r = ask({ n -> LiveOut.roomEnd(n) }, match = { f -> f === LiveFrame.Ended })
        if (r is LiveResult.Done) clear()
        return r
    }

    suspend fun newCode(): LiveResult = ask({ n -> LiveOut.roomCode(n) }, match = { f -> f is LiveFrame.RoomState })

    suspend fun suggest(song: LiveSong): LiveResult {
        if (fake) {
            // a pretend room keeps the member's suggestion here, as the server's list would show it
            val me = myId ?: return LiveResult.Done
            val item = LiveSuggestion(LiveRoomFrames.LOCAL_PREFIX + (++localKeys), song, LiveSuggestionBy(me, name = "Kamu"), System.currentTimeMillis())
            _suggestions.value = (_suggestions.value + item).takeLast(MAX_SUGGESTIONS)
            noteMine(listOf(item))
            watchList()
            return LiveResult.Done
        }
        return ask({ n -> LiveOut.suggest(song, n) })
    }

    /** "Ikuti lagi": follow the room again from where it is now. */
    fun followAgain() {
        _following.value = true
    }

    internal fun leaveSync() {
        if (_room.value != null && !canControl()) _following.value = false
    }

    /** May this phone take or decline suggestions (the host, or everyone when everyone may control)? */
    fun canDecide(room: LiveRoomInfo? = _room.value): Boolean = canControl(room)

    /**
     * The host (or a controller) took [s] ([accepted]; the screen adds the song to this phone's queue, and the room sees
     * it with the next playback) or declined it. It leaves the list here at once; the server tells everyone.
     */
    suspend fun decide(s: LiveSuggestion, accepted: Boolean): LiveResult {
        _suggestions.value = _suggestions.value.filter { it.id != s.id }
        if (s.local) return LiveResult.Done
        return ask({ n -> LiveRoomFrames.done(s.id, accepted, n) }, match = { f -> f is LiveSuggestionsFrame })
    }

    /**
     * Sends a host or member action. Only an `error` is a failure: the server may answer with the new state instead of
     * an `ok`, so no answer while the connection stays open counts as done.
     */
    private suspend fun ask(build: (String) -> String, match: ((LiveFrame) -> Boolean)? = null): LiveResult {
        val res = LiveConnection.request(build, timeoutMs = 6_000, match = match)
        // an action of this room answered "room_ended": the room is gone
        if (res is LiveFrame.Error && res.code == "room_ended") ended()
        return when {
            res is LiveFrame.Error -> LiveResult.Failed(res.code, res.retryMs)
            res == null && LiveConnection.status.value != LiveConnection.Status.ONLINE -> LiveResult.Failed(LiveConnection.OFFLINE)
            else -> LiveResult.Done
        }
    }

    // ---------------------------------------------------------------- frames (connection thread)

    fun onFrame(f: LiveFrame) {
        when (f) {
            is LiveFrame.RoomState -> setRoom(f.room)
            is LiveFrame.RoomMember -> {
                val r = _room.value ?: return
                var members = r.members
                f.left?.let { l -> members = members.filter { it.id != l.id } }
                f.joined?.let { j -> if (members.none { it.id == j.id }) members = members + j }
                _room.value = r.copy(members = members)
                watchControl(null)
            }
            is LiveFrame.Play -> if (_room.value != null) {
                _play.value = f.play
                watchControl(f.play)
            }
            is LiveFrame.Suggestion -> onSuggestion(f)
            is LiveSuggestionsFrame -> if (_room.value != null) setSuggestions(f.items)
            is LiveSuggestionResultFrame -> onResult(f)
            LiveFrame.Kicked -> {
                if (_room.value == null) return
                clear()
                _events.tryEmit(Event.Kicked)
            }
            LiveFrame.Ended -> ended()
            // only an error of no request: the answer to a join of another (ended) room must not end this one
            is LiveFrame.Error -> if (f.code == "room_ended" && f.nonce == null) ended()
            else -> {}
        }
    }

    private fun setRoom(r: LiveRoomInfo) {
        val was = _room.value
        _room.value = r
        watchControl(if (was == null || was.id != r.id) r.play else null)
        val list = LiveRoomFrames.suggestions(r.suggestions)
        if (was == null || was.id != r.id) {
            _play.value = r.play
            _following.value = true
            listenState.value = Listen.OK
            serverList = list != null
            _suggestions.value = list.orEmpty().take(MAX_SUGGESTIONS)
            synchronized(myTitles) { myTitles.clear() }
            noteMine(list.orEmpty())
            // the list that comes with the room is not new (no notice for it)
            LiveNotice.clear()
            watchList()
            startClock()
        } else {
            if (r.play != null) _play.value = r.play
            when {
                list != null -> setSuggestions(list)
                // a server that keeps the list may leave an empty one out
                serverList -> {
                    _suggestions.value = emptyList()
                    watchList()
                }
            }
        }
    }

    /** Who controls the music after a playback frame (or a change of the room: settings, members). */
    private fun watchControl(play: LivePlay?) {
        _controller.value = synchronized(controlWatch) { controlWatch.update(_room.value, play) }
    }

    /** Debug builds only ([LiveDebug]): who controls the music in a pretend room. */
    internal fun debugControl(id: String?) {
        if (fake) _controller.value = id
    }

    private fun setSuggestions(items: List<LiveSuggestion>) {
        serverList = true
        _suggestions.value = items.take(MAX_SUGGESTIONS)
        noteMine(items)
        watchList()
    }

    /** New suggestions this phone may take go to the host's notice. */
    private fun watchList() {
        val r = _room.value
        val fresh = watch.update(r?.id, _suggestions.value, canDecide(r), myId)
        if (fresh.isNotEmpty()) LiveNotice.add(fresh)
    }

    private fun noteMine(items: List<LiveSuggestion>) {
        val me = myId ?: return
        synchronized(myTitles) {
            for (s in items) if (s.by.id == me) myTitles[s.id] = s.song.title
            while (myTitles.size > MAX_SUGGESTIONS) myTitles.remove(myTitles.keys.first())
        }
    }

    /** An old server (0.4.0) sends each suggestion to the host only: it goes into the list here. */
    private fun onSuggestion(f: LiveFrame.Suggestion) {
        val r = _room.value ?: return
        if (serverList || !isHost(r)) return
        val m = r.members.firstOrNull { it.id == f.by }
        val by = LiveSuggestionBy(id = f.by.orEmpty(), username = m?.username, name = m?.name.orEmpty(), avatar = m?.avatar)
        val item = LiveSuggestion(LiveRoomFrames.LOCAL_PREFIX + (++localKeys), f.song, by, LiveConnection.serverNow())
        _suggestions.value = (_suggestions.value + item).takeLast(MAX_SUGGESTIONS)
        watchList()
    }

    private fun onResult(f: LiveSuggestionResultFrame) {
        if (_room.value == null) return
        val title = synchronized(myTitles) { myTitles.remove(f.id) } ?: return
        _events.tryEmit(Event.Decided(title, f.accepted))
    }

    private fun ended() {
        if (_room.value == null) return
        clear()
        _events.tryEmit(Event.Ended)
    }

    private fun clear(release: Boolean = true) {
        _room.value = null
        _play.value = null
        synchronized(controlWatch) { controlWatch.reset() }
        _controller.value = null
        _following.value = true
        listenState.value = Listen.OK
        _suggestions.value = emptyList()
        serverList = false
        synchronized(myTitles) { myTitles.clear() }
        watch.update(null, emptyList(), decide = false, me = null)
        LiveNotice.clear()
        clockJob?.cancel()
        clockJob = null
        fake = false
        debugMe = null
        if (release) LiveConnection.release(HOLD)
    }

    /** While in a room the clock is measured again every 30 s (and once right away). */
    private fun startClock() {
        if (clockJob?.isActive == true || fake) return
        val g = graph ?: return
        clockJob =
            g.scope.launch {
                LiveConnection.syncClock()
                while (isActive && _room.value != null) {
                    delay(CLOCK_EVERY_MS)
                    if (_room.value != null) LiveConnection.syncClock()
                }
            }
    }
}
