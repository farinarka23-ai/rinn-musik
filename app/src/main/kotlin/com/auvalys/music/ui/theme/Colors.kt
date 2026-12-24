package com.auvalys.music.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Colour helpers: HSL conversions (a picked colour's scheme comes from MaterialKolor, see Theme.kt). */
internal object Hsl {
    fun of(c: Color): FloatArray {
        val r = c.red
        val g = c.green
        val b = c.blue
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val l = (mx + mn) / 2f
        if (mx == mn) return floatArrayOf(0f, 0f, l)
        val d = mx - mn
        val s = if (l > 0.5f) d / (2f - mx - mn) else d / (mx + mn)
        val h =
            when (mx) {
                r -> ((g - b) / d + (if (g < b) 6f else 0f))
                g -> ((b - r) / d + 2f)
                else -> ((r - g) / d + 4f)
            } * 60f
        return floatArrayOf(h, s, l)
    }

    fun color(h: Float, s: Float, l: Float, alpha: Float = 1f): Color {
        val c = (1f - abs(2f * l - 1f)) * s
        val hp = ((h % 360f) + 360f) % 360f / 60f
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
        return Color((r + m).coerceIn(0f, 1f), (g + m).coerceIn(0f, 1f), (b + m).coerceIn(0f, 1f), alpha)
    }

    /** Keeps hue, limits lightness and saturation (cover tints). */
    fun clamp(c: Color, minL: Float, maxL: Float, maxS: Float): Color {
        val (h, s, l) = of(c)
        return color(h, min(s, maxS), l.coerceIn(minL, maxL))
    }

    fun isGreyish(c: Color): Boolean = of(c)[1] < 0.12f
}

/** Readable text colour on [c]. */
internal fun contentOn(c: Color): Color = if (c.luminanceFast() > 0.55f) Color(0xFF0E1116) else Color.White

internal fun Color.luminanceFast(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

internal fun mix(a: Color, b: Color, t: Float): Color = lerp(a, b, t)

internal fun Color.argb(): Int = toArgb()

/** The palette tiles of the Theme screen (name resource is looked up by index). */
val PaletteColors: List<Color> =
    listOf(
        Color(0xFFEC5464), // crimson
        Color(0xFFD81B60), // rose
        Color(0xFF8E24AA), // purple
        Color(0xFF5E35B1), // deep purple
        Color(0xFF3949AB), // indigo
        Color(0xFF1E88E5), // blue
        Color(0xFF039BE5), // sky blue
        Color(0xFF00ACC1), // cyan
        Color(0xFF00897B), // teal
        Color(0xFF43A047), // green
        Color(0xFF7CB342), // light green
        Color(0xFFC0CA33), // lime
        Color(0xFFFDD835), // yellow
        Color(0xFFFFB300), // amber
        Color(0xFFFB8C00), // orange
        Color(0xFFF4511E), // deep orange
        Color(0xFF6D4C41), // brown
        Color(0xFF757575), // grey
        Color(0xFF546E7A), // blue grey
    )

/** The sea blues of the first Auvalys mark, kept as the theme's tertiary colours (the mark itself: ui/components/AuvalysMark). */
object Brand {
    val Navy = Color(0xFF0B2236)
    val Blue = Color(0xFF14507A)
    val Cyan = Color(0xFF6AD1F2)
    val Foam = Color(0xFFEAF8FD)
}
