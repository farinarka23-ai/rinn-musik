package com.auvalys.music.feature.you

/**
 * "Karakter kamu" (b58, owner: "various animals or mythological names that describe the listener's character, then
 * words about the traits"): twelve characters, each with one plain rule on the period's own listening. Pure and
 * unit-tested (RecapPersonaTest); the texts live in strings_b58_recap.xml (RecapPersonaText).
 *
 * The order is the tie-break order: when two rules are met equally strongly, the one listed first wins.
 */
internal enum class RecapCharacter {
    /** A long run of days in a row. */
    GARUDA,

    /** Long sessions. */
    DRAGON,

    /** Most of the listening late in the evening and at night (21.00 to 04.00). */
    OWL,

    /** Much of the listening in the morning (04.00 to 10.00). */
    ROOSTER,

    /** Most of the listening in the day (10.00 to 18.00). */
    BEE,

    /** Songs played again and again. */
    ELEPHANT,

    /** Mostly upbeat songs (the moods the app measured). */
    LION,

    /** Mostly calm songs. */
    DEER,

    /** Many genres. */
    DOLPHIN,

    /** Many different songs, few repeats. */
    BUTTERFLY,

    /** A little on most days. */
    TURTLE,

    /** Everyone else (and too little to say more). */
    CAT,
}

/** Why a character was given: which figure, and its numbers for the "why" line. */
internal enum class PersonaWhy {
    /** [RecapPersona.percent] of the listening between 21.00 and 04.00. */
    NIGHT,

    /** [RecapPersona.percent] between 04.00 and 10.00. */
    MORNING,

    /** [RecapPersona.percent] between 10.00 and 18.00. */
    DAYTIME,

    /** The top song was played [RecapPersona.count] times. */
    TOP_SONG,

    /** Each song was played [RecapPersona.count] times on average. */
    REPEATS,

    /** [RecapPersona.count] songs by [RecapPersona.count2] artists. */
    VARIETY,

    /** [RecapPersona.count] genres. */
    GENRES,

    /** The longest session lasted [RecapPersona.ms]. */
    SESSION,

    /** [RecapPersona.count] days in a row. */
    STREAK,

    /** Music on [RecapPersona.count] of [RecapPersona.count2] days. */
    DAYS,

    /** [RecapPersona.percent] of the measured listening upbeat. */
    UPBEAT,

    /** [RecapPersona.percent] calm. */
    CALM,

    /** The favourite hour, [RecapPersona.count] (0..23). */
    HOUR,

    /** Only the counts: [RecapPersona.count] songs in [RecapPersona.ms] of listening. */
    COUNTS,
}

/** The character of a recap and the figure behind it. */
internal class RecapPersona(
    val character: RecapCharacter,
    val why: PersonaWhy,
    val percent: Int = 0,
    val count: Int = 0,
    val count2: Int = 0,
    val ms: Long = 0L,
    /** How clearly the rule is met, 0..1 (0 for the fallback). */
    val strength: Float = 0f,
)

/** What the picker reads: the period's figures and the rankings' counts. */
internal class PersonaInput(
    val facts: RecapFacts,
    /** Different songs and artists in the period. */
    val songs: Int,
    val artists: Int,
    /** Plays of the most played song. */
    val topSongPlays: Int,
    /** Genres with at least [RecapPersonaPicker.GENRE_SHARE] of the known listening; -1 when the genres are unknown. */
    val genres: Int = -1,
)

/**
 * The rules (b58). Each rule has a threshold where it starts and a "full" value where it is met completely; its
 * strength is how far the figure has gone from the one to the other (0..1, plus a small head start so a rule that is
 * just met still beats the fallback). The strongest rule wins; equal strengths go to the character listed first in
 * [RecapCharacter]. Rules on the time of day need [MIN_PLAYS] plays and [MIN_MS] of listening, so a handful of songs
 * is not called a habit: such a recap is the cat, explained with its favourite hour.
 */
