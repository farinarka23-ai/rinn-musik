package com.auvalys.music.feature.playlists

import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.seal.SealTestVault
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Shared playlists on the wire (contract b56 3.3): the snapshot the app uploads and the answers it reads. */
class PlaylistShareJsonTest {
    @get:Rule val vault = SealTestVault.rule()

    private fun song(id: String, title: String = "Lagu $id", artists: String = "Penyanyi", thumb: String? = "https://lh3.googleusercontent.com/$id=w544-h544", dur: Int? = 200, uploaded: Boolean = false) =
        SongEntity(id = id, title = title, artistNames = artists, thumbnailUrl = thumb, durationSec = dur, uploaded = uploaded)

    private fun ids(n: Int, from: Int = 0) = (from until from + n).map { "id_" + it.toString().padStart(8, '0') }

    private fun parse(body: String): JsonObject = Json.parseToJsonElement(body).jsonObject

    // ---- the key of a playlist

    @Test
    fun theKeyOfALocalPlaylistIsItsUuid() {
        assertEquals("1b4e28ba-2fa1-11d2-883f-0016d3cca427", PlaylistShareJson.keyOf("local:1b4e28ba-2fa1-11d2-883f-0016d3cca427"))
        assertEquals("an id that is already a key stays", "PLabc_-1", PlaylistShareJson.keyOf("PLabc_-1"))
    }

    @Test
    fun anOddIdGetsAStableHashedKey() {
        val k = PlaylistShareJson.keyOf("auto:weekly/ä")
        assertTrue(k, Regex("^h[0-9a-f]{40}$").matches(k))
        assertEquals("the same id, the same key", k, PlaylistShareJson.keyOf("auto:weekly/ä"))
        assertFalse("another id, another key", k == PlaylistShareJson.keyOf("auto:monthly/ä"))
        assertTrue("a 70-character id is hashed", PlaylistShareJson.keyOf("x".repeat(70)).startsWith("h"))
    }

    // ---- the plan and the snapshot

    @Test
    fun phoneSongsAndOwnUploadsAreLeftOutAndCounted() {
        val songs = listOf(song("aaaaaaaaaaa"), song("local:42"), song("bbbbbbbbbbb", uploaded = true), song("ccccccccccc"))
        val plan = PlaylistShareJson.plan(songs)
        assertEquals(listOf("aaaaaaaaaaa", "ccccccccccc"), plan.songs.map { it.id })
        assertEquals(2, plan.skipped)
        assertEquals(0, plan.capped)
    }

    @Test
    fun aSongTwiceGoesOnceAndTheOrderStays() {
        val plan = PlaylistShareJson.plan(listOf(song("ccccccccccc"), song("aaaaaaaaaaa"), song("ccccccccccc")))
        assertEquals(listOf("ccccccccccc", "aaaaaaaaaaa"), plan.songs.map { it.id })
        assertEquals("a repeat is not a skipped song", 0, plan.skipped)
    }

    @Test
    fun atMost500SongsGo() {
        val plan = PlaylistShareJson.plan(ids(620).map { song(it) })
        assertEquals(500, plan.songs.size)
        assertEquals(120, plan.capped)
        assertEquals("the first 500", ids(500), plan.songs.map { it.id })
        val snap = PlaylistShareJson.snapshot("key", "Banyak", plan)!!
        assertEquals(500, snap.sent)
        assertEquals(500, parse(snap.body)["songs"]!!.jsonArray.size)
    }

