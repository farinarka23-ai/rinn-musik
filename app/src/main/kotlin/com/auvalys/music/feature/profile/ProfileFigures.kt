package com.auvalys.music.feature.profile

import java.text.NumberFormat
import java.util.Locale

/**
 * How the figures of a public profile read (FEATURES 41.9; pure, tested): numbers grouped the language's way, and the
 * count a plural resource gets. Which figures show is [ProfileSummary]'s decision.
 */
internal object ProfileFigures {
    /** Whole numbers with the language's grouping ("12.345" in Indonesian, "12,345" in English). */
    fun formatter(locale: Locale): NumberFormat = NumberFormat.getIntegerInstance(locale).apply { isGroupingUsed = true }

    fun number(n: Long, locale: Locale): String = formatter(locale).format(n)

    /** A count for a plural resource: the value, held to an Int. */
    fun quantity(n: Long): Int = n.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
}