internal object RecapPersonaPicker {
    const val MIN_PLAYS = 3
    const val MIN_MS = 15L * 60_000L

    const val NIGHT_MIN = 0.45f
    const val NIGHT_FULL = 0.85f
    const val MORNING_MIN = 0.35f
    const val MORNING_FULL = 0.70f
    const val DAYTIME_MIN = 0.55f
    const val DAYTIME_FULL = 0.85f

    /** Plays per song from which the elephant counts (with at least [REPEAT_PLAYS] plays). */
    const val REPEAT_MIN = 3f
    const val REPEAT_FULL = 8f
    const val REPEAT_PLAYS = 15

    /** The top song's share of the plays from which the elephant counts (with at least [TOP_PLAYS] plays of it). */
    const val TOP_SHARE_MIN = 0.25f
    const val TOP_SHARE_FULL = 0.6f
    const val TOP_PLAYS = 8

    /** Different songs per play from which the butterfly counts, with at least [VARIETY_SONGS] songs. */
    const val VARIETY_MIN = 0.8f
    const val VARIETY_FULL = 1f
    const val VARIETY_SONGS = 40

    /** Genres from which the dolphin counts. */
    const val GENRES_MIN = 4
    const val GENRES_FULL = 7

    /** A genre counts for the dolphin from this share of the known listening. */
    const val GENRE_SHARE = 0.12f

    /** The longest session (minutes) from which the dragon counts. */
    const val SESSION_MIN = 120
    const val SESSION_FULL = 300

    const val STREAK_MIN = 14
    const val STREAK_FULL = 60

    /** The turtle: music on this share of the period's days (at least [STEADY_DAYS]), at most [STEADY_MINUTES] a day. */
    const val STEADY_MIN = 0.5f
    const val STEADY_FULL = 0.95f
    const val STEADY_DAYS = 7
    const val STEADY_MINUTES = 25

    const val UPBEAT_MIN = 0.5f
    const val UPBEAT_FULL = 0.85f
    const val CALM_MIN = 0.45f
    const val CALM_FULL = 0.8f

    /** Every rule that is met starts with this much strength. */
    private const val HEAD = 0.05f

    private fun strength(v: Float, min: Float, full: Float): Float = if (v < min) -1f else HEAD + (1f - HEAD) * ((v - min) / (full - min)).coerceIn(0f, 1f)

    private fun pct(part: Long, total: Long): Int = if (total <= 0L) 0 else Math.round(part * 100.0 / total).toInt()