    @Test
    fun theSnapshotIsTheContractBody() {
        val plan = PlaylistShareJson.plan(listOf(song("aaaaaaaaaaa", title = "  Pagi  ", artists = "Hindia, Kunto Aji, Nadin Amizah, Sal Priadi", dur = 245), song("bbbbbbbbbbb", thumb = "http://insecure/x.jpg", dur = 0)))
        val snap = PlaylistShareJson.snapshot("k-1", "  Lagu   untuk\npagi ", plan)!!
        val o = parse(snap.body)
        assertEquals("k-1", o["key"]!!.jsonPrimitive.content)
        assertEquals("one line, trimmed", "Lagu untuk pagi", o["title"]!!.jsonPrimitive.content)
        val songs = o["songs"]!!.jsonArray
        val first = songs[0].jsonObject
        assertEquals("aaaaaaaaaaa", first["id"]!!.jsonPrimitive.content)
        assertEquals("Pagi", first["title"]!!.jsonPrimitive.content)
        assertEquals("at most three artists", listOf("Hindia", "Kunto Aji", "Nadin Amizah"), first["artists"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(245, first["dur"]!!.jsonPrimitive.content.toInt())
        val second = songs[1].jsonObject
        assertEquals("only https covers", JsonNull, second["thumb"])
        assertEquals("a length of 0 is none", JsonNull, second["dur"])
    }

    @Test
    fun anEmptyTitleAndALongTitleAreFixed() {
        assertEquals("Playlist", PlaylistShareJson.cleanTitle("   "))
        assertEquals(80, PlaylistShareJson.cleanTitle("a".repeat(120)).length)
    }

    @Test
    fun noShareableSongNoSnapshot() {
        assertNull(PlaylistShareJson.snapshot("k", "t", PlaylistShareJson.plan(listOf(song("local:1"), song("local:2")))))
        assertNull(PlaylistShareJson.snapshot("k", "t", PlaylistShareJson.plan(emptyList())))
    }

    @Test
    fun aHugeBodyDropsCoversThenSongsUntilItFits() {
        val longThumb = "https://lh3.googleusercontent.com/" + "x".repeat(460)
        val plan = PlaylistShareJson.plan(ids(500).map { song(it, title = "t".repeat(200), artists = List(3) { "a".repeat(100) }.joinToString(", "), thumb = longThumb) })
        val snap = PlaylistShareJson.snapshot("k", "t", plan)!!
        assertTrue("fits under the limit", snap.body.toByteArray().size <= PlaylistShareJson.MAX_BODY_BYTES)
        val songs = parse(snap.body)["songs"]!!.jsonArray
        assertEquals(snap.sent, songs.size)
        assertTrue("the first covers stay", songs[0].jsonObject["thumb"] is JsonPrimitive && songs[0].jsonObject["thumb"] != JsonNull)
        assertEquals("later covers go", JsonNull, songs[10].jsonObject["thumb"])
    }

    // ---- reading the shared playlist

    @Test
    fun aFullAnswerIsRead() {
        val body =
            """{"code":"K7P2QX9M","title":"Pagi","owner":{"id":"u_1","name":"Dapz","username":"dapz.dev","avatar":"/v1/avatars/u_1.jpg?v=3"},
               "songs":[{"id":"aaaaaaaaaaa","title":"Satu","artists":["A","B"],"thumb":"https://i.ytimg.com/vi/a/hq.jpg","dur":200},
                        {"id":"bbbbbbbbbbb","title":"Dua","artists":[],"thumb":null,"dur":null}],
               "updated":1764547200000,"count":2,"dur":200,"extra":"ignored"}"""
        val p = PlaylistShareJson.shared(body)!!
        assertEquals("K7P2QX9M", p.code)
        assertEquals("Pagi", p.title)
        val owner = p.owner!!
        assertEquals("Dapz", owner.name)
        assertEquals("dapz.dev", owner.username)
        assertEquals("a bare photo path gets the server", "https://srv.auvalys.id/v1/avatars/u_1.jpg?v=3", owner.avatar)
        assertEquals(2, p.songs.size)
        assertEquals(listOf("A", "B"), p.songs[0].artists)
        assertNull(p.songs[1].thumb)
        assertNull(p.songs[1].dur)
        assertEquals(1764547200000L, p.updated)
        assertEquals(2, p.count)
        assertEquals(200L, p.dur)
    }

    @Test
    fun missingAndNullFieldsGetDefaults() {
        val p = PlaylistShareJson.shared("""{"code":"K7P2QX9M","title":null,"owner":null,"songs":null}""")!!
        assertEquals("Playlist", p.title)
        assertNull(p.owner)
        assertTrue(p.songs.isEmpty())
        assertEquals(0, p.count)
        assertEquals(0L, p.dur)
        assertEquals(0L, p.updated)
        val q = PlaylistShareJson.shared("""{"code":"K7P2QX9M","count":7,"dur":1800}""")!!
        assertEquals("the server's figures without songs", 7, q.count)
        assertEquals(1800L, q.dur)
    }

    @Test
    fun badSongsAreDroppedAndWrongTypesCountAsMissing() {
        val body =
            """{"code":"K7P2QX9M","title":"T","songs":[
                 {"id":"local:5","title":"phone"},
                 {"title":"no id"},
                 "not an object",
                 {"id":"aaaaaaaaaaa","title":"","artists":"Solo","thumb":"javascript:alert(1)","dur":"long"},
                 {"id":"aaaaaaaaaaa","title":"again"},
                 {"id":"bbbbbbbbbbb","title":"B","artists":[1,null,"Ok"],"dur":99999}
               ],"count":"many","updated":"soon"}"""
        val p = PlaylistShareJson.shared(body)!!
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), p.songs.map { it.id })
        val a = p.songs[0]
        assertEquals("an empty title becomes the id", "aaaaaaaaaaa", a.title)
        assertEquals("a single artist string", listOf("Solo"), a.artists)
        assertNull("not https", a.thumb)
        assertNull("not a number", a.dur)
        assertEquals("only string artists", listOf("Ok"), p.songs[1].artists)
        assertNull("longer than a day", p.songs[1].dur)
        assertEquals("the songs shown count", 2, p.count)
        assertEquals(0L, p.updated)
    }

