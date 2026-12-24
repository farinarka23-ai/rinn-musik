package com.auvalys.music.feature.live

import androidx.compose.runtime.Immutable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Channels of the chat: the public one and a room's. */
object LiveChannels {
    const val GLOBAL = "global"

    fun room(roomId: String): String = "room:$roomId"

    fun isGlobal(ch: String): Boolean = ch == GLOBAL
}

/**
 * How the chat list is drawn (FEATURES.md 41.6, round b56): message bubbles grouped by sender, a centred day and time
 * line before the first message, after a pause and when the day changes. Everything a row needs to draw itself is
 * worked out here once per change of the message list (never per frame). Pure.
 */
object ChatLayout {
    /** Messages of one sender closer than this stay in one group (one name, one photo, joined bubbles). */
    const val GROUP_GAP_MS = 5 * 60_000L

    /** A day and time line is drawn before a message this long after the previous one (and before the first). */
    const val STAMP_GAP_MS = 10 * 60_000L

    /** What a row draws: a text bubble, a big emoji without a bubble, or a room invite card. */
    enum class Kind { TEXT, JUMBO, INVITE }

    /** The day part of a time line: "Hari ini", "Kemarin", a weekday (this week) or a date. */
    enum class Day { TODAY, YESTERDAY, WEEKDAY, DATE }

    /** A time line: [day] with [date] (the weekday or the date, empty for today and yesterday) and the clock [time]. */
    @Immutable
    data class Stamp(val day: Day, val date: String, val time: String)

    /**
     * One message as the list draws it. [groupStart]: the first of its sender's group (someone else's name shows above
     * it); [groupEnd]: the last (someone else's photo shows beside it, more room after it). [joinAbove] / [joinBelow]:
     * the bubble touches the bubble above / below it of the same group, so those corners are small. [stamp]: the time
     * line drawn before it. [emoji]: the number of emoji of a [Kind.JUMBO] message. [quoteName]: whom the quoted
     * message is from (the name when that message is in the list, else "@username"); [quoteMine]: it is the user's own.
     */
    @Immutable
    data class Row(
        val msg: LiveMsg,
        val mine: Boolean,
        val kind: Kind,
        val groupStart: Boolean,
        val groupEnd: Boolean,
        val joinAbove: Boolean,
        val joinBelow: Boolean,
        val stamp: Stamp?,
        val emoji: Int = 0,
        val quoteName: String? = null,
        val quoteMine: Boolean = false,
    )

    /**
     * [msgs] oldest first; [myId] / [myUsername] = the user (own messages go to the right); [today] in [zone] for the
     * day names. The rows come oldest first too.
     */
    fun rows(
        msgs: List<LiveMsg>,
        myId: String?,
        myUsername: String? = null,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
        locale: Locale = Locale.getDefault(),
    ): List<Row> {
        if (msgs.isEmpty()) return emptyList()
        val n = msgs.size
        val kinds = Array(n) { kindOf(msgs[it]) }
        val days = LongArray(n) { Instant.ofEpochMilli(msgs[it].at).atZone(zone).toLocalDate().toEpochDay() }
        // a time line before i
        val stamped = BooleanArray(n) { i -> i == 0 || msgs[i].at - msgs[i - 1].at >= STAMP_GAP_MS || days[i] != days[i - 1] }
        // i and i + 1 are one group (an invite card belongs to its sender's group; only bubbles join their corners)
        val linked =
            BooleanArray(n) { i ->
                i + 1 < n &&
                    !stamped[i + 1] &&
                    msgs[i].user.id == msgs[i + 1].user.id &&
                    msgs[i + 1].at - msgs[i].at <= GROUP_GAP_MS
            }
        val byId = HashMap<String, LiveMsg>(n * 2)
        for (m in msgs) byId[m.id] = m
        val format = Formats(locale)
        val out = ArrayList<Row>(n)
        for (i in 0 until n) {
            val m = msgs[i]
            val start = i == 0 || !linked[i - 1]
            val end = !linked[i]
            val text = kinds[i] == Kind.TEXT
            val reply = m.reply
            val target = reply?.let { byId[it.id] }
            val quoteMine = reply != null && ((target != null && myId != null && target.user.id == myId) || (target == null && myUsername != null && reply.username == myUsername))
            out +=
                Row(
                    msg = m,
                    mine = myId != null && m.user.id == myId,
                    kind = kinds[i],
                    groupStart = start,
                    groupEnd = end,
                    joinAbove = !start && text && kinds[i - 1] == Kind.TEXT,
                    joinBelow = !end && text && kinds[i + 1] == Kind.TEXT,
                    stamp = if (stamped[i]) stamp(m.at, zone, today, format) else null,
                    emoji = if (kinds[i] == Kind.JUMBO) ChatText.emojiCount(m.text) else 0,
                    quoteName = reply?.let { r -> target?.let { displayName(it.user) } ?: r.username?.let { "@$it" } ?: "" },
                    quoteMine = quoteMine,
                )
        }
        return out
    }

