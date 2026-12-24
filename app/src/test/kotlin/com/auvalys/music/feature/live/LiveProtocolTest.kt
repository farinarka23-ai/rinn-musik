package com.auvalys.music.feature.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Frames of the live connection (DENGAR-BERSAMA.md 2, 3, 5, 6): read tolerantly, built within the 8 KB limit. */
class LiveProtocolTest {
    private inline fun <reified T : LiveFrame> parse(text: String): T {
        val f = LiveFrames.parse(text)
        assertTrue("expected ${T::class.simpleName} from $text, got $f", f is T)
        return f as T
    }

    @Test
    fun welcomeCarriesTheUserWithUsernameAndRole() {
        val w = parse<LiveFrame.Welcome>("""{"t":"welcome","v":1,"time":1764400000000,"me":{"id":"u_1","name":"Rizal","username":"rizal","role":"admin","createdAt":5},"limits":{"x":1}}""")
        assertEquals("time", 1764400000000L, w.time)
        assertEquals("username", "rizal", w.me?.username)
        assertEquals("role", "admin", w.me?.role)
        val noName = parse<LiveFrame.Welcome>("""{"t":"welcome","time":1,"me":{"id":"u_2","name":"Dapz","username":null,"role":"user"}}""")
        assertNull("no username yet", noName.me?.username)
    }

    @Test
    fun pongOkAndErrorAreRead() {
        val p = parse<LiveFrame.Pong>("""{"t":"pong","c":1000,"s":5000}""")
        assertEquals("client", 1000L, p.client)
        assertEquals("server", 5000L, p.server)
        assertEquals("ok nonce", "a7", parse<LiveFrame.Ok>("""{"t":"ok","n":"a7"}""").nonce)
        val e = parse<LiveFrame.Error>("""{"t":"error","code":"slow_mode","n":"a8","message":"wait","retry":3200}""")
        assertEquals("code", "slow_mode", e.code)
        assertEquals("nonce", "a8", e.nonce)
        assertEquals("retry", 3200L, e.retryMs)
        assertNull("no retry", parse<LiveFrame.Error>("""{"t":"error","code":"banned"}""").retryMs)
    }

    @Test
    fun theRoomStateIsReadWithItsPlayback() {
        val r =
            parse<LiveFrame.RoomState>(
                """
                {"t":"room.state","room":{"id":"r_abc","code":"K7P2QX9M","name":"Ruang Rizal","host":"u_1","public":true,"control":"all","suggest":false,
                 "createdAt":10,"members":[{"id":"u_2","username":"dapz","name":"Dapz","joinedAt":20},{"id":"u_1","username":"rizal","name":"Rizal","joinedAt":10}],
                 "play":{"song":{"id":"vid1","title":"Kartonyono","artists":["Denny Caknan"],"thumb":null,"dur":245},"pos":1000,"playing":true,"queue":[],"at":500,"by":"u_1"}}}
                """.trimIndent(),
            ).room
        assertEquals("id", "r_abc", r.id)
        assertTrue("listed", r.listed)
        assertTrue("everyone controls", r.controlAll)
        assertFalse("no suggestions", r.suggest)
        assertEquals("join order", listOf("u_1", "u_2"), r.ordered.map { it.id })
        assertEquals("song", "vid1", r.play?.song?.id)
        assertEquals("duration", 245, r.play?.song?.dur)
        assertEquals("by", "u_1", r.play?.by)
    }

    @Test
    fun roomEventsAreRead() {
        val joined = parse<LiveFrame.RoomMember>("""{"t":"room.member","joined":{"id":"u_3","username":"ayu","name":"Ayu","joinedAt":30}}""")
        assertEquals("joined", "u_3", joined.joined?.id)
        assertNull("nobody left", joined.left)
        assertEquals("left", "u_2", parse<LiveFrame.RoomMember>("""{"t":"room.member","left":{"id":"u_2"}}""").left?.id)
        val play = parse<LiveFrame.Play>("""{"t":"play.state","song":{"id":"v","title":"T","artists":["A"]},"pos":0,"playing":false,"queue":[{"id":"w"}],"at":9,"by":"u_1"}""").play
        assertEquals("queue", listOf("w"), play.queue.map { it.id })
        assertFalse("paused", play.playing)
        assertEquals("suggested song", "s1", parse<LiveFrame.Suggestion>("""{"t":"room.suggestion","song":{"id":"s1","title":"X"},"by":"u_2"}""").song.id)
        assertTrue("kicked", LiveFrames.parse("""{"t":"room.kicked"}""") === LiveFrame.Kicked)
        assertTrue("ended", LiveFrames.parse("""{"t":"room.ended"}""") === LiveFrame.Ended)
    }

    @Test
    fun chatFramesAreReadAndBrokenMessagesDropped() {
        val h =
            parse<LiveFrame.ChatHistory>(
                """{"t":"chat.history","ch":"global","msgs":[{"id":"m_1","at":1,"user":{"id":"u_1","username":"rizal","name":"Rizal","role":"user"},"text":"halo"},{"broken":true},{"id":"m_2","at":2,"user":{"id":"u_2"},"text":"hai","reply":{"id":"m_1","username":"rizal","text":"halo"}}]}""",
            )
        assertEquals("two messages kept", listOf("m_1", "m_2"), h.msgs.map { it.id })
        assertEquals("reply", "m_1", h.msgs[1].reply?.id)
        val m = parse<LiveFrame.ChatMsg>("""{"t":"chat.msg","ch":"room:r_1","msg":{"id":"m_3","at":3,"user":{"id":"u_9","role":"admin"},"text":"x","reply":null}}""")
        assertEquals("room channel", "room:r_1", m.channel)
        assertTrue("admin", m.msg.user.admin)
        assertEquals("deleted", "m_3", parse<LiveFrame.ChatDeleted>("""{"t":"chat.deleted","ch":"global","id":"m_3"}""").id)
        assertEquals("presence", 42, parse<LiveFrame.Presence>("""{"t":"presence","online":42}""").online)
        val reports = parse<LiveFrame.Reports>("""{"t":"mod.reports","items":[{"msg":{"id":"m_5","text":"x","user":{"id":"u_7"}},"count":3,"reasons":["spam"],"firstAt":4,"ch":"global","hidden":true},{"bad":1}]}""")
        assertEquals("one report", 1, reports.items.size)
        assertEquals("count", 3, reports.items[0].count)
        assertTrue("hidden", reports.items[0].hidden)
        assertEquals("channel", "global", reports.items[0].ch)
    }

