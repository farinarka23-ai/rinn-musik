package com.auvalys.music.feature.live

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The room's member strip (round b57): how many fit in one row, when "+N" shows (never when everyone fits, also
 * exactly), the order (host, whoever controls the music, then join order), the short names, and who controls the music
 * when everyone may ([ControlWatch]).
 */
class LiveMembersTest {
    private fun member(id: String, joined: Long, name: String = id, username: String? = id) = LiveMember(id, username, name, joined)

    private fun room(members: List<LiveMember>, host: String = "h", all: Boolean = true, id: String = "r1") =
        LiveRoomInfo(id = id, host = host, members = members, control = if (all) LiveRoomInfo.CONTROL_ALL else LiveRoomInfo.CONTROL_HOST)

    private fun play(song: String, by: String?) = LivePlay(song = LiveSong(song, song), playing = true, by = by)

    @Test
    fun capacityIsHowManyPlacesFitInOneRow() {
        // 360 dp screen minus 2 x 14 dp: 332 dp -> six places of 54 dp (the owner's "the screen fits 6")
        assertEquals(6, LiveMemberRules.capacity(332.dp))
        assertEquals(6, LiveMemberRules.capacity(365.dp))
        assertEquals(7, LiveMemberRules.capacity(383.dp))
        assertEquals("exactly six places", 6, LiveMemberRules.capacity(324.dp))
        assertEquals("a hair less: five", 5, LiveMemberRules.capacity(323.9.dp))
        assertEquals("never less than one", 1, LiveMemberRules.capacity(20.dp))
        assertEquals("no width yet", 1, LiveMemberRules.capacity(0.dp))
    }

    @Test
    fun everyoneWhoFitsShowsWithoutSeeAll() {
        assertEquals(LiveMemberRules.Plan(2, 0), LiveMemberRules.plan(2, 6))
        assertEquals("6 places, 6 members: all six, no +N", LiveMemberRules.Plan(6, 0), LiveMemberRules.plan(6, 6))
        assertEquals(LiveMemberRules.Plan(1, 0), LiveMemberRules.plan(1, 6))
        assertEquals("nobody", LiveMemberRules.Plan(0, 0), LiveMemberRules.plan(0, 6))
    }

    @Test
    fun overflowShowsThePlacesMinusOneAndPlusTheRest() {
        assertEquals("7 in 6 places: five and +2", LiveMemberRules.Plan(5, 2), LiveMemberRules.plan(7, 6))
        assertEquals(LiveMemberRules.Plan(5, 15), LiveMemberRules.plan(20, 6))
        assertEquals(LiveMemberRules.Plan(5, 45), LiveMemberRules.plan(50, 6))
        assertEquals(LiveMemberRules.Plan(6, 44), LiveMemberRules.plan(50, 7))
        assertEquals("one place: only +N", LiveMemberRules.Plan(0, 3), LiveMemberRules.plan(3, 1))
        for (cap in 1..8) {
            for (total in 0..50) {
                val p = LiveMemberRules.plan(total, cap)
                val places = p.shown + if (p.more > 0) 1 else 0
                assertTrue("$total in $cap: $p takes more places than there are", places <= cap)
                assertEquals("$total in $cap: everyone counted", total, p.shown + p.more)
                assertTrue("$total in $cap: +1 would hide the one member it stands for", p.more != 1)
            }
        }
    }

    @Test
    fun hostFirstThenWhoControlsThenJoinOrder() {
        val a = member("a", 1)
        val h = member("h", 3)
        val b = member("b", 2)
        val c = member("c", 4)
        val all = listOf(c, a, h, b)
        assertEquals(listOf("h", "a", "b", "c"), LiveMemberRules.order(all, "h", null).map { it.id })
        assertEquals(listOf("h", "c", "a", "b"), LiveMemberRules.order(all, "h", "c").map { it.id })
        assertEquals("the host as controller is still only first once", listOf("h", "a", "b", "c"), LiveMemberRules.order(all, "h", "h").map { it.id })
        assertEquals("a controller who left is ignored", listOf("h", "a", "b", "c"), LiveMemberRules.order(all, "h", "gone").map { it.id })
        assertEquals("no host in the list (between two states)", listOf("a", "b", "c"), LiveMemberRules.order(listOf(c, b, a), "h", null).map { it.id })
        // the same join time: by id, so the order never jumps between states
        val x = member("x", 5)
        val y = member("y", 5)
        assertEquals(listOf("h", "x", "y"), LiveMemberRules.order(listOf(y, x, h), "h", null).map { it.id })
    }

    @Test
    fun shortNamesAreTheFirstWord() {
        assertEquals("Bagas", LiveMemberRules.shortName(member("1", 1, "Bagas Saputra")))
        assertEquals("Dapz.Dev", LiveMemberRules.shortName(member("1", 1, "Dapz.Dev")))
        assertEquals("an initial keeps the next word", "M. Rizky", LiveMemberRules.shortName(member("1", 1, "M. Rizky Pratama")))
        assertEquals("Dr Ani", LiveMemberRules.shortName(member("1", 1, "Dr Ani")))
        assertEquals("a short name alone", "Al", LiveMemberRules.shortName(member("1", 1, "Al")))
        assertEquals("spaces around", "Nadia", LiveMemberRules.shortName(member("1", 1, "  Nadia   Putri ")))
        assertEquals("no name: the username, no @", "dappjuga", LiveMemberRules.shortName(member("1", 1, "", "dappjuga")))
        assertEquals("nothing at all", "", LiveMemberRules.shortName(member("1", 1, " ", null)))
        assertEquals("@dappjuga", LiveMemberRules.fullName(member("1", 1, "", "dappjuga")))
        assertEquals("Bagas Saputra", LiveMemberRules.fullName(member("1", 1, " Bagas Saputra ")))
    }

    @Test
    fun theMemberWhoChangedTheMusicLastControlsIt() {
        val w = ControlWatch()
        val r = room(listOf(member("h", 1), member("b", 2), member("c", 3)))
        assertNull("nothing played yet", w.update(r, null))
        assertNull("the host plays", w.update(r, play("s1", "h")))
        assertEquals("b skipped", "b", w.update(r, play("s2", "b")))
        assertEquals("the host's 10 s resend of the same song keeps b", "b", w.update(r, play("s2", "h")))
        assertEquals("a change of the room's settings keeps b", "b", w.update(r, null))
        assertEquals("c changed it", "c", w.update(r, play("s2", "c")))
        assertNull("the host played another song", w.update(r, play("s3", "h")))
    }

    @Test
    fun onlyTheHostControlsWhenTheRoomSaysSo() {
        val w = ControlWatch()
        val all = room(listOf(member("h", 1), member("b", 2)))
        assertEquals("b", w.update(all, play("s1", "b")))
        assertNull("the host turned 'everyone may control' off", w.update(room(all.members, all = false), null))
        assertNull("a frame of b while only the host controls (an old state)", w.update(room(all.members, all = false), play("s1", "b")))
    }

    @Test
    fun aControllerWhoLeftOrAnotherRoomForgetsIt() {
        val w = ControlWatch()
        val r = room(listOf(member("h", 1), member("b", 2)))
        assertEquals("b", w.update(r, play("s1", "b")))
        assertNull("b left the room", w.update(room(listOf(member("h", 1))), null))
        assertEquals("b", w.update(r, play("s2", "b")))
        assertNull("another room", w.update(room(r.members, id = "r2"), null))
        assertNull("out of rooms", w.update(null, null))
    }
}
