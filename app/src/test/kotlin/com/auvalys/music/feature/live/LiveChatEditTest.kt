package com.auvalys.music.feature.live

import com.auvalys.music.R
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Editing an own message within the server's window (round b56, contract 3.1 and 3.2), also against a 0.6.2 server. */
class LiveChatEditTest {
    private val hour = 60 * 60_000L
    private val me = LiveChatUser("u_me", "dapz", "Dapz")
    private val other = LiveChatUser("u_b", "budi", "Budi")
    private val sent = 1_764_550_000_000L
    private val own = LiveMsg("m_1", sent, me, "halo semua")

    private inline fun <reified T : LiveFrame> parse(text: String): T {
        val f = LiveFrames.parse(text)
        assertTrue("expected ${T::class.simpleName} from $text, got $f", f is T)
        return f as T
    }

    @Test
    fun anOwnMessageCanBeEditedForOneHourOnTheServersClock() {
        assertTrue("just sent", ChatEdit.allowed(own, "u_me", 60, sent))
        assertTrue("at 59:59", ChatEdit.allowed(own, "u_me", 60, sent + hour - 1_000))
        assertTrue("one ms short of the hour", ChatEdit.allowed(own, "u_me", 60, sent + hour - 1))
        assertFalse("at 60:00", ChatEdit.allowed(own, "u_me", 60, sent + hour))
        assertFalse("later", ChatEdit.allowed(own, "u_me", 60, sent + 2 * hour))
        assertTrue("a server clock a little behind the message", ChatEdit.allowed(own, "u_me", 60, sent - 500))
        assertEquals("the deadline", sent + hour, ChatEdit.deadline(own, 60))
        assertEquals("another window from the server", sent + 30 * 60_000L, ChatEdit.deadline(own, 30))
    }

    @Test
    fun onlyOwnTextMessagesOnAServerThatEdits() {
        assertFalse("someone else's", ChatEdit.allowed(own.copy(user = other), "u_me", 60, sent))
        assertFalse("signed out", ChatEdit.allowed(own, null, 60, sent))
        val invite = own.copy(text = "", invite = LiveInvite(code = "K7P2QX9M", name = "Ruang Dapz"))
        assertFalse("an invite", ChatEdit.allowed(invite, "u_me", 60, sent))
        assertFalse("an invite with words", ChatEdit.allowed(invite.copy(text = "ayo gabung"), "u_me", 60, sent))
        assertFalse("a server without chat_edit_min (0.6.2)", ChatEdit.allowed(own, "u_me", null, sent))
        assertFalse("a window of 0", ChatEdit.allowed(own, "u_me", 0, sent))
        assertNull("no deadline then", ChatEdit.deadline(own, null))
    }

    @Test
    fun anEditChangesTheMessageAndEveryQuoteOfIt() {
        val reply = LiveMsg("m_2", sent + 1_000, other, "setuju", reply = LiveReply("m_1", "dapz", "halo semua"))
        val unrelated = LiveMsg("m_3", sent + 2_000, other, "lain", reply = LiveReply("m_9", "x", "y"))
        val list = listOf(own, reply, unrelated)
        val long = "Halo semua, lagu ini enak banget buat sore hari sambil ngopi di teras rumah 🎵🎵 iya kan"
        val after = ChatEdit.apply(list, "m_1", long, sent + 5_000)
        assertEquals("new text", long, after[0].text)
        assertEquals("edit time", sent + 5_000, after[0].edited)
        assertEquals("the quote keeps the first 80 characters", ChatText.firstCodePoints(long, 80), after[1].reply?.text)
        assertEquals("80 code points (an emoji is one)", 80, after[1].reply!!.text.codePointCount(0, after[1].reply!!.text.length))
        assertSame("other messages untouched", unrelated, after[2])
        assertSame("an unknown id changes nothing", list, ChatEdit.apply(list, "m_404", "x", 1))
    }

    @Test
    fun thePhonesOwnAnswerNeverOverwritesTheServersTime() {
        val list = listOf(own)
        assertSame("the same words: nothing (the server does not broadcast it)", list, ChatEdit.apply(list, "m_1", "halo semua", 5, local = true))
        val local = ChatEdit.apply(list, "m_1", "halo semuanya", 5, local = true)
        assertEquals("the phone's own edit shows at once", "halo semuanya", local[0].text)
        val server = ChatEdit.apply(local, "m_1", "halo semuanya", 7)
        assertEquals("then the server's time", 7L, server[0].edited)
        assertSame("its own answer after the server's frame changes nothing", server, ChatEdit.apply(server, "m_1", "halo semuanya", 9, local = true))
        assertEquals("a server frame marks a message edited even with the same words", 3L, ChatEdit.apply(list, "m_1", "halo semua", 3)[0].edited)
    }