    @Test
    fun junkAndUnknownTypesNeverCrash() {
        assertNull("not json", LiveFrames.parse("hello"))
        assertNull("no type", LiveFrames.parse("""{"x":1}"""))
        assertNull("array", LiveFrames.parse("[1]"))
        assertNull("room.state without room", LiveFrames.parse("""{"t":"room.state"}"""))
        assertNull("pong without numbers", LiveFrames.parse("""{"t":"pong"}"""))
        assertTrue("future type", LiveFrames.parse("""{"t":"party.mode","x":1}""") is LiveFrame.Unknown)
    }

    @Test
    fun publicRoomsAreRead() {
        val rooms = LiveFrames.rooms("""{"rooms":[{"id":"r_1","code":"K7P2QX9M","name":"Dangdut","host":{"username":"rizal","name":"Rizal"},"members":5,"song":{"id":"v1","title":"T"}},{"id":""}]}""")
        assertNotNull("parsed", rooms)
        assertEquals("one room", 1, rooms!!.size)
        assertEquals("listeners", 5, rooms[0].members)
        assertEquals("host", "rizal", rooms[0].host.username)
        assertNull("broken body", LiveFrames.rooms("<html>"))
    }

    @Test
    fun clientFramesHaveTheirTypeAndNonce() {
        assertTrue("ping", LiveOut.ping(5).contains("\"t\":\"ping\"") && LiveOut.ping(5).contains("\"c\":5"))
        val create = LiveOut.roomCreate("Ruang", listed = true, controlAll = false, suggest = true, n = "a1")
        assertTrue("create", create.contains("\"public\":true") && create.contains("\"control\":\"host\"") && create.contains("\"n\":\"a1\""))
        val send = LiveOut.chatSend("global", "halo \"kamu\"", reply = "m_1", n = "a2")
        val parsed = LiveFrames.json.parseToJsonElement(send).toString()
        assertTrue("text escaped and reply kept", parsed.contains("halo \\\"kamu\\\"") && parsed.contains("\"reply\":\"m_1\""))
        assertFalse("settings sends only what changed", LiveOut.roomSettings(listed = false).contains("name"))
        assertTrue("long nonce is cut", LiveOut.roomLeave("x".repeat(40)).contains("\"n\":\"" + "x".repeat(32) + "\""))
    }

    @Test
    fun songsAreCutToWhatTheServerTakes() {
        val s = LiveOut.song("dQw4w9WgXcQ", "T".repeat(400), listOf("A".repeat(200), "", "B", "C", "D"), "https://x/" + "y".repeat(600), 0)!!
        assertEquals("title", 200, s.title.length)
        assertEquals("three artists of 100, empty dropped", listOf("A".repeat(100), "B", "C"), s.artists)
        assertNull("cover too long", s.thumb)
        assertNull("no length", s.dur)
        assertNull("over a day", LiveOut.song("v1", "t", emptyList(), null, 90_000)!!.dur)
        assertNull("http cover", LiveOut.song("v1", "t", emptyList(), "http://i.ytimg.com/a.jpg", 10)!!.thumb)
        assertNull("phone cover", LiveOut.song("v1", "t", emptyList(), "file:///sdcard/a.jpg", 10)!!.thumb)
        assertEquals("no title: the id", "v1", LiveOut.song("v1", "  ", emptyList(), null, 10)!!.title)
        assertNull("a song on the phone is not shared", LiveOut.song("local:42", "t", emptyList(), null, 10))
        assertNull("id too long", LiveOut.song("v".repeat(65), "t", emptyList(), null, 10))
        assertTrue("YouTube ids", LiveOut.validId("a-B_9"))
    }

    @Test
    fun aSongOthersCannotPlayGoesAsStopped() {
        val p = (LiveFrames.parse(LiveOut.play(null, 5_000, true, emptyList())) as LiveFrame.Play).play
        assertNull("no song", p.song)
        assertFalse("not playing", p.playing)
    }

    @Test
    fun thePlaybackFitsInOneFrame() {
        val big = LiveOut.song("vid", "Judul lagu yang cukup panjang", listOf("Penyanyi satu", "Penyanyi dua"), "https://lh3.googleusercontent.com/" + "a".repeat(300), 240)!!
        val bad = big.copy(id = "local:1")
        val frame = LiveOut.play(big, 12_000, true, listOf(bad) + List(40) { big.copy(id = "v$it") })
        assertTrue("fits in 8 KB", frame.toByteArray().size <= LiveOut.MAX_BYTES)
        val play = (LiveFrames.parse(frame) as LiveFrame.Play).play
        assertTrue("queue cut to fit, at most 20", play.queue.size in 1..20)
        assertTrue("no phone songs in the queue", play.queue.none { it.id.startsWith("local:") })
        assertEquals("position", 12_000L, play.pos)
        assertTrue("rejoin by id", LiveOut.roomRejoin("r_1", "a1").contains("\"id\":\"r_1\""))
    }
}
