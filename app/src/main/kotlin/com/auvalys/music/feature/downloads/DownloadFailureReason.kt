package com.auvalys.music.feature.downloads

import com.auvalys.music.R

/**
 * Turns the raw technical message a download gave up with ([DownloadEntity.error], English, from an exception) into
 * one honest, short Indonesian sentence (b63): the owner's "udah gw klik unduh malah ga masuk ke unduhan" traced to
 * a [Downloads.FAILED] row that nothing in the app ever showed. This is read both for the failure toast
 * ([DownloadEngine]) and for the menu row's subtitle when it offers "Coba lagi" ([com.auvalys.music.feature.menus.DownloadMenuRow]).
 */
internal object DownloadFailureReason {
    fun of(error: String?): Int {
        val e = error?.lowercase().orEmpty()
        return when {
            "no audio" in e -> R.string.downloads_reason_unavailable
            "does not play" in e -> R.string.downloads_reason_corrupt
            "no space" in e || "enospc" in e -> R.string.downloads_reason_storage
            "refused" in e || " 403" in e || " 410" in e -> R.string.downloads_reason_blocked
            "resolve host" in e || "unreachable" in e || "timeout" in e || "timed out" in e ||
                "reset" in e || "failed to connect" in e || "empty answer" in e -> R.string.downloads_reason_network
            else -> R.string.downloads_reason_generic
        }
    }
}
