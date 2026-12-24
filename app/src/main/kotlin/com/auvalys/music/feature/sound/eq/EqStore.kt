package com.auvalys.music.feature.sound.eq

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.music.core.settings.Prefs
import com.auvalys.music.feature.sound.SoundPrefs
import com.auvalys.music.playback.AtomicFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Which curve the equalizer plays when it is on. */
@Serializable
sealed interface EqActive {
    @Serializable
    data object Slider : EqActive

    @Serializable
    data class Profile(val id: String) : EqActive
}

@Serializable
data class EqData(
    val sliderGains: List<Double> = List(10) { 0.0 },
    val active: EqActive = EqActive.Slider,
    /** Newest first. */
    val userPresets: List<EqUserPreset> = emptyList(),
    /** Newest first. */
    val profiles: List<EqProfile> = emptyList(),
)

/**
 * The equalizer's stored curves and the one that plays. Kept in `files/eq/eq.json` (written atomically); the on/off
 * switch is [SoundPrefs.EqEnabled]. All functions may be called from the main thread.
 */
object EqStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _data = MutableStateFlow(EqData())
    private var file: File? = null
    private var prefs: Prefs? = null
    private var pendingSave: Job? = null
    @Volatile private var loaded = false

    val data: StateFlow<EqData> = _data.asStateFlow()

    private val enabledFlow = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = enabledFlow.asStateFlow()

    /** What the audio engine should play; null = equalizer off. */
    val playing: StateFlow<EqConfig?> =
        combine(_data, enabledFlow) { d, on -> if (!on) null else configOf(d) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    fun init(context: Context, graph: AppGraph) {
        if (file != null) return
        val f = File(context.filesDir, "eq/eq.json")
        file = f
        prefs = graph.prefs
        scope.launch {
            runCatching { AtomicFiles.read(f)?.let { _data.value = json.decodeFromString(EqData.serializer(), it) } }
            loaded = true
            graph.prefs.flow(SoundPrefs.EqEnabled).collect { enabledFlow.value = it }
        }
    }

    fun configOf(d: EqData): EqConfig? =
        when (val a = d.active) {
            EqActive.Slider -> EqMath.sliderConfig(d.sliderGains)
            is EqActive.Profile -> d.profiles.firstOrNull { it.id == a.id }?.config()
        }

    /** "Use equalizer": turning it on plays the 10-band curve as last set. */
    fun setEnabled(on: Boolean) {
        if (on) _data.update { it.copy(active = EqActive.Slider) }
        enabledFlow.value = on
        prefs?.put(SoundPrefs.EqEnabled, on)
        save(0)
    }

    /** Slider moves: heard at once, saved 250 ms after the last move. The slider curve becomes active. */
    fun setSliderGains(gains: List<Double>) {
        _data.update { it.copy(sliderGains = gains.map { g -> g.coerceIn(-SLIDER_MAX_DB, SLIDER_MAX_DB) }, active = EqActive.Slider) }
        ensureOn()
        save(250)
    }

    /** A preset tap: becomes the slider curve and is saved at once. */
    fun applyPreset(gains: List<Double>) {
        _data.update { it.copy(sliderGains = gains, active = EqActive.Slider) }
        ensureOn()
        save(0)
    }

    fun saveUserPreset(name: String) {
        val n = name.trim().take(24)
        if (n.isEmpty()) return
        _data.update { d ->
            d.copy(userPresets = listOf(EqUserPreset(n, d.sliderGains, System.currentTimeMillis())) + d.userPresets.filter { it.name != n })
        }
        save(0)
    }

    fun deleteUserPreset(name: String) {
        _data.update { d -> d.copy(userPresets = d.userPresets.filter { it.name != name }) }
        save(0)
    }

    /** Adds or replaces (same name and origin) a profile; it is not activated. */
    fun addProfile(name: String, preampDb: Double, bands: List<EqBand>, origin: String, meta: Map<String, String> = emptyMap()): EqProfile {
        val existing = _data.value.profiles.firstOrNull { it.name == name && it.origin == origin }
        val p = EqProfile(existing?.id ?: UUID.randomUUID().toString(), name, preampDb, bands, origin, System.currentTimeMillis(), meta)
        _data.update { d -> d.copy(profiles = listOf(p) + d.profiles.filter { it.id != p.id }) }
        save(0)
        return p
    }

    /** Picking a profile makes it the only active curve. */
    fun activateProfile(id: String) {
        _data.update { it.copy(active = EqActive.Profile(id)) }
        ensureOn()
        save(0)
    }

    /** Deleting the active profile turns the equalizer off. */
    fun deleteProfile(id: String) {
        val wasActive = (_data.value.active as? EqActive.Profile)?.id == id
        _data.update { d -> d.copy(profiles = d.profiles.filter { it.id != id }, active = if (wasActive) EqActive.Slider else d.active) }
        if (wasActive) {
            enabledFlow.value = false
            prefs?.put(SoundPrefs.EqEnabled, false)
        }
        save(0)
    }

    /**
     * Akun Auvalys restore: adds the own presets (by name) and profiles (by id) of [other] that are missing here; with
     * [curve] (the backup's settings are restored) also its 10-band curve and the curve that plays. The on/off switch is
     * a setting ([SoundPrefs.EqEnabled]) and comes with the settings.
     */
    fun mergeFrom(other: EqData, curve: Boolean) {
        _data.update { d ->
            val presets = d.userPresets + other.userPresets.filter { p -> p.name.isNotBlank() && d.userPresets.none { it.name == p.name } }
            val profiles = d.profiles + other.profiles.filter { p -> p.id.isNotBlank() && d.profiles.none { it.id == p.id } }
            if (!curve) {
                d.copy(userPresets = presets, profiles = profiles)
            } else {
                val gains = other.sliderGains.takeIf { it.size == d.sliderGains.size }?.map { it.coerceIn(-SLIDER_MAX_DB, SLIDER_MAX_DB) } ?: d.sliderGains
                val active = other.active.takeIf { a -> a !is EqActive.Profile || profiles.any { it.id == a.id } } ?: d.active
                d.copy(sliderGains = gains, active = active, userPresets = presets, profiles = profiles)
            }
        }
        save(0)
    }

    private fun ensureOn() {
        if (!enabledFlow.value) {
            enabledFlow.value = true
            prefs?.put(SoundPrefs.EqEnabled, true)
        }
    }

    private fun save(delayMs: Long) {
        val f = file ?: return
        pendingSave?.cancel()
        pendingSave =
            scope.launch {
                if (delayMs > 0) delay(delayMs)
                if (!loaded) return@launch
                runCatching { AtomicFiles.write(f, json.encodeToString(EqData.serializer(), _data.value)) }
            }
    }
}
