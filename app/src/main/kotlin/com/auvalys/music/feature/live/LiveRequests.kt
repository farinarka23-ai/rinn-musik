package com.auvalys.music.feature.live

import android.content.Context
import android.os.SystemClock
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextAlign
import com.auvalys.music.R
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.ceil

/*
 * A member's song requests in a room (round b57, the owner: "max 5 requests per user, and so people can't request song
 * after song in case they tap tap tap"). The app keeps each member to the welcome's `suggestPerUser` waiting requests
 * (server 0.7.1; the app's own 5 on 0.7.0, which does not count them) and to one request per `suggestEveryMs` (5 s, the
 * server's pace): after a request the "Minta lagu" rows rest until the time has passed, with a calm countdown. A request
 * counts as sent only after the server's `ok`; a refusal or no answer never shows the check mark.
 */

/** Whether this member may request a song now. Pure, tested. */
object RequestGate {
    sealed interface State {
        /** [left] more requests may wait. */
        data class Open(val left: Int) : State

        /** The pace after a request: [ms] still to wait; [left] after that. */
        data class Wait(val left: Int, val ms: Long) : State

        /** [max] requests of this member are waiting: the next one after the host decided one. */
        data class Full(val max: Int) : State
    }

    /** How many of the room's waiting requests are this member's ([me] = their id). */
    fun mine(items: List<LiveSuggestion>, me: String?): Int = if (me.isNullOrBlank()) 0 else items.count { it.by.id == me }

    /** The state for [pending] waiting requests of a member who may have [perUser], at [now], with the pace until [until]. */
    fun state(pending: Int, perUser: Int, now: Long, until: Long): State =
        when {
            pending >= perUser -> State.Full(perUser)
            until > now -> State.Wait(perUser - pending, until - now)
            else -> State.Open(perUser - pending)
        }

    /** Whole seconds to show for [ms] still to wait (4.2 s -> 5, so it never shows 0 while it still waits). */
    fun seconds(ms: Long): Int = ceil(ms.coerceAtLeast(0L) / 1000.0).toInt()

    /**
     * Until when the next request waits after this one was answered at [answeredAt] with [result]: sent (or no answer: it
     * may have arrived) = the server's pace [everyMs] from the answer, so the next request never comes too early;
     * "rate_limited" = the server's own wait (else the pace); any other refusal (full, off, offline) = no wait.
     */
    fun nextAt(answeredAt: Long, result: LiveResult, everyMs: Long): Long =
        when {
            result is LiveResult.Done -> answeredAt + everyMs
            result is LiveResult.Failed && result.code == LiveRequests.NO_ANSWER -> answeredAt + everyMs
            result is LiveResult.Failed && result.code == "rate_limited" -> answeredAt + (result.retryMs?.takeIf { it in 1..120_000 } ?: everyMs)
            else -> 0L
        }
}

/** Sends a member's request with the gate ([RequestGate]); the pace lives here, so closing the pop-up does not reset it. */
internal object LiveRequests {
    /** The server answered nothing in time (the request may still have arrived). */
    const val NO_ANSWER = "no_answer"

    /** Server 0.7.1's refusal when the member already has `suggestPerUser` requests waiting. */
    const val USER_FULL = "user_full"

    private val _until = MutableStateFlow(0L)

    /** Until when (the phone's monotonic clock) the next request waits; 0 = no wait. */
    val until: StateFlow<Long> = _until

    @Volatile private var busy = false

    fun now(): Long = SystemClock.elapsedRealtime()

    /**
     * Requests [song] in the room: refused at once when the member's requests are full or the pace still waits (nothing is
     * sent), else sent and counted as done only after the server's `ok`. The pace starts at the tap, so taps meanwhile do
     * nothing, and is set again from the answer.
     */
    suspend fun send(song: LiveSong): LiveResult {
        val limits = LiveConnection.limits.value
        val start = now()
        val gate = RequestGate.state(RequestGate.mine(LiveRoom.suggestions.value, LiveRoom.myId), limits.perUser, start, _until.value)
        when (gate) {
            is RequestGate.State.Full -> return LiveResult.Failed(USER_FULL)
            is RequestGate.State.Wait -> return LiveResult.Failed("rate_limited", gate.ms)
            is RequestGate.State.Open -> {}
        }
        if (busy) return LiveResult.Failed("rate_limited", limits.suggestEveryMs)
        busy = true
        _until.value = start + limits.suggestEveryMs
        try {
            val res =
                if (LiveRoom.fake) {
                    LiveRoom.suggest(song)
                } else {
                    when (val f = LiveConnection.request({ n -> LiveOut.suggest(song, n) }, timeoutMs = ANSWER_MS)) {
                        is LiveFrame.Ok -> LiveResult.Done
                        is LiveFrame.Error -> LiveResult.Failed(f.code, f.retryMs)
                        else -> LiveResult.Failed(if (LiveConnection.status.value == LiveConnection.Status.ONLINE) NO_ANSWER else LiveConnection.OFFLINE)
                    }
                }
            _until.value = RequestGate.nextAt(now(), res, limits.suggestEveryMs)
            return res
        } finally {
            busy = false
        }
    }

    /** The message for a refused request ([perUser] for the cap). */
    fun message(context: Context, res: LiveResult.Failed, perUser: Int): String =
        when (res.code) {
            USER_FULL -> context.resources.getQuantityString(R.plurals.live_b57_req_full, perUser, perUser)
            NO_ANSWER -> context.getString(R.string.live_b57_req_no_answer)
            "rate_limited" -> context.getString(R.string.live_err_slow)
            else -> context.getString(LiveMessages.suggest(res.code))
        }

    private const val ANSWER_MS = 8_000L
}

/**
 * True while a request has to wait (after one, or the server's retry). It flips twice per request and never ticks, so the
 * pop-up's rows recompose only then.
 */
@Composable
internal fun requestWaiting(): Boolean {
    val until by LiveRequests.until.collectAsState()
    var waiting by remember { mutableStateOf(false) }
    LaunchedEffect(until) {
        val left = until - LiveRequests.now()
        if (left > 0) {
            waiting = true
            delay(left)
        }
        waiting = false
    }
    return waiting
}

/**
 * The quiet line in "Minta lagu" under the field: "Sisa 3 permintaan", during the pace "Bisa minta lagi dalam 4 detik"
 * (only this line ticks, four times a second), and at the cap "Kamu sudah minta 5 lagu. Tunggu host memilih.".
 */
@Composable
internal fun RequestQuotaLine(pending: Int, modifier: Modifier = Modifier) {
    val limits by LiveConnection.limits.collectAsState()
    val until by LiveRequests.until.collectAsState()
    var now by remember { mutableLongStateOf(LiveRequests.now()) }
    LaunchedEffect(until) {
        now = LiveRequests.now()
        while (now < until) {
            delay(minOf(250L, until - now))
            now = LiveRequests.now()
        }
    }
    val c = Au.colors
    val text =
        when (val g = RequestGate.state(pending, limits.perUser, now, until)) {
            is RequestGate.State.Full -> pluralStringResource(R.plurals.live_b57_req_full, g.max, g.max)
            is RequestGate.State.Wait -> RequestGate.seconds(g.ms).let { s -> pluralStringResource(R.plurals.live_b57_req_wait, s, s) }
            is RequestGate.State.Open -> pluralStringResource(R.plurals.live_b57_req_left, g.left, g.left)
        }
    Text(text, style = Ts.caption, color = c.muted, textAlign = TextAlign.Center, modifier = modifier)
}
