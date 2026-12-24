package com.auvalys.music.ui.player

import java.util.Locale

/*
 * The full player's menu (the three-dot button; visual spec 7B.18): which entries it holds and when each can run, as
 * plain rules with no Compose in them, so a JVM test (PlayerMenuModelTest) can list them. The menu is the app's iOS
 * pull-down menu: the song, four round buttons, the "Lagu" rows, the "Suara" rows and "Tindakan lain".
 */

/** The 15 entries of the menu (the 16th thing of the old grid, the volume tile, is the player's own volume row now). */
internal enum class PlayerMenuEntry {
    PLAYLIST,
    SHARE,
    RADIO,
    TIMER,
    ALBUM,
    ARTIST,
    COPY_LINK,
    POSTER,
    LISTEN_TOGETHER,
    EQUALIZER,
    STYLE,
    TEMPO,
    AMBIENT,
    SYSTEM_EQ,
    MORE,
}

/**
 * What decides whether an entry can run, exactly as the old grid had it: a phone song has no radio, no link to copy and
 * no song card (the share button still runs while the share-as-video action exists); the artist and the album need
 * their ids; "Tambah ke playlist" and "Tindakan lain" need the item menus. Everything else always runs (Dengar bersama
 * asks for the account when it is tapped).
 *
 * Where the old grid dimmed a tile that could not run, the round buttons of the menu are dimmed the same way and a row
 * that could not run is left out (like the song menus of the app do).
 */
internal data class PlayerMenuState(
    val isLocal: Boolean,
    val hasShareVideo: Boolean,
    val itemMenus: Boolean,
    val hasArtist: Boolean,
    val hasAlbum: Boolean,
) {
    fun enabled(entry: PlayerMenuEntry): Boolean =
        when (entry) {
            PlayerMenuEntry.RADIO -> !isLocal
            PlayerMenuEntry.COPY_LINK -> !isLocal
            PlayerMenuEntry.SHARE -> !isLocal || hasShareVideo
            PlayerMenuEntry.PLAYLIST, PlayerMenuEntry.MORE -> itemMenus
            PlayerMenuEntry.ARTIST -> hasArtist
            PlayerMenuEntry.ALBUM -> hasAlbum
            else -> true
        }

    /** The four round buttons under the song, always shown (dimmed when they cannot run). */
    val palette: List<PlayerMenuEntry> get() = PALETTE

    /** The "Lagu" rows that can run. */
    val songRows: List<PlayerMenuEntry> get() = SONG_ROWS.filter { enabled(it) }

    /** The "Suara" rows (all of them can always run). */
    val soundRows: List<PlayerMenuEntry> get() = SOUND_ROWS.filter { enabled(it) }

    /** The last row, when it can run. */
    val lastRow: List<PlayerMenuEntry> get() = LAST_ROW.filter { enabled(it) }

    /** Every entry that is on offer, in the order the menu shows them. */
    val shown: List<PlayerMenuEntry> get() = palette + songRows + soundRows + lastRow

    companion object {
        val PALETTE = listOf(PlayerMenuEntry.PLAYLIST, PlayerMenuEntry.SHARE, PlayerMenuEntry.RADIO, PlayerMenuEntry.TIMER)
        val SONG_ROWS = listOf(PlayerMenuEntry.ALBUM, PlayerMenuEntry.ARTIST, PlayerMenuEntry.COPY_LINK, PlayerMenuEntry.POSTER, PlayerMenuEntry.LISTEN_TOGETHER)
        val SOUND_ROWS = listOf(PlayerMenuEntry.EQUALIZER, PlayerMenuEntry.STYLE, PlayerMenuEntry.TEMPO, PlayerMenuEntry.AMBIENT, PlayerMenuEntry.SYSTEM_EQ)
        val LAST_ROW = listOf(PlayerMenuEntry.MORE)

        /** Every entry of the menu in reading order. */
        val ALL: List<PlayerMenuEntry> = PALETTE + SONG_ROWS + SOUND_ROWS + LAST_ROW
    }
}

/**
 * The icon of every entry, as a key of the app's icon families (Bulat, Garis, iOS). Each entry has a shape of its own in
 * every family (PlayerMenuModelTest checks it): no two entries look alike, nothing falls back to a blank. The two keys
 * "people" and "phone_eq" are drawn for this menu (OwnIcons.kt, IosOldIcons.kt).
 */
internal object PlayerMenuIcons {
    fun key(entry: PlayerMenuEntry): String =
        when (entry) {
            PlayerMenuEntry.PLAYLIST -> "playlist_add"
            PlayerMenuEntry.SHARE -> "share"
            PlayerMenuEntry.RADIO -> "radio"
            PlayerMenuEntry.TIMER -> "timer"
            PlayerMenuEntry.ALBUM -> "album"
            PlayerMenuEntry.ARTIST -> "artist"
            PlayerMenuEntry.COPY_LINK -> "link"
            PlayerMenuEntry.POSTER -> "image"
            PlayerMenuEntry.LISTEN_TOGETHER -> "people"
            PlayerMenuEntry.EQUALIZER -> "equalizer"
            PlayerMenuEntry.STYLE -> "sparkles"
            PlayerMenuEntry.TEMPO -> "speed"
            PlayerMenuEntry.AMBIENT -> "moon"
            PlayerMenuEntry.SYSTEM_EQ -> "phone_eq"
            PlayerMenuEntry.MORE -> "more_horiz"
        }
}

/** The ids of the feature actions the menu places itself; any other player action of a feature gets a row of its own. */
internal val PlayerMenuKnownActions: Set<String> =
    setOf("sleep_timer", "tempo", "equalizer", "sound_style", "system_equalizer", "ambient", "poster", "share_song_card", "share_video", "listen_together")

/** The words the menu writes from live values. */
internal object PlayerMenuText {
    /**
     * The tempo as the "Tempo dan nada" row shows it: "1,0×" at normal speed (one decimal when that says it exactly),
     * "1,25×" otherwise, with the phone's decimal mark. A tempo off the normal speed wins over a pitch; with the normal
     * speed and a pitch it is [semitones] ("+2 semiton").
     */
    fun tempoValue(tempo: Float, semitones: Int, locale: Locale, semitoneText: (String) -> String): String =
        when {
            kotlin.math.abs(tempo - 1f) > 0.001f -> tempo(tempo, locale)
            semitones != 0 -> semitoneText(if (semitones > 0) "+$semitones" else "$semitones")
            else -> tempo(1f, locale)
        }

    fun tempo(tempo: Float, locale: Locale): String {
        val hundredths = Math.round(tempo * 100f)
        val tenths = hundredths % 10 == 0
        return String.format(locale, if (tenths) "%.1f×" else "%.2f×", hundredths / 100f)
    }

    /** The label of the round timer button: "Timer" alone, or "Timer" over the time left. */
    fun timerLabel(caption: String, left: String?): String = if (left == null) caption else "$caption\n$left"
}
