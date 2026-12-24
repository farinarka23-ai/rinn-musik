package com.auvalys.music.feature.playlists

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
import java.io.File

/**
 * Which of the user's playlists are shared right now: the playlist's key ([PlaylistShareJson.keyOf]) -> its code, as
 * the last upload or the last `GET /v1/users/me/playlists` said. One small file, `files/playlist_share/shared.json`
 * (never the Room database, whose schema must not change). The file names the account it belongs to: after signing out
 * or into another account its entries do not count (the server's list is read again then). The folder is left out of
 * device transfers like the other server state.
 */
internal object PlaylistShareStore {
    const val DIR = "playlist_share"
    private const val FILE = "shared.json"

    @Serializable
    data class Entry(val code: String, val title: String = "", val count: Int = 0, val updated: Long = 0L)

    @Serializable
    data class Data(val user: String = "", val entries: Map<String, Entry> = emptyMap())

    private val _state = MutableStateFlow<Map<String, Entry>>(emptyMap())

    /** key -> entry of the signed-in account (empty before [load] and without an identity). */
    val state: StateFlow<Map<String, Entry>> = _state

    private val lock = Mutex()

    @Volatile private var loadedFor: String? = null

    // ---- pure parts (tested)

    fun encode(data: Data): String = PlaylistShareJson.json.encodeToString(Data.serializer(), data)

    /** The file's text; an empty [Data] when it is missing or broken. */
    fun decode(text: String?): Data =
        text?.takeIf { it.isNotBlank() && it.length < 2_000_000 }?.let { runCatching { PlaylistShareJson.json.decodeFromString(Data.serializer(), it) }.getOrNull() }
            ?.let { d -> d.copy(entries = d.entries.filter { (k, e) -> PlaylistShareJson.validId(k) && e.code.isNotBlank() }) }
            ?: Data()

    /** The entries of [file] that belong to [user] (none for another account or no account). */
    fun readFile(file: File, user: String?): Map<String, Entry> {
        if (user.isNullOrEmpty()) return emptyMap()
        val data = decode(AtomicFiles.read(file))
        return if (data.user == user) data.entries else emptyMap()
    }

    fun writeFile(file: File, user: String, entries: Map<String, Entry>) {
        if (entries.isEmpty()) {
            file.delete()
            return
        }
        AtomicFiles.write(file, encode(Data(user, entries)))
    }

    // ---- the app's copy

    private fun file(context: Context) = File(File(context.filesDir, DIR), FILE)

    private suspend fun user(context: Context): String? = SocialIdentity.current(context)?.id

    /** Reads the file for the current identity (again after the identity changed). Call from anywhere. */
    suspend fun load(context: Context): Map<String, Entry> {
        val user = user(context)
        if (user != null && user == loadedFor) return _state.value
        return lock.withLock {
            val map = withContext(Dispatchers.IO) { readFile(file(context), user) }
            loadedFor = user
            _state.value = map
            map
        }
    }

    private suspend fun change(context: Context, block: (Map<String, Entry>) -> Map<String, Entry>) {
        load(context)
        val user = user(context) ?: return
        lock.withLock {
            val next = block(_state.value)
            if (next == _state.value) return@withLock
            withContext(Dispatchers.IO) { writeFile(file(context), user, next) }
            _state.value = next
        }
    }

    suspend fun put(context: Context, key: String, entry: Entry) = change(context) { it + (key to entry) }

    suspend fun remove(context: Context, key: String) = change(context) { it - key }

    /** The server's own list replaces what the phone thought. */
    suspend fun replace(context: Context, mine: List<MyShared>) =
        change(context) { _ -> mine.associate { it.key to Entry(it.code, it.title, it.count, it.updated) } }
}
