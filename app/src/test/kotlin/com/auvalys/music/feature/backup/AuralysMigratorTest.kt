package com.auvalys.music.feature.backup

import com.auvalys.engine.lyrics.LrcFormat
import com.auvalys.engine.lyrics.SourceNames
import com.auvalys.engine.lyrics.SyncKind
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.LyricsEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistSongEntity
import com.auvalys.music.core.db.SearchQueryEntity
import com.auvalys.music.core.db.SongEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** A whole move from the fake old databases into an in-memory Auvalys. */
class AuralysMigratorTest {
    private val now = T0 + 24 * 60 * MIN
    private val all = MigrateGroup.entries.toSet()
    private var ids = 0

    private fun env() = MigrateEnv(now, { Math.floorDiv(it, 86_400_000L) }, { "local:test-" + ids++ }, "Tanpa nama")

    private fun run(
        target: FakeTarget,
        groups: Set<MigrateGroup> = all,
        fixture: String = "v38",
        aliases: Map<String, String> = mapOf("UCfake00000000000000002" to "Artis Kedua"),
        done: MutableList<MigrateGroup> = ArrayList(),
    ): MigrateResult = runBlocking { AuralysMigrator(AuralysReader(JdbcOldDb(Fixtures.copy(fixture))), target, groups, aliases, env(), onGroupDone = { done += it }).run() }

    /** Auvalys found the old phone file on this phone too. */
    private fun withPhoneSong(t: FakeTarget = FakeTarget()) = t.apply { songs["local:77"] = SongEntity(id = "local:77", title = "Rekaman Rumah", artistNames = "Saya", durationSec = 96) }

