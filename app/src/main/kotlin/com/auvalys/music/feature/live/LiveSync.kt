package com.auvalys.music.feature.live

import com.auvalys.music.core.seal.Sealed
import com.auvalys.music.feature.temu.InviteLinks
import com.auvalys.music.feature.temu.TemuCodes
import kotlin.math.abs

/** The server's clock as the phone sees it (DENGAR-BERSAMA.md section 2): best of five pings. Pure. */
object LiveClock {
    /** One ping: [rtt] its round trip, [offset] server minus local time at its middle. */
    class Sample(val rtt: Long, val offset: Long)

    const val SAMPLES = 5

    /** The sample of a pong: sent at [clientSent], the server stamped [server], it came back at [clientRecv]. */
    fun sample(clientSent: Long, server: Long, clientRecv: Long): Sample? {
        val rtt = clientRecv - clientSent
        if (rtt < 0 || rtt > 60_000) return null
        return Sample(rtt, server - (clientSent + rtt / 2))
    }

    /** The offset to trust: the sample with the lowest round trip. */
    fun best(samples: List<Sample>): Sample? = samples.minByOrNull { it.rtt }
}

/** How a listener follows the room (DENGAR-BERSAMA.md section 4, DENGAR-BERSAMA-2.md 3.2). Pure, tested. */
object LiveFollow {
    /** No second seek this soon after one (the stream buffers after a seek). */
    const val SEEK_COOLDOWN_MS = 4_000L

    /** The room's song ends this close: a listener already on the next song is left alone. */
    const val END_SLACK_MS = 3_000L

    /** Where the room is now: [LivePlay.pos] plus the time since [LivePlay.at] while it plays, at most the song's end. */
    fun expected(play: LivePlay, serverNow: Long): Long {
        val base = play.pos.coerceAtLeast(0L)
        val pos = if (play.playing) base + (serverNow - play.at).coerceAtLeast(0L) else base
        val dur = play.song?.dur?.takeIf { it > 0 }?.let { it * 1000L } ?: return pos
        return pos.coerceAtMost(dur)
    }

    /** The listener's own player. */
    class Local(val songId: String?, val posMs: Long, val playing: Boolean, val buffering: Boolean)

    sealed interface Action {
        data object None : Action

        /** Play [song] (the queue becomes the room's) at [posMs]; [playing] = start at once. */
        data class Load(val song: LiveSong, val posMs: Long, val playing: Boolean) : Action

        /** Same song: [seekTo] when it drifted, [play] when play/pause differ (null = leave as is). */
        data class Adjust(val seekTo: Long?, val play: Boolean?) : Action
    }

    /**
     * What to do with the latest room state. [sinceSeekMs] = time since this phone last seeked to follow;
     * [unplayable] = songs that failed on this phone (they are not forced again; the player waits paused).
     * The same song while the room plays: a seek only above [LiveDrift.SEEK_MS] (smaller drifts are nudged with the
     * speed by [LiveDrift]); while the room is paused a seek cannot be heard, so it lines up from [LiveDrift.DEAD_MS].
     */
    fun decide(local: Local, play: LivePlay, serverNow: Long, sinceSeekMs: Long, unplayable: Set<String>): Action {
        // no song: the controller plays something others cannot (a file of its phone) or nothing; listeners wait
        val song = play.song ?: return if (local.playing) Action.Adjust(null, false) else Action.None
        if (song.id in unplayable) return if (local.playing) Action.Adjust(null, false) else Action.None
        val target = expected(play, serverNow)
        if (local.songId != song.id) {
            val durMs = song.dur?.takeIf { it > 0 }?.let { it * 1000L }
            val ending = play.playing && durMs != null && target >= durMs - END_SLACK_MS
            if (ending && local.songId != null && local.songId == play.queue.firstOrNull()?.id) return Action.None
            return Action.Load(song, target, play.playing)
        }
        val limit = if (play.playing) LiveDrift.SEEK_MS else LiveDrift.DEAD_MS
        val drifted = abs(local.posMs - target) > limit
        val seek = if (drifted && sinceSeekMs >= SEEK_COOLDOWN_MS) target else null
        val toggle = if (local.playing != play.playing) play.playing else null
        return if (seek == null && toggle == null) Action.None else Action.Adjust(seek, toggle)
    }

