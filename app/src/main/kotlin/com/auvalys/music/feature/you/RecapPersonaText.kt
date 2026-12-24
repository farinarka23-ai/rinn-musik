package com.auvalys.music.feature.you

import android.content.Context
import com.auvalys.music.R
import java.text.NumberFormat

/** The words of "Karakter kamu" and of the genres (b58), from strings_b58_recap.xml. */
internal object RecapPersonaText {
    fun nameId(c: RecapCharacter): Int =
        when (c) {
            RecapCharacter.GARUDA -> R.string.recap6_name_GARUDA
            RecapCharacter.DRAGON -> R.string.recap6_name_DRAGON
            RecapCharacter.OWL -> R.string.recap6_name_OWL
            RecapCharacter.ROOSTER -> R.string.recap6_name_ROOSTER
            RecapCharacter.BEE -> R.string.recap6_name_BEE
            RecapCharacter.ELEPHANT -> R.string.recap6_name_ELEPHANT
            RecapCharacter.LION -> R.string.recap6_name_LION
            RecapCharacter.DEER -> R.string.recap6_name_DEER
            RecapCharacter.DOLPHIN -> R.string.recap6_name_DOLPHIN
            RecapCharacter.BUTTERFLY -> R.string.recap6_name_BUTTERFLY
            RecapCharacter.TURTLE -> R.string.recap6_name_TURTLE
            RecapCharacter.CAT -> R.string.recap6_name_CAT
        }

    fun traitsId(c: RecapCharacter): Int =
        when (c) {
            RecapCharacter.GARUDA -> R.array.recap6_traits_GARUDA
            RecapCharacter.DRAGON -> R.array.recap6_traits_DRAGON
            RecapCharacter.OWL -> R.array.recap6_traits_OWL
            RecapCharacter.ROOSTER -> R.array.recap6_traits_ROOSTER
            RecapCharacter.BEE -> R.array.recap6_traits_BEE
            RecapCharacter.ELEPHANT -> R.array.recap6_traits_ELEPHANT
            RecapCharacter.LION -> R.array.recap6_traits_LION
            RecapCharacter.DEER -> R.array.recap6_traits_DEER
            RecapCharacter.DOLPHIN -> R.array.recap6_traits_DOLPHIN
            RecapCharacter.BUTTERFLY -> R.array.recap6_traits_BUTTERFLY
            RecapCharacter.TURTLE -> R.array.recap6_traits_TURTLE
            RecapCharacter.CAT -> R.array.recap6_traits_CAT
        }

    fun lineId(c: RecapCharacter): Int =
        when (c) {
            RecapCharacter.GARUDA -> R.string.recap6_line_GARUDA
            RecapCharacter.DRAGON -> R.string.recap6_line_DRAGON
            RecapCharacter.OWL -> R.string.recap6_line_OWL
            RecapCharacter.ROOSTER -> R.string.recap6_line_ROOSTER
            RecapCharacter.BEE -> R.string.recap6_line_BEE
            RecapCharacter.ELEPHANT -> R.string.recap6_line_ELEPHANT
            RecapCharacter.LION -> R.string.recap6_line_LION
            RecapCharacter.DEER -> R.string.recap6_line_DEER
            RecapCharacter.DOLPHIN -> R.string.recap6_line_DOLPHIN
            RecapCharacter.BUTTERFLY -> R.string.recap6_line_BUTTERFLY
            RecapCharacter.TURTLE -> R.string.recap6_line_TURTLE
            RecapCharacter.CAT -> R.string.recap6_line_CAT
        }

