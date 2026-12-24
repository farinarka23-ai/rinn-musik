package com.auvalys.music.feature.sound

import com.auvalys.music.R
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.feature.sound.dsp.SoundFx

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
    val fx: SoundFx = SoundFx.NONE,
    /** Pitch apart from the speed (null = moves with the speed). */
    private val ownPitch: Float? = null,
) {
    NORMAL(1.00f, 0f, false, false, R.string.sound_style_normal, R.string.sound_style_normal_desc),
    SPED_UP(1.25f, 0f, false, false, R.string.sound_style_sped_up, R.string.sound_style_sped_up_desc),
    SLOWED_REVERB(0.85f, 1.0f, false, false, R.string.sound_style_slowed, R.string.sound_style_slowed_desc),
    NIGHTCORE(1.40f, 0f, false, false, R.string.sound_style_nightcore, R.string.sound_style_nightcore_desc),
    LOFI(0.94f, 0.45f, true, false, R.string.sound_style_lofi, R.string.sound_style_lofi_desc),
    EIGHT_D(1.00f, 0.35f, false, true, R.string.sound_style_8d, R.string.sound_style_8d_desc),
    CONCERT(1.00f, 0.75f, false, false, R.string.sound_style_concert, R.string.sound_style_concert_desc),
    BASS_BOOST(1.00f, 0f, false, false, R.string.sound_style_bass, R.string.sound_style_bass_desc, SoundFx.BASS),
    KARAOKE(1.00f, 0f, false, false, R.string.sound_style_karaoke, R.string.sound_style_karaoke_desc, SoundFx.KARAOKE),
    ECHO(1.00f, 0f, false, false, R.string.sound_style_echo, R.string.sound_style_echo_desc, SoundFx.ECHO),
    WIDE(1.00f, 0f, false, false, R.string.sound_style_wide, R.string.sound_style_wide_desc, SoundFx.WIDE),
    UNDERWATER(0.96f, 0.35f, false, false, R.string.sound_style_underwater, R.string.sound_style_underwater_desc, SoundFx.UNDERWATER),
    NEXT_ROOM(1.00f, 0.20f, false, false, R.string.sound_style_next_room, R.string.sound_style_next_room_desc, SoundFx.NEXT_ROOM),
    RADIO(1.00f, 0f, false, false, R.string.sound_style_radio, R.string.sound_style_radio_desc, SoundFx.RADIO),
    TELEPHONE(1.00f, 0f, false, false, R.string.sound_style_telephone, R.string.sound_style_telephone_desc, SoundFx.TELEPHONE),
    VINYL(0.98f, 0.10f, false, false, R.string.sound_style_vinyl, R.string.sound_style_vinyl_desc, SoundFx.VINYL),
    PULSE(1.00f, 0f, false, false, R.string.sound_style_pulse, R.string.sound_style_pulse_desc, SoundFx.PULSE),
    DAYCORE(0.75f, 0f, false, false, R.string.sound_style_daycore, R.string.sound_style_daycore_desc, SoundFx.NONE),
    CHIPMUNK(1.00f, 0f, false, false, R.string.sound_style_chipmunk, R.string.sound_style_chipmunk_desc, SoundFx.NONE, 1.40f),
    DEEP(1.00f, 0f, false, false, R.string.sound_style_deep, R.string.sound_style_deep_desc, SoundFx.NONE, 0.80f),
    STADIUM(1.00f, 1.30f, false, false, R.string.sound_style_stadium, R.string.sound_style_stadium_desc, SoundFx.WIDE),
    ;

    val pitch: Float get() = ownPitch ?: speed

    /** Needs the app's own sample processing (reverb, lo-fi, 8D or an effect). */
    val colours: Boolean get() = reverb > 0f || lofi || pan8d || fx != SoundFx.NONE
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
