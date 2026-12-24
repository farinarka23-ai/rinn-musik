package com.auvalys.music.feature.about

import com.auvalys.music.core.seal.Sealed
import java.io.File
import java.io.IOException

/**
 * Whether crash reports may be sent (docs/spec/UPDATE-CRASH.md 1.1): [ALWAYS] (the default: sent by itself, no question),
 * [ASK] (the crash screen asks first) or [NEVER] (nothing is sent or kept). The order is the order of the choices in the
 * settings row.
 */
enum class CrashConsent {
    ALWAYS,
    ASK,
    NEVER,
    ;

    companion object {
        /** The consent a file's text names; a missing, empty or unknown text is [ALWAYS] (the default). */
        fun parse(text: String?): CrashConsent = explicit(text) ?: ALWAYS

        /** The consent a text names, or null when it names none (nothing was ever chosen). */
        fun explicit(text: String?): CrashConsent? {
            val word = text?.trim()?.uppercase()?.takeIf { it.length <= 16 } ?: return null
            return entries.firstOrNull { it.name == word }
        }
    }
}

/**
 * The files of the crash reports under `filesDir/crash/`: `consent.txt` (plain text, because the main process and the
 * `:crash` process both read it and DataStore or Room must never be opened in `:crash`) and `pending-<epochMs>.json`.
 * Plain `java.io.File` only (no Android classes), so the unit tests run it on the JVM.
 */
object CrashStore {
    private const val DIR = "crash"
    private const val CONSENT = "consent.txt"
    private const val PENDING_PREFIX = "pending-"
    private const val PENDING_SUFFIX = ".json"
    private const val SENDING_SUFFIX = ".sending"

    /** At most this many reports wait on the phone. */
    const val MAX_FILES = 5

    /** A report older than this is dropped (7 days). */
    const val MAX_AGE_MS = 7L * 24 * 3600 * 1000

    /** A claimed report whose sender has not finished after this long is free again (the sender died). */
    const val CLAIM_MS = 2L * 60 * 1000

    fun dir(filesDir: File): File = File(filesDir, DIR)

    // ---------------------------------------------------------------------------------------------- consent

    /** The consent the user chose, or null when none was ever stored (a missing, unreadable or garbled file). Never throws. */
    fun readExplicitConsent(filesDir: File): CrashConsent? =
        try {
            val file = File(dir(filesDir), CONSENT)
            if (file.isFile && file.length() <= 64) CrashConsent.explicit(file.readText(Charsets.UTF_8)) else null
        } catch (_: Exception) {
            null
        }

    /** The consent in force: the stored one, else [CrashConsent.ALWAYS] (sent by itself unless the user turns it off). Never throws. */
    fun readConsent(filesDir: File): CrashConsent = readExplicitConsent(filesDir) ?: CrashConsent.ALWAYS

    /** True while the user never chose: the automatic send is the default and the crash screen says so. */
    fun consentIsDefault(filesDir: File): Boolean = readExplicitConsent(filesDir) == null

    /** Stores [consent] (written beside the file and renamed, so a reader never sees half of it). False when it failed. */
    fun writeConsent(filesDir: File, consent: CrashConsent): Boolean =
        try {
            val dir = dir(filesDir)
            dir.mkdirs()
            val temp = File(dir, "$CONSENT.tmp")
            temp.writeText(consent.name, Charsets.UTF_8)
            val target = File(dir, CONSENT)
            if (temp.renameTo(target)) {
                true
            } else {
                target.delete()
                temp.renameTo(target)
            }
        } catch (_: Exception) {
            false
        }

    // ---------------------------------------------------------------------------------------------- pending files

    /**
     * Writes [json] as `pending-<now>.json` (a later millisecond when that name exists) and returns the file, or null
     * when it could not. Then drops what is too old or too many ([prune]). Never throws.
     */
    fun writePending(filesDir: File, json: String, now: Long): File? =
        try {
            val dir = dir(filesDir)
            dir.mkdirs()
            var stamp = now
            while (File(dir, pendingName(stamp)).exists() || File(dir, pendingName(stamp) + SENDING_SUFFIX).exists()) stamp++
            val file = File(dir, pendingName(stamp))
            file.writeText(json, Charsets.UTF_8)
            try {
                prune(filesDir, now)
            } catch (_: Exception) {
            }
            file.takeIf { it.exists() }
        } catch (_: Exception) {
            null
        }

    private fun pendingName(stamp: Long) = "$PENDING_PREFIX$stamp$PENDING_SUFFIX"

    /** The time a report was written, from its name (`pending-<ms>.json` or `.json.sending`), else its file time. */
    internal fun stampOf(file: File): Long {
        val name = file.name.removeSuffix(SENDING_SUFFIX)
        if (name.startsWith(PENDING_PREFIX) && name.endsWith(PENDING_SUFFIX)) {
            name.removePrefix(PENDING_PREFIX).removeSuffix(PENDING_SUFFIX).toLongOrNull()?.let { return it }
        }
        return file.lastModified()
    }

    private fun isReport(file: File): Boolean {
        val name = file.name
        return file.isFile && name.startsWith(PENDING_PREFIX) && (name.endsWith(PENDING_SUFFIX) || name.endsWith(PENDING_SUFFIX + SENDING_SUFFIX))
    }

