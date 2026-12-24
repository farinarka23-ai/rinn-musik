package com.auvalys.music.feature.live

import android.os.SystemClock
import android.util.Log
import com.auvalys.music.AppGraph
import com.auvalys.music.BuildConfig
import com.auvalys.music.core.seal.Sealed
import com.auvalys.music.feature.social.SocialAccount
import com.auvalys.music.feature.social.SocialClient
import com.auvalys.music.feature.social.SocialErrors
import com.auvalys.music.feature.social.SocialIdentity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * The one live connection of the app (DENGAR-BERSAMA.md section 2): the server's `/v1/live` socket (the address is a
 * sealed string, docs/spec/SEAL.md) with the identity's `Authorization: Bearer` header (never in the address). It is open while someone holds it: the room (held from the
 * playback service's side, so following the host goes on with the screen off) and the open chat screens. It
 * reconnects with back-off (1, 2, 4, 8, 15, 30 s) and tells [LiveRoom] and [LiveChat] when it is online again, so they
 * rejoin and subscribe again. The clock offset to the server comes from the best of five pings. A 401 at the upgrade
 * means the server no longer knows the identity: it is wiped like Titik Temu does. Nothing of the token is logged.
 */
internal object LiveConnection {
    private const val TAG = "AuvalysLive"

    enum class Status { OFF, CONNECTING, ONLINE, RETRYING }

