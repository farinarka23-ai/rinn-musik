package com.auvalys.music.feature.backup

/**
 * The settings a restore may write (security audit SEC-08). A backup file or a cloud backup is data from outside: until
 * now a restore wrote every key that was not a secret by name, so a backup could also set where the translation sends
 * the lyrics (`lyrics_tr_base_url` and its provider) and use the key the user had stored. Now only the keys of
 * [ALLOWED] are written (the user's look, playback, library, lyrics and sound preferences); a key that is unknown, a
 * secret ([Secrets]) or in [NEVER] is skipped. The unit test `RestorableSettingsTest` reads every `Pref.*("key")` of
 * the sources and fails when a new setting is in neither list, so each new setting is classified on purpose.
 */
internal object RestorableSettings {
    /** Settings of this phone or about other services that a restore never writes, and why. */
    val NEVER: Set<String> =
        setOf(
            // where the lyrics go and with what: they belong to the stored API key, which a restore never writes (SEC-08)
            "lyrics_tr_base_url", "lyrics_tr_provider", "lyrics_tr_models", "lyrics_tr_prompt",
            // publishes the user's listening stats: switched on by the user on this phone only
            "profile_share_stats",
            // the launcher icon is a component switch, not only a setting
            "look_launcher_icon",
            // markers of this phone: update notices, scans, history clearing, generated lists
            "update_notified_code", "privacy_history_cleared_at", "you_cleared_up_to_day", "you_stats_playlists_built_at", "local_last_scan_at", "local_permission_asked",
        )

    /** The user's preferences that a restore writes. */
    val ALLOWED: Set<String> =
        setOf(
            "artist_aliases", "canvas_enabled", "canvas_spotify", "chord_mode", "chord_note_seen", "content_app_language",
            "content_artist_description", "content_country", "content_hide_explicit", "content_hide_search_videos", "content_hide_shorts",
            "content_hide_video_songs", "content_home_random_order", "content_language", "content_playlist_add_start", "content_prefer_audio",
            "content_quick_picks", "content_stats_playlists", "crossfade_seconds", "downloads_auto_on_like", "downloads_cache_enabled",
            "downloads_cache_max_mb", "downloads_image_cache_max_mb", "island_accent_color", "island_auto_close", "island_border_color",
            "island_border_width", "island_button_style", "island_camera_gap", "island_card_layout", "island_card_roundness",
            "island_card_same_roundness", "island_card_width", "island_cover_blur", "island_cover_shape", "island_cover_size",
            "island_custom_bottom", "island_custom_top", "island_distance", "island_enabled", "island_eq_color", "island_eq_style",
            "island_fit_camera", "island_glass_shine", "island_glow", "island_glow_color", "island_glow_intensity", "island_haptics",
            "island_land_distance", "island_land_x", "island_long_press", "island_opacity", "island_pill_content", "island_pill_height",
            "island_pill_width", "island_position_mode", "island_roundness", "island_shift", "island_show_artist", "island_show_buttons",
            "island_show_lyrics", "island_show_progress", "island_size", "island_spin_cover", "island_style", "island_tap", "island_text_color",
            "island_text_size", "island_x", "library_albums_desc", "library_albums_filter", "library_albums_grid", "library_albums_sort",
            "library_all_desc", "library_all_grid", "library_all_sort", "library_artists_desc", "library_artists_filter", "library_artists_grid",
            "library_artists_sort", "library_default_tab", "library_grid_size", "library_playlists_desc", "library_playlists_grid",
            "library_playlists_sort", "library_podcasts_filter", "library_songs_desc", "library_songs_filter", "library_songs_sort",
            "library_top_length", "local_desc", "local_sort", "look_collapse_nav_bar", "look_color_mode", "look_crop_album_art", "look_custom_color",
            "look_default_tab", "look_density", "look_display_style", "look_dynamic_icon_colors", "look_font", "look_font_weight",
            "look_full_screen_cover", "look_glass_blur", "look_glass_lens", "look_hide_player_thumbnail", "look_high_refresh_rate",
            "look_icon_style", "look_ios_motion", "look_mini_background", "look_player_background", "look_player_button_colors", "look_shade",
            "look_slider_style", "look_slim_bar", "look_swipe_songs", "look_swipe_to_change_song", "look_theme_mode", "lyrics_agent_positions",
            "lyrics_auto_scroll", "lyrics_blur_other_lines", "lyrics_hide_status_bar", "lyrics_interval_dots", "lyrics_line_spacing",
            "lyrics_lock_screen", "lyrics_roman_as_main", "lyrics_roman_languages", "lyrics_roman_line_by_line", "lyrics_small_line",
            "lyrics_source_order", "lyrics_sources_off", "lyrics_tap_to_seek", "lyrics_text_position", "lyrics_text_size",
            "lyrics_tr_deepl_formality", "lyrics_tr_language", "lyrics_tr_mode", "pages_artist_songs_descending", "pages_artist_songs_sort",
            "perf_custom_animated_covers", "perf_custom_full_images", "perf_custom_glass_blur", "perf_custom_glass_lens", "perf_custom_high_refresh",
            "perf_custom_lyric_blur", "perf_custom_prepare_screens", "perf_custom_smooth_motion", "perf_custom_video_1080", "perf_level",
            "perf_test_fps", "perf_test_pick", "perf_test_slow", "playback_app_volume", "playback_audio_quality", "playback_auto_download_like",
            "playback_auto_load_more", "playback_auto_radio", "playback_auto_skip_error", "playback_autoplay", "playback_autoplay_no_repeat",
            "playback_crossfade", "playback_crossfade_seconds", "playback_crossfade_skip_gapless", "playback_data_saver",
            "playback_data_saver_mobile_only", "playback_keep_playing_games", "playback_no_autoload_repeat_all", "playback_no_duplicates",
            "playback_pause_on_mute", "playback_persistent_queue", "playback_persistent_shuffle", "playback_quality_download",
            "playback_quality_mobile", "playback_quality_wifi", "playback_queue_locked", "playback_remember_shuffle_repeat",
            "playback_resume_bluetooth", "playback_shuffle_list_first", "playback_similar_content", "playback_sleep_auto",
            "playback_sleep_default_min", "playback_sleep_fade", "playback_sleep_schedule", "playback_sleep_stop_at_end",
            "playback_stop_on_task_clear", "playback_video_autoplay", "playback_video_default", "playback_video_mode", "player_keep_screen_on",
            "playlists_add_dialog_desc", "playlists_add_dialog_sort", "playlists_add_position", "playlists_edit_locked", "playlists_entry_desc",
            "playlists_entry_sort", "playlists_swipe_to_remove", "poster_video_fps", "poster_video_height", "privacy_pause_listen_history",
            "privacy_pause_search_history", "search_source", "sound_eq_enabled", "sound_loudness_level", "sound_normalization",
            "sound_pitch_semitones", "sound_skip_silence", "sound_style", "sound_tempo", "update_notify", "you_streak_on_home",
            "you_streak_recoveries",
        )

    /** True when a restore may write [key]. */
    fun allows(key: String): Boolean = key in ALLOWED && key !in NEVER && !Secrets.isSecret(key)
}
