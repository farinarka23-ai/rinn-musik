package com.auvalys.music.feature.live

import android.content.Context
import com.auvalys.music.playback.AtomicFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/**
 * The feature's own files under `files/live/` (never the Room database): the blocked users (`blocked.json`, also sent
 * to the server with `user.block`) and small settings (`state.json`: chat rules accepted, "Usulan masuk otomatis").
 */
internal object LiveStore {
    const val DIR = "live"
    private const val BLOCKED = "blocked.json"
    private const val STATE = "state.json"

    @Serializable
    data class Blocked(val id: String, val username: String? = null)

    @Serializable
    data class State(val rulesAccepted: Boolean = false, val autoAdd: Boolean = true)

    private val lock = Mutex()

    @Volatile private var loaded = false

    private val _blocked = MutableStateFlow<List<Blocked>>(emptyList())
    val blocked: StateFlow<List<Blocked>> = _blocked

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private fun dir(context: Context) = File(context.filesDir, DIR)

    suspend fun load(context: Context) {
        if (loaded) return
        lock.withLock {
            if (loaded) return
            withContext(Dispatchers.IO) {
                _blocked.value = AtomicFiles.read(File(dir(context), BLOCKED))?.let { t -> runCatching { LiveFrames.json.decodeFromString(ListSerializer(Blocked.serializer()), t) }.getOrNull() }.orEmpty()
                _state.value = AtomicFiles.read(File(dir(context), STATE))?.let { t -> runCatching { LiveFrames.json.decodeFromString(State.serializer(), t) }.getOrNull() } ?: State()
            }
            loaded = true
        }
    }

    suspend fun block(context: Context, id: String, username: String?) {
        load(context)
        if (_blocked.value.any { it.id == id }) return
        val next = (_blocked.value + Blocked(id, username)).takeLast(500)
        _blocked.value = next
        withContext(Dispatchers.IO) { runCatching { AtomicFiles.write(File(dir(context), BLOCKED), LiveFrames.json.encodeToString(ListSerializer(Blocked.serializer()), next)) } }
    }

    suspend fun setState(context: Context, change: (State) -> State) {
        load(context)
        val next = change(_state.value)
        _state.value = next
        withContext(Dispatchers.IO) { runCatching { AtomicFiles.write(File(dir(context), STATE), LiveFrames.json.encodeToString(State.serializer(), next)) } }
    }

    /** Everything of the feature here (the identity was deleted). */
    suspend fun wipe(context: Context) {
        withContext(Dispatchers.IO) { runCatching { dir(context).deleteRecursively() } }
        _blocked.value = emptyList()
        _state.value = State()
        loaded = true
    }
}
