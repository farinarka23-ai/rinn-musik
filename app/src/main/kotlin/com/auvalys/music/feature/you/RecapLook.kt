package com.auvalys.music.feature.you

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * One tone of a recap (spec 14): a vertical gradient from [top] to [bottom], a [glow] a step lighter than the top (the
 * faint arc behind a page), the [ink] for text, [soft] ink for second lines, a [line] for hairlines, the [accent] (the
 * arc, kickers, ranks) with [onAccent] for text on it, and [tile], the block shown where a picture is missing. Colours
 * are ARGB ints so the rules are plain maths and unit-tested (RecapLookTest): ink at least 7:1 and soft ink 4.5:1 on
 * every part of the field, the accent 4.5:1 (it is small text on every field), text on the accent 7:1.
 */
internal class RecapTone(
    val top: Int,
    val bottom: Int,
    val glow: Int,
    val ink: Int,
    val soft: Int,
    val line: Int,
    val accent: Int,
    val onAccent: Int,
    val tile: Int,
) {
    /** True for a dark field (light ink). */
    val dark: Boolean = RecapColors.luminance(ink) > RecapColors.luminance(top)

    /** The parts of the field text can sit on. */
    val fields: IntArray get() = intArrayOf(top, bottom, glow)

    /** Every colour of the tone. */
    val all: IntArray get() = intArrayOf(top, bottom, glow, ink, soft, line, accent, onAccent, tile)
}

/**
 * The colours of one recap: a deep tone and a light tone of the cover's family, and a deep and a light tone of a close
 * neighbour inside the same family. [lead] (the deep tone) is the share picture's and the page's hero card; story pages
 * take turns: deep, light, deep neighbour, light neighbour.
 */
internal class RecapLook(val family: RecapFamily, val deep: RecapTone, val bright: RecapTone, val deep2: RecapTone, val bright2: RecapTone) {
    val lead: RecapTone get() = deep

    fun page(i: Int): RecapTone =
        when (i % 4) {
            0 -> deep
            1 -> bright
            2 -> deep2
            else -> bright2
        }
}

/**
 * The families a recap's colour comes from (b57, owner: "purple like this?!"): tasteful deep tones only. A cover's hue is
 * kept inside its family's window [lo]..[hi] (degrees; OXBLOOD wraps past 360), so a blue cover gives its own navy and
 * a violet one the navy at the window's edge, never violet. [neighbour] is the second deep tone's hue step (inside the
 * family), [accentShift] and [brightShift] move the accent and the light pages' hue (oxblood's light pages are blush,
 * not pink). GRAPHITE is the family of black and white, grey or colourless covers: a deep ink-blue graphite with warm
 * paper light pages and a warm amber accent.
 */
internal enum class RecapFamily(val lo: Float, val hi: Float, val neighbour: Float, val accentShift: Float, val brightShift: Float) {
    GRAPHITE(214f, 214f, 0f, 0f, 0f),
    OXBLOOD(346f, 368f, 8f, 16f, 14f),
    AMBER(22f, 38f, -6f, 6f, 6f),
    FOREST(104f, 158f, 12f, 0f, 0f),
    PETROL(172f, 192f, 8f, 0f, 0f),
    NAVY(204f, 220f, -10f, -8f, 0f),
    ;

    /** [hue] moved into the window (the nearest edge when outside), 0..360. */
    fun clamp(hue: Float): Float {
        if (lo == hi) return lo
        val h = ((hue % 360f) + 360f) % 360f
        val x = if (hi > 360f && h < lo - 180f) h + 360f else h
        return x.coerceIn(lo, hi) % 360f
    }
}