    @Test
    fun anOwnerPhotoOfAnotherHostIsNotLoaded() {
        val p = PlaylistShareJson.shared("""{"code":"K7P2QX9M","owner":{"id":"u","name":"N","avatar":"https://evil.example/a.jpg"}}""")!!
        assertNull(p.owner!!.avatar)
        val nameless = PlaylistShareJson.shared("""{"code":"K7P2QX9M","owner":{"id":"u","username":"@budi"}}""")!!
        assertEquals("the username when there is no name", "budi", nameless.owner!!.name)
    }

    @Test
    fun notAPlaylistIsNull() {
        assertNull(PlaylistShareJson.shared(null))
        assertNull(PlaylistShareJson.shared(""))
        assertNull(PlaylistShareJson.shared("ok"))
        assertNull(PlaylistShareJson.shared("[]"))
        assertNull("no code", PlaylistShareJson.shared("""{"title":"x","songs":[]}"""))
        assertNull(PlaylistShareJson.shared("""{"error":"not_found","message":"no such endpoint"}"""))
    }

    // ---- the other answers

    @Test
    fun theUploadAnswerIsRead() {
        val u = PlaylistShareJson.uploaded("""{"code":"K7P2QX9M","url":"https://srv.auvalys.id/p/K7P2QX9M","updated":1764547200000}""")!!
        assertEquals("K7P2QX9M", u.code)
        assertEquals(1764547200000L, u.updated)
        assertNull("no code", PlaylistShareJson.uploaded("""{"url":"x"}"""))
        assertNull("a code with other signs", PlaylistShareJson.uploaded("""{"code":"../x"}"""))
        assertEquals("no time", 0L, PlaylistShareJson.uploaded("""{"code":"K7P2QX9M"}""")!!.updated)
    }

    @Test
    fun theOwnListIsReadBareOrWrapped() {
        val bare = PlaylistShareJson.mine("""[{"key":"k1","code":"K7P2QX9M","title":"A","count":3,"updated":5},{"key":"bad key!","code":"X"},{"key":"k2"},{"key":"k1","code":"ZZZZZZZZ"}]""")!!
        assertEquals("invalid keys, no code and repeats dropped", listOf("k1"), bare.map { it.key })
        assertEquals(MyShared("k1", "K7P2QX9M", "A", 3, 5), bare[0])
        assertEquals(1, PlaylistShareJson.mine("""{"playlists":[{"key":"k1","code":"K7P2QX9M"}]}""")!!.size)
        assertTrue(PlaylistShareJson.mine("[]")!!.isEmpty())
        assertNull(PlaylistShareJson.mine("""{"error":"not_found"}"""))
        assertNull(PlaylistShareJson.mine("ok"))
    }

    @Test
    fun theFeaturesOfHealthz() {
        assertEquals(setOf("chat_edit", "playlist_share", "og_image"), PlaylistShareJson.features("""{"status":"ok","features":["chat_edit","playlist_share","og_image"]}"""))
        assertTrue("0.6.2 answers a plain ok", PlaylistShareJson.features("ok").isEmpty())
        assertTrue(PlaylistShareJson.features("""{"features":null}""").isEmpty())
        assertTrue(PlaylistShareJson.features(null).isEmpty())
    }

    @Test
    fun aSavedCopyGetsAFreeName() {
        assertEquals("Pagi", PlaylistShareJson.freeName("Pagi", listOf("Malam")))
        assertEquals("Pagi (2)", PlaylistShareJson.freeName("Pagi", listOf("pagi", "Malam")))
        assertEquals("Pagi (4)", PlaylistShareJson.freeName("Pagi", listOf("Pagi", "Pagi (2)", "Pagi (3)")))
        assertEquals("Playlist", PlaylistShareJson.freeName("  ", emptyList()))
    }

    @Test
    fun aSharedSongBecomesATrack() {
        val t = SharedSong("aaaaaaaaaaa", "Satu", listOf("A", "B"), "https://i.ytimg.com/x.jpg", 200).toTrack()
        assertEquals("aaaaaaaaaaa", t.videoId)
        assertEquals("A, B", t.artistNames)
        assertEquals(200, t.durationSec)
        assertNotNull(t.thumbnails.firstOrNull())
        assertTrue(SharedSong("bbbbbbbbbbb", "Dua", emptyList(), null, null).toTrack().thumbnails.isEmpty())
    }
}
