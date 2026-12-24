package com.auvalys.music.feature.live

import com.auvalys.music.R
import com.auvalys.music.core.seal.SealTestVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The room parts of Dengar Bersama 2 (DENGAR-BERSAMA-2.md 2.4, 2.5, 3.2): the drift rule (speed nudge, seek), what the
 * controller sends, the queue rows, the "Usulan" frames and the one code box.
 */
class LiveRoomTest {
    @get:Rule val vault = SealTestVault.rule()

    private fun nudge(step: LiveDrift.Step): Float {
        assertTrue("a nudge, got $step", step is LiveDrift.Step.Nudge)
        return (step as LiveDrift.Step.Nudge).rate
    }

    @Test
    fun underFortyMillisecondsNothingHappens() {
        assertEquals("in step", LiveDrift.Step.Normal, LiveDrift.step(0, nudging = false, canSeek = true))
        assertEquals("39 ms ahead", LiveDrift.Step.Normal, LiveDrift.step(39, nudging = false, canSeek = true))
        assertEquals("39 ms behind", LiveDrift.Step.Normal, LiveDrift.step(-39, nudging = false, canSeek = true))
    }

    @Test
    fun fortyToSevenHundredIsNudgedWithTheSpeed() {
        val ahead = nudge(LiveDrift.step(40, nudging = false, canSeek = true))
        assertTrue("ahead: slower ($ahead)", ahead < 1f)
        val behind = nudge(LiveDrift.step(-40, nudging = false, canSeek = true))
        assertTrue("behind: faster ($behind)", behind > 1f)
        assertEquals("100 ms behind: the full 3 %", 1.03f, nudge(LiveDrift.step(-100, false, true)), 0.0001f)
        assertEquals("700 ms ahead: still a nudge, never more than 3 %", 0.97f, nudge(LiveDrift.step(700, false, true)), 0.0001f)
        assertEquals("50 ms: a smaller nudge (1.5 %)", 0.985f, nudge(LiveDrift.step(50, false, true)), 0.0001f)
        for (d in listOf(-700L, -350L, -120L, -41L, 41L, 75L, 260L, 699L)) {
            val r = nudge(LiveDrift.step(d, false, true))
            assertTrue("$d ms: within 0.97..1.03 ($r)", r in 0.9699f..1.0301f)
        }
    }

    @Test
    fun aNudgeGoesOnUntilWithinTwentyMilliseconds() {
        val small = nudge(LiveDrift.step(30, nudging = true, canSeek = true))
        assertEquals("30 ms while nudging: still on (1 %)", 0.99f, small, 0.0001f)
        assertEquals("21 ms while nudging: still on", 1f + LiveDrift.MIN_NUDGE, nudge(LiveDrift.step(-21, true, true)), 0.0001f)
        assertEquals("20 ms: done", LiveDrift.Step.Normal, LiveDrift.step(20, nudging = true, canSeek = true))
        assertEquals("30 ms without a nudge running: nothing starts", LiveDrift.Step.Normal, LiveDrift.step(30, nudging = false, canSeek = true))
    }

    @Test
    fun aboveSevenHundredItSeeks() {
        assertEquals("701 ms behind", LiveDrift.Step.Seek, LiveDrift.step(-701, false, true))
        assertEquals("3 s ahead", LiveDrift.Step.Seek, LiveDrift.step(3_000, true, true))
        // right after a seek the stream may still load: the full nudge meanwhile, no second seek
        assertEquals("just seeked", 1.03f, nudge(LiveDrift.step(-2_000, false, canSeek = false)), 0.0001f)
    }

    @Test
    fun catchingUpShowsOnlyWhenReallyBehind() {
        assertFalse("a short rebuffer", LiveDrift.catchingUp(bufferingMs = 300, driftMs = null))
        assertTrue("buffering a while", LiveDrift.catchingUp(bufferingMs = 700, driftMs = null))
        assertFalse("nudged along", LiveDrift.catchingUp(0, -300))
        assertFalse("ahead does not show", LiveDrift.catchingUp(0, 2_000))
        assertTrue("far behind", LiveDrift.catchingUp(0, -900))
    }

    @Test
    fun theSeekLeadIsLearned() {
        assertEquals("halfway", 650L, LiveDrift.nextLead(300, 1_000))
        assertEquals("never negative", 150L, LiveDrift.nextLead(300, -50))
        assertEquals("at most 2 s", LiveDrift.MAX_LEAD_MS, LiveDrift.nextLead(2_000, 60_000))
    }

    @Test
    fun theControllerSendsItsPositionHalfTheRoundTripAhead() {
        assertEquals("playing", 10_040L, LiveHostRules.sentPosition(10_000, playing = true, rttMs = 80))
        assertEquals("paused: as it is", 10_000L, LiveHostRules.sentPosition(10_000, playing = false, rttMs = 80))
        assertEquals("not measured yet", 10_000L, LiveHostRules.sentPosition(10_000, true, null))
        assertEquals("a slow link is capped", 10_500L, LiveHostRules.sentPosition(10_000, true, 5_000))
        assertEquals("never below 0", 0L, LiveHostRules.sentPosition(-5, false, null))
    }

