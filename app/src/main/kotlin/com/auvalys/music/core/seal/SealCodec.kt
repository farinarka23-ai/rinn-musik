package com.auvalys.music.core.seal

import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The cryptography of the sealed strings (docs/spec/SEAL.md), pure JVM so it is tested without a phone.
 *
 * Key = `SHA-256(salt || SHA-256(signing certificate, DER))`. A blob is `Base64(iv || ciphertext || tag)` of AES-256-GCM
 * with the name as associated data, so a blob opens only under its own name. The IV of the build is the first 12 bytes
 * of `HMAC-SHA256(key, name || 0x00 || value)`: the same input gives the same blob (a reproducible build), and an edited
 * value never reuses the IV of the old one under the same key. The app only ever opens; [seal] is the build's job
 * (the Gradle task `SealTask` in `app/build.gradle.kts` has its own copy, pinned to the same golden vector of
 * `SealCodecTest`) and is here for the tests.
 *
 * This keeps strings out of a plain `strings`/jadx search. The key comes from public data (the certificate is in the APK),
 * so it is not secrecy.
 */
internal object SealCodec {
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun sha256(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").also { md -> parts.forEach { md.update(it) } }.digest()

    /** The key of a build: [salt] is `BuildConfig.SEAL_SALT`, [certificateDer] the DER bytes of the signing certificate. */
    fun deriveKey(salt: String, certificateDer: ByteArray): ByteArray = sha256(salt.toByteArray(Charsets.UTF_8), sha256(certificateDer))

    /** The blob of [value] under [name]; what the build writes. */
    fun seal(key: ByteArray, name: String, value: String): String {
        val n = name.toByteArray(Charsets.UTF_8)
        val v = value.toByteArray(Charsets.UTF_8)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        val iv = mac.doFinal(n + byteArrayOf(0) + v).copyOf(IV_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(n)
        return Base64.getEncoder().encodeToString(iv + cipher.doFinal(v))
    }

    /** The value in [blob] under [name], or null when the key, the name or the blob is not the one it was sealed with. */
    fun open(blob: String, name: String, key: ByteArray): String? =
        try {
            val all = Base64.getDecoder().decode(blob)
            if (all.size < IV_BYTES + TAG_BITS / 8) {
                null
            } else {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES))
                cipher.updateAAD(name.toByteArray(Charsets.UTF_8))
                String(cipher.doFinal(all, IV_BYTES, all.size - IV_BYTES), Charsets.UTF_8)
            }
        } catch (e: GeneralSecurityException) {
            null
        } catch (e: IllegalArgumentException) {
            // not Base64, or a key of the wrong size
            null
        }
}
