package com.auvalys.music.feature.playlists

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The phone's note of which playlists are shared (key -> code), bound to the account that shared them. */
class PlaylistShareStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val a = PlaylistShareStore.Entry("K7P2QX9M", "Pagi", 12, 1_764_547_200_000)
    private val b = PlaylistShareStore.Entry("ZZZZ2222", "Malam", 3, 5)

    private fun file() = File(tmp.root, "playlist_share/shared.json")

    @Test
    fun entriesComeBackForTheSameAccount() {
        val f = file()
        PlaylistShareStore.writeFile(f, "u_1", mapOf("k1" to a, "k2" to b))
        assertEquals(mapOf("k1" to a, "k2" to b), PlaylistShareStore.readFile(f, "u_1"))
    }

    @Test
    fun anotherAccountOrNoAccountSeesNothing() {
        val f = file()
        PlaylistShareStore.writeFile(f, "u_1", mapOf("k1" to a))
        assertTrue(PlaylistShareStore.readFile(f, "u_2").isEmpty())
        assertTrue(PlaylistShareStore.readFile(f, null).isEmpty())
        assertTrue(PlaylistShareStore.readFile(f, "").isEmpty())
    }

    @Test
    fun theLastEntryGoneRemovesTheFile() {
        val f = file()
        PlaylistShareStore.writeFile(f, "u_1", mapOf("k1" to a))
        assertTrue(f.isFile)
        PlaylistShareStore.writeFile(f, "u_1", emptyMap())
        assertFalse(f.exists())
        assertTrue(PlaylistShareStore.readFile(f, "u_1").isEmpty())
    }

    @Test
    fun aMissingOrBrokenFileIsEmpty() {
        assertTrue(PlaylistShareStore.readFile(file(), "u_1").isEmpty())
        val f = file().apply { parentFile!!.mkdirs() }
        f.writeText("{not json")
        assertTrue(PlaylistShareStore.readFile(f, "u_1").isEmpty())
        assertEquals(PlaylistShareStore.Data(), PlaylistShareStore.decode(null))
        assertEquals(PlaylistShareStore.Data(), PlaylistShareStore.decode("[]"))
    }

    @Test
    fun badKeysAndEntriesWithoutCodeAreDropped() {
        val text = """{"user":"u_1","entries":{"ok":{"code":"K7P2QX9M"},"bad key":{"code":"K7P2QX9M"},"empty":{"code":""}},"later":1}"""
        val data = PlaylistShareStore.decode(text)
        assertEquals("u_1", data.user)
        assertEquals(setOf("ok"), data.entries.keys)
        assertEquals("missing fields get defaults", PlaylistShareStore.Entry("K7P2QX9M"), data.entries["ok"])
    }

    @Test
    fun encodeAndDecodeAgree() {
        val data = PlaylistShareStore.Data("u_9", mapOf("1b4e28ba-2fa1-11d2-883f-0016d3cca427" to a))
        assertEquals(data, PlaylistShareStore.decode(PlaylistShareStore.encode(data)))
    }
}
