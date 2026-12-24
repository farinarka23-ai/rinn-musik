package com.auvalys.music.core.seal

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Reads the certificate this app is signed with from the package manager (the key of the sealed strings comes from it). */
internal object SealSigner {
    /**
     * The DER bytes of the one certificate the installed APK is signed with, or null when it cannot be read or the APK
     * has several signers (a copy that does not look like ours: the vault stays closed).
     */
    @Suppress("DEPRECATION")
    fun certificate(context: Context): ByteArray? =
        try {
            val pm = context.packageManager
            val signers =
                if (Build.VERSION.SDK_INT >= 28) {
                    val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
                    if (info == null || info.hasMultipleSigners()) null else info.apkContentsSigners
                } else {
                    pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
                }
            signers?.singleOrNull()?.toByteArray()
        } catch (e: Exception) {
            null
        }
}
