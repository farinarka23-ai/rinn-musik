package com.auvalys.music.feature.temu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The server's objects (TITIK-TEMU.md section 3): unknown fields ignored, broken parts dropped, never a crash. */
class TemuJsonTest {
    private val temu =
        """
        {"id":"t_3kXabc","code":"K7P2QX9M","createdAt":1764400000000,"createdBy":"u_a","extra":{"x":1},
         "members":[
           {"id":"u_b","name":"Dapz","joinedAt":1764400100000,"tasteAt":null},
           {"id":"u_a","name":"Rizal","joinedAt":1764400000000,"tasteAt":1764400500000,"future":true}
         ]}
        """.trimIndent()

    @Test
    fun aTemuIsReadAndUnknownFieldsAreIgnored() {
        val t = TemuJson.info(temu)
        assertNotNull("parsed", t)
        t!!
        assertEquals("id", "t_3kXabc", t.id)
        assertEquals("code", "K7P2QX9M", t.code)
        assertEquals("members", 2, t.members.size)
        assertNull("no taste yet", t.members.first { it.id == "u_b" }.tasteAt)
        assertEquals("taste time", 1764400500000L, t.members.first { it.id == "u_a" }.tasteAt)
    }

    @Test
    fun membersCarryTheirPhoto() {
        val body =
            """
            {"id":"t_3kXabc","code":"K7P2QX9M","members":[
               {"id":"u_a","name":"Rizal","joinedAt":1,"tasteAt":5,"avatar":"https://srv.auvalys.id/v1/avatars/u_a.jpg?v=3"},
               {"id":"u_b","name":"Dapz","joinedAt":2,"tasteAt":null,"avatar":null}],
             "tastes":{}}
            """.trimIndent()
        val t = TemuJson.info(body)!!
        assertEquals("photo link", "https://srv.auvalys.id/v1/avatars/u_a.jpg?v=3", t.members.first { it.id == "u_a" }.avatar)
        assertNull("no photo", t.members.first { it.id == "u_b" }.avatar)
        val f = TemuJson.full(body)!!
        assertEquals("full keeps the photo", "https://srv.auvalys.id/v1/avatars/u_a.jpg?v=3", f.info.ordered.first().avatar)
        val list = TemuJson.list("""{"temu":[$body]}""")!!
        assertEquals("list keeps the photo", t, list.single())
        assertEquals("cache round trip", list, TemuJson.list(TemuJson.writeList(list)))
    }

    @Test
    fun cachedFilesWithoutPhotosStillRead() {
        // list.json and t_<id>.json as the app wrote them before members had photos
        val old = """{"temu":[{"id":"t_1","code":"K7P2QX9M","createdAt":1,"createdBy":"u_a","members":[{"id":"u_a","name":"Rizal","joinedAt":1,"tasteAt":5}]}]}"""
        val list = TemuJson.list(old)
        assertNotNull("old list", list)
        assertEquals("member kept", "Rizal", list!!.single().members.single().name)
        assertNull("no photo", list.single().members.single().avatar)
        val full = TemuJson.full("""{"id":"t_1","members":[{"id":"u_a","name":"Rizal","joinedAt":1,"tasteAt":null}],"tastes":{}}""")
        assertNotNull("old full", full)
        assertNull("no photo in full", full!!.info.members.single().avatar)
        assertFalse("no photo, no field written", TemuJson.writeList(list).contains("avatar"))
    }

    @Test
    fun aPhotoDoesNotChangeTheTasteKey() {
        val a = TemuJson.info(temu)!!
        val b = a.copy(members = a.members.map { it.copy(avatar = "https://srv.auvalys.id/v1/avatars/${it.id}.jpg?v=1") })
        assertEquals("match stays valid", TemuJson.tasteKey(a), TemuJson.tasteKey(b))
        assertNotEquals("but the info differs (list cards redraw)", a, b)
    }

    @Test
    fun membersAreOrderedByJoinTime() {
        val t = TemuJson.info(temu)!!
        assertEquals("creator first", listOf("u_a", "u_b"), t.ordered.map { it.id })
    }

    @Test
    fun theListIsReadNewestFirstAsSent() {
        val list = TemuJson.list("""{"temu":[$temu,{"id":"t_2","members":[]}],"more":0}""")
        assertNotNull("parsed", list)
        assertEquals("two", listOf("t_3kXabc", "t_2"), list!!.map { it.id })
        assertEquals("round trip", list, TemuJson.list(TemuJson.writeList(list)))
        assertEquals("empty list", emptyList<TemuInfo>(), TemuJson.list("""{"temu":[]}"""))
    }

