package com.auvalys.music.ui.player

import com.auvalys.music.ui.icons.IosData
import com.auvalys.music.ui.icons.IosOldData
import com.auvalys.music.ui.icons.LineOldData
import com.auvalys.music.ui.icons.LucideData
import com.auvalys.music.ui.icons.OwnData
import com.auvalys.music.ui.icons.RoundedData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The full player's menu (visual spec 7B.18): which entries it holds, when each can run (kept identical to the old grid
 * of 16 tiles) and the words it writes from live values.
 */
class PlayerMenuModelTest {
    private val id = Locale.forLanguageTag("id-ID")

    // ---------------------------------------------------------------- what is in the menu

    @Test
    fun theMenuHoldsFifteenEntriesOnce() {
        val all = PlayerMenuState.ALL
        assertEquals(15, all.size)
        assertEquals(PlayerMenuEntry.entries.toSet(), all.toSet())
        assertEquals(all.size, all.toSet().size)
    }

    @Test
    fun theSectionsAreTheRoundButtonsTheSongRowsTheSoundRowsAndTheFullMenu() {
        assertEquals(listOf(PlayerMenuEntry.PLAYLIST, PlayerMenuEntry.SHARE, PlayerMenuEntry.RADIO, PlayerMenuEntry.TIMER), PlayerMenuState.PALETTE)
        assertEquals(
            listOf(PlayerMenuEntry.ALBUM, PlayerMenuEntry.ARTIST, PlayerMenuEntry.COPY_LINK, PlayerMenuEntry.POSTER, PlayerMenuEntry.LISTEN_TOGETHER),
            PlayerMenuState.SONG_ROWS,
        )
        assertEquals(
            listOf(PlayerMenuEntry.EQUALIZER, PlayerMenuEntry.STYLE, PlayerMenuEntry.TEMPO, PlayerMenuEntry.AMBIENT, PlayerMenuEntry.SYSTEM_EQ),
            PlayerMenuState.SOUND_ROWS,
        )
        assertEquals(listOf(PlayerMenuEntry.MORE), PlayerMenuState.LAST_ROW)
    }

    @Test
    fun everyActionIdTheOldGridPlacedItselfIsStillKnown() {
        for (id in listOf("sleep_timer", "tempo", "equalizer", "sound_style", "system_equalizer", "ambient", "poster", "share_song_card", "share_video", "listen_together")) {
            assertTrue(id, id in PlayerMenuKnownActions)
        }
    }

    // ---------------------------------------------------------------- when an entry can run (the old grid's rules)

    /** The old grid's conditions, tile by tile as they were in ControlGrid (enabled = ...). */
    private fun oldEnabled(entry: PlayerMenuEntry, local: Boolean, shareVideo: Boolean, itemMenus: Boolean, artist: Boolean, album: Boolean): Boolean =
        when (entry) {
            PlayerMenuEntry.RADIO -> !local
            PlayerMenuEntry.PLAYLIST -> itemMenus
            PlayerMenuEntry.COPY_LINK -> !local
            PlayerMenuEntry.SHARE -> !local || shareVideo
            PlayerMenuEntry.ARTIST -> artist
            PlayerMenuEntry.ALBUM -> album
            PlayerMenuEntry.MORE -> itemMenus
            // timer, equalizer, style, tempo, ambient, system equalizer, poster and Dengar bersama: always enabled
            else -> true
        }

    @Test
    fun availabilityIsTheOldGridsForEveryCombination() {
        val bools = listOf(false, true)
        var cases = 0
        for (local in bools) for (video in bools) for (menus in bools) for (artist in bools) for (album in bools) {
            val state = PlayerMenuState(local, video, menus, artist, album)
            for (entry in PlayerMenuEntry.entries) {
                assertEquals("$entry local=$local video=$video menus=$menus artist=$artist album=$album", oldEnabled(entry, local, video, menus, artist, album), state.enabled(entry))
            }
            cases++
        }
        assertEquals(32, cases)
    }

    @Test
    fun aStreamedSongHasEveryEntry() {
        val state = PlayerMenuState(isLocal = false, hasShareVideo = true, itemMenus = true, hasArtist = true, hasAlbum = true)
        assertEquals(PlayerMenuState.ALL, state.shown)
        assertTrue(PlayerMenuState.PALETTE.all { state.enabled(it) })
    }

    @Test
    fun aPhoneSongLosesTheRadioTheLinkAndTheMissingPages() {
        val state = PlayerMenuState(isLocal = true, hasShareVideo = true, itemMenus = true, hasArtist = false, hasAlbum = false)
        // the round buttons stay, the radio one dimmed; the share one still runs (as video)
        assertEquals(PlayerMenuState.PALETTE, state.palette)
        assertFalse(state.enabled(PlayerMenuEntry.RADIO))
        assertTrue(state.enabled(PlayerMenuEntry.SHARE))
        // the rows that cannot run are left out
        assertEquals(listOf(PlayerMenuEntry.POSTER, PlayerMenuEntry.LISTEN_TOGETHER), state.songRows)
        assertEquals(PlayerMenuState.SOUND_ROWS, state.soundRows)
        assertEquals(PlayerMenuState.LAST_ROW, state.lastRow)
    }

    @Test
    fun aPhoneSongWithoutTheShareVideoCannotShare() {
        val state = PlayerMenuState(isLocal = true, hasShareVideo = false, itemMenus = true, hasArtist = false, hasAlbum = false)
        assertFalse(state.enabled(PlayerMenuEntry.SHARE))
        assertFalse(state.enabled(PlayerMenuEntry.RADIO))
    }

