package com.auvalys.music.playback

import java.io.File
import java.io.FileOutputStream

/**
 * Small state files written atomically: a temporary file is written, flushed to disk and renamed over the old one, so
 * a crash or power loss leaves either the old or the new file, never half of one.
 */
object AtomicFiles {
    private const val TMP = ".tmp"

    fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + "." + System.nanoTime() + TMP)
        try {
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (!tmp.renameTo(file)) {
                // some file systems refuse to rename over an existing file
                file.delete()
                if (!tmp.renameTo(file)) throw java.io.IOException("cannot replace ${file.name}")
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /** The file's text, or null when it is missing or unreadable. */
    fun read(file: File): String? = runCatching { if (file.isFile) file.readText(Charsets.UTF_8) else null }.getOrNull()

    /** Removes temporary files older than [maxAgeMs] that an interrupted write left behind. */
    fun sweep(dir: File, maxAgeMs: Long = 60_000) {
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { f -> if (f.name.endsWith(TMP) && now - f.lastModified() > maxAgeMs) f.delete() }
    }
}
