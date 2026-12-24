package com.auvalys.music.feature.downloads

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.library.Msg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * "Save to device": copies a finished download byte for byte into the public Music/Auvalys folder (Android 10+), so
 * other apps can play it. Title, artist and album go into the system media index, not into the file.
 */
internal object SaveToDevice {
    private const val TAG = "AuvalysSave"

    fun run(context: Context, graph: AppGraph, songId: String) {
        if (Build.VERSION.SDK_INT < 29) {
            Msg.show(context, R.string.downloads_save_needs_android10)
            return
        }
        graph.scope.launch(Dispatchers.IO) {
            val result = runCatching { save(context, graph, songId) }.getOrElse {
                Log.w(TAG, "saving $songId failed", it)
                null
            }
            if (result == null) Msg.show(context, R.string.downloads_save_failed) else Msg.show(context, R.string.downloads_saved_to, result, long = true)
        }
    }

    /** Returns the folder it was saved in, or null. */
    @RequiresApi(29)
    private suspend fun save(context: Context, graph: AppGraph, songId: String): String? {
        val row = graph.db.downloads().get(songId) ?: return null
        if (row.state != Downloads.DONE) return null
        val file = row.filePath?.let { File(it) }?.takeIf { it.isFile && it.length() == row.totalBytes } ?: return null
        val song = graph.db.songs().get(songId)
        val title = song?.title?.takeIf { it.isNotBlank() } ?: songId
        val artists = song?.artistNames?.takeIf { it.isNotBlank() }
        val ext = DownloadEngine.extensionFor(row.mimeType)
        val name = fileName(artists, title) + "." + ext
        val mime = mimeFor(ext)
        val music = "${Environment.DIRECTORY_MUSIC}/Rinn Music"
        val resolver = context.contentResolver
        val audioCollection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

        fun values(withType: Boolean, folder: String, withTags: Boolean) =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                if (withType) put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                if (withTags) {
                    put(MediaStore.MediaColumns.TITLE, title)
                    if (artists != null) put(MediaStore.Audio.AudioColumns.ARTIST, artists)
                    song?.albumTitle?.let { put(MediaStore.Audio.AudioColumns.ALBUM, it) }
                }
            }

        // the music collection first; some phones refuse a type (Samsung with webm), then try without it, then Download/Auvalys
        val attempts =
            listOf(
                Triple(audioCollection, values(true, music, true), music),
                Triple(audioCollection, values(true, music, false), music),
                Triple(audioCollection, values(false, music, false), music),
                Triple(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values(true, "${Environment.DIRECTORY_DOWNLOADS}/Rinn Music", false), "${Environment.DIRECTORY_DOWNLOADS}/Rinn Music"),
                Triple(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values(false, "${Environment.DIRECTORY_DOWNLOADS}/Rinn Music", false), "${Environment.DIRECTORY_DOWNLOADS}/Rinn Music"),
            )
        for ((collection, cv, folder) in attempts) {
            val uri: Uri =
                try {
                    resolver.insert(collection, cv)
                } catch (e: Exception) {
                    Log.i(TAG, "media store refused $name in $folder: ${e.message}")
                    null
                } ?: continue
            try {
                val out = resolver.openOutputStream(uri) ?: throw java.io.IOException("no output stream")
                out.use { o -> file.inputStream().use { it.copyTo(o, 64 * 1024) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                return folder
            } catch (e: Exception) {
                Log.w(TAG, "writing $name failed", e)
                runCatching { resolver.delete(uri, null, null) }
                return null
            }
        }
        return null
    }

    /** "Artist1, Artist2 - Title" with characters other apps cannot take replaced, at most 120 characters. */
    fun fileName(artists: String?, title: String): String {
        val raw = if (artists.isNullOrBlank()) title else "$artists - $title"
        val clean = buildString {
            for (c in raw) append(if (c in "\\/:*?\"<>|" || c.isISOControl()) '_' else c)
        }.trim().trim('.', ' ').take(120).trim().trim('.', ' ')
        return clean.ifEmpty { "Rinn Music" }
    }

    private fun mimeFor(ext: String): String =
        when (ext) {
            "webm" -> "audio/webm"
            "ogg" -> "audio/ogg"
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            else -> "audio/mp4"
        }
}