    @Test
    fun withoutTheItemMenusThePlaylistButtonIsDimmedAndTheFullMenuIsGone() {
        val state = PlayerMenuState(isLocal = false, hasShareVideo = true, itemMenus = false, hasArtist = true, hasAlbum = true)
        assertFalse(state.enabled(PlayerMenuEntry.PLAYLIST))
        assertTrue(state.lastRow.isEmpty())
        assertFalse(PlayerMenuEntry.MORE in state.shown)
        assertTrue(PlayerMenuEntry.PLAYLIST in state.shown)
    }

    @Test
    fun theSoundRowsAndDengarBersamaAreNeverLeftOut() {
        for (local in listOf(false, true)) for (video in listOf(false, true)) for (menus in listOf(false, true)) {
            val state = PlayerMenuState(local, video, menus, hasArtist = false, hasAlbum = false)
            assertEquals(PlayerMenuState.SOUND_ROWS, state.soundRows)
            assertTrue(PlayerMenuEntry.LISTEN_TOGETHER in state.songRows)
            assertTrue(PlayerMenuEntry.POSTER in state.songRows)
            assertTrue(PlayerMenuEntry.TIMER in state.shown)
        }
    }

    // ---------------------------------------------------------------- the words

    @Test
    fun tempoShowsOneDecimalWhenThatSaysItAndTwoOtherwise() {
        assertEquals("1,0×", PlayerMenuText.tempo(1f, id))
        assertEquals("0,5×", PlayerMenuText.tempo(0.5f, id))
        assertEquals("2,0×", PlayerMenuText.tempo(2f, id))
        assertEquals("1,25×", PlayerMenuText.tempo(1.25f, id))
        assertEquals("1,05×", PlayerMenuText.tempo(1.05f, id))
        assertEquals("0,75×", PlayerMenuText.tempo(0.75f, id))
        assertEquals("1.25×", PlayerMenuText.tempo(1.25f, Locale.US))
        assertEquals("1.0×", PlayerMenuText.tempo(1f, Locale.US))
    }

    @Test
    fun aTempoOffNormalWinsOverThePitch() {
        assertEquals("1,25×", PlayerMenuText.tempoValue(1.25f, 3, id) { "$it semiton" })
        assertEquals("0,5×", PlayerMenuText.tempoValue(0.5f, -2, id) { "$it semiton" })
    }

    @Test
    fun atNormalSpeedThePitchShowsOrElseNormal() {
        assertEquals("+2 semiton", PlayerMenuText.tempoValue(1f, 2, id) { "$it semiton" })
        assertEquals("-3 semiton", PlayerMenuText.tempoValue(1f, -3, id) { "$it semiton" })
        assertEquals("1,0×", PlayerMenuText.tempoValue(1f, 0, id) { "$it semiton" })
        // a tempo that is 1.00 up to float noise is normal
        assertEquals("1,0×", PlayerMenuText.tempoValue(1.0004f, 0, id) { "$it semiton" })
    }

    @Test
    fun theTimerButtonShowsTheTimeLeftUnderItsName() {
        assertEquals("Timer", PlayerMenuText.timerLabel("Timer", null))
        assertEquals("Timer\n12:30", PlayerMenuText.timerLabel("Timer", "12:30"))
        assertEquals("Timer\nAkhir lagu", PlayerMenuText.timerLabel("Timer", "Akhir lagu"))
    }

    // ---------------------------------------------------------------- the icons

    /** The shape the iOS family draws for [key] (Ionicons, the older iOS set, then the app's own): the strings are what the icon is drawn from. */
    private fun iosShape(key: String): String? = IosOldData.get(key) ?: IosData.get(key) ?: OwnData.get(key)

    private fun lineShape(key: String): String? = LineOldData.get(key) ?: LucideData.get(key) ?: OwnData.get(key)

    /** Bulat draws the Material rounded icon where there is one, else the line shape at 2.2. */
    private fun roundShape(key: String): Any? = RoundedData.get(key) ?: LucideData.get(key) ?: OwnData.get(key)

    private val keys = PlayerMenuEntry.entries.map { it to PlayerMenuIcons.key(it) }

    @Test
    fun everyEntryHasAShapeInEveryIconFamily() {
        for ((entry, key) in keys) {
            assertTrue("$entry iOS '$key'", iosShape(key) != null)
            assertTrue("$entry Garis '$key'", lineShape(key) != null)
            assertTrue("$entry Bulat '$key'", roundShape(key) != null)
        }
    }

    @Test
    fun noTwoEntriesLookAlikeInAnyIconFamily() {
        // a menu of 15 rows whose icons all differ: the same drawing under two names (the equaliser and the tuner, the radio and the speaker) is caught here
        val ios = keys.map { iosShape(it.second) }
        val line = keys.map { lineShape(it.second) }
        val round = keys.map { roundShape(it.second) }
        assertEquals("iOS", ios.size, ios.toSet().size)
        assertEquals("Garis", line.size, line.toSet().size)
        assertEquals("Bulat", round.size, round.toSet().size)
        assertEquals("keys", keys.size, keys.map { it.second }.toSet().size)
    }

    @Test
    fun theTwoDrawnIconsFollowTheWeightOfTheirFamily() {
        // iOS: 1.5 of 24 (Ionicons' 32 of 512); Garis and Bulat read the 2.0 pair (Bulat draws it at 2.2)
        for (key in listOf("people", "phone_eq")) {
            val ios = IosOldData.get(key)!!
            val own = OwnData.get(key)!!
            assertTrue(key, ios.startsWith("24,24,0;S1.5,rr|"))
            assertTrue(key, own.startsWith("24,24,0;S2,rr|"))
            assertFalse(key, ios == own)
            // the same paths in both
            assertEquals(key, ios.split(';').drop(1).map { it.substringAfter('|') }, own.split(';').drop(1).map { it.substringAfter('|') })
        }
    }
}