    /** The room's queue as this phone should have it after the current song, when it differs (else null). */
    fun queueChange(localNext: List<String>, play: LivePlay): List<LiveSong>? {
        val want = play.queue
        return if (want.map { it.id } == localNext) null else want
    }
}

/**
 * Keeping a listener on the room's clock while the same song plays (DENGAR-BERSAMA-2.md 3.2): under 40 ms nothing;
 * 40 to 700 ms the playback speed is nudged (0.97 to 1.03) until the drift is within 20 ms; above 700 ms a seek.
 * Pure, tested; [LivePlayback] measures and applies it every half second.
 */
object LiveDrift {
    /** Below this nothing is done. */
    const val DEAD_MS = 40L

    /** A running nudge ends within this. */
    const val SETTLE_MS = 20L

    /** Above this the phone seeks (a nudge would take too long). */
    const val SEEK_MS = 700L

    /** At most 3 % faster or slower. */
    const val MAX_NUDGE = 0.03f

    /** The full nudge from this drift on; below it the nudge shrinks with the drift (at least [MIN_NUDGE]). */
    const val FULL_NUDGE_MS = 100L

    const val MIN_NUDGE = 0.005f

    /** Rates are rounded to this step, so the player's speed changes only now and then. */
    const val STEP = 0.005f

    /** How often the drift is measured. */
    const val CHECK_MS = 500L

    /** "Menyusul" only after buffering this long (a short rebuffer is not shown). */
    const val SHOW_BUFFERING_MS = 700L

    /** The lead of a seek or load outside the buffer is learned, at most this. */
    const val MAX_LEAD_MS = 2_000L

    sealed interface Step {
        /** The normal speed (a running nudge stops). */
        data object Normal : Step

        /** Play at [rate] times the normal speed. */
        data class Nudge(val rate: Float) : Step

        /** Too far off: seek to the room's position. */
        data object Seek : Step
    }

    /**
     * [driftMs] = this phone's position minus the room's (above 0: ahead). [nudging] = a nudge runs now (it goes on
     * until the drift is within [SETTLE_MS]). [canSeek] = false right after a seek (the stream may still buffer): a big
     * drift is nudged at the full rate meanwhile.
     */
    fun step(driftMs: Long, nudging: Boolean, canSeek: Boolean): Step {
        val off = abs(driftMs)
        if (off > SEEK_MS && canSeek) return Step.Seek
        if (!nudging && off < DEAD_MS) return Step.Normal
        if (off <= SETTLE_MS) return Step.Normal
        val amount = (MAX_NUDGE * off / FULL_NUDGE_MS).coerceIn(MIN_NUDGE, MAX_NUDGE)
        val stepped = (Math.round(amount / STEP) * STEP).coerceIn(MIN_NUDGE, MAX_NUDGE)
        return Step.Nudge(if (driftMs > 0) 1f - stepped else 1f + stepped)
    }

    /** "Menyusul": buffering for a while, or far behind the room (waiting for the seek). */
    fun catchingUp(bufferingMs: Long, driftMs: Long?): Boolean = bufferingMs >= SHOW_BUFFERING_MS || (driftMs != null && driftMs < -SEEK_MS)

    /**
     * The lead of the next seek or load outside the buffer: the stream took [tookMs] to start after the last one, which
     * was made [lastLeadMs] ahead; the next one goes halfway between (the room moves on while the stream loads).
     */
    fun nextLead(lastLeadMs: Long, tookMs: Long): Long = ((lastLeadMs + tookMs.coerceAtLeast(0L)) / 2).coerceIn(0L, MAX_LEAD_MS)
}

/**
 * When the controller sends its playback: at once on every change (no waiting) and every 10 s while playing
 * (DENGAR-BERSAMA-2.md 3.2). Pure.
 */
object LiveHostRules {
    const val PERIOD_MS = 10_000L

    fun periodicDue(playing: Boolean, lastSentAt: Long, now: Long): Boolean = playing && now - lastSentAt >= PERIOD_MS

    /** A song still loading this close to its start counts as not playing yet (the listeners wait with it). */
    const val START_WAIT_MS = 1_500L

    /**
     * "playing" as the room sees it: really playing, or a stall later in the song (the listeners go on and are lined up
     * again when it plays). A song that loads at its start (a new song, a jump back to the start) is not playing yet,
     * so everyone starts it together.
     */
    fun roomPlaying(playWhenReady: Boolean, isPlaying: Boolean, buffering: Boolean, posMs: Long): Boolean =
        isPlaying || (playWhenReady && buffering && posMs >= START_WAIT_MS)

