package com.auvalys.music.feature.sound.eq

import com.auvalys.music.R
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Filter types of an equalizer band (the AutoEQ / Equalizer APO names in brackets). */
@Serializable
enum class FilterType {
    /** Peaking (PK): uses Q. */
    PEAK,
    /** Low shelf (LSC): slope S = 1, Q ignored. */
    LOW_SHELF,
    /** High shelf (HSC): slope S = 1, Q ignored. */
    HIGH_SHELF,
    /** Low pass (LPQ): a real low-pass, gain ignored. */
    LOW_PASS,
    /** High pass (HPQ): a real high-pass, gain ignored. */
    HIGH_PASS,
}

@Serializable
data class EqBand(
    val type: FilterType = FilterType.PEAK,
    val freqHz: Double,
    val gainDb: Double = 0.0,
    val q: Double = SLIDER_Q,
    val enabled: Boolean = true,
)

/** What the audio engine plays: a preamp and a list of filters. An empty band list with 0 dB preamp is "flat". */
@Serializable
data class EqConfig(val preampDb: Double, val bands: List<EqBand>) {
    val isFlat: Boolean
        get() =
            abs(preampDb) < 1e-6 &&
                bands.none { b ->
                    b.enabled && (b.type == FilterType.LOW_PASS || b.type == FilterType.HIGH_PASS || abs(b.gainDb) > 1e-6)
                }
}

/** A headphone or file profile (imported ParametricEQ text or an AutoEQ download). */
@Serializable
data class EqProfile(
    val id: String,
    val name: String,
    val preampDb: Double,
    val bands: List<EqBand>,
    /** "file" or "autoeq". */
    val origin: String,
    val createdAt: Long,
    /** Other "key: value" lines of the file, kept as they were. */
    val meta: Map<String, String> = emptyMap(),
) {
    fun config() = EqConfig(preampDb, bands)
}

/** A user preset of the 10-band slider equalizer. */
@Serializable
data class EqUserPreset(val name: String, val gains: List<Double>, val createdAt: Long)

const val SLIDER_Q = 1.3

/** The 10 slider bands, 31 Hz to 16 kHz. */
val SLIDER_FREQS = doubleArrayOf(31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)

const val SLIDER_MAX_DB = 12.0

class BuiltInPreset(val label: Int, val gains: DoubleArray)

/** Built-in presets (dB per band, 31 Hz -> 16 kHz). */
val BUILT_IN_PRESETS =
    listOf(
        BuiltInPreset(R.string.sound_eq_preset_flat, doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)),
        BuiltInPreset(R.string.sound_eq_preset_bass, doubleArrayOf(6.0, 5.0, 3.5, 1.5, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)),
        BuiltInPreset(R.string.sound_eq_preset_treble, doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 2.5, 4.0, 5.0, 5.5)),
        BuiltInPreset(R.string.sound_eq_preset_vocals, doubleArrayOf(-2.0, -2.0, -1.0, 0.0, 1.5, 3.0, 3.5, 2.5, 0.5, -0.5)),
        BuiltInPreset(R.string.sound_eq_preset_pop, doubleArrayOf(-1.0, 1.0, 2.5, 3.0, 2.0, 0.0, -1.0, -1.0, -0.5, -0.5)),
        BuiltInPreset(R.string.sound_eq_preset_rock, doubleArrayOf(4.5, 3.5, 2.5, 1.0, -1.0, -1.0, 1.0, 3.0, 4.0, 4.5)),
        BuiltInPreset(R.string.sound_eq_preset_jazz, doubleArrayOf(3.0, 2.0, 1.0, 1.5, -1.5, -1.5, 0.0, 1.0, 2.5, 3.5)),
        BuiltInPreset(R.string.sound_eq_preset_classical, doubleArrayOf(3.0, 2.0, 1.0, 0.5, -0.5, -0.5, 0.0, 1.0, 2.0, 3.0)),
        BuiltInPreset(R.string.sound_eq_preset_dance, doubleArrayOf(5.5, 4.5, 2.0, 0.0, -1.5, -1.0, 1.0, 3.0, 4.0, 4.5)),
        BuiltInPreset(R.string.sound_eq_preset_hiphop, doubleArrayOf(5.0, 4.5, 3.0, 2.0, -0.5, -1.0, 1.0, -0.5, 1.5, 2.5)),
        BuiltInPreset(R.string.sound_eq_preset_acoustic, doubleArrayOf(2.5, 2.5, 1.5, 1.0, 1.5, 1.5, 2.5, 2.5, 2.0, 1.0)),
        BuiltInPreset(R.string.sound_eq_preset_low_volume, doubleArrayOf(5.0, 3.5, 1.5, 0.0, 0.0, 0.0, 0.0, 1.0, 2.5, 3.5)),
    )

