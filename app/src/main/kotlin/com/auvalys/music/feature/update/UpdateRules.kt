package com.auvalys.music.feature.update

import java.util.Locale

/** What to do with a partial download of [total] bytes when [partial] bytes are already on disk. */
sealed interface ResumePlan {
    /** Nothing usable on disk: ask for the whole file. */
    data object Fresh : ResumePlan

    /** Ask for the bytes from [offset] on (`Range: bytes=<offset>-`). */
    data class Resume(val offset: Long) : ResumePlan

    /** The partial file already has every byte. */
    data object Complete : ResumePlan
}

/** A file of the update cache folder, as the housekeeping sees it. */
class CacheEntry(val name: String, val lastModified: Long)

/** The decisions of the in-app updater that need no Android: comparing, resuming, counting and cleaning up. Pure. */
object UpdateRules {
    /** A partial file or a file nobody installed is left alone for this long, then deleted (3 days). */
    const val STALE_MS = 3L * 24 * 3_600_000L

    /** The background check runs this often (UPDATE-CRASH.md 2.2). */
    const val JOB_PERIOD_MS = 6L * 3_600_000L

    /** Room kept free on top of the file, for the system's own copy while it installs. */
    const val SPACE_MARGIN = 16L * 1024 * 1024

    private val PART = Regex("^Auvalys-(\\d{1,9})\\.apk\\.part$")
    private val APK = Regex("^Auvalys-(\\d{1,9})\\.apk$")

    /** Versions are compared by code, never by name ("5.0.0-beta.48" and "5.0.0-beta.49" have the same number part). */
    fun isNewer(latestCode: Long, installedCode: Long): Boolean = latestCode > installedCode

    /** A forced update: newer, and the installed code is below `min`. Not forced when nothing newer exists. */
    fun isForced(manifest: UpdateManifest, installedCode: Long): Boolean = isNewer(manifest.code, installedCode) && manifest.min > installedCode

    /** A forced update (`min`) is honoured for this long from the first time it was seen on this phone: 30 days (SEC-09). */
    const val FORCE_WINDOW_MS = 30L * 24 * 3_600_000L

    /** After this many failed attempts at an update (the check of the file, the install, the permission, a limit) it can be dismissed. */
    const val FORCE_MAX_FAILURES = 2

    /**
     * True while the window of a forced update is open: [firstSeenMs] (0 = this very moment) is less than 30 days ago.
     * A clock that went back counts as closed, so a wrong date can never lock the app.
     */
    fun forcedWindowOpen(firstSeenMs: Long, nowMs: Long): Boolean = firstSeenMs <= 0L || (nowMs - firstSeenMs) in 0 until FORCE_WINDOW_MS

    /** A forced alert that stays forced after [failures] failed attempts. */
    fun stillForced(forced: Boolean, failures: Int): Boolean = forced && failures < FORCE_MAX_FAILURES

    /**
     * Whether the update alert is really forced (no "Nanti", no way to dismiss): the manifest asks for it ([isForced]), its
     * window is open and fewer than [FORCE_MAX_FAILURES] attempts failed. Otherwise the alert is a normal one: a server
     * that asks for `min` for good, a wrong `-Min` or a file that cannot be installed never locks the app.
     */
    fun forcedNow(manifest: UpdateManifest, installedCode: Long, firstSeenMs: Long, nowMs: Long, failures: Int): Boolean =
        isForced(manifest, installedCode) && forcedWindowOpen(firstSeenMs, nowMs) && failures < FORCE_MAX_FAILURES

    /**
     * Whether the background job posts its notification: the setting is on, notifications are allowed, the app is not
     * on screen (its own alert tells the user then), the version is newer and was not announced before.
     */
    fun shouldNotify(latestCode: Long, installedCode: Long, lastNotified: Long, enabled: Boolean, allowed: Boolean, appVisible: Boolean): Boolean =
        enabled && allowed && !appVisible && isNewer(latestCode, installedCode) && latestCode > lastNotified

    /** The code to remember after [code] was shown or announced: never goes down. */
    fun notifiedAfter(last: Long, code: Long): Long = maxOf(last, code)

