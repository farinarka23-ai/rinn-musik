package com.auvalys.music.feature.backup

import com.auvalys.engine.lyrics.LrcFormat
import com.auvalys.engine.lyrics.SyncKind
import com.auvalys.music.core.db.SongEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The merge rules of "Pindahkan dari Auralys" on plain rows. */
class AuralysRulesTest {
    private fun old(
        id: String = "vid00000001",
        title: String = "Judul",
        duration: Int? = 200,
        liked: Boolean = false,
        likedAt: Long? = null,
        inLibraryAt: Long? = null,
        phone: Boolean = false,
    ) = OldSong(id, title, duration, "https://example.invalid/c.jpg", "MPREb_x", "Album X", false, liked, likedAt, inLibraryAt, false, phone, 0, true, false, false, false)

    private val all = MigrateGroup.entries.toSet()

    @Test
    fun datesAndLengths() {
        assertEquals("ms stays", 1_795_900_000_000L, MigrateRules.ms(1_795_900_000_000L))
        assertEquals("seconds become ms", 1_795_900_000_000L, MigrateRules.ms(1_795_900_000L))
        assertNull("zero", MigrateRules.ms(0))
        assertNull("negative", MigrateRules.ms(-5))
        assertNull("-1 = unknown length", MigrateRules.durationSec(-1))
        assertNull("0 length", MigrateRules.durationSec(0))
        assertEquals("seconds", 213, MigrateRules.durationSec(213))
        assertNull("file urls of the old phone do not move", MigrateRules.webUrl("file:///data/user/0/x/cover.jpg"))
    }

    @Test
    fun songPlans() {
        val liked = MigrateRules.planSong(old(liked = true, likedAt = 50, inLibraryAt = 40), all, inLocalPlaylist = false, inUse = false, now = 999)
        assertEquals("like time", 50L, liked.like)
        assertEquals("library from its own date", 40L, liked.library)
        val notChosen = MigrateRules.planSong(old(liked = true, likedAt = 50), setOf(MigrateGroup.HISTORY), inLocalPlaylist = false, inUse = false, now = 999)
        assertNull("likes only with their switch", notChosen.like)
        assertFalse("not needed", notChosen.needed)
        val inList = MigrateRules.planSong(old(), setOf(MigrateGroup.PLAYLISTS), inLocalPlaylist = true, inUse = false, now = 999)
        assertEquals("own playlist songs join the library", 999L, inList.library)
        val historyOnly = MigrateRules.planSong(old(inLibraryAt = 40), setOf(MigrateGroup.HISTORY), inLocalPlaylist = false, inUse = true, now = 999)
        assertTrue("stored for its plays", historyOnly.needed)
        assertNull("but not put in the library", historyOnly.library)
    }

    @Test
    fun existingSongKeepsTheUsersDataAndGetsEmptyFieldsFilled() {
        val mine = SongEntity(id = "vid00000001", title = "Judul Saya", artistNames = "Artis Saya", likedAt = 500, playCount = 7, totalPlayMs = 1234)
        val fresh = MigrateRules.newSong(old(likedAt = 100), emptyList(), emptyMap(), 100, 90)
        val merged = MigrateRules.mergeSong(mine, fresh.copy(artistNames = "Lain", artistIds = "UC1"), like = 100, library = 90)
        assertEquals("title kept", "Judul Saya", merged.title)
        assertEquals("artists kept", "Artis Saya", merged.artistNames)
        assertEquals("ids of other names are not taken", "", merged.artistIds)
        assertEquals("earliest like", 100L, merged.likedAt)
        assertEquals("library date", 90L, merged.addedAt)
        assertEquals("length filled", 200, merged.durationSec)
        assertEquals("album filled", "MPREb_x", merged.albumId)
        assertEquals("counts kept", 7, merged.playCount)
        val later = MigrateRules.mergeSong(mine.copy(likedAt = 50, addedAt = 10), fresh, like = 100, library = 90)
        assertEquals("an earlier like stays", 50L, later.likedAt)
        assertEquals("an earlier library date stays", 10L, later.addedAt)
        val notLiked = MigrateRules.mergeSong(mine.copy(likedAt = 50), fresh, like = null, library = null)
        assertEquals("a like the old app did not have stays", 50L, notLiked.likedAt)
        val noNames = MigrateRules.mergeSong(mine.copy(artistNames = ""), fresh.copy(artistNames = "A, B", artistIds = "UC1,UC2"), null, null)
        assertEquals("empty artists filled with ids", "UC1,UC2", noNames.artistIds)
    }

    @Test
    fun newSongTakesArtistsInOrder() {
        val artists = mapOf("UC1" to OldArtist("UC1", "Satu", null, null, false, false), "UC2" to OldArtist("UC2", "Dua", null, null, false, false))
        val s = MigrateRules.newSong(old(duration = null), listOf("UC2", "UC1", "UC9"), artists, null, null)
        assertEquals("names", "Dua, Satu", s.artistNames)
        assertEquals("ids", "UC2,UC1", s.artistIds)
        assertNull("unknown length", s.durationSec)
    }