    @Test
    fun aSongLoadingAtItsStartIsNotPlayingYet() {
        assertTrue("playing", LiveHostRules.roomPlaying(playWhenReady = true, isPlaying = true, buffering = false, posMs = 0))
        assertFalse("a new song loads: everyone waits for it", LiveHostRules.roomPlaying(true, false, buffering = true, posMs = 200))
        assertTrue("a stall later in the song: the listeners go on", LiveHostRules.roomPlaying(true, false, buffering = true, posMs = 60_000))
        assertFalse("paused", LiveHostRules.roomPlaying(false, false, buffering = false, posMs = 60_000))
        assertFalse("paused while it loads", LiveHostRules.roomPlaying(false, false, buffering = true, posMs = 60_000))
    }

    @Test
    fun theQueueRowsAreTheNextSongsInPlayOrder() {
        val ids = listOf("a", "local:1", "b", "c", "b", "d")
        val rows = LiveQueueRows.of(ids, order = listOf(0, 1, 2, 3, 4, 5), current = 0)
        assertEquals("after the playing one, phone files left out", listOf("b", "c", "b", "d"), rows.map { it.id })
        assertEquals("queue indices", listOf(2, 3, 4, 5), rows.map { it.index })
        assertEquals("play positions", listOf(2, 3, 4, 5), rows.map { it.position })
        assertEquals("the same song twice has two keys", listOf("b#0", "c#0", "b#1", "d#0"), rows.map { it.key })
        val shuffled = LiveQueueRows.of(ids, order = listOf(3, 0, 5, 2), current = 0)
        assertEquals("shuffled: the play order", listOf(5, 2), shuffled.map { it.index })
        assertEquals("positions in the shuffled order", listOf(2, 3), shuffled.map { it.position })
        assertEquals("at most max", 2, LiveQueueRows.of(ids, listOf(0, 1, 2, 3, 4, 5), 0, max = 2).size)
        assertTrue("current not in the order", LiveQueueRows.of(ids, listOf(1, 2), 0).isEmpty())
    }

    @Test
    fun theSuggestionListIsReadItemByItem() {
        val f =
            LiveRoomFrames.parse(
                """{"t":"room.suggestions","items":[{"id":"s_1","song":{"id":"v1","title":"Satu"},"by":{"id":"u_2","username":"dapz","name":"Dapz","avatar":"https://srv.auvalys.id/v1/avatars/u_2.jpg?v=3"},"at":9},{"id":"s_2"},{"id":"s_3","song":{"id":"v3","title":"Tiga"}}]}""",
            )
        assertTrue("a list frame", f is LiveSuggestionsFrame)
        val items = (f as LiveSuggestionsFrame).items
        assertEquals("the broken item is dropped", listOf("s_1", "s_3"), items.map { it.id })
        assertEquals("who", "dapz", items[0].by.username)
        assertEquals("their photo", "https://srv.auvalys.id/v1/avatars/u_2.jpg?v=3", items[0].by.avatar)
        assertFalse("a server item", items[0].local)
        val result = LiveRoomFrames.parse("""{"t":"room.suggestion.result","id":"s_1","accepted":true}""")
        assertTrue("result", result is LiveSuggestionResultFrame && result.id == "s_1" && result.accepted)
        assertNull("broken result", LiveRoomFrames.parse("""{"t":"room.suggestion.result","id":"s_1","accepted":"yes"}"""))
        assertNull("other frames are left to LiveFrames", LiveRoomFrames.parse("""{"t":"chat.msg","ch":"global","msg":{"id":"m"}}"""))
        assertNull("the old single suggestion too", LiveRoomFrames.parse("""{"t":"room.suggestion","song":{"id":"v"},"by":"u"}"""))
        assertTrue("and LiveFrames still reads it", LiveFrames.parse("""{"t":"room.suggestion","song":{"id":"v"},"by":"u"}""") is LiveFrame.Suggestion)
        assertNull("junk", LiveRoomFrames.parse("room.suggestions {"))
    }

    @Test
    fun theRoomStateCarriesTheListOnlyFromANewServer() {
        val withList = LiveFrames.parse("""{"t":"room.state","room":{"id":"r_1","host":"u_1","members":[{"id":"u_1","avatar":"https://x/a.jpg"}],"suggestions":[{"id":"s_1","song":{"id":"v1"}},{"broken":1}]}}""")
        val room = (withList as LiveFrame.RoomState).room
        assertEquals("the list", listOf("s_1"), LiveRoomFrames.suggestions(room.suggestions)?.map { it.id })
        assertEquals("member photo", "https://x/a.jpg", room.members.single().avatar)
        val old = (LiveFrames.parse("""{"t":"room.state","room":{"id":"r_1","host":"u_1"}}""") as LiveFrame.RoomState).room
        assertNull("server 0.4.0: no list", LiveRoomFrames.suggestions(old.suggestions))
        assertNull("no photo", (LiveFrames.parse("""{"t":"room.state","room":{"id":"r_1","members":[{"id":"u_1"}]}}""") as LiveFrame.RoomState).room.members.single().avatar)
    }

