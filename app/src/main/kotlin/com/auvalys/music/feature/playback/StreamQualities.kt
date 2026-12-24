package com.auvalys.music.feature.playback

import androidx.datastore.preferences.core.stringPreferencesKey
import com.auvalys.engine.model.AudioFormat
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.core.settings.Prefs

/**
 * Which of YouTube's audio streams to take for a [StreamQuality] (FEATURES 14.15). Opus comes first (better sound at
 * the same size); AAC only when a song has no Opus stream.
 */
object QualityPick {
    /** Sedang takes the largest stream up to this many bits per second (YouTube's middle Opus stream is about 70 kbps). */
    const val MEDIUM_MAX_BPS = 110_000

    fun pick(formats: List<AudioFormat>, quality: StreamQuality): AudioFormat? {
        val pool = formats.filter { it.isOpus }.ifEmpty { formats }
        return when (quality) {
            StreamQuality.HIGH -> pool.maxByOrNull { it.bitrate }
            StreamQuality.MEDIUM -> pool.filter { it.bitrate in 1..MEDIUM_MAX_BPS }.maxByOrNull { it.bitrate } ?: pool.minByOrNull { it.bitrate }
            StreamQuality.LOW -> pool.minByOrNull { it.bitrate }
        }
    }

    /** Data saver applies now: on every network, or only on mobile data while [metered]. */
    fun saverApplies(dataSaver: Boolean, saverMobileOnly: Boolean, metered: Boolean): Boolean = dataSaver && (!saverMobileOnly || metered)

    /** The quality in force now: data saver means Hemat; otherwise the choice for mobile data or for Wi-Fi. */
    fun effective(wifi: StreamQuality, mobile: StreamQuality, dataSaver: Boolean, saverMobileOnly: Boolean, metered: Boolean): StreamQuality =
        when {
            saverApplies(dataSaver, saverMobileOnly, metered) -> StreamQuality.LOW
            metered -> mobile
            else -> wifi
        }
}

/**
 * Moves the old single "Kualitas audio" (Otomatis / Tinggi / Rendah) to the three new choices once: Otomatis keeps the
 * defaults (Tinggi everywhere since beta 49; mobile data was Sedang before), Tinggi means Tinggi everywhere, Rendah means
 * Hemat everywhere. A new key the user already set is never overwritten.
 */
object QualityMigration {
    /** The new values for an old stored name, as (Wi-Fi, mobile data, downloads); null = keep the defaults. */
    fun mapOld(old: String?): Triple<StreamQuality, StreamQuality, StreamQuality>? =
        when (old) {
            AudioQuality.HIGH.name -> Triple(StreamQuality.HIGH, StreamQuality.HIGH, StreamQuality.HIGH)
            AudioQuality.LOW.name -> Triple(StreamQuality.LOW, StreamQuality.LOW, StreamQuality.LOW)
            else -> null
        }

    suspend fun run(prefs: Prefs) {
        val oldKey = stringPreferencesKey(PlaybackPrefs.Quality.name)
        prefs.update { p ->
            if (!p.contains(oldKey)) return@update
            mapOld(p[oldKey])?.let { (wifi, mobile, download) ->
                fun put(pref: Pref<StreamQuality>, v: StreamQuality) {
                    if (!p.contains(stringPreferencesKey(pref.name))) p[stringPreferencesKey(pref.name)] = v.name
                }
                put(PlaybackPrefs.QualityWifi, wifi)
                put(PlaybackPrefs.QualityMobile, mobile)
                put(PlaybackPrefs.QualityDownload, download)
            }
            p.remove(oldKey)
        }
    }
}
