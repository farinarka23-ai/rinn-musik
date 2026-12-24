package com.auvalys.music.feature.profile

import com.auvalys.music.core.seal.SealTestVault
import com.auvalys.music.feature.social.Avatars
import com.auvalys.music.feature.social.SocialAccount
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.feature.social.SocialUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Reading public profiles and photo links (DENGAR-BERSAMA-2.md 2.1, 2.2), and the photo's sizes (3.1). */
class ProfileJsonTest {
    @get:Rule val vault = SealTestVault.rule()

    private val photo = "https://srv.auvalys.id/v1/avatars/u_abc123.jpg?v=3"

    @Test
    fun aFullProfileIsRead() {
        val text =
            """{"user":{"id":"u_abc123","name":"Rizal","username":"rizal","avatar":"$photo","role":"admin","createdAt":1764400000000,"extra":1},
               "stats":{"streak":12,"best":30,"minutesWeek":100,"minutesMonth":420,"minutesTotal":9000,"plays":800,
                 "topSongs":[{"id":"dQw4w9WgXcQ","title":"Lagu","artists":["A","B"],"thumb":"https://i.ytimg.com/x.jpg","dur":212}],
                 "topArtists":[{"name":"A","thumb":"https://lh3.googleusercontent.com/a"},{"name":"B"}],"at":1764400000999}}"""
        val p = ProfileJson.profile(text)!!
        assertEquals("u_abc123", p.user.id)
        assertEquals("rizal", p.user.username)
        assertEquals(photo, p.user.avatar)
        assertTrue(p.user.admin)
        val s = p.stats!!
        assertEquals(12, s.streak)
        assertEquals(420L, s.minutesMonth)
        assertEquals(listOf("A", "B"), s.topSongs.single().artists)
        assertEquals(listOf("A", "B"), s.topArtists.map { it.name })
    }

    @Test
    fun statsNotSharedOrMissingFieldsAreFine() {
        val p = ProfileJson.profile("""{"user":{"id":"u_1","name":"Budi"},"stats":null}""")!!
        assertNull(p.stats)
        assertNull(p.user.username)
        assertNull(p.user.avatar)
        assertFalse(p.user.admin)
        assertEquals(0L, p.user.createdAt)
        // an older answer without "stats" at all
        assertNull(ProfileJson.profile("""{"user":{"id":"u_1"}}""")!!.stats)
    }

    @Test
    fun brokenAnswersAreRefused() {
        assertNull(ProfileJson.profile(null))
        assertNull(ProfileJson.profile(""))
        assertNull(ProfileJson.profile("<html>404</html>"))
        assertNull(ProfileJson.profile("""{"user":{"name":"tanpa id"}}"""))
        assertNull(ProfileJson.profile("""{"stats":{}}"""))
        assertNull(ProfileJson.profile("[]"))
    }

    @Test
    fun statsAreCleanedForShowing() {
        val songs = (1..8).joinToString(",") { """{"id":"s$it","title":"","thumb":"http://x/$it.jpg"}""" }
        val p = ProfileJson.profile("""{"user":{"id":"u_1"},"stats":{"streak":-4,"best":-1,"minutesMonth":-9,"topSongs":[$songs,{"id":""}],"topArtists":[{"name":" "},{"name":"Ok","thumb":"javascript:x"}]}}""")!!
        val s = p.stats!!
        assertEquals(0, s.streak)
        assertEquals(0L, s.minutesMonth)
        assertEquals(5, s.topSongs.size)
        assertEquals("an empty title shows the id", "s1", s.topSongs.first().title)
        assertTrue("no http covers", s.topSongs.all { it.thumb == null })
        assertEquals(listOf(ProfileArtist("Ok", null)), s.topArtists)
    }

    @Test
    fun onlyTheServersPhotoLinksAreKept() {
        assertEquals(photo, Avatars.clean(photo))
        assertEquals("a bare path gets the server", "https://srv.auvalys.id/v1/avatars/u_1.jpg?v=2", Avatars.clean("/v1/avatars/u_1.jpg?v=2"))
        assertNull(Avatars.clean(null))
        assertNull(Avatars.clean(""))
        assertNull("another server", Avatars.clean("https://evil.example/v1/avatars/u_1.jpg"))
        assertNull("a look-alike host", Avatars.clean("https://srv.auvalys.id.evil.example/v1/avatars/u_1.jpg"))
        assertNull("user info in the link", Avatars.clean("https://srv.auvalys.id@evil.example/v1/avatars/u_1.jpg"))
        assertNull("http", Avatars.clean("http://srv.auvalys.id/v1/avatars/u_1.jpg"))
        assertNull("another path", Avatars.clean("https://srv.auvalys.id/v1/backup/u_1"))
        assertNull("walking up", Avatars.clean("https://srv.auvalys.id/v1/avatars/../backup"))
        assertNull("no file", Avatars.clean("https://srv.auvalys.id/v1/avatars/"))
        assertNull("spaces", Avatars.clean("https://srv.auvalys.id/v1/avatars/a b.jpg"))
        assertNull("too long", Avatars.clean("https://srv.auvalys.id/v1/avatars/" + "a".repeat(400)))
        // a profile's photo goes through the same check
        assertNull(ProfileJson.profile("""{"user":{"id":"u_1","avatar":"https://evil.example/x.jpg"}}""")!!.user.avatar)
    }

