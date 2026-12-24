package com.auvalys.music.feature.backup

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * How much of a backup file is read (security audit SEC-16). A backup is a file from outside: its entries are unpacked
 * into the cache folder, and until now nothing limited their size, so a hostile or damaged file could fill the storage
 * of a weak phone. Every entry has a cap, the covers a total, and the whole file a total; a bigger one is refused and the
 * staging folder is deleted. The caps are far above any real backup (the database of a very heavy library is a few
 * hundred MB; the old Auralys move allows 1.5 GB as well).
 */
internal object RestoreLimits {
    /** The manifest, the settings and the cover index are small JSON (the settings hold the artist aliases, up to 2 MB). */
    const val MAX_JSON_BYTES = 8L * 1024 * 1024

    /** The database, and each of its side files. */
    const val MAX_DB_BYTES = 1536L * 1024 * 1024

    /** One custom playlist cover, and all of them together. */
    const val MAX_COVER_BYTES = 24L * 1024 * 1024
    const val MAX_COVERS_TOTAL_BYTES = 256L * 1024 * 1024
    const val MAX_COVERS = 2_000

    /** Everything unpacked from one file, and the number of entries read. */
    const val MAX_TOTAL_BYTES = 2L * 1024 * 1024 * 1024
    const val MAX_ENTRIES = 10_000

    /** The file asks for more than the caps allow. */
    class TooBigException(message: String) : IOException(message)

    /** What one backup file has used so far. */
    class Budget {
        private var entries = 0
        private var total = 0L
        private var covers = 0
        private var coverBytes = 0L

        /** A new entry of the zip is read. */
        fun entry() {
            if (++entries > MAX_ENTRIES) throw TooBigException("too many entries")
        }

        /** A new cover entry. */
        fun cover() {
            if (++covers > MAX_COVERS) throw TooBigException("too many covers")
        }

        /** [n] more bytes of any entry (and of a cover when [cover]). */
        fun add(n: Long, cover: Boolean) {
            total += n
            if (total > MAX_TOTAL_BYTES) throw TooBigException("backup too large")
            if (cover) {
                coverBytes += n
                if (coverBytes > MAX_COVERS_TOTAL_BYTES) throw TooBigException("covers too large")
            }
        }
    }

    /** Copies [input] to [out], refusing an entry longer than [max]; the bytes count in [budget]. Returns the number of bytes. */
    fun copy(input: InputStream, out: OutputStream, max: Long, budget: Budget, cover: Boolean = false): Long {
        val buffer = ByteArray(64 * 1024)
        var size = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            size += n
            if (size > max) throw TooBigException("entry too large")
            budget.add(n.toLong(), cover)
            out.write(buffer, 0, n)
        }
        return size
    }

    /** The whole entry as bytes, refusing one longer than [max]. */
    fun readBytes(input: InputStream, max: Long, budget: Budget): ByteArray {
        val out = ByteArrayOutputStream()
        copy(input, out, max, budget)
        return out.toByteArray()
    }

    /**
     * Counts the things a Room database of this app never has: triggers and views. A restored database that carries one
     * could run SQL of the file's author on every write of the app (SEC-16), so it is refused. The SQL is run on the
     * staged copy; the unit tests run the same text on a real SQLite database.
     */
    const val UNEXPECTED_OBJECTS_SQL = "SELECT COUNT(*) FROM sqlite_master WHERE type IN ('trigger', 'view')"
}
