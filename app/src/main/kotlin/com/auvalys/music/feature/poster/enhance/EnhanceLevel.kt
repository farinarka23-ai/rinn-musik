package com.auvalys.music.feature.poster.enhance

import kotlinx.serialization.Serializable

/**
 * How much the poster's photo or video background is enhanced (FEATURES.md 22.13): Mati, Tajam (the fast filter,
 * light) or HD (the fast filter, strong; a small photo also goes through the super-resolution network first).
 */
@Serializable
enum class EnhanceLevel { OFF, SHARP, HD }

/** The settings of the fast filter for one level (brightness values 0..255). */
internal class FilterParams(
    /** Edge-keeping smoothing: brightness differences well under this are treated as noise or blocks. */
    val noise: Float,
    /** Unsharp amount at the shown size. */
    val sharpen: Float,
    /** How far the sharpened brightness may go past the 3 x 3 range around a pixel (share of that range). */
    val overshoot: Float,
    /** Local contrast against a wide blur. */
    val clarity: Float,
) {
    companion object {
        /** No sharpening where the 3 x 3 range is under [FLAT_LOW]; full from [FLAT_HIGH] (no boosted noise). */
        const val FLAT_LOW = 2f
        const val FLAT_HIGH = 12f

        fun of(level: EnhanceLevel): FilterParams? =
            when (level) {
                EnhanceLevel.OFF -> null
                EnhanceLevel.SHARP -> FilterParams(noise = 3.5f, sharpen = 1.0f, overshoot = 0.12f, clarity = 0.15f)
                EnhanceLevel.HD -> FilterParams(noise = 5f, sharpen = 1.6f, overshoot = 0.06f, clarity = 0.25f)
            }
    }
}
