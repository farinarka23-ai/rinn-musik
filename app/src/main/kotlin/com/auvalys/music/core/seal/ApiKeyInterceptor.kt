package com.auvalys.music.core.seal

import okhttp3.Interceptor
import okhttp3.Response

/**
 * Adds the streaming API's key (`X-API-Key`, b65) to every request for the app's own server, and to nothing else.
 *
 * It is a NETWORK interceptor on the app's one shared client, so it runs once per hop: a Hi-Fi stream answers 307 to an
 * outside CDN, and that hop goes to another host and never carries the key. Search, the player, downloads, the FLAC
 * header probe and the image loader all use that client, so they all get it from here.
 */
internal object ApiKeyInterceptor : Interceptor {
    private const val HEADER = "X-API-Key"

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val host = Sealed.serverHost()
        if (host == null || !request.url.host.equals(host, ignoreCase = true) || request.header(HEADER) != null) {
            return chain.proceed(request)
        }
        val key = Sealed.apiKey() ?: return chain.proceed(request)
        return chain.proceed(request.newBuilder().header(HEADER, key).build())
    }
}
