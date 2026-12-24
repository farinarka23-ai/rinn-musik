package com.auvalys.music.feature.library

import com.auvalys.music.core.feature.Account
import java.io.InputStream

/**
 * Account abilities the library needs beyond [com.auvalys.music.core.feature.AccountBridge]. The account feature can
 * implement this on the same object it puts in [Account.bridge]; until it does, these actions stay local only.
 */
interface LibraryAccount {
    /**
     * Pulls one list from the account: "all", "liked", "library", "uploads", "albums", "artists", "playlists",
     * "podcasts", "later" (episodes for later) or "playlist:<YouTube id>". Without [force] the account's own rules
     * (auto-sync switch, cooldown) apply.
     */
    suspend fun syncList(kind: String, force: Boolean = false)

    suspend fun setInLibrary(videoId: String, inLibrary: Boolean)

    /** The entry ids (setVideoId) of a YouTube playlist, in order, as (videoId, setVideoId). */
    suspend fun playlistEntries(playlistId: String): List<Pair<String, String>>

    /** Uploads one file to the user's YouTube Music uploads. */
    suspend fun upload(fileName: String, sizeBytes: Long, open: () -> InputStream, onProgress: (Float) -> Unit)

    suspend fun deleteUpload(videoId: String)

    suspend fun setPlaylistCover(playlistId: String, jpeg: ByteArray)

    suspend fun removePlaylistCover(playlistId: String)

    suspend fun setPodcastSaved(podcastId: String, saved: Boolean)

    suspend fun setEpisodeForLater(videoId: String, saved: Boolean)
}

object LibraryAccounts {
    /** The extra account abilities when someone is signed in and the account feature offers them. */
    val active: LibraryAccount? get() = Account.active as? LibraryAccount

    val signedIn: Boolean get() = Account.active != null
}
