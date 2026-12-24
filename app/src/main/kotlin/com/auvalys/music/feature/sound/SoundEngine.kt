package com.auvalys.music.feature.sound

import com.auvalys.music.AppGraph
import com.auvalys.music.feature.sound.eq.EqConfig
import com.auvalys.music.feature.sound.eq.EqStore
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Settings every [SoundChain] reads (one chain per player: the main player and the crossfade partner share them).
 * Written on the main thread, read on the audio threads once per buffer.
 */
object SoundEngine {
    @Volatile var eq: EqConfig? = null
        private set
    @Volatile var eqVersion = 0L
        private set
    @Volatile var style: SoundStyle = SoundStyle.NORMAL
        internal set
    @Volatile var normalization = true
        private set
    @Volatile var targetLufs = LoudnessLevel.AGGRESSIVE.lufs
        private set
    @Volatile var normalizationOffOnSpeaker = false
        private set

    /** Normalization in force now: on, and not stepped aside for the phone's speaker (b67). */
    fun normalizationActive(): Boolean = normalization && !(normalizationOffOnSpeaker && com.auvalys.music.playback.OutputRoute.speaker)

    /** YouTube's loudness value (dB relative to its reference) per song, when known. */
    private val loudness = ConcurrentHashMap<String, Double>()

    private var started = false

    fun start(graph: AppGraph) {
        if (started) return
        started = true
        graph.scope.launch {
            EqStore.playing.collect { c ->
                eq = c
                eqVersion++
            }
        }
        graph.scope.launch {
            combine(graph.prefs.flow(SoundPrefs.Normalization), graph.prefs.flow(SoundPrefs.Loudness)) { on, level -> on to level }
                .collect { (on, level) ->
                    normalization = on
                    targetLufs = level.lufs
                }
        }
        graph.scope.launch { graph.prefs.flow(SoundPrefs.Style).collect { style = it } }
        graph.scope.launch { graph.prefs.flow(SoundPrefs.NormalizationOffOnSpeaker).collect { normalizationOffOnSpeaker = it } }
    }

    fun rememberLoudness(mediaId: String, db: Double?) {
        if (db != null && db.isFinite()) loudness[mediaId] = db
    }

    fun loudnessOf(mediaId: String): Double? = loudness[mediaId]

    /**
     * Normalization gain for [mediaId] in dB, or 0 when the song plays untouched (normalization off, phone files, no
     * loudness value). Measured = YouTube's relative loudness value - 7 (the perceptual value is not given by the
     * clients in use); gain = target - measured, limited to -15 ... +6 dB.
     */
    fun gainDb(mediaId: String?): Double {
        if (!normalizationActive() || mediaId == null) return 0.0
        val db = loudness[mediaId] ?: return 0.0
        val measured = db - 7.0
        return (targetLufs - measured).coerceIn(-15.0, 6.0)
    }
}
