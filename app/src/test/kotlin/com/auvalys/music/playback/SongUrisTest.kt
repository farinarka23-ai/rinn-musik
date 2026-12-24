package com.auvalys.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Queue items play auvalys://song/<id>; zaneva://song/<id> and auralys://song/<id> from before the renames are still read. */
class SongUrisTest {
    @Test
    fun newAddressesUseTheAuvalysScheme() {
        assertEquals("auvalys://song/dQw4w9WgXcQ", SongUris.song("dQw4w9WgXcQ"))
        assertEquals("auvalys://song/local:42", SongUris.song("local:42"))
        assertEquals("auvalys://cached/dQw4w9WgXcQ", SongUris.cached("dQw4w9WgXcQ"))
    }

    @Test
    fun everySchemeIsASongScheme() {
        assertTrue(SongUris.isSongScheme("auvalys"))
        assertTrue(SongUris.isSongScheme("zaneva"))
        assertTrue(SongUris.isSongScheme("auralys"))
        assertTrue(SongUris.isSongScheme("Auvalys"))
        assertTrue(SongUris.isSongScheme("Zaneva"))
        assertFalse(SongUris.isSongScheme("https"))
        assertFalse(SongUris.isSongScheme("file"))
        assertFalse(SongUris.isSongScheme(null))
    }
}