    @Test
    fun everythingMovesIntoAnEmptyApp() {
        val t = withPhoneSong()
        val done = ArrayList<MigrateGroup>()
        val r = run(t, done = done)

        // songs, likes, library
        val one = t.songs.getValue("fakeSong001")
        assertEquals("title", "Lagu Satu", one.title)
        assertEquals("artists in order", "Artis Satu, Artis Dua", one.artistNames)
        assertEquals("artist ids", "UCfake00000000000000001,UCfake00000000000000002", one.artistIds)
        assertEquals("album", "Album Palsu", one.albumTitle)
        assertEquals("liked at", T0 + 10 * MIN, one.likedAt)
        assertEquals("in library since", T0 + 9 * MIN, one.addedAt)
        assertNull("unknown length", t.songs.getValue("fakeSong002").durationSec)
        assertEquals("library song", T0 + 20 * MIN, t.songs.getValue("fakeSong002").addedAt)
        assertNotNull("liked song from the log", t.songs.getValue("fakeSong006").likedAt)
        assertNull("song of a saved online list stays out of the library", t.songs.getValue("fakeSong004").addedAt)
        assertFalse("song only in an unsaved online list is not stored", "fakeSong007" in t.songs)
        assertFalse("the old phone file is never stored under its old id", "localfile01" in t.songs)
        assertEquals("the phone song here got the like", T0 + 40 * MIN, t.songs.getValue("local:77").likedAt)
        assertEquals("phone song keeps its own details", "Saya", t.songs.getValue("local:77").artistNames)
        assertEquals("liked: 001, 006 and the phone song", 3, r.liked)
        assertEquals("library only: 002 and 003", 2, r.library)
        assertNotNull("artist rows for the songs", t.artists["UCfake00000000000000003"])
        assertNull("but not followed", t.artists.getValue("UCfake00000000000000003").followedAt)

        // playlists
        val fav = t.playlistByTitle("Favorit").single()
        assertTrue("own list gets a local id", fav.id.startsWith("local:"))
        assertTrue("editable", fav.editable)
        assertNull("not linked", fav.remoteId)
        assertEquals("old order, phone song matched", listOf("fakeSong001", "fakeSong003", "local:77"), t.songIdsOf(fav.id))
        assertEquals("library date of a playlist song", T0 + 30 * MIN, t.songs.getValue("fakeSong003").addedAt)
        assertTrue("empty own list too", t.playlistByTitle("Kosong").single().let { t.songIdsOf(it.id).isEmpty() })
        val online = t.playlists.getValue("PLfakeOnline1")
        assertEquals("saved the Auvalys way: its YouTube id", "PLfakeOnline1", online.remoteId)
        assertFalse("not the user's own", online.editable)
        assertEquals("YouTube's count", 40, online.remoteSongCount)
        assertEquals("its stored songs", listOf("fakeSong004", "fakeSong001"), t.songIdsOf("PLfakeOnline1"))
        assertFalse("Liked Music is no playlist", t.playlists.values.any { it.remoteId == "LM" })
        assertFalse("unsaved online list", "PLfakeSeen" in t.playlists)
        assertEquals("three lists", 3, r.playlists)

        // history and totals
        assertEquals("plays of 30 s and more", 5, r.plays)
        assertEquals("stored plays", 5, t.plays.size)
        val five = t.songs.getValue("fakeSong005")
        assertEquals("play count", 3, five.playCount)
        assertEquals("total play time", 45_000L + 200_000L + 31_000L, five.totalPlayMs)
        assertEquals("last played", T0 + 80 * MIN, five.lastPlayedAt)
        assertEquals("the short listen is no play", 1, t.songs.getValue("fakeSong001").playCount)
        assertEquals("phone song play", 1, t.songs.getValue("local:77").playCount)

        // lyrics
        val l5 = t.lyrics.getValue("fakeSong005")
        assertEquals("source", "binilyrics", l5.source)
        assertEquals("word timing kept", SyncKind.WORD, LrcFormat.parse(l5.synced!!).kind)
        assertEquals("timing offset", 300, l5.offsetMs)
        assertFalse("romanization off", l5.romanize)
        assertEquals("plain lyrics", "lrclib", t.lyrics.getValue("fakeSong001").source)
        assertNotNull("plain text", t.lyrics.getValue("fakeSong001").plain)
        assertEquals("lyrics of a song played later", "manual", t.lyrics.getValue("fakeSong009").source)
        assertEquals("three lyrics", 3, r.lyrics)

        // saved albums, artists, podcasts
        assertEquals("followed artist", T0 + MIN, t.artists.getValue("UCfake00000000000000001").followedAt)
        val album = t.albums.getValue("MPREb_fake01")
        assertEquals("saved album", T0 + 2 * MIN, album.savedAt)
        assertEquals("album artists", "Artis Satu", album.artistNames)
        assertEquals("album queue id", "OLAK5uy_fake01", album.playlistId)
        assertFalse("unsaved album", "MPREb_fake02" in t.albums)
        assertEquals("saved podcast", T0 + 6 * MIN, t.podcasts.getValue("MPSPfakePodcast1").savedAt)
        assertEquals("saved counts", listOf(1, 1, 1), listOf(r.albums, r.artists, r.podcasts))

        // searches, recognition, aliases
        assertEquals("searches", 2, r.searches)
        assertTrue("newest search stays newer", t.searches.getValue("cari palsu dua").usedAt > t.searches.getValue("cari palsu satu").usedAt)
        assertEquals("recognized", "fakeSong007", t.recognitions.single().matchedVideoId)
        assertEquals("aliases", mapOf("UCfake00000000000000002" to "Artis Kedua"), t.aliasMap)

        // downloads cannot move: the songs are offered again
        assertEquals("re-download list", listOf("fakeSong003"), r.redownload.map { it.id })
        assertEquals("every group done", all, done.toSet())
    }

    @Test
    fun movingTheSameBackupAgainAddsNothing() {
        val t = withPhoneSong()
        run(t)
        val songs = HashMap(t.songs)
        val lists = t.playlists.size
        val plays = t.plays.size
        val again = run(t)
        assertTrue("nothing new: $again", again.nothingNew)
        assertEquals("songs unchanged (counts and totals too)", songs, t.songs)
        assertEquals("no new lists", lists, t.playlists.size)
        assertEquals("no doubled plays", plays, t.plays.size)
        assertEquals("one recognition", 1, t.recognitions.size)
    }

