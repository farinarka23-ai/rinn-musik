package com.auvalys.music.core.feature

/**
 * The signed-in YouTube Music account, as other features see it. The account feature sets [bridge]; library,
 * playlists and menus call it to mirror the user's changes to YouTube (they always update the local database first).
 *
 * Every call is safe to make at any time: when nobody is signed in, or YouTube fails, it does nothing remotely and
 * never throws (failures are logged). Phone songs ("local:" ids) are never sent.
 */
interface AccountBridge {
    val signedIn: Boolean

    suspend fun setLiked(videoId: String, liked: Boolean)

    /** Saves or removes an album or playlist in the YouTube library. */
    suspend fun setSaved(browseIdOrPlaylistId: String, saved: Boolean)

    suspend fun setSubscribed(channelId: String, subscribed: Boolean)

    /** Creates a playlist on YouTube and returns its id. */
    suspend fun createPlaylist(title: String, description: String?, privacy: String, videoIds: List<String>): String?

    suspend fun renamePlaylist(playlistId: String, title: String, description: String?)

    suspend fun deletePlaylist(playlistId: String)

    suspend fun addToPlaylist(playlistId: String, videoIds: List<String>)

    /** Removes entries by their YouTube entry ids (setVideoId) and video ids. */
    suspend fun removeFromPlaylist(playlistId: String, entries: List<Pair<String, String>>)

    /** Moves entry [setVideoId] in front of [beforeSetVideoId] (null = to the end). */
    suspend fun movePlaylistEntry(playlistId: String, setVideoId: String, beforeSetVideoId: String?)

    // ---- added by the account feature; all have safe defaults --------------------------------------------------

    /** "Auto-sync with account" is on (and someone is signed in). */
    val autoSync: Boolean get() = false

    /** Adds a song to the account's library or removes it ("Add to library" in menus). */
    suspend fun setInLibrary(videoId: String, inLibrary: Boolean) {}

    /** Saves an episode in "Episodes for later" or removes it. */
    suspend fun setEpisodeSaved(videoId: String, saved: Boolean) {}

    /** Saves a podcast show ("MPSP..." id or its playlist id) in the account's library or removes it. */
    suspend fun setPodcastSaved(podcastId: String, saved: Boolean) {}

    /** Removes one entry from the account's YouTube listening history ([token] from the history list). */
    suspend fun removeFromHistory(token: String): Boolean = false

    /**
     * Uploads a music file to the account's YouTube Music uploads. [onProgress] gets 0..1. Returns null on success,
     * else a short message for the user.
     */
    suspend fun uploadSong(uri: android.net.Uri, onProgress: (Float) -> Unit): String? = "not signed in"

    /**
     * Pulls one list from YouTube now (opening a Library tab or list). Does nothing when signed out, when auto-sync is
     * off (unless [force]), or while a full sync is queued or running.
     */
    suspend fun syncList(list: SyncList, force: Boolean = false) {}

    /** Syncs one linked playlist (its local row id); the playlist's "Sync" row. */
    suspend fun syncPlaylist(localPlaylistId: String) {}

    /** Full sync. Without [force] it honours the switch and the 30 min cooldown; with it (pull-to-refresh) it does not. */
    suspend fun syncAll(force: Boolean = false) {}
}

/** The lists [AccountBridge.syncList] can pull. */
enum class SyncList {
    LIKED_SONGS,
    LIBRARY_SONGS,
    UPLOADED_SONGS,
    SAVED_ALBUMS,
    UPLOADED_ALBUMS,
    ARTISTS,
    PODCASTS,
    EPISODES_FOR_LATER,
    PLAYLISTS,
}

object Account {
    @Volatile var bridge: AccountBridge? = null

    /** The bridge when someone is signed in, else null. */
    val active: AccountBridge? get() = bridge?.takeIf { it.signedIn }
}
