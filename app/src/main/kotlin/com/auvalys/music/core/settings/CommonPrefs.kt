package com.auvalys.music.core.settings

/**
 * Settings that several features read. Declared once here so every feature uses the same key and type (the library,
 * playback and YouTube areas each had their own copy; keys and types are identical).
 */
object CommonPrefs {
    val HideExplicit = Pref.bool("content_hide_explicit", false)
    val HideVideoSongs = Pref.bool("content_hide_video_songs", false)
    val HideShorts = Pref.bool("content_hide_shorts", false)

    /** "Pause listen history" (Privacy): no plays stored, none reported to YouTube. */
    val PauseListenHistory = Pref.bool("privacy_pause_listen_history", false)

    /** "Pause search history" (Privacy). */
    val PauseSearchHistory = Pref.bool("privacy_pause_search_history", false)
}
