package com.auvalys.music.feature.about

import kotlinx.coroutines.CancellationException
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** How reading the whole list ended. */
sealed interface CrashFetch {
    /** The reports read; [partial] = a safeguard stopped the paging before the server's last page. */
    class Done(val items: List<CrashItem>, val partial: Boolean) : CrashFetch

    /** A page could not be read (network, 403...); [cause] is what the source threw. */
    class Failed(val cause: Throwable, val fetched: Int) : CrashFetch
}

/**
 * The admin's "Ekspor" of all crash reports (docs/spec/UPDATE-CRASH.md 1.3): reading every page of the list, the file
 * name and the housekeeping of the files. Only `java.io.File` and the plain time classes, so the unit tests run it on the JVM;
 * the formatters are in [CrashAdminData], the sharing in the admin screen.
 */
object CrashExport {
    /** The page size of the export (the server's biggest is 200). */
    const val PAGE_SIZE = 100

    /** At most this many pages are read; the server keeps at most 2,000 rows, which is 20 pages of [PAGE_SIZE]. */
    const val MAX_PAGES = 30

    private const val PREFIX = "auvalys-crash-reports-"
    private const val DAY_MS = 24L * 3600 * 1000

    /**
     * Reads the list through [page] (`GET /v1/admin/crashes?limit=100&before=<next>`) until the server's `next` is null.
     * Safeguards: it stops (with what it has, [CrashFetch.Done.partial]) when the cursor repeats or does not advance, when
     * a page brings nothing new, and after [maxPages] pages. [onProgress] gets the number of reports read so far after each
     * page. An error of [page] ends it as [CrashFetch.Failed]; a cancellation (the screen closed) is passed on.
     */
    suspend fun fetchAll(page: suspend (before: Long?) -> CrashPage, onProgress: (Int) -> Unit = {}, maxPages: Int = MAX_PAGES): CrashFetch {
        var all = emptyList<CrashItem>()
        var before: Long? = null
        val cursors = HashSet<Long>()
        var pages = 0
        while (true) {
            val got =
                try {
                    page(before)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return CrashFetch.Failed(e, all.size)
                }
            pages++
            val merged = CrashAdminData.merge(all, got)
            val gained = merged.size - all.size
            all = merged
            onProgress(all.size)
            val next = got.next ?: return CrashFetch.Done(all, partial = false)
            // the same cursor again, or a page that added nothing: the server is going in circles
            if (!cursors.add(next) || gained == 0 || pages >= maxPages) return CrashFetch.Done(all, partial = true)
            before = next
        }
    }

    /** `auvalys-crash-reports-<yyyyMMdd_HHmmss>.txt` or `.json`, in the phone's time zone. */
    fun fileName(now: Long, json: Boolean, zone: TimeZone = TimeZone.getDefault()): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply { timeZone = zone }.format(Date(now))
        return PREFIX + stamp + if (json) ".json" else ".txt"
    }

    /** True for a file this export made (by its name); nothing else in the shared folder is ever touched. */
    fun isExportName(name: String): Boolean = name.startsWith(PREFIX) && (name.endsWith(".txt") || name.endsWith(".json"))

    /** True when an export file is older than a day (by its time of writing) and is deleted when a new one is made. */
    fun isStale(name: String, lastModified: Long, now: Long): Boolean = isExportName(name) && now - lastModified > DAY_MS

    /** Deletes the export files of [dir] older than a day; returns how many. Never throws. */
    fun cleanup(dir: File, now: Long): Int {
        var deleted = 0
        try {
            for (f in dir.listFiles() ?: emptyArray()) {
                if (f.isFile && isStale(f.name, f.lastModified(), now) && f.delete()) deleted++
            }
        } catch (_: Exception) {
        }
        return deleted
    }

    /**
     * Writes [parts] as UTF-8 to [name] in [dir] (made when missing), after cleaning the folder of old exports, and
     * returns the file. Throws when the file cannot be written (the caller shows the message).
     */
    fun write(dir: File, name: String, parts: Sequence<String>, now: Long): File {
        dir.mkdirs()
        cleanup(dir, now)
        val file = File(dir, name)
        file.bufferedWriter(Charsets.UTF_8).use { out -> for (p in parts) out.write(p) }
        return file
    }
}
