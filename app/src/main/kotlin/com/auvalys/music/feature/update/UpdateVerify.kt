package com.auvalys.music.feature.update

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * The certificates an app is signed with, as SHA-256 digests (hex). [signers] are the current ones (all of them when the
 * app has several signers, [multiple]); [history] is the signing lineage of a single-signer app, oldest first, ending
 * with the current certificate.
 */
class SigningSnapshot(val signers: List<String>, val history: List<String> = emptyList(), val multiple: Boolean = false)

/** Comparing the certificate of a downloaded APK with the installed app's. Pure, so it is tested with fake digests. */
object UpdateSigners {
    fun digest(certificate: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(certificate).joinToString("") { "%02x".format(it) }

    /**
     * Whether Android can be expected to accept [candidate] as an update of [installed]: the same signing certificates,
     * or (one signer each) a lineage in the new file that contains the installed certificate (a certificate rotation
     * the developer prepared). The system still has the last word; this only keeps a file that cannot install from
     * ever reaching the installer.
     */
    fun compatible(installed: SigningSnapshot, candidate: SigningSnapshot): Boolean {
        if (installed.signers.isEmpty() || candidate.signers.isEmpty()) return false
        if (installed.signers.toSet() == candidate.signers.toSet()) return true
        if (installed.multiple || candidate.multiple) return false
        return installed.signers.size == 1 && installed.signers[0] in candidate.history
    }
}

/** What the checks need to know about an APK or the installed app. */
class ApkIdentity(val packageName: String, val versionCode: Long, val signing: SigningSnapshot?)

/** Why a downloaded file was refused (never shown to the user as code; the alert says "Pembaruan tidak valid"). */
enum class VerifyProblem { MISSING, SIZE, HASH, UNREADABLE, PACKAGE, VERSION, SIGNATURE }

/** The checks before the installer is ever asked (UPDATE-CRASH.md 2.2). */
object UpdateVerifier {
    /** SHA-256 of [file] in lower case hex, read in blocks. */
    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                md.update(buffer, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Null when [file] may be installed: it exists, has the manifest's size and SHA-256, and [archive] (what the system
     * reads from it) is this app's package, the manifest's version code, above [installed]'s, signed alike.
     */
    fun problem(file: File, manifest: UpdateManifest, ownPackage: String, installed: ApkIdentity?, archive: () -> ApkIdentity?, hash: (File) -> String = ::sha256): VerifyProblem? {
        if (!file.isFile) return VerifyProblem.MISSING
        if (file.length() != manifest.size) return VerifyProblem.SIZE
        val digest = try { hash(file) } catch (e: IOException) { return VerifyProblem.MISSING }
        if (!digest.equals(manifest.sha256, ignoreCase = true)) return VerifyProblem.HASH
        val apk = archive() ?: return VerifyProblem.UNREADABLE
        if (apk.packageName != ownPackage) return VerifyProblem.PACKAGE
        if (apk.versionCode != manifest.code || (installed != null && apk.versionCode <= installed.versionCode)) return VerifyProblem.VERSION
        val have = installed?.signing
        val got = apk.signing
        if (have == null || got == null || !UpdateSigners.compatible(have, got)) return VerifyProblem.SIGNATURE
        return null
    }
}

/** Reads the package manager view of the installed app and of a downloaded APK (Android only; the checks are above). */
object ApkReader {
    @Suppress("DEPRECATION")
    private val FLAGS: Int =
        // Android 9 fills the signing info of an archive reliably only next to the old flag, which also feeds the fallback
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES else PackageManager.GET_SIGNATURES

    /** The installed app, read from the package manager. */
    fun installedIdentity(pm: PackageManager, packageName: String): ApkIdentity? =
        try {
            @Suppress("DEPRECATION")
            identity(pm.getPackageInfo(packageName, FLAGS))
        } catch (e: PackageManager.NameNotFoundException) {
            null
        } catch (e: RuntimeException) {
            null
        }

    /** The APK at [path], read and signature-checked by the system (null when it cannot be parsed). */
    fun archiveIdentity(pm: PackageManager, path: String): ApkIdentity? =
        try {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(path, FLAGS)?.let { identity(it) }
        } catch (e: RuntimeException) {
            null
        }

    @Suppress("DEPRECATION")
    private fun identity(info: PackageInfo): ApkIdentity {
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        return ApkIdentity(info.packageName ?: "", code, snapshot(info))
    }

    @Suppress("DEPRECATION")
    private fun snapshot(info: PackageInfo): SigningSnapshot? {
        if (Build.VERSION.SDK_INT >= 28) {
            val si = info.signingInfo
            if (si != null) {
                if (si.hasMultipleSigners()) {
                    val all = si.apkContentsSigners?.map { UpdateSigners.digest(it.toByteArray()) }.orEmpty()
                    return if (all.isEmpty()) null else SigningSnapshot(all, emptyList(), multiple = true)
                }
                val lineage = si.signingCertificateHistory?.map { UpdateSigners.digest(it.toByteArray()) }.orEmpty()
                if (lineage.isNotEmpty()) return SigningSnapshot(listOf(lineage.last()), lineage)
                val one = si.apkContentsSigners?.map { UpdateSigners.digest(it.toByteArray()) }.orEmpty()
                if (one.isNotEmpty()) return SigningSnapshot(one, one, multiple = one.size > 1)
            }
        }
        val old = info.signatures?.map { UpdateSigners.digest(it.toByteArray()) }.orEmpty()
        return if (old.isEmpty()) null else SigningSnapshot(old, old, multiple = old.size > 1)
    }
}
