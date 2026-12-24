package com.auvalys.music.feature.social

import android.content.Context
import android.util.Log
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
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The user on the app's own server (srv.auvalys.id, TITIK-TEMU.md section 2, DENGAR-BERSAMA.md section 1): an id, a
 * display name, this device's secret session token (given at the Google sign-in of Akun Auvalys, SATU-AKUN.md; older
 * builds registered anonymous users), and for Dengar Bersama and Obrolan umum a unique [username] (null until chosen)
 * and the [role] ("user" or "admin"), and the profile photo's link ([avatar], server 0.5.0, DENGAR-BERSAMA-2.md 2.1;
 * null = no photo). [token] is internal and never part of [toString], so it can never reach a log line by accident.
 */
class SocialUser(
    val id: String,
    val name: String,
    internal val token: String,
    val createdAt: Long,
    val username: String? = null,
    val role: String = ROLE_USER,
    val avatar: String? = null,
) {
    val admin: Boolean get() = role == ROLE_ADMIN

    fun with(name: String = this.name, username: String? = this.username, role: String = this.role, avatar: String? = this.avatar): SocialUser =
        SocialUser(id, name, token, createdAt, username, role, avatar)

    override fun toString(): String = "SocialUser(id=$id)"

    companion object {
        const val ROLE_USER = "user"
        const val ROLE_ADMIN = "admin"
    }
}

/**
 * Where the identity lives: `files/social/identity.json`, app-private. The folder is excluded from Android backup and
 * device transfer (`res/xml/data_extraction_rules.xml`) and is never part of the app's own backup file (that file
 * holds only the database, the settings and the playlist covers, see feature/backup). Nothing here is ever logged.
 */
object SocialIdentity {
    private const val TAG = "AuvalysSocial"
    const val DIR = "social"
    private const val FILE = "identity.json"

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private class Stored(
        val id: String,
        val name: String,
        val token: String,
        val createdAt: Long = 0L,
        val username: String? = null,
        val role: String = SocialUser.ROLE_USER,
        val avatar: String? = null,
    )

    private val _state = MutableStateFlow<SocialUser?>(null)

    /** The current user (null = not registered, or not read yet: call [current] before deciding anything). */
    val state: StateFlow<SocialUser?> = _state

    private val lock = Mutex()

    @Volatile private var loaded = false

    private val wipeListeners = CopyOnWriteArrayList<suspend (Context) -> Unit>()

    /** Called (off the main thread) after the identity was removed: deleted by the user, or unknown to the server. */
    fun onWipe(listener: suspend (Context) -> Unit) {
        wipeListeners += listener
    }

    /** The stored user, read from the file the first time (off the main thread). */
    suspend fun current(context: Context): SocialUser? {
        if (!loaded) {
            lock.withLock {
                if (!loaded) {
                    _state.value = withContext(Dispatchers.IO) { decode(AtomicFiles.read(file(context))) }
                    loaded = true
                }
            }
        }
        return _state.value
    }

    /** Stores [user] (after registration or a name change). */
    suspend fun save(context: Context, user: SocialUser) {
        lock.withLock {
            withContext(Dispatchers.IO) { AtomicFiles.write(file(context), encode(user)) }
            _state.value = user
            loaded = true
        }
    }

    /** Forgets the identity on this phone (the server side is "Hapus akun" of Akun Auvalys) and tells the features. */
    suspend fun wipe(context: Context) {
        lock.withLock {
            withContext(Dispatchers.IO) { runCatching { File(context.filesDir, DIR).deleteRecursively() } }
            _state.value = null
            loaded = true
        }
        withContext(Dispatchers.IO) {
            for (l in wipeListeners) runCatching { l(context.applicationContext) }.onFailure { Log.w(TAG, "wipe listener failed: ${it.javaClass.simpleName}") }
        }
    }

    /**
     * Akun Auvalys (AKUN-AUVALYS.md section 3): stores the identity the server gave at a Google sign-in, with this
     * device's own session token, in place of the stored one. When it is another user than before (the phone's
     * anonymous identity was merged into the account, or another account), the features first forget what they kept
     * of the old one (the [onWipe] listeners run; the new identity is already stored then).
     */
    suspend fun adopt(
        context: Context,
        id: String,
        name: String,
        token: String,
        createdAt: Long,
        username: String? = null,
        role: String? = null,
        avatar: String? = null,
    ): SocialUser {
        val before = current(context)
        // the account's username, role and photo come along (Dengar Bersama needs them; a new phone gets them back)
        val user = SocialUser(id, name, token, createdAt, username?.takeIf { it.isNotBlank() }, role?.takeIf { it.isNotBlank() } ?: SocialUser.ROLE_USER, Avatars.clean(avatar))
        save(context, user)
        if (before != null && before.id != id) {
            withContext(Dispatchers.IO) {
                for (l in wipeListeners) runCatching { l(context.applicationContext) }.onFailure { Log.w(TAG, "wipe listener failed: ${it.javaClass.simpleName}") }
            }
        }
        return user
    }

    private fun file(context: Context) = File(File(context.filesDir, DIR), FILE)

    /** The file's text for [user]. */
    fun encode(user: SocialUser): String = json.encodeToString(Stored.serializer(), Stored(user.id, user.name, user.token, user.createdAt, user.username, user.role, user.avatar))

    /** The user in a file's [text]; null when it is missing, broken or incomplete. */
    fun decode(text: String?): SocialUser? {
        if (text.isNullOrBlank()) return null
        val s = runCatching { json.decodeFromString(Stored.serializer(), text) }.getOrNull() ?: return null
        if (s.id.isBlank() || s.token.isBlank()) return null
        return SocialUser(s.id, s.name, s.token, s.createdAt, s.username?.takeIf { it.isNotBlank() }, s.role.ifBlank { SocialUser.ROLE_USER }, Avatars.clean(s.avatar))
    }
}
