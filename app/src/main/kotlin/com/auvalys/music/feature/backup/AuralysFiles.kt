package com.auvalys.music.feature.backup

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/*
 * "Pindahkan dari Auralys" (FEATURES 30.7): moving the data of the old Auralys app (4.3.6 and earlier, another app id)
 * into Auvalys through the old app's backup file. Written from zero for Auvalys; the old backup's layout was learned
 * only from a backup file's own entries, schema and rows (DECISIONS 13), never from the old app's source.
 */

/** What a picked backup file holds. */
internal enum class BackupKind { AUVALYS, OLD_AURALYS, UNKNOWN }

/**
 * The old app's backup: a ZIP with its song database at the root ([DB] with its write-ahead log side files), the
 * artist name aliases ([ALIASES]) and its settings store. The settings store holds the old app's YouTube sign-in: it
 * is never read, copied or imported (DECISIONS 2); only the database files and the aliases are taken.
 */
internal object OldBackupZip {
    const val DB = "song.db"
    val DB_FILES = listOf(DB, "$DB-wal", "$DB-shm")
    const val ALIASES = "artist_name_aliases.json"

    /** Larger database files are refused (a phone has no room for them in the cache anyway). */
    private const val MAX_DB_BYTES = 1536L * 1024 * 1024
    private const val MAX_ALIASES_BYTES = 2L * 1024 * 1024

    /**
     * Tells the kind of a backup from its entry names only (nothing is written anywhere). An Auvalys backup is known
     * from its first entry; an old Auralys backup from its database at the root.
     */
    fun peek(input: InputStream): BackupKind =
        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name
                    if (name == BackupFormat.MANIFEST || name.startsWith(BackupFormat.DB_DIR)) return BackupKind.AUVALYS
                    if (name == DB) return BackupKind.OLD_AURALYS
                }
                BackupKind.UNKNOWN
            }
        } catch (e: IOException) {
            BackupKind.UNKNOWN
        } catch (e: IllegalArgumentException) {
            BackupKind.UNKNOWN
        }

    /** A staged old backup: the database files under their own names in [dir], the aliases, and a hash of the data. */
    class Staged(val dir: File, val db: File, val aliases: Map<String, String>, val hash: String)

    /**
     * Copies the database files into [dir] under the same names (so the write-ahead log applies when the copy opens)
     * and reads the aliases. Every other entry is skipped unread. Null when the ZIP has no song database or is an
     * Auvalys backup. [hash] covers the database and its log, so the same backup is recognised when it comes again.
     */
    fun stage(input: InputStream, dir: File): Staged? {
        dir.mkdirs()
        val parts = HashMap<String, ByteArray>()
        var aliases: Map<String, String> = emptyMap()
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val name = e.name
                when {
                    name == BackupFormat.MANIFEST || name.startsWith(BackupFormat.DB_DIR) -> return null
                    name in DB_FILES -> {
                        val md = MessageDigest.getInstance("SHA-256")
                        File(dir, name).outputStream().use { out -> copy(zip, out, MAX_DB_BYTES, md) }
                        parts[name] = md.digest()
                    }
                    name == ALIASES -> aliases = parseAliases(readText(zip, MAX_ALIASES_BYTES))
                    // the settings store and anything unknown: never read
                    else -> {}
                }
            }
        }
        val db = File(dir, DB)
        if (!db.isFile || db.length() == 0L) return null
        val all = MessageDigest.getInstance("SHA-256")
        for (n in listOf(DB, "$DB-wal")) {
            val d = parts[n] ?: continue
            all.update(n.toByteArray())
            all.update(d)
        }
        return Staged(dir, db, aliases, all.digest().joinToString("") { "%02x".format(it) })
    }

    /** The aliases file: a JSON object of artist (id, channel id or name) to the name to show. Anything else = none. */
    fun parseAliases(text: String): Map<String, String> =
        runCatching {
            val root = Json.parseToJsonElement(text) as? JsonObject ?: return@runCatching emptyMap()
            val out = LinkedHashMap<String, String>()
            for ((k, v) in root) {
                val p = v as? JsonPrimitive ?: continue
                if (!p.isString) continue
                val key = k.trim()
                val value = p.content.trim()
                if (key.isNotEmpty() && value.isNotEmpty() && key.length <= 500 && value.length <= 500) out[key] = value
            }
            out
        }.getOrDefault(emptyMap())

    private fun copy(input: InputStream, out: OutputStream, max: Long, md: MessageDigest) {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > max) throw IOException("database file too large")
            md.update(buf, 0, n)
            out.write(buf, 0, n)
        }
    }

    private fun readText(input: InputStream, max: Long): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > max) return ""
            out.write(buf, 0, n)
        }
        return out.toByteArray().decodeToString()
    }
}

/** Which data groups of a backup were already moved (by the backup's hash), in `filesDir/migrate/done.txt`. */
internal class MigrateLedger(private val file: File) {
    fun done(hash: String): Set<MigrateGroup> =
        runCatching {
            if (!file.isFile) return@runCatching emptySet()
            file.readLines().mapNotNull { line ->
                val parts = line.trim().split(' ')
                if (parts.size != 2 || parts[0] != hash) null else MigrateGroup.entries.firstOrNull { it.name == parts[1] }
            }.toSet()
        }.getOrDefault(emptySet())

    fun mark(hash: String, group: MigrateGroup) {
        runCatching {
            if (group in done(hash)) return
            file.parentFile?.mkdirs()
            file.appendText("$hash ${group.name}\n")
        }
    }

    companion object {
        fun of(filesDir: File) = MigrateLedger(File(File(filesDir, "migrate"), "done.txt"))
    }
}
