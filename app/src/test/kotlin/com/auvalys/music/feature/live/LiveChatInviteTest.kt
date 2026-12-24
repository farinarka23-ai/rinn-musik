package com.auvalys.music.feature.live

import com.auvalys.music.R
import com.auvalys.music.core.seal.SealTestVault
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Room invites and photos in the chats (DENGAR-BERSAMA-2.md 2.1, 2.3, 3.3), also against a 0.4.0 server. */
class LiveChatInviteTest {
    @get:Rule val vault = SealTestVault.rule()

    private fun chatMsg(text: String): LiveMsg {
        val f = LiveFrames.parse(text)
        assertTrue("expected chat.msg from $text, got $f", f is LiveFrame.ChatMsg)
        return (f as LiveFrame.ChatMsg).msg
    }

    @Test
    fun aServer050MessageCarriesTheInviteAndThePhoto() {
        val m =
            chatMsg(
                """
                {"t":"chat.msg","ch":"global","msg":{"id":"m_1","at":5,"user":{"id":"u_1","username":"rizal","name":"Rizal","role":"user",
                 "avatar":"https://srv.auvalys.id/v1/avatars/u_1.jpg?v=3"},"text":"","reply":null,
                 "invite":{"code":"k7p2-qx9m","name":"Ruang Rizal","host":{"username":"rizal","name":"Rizal"},"members":4,
                 "song":{"id":"vid1","title":"Kartonyono","artists":["Denny Caknan"],"thumb":"https://i.ytimg.com/vi/vid1/hq.jpg","dur":245}}}}
                """.trimIndent(),
            )
        assertEquals("photo", "https://srv.auvalys.id/v1/avatars/u_1.jpg?v=3", ChatPhotos.url(m.user.avatar))
        val inv = ChatInvites.of(m)
        assertNotNull("drawn as a card", inv)
        assertEquals("code as the server writes it", "K7P2QX9M", inv!!.code)
        assertEquals("room", "Ruang Rizal", inv.name)
        assertEquals("host", "rizal", inv.host.username)
        assertEquals("listeners", 4, inv.members)
        assertEquals("cover", "https://i.ytimg.com/vi/vid1/hq.jpg", inv.song?.thumb)
    }

    @Test
    fun aServer040MessageHasNeitherInviteNorPhoto() {
        val m = chatMsg("""{"t":"chat.msg","ch":"global","msg":{"id":"m_2","at":5,"user":{"id":"u_1","username":"rizal","name":"Rizal","role":"user"},"text":"halo","reply":null}}""")
        assertNull("no invite", m.invite)
        assertNull("no card", ChatInvites.of(m))
        assertNull("no photo", ChatPhotos.url(m.user.avatar))
        assertEquals("copied as it is", "halo", ChatInvites.copyText(m))
        val nulls = chatMsg("""{"t":"chat.msg","ch":"global","msg":{"id":"m_3","user":{"id":"u_1","avatar":null},"text":"x","invite":null}}""")
        assertNull("explicit nulls", nulls.invite)
        assertNull("explicit null photo", nulls.user.avatar)
    }

    @Test
    fun brokenInvitesAndPicturesAreLeftOut() {
        val bad = LiveMsg("m_4", text = "", invite = LiveInvite(code = "no!"))
        assertNull("not a room code", ChatInvites.of(bad))
        val odd = LiveMsg("m_5", invite = LiveInvite(code = "K7P2QX9M", members = -3, song = LiveSong("v", thumb = "http://x/y.jpg")))
        val inv = ChatInvites.of(odd)!!
        assertEquals("listeners not below zero", 0, inv.members)
        assertNull("only https covers", inv.song?.thumb)
        assertNull("http", ChatPhotos.url("http://srv.auvalys.id/a.jpg"))
        assertNull("file", ChatPhotos.url("file:///sdcard/a.jpg"))
        assertNull("blank", ChatPhotos.url("  "))
        assertNull("too long", ChatPhotos.url("https://" + "a".repeat(600)))
    }

    @Test
    fun theInviteFrameHasNoTextSoAnOldServerRefusesIt() {
        val o = LiveFrames.json.parseToJsonElement(ChatInvites.frame("a12")) as JsonObject
        assertEquals("type", "chat.send", o["t"]?.jsonPrimitive?.content)
        assertEquals("public chat", "global", o["ch"]?.jsonPrimitive?.content)
        assertTrue("invite", o["invite"]!!.jsonPrimitive.boolean)
        assertFalse("no text", o.containsKey("text"))
        assertEquals("nonce", JsonPrimitive("a12"), o["n"])
        assertFalse("no nonce", (LiveFrames.json.parseToJsonElement(ChatInvites.frame(null)) as JsonObject).containsKey("n"))
    }

    @Test
    fun failedInvitesAndJoinsSayWhatHappened() {
        assertEquals("old server or no room there", R.string.live_chat_invite_failed, ChatInvites.error("bad_request", null))
        assertEquals("no room here", R.string.live_chat_invite_failed, ChatInvites.error(ChatInvites.NOT_IN_ROOM, null))
        assertEquals("one a minute", R.string.live_err_slow, ChatInvites.error("slow_mode", 40_000))
        assertEquals("offline", R.string.social_err_offline, ChatInvites.error(LiveConnection.OFFLINE, null))
        assertEquals("muted", R.string.live_err_muted, ChatInvites.error("muted", 1000))
        assertTrue("gone", ChatInvites.gone("not_found"))
        assertTrue("ended", ChatInvites.gone("room_ended"))
        assertFalse("full is not gone", ChatInvites.gone("full"))
    }

    @Test
    fun anInviteWithoutTextCopiesTheLinkAndQuotesTheRoom() {
        val m = LiveMsg("m_6", text = "", invite = LiveInvite(code = "K7P2QX9M", name = "Ruang Rizal"))
        assertEquals("link", "https://srv.auvalys.id/r/K7P2QX9M", ChatInvites.copyText(m))
        assertEquals("reply preview", "Ruang Rizal", ChatInvites.preview(m))
        val withText = m.copy(text = "ayo gabung")
        assertEquals("own text first", "ayo gabung", ChatInvites.copyText(withText))
        assertEquals("own text in the preview", "ayo gabung", ChatInvites.preview(withText))
    }
}
