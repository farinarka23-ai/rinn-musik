package com.auvalys.music.feature.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Backups made under the earlier names must still restore: Zaneva (format "zaneva-backup", database/zaneva.db) and
 * Auralys (format "auralys-backup", database/auralys.db).
 */
class BackupFormatTest {
    @Test
    fun newBackupsAreWrittenUnderTheNewNames() {
        assertEquals("auvalys-backup", BackupFormat.FORMAT)
        assertEquals("auvalys.db", BackupFormat.DB_NAME)
    }

    @Test
    fun everyFormatNameIsRead() {
        assertTrue(BackupFormat.isBackupFormat("auvalys-backup"))
        assertTrue(BackupFormat.isBackupFormat("zaneva-backup"))
        assertTrue(BackupFormat.isBackupFormat("auralys-backup"))
        assertFalse(BackupFormat.isBackupFormat("Auvalys-Backup"))
        assertFalse(BackupFormat.isBackupFormat("something-else"))
        assertFalse(BackupFormat.isBackupFormat(""))
        assertFalse(BackupFormat.isBackupFormat(null))
    }

    @Test
    fun databaseFilesOfEveryNameAreStagedUnderTheNewName() {
        for (base in listOf("auvalys.db", "zaneva.db", "auralys.db")) {
            assertEquals("auvalys.db", BackupFormat.stagedDbName(base))
            assertEquals("auvalys.db-wal", BackupFormat.stagedDbName("$base-wal"))
            assertEquals("auvalys.db-shm", BackupFormat.stagedDbName("$base-shm"))
        }
    }

    @Test
    fun otherFilesInTheDatabaseFolderAreIgnored() {
        assertNull(BackupFormat.stagedDbName("auralys.db-journal"))
        assertNull(BackupFormat.stagedDbName("zaneva.db-journal"))
        assertNull(BackupFormat.stagedDbName("auvalys.dbx"))
        assertNull(BackupFormat.stagedDbName("other.db"))
        assertNull(BackupFormat.stagedDbName("../auvalys.db"))
        assertNull(BackupFormat.stagedDbName(""))
    }
}
