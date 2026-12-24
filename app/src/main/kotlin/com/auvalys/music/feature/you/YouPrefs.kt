package com.auvalys.music.feature.you

import com.auvalys.music.core.settings.Pref

/** Listening history, search history and streak settings (11, 26.5). */
object YouPrefs {
    /** "Pause listen history": no plays are stored and none are reported to YouTube. */
    val PauseListenHistory = com.auvalys.music.core.settings.CommonPrefs.PauseListenHistory

    /** "Pause search history". */
    val PauseSearchHistory = com.auvalys.music.core.settings.CommonPrefs.PauseSearchHistory

    /** Streak banner on Home and the You tab. */
    val StreakOnHome = Pref.bool("you_streak_on_home", true)

    /** Local epoch day up to which "Clear listen history" removed plays; the account merge skips those days. */
    val ClearedUpToDay = Pref.long("you_cleared_up_to_day", -1L)

    /** Used streak recoveries as "<usedOnDay>:<filledDay>" (local epoch days); kept about 400 days. */
    val StreakRecoveries = Pref.stringSet("you_streak_recoveries", emptySet())

    /** When the Weekly/Monthly most playlists were last rebuilt (ms). */
    val StatsPlaylistsBuiltAt = Pref.long("you_stats_playlists_built_at", 0L)
}
