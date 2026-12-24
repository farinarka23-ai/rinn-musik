package com.auvalys.music.feature.sync

import android.content.Context
import android.net.Uri
import android.util.Log
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.AuvalysDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The safety backup made before every merge: "before-sync-yyyyMMdd-HHmmss.zip" in a private folder, newest 3 kept. No
 * backup, no merge.
 */
internal object SafetyBackups {
    private const val KEEP = 3
    private const val PREFIX = "before-sync-"

    fun folder(context: Context) = File(context.filesDir, "sync-backups")

    suspend fun create(graph: AppGraph): File =
        withContext(Dispatchers.IO) {
            val dir = folder(graph.app).apply { mkdirs() }
            val name = PREFIX + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".zip"
            val target = File(dir, name)
            val part = File(dir, "$name.part")
            part.delete()
            val external = SyncHooks.writeBackup
            if (external != null) external(part) else writeOwn(graph, part)
            check(part.isFile && part.length() > 0) { "empty backup" }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            prune(dir)
            target
        }

    /** Settings store + database, the same parts the app's own backup holds (never the Spotify sign-in). */
    private suspend fun writeOwn(graph: AppGraph, out: File) {
        val app = graph.app
        runCatching { graph.db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() } }
            .onFailure { Log.w(TAG, "checkpoint failed: ${it.javaClass.simpleName}") }
        val aliases = runCatching { SyncHooks.aliases?.load() }.getOrNull()
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            val settings = File(app.filesDir, "datastore/settings.preferences_pb")
            if (settings.isFile) zip.putFile("settings.preferences_pb", settings)
            val db = app.getDatabasePath(AuvalysDatabase.FILE_NAME)
            check(db.isFile) { "no database" }
            zip.putFile(AuvalysDatabase.FILE_NAME, db)
            for (side in listOf("-wal", "-shm")) {
                val f = File(db.path + side)
                if (f.isFile && f.length() > 0) zip.putFile(AuvalysDatabase.FILE_NAME + side, f)
            }
            if (aliases != null) {
                zip.putNextEntry(ZipEntry("artist_name_aliases.json"))
                zip.write(buildJsonObject { for ((k, v) in aliases) put(k, v) }.toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    private fun ZipOutputStream.putFile(entry: String, file: File) {
        putNextEntry(ZipEntry(entry))
        file.inputStream().use { it.copyTo(this) }
        closeEntry()
    }

    private fun prune(dir: File) {
        val files = dir.listFiles().orEmpty()
        files.filter { it.name.endsWith(".part") }.forEach { it.delete() }
        files.filter { it.name.startsWith(PREFIX) && it.name.endsWith(".zip") }
            .sortedByDescending { it.name }
            .drop(KEEP)
            .forEach { it.delete() }
    }

    /** Copies a backup to a place the user picked (system save dialog). */
    suspend fun copyTo(context: Context, file: File, uri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val stream = context.contentResolver.openOutputStream(uri) ?: return@runCatching false
                stream.use { out -> file.inputStream().use { it.copyTo(out) } }
                true
            }.getOrElse {
                Log.w(TAG, "backup copy failed: ${it.javaClass.simpleName}")
                false
            }
        }
}
