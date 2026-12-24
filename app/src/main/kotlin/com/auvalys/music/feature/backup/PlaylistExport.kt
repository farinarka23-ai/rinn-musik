package com.auvalys.music.feature.backup

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.LocalFileEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.feature.library.Msg
import com.auvalys.music.feature.library.isLocal
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "AuvalysExport"

/** Writing playlists as CSV or M3U files. */
internal object PlaylistExport {
    enum class Format(val ext: String, val mime: String) {
        CSV("csv", "text/csv"),
        M3U("m3u", "audio/x-mpegurl"),
    }

    const val FOLDER = "RinnMusicExports"
    private val illegal = Regex("[\\\\/:*?\"<>|\\p{Cc}]")

    /** A safe file name (without extension) from a list name. */
    fun baseName(name: String): String {
        val s = illegal.replace(name, "_").trim().trim('.').trim()
        return s.take(100).ifEmpty { "Rinn Music" }
    }

    private fun artistList(song: SongEntity): List<String> = song.artistNames.split(", ").map { it.trim() }.filter { it.isNotEmpty() }

    private fun quote(s: String): String = "\"" + s.replace("\"", "\"\"") + "\""

    private fun field(s: String): String = if (s.contains(',') || s.contains('"') || s.contains('\n')) quote(s) else s

    /** `Title,Artist,Album,YouTube Video ID`; phone songs have no video id. */
    fun csv(songs: List<SongEntity>): String =
        buildString {
            append("Title,Artist,Album,YouTube Video ID\n")
            for (s in songs) {
                // a cell that starts with = + - @ (or a tab) would run as a formula in a spreadsheet: an apostrophe goes in front (SEC-17)
                append(quote(CsvGuard.guard(s.title.replace('\n', ' ')))).append(',')
                append(field(CsvGuard.guard(artistList(s).joinToString("; ")))).append(',')
                append(field(CsvGuard.guard(s.albumTitle.orEmpty()))).append(',')
                append(if (s.isLocal) "" else s.id)
                append('\n')
            }
        }

    /**
     * `#EXTM3U`, then per song `#EXTINF:<seconds>,<artists> - <title>` and a line: the YouTube address for stored
     * lists, `#YTM:<id>` for online lists, and the file path for phone songs.
     */
    fun m3u(songs: List<SongEntity>, online: Boolean, phoneFiles: Map<String, LocalFileEntity>): String =
        buildString {
            append("#EXTM3U\n")
            for (s in songs) {
                val artists = artistList(s).joinToString(if (online) " - " else ";")
                val info = if (artists.isEmpty()) s.title else "$artists - ${s.title}"
                append("#EXTINF:").append(s.durationSec ?: -1).append(',').append(info.replace('\n', ' ')).append('\n')
                when {
                    s.isLocal -> append(phonePath(s, phoneFiles[s.id]) ?: s.localUri ?: s.id).append('\n')
                    online -> append("#YTM:").append(s.id).append('\n')
                    else -> append("https://youtube.com/watch?v=").append(s.id).append('\n')
                }
            }
        }

    private fun phonePath(song: SongEntity, file: LocalFileEntity?): String? {
        file ?: return null
        val root = if (file.volume == "external_primary" || file.volume == "external") "/storage/emulated/0/" else "/storage/${file.volume.uppercase()}/"
        return root + file.folder.trimStart('/') + file.fileName
    }

    suspend fun content(graph: AppGraph, songs: List<SongEntity>, format: Format, online: Boolean): String =
        when (format) {
            Format.CSV -> csv(songs)
            Format.M3U -> {
                val phone = if (songs.any { it.isLocal }) runCatching { graph.db.localFiles().all() }.getOrDefault(emptyList()).associateBy { it.songId } else emptyMap()
                m3u(songs, online, phone)
            }
        }

    private fun appDir(context: Context): File = File(context.filesDir, "exports").apply { mkdirs() }

    /** Writes the file into the app folder (filesDir/exports), the first step of both Save and Share. */
    fun writeAppFile(context: Context, fileName: String, text: String): File {
        val dir = appDir(context)
        // old shared copies are not needed any more
        val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        dir.listFiles()?.forEach { if (it.lastModified() < dayAgo && Build.VERSION.SDK_INT >= 29) it.delete() }
        val f = File(dir, fileName)
        f.writeText(text)
        return f
    }

    /** Name with "_1", "_2", ... added when [taken] says so. */
    fun unique(base: String, ext: String, taken: (String) -> Boolean): String {
        var name = "$base.$ext"
        var n = 1
        while (taken(name) && n < 1000) {
            name = "${base}_$n.$ext"
            n++
        }
        return name
    }

    class Saved(val folder: String, val inAppFolder: Boolean)