    /** A room invite is a card; a short message of only emoji is drawn big without a bubble; the rest are bubbles. */
    fun kindOf(m: LiveMsg): Kind =
        when {
            ChatInvites.of(m) != null -> Kind.INVITE
            m.reply == null && ChatText.emojiCount(m.text) in 1..ChatText.JUMBO_MAX -> Kind.JUMBO
            else -> Kind.TEXT
        }

    /** The name a chat shows for [u]: the display name, else the username. */
    fun displayName(u: LiveChatUser): String = u.name.ifBlank { u.username.orEmpty() }

    private class Formats(val locale: Locale) {
        val time: DateTimeFormatter = DateTimeFormatter.ofPattern(if (dotClock(locale)) "HH.mm" else "HH:mm", locale)
        val weekday: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE", locale)
        val date: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", locale)
        val dateYear: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
    }

    /** Indonesian writes the clock with a dot (07.12). */
    private fun dotClock(locale: Locale): Boolean = locale.language == "in" || locale.language == "id"

    /** The time line of a message sent at [at]. A time after [today] (a clock off by a little) counts as today. */
    fun stamp(at: Long, zone: ZoneId, today: LocalDate, locale: Locale): Stamp = stamp(at, zone, today, Formats(locale))

    private fun stamp(at: Long, zone: ZoneId, today: LocalDate, f: Formats): Stamp {
        val t = Instant.ofEpochMilli(at).atZone(zone)
        val d = t.toLocalDate()
        val time = t.format(f.time)
        val ago = ChronoUnit.DAYS.between(d, today)
        return when {
            ago <= 0L -> Stamp(Day.TODAY, "", time)
            ago == 1L -> Stamp(Day.YESTERDAY, "", time)
            ago <= 6L -> Stamp(Day.WEEKDAY, d.format(f.weekday).replaceFirstChar { it.titlecase(f.locale) }, time)
            d.year == today.year -> Stamp(Day.DATE, d.format(f.date), time)
            else -> Stamp(Day.DATE, d.format(f.dateYear), time)
        }
    }

    /** Adds [msg] to [msgs] (no double ids), oldest first, keeping at most [max]. */
    fun append(msgs: List<LiveMsg>, msg: LiveMsg, max: Int = 300): List<LiveMsg> {
        if (msgs.any { it.id == msg.id }) return msgs
        val next = if (msgs.isEmpty() || msgs.last().at <= msg.at) msgs + msg else (msgs + msg).sortedBy { it.at }
        return if (next.size > max) next.takeLast(max) else next
    }
}

/** What the phone checks before sending (the server checks again, DENGAR-BERSAMA.md section 5). Pure. */
object ChatText {
    const val MAX = 300
    const val MAX_BREAKS = 5

    /** Up to this many emoji alone are drawn big, without a bubble. */
    const val JUMBO_MAX = 3

    /** The text to send: trimmed, 1..300 characters, no control characters except line breaks, at most 5 of them. */
    fun clean(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        if (t.codePointCount(0, t.length) > MAX) return null
        if (t.count { it == '\n' } > MAX_BREAKS) return null
        var i = 0
        while (i < t.length) {
            val cp = t.codePointAt(i)
            if (cp != '\n'.code && Character.getType(cp) == Character.CONTROL.toInt()) return null
            i += Character.charCount(cp)
        }
        return t
    }

    /** The reply preview of a message (80 characters, one line). */
    fun preview(text: String): String {
        val one = text.replace('\n', ' ').trim()
        return if (one.length <= 80) one else one.take(79).trimEnd() + "…"
    }

