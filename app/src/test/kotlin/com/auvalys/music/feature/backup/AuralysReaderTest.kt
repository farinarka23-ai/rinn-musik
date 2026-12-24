package com.auvalys.music.feature.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading old Auralys databases by column name, newest and older layouts, with their write-ahead log. */
class AuralysReaderTest {
    private fun reader(name: String, withLog: Boolean = true) = AuralysReader(JdbcOldDb(Fixtures.copy(name, withLog)))

    @Test
    fun oldDatabasesAreRecognised() {
        assertTrue("newest layout", reader("v38").isOldAuralys())
        assertTrue("older layout", reader("old").isOldAuralys())
        assertEquals("schema version", 38, reader("v38").userVersion())
    }

    @Test
    fun anotherDatabaseIsNot() {
        val file = Fixtures.copy("old")
        JdbcOldDb(file).use { db ->
            db.exec("DROP TABLE playlist")
            assertFalse("no playlist table", AuralysReader(db).isOldAuralys())
        }
    }

    @Test
    fun rowsThatLiveOnlyInTheWriteAheadLogAreRead() {
        val ids = reader("v38").songPages().flatten().map { it.id }.toSet()
        assertTrue("song written after the last checkpoint", "fakeSong006" in ids)
        assertEquals("playlists from the log", 5, reader("v38").playlists().size)
        // the fixture is only meaningful if the database file alone lacks them
        val without = reader("v38", withLog = false)
        assertFalse("database file alone", "fakeSong006" in without.songPages().flatten().map { it.id }.toSet())
    }

    @Test
    fun newestLayoutIsReadCompletely() {
        val r = reader("v38")
        val songs = r.songPages().flatten().associateBy { it.id }
        val one = songs.getValue("fakeSong001")
        assertEquals("title", "Lagu Satu", one.title)
        assertTrue("liked", one.liked)
        assertEquals("liked at", T0 + 10 * MIN, one.likedAt)
        assertEquals("in library since", T0 + 9 * MIN, one.inLibraryAt)
        assertEquals("album", "MPREb_fake01", one.albumId)
        assertNull("unknown length (-1) is no length", songs.getValue("fakeSong002").durationSec)
        assertTrue("downloaded", songs.getValue("fakeSong003").downloaded)
        assertEquals("lyrics offset", 300, songs.getValue("fakeSong005").lyricsOffsetMs)
        assertFalse("romanization off", songs.getValue("fakeSong005").romanize)
        assertTrue("explicit", songs.getValue("fakeSong005").explicit)
        assertTrue("phone file", songs.getValue("localfile01").phone)
        assertEquals("artists in order", listOf("UCfake00000000000000001", "UCfake00000000000000002"), r.songArtists(listOf("fakeSong001"))["fakeSong001"])
        val lists = r.playlists().associateBy { it.id }
        assertEquals("online list id without VL", "PLfakeOnline1", lists.getValue("PLfakeOnline1").remoteId)
        assertNull("own list has no YouTube id", lists.getValue("LPfakeLocal1").remoteId)
        assertEquals("entries in position order", listOf("fakeSong001", "fakeSong003", "localfile01"), r.playlistEntries("LPfakeLocal1").map { it.songId })
        assertEquals("events", 6L, r.eventInfo().count)
        assertFalse("play times in ms", r.eventInfo().seconds)
        assertEquals("lyrics", 3, r.lyricsPages().flatten().count())
        assertEquals("searches newest first", listOf("cari palsu dua", "cari palsu satu"), r.searches())
        assertEquals("recognition", "fakeSong007", r.recognitions().single().videoId)
        assertEquals("saved album", listOf("MPREb_fake01"), r.savedAlbums().map { it.id })
        assertEquals("album artists", listOf("UCfake00000000000000001"), r.albumArtists(listOf("MPREb_fake01"))["MPREb_fake01"])
        assertEquals("saved podcast", listOf("MPSPfakePodcast1"), r.savedPodcasts().map { it.id })
    }

    @Test
    fun olderLayoutGivesDefaultsForMissingColumnsAndTables() {
        val r = reader("old")
        val songs = r.songPages().flatten().associateBy { it.id }
        val two = songs.getValue("fakeOld0002")
        assertFalse("'false' stored as text is false", two.liked)
        assertFalse("no download column", two.downloaded)
        assertFalse("no phone column", two.phone)
        assertTrue("romanization defaults on", two.romanize)
        assertEquals("no offset column", 0, two.lyricsOffsetMs)
        assertTrue("liked 1", songs.getValue("fakeOld0001").liked)
        val list = r.playlists().single()
        assertTrue("no isEditable column: editable", list.editable)
        assertNull("no bookmarkedAt column", list.savedAt)
        assertTrue("own list moves", MigrateRules.movable(list))
        assertTrue("no lyrics table", r.lyricsPages().none())
        assertTrue("no recognition table", r.recognitions().isEmpty())
        assertTrue("no album table", r.savedAlbums().isEmpty())
        assertTrue("play times under an hour are seconds", r.eventInfo().seconds)
    }

    @Test
    fun summaryCountsWhatMoves() {
        val s = reader("v38").summary()
        assertEquals("own lists and the saved online list (not the unsaved one, not Liked Music)", 3, s.playlists)
        assertEquals("liked", 3, s.liked)
        assertEquals("in the library, not liked", 2, s.library)
        assertEquals("plays of 30 s and more", 5, s.plays)
        assertEquals("saved album", 1, s.albums)
        assertEquals("saved artist", 1, s.artists)
        assertEquals("saved podcast", 1, s.podcasts)
        assertEquals("lyrics", 3, s.lyrics)
        assertEquals("searches", 2, s.searches)
        assertEquals("recognized", 1, s.recognized)
        assertEquals("downloaded YouTube songs", 1, s.downloaded)
        val old = reader("old").summary()
        assertEquals("old: lists", 1, old.playlists)
        assertEquals("old: liked", 1, old.liked)
        assertEquals("old: plays in seconds, 30 s and more", 1, old.plays)
        assertEquals("old: saved artist without isLocal column", 1, old.artists)
        assertEquals("old: no lyrics", 0, old.lyrics)
    }
}
