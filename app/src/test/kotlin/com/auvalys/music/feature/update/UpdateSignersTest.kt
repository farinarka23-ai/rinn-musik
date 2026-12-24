package com.auvalys.music.feature.update

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Comparing signing certificates (fake digests), and the verification that uses it. */
class UpdateSignersTest {
    private fun one(d: String, vararg older: String) = SigningSnapshot(listOf(d), older.toList() + d)

    private fun many(vararg d: String) = SigningSnapshot(d.toList(), emptyList(), multiple = true)

    @Test
    fun theSameCertificateIsCompatible() {
        assertTrue(UpdateSigners.compatible(one("aa"), one("aa")))
    }

    @Test
    fun anotherCertificateIsNot() {
        assertFalse(UpdateSigners.compatible(one("aa"), one("bb")))
    }

    @Test
    fun aRotationThatContainsTheInstalledCertificateIsCompatible() {
        // the new file is signed with "bb" and proves it came from "aa"
        assertTrue(UpdateSigners.compatible(one("aa"), one("bb", "aa")))
        // the lineage of the new file does not know the installed certificate
        assertFalse(UpdateSigners.compatible(one("aa"), one("cc", "bb")))
    }

    @Test
    fun anOlderCertificateThanTheInstalledOneIsNot() {
        // installed was rotated to "bb"; a file signed only with the old "aa" is not accepted
        assertFalse(UpdateSigners.compatible(one("bb", "aa"), one("aa")))
    }

    @Test
    fun noCertificateMeansNoUpdate() {
        assertFalse(UpdateSigners.compatible(SigningSnapshot(emptyList()), one("aa")))
        assertFalse(UpdateSigners.compatible(one("aa"), SigningSnapshot(emptyList())))
        assertFalse(UpdateSigners.compatible(SigningSnapshot(emptyList()), SigningSnapshot(emptyList())))
    }

    @Test
    fun severalSignersMustAllMatchInAnyOrder() {
        assertTrue(UpdateSigners.compatible(many("aa", "bb"), many("bb", "aa")))
        assertFalse("one missing", UpdateSigners.compatible(many("aa", "bb"), many("aa")))
        assertFalse("one extra", UpdateSigners.compatible(many("aa"), many("aa", "bb")))
        assertFalse("another one", UpdateSigners.compatible(many("aa", "bb"), many("aa", "cc")))
    }

    @Test
    fun aSingleSignerNeverMatchesSeveralByLineage() {
        assertFalse(UpdateSigners.compatible(one("aa"), SigningSnapshot(listOf("bb", "cc"), listOf("aa"), multiple = true)))
        assertFalse(UpdateSigners.compatible(many("aa", "bb"), one("cc", "aa")))
    }

    @Test
    fun aCertificateIsDigestedWithSha256() {
        val d = UpdateSigners.digest("abc".toByteArray())
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", d)
    }
}

/** The checks before the installer is asked: size, hash, package, version and signature, in that order. */
class UpdateVerifierTest {
    private val dir: File = Files.createTempDirectory("upd-verify").toFile()
    private val bytes = ByteArray(2048) { (it * 7).toByte() }
    private val file = File(dir, "Auvalys-549.apk").also { it.writeBytes(bytes) }
    private val hash = UpdateVerifier.sha256(file)
    private val good = manifest(code = 549, size = bytes.size.toLong(), sha256 = hash)
    private val installed = ApkIdentity(PKG, 548, SigningSnapshot(listOf("aa"), listOf("aa")))
    private val archive = ApkIdentity(PKG, 549, SigningSnapshot(listOf("aa"), listOf("aa")))

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun problem(m: UpdateManifest = good, inst: ApkIdentity? = installed, arc: ApkIdentity? = archive, f: File = file) =
        UpdateVerifier.problem(f, m, PKG, inst, { arc })

    @Test
    fun aGoodFileHasNoProblem() {
        assertNull(problem())
    }

    @Test
    fun theHashIsTheRealSha256() {
        val expected = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(expected, hash)
    }

    @Test
    fun aMissingFileIsRefused() {
        assertEquals(VerifyProblem.MISSING, problem(f = File(dir, "nope.apk")))
    }

    @Test
    fun aWrongSizeIsRefusedBeforeHashing() {
        var hashed = false
        val wrong = manifest(549, size = 5, sha256 = hash)
        val r = UpdateVerifier.problem(file, wrong, PKG, installed, { archive }, { hashed = true; hash })
        assertEquals(VerifyProblem.SIZE, r)
        assertFalse("the hash is not computed for a file of the wrong size", hashed)
    }

    @Test
    fun aWrongHashIsRefused() {
        assertEquals(VerifyProblem.HASH, problem(manifest(549, size = bytes.size.toLong(), sha256 = "0".repeat(64))))
    }

    @Test
    fun aFileTheSystemCannotReadIsRefused() {
        assertEquals(VerifyProblem.UNREADABLE, problem(arc = null))
    }

    @Test
    fun anotherPackageIsRefused() {
        assertEquals(VerifyProblem.PACKAGE, problem(arc = ApkIdentity("com.other.app", 549, archive.signing)))
    }

    @Test
    fun theVersionMustBeTheManifestsAndAboveTheInstalled() {
        assertEquals("another code than the manifest", VerifyProblem.VERSION, problem(arc = ApkIdentity(PKG, 550, archive.signing)))
        assertEquals("not above the installed one", VerifyProblem.VERSION, problem(inst = ApkIdentity(PKG, 549, installed.signing)))
        assertEquals("a downgrade", VerifyProblem.VERSION, problem(inst = ApkIdentity(PKG, 600, installed.signing)))
    }

    @Test
    fun anotherSignatureIsRefused() {
        assertEquals(VerifyProblem.SIGNATURE, problem(arc = ApkIdentity(PKG, 549, SigningSnapshot(listOf("bb"), listOf("bb")))))
        assertEquals("no signature in the file", VerifyProblem.SIGNATURE, problem(arc = ApkIdentity(PKG, 549, null)))
        assertEquals("installed app unreadable", VerifyProblem.SIGNATURE, problem(inst = null))
    }
}
