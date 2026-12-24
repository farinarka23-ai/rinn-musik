package com.auvalys.music.feature.account.auvalys

import android.content.Context
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.playback.AtomicFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * The phone's side of the signed-in Akun Auvalys and of its backups. The session token itself is the identity's
 * (feature/social, `files/social/identity.json`); the e-mail is only shown on this phone and never sent anywhere.
 */
@Serializable
internal data class AccountState(
    val userId: String,
    val name: String = "",
    val email: String? = null,
    /** The Google profile picture (a googleusercontent.com https link the server passed through at the sign-in). */
    val picture: String? = null,
    val signedInAt: Long = 0L,
    /**
     * Automatic backups may run: the account had no backup, its newest one came from this install, or the user restored
     * it or chose "Nanti". Until then the account's backup of another phone is never pushed out by this one.
     */
    val decided: Boolean = false,
    /** When this phone last uploaded a backup. */
    val lastUploadAt: Long = 0L,
    /** The newest backup of the account (this phone's or another one's), for "Terakhir dicadangkan". */
    val lastBackupAt: Long = 0L,
    val lastBackupId: String? = null,
    /** The JSON hash of the last backup this phone uploaded (an unchanged library is not sent again). */
    val lastHash: String? = null,
    /** The data's marks when it was last backed up. */
    val base: CloudMarks? = null,
    val failedAt: Long = 0L,
    val quietUntil: Long = 0L,
    /**
     * When the username can be changed again (the server allows one change in 30 days): known after setting it here or
     * from a "too soon" answer; 0 = not known.
     */
    val usernameNextAt: Long = 0L,
    /** When the profile's stats were last sent (or found unchanged), DENGAR-BERSAMA-2.md 3.1. */
    val statsSentAt: Long = 0L,
    /** The hash of the stats last sent (without their time), so unchanged stats are not sent again. */
    val statsHash: String? = null,
    /** "Tampilkan statistik di profil" as last sent; null = never sent. */
    val statsShared: Boolean? = null,
)

/** A sign-in started in the browser: the state and the PKCE verifier (kept for the case the app's process dies). */
@Serializable
internal data class PendingLogin(val state: String, val verifier: String, val at: Long)

/**
 * `files/account/`: `account.json` ([AccountState]), `device.json` (a random id of this install, written into the
 * backups so the app knows its own), `pending.json` (a started sign-in). The folder is left out of device transfers
 * (res/xml/data_extraction_rules.xml); a new phone signs in again. Nothing here is logged.
 */
internal object AccountStore {
    const val DIR = "account"
    private const val STATE = "account.json"
    private const val DEVICE = "device.json"
    private const val PENDING = "pending.json"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    @Serializable
    private class Device(val id: String)

    private val _state = MutableStateFlow<AccountState?>(null)

    /** The signed-in account as this phone knows it (read [load] first). */
    val state: StateFlow<AccountState?> = _state

    private val lock = Mutex()

    @Volatile private var loaded = false

    @Volatile private var device: String? = null

    private fun dir(context: Context) = File(context.applicationContext.filesDir, DIR)

    suspend fun load(context: Context): AccountState? {
        if (!loaded) {
            lock.withLock {
                if (!loaded) {
                    _state.value = withContext(Dispatchers.IO) { decode(AtomicFiles.read(File(dir(context), STATE))) }
                    loaded = true
                }
            }
        }
        return _state.value
    }

    /** Signed in: an account is stored and the identity is still the account's user. */
    fun signedIn(): Boolean {
        val s = _state.value ?: return false
        return SocialIdentity.state.value?.id == s.userId
    }

    suspend fun save(context: Context, s: AccountState) {
        lock.withLock {
            withContext(Dispatchers.IO) { AtomicFiles.write(File(dir(context), STATE), json.encodeToString(AccountState.serializer(), s)) }
            _state.value = s
            loaded = true
        }
    }

    /** Changes the stored account; nothing happens while none is stored. */
    suspend fun update(context: Context, change: (AccountState) -> AccountState): AccountState? {
        load(context)
        return lock.withLock {
            val cur = _state.value ?: return@withLock null
            val next = change(cur)
            if (next != cur) withContext(Dispatchers.IO) { AtomicFiles.write(File(dir(context), STATE), json.encodeToString(AccountState.serializer(), next)) }
            _state.value = next
            next
        }
    }

    /** Forgets the account on this phone (the install's id stays). */
    suspend fun clear(context: Context) {
        lock.withLock {
            withContext(Dispatchers.IO) {
                File(dir(context), STATE).delete()
                File(dir(context), PENDING).delete()
            }
            _state.value = null
            loaded = true
        }
    }

    /** This install's random id (made the first time). */
    suspend fun device(context: Context): String {
        device?.let { return it }
        return withContext(Dispatchers.IO) {
            val f = File(dir(context), DEVICE)
            val stored = AtomicFiles.read(f)?.let { runCatching { json.decodeFromString(Device.serializer(), it).id }.getOrNull() }?.takeIf { it.isNotBlank() }
            val id = stored ?: UUID.randomUUID().toString().also { AtomicFiles.write(f, json.encodeToString(Device.serializer(), Device(it))) }
            device = id
            id
        }
    }

    suspend fun savePending(context: Context, p: PendingLogin) = withContext(Dispatchers.IO) { AtomicFiles.write(File(dir(context), PENDING), json.encodeToString(PendingLogin.serializer(), p)) }

    /** The started sign-in, removed from the file (a code is used once). */
    suspend fun takePending(context: Context): PendingLogin? =
        withContext(Dispatchers.IO) {
            val f = File(dir(context), PENDING)
            val p = AtomicFiles.read(f)?.let { runCatching { json.decodeFromString(PendingLogin.serializer(), it) }.getOrNull() }
            f.delete()
            p
        }

    /** The started sign-in as it is on disk, left there (a link that is not its answer must not use it up). */
    suspend fun peekPending(context: Context): PendingLogin? =
        withContext(Dispatchers.IO) {
            AtomicFiles.read(File(dir(context), PENDING))?.let { runCatching { json.decodeFromString(PendingLogin.serializer(), it) }.getOrNull() }
        }

    suspend fun dropPending(context: Context) = withContext(Dispatchers.IO) { File(dir(context), PENDING).delete() }

    fun decode(text: String?): AccountState? {
        if (text.isNullOrBlank()) return null
        return runCatching { json.decodeFromString(AccountState.serializer(), text) }.getOrNull()?.takeIf { it.userId.isNotBlank() }
    }
}