    @Test
    fun whatTheUserHasIsKept() {
        val t = FakeTarget()
        t.songs["fakeSong001"] = SongEntity(id = "fakeSong001", title = "Judul Saya", artistNames = "Artis Saya", likedAt = T0 + 100 * MIN, playCount = 7, totalPlayMs = 1_000)
        t.songs["fakeSong002"] = SongEntity(id = "fakeSong002", title = "Dua", artistNames = "X", likedAt = T0 + 5 * MIN)
        t.songs["fakeSong007"] = SongEntity(id = "fakeSong007", title = "Tujuh", artistNames = "X")
        t.playlists["local:mine"] = PlaylistEntity(id = "local:mine", title = "Favorit")
        t.entries["local:mine"] = mutableListOf(PlaylistSongEntity("local:mine", 0, "fakeSong007"))
        t.lyrics["fakeSong001"] = LyricsEntity(songId = "fakeSong001", source = "kugou", plain = "punya saya")
        t.lyrics["fakeSong005"] = LyricsEntity(songId = "fakeSong005", source = SourceNames.NOT_FOUND)
        t.artists["UCfake00000000000000001"] = ArtistEntity(id = "UCfake00000000000000001", name = "Nama Saya")
        t.searches["CARI PALSU SATU"] = SearchQueryEntity("CARI PALSU SATU", T0)
        t.aliasMap = mapOf("UCfake00000000000000002" to "Pilihan Saya")
        val r = run(t)

        val one = t.songs.getValue("fakeSong001")
        assertEquals("title kept", "Judul Saya", one.title)
        assertEquals("artists kept", "Artis Saya", one.artistNames)
        assertEquals("earliest like wins", T0 + 10 * MIN, one.likedAt)
        assertEquals("library date added", T0 + 9 * MIN, one.addedAt)
        assertEquals("empty length filled", 200, one.durationSec)
        assertNotNull("empty cover filled", one.thumbnailUrl)
        assertEquals("own play count kept, the moved play added", 8, one.playCount)
        assertEquals("own play time kept, the moved play added", 1_000L + 120_000L, one.totalPlayMs)
        assertEquals("a like the old app did not have stays", T0 + 5 * MIN, t.songs.getValue("fakeSong002").likedAt)
        assertEquals("own playlist untouched", listOf("fakeSong007"), t.songIdsOf("local:mine"))
        assertEquals("the moved one beside it", listOf("fakeSong001", "fakeSong003"), t.songIdsOf(t.playlistByTitle("Favorit (Auralys)").single().id))
        assertEquals("own lyrics kept", "punya saya", t.lyrics.getValue("fakeSong001").plain)
        assertNotNull("a not-found mark gets the lyrics", t.lyrics.getValue("fakeSong005").synced)
        assertEquals("own artist name kept", "Nama Saya", t.artists.getValue("UCfake00000000000000001").name)
        assertEquals("and now followed", T0 + MIN, t.artists.getValue("UCfake00000000000000001").followedAt)
        assertEquals("search not doubled (case ignored)", 2, t.searches.size)
        assertEquals("one new search", 1, r.searches)
        assertEquals("own alias wins", "Pilihan Saya", t.aliasMap!!["UCfake00000000000000002"])
        assertEquals("only 006 newly liked (001 was liked already)", 1, r.liked)
    }

    @Test
    fun aPlaylistThatIsAlreadyThereIsNotDoubled() {
        val t = withPhoneSong()
        t.playlists["local:mine"] = PlaylistEntity(id = "local:mine", title = "favorit ")
        t.entries["local:mine"] = mutableListOf(PlaylistSongEntity("local:mine", 0, "local:77"), PlaylistSongEntity("local:mine", 1, "fakeSong003"), PlaylistSongEntity("local:mine", 2, "fakeSong001"))
        val r = run(t)
        assertEquals("same name, same songs: skipped", 1, t.playlists.values.count { it.title.trim().equals("favorit", ignoreCase = true) })
        assertTrue("no copy", t.playlistByTitle("Favorit (Auralys)").isEmpty())
        assertEquals("the other two lists", 2, r.playlists)
    }

