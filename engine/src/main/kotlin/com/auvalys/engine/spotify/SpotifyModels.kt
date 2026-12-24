package com.auvalys.engine.spotify

/** A song as Spotify lists it. Spotify audio is never played; songs are matched to YouTube Music. */
data class SpotifyTrack(
    val title: String,
    val artists: List<String>,
    val album: String? = null,
    val durationMs: Long? = null,
    /** spotify:track:... when known. */
    val uri: String? = null,
    val albumUri: String? = null,
    val coverUrl: String? = null,
) {
    val artistLine: String get() = artists.joinToString(", ")
}

/** One entry of the user's Spotify library list. */
data class SpotifyPlaylistInfo(
    /** spotify:playlist:<id>, or [LIKED_SONGS_URI] for Liked Songs. */
    val uri: String,
    val name: String,
    val owner: String? = null,
    val coverUrl: String? = null,
) {
    val id: String get() = uri.substringAfterLast(':')
    val isLikedSongs: Boolean get() = uri == LIKED_SONGS_URI

    companion object {
        const val LIKED_SONGS_URI = "spotify:collection:tracks"

        /** Spotify's own Liked Songs picture. */
        const val LIKED_SONGS_IMAGE = "https://misc.scdn.co/liked-songs/liked-songs-640.jpg"
    }
}

data class SpotifyPlaylistsPage(val items: List<SpotifyPlaylistInfo>, val total: Int?, val received: Int)

/** One page of a playlist's (or Liked Songs') songs. */
data class SpotifyTrackPage(
    val name: String? = null,
    val owner: String? = null,
    /** The widest cover of the playlist. */
    val coverUrl: String? = null,
    /** How many songs Spotify says the list has. */
    val total: Int? = null,
    val tracks: List<SpotifyTrack>,
    /** Entries that are not songs (episodes, local files, audiobooks, unavailable entries). */
    val skipped: Int = 0,
    /** Entries in this page including the skipped ones (to know where the next page starts). */
    val received: Int = tracks.size + skipped,
)

data class SpotifyProfile(val name: String?, val username: String?, val avatarUrl: String?)

/** A usable web-player token (never logged). */
data class SpotifyToken(
    val accessToken: String,
    val clientId: String,
    val expiresAtMs: Long,
) {
    override fun toString(): String = "SpotifyToken(clientId=$clientId, expiresAtMs=$expiresAtMs)"
}

/** The public embed page of a playlist or album (link import). */
data class SpotifyEmbedPage(
    val title: String?,
    val coverUrl: String?,
    val tracks: List<SpotifyTrack>,
    val skipped: Int,
)

/** Why a Spotify call failed, in the terms the screens show. */
sealed class SpotifyException(message: String, cause: Throwable? = null) : java.io.IOException(message, cause) {
    /** HTTP 401: the token is not accepted. */
    class Unauthorized : SpotifyException("unauthorized")

    /** HTTP 429. */
    class Busy : SpotifyException("busy")

    /** A query identifier was retired or the answer had an unexpected shape. */
    class Changed(message: String) : SpotifyException(message)

    /** The sign-in is gone (the page asked to log in again, or only anonymous tokens came). */
    class SignInExpired : SpotifyException("sign-in expired")

    /** No network. */
    class Offline(cause: Throwable? = null) : SpotifyException("offline", cause)

    /** Anything else (HTTP error, oversized answer, refused address, timeout). */
    class Failed(message: String, cause: Throwable? = null) : SpotifyException(message, cause)
}
