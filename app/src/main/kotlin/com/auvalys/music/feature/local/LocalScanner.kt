package com.auvalys.music.feature.local

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.room.withTransaction
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.LocalFileEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.feature.library.LocalIds
import com.auvalys.music.feature.library.chunked
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/** Settings and remembered state of phone music. */
object LocalPrefs {
    /** When the last scan ended (ms). */
    val LastScanAt = Pref.long("local_last_scan_at", 0L)

    val SortBy = Pref.enum("local_sort", LocalSort.NAME)
    val Desc = Pref.bool("local_desc", false)

    /** The permission was asked at least once (to tell "never asked" from "refused for good"). */
    val PermissionAsked = Pref.bool("local_permission_asked", false)
}

enum class LocalSort { NAME, ARTIST, ADDED }

/** What the scanner is doing, for the status line. */
sealed interface ScanState {
    data object Idle : ScanState

    data class Scanning(val count: Int) : ScanState

    data object Failed : ScanState

    data class Done(val added: Int, val removed: Int) : ScanState
}

/**
 * Reads the phone's music from the system media index into the database. One scan at a time; it keeps running when
 * the user leaves the screen. It never mass-deletes: see [applyRemovals].
 */
object LocalScanner {
    private const val TAG = "AuvalysLocal"
    private const val BATCH = 200
    private const val MIN_DURATION_MS = 30_000L

    private val skipFolderWords =
        listOf(
            "alarms", "notifications", "ringtones", "podcasts", "audiobooks", "recordings", "call recordings",
            "voice recorder", "voicerecorder", "sound_recorder", "soundrecorder", "call_rec", "callrecorder",
            "whatsapp voice notes",
        )
    private val skipExtensions = setOf("amr", "awb", "3gp", "3ga", "mid", "midi", "xmf", "mxmf", "imy", "ota", "rtttl", "rtx")

    private val mutex = Mutex()
    private val _state = MutableStateFlow<ScanState>(ScanState.Idle)
    val state: StateFlow<ScanState> = _state.asStateFlow()

    val isScanning: Boolean get() = mutex.isLocked

    /** Starts a scan in the background unless one is running. */
    fun start(context: Context, graph: AppGraph) {
        if (mutex.isLocked) return
        graph.scope.launch(Dispatchers.IO) { scan(context.applicationContext, graph) }
    }