    @Test
    fun aRenamedCopyIsFoundAgainOnTheNextMove() {
        val t = FakeTarget()
        t.playlists["local:mine"] = PlaylistEntity(id = "local:mine", title = "Favorit")
        t.entries["local:mine"] = mutableListOf(PlaylistSongEntity("local:mine", 0, "x"))
        run(t)
        run(t)
        assertEquals("one copy", 1, t.playlistByTitle("Favorit (Auralys)").size)
        assertTrue("no second copy", t.playlistByTitle("Favorit (Auralys 2)").isEmpty())
    }

    @Test
    fun aMoveThatStoppedIsCompletedByTheNextOne() {
        val whole = withPhoneSong().also { run(it) }
        val t = withPhoneSong()
        t.failAt = 2
        try {
            run(t)
            fail("the simulated failure should stop the move")
        } catch (e: IllegalStateException) {
            // expected
        }
        assertTrue("part was written", t.songs.size > 1)
        t.failAt = Int.MAX_VALUE
        run(t)
        assertEquals("songs as after one whole move", whole.songs, t.songs)
        assertEquals("plays", whole.plays.size, t.plays.size)
        assertEquals("lists", whole.playlists.values.map { it.title }.sorted(), t.playlists.values.map { it.title }.sorted())
        assertEquals("lyrics", whole.lyrics.keys, t.lyrics.keys)
    }

    @Test
    fun onlyTheChosenGroupsMove() {
        val searches = FakeTarget()
        val r = run(searches, setOf(MigrateGroup.SEARCHES))
        assertTrue("no songs", searches.songs.isEmpty())
        assertTrue("no lists", searches.playlists.isEmpty())
        assertEquals("searches", 2, r.searches)
        assertEquals("downloads are still offered", listOf("fakeSong003"), r.redownload.map { it.id })

        val liked = FakeTarget()
        run(liked, setOf(MigrateGroup.LIKED))
        assertEquals("only liked songs", setOf("fakeSong001", "fakeSong006"), liked.songs.keys)
        assertTrue("liked songs are in the library", liked.songs.values.all { it.addedAt != null })
        assertTrue("no plays", liked.plays.isEmpty())
        assertTrue("no lyrics", liked.lyrics.isEmpty())
    }

    @Test
    fun playsTheUserRemovedDoNotComeBack() {
        val t = FakeTarget()
        t.removed += "fakeSong005@" + Math.floorDiv(T0 + 60 * MIN, 86_400_000L)
        val r = run(t)
        assertEquals("only the other songs' plays", 1, r.plays)
        assertEquals("no plays of the removed day", 0, t.songs.getValue("fakeSong005").playCount)
    }

    @Test
    fun songsAlreadyDownloadedHereAreNotOfferedAgain() {
        val t = FakeTarget()
        t.downloads["fakeSong003"] = "DONE"
        assertTrue("nothing to download again", run(t).redownload.isEmpty())
    }

    @Test
    fun anOlderLayoutMovesToo() {
        val t = FakeTarget()
        val r = run(t, fixture = "old", aliases = emptyMap())
        val one = t.songs.getValue("fakeOld0001")
        assertEquals("liked (no date column: the library date)", T0 + MIN, one.likedAt)
        assertEquals("artist name", "Artis Lama", one.artistNames)
        assertNull("'false' text is not a like", t.songs.getValue("fakeOld0002").likedAt)
        assertNull("unknown length", t.songs.getValue("fakeOld0002").durationSec)
        assertEquals("list order", listOf("fakeOld0002", "fakeOld0001"), t.songIdsOf(t.playlistByTitle("Daftar Lama").single().id))
        assertEquals("one play (95 s; 12 s is too short)", 1, r.plays)
        assertEquals("seconds read as seconds", 95_000L, t.plays.single().playedMs)
        assertEquals("search", 1, r.searches)
        assertEquals("followed artist", T0, t.artists.getValue("UCfakeOld000000000000001").followedAt)
    }
}