/**
 * The recap's colour rules (spec 14, b57 on the beta 56 design). The cover is read from its pixels ([read]): each
 * coloured pixel (chroma at least [CHROMA_MIN]) votes with its chroma for the family of its hue ([familyOf]); with
 * fewer votes than [COLOUR_SHARE] of the picture (black and white, grey, a faint cast, a small coloured sticker) the
 * family is GRAPHITE. The family's hue is the chroma-weighted mean hue of its voters, kept in the family's window.
 *
 * Deep tone: top hsl(h, s 0.38-0.55, 0.30) to bottom hsl(h + half the neighbour step, 0.9 s, 0.11), near-white ink,
 * each part darkened until ink is at least [INK_MIN]:1 on it; its accent a soft tint (hsl(h + accent shift, 0.50, 0.78)
 * and lighter) with deep ink on it. Light tone: top hsl(h + bright shift, 0.34, 0.87) to bottom 0.06 darker, near-black
 * ink, lightened until the same holds; its accent the hue deep (hsl(h + accent shift, 0.50, 0.32) and darker) with
 * light ink on it. GRAPHITE: saturation 0.16 (deep) and a warm paper (hue 36, 0.30) for the light pages, the accent
 * hue 32 / 28. No colour of any tone is ever purple, violet, lilac or magenta (RecapLookTest).
 */
internal object RecapColors {
    const val INK_MIN = 7.0
    const val SOFT_MIN = 4.5
    const val SHAPE_MIN = 3.0

    /** A pixel counts as coloured from this chroma on (0..1, max minus min channel). */
    const val CHROMA_MIN = 0.16f

    /** A cover is colourful when its coloured pixels carry at least this share of the picture (weighted by chroma). */
    const val COLOUR_SHARE = 0.06f

    /** Accents are soft (b57): this saturation, the lightness found by contrast. */
    const val ACCENT_S = 0.50f

    /** The light pages are tinted paper, not candy. */
    const val BRIGHT_S = 0.34f

    /** What a cover says: its family, the hue in it and how saturated the deep field may be. */
    class Cover(val family: RecapFamily, val hue: Float, val saturation: Float)

    val GraphiteCover = Cover(RecapFamily.GRAPHITE, 214f, 0.16f)

    /** The look of a cover whose pixels are [argb] (any size); graphite without one. */
    fun ofPixels(argb: IntArray?): RecapLook = look(read(argb))

    /** The look of a single colour [seed] (tests, and a cover known only by one colour); graphite for none. */
    fun of(seed: Int?): RecapLook = look(read(seed?.let { intArrayOf(it) }))

    val Default: RecapLook by lazy { look(GraphiteCover) }

    /** The family, hue and saturation of a cover from its pixels (see the object's rules). */
    fun read(argb: IntArray?): Cover {
        if (argb == null || argb.isEmpty()) return GraphiteCover
        val n = RecapFamily.entries.size
        val votes = FloatArray(n)
        val sx = FloatArray(n)
        val sy = FloatArray(n)
        val count = IntArray(n)
        var total = 0f
        for (c in argb) {
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            val chroma = (mx - mn) / 255f
            if (chroma < CHROMA_MIN) continue
            val h = hueOf(r, g, b, mx, mn)
            val f = familyOf(h).ordinal
            votes[f] += chroma
            val a = Math.toRadians(h.toDouble())
            sx[f] += (cos(a) * chroma).toFloat()
            sy[f] += (sin(a) * chroma).toFloat()
            count[f]++
            total += chroma
        }
        if (total < COLOUR_SHARE * argb.size) return GraphiteCover
        var best = 1
        for (i in 1 until n) if (votes[i] > votes[best]) best = i
        val family = RecapFamily.entries[best]
        val mean = (Math.toDegrees(atan2(sy[best].toDouble(), sx[best].toDouble())).toFloat() + 360f) % 360f
        val meanChroma = votes[best] / max(1, count[best])
        return Cover(family, family.clamp(mean), (0.38f + meanChroma * 0.30f).coerceIn(0.38f, 0.55f))
    }

