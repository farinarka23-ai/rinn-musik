package com.auvalys.music.feature.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.sql.DriverManager

/** The size caps and the database check of a restore (security audit SEC-16). */
class RestoreLimitsTest {
    /** An endless stream of zeros: the shape of a zip bomb after it is unpacked. */
    private class Zeros(private val length: Long) : InputStream() {
        private var left = length

        override fun read(): Int = if (left-- > 0) 0 else -1

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = minOf(len.toLong(), left).toInt()
            left -= n
            return n
        }
    }

    private fun refuses(block: () -> Unit) {
        try {
            block()
            fail("should have been refused")
        } catch (_: RestoreLimits.TooBigException) {
        }
    }

    @Test
    fun anEntryWithinItsCapIsCopiedWhole() {
        val data = ByteArray(300_000) { (it % 251).toByte() }
        val out = ByteArrayOutputStream()
        val n = RestoreLimits.copy(ByteArrayInputStream(data), out, 300_000, RestoreLimits.Budget())
        assertEquals(300_000L, n)
        assertArrayEquals(data, out.toByteArray())
        assertArrayEquals(data, RestoreLimits.readBytes(ByteArrayInputStream(data), 300_000, RestoreLimits.Budget()))
    }

    @Test
    fun anEntryOverItsCapIsRefusedBeforeItIsWritten() {
        val out = ByteArrayOutputStream()
        refuses { RestoreLimits.copy(Zeros(10_000_000), out, 1_000_000, RestoreLimits.Budget()) }
        // it stopped at the cap, not at the end of the file
        assertEquals(true, out.size() <= 1_000_000)
        refuses { RestoreLimits.readBytes(Zeros(RestoreLimits.MAX_JSON_BYTES + 1), RestoreLimits.MAX_JSON_BYTES, RestoreLimits.Budget()) }
    }

    @Test
    fun theCapsAreFarAboveARealBackupAndBelowAStorageFiller() {
        assertEquals(8L * 1024 * 1024, RestoreLimits.MAX_JSON_BYTES)
        assertEquals(1536L * 1024 * 1024, RestoreLimits.MAX_DB_BYTES)
        assertEquals(24L * 1024 * 1024, RestoreLimits.MAX_COVER_BYTES)
        assertEquals(2L * 1024 * 1024 * 1024, RestoreLimits.MAX_TOTAL_BYTES)
    }

    @Test
    fun theWholeFileHasATotal() {
        val budget = RestoreLimits.Budget()
        budget.add(RestoreLimits.MAX_TOTAL_BYTES, cover = false)
        refuses { budget.add(1, cover = false) }
    }

    @Test
    fun theCoversHaveATotalAndACount() {
        val budget = RestoreLimits.Budget()
        budget.add(RestoreLimits.MAX_COVERS_TOTAL_BYTES, cover = true)
        refuses { budget.add(1, cover = true) }
        val many = RestoreLimits.Budget()
        repeat(RestoreLimits.MAX_COVERS) { many.cover() }
        refuses { many.cover() }
    }

    @Test
    fun theNumberOfEntriesIsLimited() {
        val budget = RestoreLimits.Budget()
        repeat(RestoreLimits.MAX_ENTRIES) { budget.entry() }
        refuses { budget.entry() }
    }

    private fun unexpectedObjects(vararg sql: String): Int {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { c ->
            c.createStatement().use { st -> for (s in sql) st.execute(s) }
            c.createStatement().use { st -> st.executeQuery(RestoreLimits.UNEXPECTED_OBJECTS_SQL).use { r -> r.next(); return r.getInt(1) } }
        }
    }

    @Test
    fun aDatabaseWithOnlyTablesAndIndexesPasses() {
        assertEquals(0, unexpectedObjects("CREATE TABLE song (id TEXT PRIMARY KEY, title TEXT)", "CREATE INDEX idx_song_title ON song(title)", "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)"))
    }

    @Test
    fun aTriggerOrAViewIsFound() {
        assertEquals(1, unexpectedObjects("CREATE TABLE song (id TEXT, title TEXT)", "CREATE TRIGGER t AFTER INSERT ON song BEGIN DELETE FROM song; END"))
        assertEquals(1, unexpectedObjects("CREATE TABLE song (id TEXT, title TEXT)", "CREATE VIEW v AS SELECT id FROM song"))
        assertEquals(2, unexpectedObjects("CREATE TABLE song (id TEXT)", "CREATE VIEW v AS SELECT id FROM song", "CREATE TRIGGER t AFTER INSERT ON song BEGIN SELECT 1; END"))
    }
}
