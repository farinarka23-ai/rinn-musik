package com.auvalys.music.feature.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.core.settings.Prefs
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Track

/** "Language and content" settings (26.3). Other features may read them (library: hide explicit / video / Shorts). */
object ContentPrefs {
    /** YouTube content language code ("" = system default). */
    val Language = Pref.string("content_language", "")

    /** YouTube content country code ("" = system default). */
    val Country = Pref.string("content_country", "")

    val HideExplicit = com.auvalys.music.core.settings.CommonPrefs.HideExplicit
    val HideVideoSongs = com.auvalys.music.core.settings.CommonPrefs.HideVideoSongs

    /** Drop the Videos section and video-looking rows from search results (default on). */
    val HideSearchVideos = Pref.bool("content_hide_search_videos", true)

    /** A music video found in search starts as its audio version (default on). */
    val PreferAudio = Pref.bool("content_prefer_audio", true)
    val HideShorts = com.auvalys.music.core.settings.CommonPrefs.HideShorts

    val ArtistDescription = Pref.bool("content_artist_description", true)

    val HomeRandomOrder = Pref.bool("content_home_random_order", false)
    val QuickPicks = Pref.enum("content_quick_picks", QuickPicksMode.QUICK_PICKS)

    /** Keep the "Weekly most" and "Monthly most" playlists (turning it off deletes both). */
    val StatsPlaylists = Pref.bool("content_stats_playlists", true)
}

enum class QuickPicksMode { QUICK_PICKS, LAST_SONG }

/** The content filters in effect. */
data class ContentFilter(val hideExplicit: Boolean, val hideVideo: Boolean, val hideShorts: Boolean) {
    fun keep(item: MusicItem): Boolean =
        when (item) {
            is Track -> !(hideExplicit && item.explicit) && !(hideVideo && item.isVideo && !item.isEpisode) && !(hideShorts && isShort(item))
            is Album -> !(hideExplicit && item.explicit)
            is Playlist -> !(hideShorts && item.playlistId.startsWith("SS"))
            else -> true
        }

    fun <T : MusicItem> apply(items: List<T>): List<T> = if (hideExplicit || hideVideo || hideShorts) items.filter(::keep) else items

    companion object {
        val NONE = ContentFilter(false, false, false)

        fun now(prefs: Prefs) = ContentFilter(prefs.now(ContentPrefs.HideExplicit), prefs.now(ContentPrefs.HideVideoSongs), prefs.now(ContentPrefs.HideShorts))

        @Composable
        fun current(prefs: Prefs): ContentFilter {
            val e by prefs.state(ContentPrefs.HideExplicit)
            val v by prefs.state(ContentPrefs.HideVideoSongs)
            val s by prefs.state(ContentPrefs.HideShorts)
            return remember(e, v, s) { ContentFilter(e, v, s) }
        }

        /** A YouTube Short: a video of at most a minute. */
        fun isShort(t: Track): Boolean = t.isVideo && (t.durationSec ?: Int.MAX_VALUE) in 1..60
    }
}
