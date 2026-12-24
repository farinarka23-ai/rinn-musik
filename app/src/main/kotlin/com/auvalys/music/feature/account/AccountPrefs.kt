package com.auvalys.music.feature.account

import com.auvalys.music.core.settings.Pref

/** Settings of the YouTube Music account (never login secrets: those live in [YtSession]). */
object AccountPrefs {
    /** "Auto-sync with account" (12.3). */
    val AutoSync = Pref.bool("account_auto_sync", true)

    /** "More content": send the session with browse requests for personal feeds (12.1). */
    val MoreContent = Pref.bool("account_more_content", true)

    /** "Merge history from account" (12.5). */
    val MergeHistory = Pref.bool("account_merge_history", true)

    /** The welcome screen was finished (2.2). */
    val WelcomeDone = Pref.bool("account_welcome_done", false)

    /** When the last automatic full sync was queued (ms); 30 min cooldown. */
    val LastFullSyncAt = Pref.long("account_last_full_sync_at", 0L)
}
