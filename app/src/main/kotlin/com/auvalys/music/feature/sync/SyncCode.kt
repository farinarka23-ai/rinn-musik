package com.auvalys.music.feature.sync

import java.net.URLDecoder
import java.util.Base64

/**
 * What the PC's QR code (or a pasted code) carries:
 * `auralys://sync?v=1&h=<ip1>,<ip2>,...&p=<port>&k=<key>&n=<PC name>` (the PC app's current name), or the same after
 * `auvalys://sync` once the PC app carries the new name (or `zaneva://sync`, the name in between). Only the addresses
 * that are on a local network are kept ([SyncHosts]).
 */
class SyncCode(val hosts: List<String>, val port: Int, val key: ByteArray, val pcName: String) {
    override fun toString(): String = "SyncCode(hosts=${hosts.size}, port=$port, name=$pcName)" // never the key
}

sealed interface SyncCodeResult {
    class Ok(val code: SyncCode) : SyncCodeResult

    /** A sync code of another protocol version. */
    data object WrongVersion : SyncCodeResult

    /** Not an Auvalys PC sync code at all. */
    data object Invalid : SyncCodeResult

    /** A sync code, but none of its addresses is on a local network (a public address is never connected to, SEC-01). */
    data object NotLocal : SyncCodeResult
}

object SyncCodes {
    /** The new name of a sync code. */
    const val PREFIX = "auvalys://sync"

    /**
     * Compatibility: the earlier names, still read. "auralys://sync" is a wire name shared with the PC app: its codes
     * still start with it until the PC app is renamed.
     */
    val OLD_PREFIXES = listOf("zaneva://sync", "auralys://sync")
    const val MAX_HOSTS = 16

    fun parse(raw: String?): SyncCodeResult {
        val text = raw?.trim().orEmpty()
        if (text.length > 4096) return SyncCodeResult.Invalid
        val prefix = (listOf(PREFIX) + OLD_PREFIXES).firstOrNull { text.regionMatches(0, it, 0, it.length, ignoreCase = true) } ?: return SyncCodeResult.Invalid
        var rest = text.substring(prefix.length)
        if (rest.startsWith("/")) rest = rest.substring(1)
        if (!rest.startsWith("?")) return SyncCodeResult.Invalid
        val params = HashMap<String, String>()
        for (part in rest.substring(1).split('&')) {
            if (part.isEmpty()) continue
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val name = part.substring(0, eq).lowercase()
            val value = runCatching { URLDecoder.decode(part.substring(eq + 1), "UTF-8") }.getOrNull() ?: return SyncCodeResult.Invalid
            // the first value of a name counts
            params.putIfAbsent(name, value)
        }
        val version = params["v"] ?: return SyncCodeResult.Invalid
        if (version.trim() != "1") return SyncCodeResult.WrongVersion

        val hosts =
            (params["h"] ?: return SyncCodeResult.Invalid)
                .split(',')
                .map { it.trim().removePrefix("[").removeSuffix("]") }
        if (hosts.isEmpty() || hosts.size > MAX_HOSTS) return SyncCodeResult.Invalid
        if (hosts.any { h -> h.isEmpty() || h.length > 255 || h.any { it.isWhitespace() || it == '/' || it == '\\' } }) return SyncCodeResult.Invalid

        val port = params["p"]?.trim()?.toIntOrNull() ?: return SyncCodeResult.Invalid
        if (port !in 1..65535) return SyncCodeResult.Invalid

        val key = decodeKey(params["k"]) ?: return SyncCodeResult.Invalid

        // only addresses on a local network stay; a code with none left is refused (SEC-01)
        val local = SyncHosts.onlyLocal(hosts).distinct()
        if (local.isEmpty()) return SyncCodeResult.NotLocal

        val name = params["n"]?.trim()?.take(80)?.takeIf { it.isNotEmpty() } ?: local.first()
        return SyncCodeResult.Ok(SyncCode(local, port, key, name))
    }

    /** A 32-byte key in base64url; the padding is optional. */
    private fun decodeKey(raw: String?): ByteArray? {
        val cleaned = raw?.filterNot { it.isWhitespace() } ?: return null
        if (cleaned.isEmpty() || cleaned.length > 64) return null
        val bytes = runCatching { Base64.getUrlDecoder().decode(cleaned) }.getOrNull() ?: return null
        return bytes.takeIf { it.size == 32 }
    }
}
