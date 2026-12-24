package com.auvalys.music.feature.profile

import androidx.compose.runtime.Immutable
import com.auvalys.music.feature.you.Flames
import kotlin.math.pow

/**
 * What the streak row of a public profile shows (FEATURES 41.9; pure, tested in ProfileStreakTest): the level of the
 * streak (its name and its colour) and where it stands against the next one, whether the longest streak shows, and the
 * colour of the small flame so it stands out from the card in both themes. Everything comes from the streak and the
 * longest streak the profile already carries.
 */
internal object ProfileStreak {
    /** The line under the number: how far to the next level, the top level, no streak yet, or nothing (see [Hero.status]). */
    enum class Status { TO_NEXT, TOP, NO_STREAK, NONE }

    /**
     * [streak] is the current streak, [level] its index in [Flames.DAYS] and [Flames.NAMES] (0 when there is no streak),
     * [next] the index of the level after it (null at the top and without a streak), [progress] how far [streak] is from
     * its level's first day to the next level's first day (0..1; 1 at the top, 0 without a streak), [daysToNext] the
     * days still needed (0 at the top and without a streak), [best] the longest streak when it is longer than the
     * current one (0 = not shown), [status] the line under the number.
     */
    @Immutable
    class Hero(
        val streak: Int,
        val lit: Boolean,
        val level: Int,
        val next: Int?,
        val progress: Float,
        val daysToNext: Int,
        val best: Int,
        val status: Status,
    ) {
        override fun equals(other: Any?): Boolean =
            other is Hero && other.streak == streak && other.lit == lit && other.level == level && other.next == next &&
                other.progress == progress && other.daysToNext == daysToNext && other.best == best && other.status == status

        override fun hashCode(): Int = ((((streak * 31 + level) * 31 + (next ?: -1)) * 31 + daysToNext) * 31 + best) * 31 + status.hashCode()

        override fun toString(): String = "Hero(streak=$streak level=$level next=$next progress=$progress toNext=$daysToNext best=$best $status)"
    }

    /**
     * The hero of a profile with [streak] days in a row and a [best] (longest) streak. Without a streak: the calm unlit
     * flame, no level; the longest streak shows when there was one ([Status.NONE]: only that line), otherwise
     * "no streak yet" ([Status.NO_STREAK]). With one: its level, the days to the next level ([Status.TO_NEXT]), or at
     * the top level (1000 days) the quiet "top" line ([Status.TOP]). The longest streak shows only when it is longer
     * than the current one (the number above already says it otherwise).
     */
    fun hero(streak: Int, best: Int): Hero {
        val s = streak.coerceAtLeast(0)
        val shownBest = if (best > s) best else 0
        if (s == 0) return Hero(0, false, 0, null, 0f, 0, shownBest, if (shownBest > 0) Status.NONE else Status.NO_STREAK)
        val level = Flames.levelOf(s)
        val next = (level + 1).takeIf { it < Flames.DAYS.size }
            ?: return Hero(s, true, level, null, 1f, 0, shownBest, Status.TOP)
        val from = Flames.DAYS[level]
        val to = Flames.DAYS[next]
        return Hero(s, true, level, next, ((s - from).toFloat() / (to - from).coerceAtLeast(1)).coerceIn(0f, 1f), to - s, shownBest, Status.TO_NEXT)
    }

    /** The contrast the small flame keeps with the card under it (WCAG's ratio for icons and other non-text parts). */
    const val ICON_RATIO = 3.0

    /**
     * The colour of the small flame of a streak row: the level's own [accent] when it stands out from the card [fill]
     * enough ([ICON_RATIO]), otherwise pulled toward black ([dark] false) or white ([dark] true) until it does.
     */
    fun flameInk(accent: Int, fill: Int, dark: Boolean): Int = readableInk(accent, fill, dark, ICON_RATIO)

    /** WCAG contrast ratio of two opaque ARGB colours (1..21). */
    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /**
     * The ink for the level name on [fill] (opaque ARGB): the level's own [accent] when it reads well enough
     * ([minRatio], 4.5 = normal text), otherwise the accent pulled toward black ([dark] false) or white ([dark] true)
     * in small steps until it does; at worst black or white themselves.
     */
    fun readableInk(accent: Int, fill: Int, dark: Boolean, minRatio: Double = 4.5): Int {
        if (contrast(accent, fill) >= minRatio) return accent
        val pole = if (dark) WHITE else BLACK
        var t = STEP
        while (t < 1f) {
            val ink = blend(accent, pole, t)
            if (contrast(ink, fill) >= minRatio) return ink
            t += STEP
        }
        return pole
    }

    /** The colour [t] of the way from [a] to [b], opaque (ARGB ints). */
    fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int): Int {
            val x = (a shr shift) and 0xFF
            val y = (b shr shift) and 0xFF
            return (x + (y - x) * t + 0.5f).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val STEP = 0.05f

    private fun luminance(argb: Int): Double {
        fun lin(shift: Int): Double {
            val v = ((argb shr shift) and 0xFF) / 255.0
            return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin(16) + 0.7152 * lin(8) + 0.0722 * lin(0)
    }
}
