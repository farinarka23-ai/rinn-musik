package com.auvalys.music.ui.player.queue

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The colours of the queue sheet (FEATURES 14.5), free of Compose so the contrast can be tested. Colours are ARGB ints;
 * mixing is done per sRGB channel. The sheet belongs to the playing song, by hue rather than by brightness: the tint
 * (the cover's colour, or the picked colour) is first brought to a lightness close to the sheet's own ([toned]: a
 * pastel in light mode, a deep shade in dark mode), then mixed into the sheet ([solid]). So the sheet takes the song's
 * colour while the text on it keeps its contrast whatever the colour is.
 * - Kaca with the performance mode's glass blur: the frosted cover under a veil of that tinted colour, the veil a
 *   little stronger the further the cover's lightness is from the sheet's ([veilAlpha]).
 * - Otherwise (Kaca without the blur, Datar): the tinted colour itself.
 */
internal object QueueLook {
    /** Veil alpha over the frosted cover; [coverLum] = the frost's average lightness 0..1. */
    fun veilAlpha(coverLum: Float, dark: Boolean): Float {
        val l = coverLum.coerceIn(0f, 1f)
        return if (dark) VEIL_DARK + VEIL_DARK_SPAN * l else VEIL_LIGHT + VEIL_LIGHT_SPAN * (1f - l)
    }

    const val VEIL_DARK = 0.86f
    const val VEIL_DARK_SPAN = 0.11f
    const val VEIL_LIGHT = 0.85f
    const val VEIL_LIGHT_SPAN = 0.10f

    /**
     * How much of the toned tint the sheet takes: [strong] = the colour setting gives the app a colour (Sampul, Kustom);
     * otherwise (Netral) the song's colour is a softer hint.
     */
    fun tintMix(dark: Boolean, strong: Boolean): Float =
        when {
            dark && strong -> 0.55f
            dark -> 0.35f
            strong -> 0.50f
            else -> 0.30f
        }

    /** The playing row's plate: the accent (the ink in Netral) at this alpha. */
    fun currentAlpha(@Suppress("UNUSED_PARAMETER") dark: Boolean): Float = 0.08f

    /** [tint]'s hue at the sheet's lightness: a pastel (lightness 0.90) in light mode, a deep shade (0.15) in dark mode. */
    fun toned(tint: Int, dark: Boolean): Int {
        val (h, s, _) = hsl(tint)
        return fromHsl(h, min(s, if (dark) 0.45f else 0.60f), if (dark) 0.15f else 0.90f)
    }

    /** The sheet colour: [sheet] with the toned [tint] mixed in (none = the plain sheet). */
    fun solid(sheet: Int, tint: Int?, dark: Boolean, strong: Boolean): Int = if (tint == null) sheet or (0xFF shl 24) else mix(sheet, toned(tint, dark), tintMix(dark, strong))

    /** [a] mixed with [b] by [t] (0 = a), per sRGB channel, opaque. */
    fun mix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun ch(shift: Int): Int {
            val x = (a shr shift) and 0xFF
            val y = (b shr shift) and 0xFF
            return Math.round(x + (y - x) * k).coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** A grey of sRGB level [v] 0..1. */
    fun grey(v: Float): Int {
        val g = Math.round(v.coerceIn(0f, 1f) * 255f)
        return (0xFF shl 24) or (g shl 16) or (g shl 8) or g
    }

    /** Hue (0..360), saturation and lightness (0..1) of an ARGB colour. */
    fun hsl(argb: Int): Triple<Float, Float, Float> {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val l = (mx + mn) / 2f
        if (mx == mn) return Triple(0f, 0f, l)
        val d = mx - mn
        val s = if (l > 0.5f) d / (2f - mx - mn) else d / (mx + mn)
        val h =
            when (mx) {
                r -> (g - b) / d + (if (g < b) 6f else 0f)
                g -> (b - r) / d + 2f
                else -> (r - g) / d + 4f
            } * 60f
        return Triple(h, s, l)
    }

    /** An opaque ARGB colour from hue (degrees), saturation and lightness (0..1). */
    fun fromHsl(h: Float, s: Float, l: Float): Int {
        val c = (1f - abs(2f * l - 1f)) * s
        val hp = (((h % 360f) + 360f) % 360f) / 60f
        val x = c * (1f - abs(hp % 2f - 1f))
        val (r, g, b) =
            when (hp.toInt()) {
                0 -> Triple(c, x, 0f)
                1 -> Triple(x, c, 0f)
                2 -> Triple(0f, c, x)
                3 -> Triple(0f, x, c)
                4 -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
        val m = l - c / 2f
        fun ch(v: Float) = Math.round((v + m).coerceIn(0f, 1f) * 255f)
        return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    /** WCAG relative luminance. */
    fun luminance(argb: Int): Double {
        fun lin(c: Int): Double {
            val s = c / 255.0
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin((argb shr 16) and 0xFF) + 0.7152 * lin((argb shr 8) and 0xFF) + 0.0722 * lin(argb and 0xFF)
    }

    /** WCAG contrast ratio of two opaque colours (1..21). */
    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }
}