    /**
     * The family of a hue (degrees): reds and pinks oxblood (330 to 18; magenta 290 to 330 too), oranges, browns and
     * yellows amber (18 to 68), greens forest (68 to 165), teals and cyans petrol (165 to 198), blues navy (198 to 262;
     * violet 262 to 290 too). Never purple.
     */
    fun familyOf(hue: Float): RecapFamily {
        val h = ((hue % 360f) + 360f) % 360f
        return when {
            h < 18f -> RecapFamily.OXBLOOD
            h < 68f -> RecapFamily.AMBER
            h < 165f -> RecapFamily.FOREST
            h < 198f -> RecapFamily.PETROL
            h < 290f -> RecapFamily.NAVY
            else -> RecapFamily.OXBLOOD
        }
    }

    private fun hueOf(r: Int, g: Int, b: Int, mx: Int, mn: Int): Float {
        val d = (mx - mn).toFloat()
        if (d <= 0f) return 0f
        val h =
            when (mx) {
                r -> ((g - b) / d).let { if (it < 0f) it + 6f else it }
                g -> (b - r) / d + 2f
                else -> (r - g) / d + 4f
            }
        return h * 60f
    }

    /** The four tones of [c]: deep and light of the cover's hue, deep and light of its neighbour in the family. */
    fun look(c: Cover): RecapLook {
        val f = c.family
        val h = f.clamp(c.hue)
        var n = f.clamp(h + f.neighbour)
        // at the window's edge the step goes half the way out of it (still inside the family's colours)
        if (n == h && f != RecapFamily.GRAPHITE) n = h + f.neighbour * 0.5f
        return RecapLook(f, deepTone(f, h, c.saturation), brightTone(f, h), deepTone(f, n, c.saturation), brightTone(f, n))
    }

    private fun deepTone(f: RecapFamily, h: Float, s: Float): RecapTone {
        val ink = hsl(h, 0.20f, 0.97f)
        val fs = if (f == RecapFamily.GRAPHITE) 0.16f else s.coerceIn(0.38f, 0.55f)
        val shift = f.neighbour * 0.5f
        val top = darkUntil(ink, h, fs, 0.30f)
        val glow = darkUntil(ink, h, fs, lightness(top) + 0.04f)
        val bottom = darkUntil(ink, h + shift, fs * 0.9f, 0.11f)
        val fields = intArrayOf(top, bottom, glow)
        // the accent: a soft tint (graphite: a warm amber), lightened until it reads as small text on every part
        val ah = if (f == RecapFamily.GRAPHITE) 32f else h + f.accentShift
        var al = 0.78f
        var accent = hsl(ah, ACCENT_S, al)
        val onAccent = hsl(ah, 0.50f, 0.10f)
        while ((minContrast(accent, fields) < SOFT_MIN + 0.2 || contrast(onAccent, accent) < INK_MIN + 0.2) && al < 0.95f) {
            al += 0.01f
            accent = hsl(ah, ACCENT_S, al)
        }
        return tone(top, bottom, glow, ink, accent, onAccent)
    }

    private fun brightTone(f: RecapFamily, h0: Float): RecapTone {
        val graphite = f == RecapFamily.GRAPHITE
        val h = if (graphite) 36f else h0 + f.brightShift
        val s = if (graphite) 0.30f else BRIGHT_S
        val ink = if (graphite) hsl(214f, 0.30f, 0.11f) else hsl(h, 0.50f, 0.11f)
        val shift = f.neighbour * 0.5f
        var lt = 0.87f
        var top = hsl(h, s, lt)
        var bottom = hsl(h + shift, s, lt - 0.06f)
        while ((contrast(ink, top) < INK_MIN + 0.3 || contrast(ink, bottom) < INK_MIN + 0.3) && lt < 0.97f) {
            lt += 0.01f
            top = hsl(h, s, lt)
            bottom = hsl(h + shift, s, lt - 0.06f)
        }
        val glow = hsl(h, s, min(0.97f, lt + 0.04f))
        val fields = intArrayOf(top, bottom, glow)
        // the accent: the hue deep (graphite: a deep amber), darkened until it reads as small text; light text on it
        val ah = if (graphite) 28f else h0 + f.accentShift
        var al = 0.32f
        var accent = hsl(ah, ACCENT_S, al)
        val onAccent = hsl(ah, 0.30f, 0.97f)
        while ((minContrast(accent, fields) < SOFT_MIN + 0.2 || contrast(onAccent, accent) < INK_MIN + 0.2) && al > 0.06f) {
            al -= 0.01f
            accent = hsl(ah, ACCENT_S, al)
        }
        return tone(top, bottom, glow, ink, accent, onAccent)
    }