/** Tone groups of the easy sliders: Bass = bands 1-4, Vocals = 5-7, Treble = 8-10 (0-based index ranges). */
enum class ToneGroup(val bands: IntRange, val label: Int) {
    BASS(0..3, R.string.sound_eq_tone_bass),
    VOCALS(4..6, R.string.sound_eq_tone_vocals),
    TREBLE(7..9, R.string.sound_eq_tone_treble),
}

object EqMath {
    fun sliderBands(gains: List<Double>): List<EqBand> = SLIDER_FREQS.mapIndexed { i, f -> EqBand(FilterType.PEAK, f, gains.getOrElse(i) { 0.0 }, SLIDER_Q) }

    /** The slider curve as a playable config, with the automatic preamp. */
    fun sliderConfig(gains: List<Double>): EqConfig {
        val bands = sliderBands(gains)
        return EqConfig(autoPreamp(bands), bands)
    }

    fun toneValue(gains: List<Double>, group: ToneGroup): Double = group.bands.map { gains.getOrElse(it) { 0.0 } }.average()

    /** Moves every band of [group] by the same amount so their mean becomes [value]; keeps the shape inside the group. */
    fun setTone(gains: List<Double>, group: ToneGroup, value: Double): List<Double> {
        val target = snap(value.coerceIn(-SLIDER_MAX_DB, SLIDER_MAX_DB))
        val delta = target - toneValue(gains, group)
        return gains.mapIndexed { i, g -> if (i in group.bands) snap((g + delta).coerceIn(-SLIDER_MAX_DB, SLIDER_MAX_DB)) else g }
    }

    fun snap(db: Double): Double = Math.round(db * 2.0) / 2.0

    /**
     * Automatic preamp: the peak of the summed curve between 20 Hz and 20 kHz (160 log points at 48 kHz) rounded up to
     * 0.1 dB; no preamp when the peak is 0.05 dB or less, else -peak, at most -18 dB.
     */
    fun autoPreamp(bands: List<EqBand>): Double {
        var peak = Double.NEGATIVE_INFINITY
        for (i in 0 until 160) {
            val f = logFreq(i, 160)
            peak = max(peak, responseDb(bands, f, 48_000.0))
        }
        if (peak <= 0.05) return 0.0
        val rounded = ceil(peak * 10.0 - 1e-9) / 10.0
        return -min(rounded, 18.0)
    }

    /** Frequency of point [i] of [n] points spread logarithmically over 20 Hz - 20 kHz. */
    fun logFreq(i: Int, n: Int): Double = 20.0 * 1000.0.pow(i.toDouble() / (n - 1))

    /** Summed response of the bands (dB) at [freqHz]; preamp not included. */
    fun responseDb(bands: List<EqBand>, freqHz: Double, sampleRate: Double): Double {
        var db = 0.0
        for (b in bands) {
            val c = Biquad.design(b, sampleRate) ?: continue
            db += c.magnitudeDb(freqHz, sampleRate)
        }
        return db
    }

    /** Symmetric graph scale: fixed +-12.5 dB for the slider curve, else ceil((peak + 1) / 2.5) x 2.5. */
    fun graphScale(points: DoubleArray, sliderMode: Boolean): Double {
        if (sliderMode) return 12.5
        val peak = points.maxOfOrNull { abs(it) } ?: 0.0
        return max(2.5, ceil((peak + 1.0) / 2.5) * 2.5)
    }
}