    /** Saves into Documents/AuvalysExports (Android 10+), else keeps the file in the app folder. */
    fun save(context: Context, base: String, format: Format, text: String): Saved {
        if (Build.VERSION.SDK_INT < 29) {
            val dir = appDir(context)
            val name = unique(base, format.ext) { File(dir, it).exists() }
            writeAppFile(context, name, text)
            return Saved(dir.absolutePath, inAppFolder = true)
        }
        val resolver = context.contentResolver
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val documents = Environment.DIRECTORY_DOCUMENTS + "/" + FOLDER
        val name = unique(base, format.ext, existingNames(context, files, documents)::contains)
        writeAppFile(context, name, text)
        for (mime in listOf(format.mime, "application/octet-stream")) {
            if (insert(context, files, documents, name, mime, text)) return Saved("$documents/$name", inAppFolder = false)
        }
        val downloads = Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER
        val dName = unique(base, format.ext, existingNames(context, MediaStore.Downloads.EXTERNAL_CONTENT_URI, downloads)::contains)
        if (insert(context, MediaStore.Downloads.EXTERNAL_CONTENT_URI, downloads, dName, format.mime, text)) return Saved("$downloads/$dName", inAppFolder = false)
        throw java.io.IOException("no public folder accepted the file")
    }

    private fun existingNames(context: Context, collection: Uri, relative: String): Set<String> {
        val out = HashSet<String>()
        runCatching {
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                arrayOf("$relative/", relative),
                null,
            )?.use { c -> while (c.moveToNext()) c.getString(0)?.let(out::add) }
        }
        return out
    }

    private fun insert(context: Context, collection: Uri, relative: String, name: String, mime: String, text: String): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val resolver = context.contentResolver
        var uri: Uri? = null
        return try {
            val values =
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            uri = resolver.insert(collection, values) ?: return false
            resolver.openOutputStream(uri, "w")?.use { it.write(text.toByteArray()) } ?: throw java.io.IOException("no output stream")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            true
        } catch (e: Exception) {
            Log.w(TAG, "saving $name as $mime into $relative failed", e)
            uri?.let { runCatching { resolver.delete(it, null, null) } }
            false
        }
    }

    fun share(context: Context, file: File, format: Format) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send =
            Intent(Intent.ACTION_SEND).apply {
                type = format.mime
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TITLE, file.name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        val chooser = Intent.createChooser(send, null)
        if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }
}

/** "Export playlist": CSV (default) or M3U; Cancel, Save to Documents, Share. */
@Composable
internal fun ExportDialogImpl(graph: AppGraph, name: String, songs: List<SongEntity>, online: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var format by remember { mutableStateOf(PlaylistExport.Format.CSV) }
    val empty = songs.isEmpty()

    fun run(share: Boolean) {
        val list = songs.toList()
        val f = format
        onDismiss()
        graph.scope.launch {
            try {
                val text = PlaylistExport.content(graph, list, f, online)
                val base = PlaylistExport.baseName(name)
                if (share) {
                    val file = withContext(Dispatchers.IO) { PlaylistExport.writeAppFile(context, "$base.${f.ext}", text) }
                    withContext(Dispatchers.Main) { PlaylistExport.share(context, file, f) }
                } else {
                    val saved = withContext(Dispatchers.IO) { PlaylistExport.save(context, base, f, text) }
                    if (saved.inAppFolder) Msg.show(context, R.string.backup_export_saved_app, saved.folder, long = true)
                    else Msg.show(context, R.string.backup_export_saved, saved.folder, long = true)
                }
            } catch (e: Exception) {
                Log.w(TAG, "export failed", e)
                Msg.show(context, R.string.backup_export_failed)
            }
        }
    }

    // an iOS alert: the two formats as a checked list, then Simpan / Bagikan / Batal (stacked)
    val cancel = stringResource(R.string.library_cancel)
    val formats: (@Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit)? =
        if (empty) {
            null
        } else {
            {
                com.auvalys.music.ui.theme.MenuStack(Modifier.selectableGroup()) {
                    for (f in PlaylistExport.Format.entries) {
                        com.auvalys.music.ui.theme.AuMenuItem(
                            stringResource(if (f == PlaylistExport.Format.CSV) R.string.backup_export_csv else R.string.backup_export_m3u),
                            onClick = { format = f },
                            checked = f == format,
                        )
                    }
                }
            }
        }
    com.auvalys.music.ui.theme.IosAlert(
        stringResource(R.string.backup_export_title),
        if (empty) stringResource(R.string.backup_export_empty) else null,
        listOf(
            com.auvalys.music.ui.theme.PopAction(stringResource(R.string.backup_export_save), preferred = true, enabled = !empty, closes = false) { run(share = false) },
            com.auvalys.music.ui.theme.PopAction(stringResource(R.string.backup_export_share), enabled = !empty, closes = false) { run(share = true) },
            com.auvalys.music.ui.theme.PopAction(cancel, cancel = true) {},
        ),
        onDismiss,
        bodyPadded = false,
        body = formats,
    )
}