    /** hsl([h], [s], [l]) made darker until [ink] (light) has at least [INK_MIN] + 0.3 on it. */
    private fun darkUntil(ink: Int, h: Float, s: Float, l: Float): Int {
        var ll = l
        var c = hsl(h, s, ll)
        while (contrast(ink, c) < INK_MIN + 0.3 && ll > 0.03f) {
            ll -= 0.01f
            c = hsl(h, s, ll)
        }
        return c
    }

    /** A tone from its field, ink and accent: soft ink as far towards the field as [SOFT_MIN] allows on every part. */
    private fun tone(top: Int, bottom: Int, glow: Int, ink: Int, accent: Int, onAccent: Int): RecapTone {
        val fields = intArrayOf(top, bottom, glow)
        val mid = mix(top, bottom, 0.5f)
        var t = 0.40f
        var soft = mix(ink, mid, t)
        while (minContrast(soft, fields) < SOFT_MIN + 0.3 && t > 0f) {
            t -= 0.02f
            soft = mix(ink, mid, max(0f, t))
        }
        return RecapTone(top, bottom, glow, ink, soft, mix(ink, mid, 0.78f), accent, onAccent, mix(top, ink, 0.16f))
    }

    fun minContrast(c: Int, fields: IntArray): Double = fields.minOf { contrast(c, it) }

    private fun lightness(c: Int): Float = toHsl(c)[2]

    // ---- maths -------------------------------------------------------------------------------------------------

    /** WCAG relative luminance of an ARGB colour (0 black .. 1 white). */
    fun luminance(c: Int): Double {
        fun ch(v: Int): Double {
            val x = v / 255.0
            return if (x <= 0.04045) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
    }

    /** WCAG contrast ratio of two colours (1 .. 21). */
    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** [a] moved towards [b] by [t] (0 = a, 1 = b), opaque. */
    fun mix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun ch(shift: Int): Int {
            val x = (a shr shift) and 0xFF
            val y = (b shr shift) and 0xFF
            return (x + (y - x) * k).roundToInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** [c] with alpha [a] (0..1). */
    fun alpha(c: Int, a: Float): Int = (c and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).roundToInt() shl 24)

    /** Hue (degrees), saturation and lightness (0..1) of an ARGB colour. */
    fun toHsl(c: Int): FloatArray {
        val r = ((c shr 16) and 0xFF) / 255f
        val g = ((c shr 8) and 0xFF) / 255f
        val b = (c and 0xFF) / 255f
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val l = (mx + mn) / 2f
        if (mx == mn) return floatArrayOf(0f, 0f, l)
        val d = mx - mn
        val s = if (l > 0.5f) d / (2f - mx - mn) else d / (mx + mn)
        val h =
            when (mx) {
                r -> (g - b) / d + (if (g < b) 6f else 0f)
                g -> (b - r) / d + 2f
                else -> (r - g) / d + 4f
            } * 60f
        return floatArrayOf(h, s, l)
    }

    /** An opaque ARGB colour from hue (degrees), saturation and lightness (0..1). */
    fun hsl(h: Float, s: Float, l: Float): Int {
        val ss = s.coerceIn(0f, 1f)
        val ll = l.coerceIn(0f, 1f)
        val c = (1f - abs(2f * ll - 1f)) * ss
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
        val m = ll - c / 2f
        fun ch(v: Float) = ((v + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }
}