    /**
     * The position the controller sends: while playing, half the round trip ahead (the server stamps the frame when it
     * arrives, so the room's clock starts from the right place). [rttMs] null = not measured yet.
     */
    fun sentPosition(posMs: Long, playing: Boolean, rttMs: Long?): Long {
        val pos = posMs.coerceAtLeast(0L)
        return if (playing && rttMs != null) pos + (rttMs / 2).coerceIn(0L, 500L) else pos
    }
}

/**
 * The room's next songs on the controller's own player (what "Berikutnya" lists and moves): the songs after the
 * playing one in play order, only songs others can play, at most [max] (the welcome's `queueMax`: 20 on server 0.7.0,
 * 50 on 0.7.1; [LiveLimits]). Pure, tested.
 */
object LiveQueueRows {
    /** One row: [index] in the player's queue, [position] in its play order, [key] stable while the list is shown. */
    data class Row(val index: Int, val position: Int, val id: String, val key: String)

    fun of(ids: List<String>, order: List<Int>, current: Int, max: Int = LiveLimits.DEFAULT_QUEUE_MAX): List<Row> {
        val cur = order.indexOf(current)
        if (cur < 0) return emptyList()
        val seen = HashMap<String, Int>()
        val out = ArrayList<Row>()
        for (pos in cur + 1 until order.size) {
            if (out.size >= max) break
            val index = order[pos]
            val id = ids.getOrNull(index) ?: continue
            if (!LiveOut.validId(id)) continue
            val n = seen.getOrDefault(id, 0)
            seen[id] = n + 1
            out += Row(index, pos, id, "$id#$n")
        }
        return out
    }
}

/**
 * Which room state answers a create or a join (DENGAR-BERSAMA-2.md 3.2): the room the user is in stays until then, so a
 * state of that room arriving meanwhile (a settings change) is not the answer. Pure, tested.
 */
object LiveEnter {
    fun answersCreate(oldId: String?, room: LiveRoomInfo): Boolean = room.id != oldId

    /** Another room, or the same room by its (new) code: a member coming back. */
    fun answersJoin(oldId: String?, code: String, room: LiveRoomInfo): Boolean = room.id != oldId || room.code == code
}

/** Reconnecting after the socket dropped: 1, 2, 4, 8, 15, then every 30 s (DENGAR-BERSAMA.md section 2). Pure. */
object LiveBackoff {
    private val STEPS = longArrayOf(1_000, 2_000, 4_000, 8_000, 15_000, 30_000)

    /** A full server ("busy", close code 1013) is tried again from this step on (15 s, then 30 s). */
    const val BUSY_ATTEMPT = 4

    /** The wait before attempt [attempt] (0 = the first reconnect). */
    fun delayMs(attempt: Int): Long = STEPS[attempt.coerceIn(0, STEPS.size - 1)]
}

/**
 * Room codes and links (same alphabet as Titik Temu): `<server>/r/<CODE>`, `auvalys://room/<CODE>`. The server's address
 * and the `/r/` part are sealed strings (docs/spec/SEAL.md); without them only the app link is read and written. Pure.
 */
object RoomCodes {
    private const val APP_PREFIX = "auvalys://room/"

    private fun prefixes(): List<String> = InviteLinks.prefixes(Sealed.roomLinkPrefix(), APP_PREFIX)

    private fun linkInText(): Regex = InviteLinks.regex(Sealed.serverHost(), Sealed.roomRoute(), APP_PREFIX)

    fun link(code: String): String = (Sealed.roomLinkPrefix() ?: APP_PREFIX) + code

    fun fromLink(raw: String?): String? {
        val text = raw?.trim() ?: return null
        if (text.length > 512) return null
        val prefix = prefixes().firstOrNull { text.regionMatches(0, it, 0, it.length, ignoreCase = true) } ?: return null
        val rest = text.substring(prefix.length)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' || it.isWhitespace() }
        return TemuCodes.normalize(if (end >= 0) rest.substring(0, end) else rest)
    }

    /** A code typed, pasted or scanned: a room link or the bare code. */
    fun parse(raw: String?): String? = fromLink(raw) ?: TemuCodes.normalize(raw)

    fun findIn(text: String?): String? {
        if (text.isNullOrBlank() || text.length > 4096) return null
        return linkInText().findAll(text).firstNotNullOfOrNull { fromLink(it.value) }
    }
}
