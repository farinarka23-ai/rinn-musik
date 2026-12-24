package com.auvalys.music.feature.backup

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import com.auvalys.music.AppGraph
import com.auvalys.music.BuildConfig
import com.auvalys.music.core.db.AuvalysDatabase
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.feature.playlists.PlaylistRepo
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.playback.PlaybackService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Settings that must never leave the phone in a backup and must never be overwritten by one (DECISIONS 2). */
internal object Secrets {
    private val words =
        listOf(
            "cookie", "token", "sapisid", "secret", "password", "passwd", "sp_dc", "spdc", "visitor", "datasync",
            "data_sync", "apikey", "api_key", "credential", "session", "auth_user", "authuser", "login",
        )
    private val prefixes = listOf("account_", "youtube_account")

    fun isSecret(key: String): Boolean {
        val k = key.lowercase()
        return words.any { k.contains(it) } || prefixes.any { k.startsWith(it) }
    }
}

/**
 * Layout of a backup file (a ZIP). New backups say [FORMAT] and hold database/[DB_NAME]. Backups made under the earlier
 * names say one of [OLD_FORMATS] and hold database/ one of [OLD_DB_NAMES], and are still read: Zaneva (preview-8 to
 * preview-10) and Auralys (preview-7 and earlier).
 */
internal object BackupFormat {
    const val FORMAT = "auvalys-backup"
    const val VERSION = 1
    const val MANIFEST = "manifest.json"
    const val SETTINGS = "settings.json"
    const val DB_DIR = "database/"
    const val DB_NAME = "auvalys.db"
    const val COVERS_DIR = "covers/"
    const val COVERS_INDEX = "covers.json"
    val DB_SIDE = listOf("-wal", "-shm")

    /** Compatibility: the format names of backups made before the renames to Auvalys and to Zaneva (read, never written). */
    val OLD_FORMATS = listOf("zaneva-backup", "auralys-backup")

    /** Compatibility: the database entries of backups made before the renames (read, never written). */
    val OLD_DB_NAMES = listOf("zaneva.db", "auralys.db")

    /** True for the format name of a backup manifest, new or from before a rename. */
    fun isBackupFormat(name: String?): Boolean = name == FORMAT || name in OLD_FORMATS

    /**
     * The staging name of a file under [DB_DIR] of a backup: the database or one of its side files, under the new or an
     * old name, always staged under the new name ("zaneva.db-wal" becomes "auvalys.db-wal"). Null for any other file.
     */
    fun stagedDbName(file: String): String? {
        for (base in listOf(DB_NAME) + OLD_DB_NAMES) {
            if (file == base) return DB_NAME
            for (side in DB_SIDE) if (file == base + side) return DB_NAME + side
        }
        return null
    }
}

/** Typed settings to and from JSON. */
internal object SettingsJson {
    fun write(prefs: Preferences): JSONObject {
        val list = JSONArray()
        for ((key, value) in prefs.asMap()) {
            if (Secrets.isSecret(key.name)) continue
            val o = JSONObject().put("k", key.name)
            when (value) {
                is Boolean -> o.put("t", "bool").put("v", value)
                is Int -> o.put("t", "int").put("v", value)
                is Long -> o.put("t", "long").put("v", value)
                is Float -> o.put("t", "float").put("v", value.toDouble())
                is Double -> o.put("t", "double").put("v", value)
                is String -> o.put("t", "string").put("v", value)
                is Set<*> -> o.put("t", "set").put("v", JSONArray(value.filterIsInstance<String>()))
                else -> continue
            }
            list.put(o)
        }
        return JSONObject().put("prefs", list)
    }

    /**
     * Writes the settings of [json] that [RestorableSettings] allows (the user's own preferences; nothing that is secret,
     * unknown or about another service, SEC-08) through the typed settings API. Returns how many were written.
     */
    suspend fun restore(graph: AppGraph, json: JSONObject): Int {
        val list = json.optJSONArray("prefs") ?: return 0
        var n = 0
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val k = o.optString("k").takeIf { it.isNotEmpty() } ?: continue
            if (!RestorableSettings.allows(k)) continue
            runCatching {
                when (o.optString("t")) {
                    "bool" -> graph.prefs.set(Pref.bool(k, false), o.getBoolean("v"))
                    "int" -> graph.prefs.set(Pref.int(k, 0), o.getInt("v"))
                    "long" -> graph.prefs.set(Pref.long(k, 0L), o.getLong("v"))
                    "float" -> graph.prefs.set(Pref.float(k, 0f), o.getDouble("v").toFloat())
                    "string" -> graph.prefs.set(Pref.string(k, ""), o.getString("v"))
                    "set" -> {
                        val a = o.getJSONArray("v")
                        graph.prefs.set(Pref.stringSet(k, emptySet()), (0 until a.length()).map { a.getString(it) }.toSet())
                    }
                    else -> return@runCatching // doubles and unknown types: the typed API has no setter for them
                }
                n++
            }.onFailure { Log.w(TAG, "setting $k not restored", it) }
        }
        return n
    }
}

