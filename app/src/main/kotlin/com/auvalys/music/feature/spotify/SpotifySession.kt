package com.auvalys.music.feature.spotify

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The Spotify sign-in: only the "sp_dc" session cookie, kept in its own private file under no_backup (never in the
 * app's backup file, Android auto-backup or device transfer), encrypted with AES-256-GCM using an Android Keystore key.
 * If the Keystore cannot encrypt, the value is stored plainly in the same private file rather than failing, and is
 * encrypted on the next successful read. A temporary Keystore failure keeps the user signed in; a value that can never
 * be decrypted again is dropped (signed out). The cookie is never logged.
 */
class SpotifySession(context: Context) {
    private val dir = File(context.applicationContext.noBackupFilesDir, "spotify")
    private val file = File(dir, "session.bin")
    private val lock = Mutex()

    private val _connected = MutableStateFlow(file.exists() && file.length() > 0)

    /** A cookie is stored (decided at start without decrypting it). */
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    @Volatile private var cached: String? = null

    /** Short id of the signed-in account's cookie, so caches and tokens are never mixed between accounts. */
    @Volatile var accountKey: String? = null
        private set

    /** The stored cookie, or null (not connected, or the Keystore is busy right now). */
    suspend fun cookie(): String? =
        lock.withLock {
            cached?.let { return@withLock it }
            withContext(Dispatchers.IO) { readLocked() }
        }

    private fun readLocked(): String? {
        if (!file.exists()) {
            _connected.value = false
            return null
        }
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (bytes.isEmpty()) {
            dropLocked()
            return null
        }
        return when (bytes[0]) {
            PLAIN -> {
                val v = String(bytes, 1, bytes.size - 1, Charsets.UTF_8)
                remember(v)
                // re-encrypt now that the Keystore may work again
                encrypt(v)?.let { writeAtomic(it) }
                v
            }
            SEALED -> {
                try {
                    val key = existingKey() ?: throw UnrecoverableKeyException("no key")
                    val iv = bytes.copyOfRange(1, 13)
                    val c = Cipher.getInstance(TRANSFORM)
                    c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                    val v = String(c.doFinal(bytes, 13, bytes.size - 13), Charsets.UTF_8)
                    remember(v)
                    v
                } catch (e: Exception) {
                    if (e is AEADBadTagException || e is KeyPermanentlyInvalidatedException || e is UnrecoverableKeyException) {
                        // can never be read again: signed out
                        Log.w(TAG, "stored sign-in unreadable, signing out")
                        dropLocked()
                    } else {
                        Log.w(TAG, "keystore busy: ${e.javaClass.simpleName}")
                    }
                    null
                }
            }
            else -> {
                dropLocked()
                null
            }
        }
    }

    private fun remember(v: String) {
        cached = v
        accountKey = keyOf(v)
        _connected.value = true
    }

    /** Stores a fresh sign-in. Returns false when it could not be written at all. */
    suspend fun store(cookie: String): Boolean =
        lock.withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    dir.mkdirs()
                    val payload = encrypt(cookie) ?: (byteArrayOf(PLAIN) + cookie.toByteArray(Charsets.UTF_8))
                    writeAtomic(payload)
                    remember(cookie)
                    true
                }.getOrElse {
                    Log.w(TAG, "could not store sign-in: ${it.javaClass.simpleName}")
                    false
                }
            }
        }

    /** Forgets the cookie (file and memory) and marks the account disconnected. */
    suspend fun forget() {
        lock.withLock { withContext(Dispatchers.IO) { dropLocked() } }
    }

    /** Deletes the Keystore key (last step of Disconnect). */
    fun deleteKey() {
        runCatching {
            val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
        }
    }

    private fun dropLocked() {
        cached = null
        accountKey = null
        runCatching { file.delete() }
        _connected.value = false
    }

    private fun writeAtomic(bytes: ByteArray) {
        dir.mkdirs()
        val tmp = File(dir, "session.tmp")
        tmp.outputStream().use {
            it.write(bytes)
            it.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw java.io.IOException("rename failed")
        }
    }

    private fun encrypt(v: String): ByteArray? =
        runCatching {
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.ENCRYPT_MODE, existingKey() ?: newKey())
            val iv = c.iv
            require(iv.size == 12)
            byteArrayOf(SEALED) + iv + c.doFinal(v.toByteArray(Charsets.UTF_8))
        }.getOrNull()

    private fun existingKey(): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        return (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
    }

    private fun newKey(): SecretKey {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    companion object {
        private const val TAG = "AuvalysSpotify"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "auvalys_spotify_session"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val PLAIN: Byte = 0
        private const val SEALED: Byte = 1

        fun keyOf(cookie: String): String =
            MessageDigest.getInstance("SHA-256").digest(cookie.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }
}