    @Test
    fun theServerAnnouncesEditingInItsWelcome() {
        val with = parse<LiveFrame.Welcome>("""{"t":"welcome","v":1,"time":5,"me":{"id":"u_1","name":"Dapz"},"limits":{"textMax":300,"chat_edit_min":60}}""")
        assertEquals("server 0.7.0", 60, with.chatEditMin)
        val old = parse<LiveFrame.Welcome>("""{"t":"welcome","v":1,"time":5,"me":{"id":"u_1","name":"Dapz"},"limits":{"textMax":300,"slowGlobalMs":4000}}""")
        assertNull("server 0.6.2: no editing", old.chatEditMin)
        assertNull("no limits at all", parse<LiveFrame.Welcome>("""{"t":"welcome","time":5}""").chatEditMin)
        assertNull("zero", parse<LiveFrame.Welcome>("""{"t":"welcome","time":5,"limits":{"chat_edit_min":0}}""").chatEditMin)
        assertNull("a string is not a number", parse<LiveFrame.Welcome>("""{"t":"welcome","time":5,"limits":{"chat_edit_min":"60"}}""").chatEditMin)
    }

    @Test
    fun editFramesAreReadAndBuilt() {
        val e = parse<LiveFrame.ChatEdited>("""{"t":"chat.edited","ch":"global","id":"m_1","text":"halo semuanya","edited":1764550005000}""")
        assertEquals("channel", "global", e.channel)
        assertEquals("id", "m_1", e.id)
        assertEquals("text", "halo semuanya", e.text)
        assertEquals("time", 1_764_550_005_000L, e.edited)
        assertEquals("no time", 0L, parse<LiveFrame.ChatEdited>("""{"t":"chat.edited","ch":"room:r_1","id":"m_1","text":"x"}""").edited)
        assertNull("no text = broken", LiveFrames.parse("""{"t":"chat.edited","ch":"global","id":"m_1"}"""))
        val msg = parse<LiveFrame.ChatMsg>("""{"t":"chat.msg","ch":"global","msg":{"id":"m_1","at":5,"user":{"id":"u_1"},"text":"x","edited":9}}""").msg
        assertEquals("a message carries its edit time", 9L, msg.edited)
        val history = parse<LiveFrame.ChatHistory>("""{"t":"chat.history","ch":"global","msgs":[{"id":"m_1","at":5,"text":"a","edited":9},{"id":"m_2","at":6,"text":"b"}]}""")
        assertEquals("history too; absent = never edited", listOf(9L, null), history.msgs.map { it.edited })
        val out = Json.parseToJsonElement(LiveOut.chatEdit("global", "m_1", "halo semuanya", "a7")) as JsonObject
        assertEquals("type", "chat.edit", out["t"]!!.jsonPrimitive.content)
        assertEquals("channel", "global", out["ch"]!!.jsonPrimitive.content)
        assertEquals("id", "m_1", out["id"]!!.jsonPrimitive.content)
        assertEquals("text", "halo semuanya", out["text"]!!.jsonPrimitive.content)
        assertEquals("nonce", "a7", out["n"]!!.jsonPrimitive.content)
    }

    @Test
    fun refusedEditsSayWhatHappened() {
        assertEquals("late", R.string.live_chat_edit_late, ChatEdit.error("edit_late", null, true, 60))
        assertEquals("late, window unknown", R.string.live_chat_edit_late, ChatEdit.error("edit_late", null, true, null))
        assertEquals("late, another window", R.string.live_chat_edit_closed, ChatEdit.error("edit_late", null, true, 30))
        assertEquals("not yours", R.string.live_chat_edit_not_yours, ChatEdit.error("not_yours", null, true, 60))
        assertEquals("gone", R.string.live_chat_edit_gone, ChatEdit.error("not_found", null, false, 60))
        assertEquals("invite", R.string.live_chat_edit_invite, ChatEdit.error("invite", null, true, 60))
        assertEquals("the filter", R.string.live_err_rejected, ChatEdit.error("rejected", null, true, 60))
        assertEquals("too long", R.string.live_err_too_long, ChatEdit.error("too_long", null, true, 60))
        assertEquals("too fast", R.string.live_err_slow, ChatEdit.error("slow_mode", 2_000, true, 60))
        assertNotNull("unknown", ChatEdit.error("something_new", null, true, 60))
    }
}