    fun genreId(g: Genre): Int =
        when (g) {
            Genre.POP_ID -> R.string.recap6_genre_POP_ID
            Genre.POP_JAWA -> R.string.recap6_genre_POP_JAWA
            Genre.DANGDUT -> R.string.recap6_genre_DANGDUT
            Genre.CAMPURSARI -> R.string.recap6_genre_CAMPURSARI
            Genre.KERONCONG -> R.string.recap6_genre_KERONCONG
            Genre.KPOP -> R.string.recap6_genre_KPOP
            Genre.JPOP -> R.string.recap6_genre_JPOP
            Genre.POP -> R.string.recap6_genre_POP
            Genre.INDIE -> R.string.recap6_genre_INDIE
            Genre.ROCK -> R.string.recap6_genre_ROCK
            Genre.METAL -> R.string.recap6_genre_METAL
            Genre.PUNK -> R.string.recap6_genre_PUNK
            Genre.HIPHOP -> R.string.recap6_genre_HIPHOP
            Genre.RNB -> R.string.recap6_genre_RNB
            Genre.ELECTRONIC -> R.string.recap6_genre_ELECTRONIC
            Genre.DJ -> R.string.recap6_genre_DJ
            Genre.JAZZ -> R.string.recap6_genre_JAZZ
            Genre.FOLK -> R.string.recap6_genre_FOLK
            Genre.RELIGI -> R.string.recap6_genre_RELIGI
            Genre.CLASSICAL -> R.string.recap6_genre_CLASSICAL
            Genre.REGGAE -> R.string.recap6_genre_REGGAE
            Genre.LATIN -> R.string.recap6_genre_LATIN
            Genre.COUNTRY -> R.string.recap6_genre_COUNTRY
            Genre.BLUES -> R.string.recap6_genre_BLUES
            Genre.LOFI -> R.string.recap6_genre_LOFI
        }

    fun name(context: Context, c: RecapCharacter): String = context.getString(nameId(c))

    fun traits(context: Context, c: RecapCharacter): List<String> = context.resources.getStringArray(traitsId(c)).toList()

    fun line(context: Context, c: RecapCharacter): String = context.getString(lineId(c))

    fun genre(context: Context, g: Genre): String = context.getString(genreId(g))

    /** The "why" line of [p]: the figure behind the character, in plain words. [topTitle] names the top song. */
    fun why(context: Context, p: RecapPersona, topTitle: String): String {
        val res = context.resources
        return when (p.why) {
            PersonaWhy.NIGHT -> context.getString(R.string.recap6_why_night, p.percent)
            PersonaWhy.MORNING -> context.getString(R.string.recap6_why_morning, p.percent)
            PersonaWhy.DAYTIME -> context.getString(R.string.recap6_why_daytime, p.percent)
            PersonaWhy.TOP_SONG -> res.getQuantityString(R.plurals.recap6_why_top_song, p.count, topTitle, p.count)
            PersonaWhy.REPEATS -> res.getQuantityString(R.plurals.recap6_why_repeats, p.count, p.count)
            PersonaWhy.VARIETY -> res.getQuantityString(R.plurals.recap6_why_variety, p.count2, p.count, p.count2)
            PersonaWhy.GENRES -> res.getQuantityString(R.plurals.recap6_why_genres, p.count, p.count)
            PersonaWhy.SESSION -> context.getString(R.string.recap6_why_session, duration(context, p.ms))
            PersonaWhy.STREAK -> res.getQuantityString(R.plurals.recap_streak_days, p.count, p.count)
            PersonaWhy.DAYS -> context.getString(R.string.recap6_why_days, p.count, p.count2)
            PersonaWhy.UPBEAT -> context.getString(R.string.recap6_why_upbeat, p.percent)
            PersonaWhy.CALM -> context.getString(R.string.recap6_why_calm, p.percent)
            PersonaWhy.HOUR -> context.getString(R.string.recap_most_at, RecapData.hour(context, p.count))
            PersonaWhy.COUNTS -> context.getString(R.string.recap6_why_counts, p.count, (p.ms / 60_000L).toInt())
        }
    }

    /** "3 jam 12 menit", or "48 menit" under an hour. */
    fun duration(context: Context, ms: Long): String {
        val minutes = ms / 60_000L
        return if (minutes >= 60) context.getString(R.string.recap6_hours_minutes, (minutes / 60).toInt(), (minutes % 60).toInt()) else context.getString(R.string.recap_minutes_count, NumberFormat.getIntegerInstance().format(minutes))
    }
}
