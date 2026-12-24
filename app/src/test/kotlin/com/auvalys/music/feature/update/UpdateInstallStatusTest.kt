package com.auvalys.music.feature.update

import android.content.pm.PackageInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What the answers of the system installer mean for the user and for the downloaded file. */
class UpdateInstallStatusTest {
    @Test
    fun successAndConfirmAreNotFailures() {
        assertNull(UpdateInstallStatus.failure(PackageInstaller.STATUS_SUCCESS))
        assertNull(UpdateInstallStatus.failure(PackageInstaller.STATUS_PENDING_USER_ACTION))
        assertTrue(UpdateInstallStatus.isSuccess(PackageInstaller.STATUS_SUCCESS))
        assertTrue(UpdateInstallStatus.isPending(PackageInstaller.STATUS_PENDING_USER_ACTION))
        assertFalse(UpdateInstallStatus.isPending(PackageInstaller.STATUS_FAILURE))
    }

    @Test
    fun theCommonFailuresHaveTheirOwnMessage() {
        fun problem(status: Int) = UpdateInstallStatus.failure(status)!!.problem
        assertEquals(InstallProblem.ABORTED, problem(PackageInstaller.STATUS_FAILURE_ABORTED))
        assertEquals(InstallProblem.BLOCKED, problem(PackageInstaller.STATUS_FAILURE_BLOCKED))
        assertEquals(InstallProblem.STORAGE, problem(PackageInstaller.STATUS_FAILURE_STORAGE))
        assertEquals(InstallProblem.INVALID, problem(PackageInstaller.STATUS_FAILURE_INVALID))
        assertEquals(InstallProblem.CONFLICT, problem(PackageInstaller.STATUS_FAILURE_CONFLICT))
        assertEquals(InstallProblem.INCOMPATIBLE, problem(PackageInstaller.STATUS_FAILURE_INCOMPATIBLE))
        assertEquals(InstallProblem.TIMEOUT, problem(PackageInstaller.STATUS_FAILURE_TIMEOUT))
        assertEquals(InstallProblem.OTHER, problem(PackageInstaller.STATUS_FAILURE))
    }

    @Test
    fun anUnknownStatusIsAGenericFailure() {
        assertEquals(InstallProblem.OTHER, UpdateInstallStatus.failure(12345)!!.problem)
        assertEquals(InstallProblem.OTHER, UpdateInstallStatus.failure(-99)!!.problem)
    }

    @Test
    fun theFileIsKeptOnlyWhenAnotherTryCanWork() {
        fun keep(status: Int) = UpdateInstallStatus.failure(status)!!.keepFile
        assertTrue("the user said no", keep(PackageInstaller.STATUS_FAILURE_ABORTED))
        assertTrue("the phone blocked it", keep(PackageInstaller.STATUS_FAILURE_BLOCKED))
        assertTrue("no room", keep(PackageInstaller.STATUS_FAILURE_STORAGE))
        assertTrue("too slow", keep(PackageInstaller.STATUS_FAILURE_TIMEOUT))
        assertFalse("the file is damaged", keep(PackageInstaller.STATUS_FAILURE_INVALID))
        assertFalse("does not match the installed app", keep(PackageInstaller.STATUS_FAILURE_CONFLICT))
        assertFalse("does not fit the phone", keep(PackageInstaller.STATUS_FAILURE_INCOMPATIBLE))
        assertFalse("unknown", keep(PackageInstaller.STATUS_FAILURE))
    }

    @Test
    fun everyFailureHasAShortTextInBothLanguages() {
        // the alert looks the text up by problem; none may be left without a string (a missing one would not compile)
        val keys =
            setOf("update_install_aborted", "update_install_blocked", "update_install_storage", "update_install_conflict", "update_install_incompatible", "update_install_timeout", "update_install_other")
        for (folder in listOf("values", "values-en")) {
            val text = File("src/main/res/$folder/strings_update.xml").readText()
            for (k in keys) assertTrue("$folder has $k", text.contains("name=\"$k\""))
        }
        assertNotNull(InstallProblem.values().firstOrNull())
    }

    @Test
    fun bothLanguagesHaveTheSameUpdateTexts() {
        val name = Regex("<string name=\"([a-z0-9_]+)\"")
        fun keys(folder: String) = name.findAll(File("src/main/res/$folder/strings_update.xml").readText()).map { it.groupValues[1] }.toSet()
        assertEquals(keys("values"), keys("values-en"))
        assertTrue(keys("values").size > 30)
    }
}
