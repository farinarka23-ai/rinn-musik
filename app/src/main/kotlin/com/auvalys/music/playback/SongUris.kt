package com.auvalys.music.playback

/**
 * The app's own song addresses: a queue item plays "auvalys://song/<videoId>" and the player's sources turn it into the
 * real stream when the bytes are needed. Items written under the earlier names carry "zaneva://song/<videoId>" (Zaneva)
 * or "auralys://song/<videoId>" (Auralys); the sources and the cache still take those (compatibility, never written).
 */
internal object SongUris {
    const val SCHEME = "auvalys"

    /** Compatibility: the schemes of song addresses from before the renames to Auvalys and to Zaneva (read, never written). */
    val OLD_SCHEMES = listOf("zaneva", "auralys")

    const val SONG_HOST = "song"
    const val CACHED_HOST = "cached"

    /** True for the scheme of a song address, new or old (Android lower-cases schemes; any case is accepted). */
    fun isSongScheme(scheme: String?): Boolean = scheme.equals(SCHEME, ignoreCase = true) || OLD_SCHEMES.any { scheme.equals(it, ignoreCase = true) }

    /** The address a queue item plays for [videoId]. */
    fun song(videoId: String): String = "$SCHEME://$SONG_HOST/$videoId"

    /** The address of a song read from the cache only. */
    fun cached(videoId: String): String = "$SCHEME://$CACHED_HOST/$videoId"
}