    @Test
    fun decidingASuggestionIsOneFrame() {
        assertEquals("""{"t":"room.suggestion.done","id":"s_1","accepted":false,"n":"a7"}""", LiveRoomFrames.done("s_1", accepted = false, n = "a7"))
        val local = LiveSuggestion(LiveRoomFrames.LOCAL_PREFIX + "1", LiveSong("v1"))
        assertTrue("a suggestion of an old server stays on the phone", local.local)
    }

    @Test
    fun membersSeeOnlyTheirOwnSuggestions() {
        val mine = LiveSuggestion("s_1", LiveSong("v1"), LiveSuggestionBy(id = "u_me"))
        val theirs = LiveSuggestion("s_2", LiveSong("v2"), LiveSuggestionBy(id = "u_2"))
        assertEquals("the host sees all", 2, usulanFor(listOf(mine, theirs), decide = true, meId = "u_host").size)
        assertEquals("a member sees their own", listOf("s_1"), usulanFor(listOf(mine, theirs), decide = false, meId = "u_me").map { it.id })
        assertTrue("no identity: nothing", usulanFor(listOf(mine), decide = false, meId = null).isEmpty())
    }

    @Test
    fun onlyTheNewRoomsStateAnswersAJoin() {
        val current = LiveRoomInfo(id = "r_old", code = "AAAA2222")
        val other = LiveRoomInfo(id = "r_new", code = "K7P2QX9M")
        assertFalse("a settings change of the current room is not the answer", LiveEnter.answersJoin("r_old", "K7P2QX9M", current))
        assertTrue("the new room", LiveEnter.answersJoin("r_old", "K7P2QX9M", other))
        assertTrue("not in a room: any room state", LiveEnter.answersJoin(null, "K7P2QX9M", other))
        assertTrue("the same room by its new code (coming back)", LiveEnter.answersJoin("r_old", "AAAA2222", current))
        assertFalse("create: not the current room", LiveEnter.answersCreate("r_old", current))
        assertTrue("create: the new room", LiveEnter.answersCreate("r_old", other))
    }

    @Test
    fun aSuggestionErrorSaysWhatHappened() {
        assertEquals("host turned them off", R.string.live_err_suggest_off, LiveMessages.suggest("forbidden"))
        assertEquals("30 waiting", R.string.live_usulan_full, LiveMessages.suggest("full"))
        assertEquals("too fast", R.string.live_err_slow, LiveMessages.suggest("slow_mode"))
    }

    @Test
    fun everyCodeBoxReadsBothKindsOfCode() {
        assertEquals("room link", JoinCodes.Typed("K7P2QX9M", JoinCodes.Kind.ROOM), JoinCodes.read("https://srv.auvalys.id/r/k7p2qx9m"))
        assertEquals("app room link", JoinCodes.Typed("K7P2QX9M", JoinCodes.Kind.ROOM), JoinCodes.read("auvalys://room/K7P2QX9M"))
        assertEquals("Titik Temu link", JoinCodes.Typed("K7P2QX9M", JoinCodes.Kind.TEMU), JoinCodes.read("https://srv.auvalys.id/t/K7P2QX9M"))
        assertEquals("bare code, lower case, dash and space", JoinCodes.Typed("K7P2QX9M", null), JoinCodes.read(" k7p2-qx9m "))
        assertEquals("pasted invite text", JoinCodes.Typed("K7P2QX9M", JoinCodes.Kind.ROOM), JoinCodes.read("Dengar bersama aku di Auvalys: https://srv.auvalys.id/r/K7P2QX9M"))
        assertEquals("pasted Titik Temu text", JoinCodes.Typed("K7P2QX9M", JoinCodes.Kind.TEMU), JoinCodes.read("Gabung ke Titik Temu aku: https://srv.auvalys.id/t/K7P2QX9M"))
        assertNull("too short", JoinCodes.read("K7P2"))
        assertNull("letters outside the alphabet", JoinCodes.read("K7P2QX9O"))
        assertNull("empty", JoinCodes.read("  "))
    }

    @Test
    fun theCodeAnswerOfTheServerIsRead() {
        val room = JoinCodes.answer("K7P2QX9M", """{"kind":"room","name":"Ruang Rizal","members":4}""")
        assertEquals("room", JoinCodes.Resolved.Room("K7P2QX9M", "Ruang Rizal", 4), room)
        assertEquals("temu", JoinCodes.Resolved.Temu("K7P2QX9M"), JoinCodes.answer("K7P2QX9M", """{"kind":"temu","name":"Rizal"}"""))
        assertNull("another kind", JoinCodes.answer("K7P2QX9M", """{"kind":"party"}"""))
        assertNull("not JSON", JoinCodes.answer("K7P2QX9M", "<html>"))
        assertNotNull("no name", JoinCodes.answer("K7P2QX9M", """{"kind":"room"}"""))
    }
}
