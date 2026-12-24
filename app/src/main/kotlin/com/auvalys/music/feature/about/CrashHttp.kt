package com.auvalys.music.feature.about

import com.auvalys.music.core.seal.Sealed
import java.net.HttpURLConnection
import java.net.URL

/**
 * The send of a crash report with `HttpURLConnection` (contract 1.1: in the `:crash` process nothing of the app's
 * graph runs, so there is no OkHttp client). 8 s to connect, 10 s to read, no cookies, no auth header, no redirects, only
 * the JSON. The server's address, the route and the user agent are sealed strings (docs/spec/SEAL.md): the vault needs
 * only the application context, which `Application.onCreate` gives it in this process too.
 */
internal object CrashHttp {
    const val CONNECT_MS = 8_000
    const val READ_MS = 10_000

    /** The transport, or null when the vault is closed: a copy of the app that is not recognised sends no report. */
    fun transport(): CrashSender.Transport? {
        val url = Sealed.serverBase()?.let { CrashSender.url(it) } ?: return null
        val agent = Sealed.plainAgent() ?: return null
        return CrashSender.Transport { body ->
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = CONNECT_MS
                c.readTimeout = READ_MS
                c.requestMethod = "POST"
                c.doOutput = true
                c.useCaches = false
                c.instanceFollowRedirects = false
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("User-Agent", agent)
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
                val status = c.responseCode
                // the answer has no body that matters (204); reading it frees the connection
                try {
                    (if (status < 400) c.inputStream else c.errorStream)?.use { it.read(ByteArray(512)) }
                } catch (_: Exception) {
                }
                status
            } finally {
                c.disconnect()
            }
        }
    }
}
