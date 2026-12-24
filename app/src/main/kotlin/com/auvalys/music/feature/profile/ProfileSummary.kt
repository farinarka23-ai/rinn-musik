package com.auvalys.music.feature.profile

import androidx.compose.runtime.Immutable
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/**
 * What the stats part of a public profile shows (FEATURES 41.9, rounds b56 and b57; pure, tested in
 * ProfileSummaryTest). The rule: a figure that is 0 or missing is never shown as a 0. The summary card holds the
 * streak row (the small flame and the days when there is a streak, "Padam" with the longest streak when it went out)
 * and up to three figure rows; the top songs and artists follow. When nothing at all is there, one calm line takes the
 * place of all of it, and a person who does not share their stats gets one line that says so.
 */
internal object ProfileSummary {
    /** The streak row of the summary card. */
    enum class Streak {
        /** A streak of 1 day or more: the small flame in the level's colour, the days, the level's name. */
        LIT,

        /** No streak now but there was one: the grey flame, "Padam" and "Terpanjang N hari". */
        OUT,

        /** Nothing about the streak. */
        NONE,
    }

    /** A figure row of the summary card, in this order. */
    enum class Figure { MONTH, TOTAL, PLAYS }

    /** The one line that stands in for the whole stats part. */
    enum class Empty {
        /** Something is shown; no line. */
        NONE,

        /** The person does not share their stats (or the server has none of them): "Statistik tidak dibagikan". */
        HIDDEN,

        /** Shared, but nothing played yet: the still flame and "Belum ada yang diputar". */
        NOTHING_YET,
    }

    @Immutable
    class Plan(val streak: Streak, val figures: List<Figure>, val songs: Boolean, val artists: Boolean, val empty: Empty) {
        /** The summary card shows (a streak row or a figure row). */
        val card: Boolean get() = streak != Streak.NONE || figures.isNotEmpty()

        override fun equals(other: Any?): Boolean =
            other is Plan && other.streak == streak && other.figures == figures && other.songs == songs && other.artists == artists && other.empty == empty

        override fun hashCode(): Int = (((streak.hashCode() * 31 + figures.hashCode()) * 31 + songs.hashCode()) * 31 + artists.hashCode()) * 31 + empty.hashCode()

        override fun toString(): String = "Plan($streak $figures songs=$songs artists=$artists $empty)"
    }

    /**
     * The plan for [s] (null = not shared). The figure rows: the minutes of the last 30 days when there are some, the
     * minutes of all time when more than those, the number of plays when there are any (the 7 days' minutes are left
     * out: they say little next to the 30 days'). The streak row shows for a streak, or without one for a longest streak.
     */
    fun plan(s: ProfileStatsData?): Plan {
        if (s == null) return Plan(Streak.NONE, emptyList(), songs = false, artists = false, empty = Empty.HIDDEN)
        val streak =
            when {
                s.streak > 0 -> Streak.LIT
                s.best > 0 -> Streak.OUT
                else -> Streak.NONE
            }
        val figures =
            buildList(3) {
                if (s.minutesMonth > 0) add(Figure.MONTH)
                if (s.minutesTotal > s.minutesMonth) add(Figure.TOTAL)
                if (s.plays > 0) add(Figure.PLAYS)
            }
        val songs = s.topSongs.isNotEmpty()
        val artists = s.topArtists.isNotEmpty()
        val nothing = streak == Streak.NONE && figures.isEmpty() && !songs && !artists
        return Plan(streak, figures, songs, artists, if (nothing) Empty.NOTHING_YET else Empty.NONE)
    }

    /** The number a [figure] shows. */
    fun value(s: ProfileStatsData, figure: Figure): Long =
        when (figure) {
            Figure.MONTH -> s.minutesMonth
            Figure.TOTAL -> s.minutesTotal
            Figure.PLAYS -> s.plays
        }

    /** "Desember 2026" (the month's own name in [locale], capitalised) for [at] ms in [zone]. */
    fun monthYear(at: Long, zone: ZoneId, locale: Locale): String {
        val d = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        // some Java runtimes have no stand-alone names for a language and give the month's number: the format name then
        val alone = d.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
        val name = if (alone.all { it.isDigit() }) d.month.getDisplayName(TextStyle.FULL, locale) else alone
        val month = name.replaceFirstChar { it.titlecase(locale) }
        return "$month ${d.year}"
    }
}