/** Normalised biquad coefficients (a0 = 1), from the "Audio EQ Cookbook". */
class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
    fun magnitudeDb(freqHz: Double, sampleRate: Double): Double {
        val w = 2.0 * PI * freqHz / sampleRate
        val cw = cos(w)
        val sw = sin(w)
        val c2w = cos(2 * w)
        val s2w = sin(2 * w)
        val nr = b0 + b1 * cw + b2 * c2w
        val ni = -(b1 * sw + b2 * s2w)
        val dr = 1.0 + a1 * cw + a2 * c2w
        val di = -(a1 * sw + a2 * s2w)
        val mag2 = (nr * nr + ni * ni) / (dr * dr + di * di)
        return 10.0 * log10(max(mag2, 1e-24))
    }

    companion object {
        /**
         * Coefficients for [band] at [sampleRate], or null when the band must be skipped: disabled, at or above half
         * the sample rate, at 0 Hz or below, Q of 0 or below, or a non-finite gain.
         */
        fun design(band: EqBand, sampleRate: Double): Biquad? {
            if (!band.enabled) return null
            val f = band.freqHz
            if (!(f > 0.0) || f >= sampleRate / 2.0 || !f.isFinite()) return null
            if (!band.gainDb.isFinite()) return null
            val needsQ = band.type == FilterType.PEAK || band.type == FilterType.LOW_PASS || band.type == FilterType.HIGH_PASS
            if (needsQ && !(band.q > 0.0)) return null
            if (band.type == FilterType.PEAK && abs(band.gainDb) < 1e-9) return null
            val w0 = 2.0 * PI * f / sampleRate
            val cw = cos(w0)
            val sw = sin(w0)
            val a = 10.0.pow(band.gainDb / 40.0)
            return when (band.type) {
                FilterType.PEAK -> {
                    val alpha = sw / (2.0 * band.q)
                    norm(1 + alpha * a, -2 * cw, 1 - alpha * a, 1 + alpha / a, -2 * cw, 1 - alpha / a)
                }
                FilterType.LOW_SHELF, FilterType.HIGH_SHELF -> {
                    // shelf slope S = 1: alpha = sin(w0)/2 * sqrt((A + 1/A)(1/S - 1) + 2) = sin(w0)/2 * sqrt(2)
                    val alpha = sw / 2.0 * sqrt(2.0)
                    val sa = 2 * sqrt(a) * alpha
                    if (band.type == FilterType.LOW_SHELF) {
                        norm(
                            a * ((a + 1) - (a - 1) * cw + sa),
                            2 * a * ((a - 1) - (a + 1) * cw),
                            a * ((a + 1) - (a - 1) * cw - sa),
                            (a + 1) + (a - 1) * cw + sa,
                            -2 * ((a - 1) + (a + 1) * cw),
                            (a + 1) + (a - 1) * cw - sa,
                        )
                    } else {
                        norm(
                            a * ((a + 1) + (a - 1) * cw + sa),
                            -2 * a * ((a - 1) + (a + 1) * cw),
                            a * ((a + 1) + (a - 1) * cw - sa),
                            (a + 1) - (a - 1) * cw + sa,
                            2 * ((a - 1) - (a + 1) * cw),
                            (a + 1) - (a - 1) * cw - sa,
                        )
                    }
                }
                FilterType.LOW_PASS -> {
                    val alpha = sw / (2.0 * band.q)
                    norm((1 - cw) / 2, 1 - cw, (1 - cw) / 2, 1 + alpha, -2 * cw, 1 - alpha)
                }
                FilterType.HIGH_PASS -> {
                    val alpha = sw / (2.0 * band.q)
                    norm((1 + cw) / 2, -(1 + cw), (1 + cw) / 2, 1 + alpha, -2 * cw, 1 - alpha)
                }
            }
        }

        private fun norm(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double): Biquad? {
            if (!a0.isFinite() || abs(a0) < 1e-12) return null
            val c = Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
            return if (listOf(c.b0, c.b1, c.b2, c.a1, c.a2).all { it.isFinite() }) c else null
        }
    }
}

/** dB <-> linear helpers. */
fun dbToGain(db: Double): Double = exp(db * ln(10.0) / 20.0)