    /** The quiet check on opening the app runs at most this often (turning the phone or a quick app switch is not an opening). */
    const val AUTO_CHECK_GAP_MS = 60_000L

    /** True when the check on opening is due: never ran, the gap passed, or the clock went back. */
    fun autoCheckDue(lastMs: Long, nowMs: Long, gapMs: Long = AUTO_CHECK_GAP_MS): Boolean = lastMs <= 0L || nowMs < lastMs || nowMs - lastMs >= gapMs

    // download ----------------------------------------------------------------------------------------------------------

    fun resumePlan(partial: Long, total: Long): ResumePlan =
        when {
            partial <= 0L || total <= 0L -> ResumePlan.Fresh
            partial == total -> ResumePlan.Complete
            partial < total -> ResumePlan.Resume(partial)
            // a file bigger than the real one is damaged
            else -> ResumePlan.Fresh
        }

    fun rangeHeader(offset: Long): String = "bytes=$offset-"

    /** How long a `503 busy` is waited out once: the server's `Retry-After` seconds (1..120), else 30. */
    fun retryAfterSeconds(header: String?): Long = header?.trim()?.toLongOrNull()?.coerceIn(1L, 120L) ?: 30L

    /** Start, end and total of a `Content-Range: bytes 100-199/200` header; total is null for `*`. */
    class ContentRange(val start: Long, val end: Long, val total: Long?)

    fun contentRange(header: String?): ContentRange? {
        val m = Regex("^\\s*bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)\\s*$").matchEntire(header ?: return null) ?: return null
        val start = m.groupValues[1].toLongOrNull() ?: return null
        val end = m.groupValues[2].toLongOrNull() ?: return null
        if (end < start) return null
        return ContentRange(start, end, m.groupValues[3].toLongOrNull())
    }

    /** True when a 206 answer really continues the partial file of [offset] bytes of a [total] bytes file. */
    fun rangeFits(range: ContentRange?, offset: Long, total: Long): Boolean {
        if (range == null || range.start != offset) return false
        if (range.total != null && range.total != total) return false
        return range.end == total - 1
    }

    /** 0f..1f; 0 when the total is unknown. */
    fun fraction(done: Long, total: Long): Float = if (total <= 0L) 0f else (done.coerceIn(0L, total).toDouble() / total).toFloat()

    fun percent(done: Long, total: Long): Int = (fraction(done, total) * 100f).toInt().coerceIn(0, 100)

    /** Megabytes (1 MB = 1,000,000 bytes, as Android shows file sizes) with one decimal: "62,1" or "62.1". */
    fun megabytes(bytes: Long, locale: Locale): String = String.format(locale, "%.1f", bytes.coerceAtLeast(0L) / 1_000_000.0)

    /** Progress is passed on at most every [minMs], and always once at the end (so the bar can reach 100 %). */
    fun shouldReport(lastDone: Long, lastAtMs: Long, done: Long, total: Long, nowMs: Long, minMs: Long = 250L): Boolean {
        if (done == lastDone) return false
        return done >= total || nowMs - lastAtMs >= minMs
    }

    /** Room needed on disk before the rest of the file is asked for. */
    fun spaceNeeded(total: Long, offset: Long): Long = (total - offset).coerceAtLeast(0L) + SPACE_MARGIN

    // cache housekeeping ------------------------------------------------------------------------------------------------

    fun partName(code: Long): String = "Auvalys-$code.apk.part"

    fun apkName(code: Long): String = "Auvalys-$code.apk"

    /**
     * The names to delete from the update cache at start: the APK that was installed (its code is not above the
     * installed one), and partial or finished files nobody touched for [STALE_MS]. Files with other names stay.
     */
    fun staleFiles(files: List<CacheEntry>, nowMs: Long, installedCode: Long): List<String> =
        files.filter { f ->
            val part = PART.matchEntire(f.name)
            val apk = APK.matchEntire(f.name)
            val old = nowMs - f.lastModified > STALE_MS
            when {
                apk != null -> (apk.groupValues[1].toLongOrNull() ?: Long.MAX_VALUE) <= installedCode || old
                part != null -> (part.groupValues[1].toLongOrNull() ?: Long.MAX_VALUE) <= installedCode || old
                else -> false
            }
        }.map { it.name }
}
