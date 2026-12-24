package com.auvalys.music.feature.sound

import com.auvalys.music.R
import com.auvalys.music.core.settings.Pref

/** Loudness targets of "Audio normalization" (LUFS). */
enum class LoudnessLevel(val lufs: Double, val label: Int) {
    AGGRESSIVE(-7.0, R.string.sound_loudness_aggressive),
    LOUD(-11.0, R.string.sound_loudness_loud),
    BALANCED(-14.0, R.string.sound_loudness_balanced),
    QUIET(-19.0, R.string.sound_loudness_quiet),
}

/**
 * Sound styles: speed and pitch move together (like a record played faster or slower), plus a colour stage.
 * Values are the old app's, wanted unchanged.
 */
enum class SoundStyle(
    val speed: Float,
    val reverb: Float,
    val lofi: Boolean,
    val pan8d: Boolean,
    val label: Int,
    val description: Int,
) {
    NORMAL(1.00f, 0f, false, false, R.string.sound_style_normal, R.string.sound_style_normal_desc),
    SPED_UP(1.25f, 0f, false, false, R.string.sound_style_sped_up, R.string.sound_style_sped_up_desc),
    SLOWED_REVERB(0.85f, 1.0f, false, false, R.string.sound_style_slowed, R.string.sound_style_slowed_desc),
    NIGHTCORE(1.40f, 0f, false, false, R.string.sound_style_nightcore, R.string.sound_style_nightcore_desc),
    LOFI(0.94f, 0.45f, true, false, R.string.sound_style_lofi, R.string.sound_style_lofi_desc),
    EIGHT_D(1.00f, 0.35f, false, true, R.string.sound_style_8d, R.string.sound_style_8d_desc),
    CONCERT(1.00f, 0.75f, false, false, R.string.sound_style_concert, R.string.sound_style_concert_desc),
    ;

    val pitch: Float get() = speed

    /** Needs the app's own sample processing (reverb, lo-fi or 8D). */
    val colours: Boolean get() = reverb > 0f || lofi || pan8d
}

object SoundPrefs {
    val Style = Pref.enum("sound_style", SoundStyle.NORMAL)
    /** Tempo set by hand in "Tempo and pitch" (0.25-2.00). */
    val Tempo = Pref.float("sound_tempo", 1f)
    /** Pitch set by hand, in semitones (-12..+12). */
    val PitchSemitones = Pref.int("sound_pitch_semitones", 0)
    val Normalization = Pref.bool("sound_normalization", true)

    /** "Matikan di speaker HP" (b67): normalization steps aside while the phone's own speaker plays. */
    val NormalizationOffOnSpeaker = Pref.bool("sound_normalization_off_speaker", false)
    val Loudness = Pref.enum("sound_loudness_level", LoudnessLevel.AGGRESSIVE)
    val SkipSilence = Pref.bool("sound_skip_silence", false)
    /** "Use equalizer". The curve itself lives in the equalizer store. */
    val EqEnabled = Pref.bool("sound_eq_enabled", false)
}