    @Test
    fun brokenAnswersGiveNull() {
        assertNull("not json", TemuJson.info("<html>502</html>"))
        assertNull("empty", TemuJson.info(""))
        assertNull("no id", TemuJson.info("""{"code":"K7P2QX9M"}"""))
        assertNull("list not json", TemuJson.list("oops"))
        assertNull("invite without temu", TemuJson.invite("""{"inviter":"Rizal"}"""))
        assertNull("full not json", TemuJson.full("[1,2]"))
    }

    @Test
    fun theInviteIsRead() {
        val i = TemuJson.invite("""{"temuId":"t_3kXabc","inviter":"Rizal","members":2,"full":false,"new":"x"}""")
        assertNotNull("parsed", i)
        assertEquals("inviter", "Rizal", i!!.inviter)
        assertEquals("members", 2, i.members)
        assertFalse("not full", i.full)
        assertTrue("full", TemuJson.invite("""{"temuId":"t_1","inviter":"A","members":10,"full":true}""")!!.full)
    }

    @Test
    fun theFullTemuKeepsOnlyMembersTastes() {
        val body =
            """
            {"id":"t_3kXabc","code":"K7P2QX9M","members":[
               {"id":"u_a","name":"Rizal","joinedAt":1,"tasteAt":5},
               {"id":"u_b","name":"Dapz","joinedAt":2,"tasteAt":null}],
             "tastes":{
               "u_a":{"v":1,"at":5,"songs":[{"id":"abc","t":"Kartonyono Medot Janji","a":["Denny Caknan"],"d":245,"w":1000,"l":"jv"}],
                      "artists":[{"n":"Denny Caknan","w":1000,"nb":[{"n":"Happy Asmara","w":72}]}],"langs":{"jv":1.0}},
               "u_x":{"v":1,"at":5,"songs":[]},
               "u_b":"broken"}}
            """.trimIndent()
        val f = TemuJson.full(body)
        assertNotNull("parsed", f)
        f!!
        assertEquals("only the member with a readable taste", setOf("u_a"), f.tastes.keys)
        assertEquals("song", "Kartonyono Medot Janji", f.tastes["u_a"]!!.songs.single().t)
        val members = f.members()
        assertEquals("engine members in join order", listOf("u_a", "u_b"), members.map { it.id })
        assertNull("no taste for Dapz", members[1].taste)
    }

    @Test
    fun aFullTemuWithoutTastesHasNone() {
        val f = TemuJson.full("""{"id":"t_1","members":[{"id":"u_a","name":"A"}]}""")
        assertNotNull("parsed", f)
        assertTrue("no tastes", f!!.tastes.isEmpty())
    }

    @Test
    fun membersAreCleaned() {
        val t = TemuJson.info("""{"id":"t_1","members":[{"id":"u_a","name":"  A  "},{"id":"u_a","name":"again"},{"id":"","name":"nobody"}]}""")!!
        assertEquals("one member left", listOf("u_a"), t.members.map { it.id })
        assertEquals("name trimmed", "A", t.members.single().name)
    }

    @Test
    fun theTasteKeyChangesWhenATasteArrives() {
        val a = TemuJson.info(temu)!!
        val b = a.copy(members = a.members.map { if (it.id == "u_b") it.copy(tasteAt = 9L) else it })
        assertNotEquals("key changed", TemuJson.tasteKey(a), TemuJson.tasteKey(b))
        assertEquals("same input, same key", TemuJson.tasteKey(a), TemuJson.tasteKey(a.copy(members = a.members.reversed())))
    }

    @Test
    fun summariesRoundTrip() {
        val m = mapOf("t_1" to TemuSummary("u_a:1", 78), "t_2" to TemuSummary("u_b:0", null))
        assertEquals("round trip", m, TemuJson.summaries(TemuJson.writeSummaries(m)))
        assertTrue("broken file", TemuJson.summaries("{oops").isEmpty())
    }

    @Test
    fun onlySafeIdsNameFiles() {
        assertTrue("server id", TemuJson.safeId("t_3kXabcDEF0123456789xyz"))
        assertFalse("path", TemuJson.safeId("../identity"))
        assertFalse("slash", TemuJson.safeId("t_a/b"))
        assertFalse("dot", TemuJson.safeId("t_a.json"))
        assertFalse("empty", TemuJson.safeId(""))
    }
}