private const val TAG = "AuvalysBackup"

/** Writes a backup ZIP to a document the user picked. */
internal object BackupWriter {
    suspend fun write(context: Context, graph: AppGraph, target: Uri) =
        withContext(Dispatchers.IO) {
            val staging = File(context.cacheDir, "backup-" + UUID.randomUUID()).apply { mkdirs() }
            try {
                val dbFiles = snapshotDatabase(context, graph, staging)
                val prefs = withTimeoutOrNull(5_000) { graph.prefs.snapshot.filterNotNull().first() }
                val schema = runCatching { graph.db.openHelper.readableDatabase.version }.getOrDefault(0)
                val covers = graph.db.playlists().allNow().mapNotNull { p -> PlaylistRepo.customCoverFile(p.thumbnailUrl)?.takeIf { it.isFile } }.distinct()

                val out = context.contentResolver.openOutputStream(target, "wt") ?: context.contentResolver.openOutputStream(target, "w") ?: throw IOException("cannot write the backup file")
                ZipOutputStream(out.buffered()).use { zip ->
                    zip.entry(BackupFormat.MANIFEST) {
                        JSONObject()
                            .put("format", BackupFormat.FORMAT)
                            .put("formatVersion", BackupFormat.VERSION)
                            .put("app", BuildConfig.VERSION_NAME)
                            .put("versionCode", BuildConfig.VERSION_CODE)
                            .put("schema", schema)
                            .put("createdAt", System.currentTimeMillis())
                            .toString(2).toByteArray()
                    }
                    if (prefs != null) zip.entry(BackupFormat.SETTINGS) { SettingsJson.write(prefs).toString().toByteArray() }
                    for (f in dbFiles) zip.file(BackupFormat.DB_DIR + f.name, f)
                    val index = JSONArray()
                    covers.forEachIndexed { i, f ->
                        val name = BackupFormat.COVERS_DIR + "$i-" + f.name
                        zip.file(name, f)
                        index.put(JSONObject().put("url", "file://" + f.absolutePath).put("entry", name))
                    }
                    zip.entry(BackupFormat.COVERS_INDEX) { index.toString().toByteArray() }
                }
            } finally {
                staging.deleteRecursively()
            }
        }

    /**
     * A consistent copy of the database. Android 11+ (SQLite 3.27+) uses VACUUM INTO; older phones checkpoint the
     * write-ahead log and copy the files.
     */
    private fun snapshotDatabase(context: Context, graph: AppGraph, staging: File): List<File> {
        val db = graph.db.openHelper.writableDatabase
        if (Build.VERSION.SDK_INT >= 30) {
            val copy = File(staging, BackupFormat.DB_NAME)
            val ok =
                runCatching {
                    db.execSQL("VACUUM INTO ?", arrayOf<Any>(copy.absolutePath))
                    copy.isFile && copy.length() > 0
                }.onFailure { Log.w(TAG, "VACUUM INTO failed, copying files", it) }.getOrDefault(false)
            if (ok) return listOf(copy)
            copy.delete()
        }
        runCatching { db.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() } }
        val main = context.getDatabasePath(AuvalysDatabase.FILE_NAME)
        val out = ArrayList<File>()
        for (suffix in listOf("") + BackupFormat.DB_SIDE) {
            val f = File(main.path + suffix)
            if (!f.isFile) continue
            val c = File(staging, BackupFormat.DB_NAME + suffix)
            f.copyTo(c, overwrite = true)
            out += c
        }
        if (out.isEmpty()) throw IOException("database file not found")
        return out
    }

    private inline fun ZipOutputStream.entry(name: String, bytes: () -> ByteArray) {
        putNextEntry(ZipEntry(name))
        write(bytes())
        closeEntry()
    }

    private fun ZipOutputStream.file(name: String, f: File) {
        putNextEntry(ZipEntry(name))
        f.inputStream().use { it.copyTo(this) }
        closeEntry()
    }
}

/** Why a restore did not happen. Current data is untouched in every case. */
internal class RestoreRefused(val reason: Reason) : Exception(reason.name) {
    enum class Reason { NOT_A_BACKUP, DB_UNREADABLE, DB_NEWER, DB_OLDER, DB_DIFFERENT, OLD_AURALYS }
}

