package com.auvalys.music.feature.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The old backup ZIP: telling it apart, staging only its database files, never its settings store. */
class AuralysFilesTest {
    @Test
    fun oldBackupIsToldFromItsDatabaseAtTheRoot() {
        assertEquals("old Auralys backup", BackupKind.OLD_AURALYS, OldBackupZip.peek(Fixtures.oldBackupZip().inputStream()))
    }

    @Test
    fun auvalysBackupsAreToldFromTheirManifestOrDatabaseFolder() {
        val withManifest = Fixtures.zip(listOf(BackupFormat.MANIFEST to "{\"format\":\"auvalys-backup\"}".toByteArray(), "song.db" to ByteArray(10)))
        assertEquals("manifest first", BackupKind.AUVALYS, OldBackupZip.peek(withManifest.inputStream()))
        val withDb = Fixtures.zip(listOf(BackupFormat.DB_DIR + BackupFormat.DB_NAME to ByteArray(10)))
        assertEquals("database folder", BackupKind.AUVALYS, OldBackupZip.peek(withDb.inputStream()))
    }

    @Test
    fun otherFilesAreUnknown() {
        assertEquals("not a ZIP", BackupKind.UNKNOWN, OldBackupZip.peek("just some text".toByteArray().inputStream()))
        assertEquals("a ZIP without a database", BackupKind.UNKNOWN, OldBackupZip.peek(Fixtures.zip(listOf("readme.txt" to "hi".toByteArray())).inputStream()))
    }

    @Test
    fun stagingCopiesOnlyTheDatabaseFilesUnderTheirOwnNames() {
        val dir = File(Fixtures.tempDir(), "stage")
        val staged = OldBackupZip.stage(Fixtures.oldBackupZip().inputStream(), dir)
        assertNotNull("staged", staged)
        staged!!
        assertEquals("only the database and its log files", setOf("song.db", "song.db-wal", "song.db-shm"), dir.list()!!.toSet())
        assertEquals("database file", File(dir, "song.db"), staged.db)
        assertEquals("database copied byte for byte", Fixtures.bytes("migrate/v38/song.db")!!.toList(), staged.db.readBytes().toList())
        assertEquals("aliases read", mapOf("UCfake00000000000000002" to "Artis Kedua"), staged.aliases)
        assertEquals("hash is a SHA-256", 64, staged.hash.length)
        val settings = String(Fixtures.FAKE_SETTINGS)
        assertTrue("the settings bytes are nowhere in the staging folder", dir.listFiles()!!.none { String(it.readBytes(), Charsets.ISO_8859_1).contains(settings) })
    }

    @Test
    fun theSameBackupGivesTheSameHashAndAnotherOneADifferentHash() {
        val a = OldBackupZip.stage(Fixtures.oldBackupZip().inputStream(), File(Fixtures.tempDir(), "a"))!!
        val b = OldBackupZip.stage(Fixtures.oldBackupZip(aliases = "{}").inputStream(), File(Fixtures.tempDir(), "b"))!!
        assertEquals("same database = same hash (aliases do not count)", a.hash, b.hash)
        val other = OldBackupZip.stage(Fixtures.oldBackupZip(name = "old").inputStream(), File(Fixtures.tempDir(), "c"))!!
        assertNotEquals("another database = another hash", a.hash, other.hash)
    }

    @Test
    fun aZipWithoutSongDatabaseOrAnAuvalysBackupIsNotStaged() {
        assertNull("no song.db", OldBackupZip.stage(Fixtures.zip(listOf(Fixtures.OLD_SETTINGS_ENTRY to Fixtures.FAKE_SETTINGS)).inputStream(), File(Fixtures.tempDir(), "x")))
        val auvalys = Fixtures.zip(listOf(BackupFormat.MANIFEST to "{}".toByteArray(), "song.db" to ByteArray(10)))
        assertNull("Auvalys backup", OldBackupZip.stage(auvalys.inputStream(), File(Fixtures.tempDir(), "y")))
        assertNull("empty song.db", OldBackupZip.stage(Fixtures.zip(listOf("song.db" to ByteArray(0))).inputStream(), File(Fixtures.tempDir(), "z")))
    }

    @Test
    fun aliasesFileIsReadLeniently() {
        assertEquals("strings kept, others dropped", mapOf("a" to "B"), OldBackupZip.parseAliases("{\"a\":\"B\",\"n\":1,\"o\":{},\" \":\"x\",\"e\":\"\"}"))
        assertEquals("not an object", emptyMap<String, String>(), OldBackupZip.parseAliases("[1,2]"))
        assertEquals("broken", emptyMap<String, String>(), OldBackupZip.parseAliases("{oops"))
    }

    @Test
    fun ledgerRemembersGroupsPerBackup() {
        val ledger = MigrateLedger(File(Fixtures.tempDir(), "migrate/done.txt"))
        assertTrue("nothing yet", ledger.done("h1").isEmpty())
        ledger.mark("h1", MigrateGroup.PLAYLISTS)
        ledger.mark("h1", MigrateGroup.PLAYLISTS)
        ledger.mark("h1", MigrateGroup.HISTORY)
        ledger.mark("h2", MigrateGroup.LYRICS)
        assertEquals("groups of h1", setOf(MigrateGroup.PLAYLISTS, MigrateGroup.HISTORY), ledger.done("h1"))
        assertEquals("groups of h2", setOf(MigrateGroup.LYRICS), ledger.done("h2"))
        assertFalse("another backup", MigrateGroup.PLAYLISTS in ledger.done("h3"))
    }
}
