package com.auvalys.engine.net

/**
 * How we introduce ourselves to YouTube. [fields] are added to `context.client` as they are.
 *
 * Names, versions and user agents are the public values that yt-dlp (public domain) documents; they change over time, so
 * the app can replace them from a remote config without an update.
 */
class ClientProfile(
    val clientName: String,
    val clientId: Int,
    val clientVersion: String,
    /** Asked for at every request: the browser-like agents come from [BrowserAgents], which the app fills at start. */
    private val agent: () -> String,
    val host: String = "www.youtube.com",
    val fields: Map<String, Any> = emptyMap(),
    /** Cookies and the SAPISID hash are only understood by the web clients. */
    val acceptsLogin: Boolean = false,
) {
    constructor(
        clientName: String,
        clientId: Int,
        clientVersion: String,
        userAgent: String,
        host: String = "www.youtube.com",
        fields: Map<String, Any> = emptyMap(),
        acceptsLogin: Boolean = false,
    ) : this(clientName, clientId, clientVersion, { userAgent }, host, fields, acceptsLogin)

    val userAgent: String get() = agent()

    val origin: String get() = "https://$host"

    override fun toString(): String = "ClientProfile($clientName $clientVersion)"
}

object Clients {
    /** YouTube Music website: search, browse pages, queue, lyrics, library. */
    val WEB_MUSIC =
        ClientProfile(
            clientName = "WEB_REMIX",
            clientId = 67,
            clientVersion = "1.20260707.12.00",
            agent = { BrowserAgents.chrome140 },
            host = "music.youtube.com",
            acceptsLogin = true,
        )

    /** The YouTube website: only used for song details (description, views), never for streams. */
    val WEB =
        ClientProfile(
            clientName = "WEB",
            clientId = 1,
            clientVersion = "2.20260701.00.00",
            agent = { BrowserAgents.chrome140 },
            host = "www.youtube.com",
        )

    /** Apple Vision Pro app: plain audio URLs (Opus and AAC) without a PO token or the JS player. */
    val VISION_OS =
        ClientProfile(
            clientName = "VISIONOS",
            clientId = 101,
            clientVersion = "1.02",
            userAgent =
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            fields =
                mapOf(
                    "deviceMake" to "Apple",
                    "deviceModel" to "RealityDevice17,1",
                    "osName" to "visionOS",
                    "osVersion" to "26.5.23O471",
                ),
        )

    /** YouTube Studio for iOS: plain AAC URLs without a PO token; the fallback when the visionOS client is refused. */
    val IOS_PRODUCER =
        ClientProfile(
            clientName = "IOS_PRODUCER",
            clientId = 92,
            clientVersion = "0.147.945",
            userAgent = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            fields =
                mapOf(
                    "deviceMake" to "Apple",
                    "deviceModel" to "iPhone16,2",
                    "osName" to "iPhone",
                    "osVersion" to "18.3.2.22D82",
                ),
        )

    /** Order in which the player is asked for a song's audio. */
    val PLAYBACK_ORDER: List<ClientProfile> = listOf(VISION_OS, IOS_PRODUCER)
}