    @Test
    fun phoneSongsMatchOnlyWithoutDoubt() {
        val a = SongEntity(id = "local:1", title = "Rekaman Rumah", artistNames = "", durationSec = 96)
        val b = SongEntity(id = "local:2", title = "Rékaman  rumah", artistNames = "", durationSec = 300)
        val idx = listOf(a, b).groupBy { MigrateRules.fold(it.title) }
        assertEquals("same title, close length", "local:1", MigrateRules.matchPhoneSong(old(title = "rekaman rumah", duration = 95, phone = true), idx))
        assertNull("length too far", MigrateRules.matchPhoneSong(old(title = "Rekaman Rumah", duration = 150, phone = true), idx))
        assertNull("two candidates without a length", MigrateRules.matchPhoneSong(old(title = "Rekaman Rumah", duration = null, phone = true), idx))
        assertNull("no such title", MigrateRules.matchPhoneSong(old(title = "Lain", phone = true), idx))
    }

    @Test
    fun whichPlaylistsMove() {
        fun list(remote: String?, editable: Boolean, saved: Long?) = OldPlaylist("p", "Nama", remote, null, null, editable, saved, null, null)
        assertTrue("own list", MigrateRules.movable(list(null, true, null)))
        assertTrue("saved YouTube list", MigrateRules.movable(list("PLx", false, 5)))
        assertTrue("own YouTube list", MigrateRules.movable(list("PLx", true, null)))
        assertFalse("YouTube list only seen", MigrateRules.movable(list("PLx", false, null)))
        assertFalse("Liked Music", MigrateRules.movable(list("LM", true, 5)))
    }

    @Test
    fun playlistNames() {
        val lists = mapOf("Mix" to listOf(listOf("a", "b")), "Mix (Auralys)" to listOf(listOf("c")))
        val lookup = { name: String -> lists[name].orEmpty() }
        assertEquals("free name", MigrateRules.NameChoice.New("Baru"), MigrateRules.chooseName("Baru", listOf("a"), lookup))
        assertEquals("same songs in another order = already there", MigrateRules.NameChoice.Same, MigrateRules.chooseName("Mix", listOf("b", "a"), lookup))
        assertEquals("the copy of an earlier move is found", MigrateRules.NameChoice.Same, MigrateRules.chooseName("Mix", listOf("c"), lookup))
        assertEquals("name taken twice by other songs", MigrateRules.NameChoice.New("Mix (Auralys 2)"), MigrateRules.chooseName("Mix", listOf("d"), lookup))
        assertEquals("empty list against an empty list", MigrateRules.NameChoice.Same, MigrateRules.chooseName("Kosong", emptyList()) { if (it == "Kosong") listOf(emptyList()) else emptyList() })
    }

    @Test
    fun plays() {
        val now = 2_000_000_000_000L
        assertEquals("ms", 1_900_000_000_000L to 45_000L, MigrateRules.play(OldEvent("s", 1_900_000_000_000L, 45_000), seconds = false, now = now))
        assertEquals("seconds", 1_900_000_000_000L to 95_000L, MigrateRules.play(OldEvent("s", 1_900_000_000_000L, 95), seconds = true, now = now))
        assertNull("under 30 s", MigrateRules.play(OldEvent("s", 1_900_000_000_000L, 29_999), seconds = false, now = now))
        assertNull("in the future", MigrateRules.play(OldEvent("s", now + 2 * 86_400_000L, 60_000), seconds = false, now = now))
        assertNull("no date", MigrateRules.play(OldEvent("s", null, 60_000), seconds = false, now = now))
        assertTrue("times under an hour as numbers = seconds", EventInfo(10, 3_000).seconds)
        assertFalse("ms", EventInfo(10, 45_000).seconds)
        assertFalse("no plays", EventInfo(0, null).seconds)
    }

    @Test
    fun lyricsBecomeAuvalysText() {
        val synced = "[00:01.00]Baris satu\n<Baris:1.000:1.400|satu:1.400:2.000>\n[00:03.00]Baris dua"
        val (text, isSynced) = MigrateRules.lyricsText(synced)!!
        assertTrue("synced", isSynced)
        assertEquals("word timing kept", SyncKind.WORD, LrcFormat.parse(text).kind)
        val (plain, plainSynced) = MigrateRules.lyricsText("Baris satu\nBaris dua")!!
        assertFalse("plain", plainSynced)
        assertEquals("plain text", "Baris satu\nBaris dua", plain)
        assertNull("placeholder", MigrateRules.lyricsText("LYRICS_NOT_FOUND"))
        assertNull("blank", MigrateRules.lyricsText("  \n "))
        val e = MigrateRules.lyricsEntity("s", OldLyrics("s", synced, "BiniLyrics"), 99_000, false, 7)!!
        assertEquals("offset clamped to 15 s", 15_000, e.offsetMs)
        assertFalse("romanization", e.romanize)
        assertNull("no plain copy", e.plain)
    }

    @Test
    fun lyricsSources() {
        assertEquals("BiniLyrics", "binilyrics", MigrateRules.lyricsSource("BiniLyrics"))
        assertEquals("LrcLib", "lrclib", MigrateRules.lyricsSource("LrcLib"))
        assertEquals("lrc.red", "lrcred", MigrateRules.lyricsSource("lrc.red"))
        assertEquals("YouTube Music", "yt_music", MigrateRules.lyricsSource("YouTube Music"))
        assertEquals("Apple Music", "paxsenix", MigrateRules.lyricsSource("Apple Music"))
        assertEquals("unknown", "manual", MigrateRules.lyricsSource("Unknown"))
        assertEquals("none", "manual", MigrateRules.lyricsSource(null))
        assertEquals("anything else", "manual", MigrateRules.lyricsSource("Sumber Lain"))
    }
}