    /** Every rule that is met, strongest first (equal ones in [RecapCharacter] order); the cat always comes last. */
    fun ranked(p: PersonaInput): List<RecapPersona> {
        val f = p.facts
        val total = f.totalMs
        val out = ArrayList<RecapPersona>()
        val enough = f.plays >= MIN_PLAYS && total >= MIN_MS
        if (enough) {
            val night = f.hoursMs(21, 4)
            strength(night.toFloat() / total, NIGHT_MIN, NIGHT_FULL).let { if (it >= 0f) out += RecapPersona(RecapCharacter.OWL, PersonaWhy.NIGHT, percent = pct(night, total), strength = it) }
            val morning = f.hoursMs(4, 10)
            strength(morning.toFloat() / total, MORNING_MIN, MORNING_FULL).let { if (it >= 0f) out += RecapPersona(RecapCharacter.ROOSTER, PersonaWhy.MORNING, percent = pct(morning, total), strength = it) }
            val day = f.hoursMs(10, 18)
            strength(day.toFloat() / total, DAYTIME_MIN, DAYTIME_FULL).let { if (it >= 0f) out += RecapPersona(RecapCharacter.BEE, PersonaWhy.DAYTIME, percent = pct(day, total), strength = it) }
            // the elephant: the stronger of "plays per song" and "the top song's share"
            val perSong = if (p.songs > 0 && f.plays >= REPEAT_PLAYS) f.plays.toFloat() / p.songs else 0f
            val repeat = strength(perSong, REPEAT_MIN, REPEAT_FULL)
            val topShare = if (f.plays > 0 && p.topSongPlays >= TOP_PLAYS) p.topSongPlays.toFloat() / f.plays else 0f
            val top = strength(topShare, TOP_SHARE_MIN, TOP_SHARE_FULL)
            if (repeat >= 0f || top >= 0f) {
                out +=
                    if (top >= repeat) {
                        RecapPersona(RecapCharacter.ELEPHANT, PersonaWhy.TOP_SONG, count = p.topSongPlays, strength = top)
                    } else {
                        RecapPersona(RecapCharacter.ELEPHANT, PersonaWhy.REPEATS, count = Math.round(perSong), strength = repeat)
                    }
            }
            if (p.songs >= VARIETY_SONGS && f.plays > 0) {
                strength(p.songs.toFloat() / f.plays, VARIETY_MIN, VARIETY_FULL).let { if (it >= 0f) out += RecapPersona(RecapCharacter.BUTTERFLY, PersonaWhy.VARIETY, count = p.songs, count2 = p.artists, strength = it) }
            }
            if (p.genres >= 0) {
                strength(p.genres.toFloat(), GENRES_MIN.toFloat(), GENRES_FULL.toFloat()).let { if (it >= 0f) out += RecapPersona(RecapCharacter.DOLPHIN, PersonaWhy.GENRES, count = p.genres, strength = it) }
            }
            strength((f.longestSessionMs / 60_000L).toFloat(), SESSION_MIN.toFloat(), SESSION_FULL.toFloat()).let { if (it >= 0f) out += RecapPersona(RecapCharacter.DRAGON, PersonaWhy.SESSION, ms = f.longestSessionMs, strength = it) }
            strength(f.longestStreak.toFloat(), STREAK_MIN.toFloat(), STREAK_FULL.toFloat()).let { if (it >= 0f) out += RecapPersona(RecapCharacter.GARUDA, PersonaWhy.STREAK, count = f.longestStreak, strength = it) }
            if (f.days >= STEADY_DAYS && f.spanDays > 0 && total / f.days <= STEADY_MINUTES * 60_000L) {
                strength(f.days.toFloat() / f.spanDays, STEADY_MIN, STEADY_FULL).let { if (it >= 0f) out += RecapPersona(RecapCharacter.TURTLE, PersonaWhy.DAYS, count = f.days, count2 = f.spanDays, strength = it) }
            }
            f.moods?.let { m ->
                val sum = m.sum()
                if (sum > 0L) {
                    strength(m[2].toFloat() / sum, UPBEAT_MIN, UPBEAT_FULL).let { if (it >= 0f) out += RecapPersona(RecapCharacter.LION, PersonaWhy.UPBEAT, percent = f.moodPercent(2), strength = it) }
                    strength(m[0].toFloat() / sum, CALM_MIN, CALM_FULL).let { if (it >= 0f) out += RecapPersona(RecapCharacter.DEER, PersonaWhy.CALM, percent = f.moodPercent(0), strength = it) }
                }
            }
        }
        out.sortWith(compareByDescending<RecapPersona> { it.strength }.thenBy { it.character.ordinal })
        out += cat(p)
        return out
    }

    /** The character of [p]. */
    fun pick(p: PersonaInput): RecapPersona = ranked(p).first()

    /** The cat, explained with the favourite hour when there is one, else with the counts. */
    private fun cat(p: PersonaInput): RecapPersona {
        val f = p.facts
        return if (f.peakHour >= 0 && f.plays >= 2) {
            RecapPersona(RecapCharacter.CAT, PersonaWhy.HOUR, count = f.peakHour)
        } else {
            RecapPersona(RecapCharacter.CAT, PersonaWhy.COUNTS, count = p.songs, ms = f.totalMs)
        }
    }
}
