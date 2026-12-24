package com.auvalys.music.feature.account.auvalys

import kotlinx.serialization.Serializable
import java.security.MessageDigest

/**
 * What the data looked like at the last backup (or now): marks of the library, the playlists, the saved items, the
 * settings, and how many plays there were. A backup is worth making when a mark changed or [plays] grew by
 * [CloudSchedule.PLAYS_WORTH].
 */
@Serializable
internal data class CloudMarks(
    val library: String = "",
    val playlists: String = "",
    val saved: String = "",
    val settings: String = "",
    val plays: Long = 0L,
)

/**
 * When the account backup runs (AKUN-AUVALYS.md section 3, "When"): after a change worth saving (likes, playlists,
 * saved items, settings, 20 new plays), 10 minutes after the last change (at most 30 minutes after the first) while the
 * app runs, or at once when the app goes to the background; at most once in 2 hours (the server takes 12 a day), only online, never while the
 * server asked to wait. "Cadangkan sekarang" runs at any time. Pure, so the rules are tested.
 */
internal object CloudSchedule {
    const val DEBOUNCE_MS = 10 * 60_000L
    const val MAX_WAIT_MS = 30 * 60_000L
    const val MIN_GAP_MS = 2 * 3_600_000L
    const val RETRY_MS = 30 * 60_000L

    /** After the server said its disk is full. */
    const val FULL_WAIT_MS = 24 * 3_600_000L
    const val PLAYS_WORTH = 20L

    class Input(
        val now: Long,
        val signedIn: Boolean,
        /** False until the user decided about the account's backup of another phone (it is never pushed out unasked). */
        val allowed: Boolean,
        val online: Boolean,
        val dirty: Boolean,
        /** When the data first and last changed since the last backup. */
        val firstChangeAt: Long,
        val lastChangeAt: Long,
        val lastUploadAt: Long,
        val failedAt: Long,
        /** No upload before this (the server's Retry-After, a full disk). */
        val quietUntil: Long,
        val background: Boolean,
        val manual: Boolean = false,
    )

    sealed interface Decision {
        data object Idle : Decision

        data class Wait(val at: Long) : Decision

        data object Run : Decision
    }

    fun decide(i: Input): Decision {
        if (!i.signedIn) return Decision.Idle
        if (i.manual) return Decision.Run
        if (!i.allowed || !i.dirty || !i.online) return Decision.Idle
        val settled = if (i.background) i.now else minOf(i.lastChangeAt + DEBOUNCE_MS, i.firstChangeAt + MAX_WAIT_MS)
        val at = maxOf(settled, i.lastUploadAt + MIN_GAP_MS, i.failedAt + RETRY_MS, i.quietUntil)
        return if (at <= i.now) Decision.Run else Decision.Wait(at)
    }

    /** A change since [base] worth a backup; no backup yet ([base] null) always is. */
    fun worth(base: CloudMarks?, now: CloudMarks): Boolean {
        if (base == null) return true
        if (base.library != now.library || base.playlists != now.playlists || base.saved != now.saved || base.settings != now.settings) return true
        // fewer plays than before: the history was cleared
        return now.plays < base.plays || now.plays - base.plays >= PLAYS_WORTH
    }

    /**
     * The mark of the settings: a hash of every key and value of the user's own settings ([CloudFormat.userSetting]), in
     * key order (the store's own order is not stable). Secrets and this phone's own state never take part, so signing in
     * or out of YouTube, or a scan of the phone's music, is no reason for a backup.
     */
    fun settingsMark(values: Map<String, Any?>): String {
        val md = MessageDigest.getInstance("SHA-256")
        for (k in values.keys.sorted()) {
            if (!CloudFormat.userSetting(k)) continue
            val v = values[k]
            val text = if (v is Set<*>) v.map { it.toString() }.sorted().joinToString("\u0001") else v.toString()
            md.update(k.toByteArray(Charsets.UTF_8))
            md.update(0)
            md.update(text.toByteArray(Charsets.UTF_8))
            md.update(1)
        }
        return md.digest().take(12).joinToString("") { "%02x".format(it) }
    }
}