    /** Every report file (waiting or claimed), newest first. */
    private fun all(filesDir: File): List<File> =
        (dir(filesDir).listFiles() ?: emptyArray()).filter { isReport(it) }.sortedByDescending { stampOf(it) }

    /**
     * Keeps the newest [MAX_FILES] reports that are younger than [MAX_AGE_MS]; the rest are deleted. Returns how many
     * were deleted.
     */
    fun prune(filesDir: File, now: Long): Int {
        var deleted = 0
        all(filesDir).forEachIndexed { i, f ->
            if (i >= MAX_FILES || now - stampOf(f) > MAX_AGE_MS) {
                if (f.delete()) deleted++
            }
        }
        return deleted
    }

    /** Deletes every report (the consent was set to [CrashConsent.NEVER]). */
    fun deleteAll(filesDir: File) {
        try {
            all(filesDir).forEach { it.delete() }
        } catch (_: Exception) {
        }
    }

    /**
     * The reports that wait to be sent, newest first: the plain `.json` files, and the claimed ones whose claim is older
     * than [CLAIM_MS] (their sender died; they are released and listed).
     */
    fun waiting(filesDir: File, now: Long): List<File> {
        val out = ArrayList<File>()
        for (f in all(filesDir)) {
            if (f.name.endsWith(SENDING_SUFFIX)) {
                if (now - f.lastModified() < CLAIM_MS) continue
                val free = File(f.parentFile, f.name.removeSuffix(SENDING_SUFFIX))
                if (!f.renameTo(free)) continue
                out += free
            } else {
                out += f
            }
        }
        return out
    }

    /**
     * Takes [file] for one sender (renamed to `.sending`), so the crash screen and the main process never send the same
     * report at once. Returns the claimed file, or null when someone else has it or it is gone.
     */
    fun claim(file: File, now: Long): File? =
        try {
            val claimed = File(file.parentFile, file.name + SENDING_SUFFIX)
            if (file.exists() && file.renameTo(claimed)) {
                claimed.setLastModified(now)
                claimed
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }

    /** Gives a claimed file back (the send failed): it waits for the next try. */
    fun release(claimed: File) {
        try {
            if (claimed.name.endsWith(SENDING_SUFFIX)) claimed.renameTo(File(claimed.parentFile, claimed.name.removeSuffix(SENDING_SUFFIX)))
        } catch (_: Exception) {
        }
    }
}

/** What came of one try to send one report. */
enum class CrashSendResult {
    /** The server answered 2xx; the file is deleted. */
    SENT,

    /** The server refused it (4xx other than 429); the file stays and the next report is tried. */
    REFUSED,

    /** No answer, 429 or 5xx: the file stays; later reports are not tried now. */
    LATER,

    /** The file could not be taken or read (someone else is sending it, or it is gone). */
    SKIPPED,
}

/** Sends the pending reports. The transport is passed in (HttpURLConnection in `:crash`, OkHttp in the main process). */
object CrashSender {
    /** The server's address of the reports ([base] + the sealed `/v1/crash`); null when the vault is closed (docs/spec/SEAL.md). */
    fun url(base: String): String? = Sealed.crashRoute()?.let { base + it }

    /** POSTs a body and returns the HTTP status; throws [IOException] when there is no answer. */
    fun interface Transport {
        @Throws(IOException::class)
        fun post(body: ByteArray): Int
    }

    /**
     * Sends [file] once: claim it, read it, post it; deleted after a 2xx, given back otherwise. A 2xx is the only thing
     * that deletes a report. Never throws.
     */
    fun send(file: File, now: Long, transport: Transport): CrashSendResult {
        val claimed = CrashStore.claim(file, now) ?: return CrashSendResult.SKIPPED
        return try {
            val body = claimed.readBytes()
            if (body.isEmpty() || body.size > CrashReport.MAX_BODY_BYTES + 1_024) {
                // nothing a server would take: not sent, kept until it is old like every other
                CrashStore.release(claimed)
                return CrashSendResult.REFUSED
            }
            val status = transport.post(body)
            when {
                status in 200..299 -> {
                    claimed.delete()
                    CrashSendResult.SENT
                }
                status == 429 || status == 408 || status >= 500 || status < 200 -> {
                    CrashStore.release(claimed)
                    CrashSendResult.LATER
                }
                else -> {
                    CrashStore.release(claimed)
                    CrashSendResult.REFUSED
                }
            }
        } catch (_: Exception) {
            CrashStore.release(claimed)
            CrashSendResult.LATER
        }
    }

    /**
     * The main process's flush: prune, then send the waiting reports (at most [CrashStore.MAX_FILES], newest first).
     * It stops at the first report that could not be delivered for now (no network, 429, 5xx). Returns how many were
     * sent.
     */
    fun flush(filesDir: File, now: Long, transport: Transport): Int {
        var sent = 0
        try {
            CrashStore.prune(filesDir, now)
            for (f in CrashStore.waiting(filesDir, now).take(CrashStore.MAX_FILES)) {
                when (send(f, now, transport)) {
                    CrashSendResult.SENT -> sent++
                    CrashSendResult.LATER -> return sent
                    else -> {}
                }
            }
        } catch (_: Exception) {
        }
        return sent
    }
}