    /** The first [n] code points of [text], as the server keeps a quoted text (80). */
    fun firstCodePoints(text: String, n: Int): String {
        if (text.codePointCount(0, text.length) <= n) return text
        return text.substring(0, text.offsetByCodePoints(0, n))
    }

    /**
     * How many emoji [text] holds when it holds nothing else (spaces aside), else 0. One emoji is a whole sequence: a
     * skin tone, a variation selector, joined people (ZWJ), a flag (two regional letters), a keycap or a tag sequence.
     */
    fun emojiCount(text: String): Int {
        var count = 0
        var i = 0
        val n = text.length
        while (i < n) {
            val cp = text.codePointAt(i)
            if (Character.isWhitespace(cp)) {
                i += Character.charCount(cp)
                continue
            }
            // a keycap: 0-9 # * (VS16) U+20E3
            if (cp == '#'.code || cp == '*'.code || cp in '0'.code..'9'.code) {
                var j = i + 1
                if (j < n && text.codePointAt(j) == VS16) j++
                if (j < n && text.codePointAt(j) == KEYCAP) {
                    count++
                    i = j + 1
                    continue
                }
                return 0
            }
            // a flag: two regional indicator letters
            if (cp in REGIONAL) {
                val j = i + Character.charCount(cp)
                if (j < n && text.codePointAt(j) in REGIONAL) {
                    count++
                    i = j + Character.charCount(text.codePointAt(j))
                    continue
                }
                return 0
            }
            if (!isEmojiBase(cp, text, i + Character.charCount(cp))) return 0
            count++
            i += Character.charCount(cp)
            // what belongs to this emoji: selectors, skin tones, tags, and joined emoji after a ZWJ
            while (i < n) {
                val c = text.codePointAt(i)
                when {
                    c == VS16 || c == VS15 || c in SKIN || c in TAGS || c == KEYCAP -> i += Character.charCount(c)
                    c == ZWJ -> {
                        val j = i + 1
                        if (j >= n) return 0
                        val next = text.codePointAt(j)
                        if (!isEmojiBase(next, text, j + Character.charCount(next))) return 0
                        i = j + Character.charCount(next)
                    }
                    else -> break
                }
            }
            if (count > JUMBO_MAX * 4) return 0
        }
        return count
    }

    private const val VS15 = 0xFE0E
    private const val VS16 = 0xFE0F
    private const val ZWJ = 0x200D
    private const val KEYCAP = 0x20E3
    private val REGIONAL = 0x1F1E6..0x1F1FF
    private val SKIN = 0x1F3FB..0x1F3FF
    private val TAGS = 0xE0020..0xE007F

    /** A pictograph, or a symbol that the emoji presentation selector (U+FE0F) right after it turns into one. */
    private fun isEmojiBase(cp: Int, text: String, after: Int): Boolean {
        if (cp in 0x1F000..0x1FAFF) return cp !in REGIONAL && cp !in SKIN
        if (cp in 0x2600..0x27BF || cp in 0x2300..0x23FF || cp in 0x2B00..0x2BFF) return true
        if (cp == 0x3030 || cp == 0x303D || cp == 0x3297 || cp == 0x3299) return true
        // © ® ‼ ⁉ ™ ℹ, arrows and the like only with the selector
        val selected = after < text.length && text.codePointAt(after) == VS16
        return selected && (Character.getType(cp) == Character.OTHER_SYMBOL.toInt() || cp in 0x2000..0x2BFF)
    }
}

/** Slow mode: one message every 4 s in the public chat, every 1 s in a room. Pure. */
object SlowMode {
    const val GLOBAL_MS = 4_000L
    const val ROOM_MS = 1_000L

    fun gapMs(ch: String): Long = if (LiveChannels.isGlobal(ch)) GLOBAL_MS else ROOM_MS

    /** Until when the send button waits: after the last own message, or the server's "retry", whichever is later. */
    fun readyAt(ch: String, lastSentAt: Long, serverRetryUntil: Long): Long = maxOf(if (lastSentAt > 0) lastSentAt + gapMs(ch) else 0L, serverRetryUntil)

    /** Whole seconds left to wait (0 = ready), for the countdown on the send button. */
    fun secondsLeft(readyAt: Long, now: Long): Int = if (readyAt <= now) 0 else ((readyAt - now + 999) / 1000).toInt()
}