    /**
     * Why the connection stopped by itself and does not come back on its own. [NEED_ACCOUNT]: the server refused the
     * socket because the identity is not linked to Akun Auvalys (server 0.4.0); it starts again after a sign-in.
     * [UNKNOWN_COPY]: this copy of the app is not recognised (the sealed address stays closed): it never connects.
     */
    enum class Stop { IDENTITY, BANNED, REPLACED, NEED_ACCOUNT, UNKNOWN_COPY }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val live = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + live)

    private val _status = MutableStateFlow(Status.OFF)
    val status: StateFlow<Status> = _status

    private val _stopped = MutableStateFlow<Stop?>(null)
    val stopped: StateFlow<Stop?> = _stopped

    /** Grows with every welcome: screens and the room act again after a reconnect. */
    private val _generation = MutableStateFlow(0)
    val generation: StateFlow<Int> = _generation

    @Volatile private var offsetMs = 0L

    private val _chatEditMin = MutableStateFlow<Int?>(null)

    /**
     * How many minutes an own chat message stays editable, from the last welcome (`limits.chat_edit_min`, server
     * 0.7.0); null = the server cannot edit messages (0.6.2 and older), so "Edit" does not show.
     */
    val chatEditMin: StateFlow<Int?> = _chatEditMin

    private val _limits = MutableStateFlow(LiveLimits.DEFAULT)

    /**
     * The room limits of the last welcome ([LiveLimits]: the room's queue size, the frame size, the requests' pace and
     * cap); server 0.7.0's values until a welcome names others. A server that names no per-member cap (0.7.0) leaves it to
     * the app's own ([LiveLimits.perUser]).
     */
    val limits: StateFlow<LiveLimits> = _limits

    /** Debug builds only ([LiveDebugRequests]): a pretend room's limits (e.g. 50 songs, as server 0.7.1 announces). */
    internal fun debugLimits(l: LiveLimits) {
        _limits.value = l
    }

    @Volatile private var clockKnown = false

    @Volatile private var bestRtt = -1L

    /**
     * The server's time now: the phone's monotonic clock (it never jumps when the wall clock is set) plus the offset
     * measured with the pings.
     */
    fun serverNow(): Long = clock() + offsetMs

    val clockReady: Boolean get() = clockKnown

    /** The round trip of the ping the offset comes from; null before one answered. */
    fun rttMs(): Long? = bestRtt.takeIf { clockKnown && it >= 0 }

    /** The clock of the pings: monotonic milliseconds. */
    private fun clock(): Long = SystemClock.elapsedRealtime()

    private val holders = LinkedHashSet<String>()
    private var loop: Job? = null

    @Volatile private var socket: WebSocket? = null

    @Volatile private var graphRef: AppGraph? = null
    private var client: OkHttpClient? = null
    private val nonces = AtomicLong(1)
    private val samples = ArrayDeque<LiveClock.Sample>()
    private val pending = HashMap<Long, Long>()

    private class Waiter(val nonce: String?, val match: ((LiveFrame) -> Boolean)?, val result: CompletableDeferred<LiveFrame>)

    private val waiters = CopyOnWriteArrayList<Waiter>()

    /** Keeps the connection open for [who] ("room", "chat:global", ...). */
    fun hold(graph: AppGraph, who: String) {
        graphRef = graph
        synchronized(holders) {
            holders += who
            if (loop?.isActive == true) return
            _stopped.value = null
            loop = scope.launch { run(graph) }
        }
    }

    /**
     * After a Google sign-in (a new token): a connection that stopped for the identity or for the missing account
     * starts again while someone still holds it.
     */
    fun restart(graph: AppGraph) {
        val s = _stopped.value
        if (s != Stop.NEED_ACCOUNT && s != Stop.IDENTITY) return
        synchronized(holders) {
            if (holders.isEmpty() || loop?.isActive == true) return
            _stopped.value = null
            graphRef = graph
            loop = scope.launch { run(graph) }
        }
    }

    /** [who] no longer needs the connection; the last one out closes it. */
    fun release(who: String) {
        val empty = synchronized(holders) {
            holders -= who
            holders.isEmpty()
        }
        if (empty) socket?.close(1000, null)
    }

    private fun held(): Boolean = synchronized(holders) { holders.isNotEmpty() }

    /** Sends a frame; false when there is no open connection (or the frame is too big for the server's limit). */
    fun send(text: String): Boolean {
        if (text.toByteArray(Charsets.UTF_8).size > _limits.value.refuseBytes) {
            Log.w(TAG, "frame too large, not sent")
            return false
        }
        val ws = socket ?: return false
        return _status.value == Status.ONLINE && ws.send(text)
    }

    fun nonce(): String = "a" + nonces.getAndIncrement()

    /**
     * Sends the frame [build] makes with a fresh nonce and waits for the answer: its `ok` / `error`, or the first frame
     * [match] accepts (e.g. `room.state` after `room.create`). Null when offline or after [timeoutMs].
     */
    suspend fun request(build: (String) -> String, timeoutMs: Long = 10_000, match: ((LiveFrame) -> Boolean)? = null): LiveFrame? {
        val n = nonce()
        val w = Waiter(n, match, CompletableDeferred())
        waiters += w
        try {
            if (!send(build(n))) return null
            return withTimeoutOrNull(timeoutMs) { w.result.await() }
        } finally {
            waiters -= w
        }
    }

    /** Waits until the connection is online (at most [timeoutMs]); false when it did not come. */
    suspend fun awaitOnline(timeoutMs: Long = 12_000): Boolean =
        _status.value == Status.ONLINE || withTimeoutOrNull(timeoutMs) { _status.first { it == Status.ONLINE } } != null

    /** Measures the clock again (five pings, 150 ms apart); the best round trip of the last five wins. */
    fun syncClock() {
        scope.launch {
            repeat(LiveClock.SAMPLES) {
                val c = clock()
                synchronized(pending) {
                    pending[c] = c
                    if (pending.size > 20) pending.keys.sorted().take(pending.size - 20).forEach { k -> pending.remove(k) }
                }
                send(LiveOut.ping(c))
                delay(150)
            }
        }
    }

    // ---------------------------------------------------------------- the connection loop

    private sealed interface Event {
        /** [at] = when it arrived (the pong's round trip ends here, not when the frame is handled). */
        class Text(val text: String, val at: Long) : Event

        class Closed(val code: Int) : Event

        class Failed(val httpCode: Int?, val code: String? = null) : Event
    }

    private fun socketClient(graph: AppGraph): OkHttpClient =
        client ?: SocialClient.httpFor(graph).newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .build()
            .also { client = it }

    private suspend fun run(graph: AppGraph) {
        var attempt = 0
        while (held()) {
            val quiet = SocialClient.quietUntilMs - System.currentTimeMillis()
            if (quiet > 0) delay(quiet)
            // the sealed address and agent: a copy that is not recognised stops here, without a single connection attempt
            val url = Sealed.liveUrl()
            val agent = Sealed.appAgent(BuildConfig.VERSION_NAME)
            if (url == null || agent == null) {
                _stopped.value = Stop.UNKNOWN_COPY
                break
            }
            val user = SocialIdentity.current(graph.app)
            if (user == null) {
                _stopped.value = Stop.IDENTITY
                break
            }
            _status.value = if (attempt == 0) Status.CONNECTING else Status.RETRYING
            val events = Channel<Event>(Channel.UNLIMITED)
            val request =
                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer " + user.token)
                    .header("User-Agent", agent)
                    .build()
            val ws =
                socketClient(graph).newWebSocket(
                    request,
                    object : WebSocketListener() {
                        override fun onMessage(webSocket: WebSocket, text: String) {
                            events.trySend(Event.Text(text, clock()))
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(1000, null)
                        }

                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            events.trySend(Event.Closed(code))
                            events.close()
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            // a refused upgrade carries the server's JSON error ("need_account", server 0.4.0)
                            val code = if (response != null && response.code in 400..499) runCatching { SocialErrors.errorCode(response.peekBody(4096).string()) }.getOrNull() else null
                            events.trySend(Event.Failed(response?.code, code))
                            events.close()
                        }
                    },
                )
            socket = ws
            var stop: Stop? = null
            var unauthorized = false
            var busy = false
            for (e in events) {
                when (e) {
                    is Event.Text -> {
                        // the room frames of server 0.5.0 first (only frames that name them are read twice)
                        val frame = LiveRoomFrames.parse(e.text) ?: LiveFrames.parse(e.text) ?: continue
                        when (frame) {
                            is LiveFrame.Welcome -> {
                                attempt = 0
                                samples.clear()
                                _status.value = Status.ONLINE
                                _chatEditMin.value = frame.chatEditMin
                                _limits.value = frame.limits
                                frame.me?.let { me -> scope.launch { runCatching { SocialAccount.apply(graph, me) } } }
                                // the first guess until the pings answer: the server's welcome time
                                if (!clockKnown && frame.time > 0) offsetMs = frame.time - e.at
                                syncClock()
                                _generation.value = _generation.value + 1
                            }
                            is LiveFrame.Pong -> onPong(frame, e.at)
                            is LiveFrame.Error -> {
                                when (frame.code) {
                                    "banned" -> stop = Stop.BANNED
                                    "replaced" -> stop = Stop.REPLACED
                                    "busy" -> busy = true
                                }
                            }
                            else -> {}
                        }
                        deliver(frame)
                    }
                    // 1013 = the server is full: wait longer; 1001 (restart), 1000 (idle) and 1008 (too slow) reconnect
                    is Event.Closed -> if (e.code == 1013) busy = true
                    is Event.Failed ->
                        when {
                            e.httpCode == 401 -> unauthorized = true
                            e.httpCode == 403 && e.code == "need_account" -> stop = Stop.NEED_ACCOUNT
                            e.httpCode == 403 -> stop = Stop.BANNED
                        }
                }
            }
            socket = null
            failWaiters()
            if (unauthorized) {
                _stopped.value = Stop.IDENTITY
                _status.value = Status.OFF
                runCatching { SocialIdentity.wipe(graph.app) }
                break
            }
            if (stop != null) {
                _stopped.value = stop
                // the account's gate opens (nothing is wiped); a sign-in starts the connection again (restart)
                if (stop == Stop.NEED_ACCOUNT) SocialClient.reportNeedAccount()
                break
            }
            if (!held()) break
            _status.value = Status.RETRYING
            if (busy) attempt = maxOf(attempt, LiveBackoff.BUSY_ATTEMPT)
            delay(LiveBackoff.delayMs(attempt))
            attempt++
        }
        _status.value = Status.OFF
        synchronized(holders) { loop = null }
        // someone took hold again while the loop was ending
        if (held() && _stopped.value == null) graphRef?.let { g -> synchronized(holders) { if (loop?.isActive != true) loop = scope.launch { run(g) } } }
    }

    private fun onPong(p: LiveFrame.Pong, receivedAt: Long) {
        val sent = synchronized(pending) { pending.remove(p.client) } ?: return
        val s = LiveClock.sample(sent, p.server, receivedAt) ?: return
        samples.addLast(s)
        while (samples.size > LiveClock.SAMPLES) samples.removeFirst()
        LiveClock.best(samples.toList())?.let {
            offsetMs = it.offset
            bestRtt = it.rtt
            clockKnown = true
        }
    }

    /** Answers to waiting requests first, then the room and the chat (in arrival order, on this connection's thread). */
    private fun deliver(frame: LiveFrame) {
        val nonce =
            when (frame) {
                is LiveFrame.Ok -> frame.nonce
                is LiveFrame.Error -> frame.nonce
                else -> null
            }
        if (nonce != null) {
            waiters.firstOrNull { it.nonce == nonce }?.result?.complete(frame)
        } else if (frame !is LiveFrame.Ok && frame !is LiveFrame.Error) {
            waiters.firstOrNull { w -> w.match?.invoke(frame) == true }?.result?.complete(frame)
        }
        runCatching { LiveRoom.onFrame(frame) }.onFailure { Log.w(TAG, "room frame failed: ${it.javaClass.simpleName}") }
        runCatching { LiveChat.onFrame(frame) }.onFailure { Log.w(TAG, "chat frame failed: ${it.javaClass.simpleName}") }
    }

    /** The connection dropped: every waiting request ends with an "offline" error (never a cancellation). */
    private fun failWaiters() {
        for (w in waiters) w.result.complete(LiveFrame.Error(OFFLINE, w.nonce, null, null))
    }

    /** The code of [failWaiters]' answers. */
    const val OFFLINE = "offline"
}