    /** Runs a scan now (returns at once when one is already running). */
    suspend fun scan(context: Context, graph: AppGraph) {
        if (!LocalPermission.granted(context)) return
        if (!mutex.tryLock()) return
        try {
            _state.value = ScanState.Scanning(0)
            val result = withContext(Dispatchers.IO) { runScan(context, graph) }
            _state.value = result
        } catch (e: CancellationException) {
            _state.value = ScanState.Idle
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "scan failed", e)
            _state.value = ScanState.Failed
        } finally {
            runCatching { graph.prefs.set(LocalPrefs.LastScanAt, System.currentTimeMillis()) }
            mutex.unlock()
        }
    }

    /** One music file as the media index describes it. */
    private class Scanned(
        val mediaId: Long,
        val uri: String,
        val volume: String,
        val folder: String,
        val fileName: String,
        val dateModified: Long,
        val durationMs: Long,
        val size: Long,
        val title: String,
        val artist: String,
        val album: String?,
        val albumId: Long?,
        val albumArtist: String?,
        val year: Int?,
        val dateAddedMs: Long,
    ) {
        val durationSec: Int get() = (durationMs / 1000).toInt().coerceAtLeast(1)
        val pathKey: String get() = (volume + "|" + folder + fileName).lowercase(Locale.ROOT)
    }

    private suspend fun runScan(context: Context, graph: AppGraph): ScanState {
        val untitled = context.getString(R.string.local_untitled)
        val unknownArtist = context.getString(R.string.local_unknown_artist)
        // a failure here (no permission, broken media index) throws, and nothing is removed
        val scanned = readMediaStore(context, untitled, unknownArtist)

        val db = graph.db
        val songs = db.songs()
        val files = db.localFiles()
        val oldFiles = files.all()
        val oldSongIds = songs.allLocal().mapTo(HashSet()) { it.id }
        val oldFileById = oldFiles.associateBy { it.songId }
        val byPath = HashMap<String, String>()
        val byMedia = HashMap<Long, String>()
        for (f in oldFiles) {
            byPath[(f.volume + "|" + f.folder + f.fileName).lowercase(Locale.ROOT)] = f.songId
            byMedia[f.mediaId] = f.songId
        }
        // older rows without bookkeeping: their id still names the media id
        for (id in oldSongIds) {
            if (id in oldFileById) continue
            id.removePrefix(LocalIds.PREFIX).toLongOrNull()?.let { byMedia.putIfAbsent(it, id) }
        }
        val scannedPaths = scanned.mapTo(HashSet()) { it.pathKey }

        // give every file its song id: same path first (survives an index reset), then same media id (a moved file)
        val assigned = HashSet<String>()
        val ids = ArrayList<String>(scanned.size)
        for (f in scanned) {
            var id = byPath[f.pathKey]
            if (id == null || id in assigned) {
                val m = byMedia[f.mediaId]
                val movedHere = m != null && oldFileById[m]?.let { old -> (old.volume + "|" + old.folder + old.fileName).lowercase(Locale.ROOT) !in scannedPaths } != false
                id = if (m != null && movedHere && m !in assigned) m else null
            }
            if (id == null) id = LocalIds.PREFIX + f.mediaId
            if (id in assigned) id = LocalIds.PREFIX + f.mediaId + "-" + (f.pathKey.hashCode().toLong() and 0xffffffffL)
            assigned += id
            ids += id
        }

        val oldArtists = db.artists().allLocal().associateBy { it.id }
        val oldAlbums = db.albums().allLocal().associateBy { it.id }
        val now = System.currentTimeMillis()
        var added = 0

        // album details collected over all files: artist, year, first cover
        class AlbumInfo(val title: String, var artist: String, var year: Int?, val cover: String)
        val albumInfo = LinkedHashMap<String, AlbumInfo>()
        for (f in scanned) {
            val aid = albumIdOf(f) ?: continue
            val info = albumInfo.getOrPut(aid) { AlbumInfo(f.album!!, f.albumArtist ?: f.artist, f.year, f.uri) }
            if (info.year == null) info.year = f.year
        }

        for ((batchIndex, part) in scanned.indices.chunked(BATCH).withIndex()) {
            run {
                db.withTransaction {
                    val batchIds = part.map { ids[it] }
                    val existing = songs.getMany(batchIds).associateBy { it.id }
                    val rows = ArrayList<SongEntity>(part.size)
                    val fileRows = ArrayList<LocalFileEntity>(part.size)
                    val artistRows = HashMap<String, ArtistEntity>()
                    val albumRows = HashMap<String, AlbumEntity>()
                    for (i in part) {
                        val f = scanned[i]
                        val id = ids[i]
                        val artistId = artistIdOf(f.artist)
                        val albumId = albumIdOf(f)
                        val old = existing[id]
                        val oldFile = oldFileById[id]
                        val unchanged = old != null && oldFile != null && oldFile.dateModified == f.dateModified && oldFile.durationSec == f.durationSec
                        val row =
                            if (old == null) {
                                added++
                                SongEntity(
                                    id = id,
                                    title = f.title,
                                    artistNames = f.artist,
                                    artistIds = artistId,
                                    albumId = albumId,
                                    albumTitle = if (albumId != null) f.album else null,
                                    durationSec = f.durationSec,
                                    thumbnailUrl = f.uri,
                                    localUri = f.uri,
                                    addedAt = f.dateAddedMs,
                                )
                            } else if (unchanged) {
                                // keep the user's edits; only repair links that got lost
                                old.copy(
                                    artistNames = old.artistNames.ifBlank { f.artist },
                                    artistIds = old.artistIds.ifBlank { artistId },
                                    albumId = old.albumId ?: albumId,
                                    albumTitle = old.albumTitle ?: if (albumId != null) f.album else null,
                                    thumbnailUrl = f.uri,
                                    localUri = f.uri,
                                )
                            } else {
                                old.copy(
                                    title = f.title,
                                    artistNames = f.artist,
                                    artistIds = artistId,
                                    albumId = albumId,
                                    albumTitle = if (albumId != null) f.album else null,
                                    durationSec = f.durationSec,
                                    thumbnailUrl = f.uri,
                                    localUri = f.uri,
                                )
                            }
                        rows += row
                        fileRows +=
                            LocalFileEntity(
                                songId = id,
                                mediaId = f.mediaId,
                                uri = f.uri,
                                folder = f.folder,
                                fileName = f.fileName,
                                volume = f.volume,
                                dateModified = f.dateModified,
                                durationSec = f.durationSec,
                                sizeBytes = f.size,
                                missingSince = null,
                            )
                        if (artistId !in artistRows) {
                            val prev = oldArtists[artistId]
                            artistRows[artistId] = prev?.copy(name = f.artist, updatedAt = now) ?: ArtistEntity(id = artistId, name = f.artist, updatedAt = now)
                        }
                        if (albumId != null && albumId !in albumRows) {
                            val info = albumInfo.getValue(albumId)
                            val albumArtistId = artistIdOf(info.artist)
                            if (albumArtistId !in artistRows && albumArtistId != artistId) {
                                val prev = oldArtists[albumArtistId]
                                artistRows[albumArtistId] = prev?.copy(name = info.artist, updatedAt = now) ?: ArtistEntity(id = albumArtistId, name = info.artist, updatedAt = now)
                            }
                            val prev = oldAlbums[albumId]
                            albumRows[albumId] =
                                (prev ?: AlbumEntity(id = albumId, title = info.title)).copy(
                                    title = info.title,
                                    artistNames = info.artist,
                                    artistIds = albumArtistId,
                                    year = info.year,
                                    thumbnailUrl = info.cover,
                                    updatedAt = now,
                                )
                        }
                    }
                    songs.upsertAll(rows)
                    files.upsertAll(fileRows)
                    db.artists().upsertAll(artistRows.values.toList())
                    db.albums().upsertAll(albumRows.values.toList())
                }
            }
            _state.value = ScanState.Scanning(((batchIndex + 1) * BATCH).coerceAtMost(scanned.size))
        }

        val known = oldSongIds + oldFileById.keys
        val missing = known.filter { it !in assigned }
        val removed = applyRemovals(context, graph, known, scanned.size, missing, oldFileById, now)
        recount(graph)
        return ScanState.Done(added, removed)
    }

    /**
     * Removal safety: an empty scan of a non-empty library removes nothing; nothing at all is removed when more than
     * 20 songs AND more than 30 % are missing (the index was reset); a missing song whose file still opens is kept;
     * a missing song the user touched (liked, played, in a playlist, in history) is kept but hidden; others go.
     * Returns how many songs left the list.
     */
    private suspend fun applyRemovals(
        context: Context,
        graph: AppGraph,
        known: Set<String>,
        scannedCount: Int,
        missing: List<String>,
        oldFiles: Map<String, LocalFileEntity>,
        now: Long,
    ): Int {
        if (missing.isEmpty()) return 0
        // the safety rules count the songs the user can see (rows hidden earlier are already "missing")
        val visibleOld = known.count { oldFiles[it]?.missingSince == null }
        val visibleMissing = missing.count { oldFiles[it]?.missingSince == null }
        if (scannedCount == 0 && visibleOld > 0) return 0
        if (visibleMissing > 20 && visibleMissing > visibleOld * 0.3) {
            Log.w(TAG, "$visibleMissing of $visibleOld phone songs missing; looks like an index reset, nothing removed")
            return 0
        }
        val db = graph.db
        val stillOpens = HashSet<String>()
        val songUris = chunked(missing) { db.songs().getMany(it) }.associate { it.id to it.localUri }
        for (id in missing) {
            val uri = oldFiles[id]?.uri ?: songUris[id] ?: continue
            if (opens(context, uri)) stillOpens += id
        }
        val gone = missing.filter { it !in stillOpens }
        if (gone.isEmpty()) return 0
        val touched = chunked(gone) { db.songs().touched(it) }.toHashSet()
        val hide = gone.filter { it in touched }
        val delete = gone.filter { it !in touched }
        // only rows that were still visible count as removed from the list
        val newlyHidden = hide.filter { oldFiles[it]?.missingSince == null }
        db.withTransaction {
            for (part in newlyHidden.chunked(500)) db.localFiles().setMissing(part, now)
            for (part in delete.chunked(500)) {
                db.localFiles().deleteMany(part)
                db.songs().deleteMany(part)
                db.downloads().deleteMany(part)
            }
        }
        return newlyHidden.size + delete.count { oldFiles[it]?.missingSince == null }
    }

    /** Album counts and lengths again; empty phone albums and artists are deleted. */
    private suspend fun recount(graph: AppGraph) {
        val db = graph.db
        run {
            val hidden = db.localFiles().all().filter { it.missingSince != null }.mapTo(HashSet()) { it.songId }
            val albums = db.albums().allLocal()
            val emptyAlbums = ArrayList<String>()
            val updated = ArrayList<AlbumEntity>()
            for (a in albums) {
                val n = db.songs().byAlbumNow(a.id).count { it.id !in hidden }
                if (n == 0) emptyAlbums += a.id else if (a.songCount != n) updated += a.copy(songCount = n)
            }
            val emptyArtists = db.artists().allLocal().filter { art -> db.songs().byArtistNow(art.id).none { it.id !in hidden } && !albumsUse(albums, emptyAlbums, art.id) }.map { it.id }
            db.withTransaction {
                if (updated.isNotEmpty()) db.albums().upsertAll(updated)
                for (part in emptyAlbums.chunked(500)) db.albums().deleteMany(part)
                for (part in emptyArtists.chunked(500)) db.artists().deleteMany(part)
            }
        }
    }

    private fun albumsUse(albums: List<AlbumEntity>, emptyAlbums: List<String>, artistId: String): Boolean =
        albums.any { it.id !in emptyAlbums && it.artistIds.split(",").contains(artistId) }

    private fun opens(context: Context, uri: String): Boolean =
        runCatching { context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false }.getOrDefault(false)

    private fun albumIdOf(f: Scanned): String? = if (f.album != null && f.albumId != null && f.albumId > 0) LocalIds.ALBUM_PREFIX + f.albumId else null

    /** Same name = same artist, ignoring case, spaces and Unicode form. */
    fun artistIdOf(name: String): String {
        val key = Normalizer.normalize(name, Normalizer.Form.NFKC).lowercase(Locale.ROOT).filterNot { it.isWhitespace() }
        val digest = MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        val hex = digest.take(8).joinToString("") { "%02x".format(it) }
        return LocalIds.ARTIST_PREFIX + hex
    }

    // ---- reading the media index ----

    private fun readMediaStore(context: Context, untitled: String, unknownArtist: String): List<Scanned> {
        val volumes: List<Pair<String, Uri>> =
            if (Build.VERSION.SDK_INT >= 29) {
                MediaStore.getExternalVolumeNames(context).map { it to MediaStore.Audio.Media.getContentUri(it) }
            } else {
                listOf("external" to MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
            }
        val out = ArrayList<Scanned>()
        val seen = HashSet<Long>()
        for ((volume, base) in volumes) {
            val projection =
                buildList {
                    add(MediaStore.Audio.Media._ID)
                    add(MediaStore.Audio.Media.TITLE)
                    add(MediaStore.Audio.Media.ARTIST)
                    add(MediaStore.Audio.Media.ALBUM)
                    add(MediaStore.Audio.Media.ALBUM_ID)
                    add(MediaStore.Audio.Media.DURATION)
                    add(MediaStore.Audio.Media.YEAR)
                    add(MediaStore.Audio.Media.DATE_ADDED)
                    add(MediaStore.Audio.Media.DATE_MODIFIED)
                    add(MediaStore.Audio.Media.SIZE)
                    add(MediaStore.Audio.Media.DISPLAY_NAME)
                    add(MediaStore.Audio.Media.IS_ALARM)
                    add(MediaStore.Audio.Media.IS_NOTIFICATION)
                    add(MediaStore.Audio.Media.IS_RINGTONE)
                    add(MediaStore.Audio.Media.IS_PODCAST)
                    if (Build.VERSION.SDK_INT >= 29) add(MediaStore.Audio.Media.RELATIVE_PATH) else add(@Suppress("DEPRECATION") MediaStore.Audio.Media.DATA)
                    if (Build.VERSION.SDK_INT >= 30) add(MediaStore.Audio.Media.ALBUM_ARTIST)
                }.toTypedArray()
            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= ?"
            val cursor = context.contentResolver.query(base, projection, selection, arrayOf(MIN_DURATION_MS.toString()), null) ?: throw IllegalStateException("media index unavailable")
            cursor.use { c -> readRows(c, volume, base, untitled, unknownArtist, seen, out) }
        }
        return out
    }

    private fun readRows(c: Cursor, volume: String, base: Uri, untitled: String, unknownArtist: String, seen: HashSet<Long>, out: MutableList<Scanned>) {
        val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val iTitle = c.getColumnIndex(MediaStore.Audio.Media.TITLE)
        val iArtist = c.getColumnIndex(MediaStore.Audio.Media.ARTIST)
        val iAlbum = c.getColumnIndex(MediaStore.Audio.Media.ALBUM)
        val iAlbumId = c.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID)
        val iDuration = c.getColumnIndex(MediaStore.Audio.Media.DURATION)
        val iYear = c.getColumnIndex(MediaStore.Audio.Media.YEAR)
        val iAdded = c.getColumnIndex(MediaStore.Audio.Media.DATE_ADDED)
        val iModified = c.getColumnIndex(MediaStore.Audio.Media.DATE_MODIFIED)
        val iSize = c.getColumnIndex(MediaStore.Audio.Media.SIZE)
        val iName = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
        val iAlarm = c.getColumnIndex(MediaStore.Audio.Media.IS_ALARM)
        val iNotification = c.getColumnIndex(MediaStore.Audio.Media.IS_NOTIFICATION)
        val iRingtone = c.getColumnIndex(MediaStore.Audio.Media.IS_RINGTONE)
        val iPodcast = c.getColumnIndex(MediaStore.Audio.Media.IS_PODCAST)
        val iPath = if (Build.VERSION.SDK_INT >= 29) c.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH) else c.getColumnIndex(@Suppress("DEPRECATION") MediaStore.Audio.Media.DATA)
        val iAlbumArtist = if (Build.VERSION.SDK_INT >= 30) c.getColumnIndex(MediaStore.Audio.Media.ALBUM_ARTIST) else -1
        val storageRoot = runCatching { @Suppress("DEPRECATION") Environment.getExternalStorageDirectory().absolutePath.trimEnd('/') + "/" }.getOrDefault("")
        while (c.moveToNext()) {
            val id = c.getLong(iId)
            if (!seen.add(id)) continue
            val durationMs = if (iDuration >= 0) c.getLong(iDuration) else 0L
            if (durationMs < MIN_DURATION_MS) continue
            if (flag(c, iAlarm) || flag(c, iNotification) || flag(c, iRingtone)) continue
            if (Build.VERSION.SDK_INT >= 29 && flag(c, iPodcast)) continue
            val displayName = str(c, iName).orEmpty()
            val rawPath = str(c, iPath).orEmpty()
            val folder: String
            val fileName: String
            if (Build.VERSION.SDK_INT >= 29) {
                folder = rawPath
                fileName = displayName
            } else {
                val cut = rawPath.lastIndexOf('/')
                val dir = if (cut >= 0) rawPath.substring(0, cut + 1) else ""
                folder = if (storageRoot.isNotEmpty() && dir.startsWith(storageRoot)) dir.removePrefix(storageRoot) else dir
                fileName = displayName.ifEmpty { if (cut >= 0) rawPath.substring(cut + 1) else rawPath }
            }
            val folderLower = folder.lowercase(Locale.ROOT)
            if (skipFolderWords.any { folderLower.contains(it) }) continue
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (ext in skipExtensions) continue

            val title = tag(str(c, iTitle)) ?: fileName.substringBeforeLast('.').trim().ifEmpty { null } ?: untitled
            val artist = tag(str(c, iArtist)) ?: unknownArtist
            val album = tag(str(c, iAlbum))
            val albumId = if (iAlbumId >= 0 && !c.isNull(iAlbumId)) c.getLong(iAlbumId) else null
            val year = if (iYear >= 0 && !c.isNull(iYear)) c.getInt(iYear).takeIf { it in 1000..9999 } else null
            val albumArtist = if (iAlbumArtist >= 0) tag(str(c, iAlbumArtist)) else null
            out +=
                Scanned(
                    mediaId = id,
                    uri = ContentUris.withAppendedId(base, id).toString(),
                    volume = volume,
                    folder = folder,
                    fileName = fileName,
                    dateModified = if (iModified >= 0) c.getLong(iModified) else 0L,
                    durationMs = durationMs,
                    size = if (iSize >= 0) c.getLong(iSize) else 0L,
                    title = title,
                    artist = artist,
                    album = album,
                    albumId = albumId,
                    albumArtist = albumArtist,
                    year = year,
                    dateAddedMs = (if (iAdded >= 0) c.getLong(iAdded) else 0L) * 1000L,
                )
        }
    }

    private fun flag(c: Cursor, i: Int): Boolean = i >= 0 && !c.isNull(i) && c.getInt(i) != 0

    private fun str(c: Cursor, i: Int): String? = if (i >= 0 && !c.isNull(i)) c.getString(i) else null

    /** Trimmed tag; empty and "<unknown>" count as missing. */
    private fun tag(s: String?): String? {
        val t = s?.trim() ?: return null
        if (t.isEmpty() || t.equals(MediaStore.UNKNOWN_STRING, ignoreCase = true)) return null
        return t
    }
}
