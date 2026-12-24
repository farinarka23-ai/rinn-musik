package com.auvalys.music.feature.live

import com.auvalys.music.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** The chat list's bubbles and groups, the time lines, the text checks and the slow mode (FEATURES.md 41.6, round b56). */
class LiveChatTest {
    private val min = 60_000L
    private val zone = ZoneId.of("Asia/Jakarta")

    /** 1 Dec 2026 08:00 in Jakarta. */
    private val base = ZonedDateTime.of(2026, 12, 1, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val today = LocalDate.of(2026, 12, 1)
    private val id = Locale("in", "ID")

    private fun msg(id: String, user: String, at: Long) = LiveMsg(id, at, LiveChatUser(user, user, user.uppercase()), "text $id")

    private fun rows(vararg m: LiveMsg, me: String? = "a") = ChatLayout.rows(m.toList(), me, zone = zone, today = today, locale = id)

    private fun at(year: Int, month: Int, day: Int, h: Int, m: Int) = ZonedDateTime.of(year, month, day, h, m, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun messagesAreGroupedBySenderWithTimeLines() {
        val rows =
            rows(
                msg("1", "a", base),
                msg("2", "a", base + 1 * min),
                msg("3", "b", base + 2 * min),
                msg("4", "b", base + 2 * min + 10_000),
                msg("5", "b", base + 7 * min + 10_001),
                msg("6", "b", base + 20 * min),
            )
        assertEquals("first of a group (name shows)", listOf(true, false, true, false, true, true), rows.map { it.groupStart })
        assertEquals("last of a group (photo shows)", listOf(false, true, false, true, true, true), rows.map { it.groupEnd })
        assertEquals("joined above", listOf(false, true, false, true, false, false), rows.map { it.joinAbove })
        assertEquals("joined below", listOf(true, false, true, false, false, false), rows.map { it.joinBelow })
        assertEquals("time lines: the first and after 10 minutes", listOf(true, false, false, false, false, true), rows.map { it.stamp != null })
        assertEquals("own vs others", listOf(true, true, false, false, false, false), rows.map { it.mine })
        assertTrue("empty list", ChatLayout.rows(emptyList(), "a").isEmpty())
    }

    @Test
    fun groupAndTimeLineBoundariesAreExact() {
        val gap = ChatLayout.GROUP_GAP_MS
        val joined = rows(msg("1", "b", base), msg("2", "b", base + gap))
        assertTrue("exactly 5 minutes is still one group", joined[1].joinAbove && !joined[1].groupStart)
        val split = rows(msg("1", "b", base), msg("2", "b", base + gap + 1))
        assertTrue("one ms more: a new group", split[1].groupStart && split[0].groupEnd)
        assertNull("but no time line under 10 minutes", split[1].stamp)
        val stamp = ChatLayout.STAMP_GAP_MS
        assertNull("9:59 no time line", rows(msg("1", "b", base), msg("2", "c", base + stamp - 1))[1].stamp)
        assertNotNull("10:00 a time line", rows(msg("1", "b", base), msg("2", "c", base + stamp))[1].stamp)
        // 23:59 and 00:01: two minutes apart, but another day
        val late = at(2026, 11, 30, 23, 59)
        val night = rows(msg("1", "b", late), msg("2", "b", late + 2 * min))
        assertNotNull("a new day draws its line", night[1].stamp)
        assertTrue("and starts a new group", night[1].groupStart && !night[1].joinAbove)
        assertEquals("the new day is today", ChatLayout.Day.TODAY, night[1].stamp?.day)
        assertEquals("the old one yesterday", ChatLayout.Day.YESTERDAY, night[0].stamp?.day)
    }

    @Test
    fun invitesAndBigEmojiStayInTheGroupButBreakTheStack() {
        val inv = LiveInvite(code = "K7P2QX9M", name = "Ruang Rizal")
        val b = LiveChatUser("b", "b", "B")
        val r =
            rows(
                msg("1", "b", base),
                LiveMsg("2", base + 10_000, b, "", invite = inv),
                msg("3", "b", base + 20_000),
                LiveMsg("4", base + 30_000, b, "😂"),
                msg("5", "b", base + 40_000),
            )
        assertEquals("kinds", listOf(ChatLayout.Kind.TEXT, ChatLayout.Kind.INVITE, ChatLayout.Kind.TEXT, ChatLayout.Kind.JUMBO, ChatLayout.Kind.TEXT), r.map { it.kind })
        assertEquals("one group: the name once", listOf(true, false, false, false, false), r.map { it.groupStart })
        assertEquals("one group: the photo once", listOf(false, false, false, false, true), r.map { it.groupEnd })
        assertFalse("an invite card joins no bubble", r[1].joinAbove || r[1].joinBelow)
        assertFalse("the bubbles beside the card keep round corners", r[0].joinBelow || r[2].joinAbove)
        assertFalse("and beside a big emoji too", r[2].joinBelow || r[4].joinAbove)
        assertEquals("emoji count", 1, r[3].emoji)
    }

    @Test
    fun timeLinesNameTheDay() {
        assertEquals("today", ChatLayout.Stamp(ChatLayout.Day.TODAY, "", "08.12"), ChatLayout.stamp(base + 12 * min, zone, today, id))
        assertEquals("the clock with a colon in English", "08:12", ChatLayout.stamp(base + 12 * min, zone, today, Locale.ENGLISH).time)
        assertEquals("yesterday", ChatLayout.Day.YESTERDAY, ChatLayout.stamp(at(2026, 11, 30, 21, 40), zone, today, id).day)
        val week = ChatLayout.stamp(at(2026, 11, 26, 21, 40), zone, today, id)
        assertEquals("this week: the weekday", ChatLayout.Day.WEEKDAY, week.day)
        assertEquals("Thursday in Indonesian", "Kamis", week.date)
        val older = ChatLayout.stamp(at(2026, 11, 20, 9, 5), zone, today, id)
        assertEquals("older: the date", ChatLayout.Day.DATE, older.day)
        assertTrue("the day of the month first", older.date.startsWith("20 "))
        assertEquals("its clock", "09.05", older.time)
        assertTrue("another year names it", ChatLayout.stamp(at(2025, 12, 31, 10, 0), zone, today, id).date.endsWith("2025"))
        assertEquals("a clock a little ahead counts as today", ChatLayout.Day.TODAY, ChatLayout.stamp(base + 26 * 60 * min, zone, today, id).day)
    }

    @Test
    fun quotesNameTheirAuthor() {
        val r =
            rows(
                LiveMsg("1", base, LiveChatUser("b", "budi", "Budi"), "lagu apa ini"),
                LiveMsg("2", base + 1_000, LiveChatUser("a", "dapz", "Dapz"), "About You", reply = LiveReply("1", "budi", "lagu apa ini")),
                LiveMsg("3", base + 2_000, LiveChatUser("b", "budi", "Budi"), "mantap", reply = LiveReply("2", "dapz", "About You")),
                LiveMsg("4", base + 3_000, LiveChatUser("c", "citra", "Citra"), "aku juga", reply = LiveReply("m_old", "sinta", "pesan lama")),
                LiveMsg("5", base + 4_000, LiveChatUser("c", "citra", "Citra"), "iya", reply = LiveReply("m_older", "dapz", "punya kamu")),
            )
        assertEquals("the name when the message is here", "Budi", r[1].quoteName)
        assertTrue("an own quoted message", r[2].quoteMine)
        assertEquals("@username when it is gone", "@sinta", r[3].quoteName)
        assertFalse("someone else's", r[3].quoteMine)
        assertFalse("without the username it is not known as own", r[4].quoteMine)
        val byName = ChatLayout.rows(r.map { it.msg }, "a", "dapz", zone = zone, today = today, locale = id)
        assertTrue("an own message no longer in the list, by username", byName[4].quoteMine)
        assertEquals("a reply is never a big emoji", ChatLayout.Kind.TEXT, ChatLayout.kindOf(LiveMsg("x", 0, text = "😂", reply = LiveReply("1"))))
        assertTrue("signed out: nothing is own", ChatLayout.rows(r.map { it.msg }, null, zone = zone, today = today, locale = id).none { it.mine })
    }

    @Test
    fun onlyEmojiCountAsBigEmoji() {
        val joy = "😂"
        val fire = "🔥"
        assertEquals("one", 1, ChatText.emojiCount(joy))
        assertEquals("three with spaces", 3, ChatText.emojiCount("$fire $fire$fire"))
        assertEquals("heart with the selector", 1, ChatText.emojiCount("❤️"))
        assertEquals("skin tone", 1, ChatText.emojiCount("👍🏽"))
        assertEquals("family (ZWJ)", 1, ChatText.emojiCount("👨‍👩‍👧"))
        assertEquals("flag", 1, ChatText.emojiCount("🇮🇩"))
        assertEquals("keycap", 1, ChatText.emojiCount("1️⃣"))
        assertEquals("text with an emoji", 0, ChatText.emojiCount("ok 👍"))
        assertEquals("a digit", 0, ChatText.emojiCount("1"))
        assertEquals("letters", 0, ChatText.emojiCount("wkwk"))
        assertEquals("half a flag", 0, ChatText.emojiCount("🇮"))
        assertEquals("a trademark sign without the selector", 0, ChatText.emojiCount("™"))
        assertEquals("empty", 0, ChatText.emojiCount("  "))
        assertEquals("four are counted", 4, ChatText.emojiCount(joy.repeat(4)))
        assertEquals("but four stay a bubble", ChatLayout.Kind.TEXT, ChatLayout.kindOf(LiveMsg("x", 0, text = joy.repeat(4))))
        assertEquals("three are big", ChatLayout.Kind.JUMBO, ChatLayout.kindOf(LiveMsg("x", 0, text = joy.repeat(3))))
    }

    @Test
    fun appendingKeepsOrderNoDoublesAndALimit() {
        val a = listOf(msg("1", "a", 10), msg("2", "a", 20))
        assertEquals("new at the end", listOf("1", "2", "3"), ChatLayout.append(a, msg("3", "b", 30)).map { it.id })
        assertEquals("same id once", listOf("1", "2"), ChatLayout.append(a, msg("2", "a", 20)).map { it.id })
        assertEquals("late one sorted in", listOf("1", "0", "2"), ChatLayout.append(a, msg("0", "b", 15)).map { it.id })
        val full = (1..300).map { msg("m$it", "a", it.toLong()) }
        val next = ChatLayout.append(full, msg("new", "b", 1000))
        assertEquals("capped", 300, next.size)
        assertEquals("oldest dropped", "m2", next.first().id)
    }

    @Test
    fun textIsCheckedBeforeSending() {
        assertEquals("trimmed", "halo", ChatText.clean("  halo  "))
        assertNull("empty", ChatText.clean("   "))
        assertNotNull("300 characters", ChatText.clean("a".repeat(300)))
        assertNull("301 characters", ChatText.clean("a".repeat(301)))
        assertNotNull("5 line breaks", ChatText.clean("1\n2\n3\n4\n5\n6"))
        assertNull("6 line breaks", ChatText.clean("1\n2\n3\n4\n5\n6\n7"))
        assertNull("control character", ChatText.clean("ha\u0007lo"))
        assertNotNull("emoji count as one each", ChatText.clean("🎵".repeat(300)))
        assertEquals("preview one line", "a b", ChatText.preview("a\nb"))
        assertEquals("preview cut", 80, ChatText.preview("x".repeat(200)).length)
    }

    @Test
    fun theSlowModeCountsDown() {
        assertEquals("public chat 4 s", 14_000L, SlowMode.readyAt(LiveChannels.GLOBAL, lastSentAt = 10_000, serverRetryUntil = 0))
        assertEquals("room 1 s", 11_000L, SlowMode.readyAt(LiveChannels.room("r_1"), 10_000, 0))
        assertEquals("the server's retry wins when later", 20_000L, SlowMode.readyAt(LiveChannels.GLOBAL, 10_000, 20_000))
        assertEquals("never sent", 0L, SlowMode.readyAt(LiveChannels.GLOBAL, 0, 0))
        assertEquals("seconds rounded up", 4, SlowMode.secondsLeft(14_000, 10_001))
        assertEquals("ready", 0, SlowMode.secondsLeft(14_000, 14_000))
        assertTrue("global", LiveChannels.isGlobal("global"))
        assertFalse("room", LiveChannels.isGlobal(LiveChannels.room("r_1")))
    }

    @Test
    fun errorCodesHaveShortMessages() {
        assertEquals("username", R.string.live_err_need_username, LiveMessages.of("need_username"))
        assertEquals("slow", R.string.live_err_slow, LiveMessages.of("slow_mode"))
        assertEquals("muted", R.string.live_err_muted, LiveMessages.of("muted"))
        assertEquals("full", R.string.live_err_full, LiveMessages.of("full"))
        assertEquals("ended", R.string.live_room_ended, LiveMessages.of("room_ended"))
        assertEquals("offline", R.string.social_err_offline, LiveMessages.of("offline"))
        assertEquals("unknown", R.string.social_err_later, LiveMessages.of("something_new"))
        assertEquals("new account in the public chat", R.string.live_err_new_account, LiveMessages.chat("rejected", 540_000, global = true))
        assertEquals("a refused text", R.string.live_err_rejected, LiveMessages.chat("rejected", null, global = true))
        assertEquals("a refused text in a room", R.string.live_err_rejected, LiveMessages.chat("rejected", 1_000, global = false))
        assertEquals("empty or control characters", R.string.live_chat_bad_text, LiveMessages.chat("bad_request", null, global = true))
        assertEquals("too long", R.string.live_err_too_long, LiveMessages.chat("too_long", null, global = false))
        assertEquals("suggestions off", R.string.live_err_suggest_off, LiveMessages.suggest("forbidden"))
        assertEquals("suggest too often", R.string.social_err_later, LiveMessages.suggest("rate_limited"))
    }
}
