package com.auvalys.music.core.settings

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * A typed setting. Declare settings next to the feature that uses them, e.g.
 * `val CrossfadeSeconds = Pref.int("crossfade_seconds", 0)`. Keys are stored as they are; never rename one.
 */
class Pref<T> private constructor(
    val name: String,
    val default: T,
    internal val read: (Preferences) -> T,
    internal val write: (androidx.datastore.preferences.core.MutablePreferences, T) -> Unit,
) {
    companion object {
        fun bool(name: String, default: Boolean) = simple(booleanPreferencesKey(name), default)

        fun int(name: String, default: Int) = simple(intPreferencesKey(name), default)

        fun long(name: String, default: Long) = simple(longPreferencesKey(name), default)

        fun float(name: String, default: Float) = simple(floatPreferencesKey(name), default)

        fun string(name: String, default: String) = simple(stringPreferencesKey(name), default)

        fun stringSet(name: String, default: Set<String>) = simple(stringSetPreferencesKey(name), default)

        /** A nullable string (absent = null). */
        fun optString(name: String): Pref<String?> {
            val key = stringPreferencesKey(name)
            return Pref(name, null, { it[key] }, { p, v -> if (v == null) p.remove(key) else p[key] = v })
        }

        /** An enum stored by its name; unknown names fall back to [default]. */
        inline fun <reified E : Enum<E>> enum(name: String, default: E): Pref<E> = enumOf(name, default, enumValues<E>())

        fun <E : Enum<E>> enumOf(name: String, default: E, values: Array<E>): Pref<E> {
            val key = stringPreferencesKey(name)
            return Pref(name, default, { p -> p[key]?.let { s -> values.firstOrNull { it.name == s } } ?: default }, { p, v -> p[key] = v.name })
        }

        private fun <T : Any> simple(key: Preferences.Key<T>, default: T): Pref<T> =
            Pref(key.name, default, { it[key] ?: default }, { p, v -> p[key] = v })
    }
}

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore("settings")

/** All settings. Readable from Compose ([state]), from coroutines ([flow]) and synchronously ([now]) in services. */
class Prefs(context: Context) {
    private val store = context.applicationContext.settingsStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Latest snapshot; the first read waits for the file once, afterwards it is always in memory. */
    val snapshot: StateFlow<Preferences?> = store.data.stateIn(scope, SharingStarted.Eagerly, null)

    fun <T> flow(pref: Pref<T>): Flow<T> = store.data.map { pref.read(it) }.distinctUntilChanged()

    fun <T> now(pref: Pref<T>): T {
        val p = snapshot.value ?: runBlocking { store.data.first() }
        return pref.read(p)
    }

    suspend fun <T> set(pref: Pref<T>, value: T) {
        store.edit { pref.write(it, value) }
    }

    fun <T> put(pref: Pref<T>, value: T) {
        scope.launch { set(pref, value) }
    }

    /** Several writes and removals in one step (a migration that moves settings to new keys). */
    suspend fun update(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        store.edit(block)
    }

    /**
     * The snapshot mirrored into Compose state once for the whole app, so [state] needs no coroutine or flow collector
     * of its own: rows and cards in scrolling lists read settings without starting a collector per item.
     */
    private val composeSnapshot: androidx.compose.runtime.MutableState<Preferences?> = androidx.compose.runtime.mutableStateOf(snapshot.value)

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch { snapshot.collect { composeSnapshot.value = it } }
    }

    @Composable
    fun <T> state(pref: Pref<T>): State<T> =
        remember(pref) { androidx.compose.runtime.derivedStateOf { composeSnapshot.value?.let { pref.read(it) } ?: pref.default } }
}