/** A backup read into a staging folder, checked and ready to be swapped in. */
internal class StagedBackup(val dir: File, val settings: JSONObject?, val db: File?, val covers: List<Pair<String, File>>)

internal object Restorer {
    private const val STATE_FILE = "restore_state"

    /** The settings of a restored backup, written at the next start (see [applyPendingSettings]). */
    private const val PENDING_SETTINGS = "restore_settings.json"

    /** Reads and checks a backup. Nothing of the app's data changes here. */
    suspend fun stage(context: Context, graph: AppGraph, source: Uri): StagedBackup =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
            var settings: JSONObject? = null
            var manifestOk = false
            var oldAuralys = false
            val coverFiles = HashMap<String, File>()
            var coverIndex: JSONArray? = null
            val input: InputStream = context.contentResolver.openInputStream(source) ?: throw RestoreRefused(RestoreRefused.Reason.NOT_A_BACKUP)
            // every entry has a cap, the covers and the whole file a total (SEC-16): a bigger file is refused
            val budget = RestoreLimits.Budget()
            try {
                ZipInputStream(input.buffered()).use { zip ->
                    while (true) {
                        val e = zip.nextEntry ?: break
                        budget.entry()
                        val name = e.name
                        if (e.isDirectory || name.contains("..")) continue
                        when {
                            name == BackupFormat.MANIFEST -> manifestOk = BackupFormat.isBackupFormat(JSONObject(RestoreLimits.readBytes(zip, RestoreLimits.MAX_JSON_BYTES, budget).decodeToString()).optString("format"))
                            name == BackupFormat.SETTINGS -> settings = JSONObject(RestoreLimits.readBytes(zip, RestoreLimits.MAX_JSON_BYTES, budget).decodeToString())
                            name == BackupFormat.COVERS_INDEX -> coverIndex = JSONArray(RestoreLimits.readBytes(zip, RestoreLimits.MAX_JSON_BYTES, budget).decodeToString())
                            name.startsWith(BackupFormat.DB_DIR) -> {
                                BackupFormat.stagedDbName(name.removePrefix(BackupFormat.DB_DIR))?.let { staged ->
                                    File(dir, staged).outputStream().use { RestoreLimits.copy(zip, it, RestoreLimits.MAX_DB_BYTES, budget) }
                                }
                            }
                            // the old Auralys app's database (its settings store is never read): moved in, not restored
                            name == OldBackupZip.DB -> oldAuralys = true
                            name.startsWith(BackupFormat.COVERS_DIR) -> {
                                budget.cover()
                                val f = File(dir, "cover-" + coverFiles.size)
                                f.outputStream().use { RestoreLimits.copy(zip, it, RestoreLimits.MAX_COVER_BYTES, budget, cover = true) }
                                coverFiles[name] = f
                            }
                            else -> {} // unknown entries are ignored
                        }
                    }
                }
            } catch (e: RestoreRefused) {
                dir.deleteRecursively()
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "reading backup failed", e)
                // a file that is too big or damaged leaves nothing behind in the cache folder
                dir.deleteRecursively()
                throw RestoreRefused(RestoreRefused.Reason.NOT_A_BACKUP)
            }
            val db = File(dir, BackupFormat.DB_NAME).takeIf { it.isFile && it.length() > 0 }
            if (oldAuralys && !manifestOk && db == null) {
                dir.deleteRecursively()
                throw RestoreRefused(RestoreRefused.Reason.OLD_AURALYS)
            }
            if (settings == null && db == null) throw RestoreRefused(RestoreRefused.Reason.NOT_A_BACKUP)
            if (!manifestOk) Log.i(TAG, "backup without a manifest, reading it anyway")
            val covers = ArrayList<Pair<String, File>>()
            coverIndex?.let { idx ->
                for (i in 0 until idx.length()) {
                    val o = idx.optJSONObject(i) ?: continue
                    val f = coverFiles[o.optString("entry")] ?: continue
                    covers += o.optString("url") to f
                }
            }
            if (db != null) checkAndPrepare(context, graph, db, covers)
            StagedBackup(dir, settings, db, covers)
        }

    /**
     * Checks the staged database (readable, same schema as this app) and prepares it for this phone: custom covers get
     * their new paths, download marks of missing files and the player-cache marks are dropped.
     */
    private fun checkAndPrepare(context: Context, graph: AppGraph, db: File, covers: List<Pair<String, File>>) {
        val ourVersion = runCatching { graph.db.openHelper.readableDatabase.version }.getOrDefault(0)
        val ourHash =
            runCatching {
                graph.db.openHelper.readableDatabase.query("SELECT identity_hash FROM room_master_table WHERE id = 42").use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()
        val staged =
            try {
                SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READWRITE)
            } catch (e: Exception) {
                Log.w(TAG, "staged database does not open", e)
                throw RestoreRefused(RestoreRefused.Reason.DB_UNREADABLE)
            }
        try {
            val version = runCatching { staged.version }.getOrDefault(-1)
            if (version <= 0) throw RestoreRefused(RestoreRefused.Reason.DB_UNREADABLE)
            if (version > ourVersion) throw RestoreRefused(RestoreRefused.Reason.DB_NEWER)
            if (version < ourVersion) throw RestoreRefused(RestoreRefused.Reason.DB_OLDER)
            val hash = runCatching { staged.rawQuery("SELECT identity_hash FROM room_master_table WHERE id = 42", null).use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull()
            if (hash == null) throw RestoreRefused(RestoreRefused.Reason.DB_UNREADABLE)
            if (ourHash != null && hash != ourHash) throw RestoreRefused(RestoreRefused.Reason.DB_DIFFERENT)
            // the database of this app has no trigger and no view: one in a file from outside would run its author's SQL on
            // every write of the app (SEC-16); a query that fails counts as unsafe
            val unexpected = runCatching { staged.rawQuery(RestoreLimits.UNEXPECTED_OBJECTS_SQL, null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 } }.getOrDefault(1)
            if (unexpected > 0) throw RestoreRefused(RestoreRefused.Reason.DB_UNREADABLE)

            staged.beginTransaction()
            try {
                // custom covers: copied into this phone's app storage under new names
                val coverDir = File(context.filesDir, "playlist_covers").apply { mkdirs() }
                for ((url, file) in covers) {
                    val ext = url.substringAfterLast('.', "jpg").take(5)
                    val dest = File(coverDir, "restored-" + UUID.randomUUID() + "." + ext)
                    file.copyTo(dest, overwrite = true)
                    staged.execSQL("UPDATE playlist SET thumbnailUrl = ? WHERE thumbnailUrl = ?", arrayOf("file://" + dest.absolutePath, url))
                }
                // custom covers that were not in the backup and are not on this phone: back to the mosaic
                staged.rawQuery("SELECT id, thumbnailUrl FROM playlist WHERE thumbnailUrl LIKE 'file://%'", null).use { c ->
                    val gone = ArrayList<String>()
                    while (c.moveToNext()) if (!File(c.getString(1).removePrefix("file://")).isFile) gone += c.getString(0)
                    for (id in gone) staged.execSQL("UPDATE playlist SET thumbnailUrl = NULL WHERE id = ?", arrayOf(id))
                }
                // finished downloads whose files are not on this phone are forgotten; running ones start again
                staged.rawQuery("SELECT songId, filePath FROM download WHERE state = 'DONE'", null).use { c ->
                    val gone = ArrayList<String>()
                    while (c.moveToNext()) {
                        val path = if (c.isNull(1)) null else c.getString(1)
                        if (path == null || !File(path.removePrefix("file://")).isFile) gone += c.getString(0)
                    }
                    for (id in gone) {
                        staged.execSQL("DELETE FROM download WHERE songId = ?", arrayOf(id))
                        staged.execSQL("UPDATE song SET localUri = NULL WHERE id = ? AND id NOT LIKE 'local:%'", arrayOf(id))
                    }
                }
                staged.execSQL("UPDATE download SET state = 'QUEUED', bytes = 0 WHERE state = 'RUNNING'")
                // the player cache is not part of a backup
                staged.execSQL("DELETE FROM cached_song")
                staged.setTransactionSuccessful()
            } finally {
                staged.endTransaction()
            }
            runCatching { staged.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() } }
        } finally {
            staged.close()
        }
        for (s in BackupFormat.DB_SIDE) File(db.path + s).delete()
    }

    /**
     * Replaces the app's data with the staged backup and restarts the app. Playback stops first. The old database is
     * kept until the new one is in place and comes back if anything fails.
     */
    suspend fun apply(context: Context, graph: AppGraph, staged: StagedBackup, player: PlayerConnection?) {
        withContext(Dispatchers.Main) {
            runCatching {
                player?.controller?.let { c ->
                    c.stop()
                    c.clearMediaItems()
                }
                player?.release()
            }
        }
        withContext(Dispatchers.IO) {
            runCatching { context.stopService(Intent(context, PlaybackService::class.java)) }
            runCatching { context.stopService(Intent(context, com.auvalys.music.feature.downloads.DownloadService::class.java)) }
            withTimeoutOrNull(5_000) {
                while (serviceRunning(context)) delay(200)
            }

            val newDb = staged.db
            if (newDb != null) swapDatabase(context, graph, newDb)
            // the settings are written when the app starts again, before its first screen: written now, the screens
            // still open would redraw for them and query the database that was just closed
            staged.settings?.let { File(context.filesDir, PENDING_SETTINGS).writeText(it.toString()) }
            // the saved queue points at songs of the old library; start the restored app with an empty one
            runCatching { com.auvalys.music.playback.SavedPlayback.clearAll(context) }
            staged.dir.deleteRecursively()
        }
        restartApp(context)
    }

    private fun swapDatabase(context: Context, graph: AppGraph, newDb: File) {
        val main = context.getDatabasePath(AuvalysDatabase.FILE_NAME)
        val incoming = File(main.path + ".restore")
        newDb.copyTo(incoming, overwrite = true)
        writeState(context, "swapping")
        runCatching { graph.db.close() }
        val names = listOf("") + BackupFormat.DB_SIDE + "-journal"
        try {
            for (s in names) {
                val f = File(main.path + s)
                val old = File(main.path + s + ".old")
                old.delete()
                if (f.exists() && !f.renameTo(old)) throw IOException("cannot move ${f.name}")
            }
            if (!incoming.renameTo(main)) throw IOException("cannot move the restored database in place")
            writeState(context, "swapped")
        } catch (e: Exception) {
            rollBack(context)
            throw e
        }
        for (s in names) File(main.path + s + ".old").delete()
        clearState(context)
    }

    /** Puts the old database back after a failed swap. */
    private fun rollBack(context: Context) {
        val main = context.getDatabasePath(AuvalysDatabase.FILE_NAME)
        File(main.path + ".restore").delete()
        for (s in listOf("") + BackupFormat.DB_SIDE + "-journal") {
            val old = File(main.path + s + ".old")
            if (!old.exists()) continue
            val f = File(main.path + s)
            f.delete()
            old.renameTo(f)
        }
        clearState(context)
    }

    /** Called at app start, after [recoverIfInterrupted]: writes the settings of a restore that just finished. */
    fun applyPendingSettings(context: Context, graph: AppGraph) {
        val f = File(context.filesDir, PENDING_SETTINGS)
        if (!f.isFile) return
        runCatching { runBlocking { SettingsJson.restore(graph, JSONObject(f.readText())) } }.onFailure { Log.e(TAG, "restored settings not written", it) }
        f.delete()
    }

    /** Called at app start: finishes or undoes a restore that was interrupted (the process died in the middle). */
    fun recoverIfInterrupted(context: Context) {
        val state = File(context.filesDir, STATE_FILE)
        if (!state.isFile) return
        val main = context.getDatabasePath(AuvalysDatabase.FILE_NAME)
        val incoming = File(main.path + ".restore")
        val old = File(main.path + ".old")
        runCatching {
            when {
                // the new file never got in place: the old database comes back
                incoming.exists() || !main.exists() -> if (old.exists()) rollBack(context) else incoming.delete()
                // the new database is in place: drop the old copies
                else -> for (s in listOf("") + BackupFormat.DB_SIDE + "-journal") File(main.path + s + ".old").delete()
            }
        }.onFailure { Log.e(TAG, "recovering an interrupted restore failed", it) }
        clearState(context)
    }

    private fun writeState(context: Context, value: String) {
        val f = File(context.filesDir, STATE_FILE)
        val tmp = File(context.filesDir, "$STATE_FILE.tmp")
        tmp.writeText(value)
        if (!tmp.renameTo(f)) f.writeText(value)
    }

    private fun clearState(context: Context) {
        File(context.filesDir, STATE_FILE).delete()
    }

    @Suppress("DEPRECATION")
    private fun serviceRunning(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val name = PlaybackService::class.java.name
        return runCatching { am.getRunningServices(Int.MAX_VALUE).any { it.service.className == name } }.getOrDefault(false)
    }

    /**
     * Starts the app again in a new process. The process ends right after asking for the new screen: given time, the
     * screen would open in this process, whose database was just closed (that crashed with "Database is closed").
     */
    private fun restartApp(context: Context) {
        val app = context.applicationContext
        val launch = app.packageManager.getLaunchIntentForPackage(app.packageName)?.component
        Handler(Looper.getMainLooper()).post {
            if (launch != null) runCatching { app.startActivity(Intent.makeRestartActivityTask(launch)) }
            Runtime.getRuntime().exit(0)
        }
    }

}