    @Test
    fun theIdentityKeepsItsPhoto() {
        val user = SocialUser("u_1", "Rizal", "tok", 5L, "rizal", SocialUser.ROLE_USER, photo)
        val back = SocialIdentity.decode(SocialIdentity.encode(user))!!
        assertEquals(photo, back.avatar)
        assertEquals("rizal", back.username)
        // a file of an older build (no photo) still reads
        val old = SocialIdentity.decode("""{"id":"u_1","name":"R","token":"t","createdAt":1,"username":"r","role":"user"}""")!!
        assertNull(old.avatar)
        // a stored link that is not the server's is dropped
        assertNull(SocialIdentity.decode("""{"id":"u_1","name":"R","token":"t","avatar":"https://evil.example/a.jpg"}""")!!.avatar)
        // with() keeps the photo unless it is changed
        assertEquals(photo, user.with(name = "Lain").avatar)
        assertNull(user.with(avatar = null).avatar)
    }

    @Test
    fun aUserTellsWhetherTheServerHasPhotos() {
        val new = """{"id":"u_1","name":"R","username":"r","avatar":null}"""
        val old = """{"id":"u_1","name":"R","username":"r"}"""
        assertTrue(SocialAccount.namesAvatar(new))
        assertFalse(SocialAccount.namesAvatar(old))
        assertFalse(SocialAccount.namesAvatar("not json"))
        assertFalse(SocialAccount.namesAvatar(null))
        assertNull(SocialAccount.parseUser(new)!!.avatar)
        assertEquals(photo, SocialAccount.parseUser("""{"id":"u_1","avatar":"$photo"}""")!!.avatar)
        assertNotNull(SocialAccount.parseUser(old))
    }

    @Test
    fun ids() {
        assertTrue(ProfileJson.safeId("u_AbC-123"))
        assertFalse(ProfileJson.safeId(""))
        assertFalse(ProfileJson.safeId("../me"))
        assertFalse(ProfileJson.safeId("a/b"))
        assertFalse(ProfileJson.safeId("ä"))
        assertFalse(ProfileJson.safeId("a".repeat(65)))
    }

    @Test
    fun photoSizes() {
        assertEquals("12 MP: read at a quarter", 4, AvatarCrop.sampleSize(4000, 3000))
        assertEquals(1, AvatarCrop.sampleSize(1000, 1000))
        assertEquals("the short side counts", 2, AvatarCrop.sampleSize(1024, 4096))
        assertEquals(1, AvatarCrop.sampleSize(300, 200))
        assertEquals(1, AvatarCrop.sampleSize(0, 0))
        // after sampling the short side is still at least 512 px
        for ((w, h) in listOf(4000 to 3000, 6000 to 8000, 1080 to 2400, 513 to 9000)) {
            val s = AvatarCrop.sampleSize(w, h)
            assertTrue("$w x $h / $s", minOf(w, h) / s >= AvatarCrop.SIDE)
        }
        assertEquals(listOf(50, 0, 300), AvatarCrop.square(400, 300).toList())
        assertEquals(listOf(0, 50, 300), AvatarCrop.square(300, 400).toList())
        assertEquals(listOf(0, 0, 77), AvatarCrop.square(77, 77).toList())
        assertEquals(512, AvatarCrop.outSide(1000))
        assertEquals("never made larger", 300, AvatarCrop.outSide(300))
    }

    @Test
    fun editorWorkSize() {
        assertEquals("12 MP: the short side 1024", listOf(1365, 1024), AvatarCrop.workSize(4000, 3000).toList())
        assertEquals(listOf(1024, 1365), AvatarCrop.workSize(3000, 4000).toList())
        assertEquals("a screenshot", listOf(1024, 2276), AvatarCrop.workSize(1080, 2400).toList())
        assertEquals("never made larger", listOf(800, 600), AvatarCrop.workSize(800, 600).toList())
        assertEquals("a panorama: the long side capped", listOf(3072, 768), AvatarCrop.workSize(12000, 3000).toList())
        assertEquals(listOf(1, 3072), AvatarCrop.workSize(10, 40000).toList())
        assertEquals(listOf(0, 0), AvatarCrop.workSize(0, 500).toList())
        for ((w, h) in listOf(4000 to 3000, 6000 to 8000, 1080 to 2400, 1025 to 1025, 50000 to 2000)) {
            val (tw, th) = AvatarCrop.workSize(w, h)
            assertTrue("$w x $h -> $tw x $th", minOf(tw, th) <= AvatarCrop.WORK_SIDE && maxOf(tw, th) <= AvatarCrop.WORK_LONG)
            assertTrue("$w x $h keeps its shape", kotlin.math.abs(tw.toDouble() / th - w.toDouble() / h) < 0.01 * w / h)
            // the old decoder samples down to at least the work size, then scales the rest of the way
            val s = AvatarCrop.sampleSize(w, h, minOf(tw, th))
            assertTrue("$w x $h / $s", minOf(w, h) / s >= minOf(tw, th))
        }
    }

    @Test
    fun lettersAndColours() {
        assertEquals("R", AvatarLetters.initial("rizal"))
        assertEquals("B", AvatarLetters.initial("@budi"))
        assertEquals("É", AvatarLetters.initial("  élan"))
        assertEquals("7", AvatarLetters.initial("_7even"))
        assertEquals("?", AvatarLetters.initial("  "))
        assertEquals("?", AvatarLetters.initial("🎵"))
        val i = AvatarLetters.colorIndex("u_1", 10)
        assertTrue(i in 0 until 10)
        assertEquals("the same person, the same colour", i, AvatarLetters.colorIndex("u_1", 10))
        assertEquals(0, AvatarLetters.colorIndex("x", 0))
        assertEquals(96, AvatarLetters.requestPx(40))
        assertEquals(192, AvatarLetters.requestPx(150))
        assertEquals(320, AvatarLetters.requestPx(264))
        assertEquals(512, AvatarLetters.requestPx(900))
    }
}
