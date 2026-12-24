package com.auvalys.music.feature.playback

import com.auvalys.music.core.settings.Pref

/** The old single audio quality (key "playback_audio_quality"); only read once to move it to the three new keys. */
enum class AudioQuality { AUTO, HIGH, LOW }

/**
 * How much of YouTube's audio to take (FEATURES 14.15): Tinggi = the best stream (about 160 kbps Opus), Sedang = about
 * 70 kbps, Hemat = the smallest (about 50 kbps). Songs on the phone always play from their own file.
 */
enum class StreamQuality { HIGH, MEDIUM, LOW }

/**
 * Settings of the player's behaviour (Settings > Sound and playback). Key names are permanent.
 *
 * A few keys at the end belong to other pages (content filters, privacy); the player only reads them. Their owners
 * must declare them with the same key and type.
 */
object PlaybackPrefs {
    // Player group
    /** The old single setting; [QualityMigration] moves it to the three keys below and removes it. */
    val Quality = Pref.enum("playback_audio_quality", AudioQuality.AUTO)
    val QualityWifi = Pref.enum("playback_quality_wifi", StreamQuality.HIGH)
    // Tinggi too: Sedang gave about 70 kbps Opus on mobile data and sounded dull next to other apps (owner, 30 Nov 2026)
    val QualityMobile = Pref.enum("playback_quality_mobile", StreamQuality.HIGH)
    val QualityDownload = Pref.enum("playback_quality_download", StreamQuality.HIGH)
    val DataSaver = Pref.bool("playback_data_saver", false)
    val DataSaverMobileOnly = Pref.bool("playback_data_saver_mobile_only", true)
    val Crossfade = Pref.bool("playback_crossfade", false)
    /** Whole seconds 1-15, stored as a float for the slider row. */
    val CrossfadeSeconds = Pref.float("playback_crossfade_seconds", 5f)
    val CrossfadeSkipGapless = Pref.bool("playback_crossfade_skip_gapless", true)

    // Sleep timer group
    val SleepAuto = Pref.bool("playback_sleep_auto", false)
    /** The automatic sleep timer's days and windows, see [com.auvalys.music.feature.playback.sleep.SleepSchedule]. */
    val SleepSchedule = Pref.optString("playback_sleep_schedule")
    val SleepStopAtEnd = Pref.bool("playback_sleep_stop_at_end", false)
    val SleepFade = Pref.bool("playback_sleep_fade", false)
    val SleepDefaultMinutes = Pref.int("playback_sleep_default_min", 30)

    // Queue group
    val PersistentQueue = Pref.bool("playback_persistent_queue", true)
    val AutoLoadMore = Pref.bool("playback_auto_load_more", true)
    /** Tapping a single song starts its radio (Home, search, discovery). */
    val AutoRadio = Pref.bool("playback_auto_radio", true)
    val Autoplay = Pref.bool("playback_autoplay", true)
    val AutoplayNoRepeat = Pref.bool("playback_autoplay_no_repeat", true)
    val NoAutoLoadRepeatAll = Pref.bool("playback_no_autoload_repeat_all", false)
    /** Newly liked songs are downloaded (the downloads feature reads this). */
    val AutoDownloadOnLike = Pref.bool("playback_auto_download_like", false)
    val SimilarContent = Pref.bool("playback_similar_content", true)
    val PersistentShuffle = Pref.bool("playback_persistent_shuffle", true)
    val RememberShuffleRepeat = Pref.bool("playback_remember_shuffle_repeat", true)
    val ShuffleListFirst = Pref.bool("playback_shuffle_list_first", false)
    val NoDuplicates = Pref.bool("playback_no_duplicates", false)
    val AutoSkipOnError = Pref.bool("playback_auto_skip_error", false)

    // Misc group
    val StopOnTaskClear = Pref.bool("playback_stop_on_task_clear", false)
    val PauseOnMute = Pref.bool("playback_pause_on_mute", false)
    val ResumeOnBluetooth = Pref.bool("playback_resume_bluetooth", false)
    val KeepPlayingNextToGames = Pref.bool("playback_keep_playing_games", false)

    /** "Mode video" (old Lainnya group, default on): the player can switch to the music video. */
    val VideoMode = Pref.bool("playback_video_mode", true)

    /** "Putar video otomatis dari hasil Video" (default on). */
    val VideoAutoplay = Pref.bool("playback_video_autoplay", true)

    /** The Audio | Video pill's last choice, used for songs not chosen yet (true = Video; starts as Audio). */
    val VideoDefault = Pref.bool("playback_video_default", false)

    // Audio output (b67): "Presisi keluaran" and "Utamakan DAC USB"
    val OutputPrecision = Pref.enum("output_precision", com.auvalys.music.playback.OutputPrecision.PCM16)
    val PreferUsbDac = Pref.bool("output_prefer_usb_dac", false)

    // Hi-Fi streaming (b59): Auvalys API
    val HifiEnabled = Pref.bool("hifi_enabled", false)
    val HifiQualityWifi = Pref.enum("hifi_quality_wifi", com.auvalys.music.playback.HifiQuality.LOSSLESS)
    val HifiQualityMobile = Pref.enum("hifi_quality_mobile", com.auvalys.music.playback.HifiQuality.VERY_HIGH)

    // Internal state
    val QueueLocked = Pref.bool("playback_queue_locked", false)
    val AppVolume = Pref.float("playback_app_volume", 1f)

    // Owned by other pages; read here
    val HideExplicit = Pref.bool("content_hide_explicit", false)
    val HideVideoSongs = Pref.bool("content_hide_video_songs", false)
    /** "Add to playlist position": true = beginning of the playlist. */
    val PlaylistAddAtStart = Pref.bool("content_playlist_add_start", true)
    val PauseListenHistory = Pref.bool("privacy_pause_listen_history", false)
}
